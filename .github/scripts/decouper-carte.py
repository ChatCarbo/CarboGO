#!/usr/bin/env python3
"""Découpe la carte en morceaux que l'app prend un par un (OfflineMap.kt).

Usage : decouper-carte.py <pack> <sortie> <version> [ville…]
<pack> contient auto.tuiles (tuiles MLT, ReunirZooms.java), style.json, fonts/ et sprites/.
Les villes sont celles qui doivent s'y trouver : toutes par défaut.

Trois tailles de morceaux, chacun désigné par sa tuile de repère :
- 0/0/0 : la vue d'ensemble, zooms 0 à 8, toujours sur le téléphone ;
- 9/x/y : zooms 9 à 12 d'un carré d'environ 50 km, le long des trajets ;
- 12/x/y : zoom 13 (toutes les rues, que l'app agrandit au-delà) d'un carré d'environ 6 km.

Un morceau est une suite de tuiles « zoom (1 octet), x, y, taille (4 octets), données »,
compressée d'un bloc en zstd : l'app le décompresse une fois, à l'arrivée. Tous les
morceaux se suivent dans carte-auto.<version>.bin, lu par plages d'octets ; l'index
donne leur place, leurs tailles et leur empreinte (SHA-256 du contenu décompressé).
"""
import hashlib
import json
import os
import struct
import sys
import zipfile
from datetime import datetime, timezone
from multiprocessing import Pool

import zstandard

FORMAT = 2
ENTRY = struct.Struct(">BHHQII32s")
TILE = struct.Struct(">BIII")
# Villes réparties sur la carte (tuile au zoom 14) : chacune doit avoir ses rues.
TOWNS = {
    "Paris": (8298, 5636), "Chartres": (8259, 5664), "Tours": (8223, 5736), "Bourges": (8301, 5757),
    "Amiens": (8296, 5564), "Lille": (8331, 5511), "Dunkerque": (8300, 5482), "Rouen": (8242, 5595),
    "Alençon": (8196, 5665), "Cherbourg": (8118, 5582), "Dijon": (8421, 5741), "Nevers": (8335, 5763),
    "Besançon": (8466, 5746), "Belfort": (8504, 5719), "Reims": (8375, 5608), "Chaumont": (8425, 5687),
    "Metz": (8473, 5618), "Strasbourg": (8544, 5656), "Mulhouse": (8526, 5712),
}


def cell(z, x, y):
    if z <= 8:
        return (0, 0, 0)
    level = 9 if z <= 12 else 12
    return (level, y >> (z - level), x >> (z - level))


def squeeze(item):
    key, tiles = item
    raw = b"".join(TILE.pack(z, x, y, len(d)) + d for (z, x, y), d in sorted(tiles))
    return key, zstandard.ZstdCompressor(level=19).compress(raw), len(raw), hashlib.sha256(raw).digest()


def read(path):
    with open(path, "rb") as f:
        while head := f.read(16):
            z, x, y, size = struct.unpack(">4i", head)
            yield (z, x, y), f.read(size)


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


def main(pack, out, version, *towns):
    cells = {}
    sizes = {}
    for (z, x, y), data in read(os.path.join(pack, "auto.tuiles")):
        cells.setdefault(cell(z, x, y), []).append(((z, x, y), data))
        if z == 13:
            sizes[x, y] = len(data)
    for town in towns or TOWNS:
        x, y = TOWNS[town]
        size = sizes.get((x >> 1, y >> 1), 0)
        if size < 20_000:
            sys.exit(f"::error title=Carte incomplète::{town} : {size} octets.")

    # Triés par rangée : les voisins d'est en ouest se téléchargent d'une seule traite.
    name = f"carte-auto.{version}.bin"
    index = bytearray()
    offset = 0
    with open(os.path.join(out, name), "wb") as f, Pool() as pool:
        for (level, y, x), packed, size, digest in pool.imap(squeeze, sorted(cells.items()), 4):
            index += ENTRY.pack(level, x, y, offset, len(packed), size, digest)
            f.write(packed)
            offset += len(packed)
    if offset >= 2**31:
        sys.exit("::error::Plus de 2 Gio : trop gros pour un fichier de release.")

    index = bytes(index)
    packed_index = zstandard.ZstdCompressor(level=19).compress(index)
    index_name = f"carte-auto.{version}.index.zst"
    write(os.path.join(out, index_name), packed_index)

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
        "name": name,
        "size": offset,
        "index": {"name": index_name, "size": len(index), "sha256": hashlib.sha256(index).hexdigest()},
        "assets": {"name": assets_name, "size": len(data), "sha256": digest},
        "attribution": "© OpenMapTiles © contributeurs OpenStreetMap (ODbL) ; style Liberty (OpenFreeMap)",
    }
    write(os.path.join(out, "carte-auto.json"), json.dumps(manifest, ensure_ascii=False, indent=2).encode())
    print(json.dumps(manifest, ensure_ascii=False, indent=2))
    count = {level: sum(1 for c in cells if c[0] == level) for level in (0, 9, 12)}
    print(f"::notice title=Carte automatique::{offset / 1e6:.0f} Mo en {len(cells)} morceaux "
          f"({count[9]} de 50 km, {count[12]} de 6 km), habillage {len(data) / 1e6:.1f} Mo, version {version}")


if __name__ == "__main__":
    main(*sys.argv[1:])
