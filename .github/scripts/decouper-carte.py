#!/usr/bin/env python3
"""Découpe la carte en morceaux que l'app prend un par un (OfflineMap.kt).

Usage : decouper-carte.py <pack> <sortie> <version>
<pack> contient auto.tuiles (tuiles MLT, ReunirZooms.java), style.json, fonts/ et sprites/.

Trois tailles de morceaux, chacun désigné par sa tuile de repère :
- 0/0/0 : la vue d'ensemble, zooms 0 à 8, toujours sur le téléphone ;
- 9/x/y : zooms 9 à 12 d'un carré d'environ 50 km, le long des trajets ;
- 12/x/y : zoom 13 (toutes les rues, que l'app agrandit au-delà) d'un carré d'environ 6 km.

Un morceau est une suite de tuiles « zoom (1 octet), x, y, taille (4 octets), données »,
compressée d'un bloc en zstd : l'app le décompresse une fois, à l'arrivée. Tous les
morceaux se suivent dans carte-auto.<version>.bin, lu par plages d'octets ; l'index
donne leur place, leurs tailles et leur empreinte (SHA-256 du contenu décompressé).
Au-delà des régions de la V2, d'autres fichiers suivent, chacun avec son index (« suite »).
"""
import hashlib
import json
import math
import os
import struct
import sys
import zipfile
from datetime import datetime, timezone
from multiprocessing import Pool

import zstandard

FORMAT = 2
# Chemin de la suite de tuiles, connu aussi des processus qui compressent.
ARCHIVE = []
ENTRY = struct.Struct(">BHHQII32s")
HEAD = struct.Struct(">4i")
TILE = struct.Struct(">BIII")
# Villes réparties sur la carte (latitude, longitude) : chacune doit avoir ses rues.
TOWNS = {
    "Paris": (48.857, 2.352), "Chartres": (48.447, 1.488), "Tours": (47.390, 0.689), "Bourges": (47.083, 2.397),
    "Amiens": (49.894, 2.296), "Lille": (50.637, 3.063), "Dunkerque": (51.035, 2.377), "Rouen": (49.443, 1.099),
    "Alençon": (48.431, 0.091), "Cherbourg": (49.639, -1.624), "Dijon": (47.322, 5.041), "Nevers": (46.990, 3.159),
    "Besançon": (47.238, 6.024), "Belfort": (47.638, 6.863), "Reims": (49.258, 4.032), "Chaumont": (48.111, 5.139),
    "Metz": (49.119, 6.176), "Strasbourg": (48.583, 7.746), "Mulhouse": (47.747, 7.339),
    "Rennes": (48.111, -1.680), "Brest": (48.390, -4.486), "Nantes": (47.217, -1.554), "Poitiers": (46.580, 0.340),
    "Bordeaux": (44.838, -0.579), "Bayonne": (43.493, -1.475), "Limoges": (45.833, 1.262), "Toulouse": (43.604, 1.444),
    "Montpellier": (43.611, 3.877), "Perpignan": (42.699, 2.895), "Clermont-Ferrand": (45.777, 3.087),
    "Lyon": (45.758, 4.835), "Grenoble": (45.188, 5.724), "Annecy": (45.899, 6.129), "Marseille": (43.297, 5.381),
    "Nice": (43.700, 7.268), "Gap": (44.559, 6.079), "Ajaccio": (41.927, 8.737), "Bastia": (42.700, 9.450),
}
# GitHub refuse un fichier de release de 2 Gio ou plus.
MAX_FILE = 1_900_000_000
REGIONS = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", "android/app/src/main/assets/regions-carte.json")
# Tout ce que lit une app V2, qui ne connaît que le premier fichier.
FIRST = {"idf", "cvl", "hdf", "nor", "bfc", "ges"}


def cell(z, x, y):
    if z <= 8:
        return (0, 0, 0)
    level = 9 if z <= 12 else 12
    return (level, y >> (z - level), x >> (z - level))


def tile13(lat, lon):
    y = (1 - math.asinh(math.tan(math.radians(lat))) / math.pi) / 2
    return int((lon + 180) / 360 * 2**13), int(y * 2**13)


def places(path):
    """Tuiles et leur place dans le fichier, sans les lire : la France entière ne tient pas en mémoire."""
    with open(path, "rb") as f:
        while head := f.read(HEAD.size):
            z, x, y, size = HEAD.unpack(head)
            yield (z, x, y), (f.tell(), size)
            f.seek(size, os.SEEK_CUR)


def use(path):
    """Fichier lu par chaque processus de découpe : une fonction, car une méthode de liste agirait sur une copie."""
    ARCHIVE.append(path)


def squeeze(item):
    key, tiles = item
    raw = bytearray()
    with open(ARCHIVE[0], "rb") as f:
        for (z, x, y), (at, n) in sorted(tiles):
            f.seek(at)
            d = f.read(n)
            raw += TILE.pack(z, x, y, len(d)) + d
    return key, zstandard.ZstdCompressor(level=19).compress(bytes(raw)), len(raw), hashlib.sha256(raw).digest()


def regions():
    """Carrés de chaque région : {identifiant: (nom, {(zoom, y, x)})} (regions-carte.py)."""
    out = {}
    with open(REGIONS, encoding="utf-8") as f:
        for r in json.load(f):
            streets = {(12, row[0], x) for row in r["rangees"] for a, b in zip(row[1::2], row[2::2]) for x in range(a, b + 1)}
            out[r["id"]] = (r["nom"], streets | {(9, y >> 3, x >> 3) for _, y, x in streets})
    return out


# Les rues de zoom 14 sont dans les tuiles de zoom 13 : ce qui n'apparaissait qu'au zoom 14
# attend toujours ce zoom, sinon la carte serait illisible au zoom 13.
LATE = {"poi_transit", "highway-name-major", "water_name_point_label", "water_name_line_label"}
LATE_WORDS = ("transit_rail", "path_pedestrian")
LATE_PLACES = ["neighbourhood", "quarter", "isolated_dwelling"]


def restyle(style):
    layers = []
    for layer in style["layers"]:
        # Carte à plat : les bâtiments n'ont plus de hauteur (ReunirZooms.java).
        if layer["id"] == "building-3d":
            continue
        if layer["id"] in LATE or any(w in layer["id"] for w in LATE_WORDS):
            if layer["id"] == "highway-name-major":
                # Les voies rapides gardent leur nom.
                trunk = ["==", ["get", "class"], "trunk"]
                layers.append({**layer, "id": layer["id"] + "-rapides", "minzoom": 13, "maxzoom": 14, "filter": trunk})
            if layer.get("minzoom", 0) < 13:
                layers.append({**layer, "id": layer["id"] + "-loin", "maxzoom": 13})
            layer["minzoom"] = max(14, layer.get("minzoom", 0))
        elif layer["id"] == "label_other":
            late = ["match", ["get", "class"], LATE_PLACES, True, False]
            layers.append({**layer, "id": "label_other-quartiers", "minzoom": 14, "filter": ["all", layer["filter"], late]})
            layer["filter"] = ["all", layer["filter"], ["!", late]]
        elif layer["id"] == "building":
            layer.pop("maxzoom", None)
            layer.setdefault("paint", {}).pop("fill-outline-color", None)
        layers.append(layer)
    style["layers"] = layers


def write(path, data):
    with open(path, "wb") as f:
        f.write(data)


def main(pack, out, version):
    ARCHIVE.append(os.path.join(pack, "auto.tuiles"))
    cells = {}
    sizes = {}
    for (z, x, y), place in places(ARCHIVE[0]):
        cells.setdefault(cell(z, x, y), []).append(((z, x, y), place))
        if z == 13:
            sizes[x, y] = place[1]
    for town, where in TOWNS.items():
        size = sizes.get(tile13(*where), 0)
        if size < 10_000:
            sys.exit(f"::error title=Carte incomplète::{town} : {size} octets.")
    del sizes

    # Le premier fichier garde ce que lit une app V2 ; la suite est le reste de la France.
    zones = regions()
    known = set().union(*(c for _, c in zones.values()))
    first = set().union(*(zones[r][1] for r in FIRST))
    parts = []
    weight = {}
    with Pool(initializer=use, initargs=(ARCHIVE[0],)) as pool:
        for keys in (
            [c for c in cells if c in first or c not in known],
            [c for c in cells if c in known and c not in first],
        ):
            # Triés par rangée : les voisins d'est en ouest se téléchargent d'une seule traite.
            out_file = None
            for key, packed, size, digest in pool.imap(squeeze, ((c, cells[c]) for c in sorted(keys)), 4):
                if out_file is None or parts[-1]["size"] + len(packed) > MAX_FILE:
                    if out_file:
                        out_file.close()
                    suffix = f"-{len(parts) + 1}" if parts else ""
                    parts.append({"name": f"carte-auto{suffix}.{version}.bin", "size": 0, "entries": bytearray()})
                    out_file = open(os.path.join(out, parts[-1]["name"]), "wb")
                part = parts[-1]
                level, y, x = key
                part["entries"] += ENTRY.pack(level, x, y, part["size"], len(packed), size, digest)
                out_file.write(packed)
                part["size"] += len(packed)
                weight[key] = len(packed)
            if out_file:
                out_file.close()
    for part in parts:
        index = bytes(part.pop("entries"))
        index_name = part["name"].removesuffix(".bin") + ".index.zst"
        write(os.path.join(out, index_name), zstandard.ZstdCompressor(level=19).compress(index))
        part["index"] = {"name": index_name, "size": len(index), "sha256": hashlib.sha256(index).hexdigest()}
    for name, wanted in zones.values():
        print(f"{name} : {sum(weight.get(c, 0) for c in wanted) / 1e6:.0f} Mo, {sum(c in weight for c in wanted)} morceaux sur {len(wanted)}")

    # Habillage : nommé par son contenu, pour n'être repris que s'il change.
    style = json.load(open(os.path.join(pack, "style.json")))
    for source in style["sources"].values():
        source.pop("url", None)
        source.update(tiles=["{TUILES}"], encoding="mlt", minzoom=0, maxzoom=13)
    restyle(style)
    write(os.path.join(pack, "style.json"), json.dumps(style, ensure_ascii=False).encode())
    names = sorted(
        os.path.relpath(os.path.join(d, n), pack)
        for d, _, files in os.walk(pack) for n in files if not n.endswith((".pmtiles", ".tuiles"))
    )
    tmp = os.path.join(out, "habillage.zip")
    with zipfile.ZipFile(tmp, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as z:
        for n in names:
            info = zipfile.ZipInfo(n, (2026, 1, 1, 0, 0, 0))
            info.compress_type = zipfile.ZIP_DEFLATED
            z.writestr(info, open(os.path.join(pack, n), "rb").read())
    data = open(tmp, "rb").read()
    digest = hashlib.sha256(data).hexdigest()
    assets_name = f"habillage.{digest[:12]}.zip"
    os.replace(tmp, os.path.join(out, assets_name))

    manifest = {
        "format": FORMAT,
        "version": version,
        "generated_at": datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        **parts[0],
        "assets": {"name": assets_name, "size": len(data), "sha256": digest},
        "attribution": "© OpenMapTiles © contributeurs OpenStreetMap (ODbL) ; style Liberty (OpenFreeMap)",
    }
    if parts[1:]:
        manifest["suite"] = parts[1:]
    write(os.path.join(out, "carte-auto.json"), json.dumps(manifest, ensure_ascii=False, indent=2).encode())
    print(json.dumps(manifest, ensure_ascii=False, indent=2))
    count = {level: sum(1 for c in cells if c[0] == level) for level in (0, 9, 12)}
    print(f"::notice title=Carte automatique::{sum(weight.values()) / 1e6:.0f} Mo en {len(parts)} fichier(s) et {len(cells)} morceaux "
          f"({count[9]} de 50 km, {count[12]} de 6 km), habillage {len(data) / 1e6:.1f} Mo, version {version}")


if __name__ == "__main__":
    main(*sys.argv[1:4])
