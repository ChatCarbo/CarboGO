#!/usr/bin/env python3
"""Compare les facteurs CO₂ de CarboGO aux chiffres publiés par l'ADEME.

    verifier-co2.py crates/carbogo-builder/src/network.rs rapport.md

Deux sources, sans clé :
- Impact CO₂ (impactco2.fr), d'où viennent nos valeurs, sauf la voiture ;
- la Base Carbone (data.ademe.fr), la base officielle : pour chaque mode, le facteur
  valide le plus récent. Ses chiffres peuvent différer un peu de ceux d'Impact CO₂.

Les valeurs de l'ADEME déjà vues sont notées dans MODES. La tâche échoue, et GitHub
prévient par e-mail, si l'une d'elles change, disparaît ou ne se lit plus, ou si nos
facteurs ont changé sans que ce tableau suive. Rien n'est modifié : après examen,
corriger CO2_FACTORS ou noter ici la nouvelle valeur.
"""
import json
import re
import sys
import time
import urllib.parse
import urllib.request
from typing import NamedTuple

IMPACT = "https://impactco2.fr/api/v1/thematiques/ecv/4"
BASE = "https://data.ademe.fr/data-fair/api/v1/datasets/base-carboner/lines"
ID, STATUT = "Identifiant_de_l'élément", "Statut_de_l'élément"
NOM, ATTRIBUT, UNITE = "Nom_base_français", "Nom_attribut_français", "Unité_français"
CATEGORIE, DATE, TOTAL = "Code_de_la_catégorie", "Date_de_modification", "Total_poste_non_décomposé"


class Mode(NamedTuple):
    nom: str
    carbogo: float          # notre facteur, g/km
    slug: str               # nom dans Impact CO₂
    impact: float | None    # valeur d'Impact CO₂ déjà vue, g/km ; None : absent
    base: float | None      # valeur de la Base Carbone déjà vue, g/km ; None : pas de facteur
    categorie: str = ""     # fin de la catégorie de la Base Carbone
    base_nom: str = ""
    attribut: str | None = None
    unite: str = "kgCO2e/passager.km"


IDF = "Métro, tramway, RER, transilien (Ile de France)"
MOTEUR = "Autobus - Autocar > Par type de motorisation"
# Valeurs de l'ADEME relevées le 26/12/2026.
MODES = {
    # Notre valeur est celle de la Base Carbone. Impact CO₂ : diesel moyenne, une seule personne à bord. Base Carbone : voiture moyenne,
    # tous trajets, par passager.
    "car": Mode("Voiture", 160.0, "voiturethermique", 255.65, 160.0,
                "Par usage (courte distance, longue distance, mixte) - toutes motorisations",
                "Voiture moyenne", "Mixte"),
    "bus": Mode("Bus", 122.0, "busthermique", 122.42, 122.0, MOTEUR, "Autobus", "Gazole"),
    # Impact CO₂ n'a pas de bateau. Donnée de 2009, la seule valide pour une navette en métropole.
    "boat": Mode("Bateau (navette)", 64.3, "", None, 64.3, "Transport de personnes > Fluvial", "Navette fluviale"),
    # Aucun ferry de métropole valide : la navette entre les deux îles de Mayotte, la plus proche.
    "ferry": Mode("Bateau en mer", 310.0, "", None, 310.0, "Maritime > DOM COM", "Navette inter-îles",
                  "Petit Terre-Grande Terre"),
    "coach": Mode("Autocar", 37.56, "autocar", 37.56, 37.6, MOTEUR, "Autocar", "Gazole"),
    "ter": Mode("TER", 27.69, "ter", 27.69, 27.7, "France continentale > TER", "TER"),
    "ebike": Mode("Vélo électrique", 11.0, "veloelectrique", 10.95, 11.0,
                  "Routier > Deux roues", "Vélo", "à assistance électrique", "kgCO2e/km"),
    "rail": Mode("RER, Transilien", 9.78, "rer", 9.78, 9.78, IDF, "RER et transilien"),
    "intercites": Mode("Intercités", 8.98, "intercites", 8.98, 7.5,
                       "France continentale > Intercités", "Intercités"),
    "metro": Mode("Métro", 4.44, "metro", 4.44, 4.42, IDF, "Métro"),
    "tram": Mode("Tram, câble", 4.28, "tramway", 4.28, 4.21, IDF, "Tramway"),
    "tgv": Mode("TGV, OUIGO", 2.93, "tgv", 2.93, 2.93, "France continentale > TGV", "TGV"),
    "bike": Mode("Vélo", 0.17, "velo", 0.17, None),
}
HORS_ADEME = {"fart_litre"}


def lire(url, essais=4):
    for i in range(essais):
        try:
            q = urllib.request.Request(url, headers={"User-Agent": "controle-co2/1"})
            with urllib.request.urlopen(q, timeout=60) as r:
                return json.load(r)
        except (OSError, ValueError):
            if i == essais - 1:
                raise
            time.sleep(10 * (i + 1))


def nos_facteurs(source):
    bloc = re.search(r"CO2_FACTORS[^=]*=\s*&\[(.*?)\n\];", source, re.S)
    if not bloc:
        raise ValueError("CO2_FACTORS introuvable")
    # Les lignes en commentaire ne comptent pas.
    code = re.sub(r"//.*", "", bloc[1])
    return {k: float(v) for k, v in re.findall(r'\("(\w+)",\s*([\d.]+)\)', code)}


def lire_impact():
    return {d["slug"]: d["ecv"] * 1000 for d in lire(IMPACT)["data"]}


def lire_base():
    champs = [ID, STATUT, NOM, ATTRIBUT, UNITE, CATEGORIE, DATE, TOTAL, "Type_Ligne"]
    d = lire(BASE + "?" + urllib.parse.urlencode({
        "size": 10000, "qs": f"{CATEGORIE}:Transport*personnes*", "select": ",".join(champs)}))
    if len(d["results"]) < d["total"]:
        raise ValueError(f"{len(d['results'])} lignes lues sur {d['total']}")
    return [r for r in d["results"]
            if r["Type_Ligne"] == "Elément" and r[STATUT].startswith("Valide")]


def dans_base(lignes, m):
    """Le facteur valide le plus récent du mode : (g/km, identifiant), ou None."""
    r = [r for r in lignes
         if r[CATEGORIE].endswith(m.categorie) and r.get(NOM) == m.base_nom
         and r[UNITE] == m.unite and (m.attribut is None or r.get(ATTRIBUT) == m.attribut)]
    if not r:
        return None
    r = max(r, key=lambda r: (r[DATE], int(r[ID])))
    return r[TOTAL] * 1000, r[ID]


def proche(a, b):
    return abs(a - b) < 0.006


def nombre(v):
    return f"{v:.2f}".rstrip("0").rstrip(".").replace(".", ",")


def comparer(facteurs, impact, base):
    """`impact` et `base` valent None si la source ne répond pas. Rend (lignes, alertes)."""
    lignes, alertes = [], []
    for cle in facteurs.keys() - MODES.keys() - HORS_ADEME:
        alertes.append(f"{cle} : nouveau facteur, à ajouter à MODES dans verifier-co2.py")
    for cle, m in MODES.items():
        if cle not in facteurs:      # la V1 n'a ni TGV, ni Intercités, ni autocar
            continue
        if not proche(facteurs[cle], m.carbogo):
            alertes.append(f"{m.nom} : CarboGO utilise {nombre(facteurs[cle])} g/km, "
                           f"verifier-co2.py attend {nombre(m.carbogo)}")
        cases = []
        for source, lue, vu in (
            ("Impact CO₂", impact and (impact.get(m.slug), None), m.impact),
            ("Base Carbone", None if base is None else dans_base(base, m) or (None, None), m.base),
        ):
            if vu is None:
                cases.append("absent")
            elif lue is None:
                cases.append("non lu")
            elif lue[0] is None:
                cases.append("**disparu**")
                alertes.append(f"{m.nom} : plus de valeur dans {source} ({nombre(vu)} g/km avant)")
            elif proche(lue[0], vu):
                cases.append(nombre(lue[0]))
            else:
                cases.append(f"**{nombre(lue[0])}** (avant : {nombre(vu)})")
                alertes.append(f"{m.nom} : {source} passe de {nombre(vu)} à {nombre(lue[0])} g/km"
                               + (f" (facteur {lue[1]})" if lue[1] else ""))
        lignes.append(f"| {m.nom} | {nombre(facteurs[cle])} | {cases[0]} | {cases[1]} |")
    return lignes, alertes


def main(source, rapport):
    with open(source, encoding="utf-8") as f:
        facteurs = nos_facteurs(f.read())
    lues, pannes = [], []
    for nom, lecture in (("Impact CO₂", lire_impact), ("Base Carbone", lire_base)):
        try:
            lues.append(lecture())
        except (OSError, ValueError, KeyError) as e:
            lues.append(None)
            pannes.append(f"{nom} ne se lit pas : {e!r}")
    lignes, alertes = comparer(facteurs, *lues)
    alertes += pannes
    with open(rapport, "w", encoding="utf-8") as f:
        print("## Chiffres CO₂ de l'ADEME\n", file=f)
        print("\n".join(f"- ⚠️ {a}" for a in alertes) or "Aucun changement.", file=f)
        print("\n| Transport (g de CO₂e par voyageur et par km) | CarboGO | Impact CO₂ | Base Carbone |"
              "\n|---|---|---|---|", file=f)
        print("\n".join(lignes), file=f)
    for a in alertes:
        print(f"::warning::{a}")
    return 1 if alertes else 0


if __name__ == "__main__":
    sys.exit(main(*sys.argv[1:]))
