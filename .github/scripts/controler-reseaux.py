#!/usr/bin/env python3
"""Contrôle tous les réseaux de regions.toml auprès de sources officielles.

    controler-reseaux.py rapport.md [réseau…]

1. transport.data.gouv.fr, le point d'accès national de l'État : le fichier de chaque
   réseau y est-il encore proposé, jusqu'à quel jour, et le validateur du site y
   trouve-t-il des erreurs graves ?
2. Le temps réel publié par le réseau lui-même (temps-reel.json) : les courses qu'il
   annonce en ce moment sont-elles dans les horaires, le même jour et à la même heure ?

Le premier contrôle ne prouve pas que les horaires sont justes : ce sont les mêmes
fichiers. Le second les confronte au système du réseau, pour les courses du moment.
Un problème ne fait pas échouer la tâche : il est dans le rapport et en avertissement.
"""
import collections
import concurrent.futures
import csv
import datetime as dt
import fnmatch
import io
import json
import os
import re
import statistics
import sys
import tempfile
import tomllib
import urllib.request
import zipfile
import zoneinfo

API = "https://transport.data.gouv.fr/api/datasets"
ARCHIVE = "https://transport-data-gouv-fr-resource-history-prod.cellar-c2.services.clever-cloud.com/"
RACINE = os.path.join(os.path.dirname(os.path.abspath(__file__)), "../../horaires-v2/crates/carbogo-builder")
# Un paquet couvre 14 jours : un fichier qui s'arrête avant laisse des jours sans horaires.
FENETRE = 14
# Erreurs du validateur qui peuvent fausser un trajet ; les autres touchent la présentation.
GRAVES = {
    "NegativeTravelTime": "heures qui reculent", "NegativeStopDuration": "départ avant l'arrivée",
    "MissingCoordinates": "arrêts sans position", "InvalidCoordinates": "positions fausses",
    "UnusableTrip": "courses inutilisables", "InvalidReference": "références cassées",
    "UnloadableModel": "fichier illisible", "MissingId": "identifiants absents",
    "DuplicateObjectId": "identifiants en double",
}
# Temps réel : une course est concordante si son heure est à moins de ECART de l'horaire,
# ou, quand le réseau donne son retard, si l'heure moins le retard y est à une minute près.
ECART = 15 * 60
MIN_COURSES = 5
SEUIL = 0.8
PERIME = 15 * 60
TRAIN = re.compile(r"OCE[A-Z]+(\d+)")


def lire(url, essais=3):
    for i in range(essais):
        try:
            q = urllib.request.Request(url, headers={"User-Agent": "controle-horaires/1"})
            with urllib.request.urlopen(q, timeout=60) as r:
                return r.read()
        except OSError:
            if i == essais - 1:
                raise


# ---------------------------------------------------------------- 1. fiche officielle

def fiche(flux, ressources, aujourdhui):
    """Date de fin et problèmes relevés sur transport.data.gouv.fr."""
    if not flux.get("dataset"):
        return None, ["pas sur transport.data.gouv.fr (fichier pris chez le réseau)"]
    r = ressources.get(flux["resource"])
    if not r:
        return None, ["fichier retiré du site : regions.toml est à corriger"]
    problemes = []
    if not r.get("is_available", True):
        problemes.append("fichier injoignable à sa source")
    m = r.get("metadata") or {}
    fin = m.get("end_date") and dt.date.fromisoformat(m["end_date"])
    if fin and fin < aujourdhui:
        problemes.append(f"horaires périmés depuis le {fin:%d/%m/%Y}")
    elif fin and (fin - aujourdhui).days < FENETRE - 1:
        problemes.append(f"horaires publiés jusqu'au {fin:%d/%m/%Y} seulement")
    elif not fin:
        problemes.append("pas de date de fin sur le site")
    for code, n in (m.get("issues_count") or {}).items():
        if code in GRAVES:
            problemes.append(f"{GRAVES[code]} ({n})")
    return fin, problemes


# ---------------------------------------------------------------- 2. temps réel

def champs(b):
    """Champs d'un message protobuf : (numéro, valeur)."""
    i = 0

    def varint():
        nonlocal i
        v = d = 0
        while True:
            o = b[i]
            i += 1
            v |= (o & 127) << d
            if o < 128:
                return v
            d += 7
            if d > 63:
                raise ValueError("pas du GTFS-RT")
    while i < len(b):
        cle = varint()
        t = cle & 7
        if t == 0:
            yield cle >> 3, varint()
        elif t == 2:
            n = varint()
            if i + n > len(b):
                raise ValueError("fichier coupé")
            yield cle >> 3, b[i:i + n]
            i += n
        elif t in (1, 5):
            i += 8 if t == 1 else 4
        else:
            raise ValueError("pas du GTFS-RT")


def evenement(b):
    c = dict(champs(b))
    retard = c.get(1)
    # int32 négatif : écrit sur 64 bits.
    return c.get(2) or None, retard - (1 << 64) if retard is not None and retard >> 63 else retard


def courses_en_direct(corps):
    """Heure du fichier et, par course suivie : (id, jour AAAAMMJJ ou None, [(rang, arrêt, heure, retard)])."""
    heure, courses = None, []
    for n, v in champs(corps):
        if n == 1:
            heure = dict(champs(v)).get(3)
        elif n == 2:
            maj = next((x for k, x in champs(v) if k == 3), None)
            if maj is None:
                continue
            ident, jour, relation, arrets = "", None, 0, []
            for k, x in champs(maj):
                if k == 1:
                    t = dict(champs(x))
                    ident = t.get(1, b"").decode()
                    jour = t.get(3, b"").decode() or None
                    relation = t.get(4, 0)
                elif k == 2:
                    a = dict(champs(x))
                    e = a.get(3) or a.get(2)
                    if e and not a.get(5):
                        arrets.append((a.get(1), a.get(4, b"").decode(), 3 in a, *evenement(e)))
            # Courses ajoutées ou supprimées : rien à comparer aux horaires.
            if ident and relation == 0:
                courses.append((ident, jour, arrets))
    return heure, courses


def table(z, nom):
    chemin = next((n for n in z.namelist() if n.rsplit("/", 1)[-1] == nom), None)
    if chemin:
        with z.open(chemin) as f:
            for l in csv.DictReader(io.TextIOWrapper(f, "utf-8-sig", newline=""), skipinitialspace=True):
                yield {k: (v or "").strip() for k, v in l.items() if k}


def secondes(h):
    a, b, c = h.split(":")
    return int(a) * 3600 + int(b) * 60 + int(c)


def services(z, jours):
    """Services actifs chacun de ces jours (AAAAMMJJ)."""
    semaine = ("monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday")
    actifs = {j: set() for j in jours}
    for l in table(z, "calendar.txt"):
        for j in jours:
            if l["start_date"] <= j <= l["end_date"] and l[semaine[dt.datetime.strptime(j, "%Y%m%d").weekday()]] == "1":
                actifs[j].add(l["service_id"])
    for l in table(z, "calendar_dates.txt"):
        if l["date"] in actifs:
            (actifs[l["date"]].add if l["exception_type"] == "1" else actifs[l["date"]].discard)(l["service_id"])
    return actifs


def comparer(zip_gtfs, corps_rt, garder, train=False, exploitants=(), partage=False):
    """Bilan des courses en direct face aux horaires.

    [partage] : le fichier temps réel contient d'autres réseaux, on ne compte que les courses connues.
    [exploitants] : seuls réseaux pris dans un fichier d'horaires commun, comme dans regions.toml.
    """
    suivies = []
    maintenant = dt.datetime.now(dt.timezone.utc).timestamp()
    for corps in corps_rt:
        heure, courses = courses_en_direct(corps)
        if heure and maintenant - heure > PERIME:
            return {"etat": "fichier temps réel figé"}
        suivies += [c for c in courses if garder(c[0])]
    if not suivies:
        return {"etat": "aucune course suivie à cette heure"}
    cle = (lambda i: (m := TRAIN.match(i)) and m[1]) if train else (lambda i: i)
    voulues = {cle(i) for i, _, _ in suivies} - {None}
    with zipfile.ZipFile(zip_gtfs) as z:
        fuseau = zoneinfo.ZoneInfo(next((a["agency_timezone"] for a in table(z, "agency.txt") if a.get("agency_timezone")), "Europe/Paris"))
        jour = f"{dt.datetime.now(fuseau):%Y%m%d}"
        agences = {a.get("agency_id", ""): a["agency_name"] for a in table(z, "agency.txt")}
        lignes = {l["route_id"] for l in table(z, "routes.txt")
                  if any(fnmatch.fnmatchcase(agences.get(l.get("agency_id", ""), ""), p) for p in exploitants)} if exploitants else None
        actifs = services(z, {j or jour for _, j, _ in suivies})
        trips = collections.defaultdict(list)
        for t in table(z, "trips.txt"):
            if cle(t["trip_id"]) in voulues and (lignes is None or t["route_id"] in lignes):
                trips[cle(t["trip_id"])].append((t["trip_id"], t["service_id"]))
        ids = {t for l in trips.values() for t, _ in l}
        heures = collections.defaultdict(dict)
        for s in table(z, "stop_times.txt") if ids else ():
            if s["trip_id"] in ids and (s.get("departure_time") or s.get("arrival_time")):
                depart, arrivee = s.get("departure_time") or s["arrival_time"], s.get("arrival_time") or s["departure_time"]
                h = heures[s["trip_id"]]
                h[int(s["stop_sequence"])] = h[s["stop_id"]] = (secondes(arrivee), secondes(depart))
    if partage or exploitants:
        suivies = [c for c in suivies if cle(c[0]) in trips]
        if not suivies:
            return {"etat": "aucune course suivie à cette heure"}
    connues = memes = comparees = 0
    ecarts = []
    for ident, j, arrets in suivies:
        possibles = trips.get(cle(ident), [])
        connues += bool(possibles)
        du_jour = [t for t, s in possibles if s in actifs[j or jour]]
        if not du_jour or not arrets:
            continue
        midi = dt.datetime.strptime(j or jour, "%Y%m%d").replace(hour=12, tzinfo=fuseau).timestamp()
        meilleur = None
        for t in du_jour:
            for rang, arret, est_depart, instant, retard in arrets:
                prevu = heures[t].get(arret) or (heures[t].get(rang) if not arret else None)
                if prevu is None or instant is None:
                    continue
                e = instant - (midi - 43200 + prevu[est_depart])
                # Retard annoncé : l'horaire que le réseau a en tête est l'heure moins le retard.
                bon = min(abs(e - retard), abs(e)) <= 60 if retard else abs(e) <= ECART
                if meilleur is None or (bon, -abs(e)) > (meilleur[0], -abs(meilleur[1])):
                    meilleur = (bon, e)
        if meilleur:
            comparees += 1
            memes += meilleur[0]
            ecarts.append(meilleur[1])
    r = {"suivies": len(suivies), "connues": connues, "comparees": comparees, "memes": memes,
         "ecart": statistics.median(ecarts) / 60 if ecarts else None}
    if len(suivies) < MIN_COURSES:
        r["etat"] = "trop peu de courses à cette heure"
    elif connues < SEUIL * len(suivies):
        r["etat"] = "courses absentes des horaires"
    elif comparees < MIN_COURSES:
        r["etat"] = "trop peu d'heures à comparer"
    else:
        r["etat"] = "concordant" if memes >= SEUIL * comparees else "heures différentes"
    return r


def direct(flux, reseau):
    try:
        corps = [lire(u) for u in reseau["flux"]]
    except OSError as e:
        return {"etat": f"temps réel injoignable ({getattr(e, 'code', type(e).__name__)})"}
    try:
        d = json.loads(lire(f"{API}/{flux['dataset']}"))
        versions = [h for h in d["history"] if h["resource_id"] == flux["resource"] and h["payload"].get("format") == "GTFS"
                    and h["payload"]["permanent_url"].startswith(ARCHIVE)]
        url = max(versions, key=lambda h: h["inserted_at"])["payload"]["permanent_url"]
        with tempfile.TemporaryFile() as f:
            f.write(lire(url))
            debut = re.compile(reseau["debut"]) if reseau.get("debut") else None
            return comparer(f, corps, lambda i: not debut or debut.match(i), reseau.get("train", False),
                            flux.get("agencies", ()), reseau["partage"])
    except (OSError, ValueError, KeyError, IndexError, zipfile.BadZipFile) as e:
        return {"etat": f"contrôle impossible ({type(e).__name__} : {e})"}


def reseaux_en_direct(flux, liste):
    """Réseaux temps réel d'un flux, comme FeedList.locate dans l'app."""
    if flux["source"] == "sncf":
        return [{"nom": flux["name"], "flux": [liste["trains"]], "train": True}]
    prefixe = flux.get("prefix", "").rstrip(":")
    if prefixe:
        return [liste["reseaux"][prefixe]] if prefixe in liste["reseaux"] else []
    # Sans préfixe, ce sont les identifiants qui disent le réseau.
    return [d for d in liste["debuts"] if flux["name"] in d["nom"]]


# ---------------------------------------------------------------- rapport

def ligne_direct(r):
    if "suivies" not in r:
        return r["etat"]
    e = f", écart médian {r['ecart']:+.0f} min" if r["ecart"] is not None else ""
    return f"{r['etat']} : {r['connues']} courses sur {r['suivies']} dans nos horaires, {r['memes']} heures sur {r['comparees']} conformes{e}"


def main():
    if len(sys.argv) < 2:
        sys.exit(__doc__)
    sortie, seulement = sys.argv[1], sys.argv[2:]
    with open(f"{RACINE}/regions.toml", "rb") as f:
        flux = [(p["id"], x) for p in tomllib.load(f)["pack"] for x in p["feed"]]
    if seulement:
        flux = [(p, x) for p, x in flux if any(s.lower() in x["name"].lower() for s in seulement)]
    with open(f"{RACINE}/temps-reel.json", encoding="utf-8") as f:
        liste = json.load(f)
    ressources = {r["id"]: r for d in json.loads(lire(API)) for r in d["resources"]}
    aujourdhui = dt.datetime.now(zoneinfo.ZoneInfo("Europe/Paris")).date()
    fiches = [(p, x, *fiche(x, ressources, aujourdhui)) for p, x in flux]
    usages = collections.Counter(u for r in [*liste["reseaux"].values(), *liste["debuts"]] for u in r["flux"])
    taches = [(p, x, {**r, "partage": any(usages[u] > 1 for u in r["flux"])}) for p, x in flux for r in reseaux_en_direct(x, liste)]
    # Trois à la fois : les gros fichiers se lisent en mémoire.
    with concurrent.futures.ProcessPoolExecutor(3) as ex:
        directs = list(ex.map(direct, [x for _, x, _ in taches], [r for *_, r in taches]))

    sains = [f for f in fiches if not f[3]]
    etats = collections.Counter(r["etat"].split(" (")[0] for r in directs)
    md = ["## Contrôle de tous les réseaux", "", f"{dt.datetime.now(zoneinfo.ZoneInfo('Europe/Paris')):%d/%m/%Y à %H:%M}, {len(flux)} fichiers d'horaires.", "",
          f"- **transport.data.gouv.fr** : {len(sains)} sans problème, {len(fiches) - len(sains)} à regarder.",
          f"- **Temps réel des réseaux** ({len(directs)} suivis) : " + ", ".join(f"{n} « {e} »" for e, n in etats.most_common()) + ".",
          "", "La fiche officielle dit si le fichier est disponible, à jour et bien formé, pas si chaque heure est juste. "
          "Le temps réel confronte les courses du moment au système du réseau lui-même.",
          "", "### À regarder sur transport.data.gouv.fr", "", "| Paquet | Réseau | Problème |", "|---|---|---|"]
    md += [f"| {p} | {x['name']} | {' ; '.join(pb)} |" for p, x, _, pb in sorted(fiches, key=lambda f: (f[2] or dt.date.max)) if pb]
    md += ["", "### Temps réel des réseaux", "", "| Paquet | Réseau | Résultat |", "|---|---|---|"]
    ordre = lambda t: (t[1]["etat"] == "concordant", t[1]["etat"])
    md += [f"| {p} | {r['nom']} | {ligne_direct(d)} |" for (p, _, r), d in sorted(zip(taches, directs), key=ordre)]
    with open(sortie, "w", encoding="utf-8") as f:
        f.write("\n".join(md) + "\n")
    print("\n".join(md[:7]))
    fin = [x["name"] for _, x, _, pb in fiches if any("horaires p" in b for b in pb)]
    if fin:
        print(f"::warning title=Horaires bientôt finis::{len(fin)} réseaux : {', '.join(fin)}")
    mauvais = [r["nom"] for (*_, r), d in zip(taches, directs) if d["etat"] in ("heures différentes", "courses absentes des horaires")]
    if mauvais:
        print(f"::warning title=Temps réel différent des horaires::{', '.join(mauvais)}")
    print(f"::notice title=Contrôle des réseaux::{len(sains)} fiches sur {len(fiches)} sans problème, {etats['concordant']} réseaux sur {len(directs)} concordants en temps réel")


if __name__ == "__main__":
    main()
