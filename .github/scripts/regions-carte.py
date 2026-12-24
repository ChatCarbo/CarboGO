#!/usr/bin/env python3
"""Écrit la liste des carrés de carte de chaque région (assets/regions-carte.json).

Usage : regions-carte.py [index décompressé de la carte publiée]

Un carré est une tuile de zoom 12, environ 6 km (decouper-carte.py). Il est à une région
s'il touche l'un de ses départements : un carré de frontière est donc à plusieurs régions.
« rangees » : pour chaque rangée y, des intervalles de x inclus [y, x0, x1, x0, x1...].
« mo » : taille à télécharger. Mesurée dans l'index s'il couvre la région ; sinon estimée.
"""
import json
import math
import os
import struct
import sys

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..")
ENTRY = struct.Struct(">BHHQII32s")
N = 1 << 12
# (identifiant, nom, départements, paquets horaires, taille en Mo). Tailles de la carte à
# plat de toute la France construite le 24/12/2026, pour les régions absentes de l'index donné.
REGIONS = [
    ("ara", "Auvergne-Rhône-Alpes", "01 03 07 15 26 38 42 43 63 69 73 74", ["fr-ara", "fr-lyon"], 205),
    ("bfc", "Bourgogne-Franche-Comté", "21 25 39 58 70 71 89 90", ["fr-bfc"], 121),
    ("bre", "Bretagne", "22 29 35 56", ["fr-bre"], 80),
    ("cvl", "Centre-Val de Loire", "18 28 36 37 41 45", ["fr-cvl"], 84),
    ("cor", "Corse", "2A 2B", ["fr-cor"], 12),
    ("ges", "Grand Est", "08 10 51 52 54 55 57 67 68 88", ["fr-ges"], 112),
    ("hdf", "Hauts-de-France", "02 59 60 62 80", ["fr-hdf", "fr-hdfcars"], 85),
    ("idf", "Île-de-France", "75 77 78 91 92 93 94 95", ["fr-idfm"], 54),
    ("nor", "Normandie", "14 27 50 61 76", ["fr-nor"], 77),
    ("naq", "Nouvelle-Aquitaine", "16 17 19 23 24 33 40 47 64 79 86 87", ["fr-naq"], 185),
    ("occ", "Occitanie", "09 11 12 30 31 32 34 46 48 65 66 81 82", ["fr-occ"], 175),
    ("pdl", "Pays de la Loire", "44 49 53 72 85", ["fr-pdl"], 99),
    ("paca", "Provence-Alpes-Côte d'Azur", "04 05 06 13 83 84", ["fr-paca"], 86),
]


def tile(lat, lon):
    x = (lon + 180) / 360 * N
    y = (1 - math.asinh(math.tan(math.radians(lat))) / math.pi) / 2 * N
    return x, y


def cells(ring):
    pts = [tile(*p) for p in ring]
    out = set()
    edges = list(zip(pts, pts[1:] + pts[:1]))
    for (ax, ay), (bx, by) in edges:
        steps = max(1, math.ceil(math.hypot(bx - ax, by - ay) * 20))
        for i in range(steps + 1):
            f = i / steps
            out.add((int(ay + (by - ay) * f), int(ax + (bx - ax) * f)))
    # Intérieur : les centres de carrés entre deux passages du contour.
    ys = [y for _, y in pts]
    for y in range(int(min(ys)), int(max(ys)) + 1):
        c = y + 0.5
        cuts = sorted(ax + (c - ay) / (by - ay) * (bx - ax) for (ax, ay), (bx, by) in edges if (ay <= c) != (by <= c))
        for a, b in zip(cuts[::2], cuts[1::2]):
            out.update((y, x) for x in range(math.ceil(a - 0.5), math.floor(b - 0.5) + 1))
    return out


def rows(found):
    out = []
    for y in sorted({y for y, _ in found}):
        xs = sorted(x for r, x in found if r == y)
        row = [y]
        for x in xs:
            if len(row) > 1 and row[-1] == x - 1:
                row[-1] = x
            else:
                row += [x, x]
        out.append(row)
    return out


def main(index=None):
    with open(os.path.join(ROOT, "crates/carbogo-builder/src/departements.json"), encoding="utf-8") as f:
        deps = json.load(f)
    size = {}
    if index:
        with open(index, "rb") as f:
            for z, x, y, _, length, _, _ in ENTRY.iter_unpack(f.read()):
                size[z, y, x] = length
    seen, lines = set(), []
    for ident, name, codes, packs, guess in REGIONS:
        codes = codes.split()
        seen.update(codes)
        found = set().union(*(cells(r) for c in codes for r in deps[c]["contours"]))
        have = {(9, y >> 3, x >> 3) for y, x in found} | {(12, y, x) for y, x in found}
        known = [size[k] for k in have if k in size]
        measured = len(known) > 0.9 * len(have)
        if guess is None and not measured:
            sys.exit(f"{name} : ni mesure ni estimation")
        mo = round(sum(known) / 1e6) if measured else guess
        print(f"{name} : {len(found)} carrés, {mo} Mo {'mesurés' if measured else 'estimés'}", file=sys.stderr)
        region = {"id": ident, "nom": name, "paquets": packs, "mo": mo, "mesure": measured, "rangees": rows(found)}
        lines.append(json.dumps(region, ensure_ascii=False, separators=(",", ":")))
    # Pas encore de carte hors ligne outre-mer.
    deps = {d for d in deps if not d.startswith("97")}
    if seen != deps:
        sys.exit(f"Départements sans région : {sorted(deps - seen)}")
    with open(os.path.join(ROOT, "android/app/src/main/assets/regions-carte.json"), "w", encoding="utf-8") as f:
        f.write("[\n" + ",\n".join(lines) + "\n]\n")


main(*sys.argv[1:2])
