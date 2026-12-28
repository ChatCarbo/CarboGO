#!/usr/bin/env python3
"""Liste tous les réseaux et toutes les lignes que CarboGO sait lire.

    python3 .github/scripts/lister-reseaux.py out README.md docs/RESEAUX.md

`out` : dossier de `carbogo-builder packs`, avec tous les paquets. Récrit docs/RESEAUX.md et, dans
le README, ce qui est entre « <!-- réseaux --> » et « <!-- /réseaux --> ».
"""
import collections
import datetime
import json
import pathlib
import re
import sqlite3
import sys

# Dans l'ordre des colonnes : (titre, modes de network.sqlite).
MODES = [
    ("Métro", (0,)), ("RER, Transilien", (1, 2)), ("Tram", (3,)), ("Câble", (5,)), ("Bus", (4,)),
    ("Cars", (8,)), ("Bateau", (10,)), ("TER", (6,)), ("Intercités", (7,)), ("TGV, OUIGO", (9,)),
]
GROUPES = [("Métro, RER, tram, câble", (0, 1, 2, 3, 5)), ("Bus et cars", (4, 8)), ("Bateaux", (10,))]
TRAINS = "fr-trains"
# Dans le paquet des trains, mais à part dans le décompte.
COMPAGNIES = ("Trenitalia", "FlixBus", "Corsica Linea")
SANS_RESEAU = {"fr-idfm": "Île-de-France Mobilités"}


def nombre(n):
    return f"{n:,}".replace(",", " ")


def cle(nom):
    """« 2 » avant « 10 »."""
    return [(0, int(p), "") if p.isdigit() else (1, 0, p.lower()) for p in re.split(r"(\d+)", nom) if p]


def lire(dossier):
    """[(identifiant, nom du paquet, {réseau: {mode: [noms de lignes]}})], sans les bus de remplacement."""
    paquets = []
    for p in json.loads((dossier / "manifest.json").read_text(encoding="utf-8"))["packs"]:
        base = dossier / f"network-{p['id'].removeprefix('fr-')}.sqlite"
        with sqlite3.connect(f"file:{base}?mode=ro", uri=True) as db:
            lignes = db.execute("SELECT network, mode, short_name, long_name FROM lines WHERE replacement = 0").fetchall()
        reseaux = collections.defaultdict(lambda: collections.defaultdict(list))
        for reseau, mode, court, long in lignes:
            nom = reseau or SANS_RESEAU.get(p["id"], p["name"])
            # Un train n'a pas de numéro qui parle au voyageur : son parcours.
            train = re.sub(r"^\d+\+?\. ?", "", long) if mode in (6, 7, 9) else ""
            # Bateliers d'Arcachon : « Bateau » tient lieu de numéro.
            sans_numero = court == "Bateau" and long
            reseaux[nom][mode].append(train or sans_numero or court or long)
        paquets.append((p["id"], p["name"], reseaux))
    return paquets


def compte(reseaux, modes):
    return sum(len(r[m]) for r in reseaux.values() for m in modes if m in r)


def texte(nom):
    return " ".join(nom.split()).replace("|", "/").replace("*", r"\*").replace("_", r"\_").replace("<", "‹").replace(">", "›")


def resume(paquets):
    yield "| Région | Réseaux | " + " | ".join(g for g, _ in GROUPES) + " |"
    yield "|---|" + "---:|" * (1 + len(GROUPES))
    regions = [(n, r) for i, n, r in paquets if i != TRAINS]
    for nom, reseaux in regions:
        cases = [compte(reseaux, m) for _, m in GROUPES]
        yield f"| {nom} | {len(reseaux)} | " + " | ".join(nombre(c) if c else "" for c in cases) + " |"
    totaux = [sum(compte(r, m) for _, r in regions) for _, m in GROUPES]
    yield f"| **Total** | **{sum(len(r) for _, r in regions)}** | " + " | ".join(f"**{nombre(t)}**" for t in totaux) + " |"
    for i, _, reseaux in paquets:
        if i == TRAINS:
            autres = {r: reseaux.pop(r) for r in COMPAGNIES if r in reseaux}
            yield (f"\nTrains de toute la France : {compte(reseaux, (6,))} lignes TER, {compte(reseaux, (8,))} lignes de "
                   f"cars TER, {compte(reseaux, (7,))} Intercités, {compte(reseaux, (9,))} TGV INOUI et OUIGO.")
            if autres:
                noms = [f"{r} ({nombre(compte({r: v}, range(11)))} ligne{'s' * (compte({r: v}, range(11)) > 1)})"
                        for r, v in autres.items()]
                yield f"\nAutres compagnies, sur réservation : {', '.join(noms)}."
            reseaux.update(autres)


def detail(paquets, jour):
    yield "# Réseaux et lignes de CarboGO V2\n"
    yield (f"Relevé du {jour:%d/%m/%Y}, tiré des horaires eux-mêmes : une ligne est là si elle circule dans les "
           "quatre semaines qui suivent. Les bus de remplacement ne sont pas comptés.\n")
    yield "Page écrite par `.github/scripts/lister-reseaux.py` : ne pas la modifier à la main.\n"
    yield from resume(paquets)
    for _, nom, reseaux in paquets:
        yield f"\n## {nom}\n"
        for reseau in sorted(reseaux, key=str.casefold):
            n = compte({reseau: reseaux[reseau]}, range(11))
            yield f"<details><summary><b>{texte(reseau)}</b> : {nombre(n)} ligne{'s' * (n > 1)}</summary>\n"
            for titre, modes in MODES:
                noms = sorted({texte(x) for m in modes for x in reseaux[reseau].get(m, [])}, key=cle)
                if noms:
                    yield f"- **{titre}** : {' · '.join(noms)}"
            yield "\n</details>"


def main(dossier, readme, page):
    paquets = lire(pathlib.Path(dossier))
    pathlib.Path(page).write_text("\n".join(detail(paquets, datetime.date.today())) + "\n", encoding="utf-8")
    f = pathlib.Path(readme)
    debut, fin = "<!-- réseaux -->", "<!-- /réseaux -->"
    avant, reste = f.read_text(encoding="utf-8").split(debut)
    _, apres = reste.split(fin)
    f.write_text(avant + debut + "\n" + "\n".join(resume(paquets)) + "\n" + fin + apres, encoding="utf-8")


if __name__ == "__main__":
    main(*sys.argv[1:])
