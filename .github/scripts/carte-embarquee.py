#!/usr/bin/env python3
"""Carte de l'Île-de-France livrée dans l'app : carte-embarquee.py <dossier>.

Reprend dans la release « carte-auto-v2 » les morceaux de la zone de la V1 (les mêmes que
MapBox.IDF, MapCells.kt) et les range dans un fichier PMTiles. MapLibre le lit directement
dans l'APK : rien n'est téléchargé ni copié au premier lancement.
"""
import gzip
import hashlib
import io
import json
import math
import os
import struct
import sys
import urllib.request
import zipfile
from multiprocessing import Pool

import zstandard
from pmtiles.tile import Compression, TileType, zxy_to_tileid
from pmtiles.writer import Writer

BASE = os.environ.get("CARTE_URL", "https://github.com/ChatCarbo/CarboGO/releases/download/carte-auto-v2")
SOUTH, WEST, NORTH, EAST = 47.915, 1.079, 49.505, 3.631  # MapBox.IDF
ENTRY = struct.Struct(">BHHQII32s")
TILE = struct.Struct(">BIII")


def fetch(name, start=None, end=None):
    request = urllib.request.Request(f"{BASE}/{name}", headers={"User-Agent": "CarboGO"})
    if start is not None:
        request.add_header("Range", f"bytes={start}-{end - 1}")
    with urllib.request.urlopen(request, timeout=120) as r:
        data = r.read()
    if start is not None and len(data) != end - start:
        sys.exit("::error title=Carte embarquée::plage incomplète")
    return data


def checked(data, sha256):
    if hashlib.sha256(data).hexdigest() != sha256:
        sys.exit("::error title=Carte embarquée::fichier abîmé")
    return data


def column(lon, zoom):
    return math.floor((lon + 180) / 360 * (1 << zoom))


def row(lat, zoom):
    return math.floor((1 - math.asinh(math.tan(math.radians(lat))) / math.pi) / 2 * (1 << zoom))


def zone():
    cells = {(0, 0, 0)}
    for z in (9, 12):
        for x in range(column(WEST, z), column(EAST, z) + 1):
            for y in range(row(NORTH, z), row(SOUTH, z) + 1):
                cells.add((z, x, y))
    return cells


def tiles(job):
    packed, size, sha256 = job
    raw = checked(zstandard.ZstdDecompressor().decompress(packed, max_output_size=size), sha256)
    out, at = [], 0
    while at < len(raw):
        z, x, y, n = TILE.unpack_from(raw, at)
        at += TILE.size
        # Sans date : même carte, même fichier.
        out.append((zxy_to_tileid(z, x, y), gzip.compress(raw[at:at + n], 9, mtime=0)))
        at += n
    return out


def main(out):
    os.makedirs(out, exist_ok=True)
    manifest = json.loads(fetch("carte-auto.json"))
    if manifest["format"] != 2:
        sys.exit("::error title=Carte embarquée::format inconnu")
    index = zstandard.ZstdDecompressor().decompress(fetch(manifest["index"]["name"]), max_output_size=manifest["index"]["size"])
    checked(index, manifest["index"]["sha256"])
    wanted = zone()
    slots = sorted(e[3:] for e in ENTRY.iter_unpack(index) if e[:3] in wanted)
    # Morceaux voisins regroupés en une demande, 32 Mo au plus.
    runs = []
    for slot in slots:
        if runs and runs[-1][-1][0] + runs[-1][-1][1] == slot[0] and slot[0] + slot[1] - runs[-1][0][0] <= 32_000_000:
            runs[-1].append(slot)
        else:
            runs.append([slot])
    jobs = []
    for run in runs:
        start = run[0][0]
        data = fetch(manifest["name"], start, run[-1][0] + run[-1][1])
        jobs += [(data[o - start:o - start + n], size, sha.hex()) for o, n, size, sha in run]
    with Pool() as pool:
        found = sorted(t for part in pool.imap_unordered(tiles, jobs, 4) for t in part)

    path = os.path.join(out, "carte.pmtiles")
    with open(path, "wb") as f:
        writer = Writer(f)
        for tile_id, data in found:
            writer.write_tile(tile_id, data)
        e7 = lambda v: int(v * 10_000_000)
        writer.finalize({
            "tile_type": TileType.MLT, "tile_compression": Compression.GZIP,
            "min_zoom": 0, "max_zoom": 13, "center_zoom": 10,
            "min_lon_e7": e7(WEST), "min_lat_e7": e7(SOUTH), "max_lon_e7": e7(EAST), "max_lat_e7": e7(NORTH),
            "center_lon_e7": e7(2.3522), "center_lat_e7": e7(48.8566),
        }, {"name": "CarboGO", "attribution": manifest["attribution"], "vector_layers": []})

    assets = zipfile.ZipFile(io.BytesIO(checked(fetch(manifest["assets"]["name"]), manifest["assets"]["sha256"])))
    assets.extractall(out)
    with open(os.path.join(out, "version.txt"), "w") as f:
        f.write(manifest["version"])
    size = os.path.getsize(path)
    if size < 80_000_000 or len(jobs) < 800:
        sys.exit(f"::error title=Carte embarquée::incomplète : {size} octets, {len(jobs)} morceaux")
    print(f"::notice title=Carte embarquée::{size / 1e6:.0f} Mo, {len(found)} tuiles, {len(jobs)} morceaux, version {manifest['version']}")


if __name__ == "__main__":
    main(sys.argv[1])
