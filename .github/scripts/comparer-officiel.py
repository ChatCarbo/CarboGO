#!/usr/bin/env python3
"""Compare les trajets de CarboGO à ceux d'un calculateur officiel.

    comparer-officiel.py idfm|sncf|grenoble trajets.jsonl rapport.md

trajets.jsonl vient de l'exemple `tirage` de carbogo-core. Pour chaque trajet, on compare
l'heure d'arrivée la plus tôt des deux côtés, sur les horaires prévus (sans temps réel).
Le rapport détaille les écarts ; un écart ne fait pas échouer la tâche.

- idfm : PRIM (Île-de-France Mobilités), clé dans PRIM_KEY ;
- sncf : API SNCF, clé dans SNCF_KEY ;
- grenoble : Mobilités M, sans clé.
"""
import collections
import datetime as dt
import http.client
import json
import os
import statistics
import sys
import time
import urllib.parse
import urllib.request

ECART = 5  # minutes tolérées de part et d'autre
PAUSE = 0.35  # secondes entre deux demandes
ESSAIS = 5
# Mêmes réglages que l'app : 75 m/min, 1 km à vol d'oiseau (x 1,3) jusqu'à l'arrêt.
VITESSE = 1.25  # m/s
MARCHE_S = 1040
# Au-delà, un trajet officiel demande une marche que CarboGO ne propose pas : écarté.
MARCHE_MAX_MIN = 20
# CarboGO n'a que l'heure à la minute ; les calculateurs donnent des secondes.
EPOQUE = dt.date(1970, 1, 1)


class Refus(Exception):
    """Clé refusée ou quota épuisé : inutile de continuer."""


class Serveur:
    """Une seule connexion, gardée ouverte : certains serveurs refusent les ouvertures trop fréquentes."""

    def __init__(self, url, entetes):
        self.url = urllib.parse.urlsplit(url)
        self.entetes = {"Accept": "application/json", "User-Agent": "comparaison-itineraires/1", **entetes}
        self.lien = None

    def ouvrir(self):
        mandataire = urllib.request.getproxies().get("https")
        if mandataire:
            m = urllib.parse.urlsplit(mandataire)
            self.lien = http.client.HTTPSConnection(m.hostname, m.port, timeout=20)
            self.lien.set_tunnel(self.url.hostname, 443)
        else:
            self.lien = http.client.HTTPSConnection(self.url.hostname, timeout=20)

    def lire(self, params):
        chemin = self.url.path + "?" + urllib.parse.urlencode(params, doseq=True)
        for essai in range(ESSAIS):
            try:
                if not self.lien:
                    self.ouvrir()
                self.lien.request("GET", chemin, headers=self.entetes)
                r = self.lien.getresponse()
                corps = r.read()
            except (OSError, http.client.HTTPException):
                self.lien.close()
                self.lien = None
                if essai == ESSAIS - 1:
                    raise
                time.sleep(1 + essai)
                continue
            if r.status in (401, 403, 429):
                raise Refus(f"le calculateur répond {r.status}")
            if r.status in (200, 404):  # 404 de Navitia : aucun trajet, ou point hors du réseau
                return json.loads(corps)
            if essai == ESSAIS - 1:
                raise ValueError(f"réponse {r.status}")
            time.sleep(1 + essai)


def minutes(instant, jour):
    """Minutes depuis minuit du jour demandé."""
    return (instant - dt.datetime.combine(jour, dt.time())).total_seconds() / 60


def navitia(url, entetes):
    serveur = Serveur(url, entetes)

    def demander(t, jour):
        r = serveur.lire({
            "from": f"{t['de']['lon']:.6f};{t['de']['lat']:.6f}",
            "to": f"{t['a']['lon']:.6f};{t['a']['lat']:.6f}",
            "datetime": f"{jour:%Y%m%d}T{t['minutes'] // 60:02}{t['minutes'] % 60:02}00",
            "data_freshness": "base_schedule",
            "first_section_mode[]": "walking",
            "last_section_mode[]": "walking",
            "walking_speed": VITESSE,
            "max_walking_duration_to_pt": MARCHE_S,
            "min_nb_journeys": 5,
        })
        code = r.get("error", {}).get("id")
        if code and code not in ("no_solution", "no_origin", "no_destination", "no_origin_nor_destination"):
            raise ValueError(f"{code} : {r['error'].get('message', '')}")
        lu = lambda s: minutes(dt.datetime.strptime(s, "%Y%m%dT%H%M%S"), jour)
        trajets = []
        for j in r.get("journeys", []):
            etapes = [{
                "ligne": s["display_informations"].get("code") or s["display_informations"].get("label"),
                "de": s["from"]["name"], "a": s["to"]["name"],
                "depart": lu(s["departure_date_time"]), "arrivee": lu(s["arrival_date_time"]),
            } for s in j["sections"] if s["type"] in ("public_transport", "on_demand_transport")]
            marche = max((s["duration"] / 60 for s in j["sections"] if s.get("mode") == "walking"), default=0)
            demande = any(s["type"] == "on_demand_transport" for s in j["sections"])
            trajets.append({"depart": lu(j["departure_date_time"]), "arrivee": lu(j["arrival_date_time"]), "etapes": etapes,
                            "marche": marche, "demande": demande})
        return trajets
    return demander


def otp(url):
    serveur = Serveur(url, {})

    def demander(t, jour):
        r = serveur.lire({
            "fromPlace": f"{t['de']['lat']:.6f},{t['de']['lon']:.6f}",
            "toPlace": f"{t['a']['lat']:.6f},{t['a']['lon']:.6f}",
            "date": f"{jour:%Y-%m-%d}",
            "time": f"{t['minutes'] // 60:02}:{t['minutes'] % 60:02}",
            "mode": "WALK,TRANSIT",
            "walkSpeed": VITESSE,
            "maxWalkDistance": 1300,
            "numItineraries": 6,
            "ignoreRealtimeUpdates": "true",
        })
        code = r.get("error", {}).get("message")
        if code and code not in ("PATH_NOT_FOUND", "NO_TRANSIT_TIMES", "LOCATION_NOT_ACCESSIBLE", "TOO_CLOSE"):
            raise ValueError(code)

        def lu(ms, decalage):
            local = dt.datetime.fromtimestamp((ms + decalage) / 1000, dt.timezone.utc).replace(tzinfo=None)
            return minutes(local, jour)
        trajets = []
        for i in (r.get("plan") or {}).get("itineraries", []):
            d = i["legs"][0].get("agencyTimeZoneOffset", 0)
            etapes = [{
                "ligne": e.get("routeShortName") or e.get("route"), "de": e["from"]["name"], "a": e["to"]["name"],
                "depart": lu(e["startTime"], d), "arrivee": lu(e["endTime"], d),
            } for e in i["legs"] if e["mode"] not in ("WALK", "BICYCLE", "CAR")]
            marche = max((e["duration"] / 60 for e in i["legs"] if e["mode"] == "WALK"), default=0)
            demande = any(e.get(r) in ("mustPhone", "coordinateWithDriver")
                          for e in i["legs"] for r in ("boardRule", "alightRule"))
            trajets.append({"depart": lu(i["startTime"], d), "arrivee": lu(i["endTime"], d), "etapes": etapes,
                            "marche": marche, "demande": demande})
        return trajets
    return demander


def source(nom):
    def cle(variable):
        if not os.environ.get(variable):
            sys.exit(f"{variable} absente : ajouter ce secret au dépôt")
        return os.environ[variable]
    if nom == "idfm":
        return "Île-de-France Mobilités (PRIM)", navitia(
            "https://prim.iledefrance-mobilites.fr/marketplace/v2/navitia/journeys", {"apikey": cle("PRIM_KEY")})
    if nom == "sncf":
        return "SNCF", navitia(
            "https://api.sncf.com/v1/coverage/sncf/journeys", {"Authorization": cle("SNCF_KEY")})
    if nom == "grenoble":
        return "Mobilités M (Grenoble)", otp("https://data.mobilites-m.fr/api/routers/default/plan")
    sys.exit(f"calculateur inconnu : {nom}")


def meilleur(trajets, minutes_depart):
    """Le trajet en transports qui arrive le plus tôt, sans partir avant l'heure demandée.

    Côté officiel, on écarte ce que CarboGO ne propose pas exprès : les lignes sur
    réservation et les longues marches.
    """
    bons = [t for t in trajets if t["etapes"] and t["depart"] >= minutes_depart - 1
            and not t.get("demande") and t.get("marche", 0) <= MARCHE_MAX_MIN]
    return min(bons, key=lambda t: (t["arrivee"], -t["depart"]), default=None)


def classer(nous, eux):
    if not nous and not eux:
        return "aucun"
    if not nous:
        return "absent"
    if not eux:
        return "seul"
    e = nous["arrivee"] - eux["arrivee"]
    return "tard" if e > ECART else "tot" if e < -ECART else "egal"


def heure(m):
    m = int(m)
    return f"{m // 60 % 24:02}:{m % 60:02}"


def decrire(t):
    if not t:
        return "aucun trajet"
    etapes = " ; ".join(f"**{e['ligne']}** {e['de']} → {e['a']} ({heure(e['depart'])}-{heure(e['arrivee'])})" for e in t["etapes"])
    return f"{heure(t['depart'])} → {heure(t['arrivee'])} : {etapes}"


TITRES = {
    "egal": f"Même arrivée, à {ECART} min près",
    "tard": f"CarboGO arrive plus de {ECART} min après",
    "absent": "CarboGO ne trouve rien, le calculateur officiel si",
    "tot": f"CarboGO arrive plus de {ECART} min avant",
    "seul": "Seul CarboGO trouve un trajet",
    "aucun": "Aucun trajet des deux côtés",
}


def rapport(titre, resultats, erreurs, lignes):
    connues = {l.upper() for l in lignes}
    n = len(resultats)
    md = [f"## CarboGO comparé à {titre}", "", f"{n} trajets comparés, {len(erreurs)} demandes en erreur.",
          f"Ne comptent pas : lignes officielles sur réservation, marches de plus de {MARCHE_MAX_MIN} min. Le calculateur officiel "
          "préfère parfois un trajet plus confortable au plus rapide : arriver avant lui n'est pas forcément une erreur.", ""]
    md += ["| Résultat | Trajets | Part |", "|---|---|---|"]
    for k, nom in TITRES.items():
        c = sum(r["verdict"] == k for r in resultats)
        md.append(f"| {nom} | {c} | {100 * c / n if n else 0:.0f} % |")
    ecarts = [r["nous"]["arrivee"] - r["eux"]["arrivee"] for r in resultats if r["nous"] and r["eux"]]
    if ecarts:
        md += ["", f"Écart d'arrivée médian : {statistics.median(ecarts):+.0f} min."]
    # De quoi remplir `compared` dans regions.toml : la ligne du calculateur n'a pas ce nom de réseau.
    couverts = collections.Counter(
        reseau for r in resultats if r["verdict"] == "egal"
        for reseau in {e.get("reseau") or "Île-de-France" for e in r["nous"]["etapes"]})
    if couverts:
        md += ["", "Réseaux de nos trajets de même arrivée : "
               + ", ".join(f"{nom} ({c})" for nom, c in couverts.most_common()) + "."]
    for k in ("absent", "tard", "tot", "seul"):
        cas = [r for r in resultats if r["verdict"] == k]
        if not cas:
            continue
        if k in ("tard", "tot"):
            cas.sort(key=lambda r: -abs(r["nous"]["arrivee"] - r["eux"]["arrivee"]))
        md += ["", f"### {TITRES[k]}", ""]
        for r in cas:
            t = r["trajet"]
            ecart = f" ({r['nous']['arrivee'] - r['eux']['arrivee']:+.0f} min)" if r["nous"] and r["eux"] else ""
            md.append(f"- **{t['de']['nom']} → {t['a']['nom']}**, {r['jour']:%d/%m} à {heure(t['minutes'])}{ecart}, "
                      f"`{t['de']['lat']:.5f} {t['de']['lon']:.5f} {t['a']['lat']:.5f} {t['a']['lon']:.5f}`")
            md.append(f"  - CarboGO : {decrire(r['nous'])}")
            md.append(f"  - Officiel : {decrire(r['eux'])}")
            absentes = sorted({str(e["ligne"]) for e in (r["eux"] or {"etapes": []})["etapes"]
                               if str(e["ligne"]).upper() not in connues})
            if absentes:
                md.append(f"  - Lignes sans ce nom dans nos horaires : {', '.join(absentes)}")
    if erreurs:
        md += ["", "### Demandes en erreur", ""] + [f"- {e}" for e in erreurs[:20]]
    return "\n".join(md) + "\n"


def main():
    if len(sys.argv) != 4:
        sys.exit(__doc__)
    titre, demander = source(sys.argv[1])
    with open(sys.argv[2], encoding="utf-8") as f:
        entete, *trajets = map(json.loads, f)
    resultats, erreurs = [], []
    for t in trajets:
        jour = EPOQUE + dt.timedelta(days=t["jour"])
        try:
            eux = demander(t, jour)
        except Refus as e:
            erreurs.append(f"arrêt : {e}")
            break
        except (OSError, http.client.HTTPException, ValueError, KeyError) as e:
            erreurs.append(f"{t['de']['nom']} → {t['a']['nom']} : {type(e).__name__} {e}")
            continue
        finally:
            time.sleep(PAUSE)
        nous, eux = meilleur(t["trajets"], t["minutes"]), meilleur(eux, t["minutes"])
        resultats.append({"trajet": t, "jour": jour, "nous": nous, "eux": eux, "verdict": classer(nous, eux)})
    md = rapport(titre, resultats, erreurs, entete["lignes"])
    with open(sys.argv[3], "w", encoding="utf-8") as f:
        f.write(md)
    print(md)
    n = {k: sum(r["verdict"] == k for r in resultats) for k in TITRES}
    print(f"::notice title=Comparaison {titre}::{len(resultats)} trajets : {n['egal']} pareils, "
          f"{n['tard']} plus tard, {n['absent']} introuvables chez nous, {n['tot']} plus tôt, {n['seul']} trouvés par nous seuls")
    # Plus d'une demande sur quatre en erreur : le contrôle n'a rien prouvé.
    if len(erreurs) * 4 > len(trajets) or not resultats:
        sys.exit("trop de demandes en erreur")


if __name__ == "__main__":
    main()
