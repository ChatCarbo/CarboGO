# Spécifications techniques CarboGO v2 — Grand Bassin Parisien

**Statut** : Cadrage V2, révisé après l'audit des flux ([audit-flux-gtfs.md](audit-flux-gtfs.md))  
**Auteur** : ChatCarbo (Jérôme)  
**Date** : 19 décembre 2026  

---

## 1. Objectif & Vision

Étendre CarboGO au-delà de l'Île-de-France en couvrant les **5 régions limitrophes** (le *Grand Bassin Parisien*), afin de répondre aux besoins des navetteurs et des trajets inter-régionaux autour de Paris tout en conservant une architecture **100 % hors ligne, sobre, sans pisteur et compatible F-Droid**.

### Principes directeurs
* **Un seul dépôt, une seule application** : pas de forks par région. Le cœur Rust (`carbogo-raptor`, `carbogo-builder`) et l'application Android restent uniques.
* **Île-de-France facultative** (V2.5, décision du 24/12/2026) : seuls les trains sont toujours installés. L'Île-de-France devient une région comme les autres, ajoutée au premier besoin ; une fois là, elle reste en tête de la fusion (ses noms, ses numéros et le forfait Navigo font foi). Un téléphone qui passe de la V1 ou de la V2 à la V2.5 la garde. Ce point remplace le suivant.
* **Toutes les régions d'office** (V2, décision du 24/12/2026) : l'Île-de-France, les trains du Bassin et les cars des 5 régions limitrophes sont toujours installés, sans réglage. Ils restent des paquets séparés, pour les licences et pour isoler les pannes.
* **Un train n'existe qu'une fois** : tous les trains (TER, Intercités) viennent d'un seul flux, le GTFS national SNCF. Les paquets régionaux ne contiennent que les cars et les bus.
* **Source unique Open Data** : tous les flux sont pris dans l'archive de `transport.data.gouv.fr` (fichier déjà validé, versions précédentes conservées).
* **Isolation des pannes en CI** : si le GTFS d'une région est temporairement cassé ou mal formé lors du build hebdomadaire, il ne doit pas bloquer la publication des autres paquets.

---

## 2. Périmètre et flux retenus

L'audit du 19/12/2026 a vérifié chaque flux sur transport.data.gouv.fr et mesuré les paquets avec `carbogo-builder` (fenêtre de 14 jours, période scolaire).

| ID paquet | Contenu | Flux (transport.data.gouv.fr) | Taille mesurée |
| :--- | :--- | :--- | :--- |
| `fr-idfm` | **Île-de-France** *(socle V1)* : Métro, RER, Transilien, Tram, Bus, et TER coupés en bordure | IDFM | 10,7 Mo |
| `fr-trains` | **Trains du Bassin** : TER et Intercités des 5 régions et de l'IDF, de bout en bout | Réseau SNCF TGV, Intercités et TER (GTFS national) | 0,5 Mo (mesuré le 23/12) |
| `fr-cvl` | **Centre-Val de Loire** : cars Rémi et tous les réseaux urbains de la région | Rémi + un flux par réseau | 1,6 Mo |
| `fr-hdf` | **Hauts-de-France (villes)** : tous les réseaux urbains, dont Ilévia (Lille) | Un flux par réseau | 2,2 Mo |
| `fr-hdfcars` | **Hauts-de-France (cars interurbains)** : Oise, Aisne, Nord, Pas-de-Calais, Somme | Flux de la Région, par département | 1,2 Mo |
| `fr-nor` | **Normandie** : cars Nomad et tous les réseaux urbains | Nomad Car + un flux par réseau ; agrégat normand pour Caen, Alençon, Bayeux, Saint-Lô et Bagnoles-de-l'Orne | 1,9 Mo |
| `fr-bfc` | **Bourgogne-Franche-Comté** : cars Mobigo et tous les réseaux urbains | Mobigo régional + un flux par réseau | 1,6 Mo |
| `fr-ges` | **Grand Est** : cars Fluo et tous les réseaux urbains | Fluo régional + un flux par réseau | 3,8 Mo |

**V2.5, toute la France métropolitaine** (24/12/2026). `fr-trains` couvre tout le pays, trams-trains de Nantes et de Mulhouse compris. Huit paquets s'ajoutent, sept régions et Lyon, mesurés sur 28 jours :

| ID paquet | Contenu | Taille mesurée |
| :--- | :--- | :--- |
| `fr-trains` | **Trains de toute la France** : TER, Intercités, TGV, trams-trains | 1,2 Mo |
| `fr-pdl` | **Pays de la Loire** : cars Aléop et 16 réseaux urbains, dont Naolib (Nantes) | 2,3 Mo |
| `fr-bre` | **Bretagne** : cars BreizhGo et 24 réseaux urbains, dont STAR (Rennes) | 2,4 Mo |
| `fr-naq` | **Nouvelle-Aquitaine** : cars de la Région et une quarantaine de réseaux, dont TBM (Bordeaux) | 3,8 Mo |
| `fr-occ` | **Occitanie** : cars liO et une trentaine de réseaux, dont Tisséo (Toulouse) et TaM (Montpellier) | 3,8 Mo |
| `fr-ara` | **Auvergne-Rhône-Alpes** : Cars Région et une soixantaine de réseaux, dont TAG (Grenoble), sans Lyon | 4,6 Mo |
| `fr-paca` | **Provence-Alpes-Côte d'Azur** : ZOU ! et une trentaine de réseaux, dont Marseille et Nice | 4,9 Mo |
| `fr-cor` | **Corse** : cars, Bastia, Ajaccio ; sans les trains | 0,1 Mo |
| `fr-lyon` | **Lyon et le Rhône** : TCL, à part à cause de la Licence Mobilités ; compte Grand Lyon requis (secrets GitHub) | 1,5 Mo (14 jours) |

**Outre-mer** : cinq paquets, `fr-reu` (0,9 Mo), `fr-mtq` (0,6), `fr-glp` (0,3), `fr-guf` (0,1) et `fr-myt` (moins de 0,1). Les horaires sont en heure locale : l'app passe à l'heure du lieu de départ (`Territory.kt`). Pas encore de carte hors ligne ni de temps réel outre-mer.

Écartés, avec la raison en commentaire dans `regions.toml` : bateaux de Martinique, téléphérique Papang (un rythme, pas d'horaires), trains de Corse (fichier arrêté au 9 mars 2026, vérifié chaque lundi), C'Bus à Châteaubriant (licence absente), bateaux, navettes d'été et flux périmés. La ligne Marseille – Toulon – Nice, qui n'est pas dans le flux SNCF, vient du flux ZOU !.

Tailles des paquets de région : 28 jours à partir du 24/12/2026, mesurées le 23/12/2026. La liste exacte des réseaux est dans `crates/carbogo-builder/regions.toml`.

Règles de choix des flux :
* **Un flux par réseau.** Les agrégats régionaux perdent parfois un réseau entier (aucun bus au Havre ni à Troyes le 12/01/2027). On ne les utilise que pour un réseau qui n'a pas de flux utilisable, avec le filtre `agencies`.
* **Twisto (Caen)** est pris dans l'agrégat normand, publié sous Licence Ouverte 2.0 : son propre flux n'indique pas de licence.
* **Mobigo et Fluo** : on prend le flux de la Région, sans les flux départementaux, qui le doublent.
* La liste a été comparée le 23/12/2026 à celle du projet [Transitous](https://github.com/public-transport/transitous) (CC0). Restent hors des paquets : les flux scolaires, le transport à la demande par zone (GTFS-Flex), les navettes d'été et les ferries.

Flux écartés :
* **Flux TER régionaux** (Hauts-de-France, agrégats Normandie et Grand Est) : ils doublent le GTFS national SNCF.
* **TGV** : réservation obligatoire, ils sont exclus de `fr-trains`. De même les OUIGO (classiques compris), ICE, Lyria, Intercités de nuit, cars à réservation. Les trams-trains de Nantes et d'Alsace-Moselle, écartés en V2, sont gardés depuis la V2.5.
* Les Intercités de jour sont gardés, mais Paris – Clermont et Paris – Limoges – Toulouse sont à réservation obligatoire ([SNCF Connect](https://www.sncf-connect.com/intercites)) : leurs lignes portent `reservation = 1`, que l'app devra afficher.

Points à surveiller (23/12/2026) :
* **Licence des cars des Hauts-de-France** : ✅ **ODbL**, vérifié le 24/12/2026 sur les fiches Géo2France de la Région ([Oise](https://www.geo2france.fr/geonetwork/srv/api/records/bb2704d2-4bc9-491b-9fce-84d1be4ed05c), [Aisne](https://www.geo2france.fr/geonetwork/srv/api/records/e3ac67b5-75db-4990-9076-d59bd5c4aa26), [Nord](https://www.geo2france.fr/geonetwork/srv/api/records/86792931-6b81-4a05-b2a5-7b41695aeadd), [Pas-de-Calais](https://www.geo2france.fr/geonetwork/srv/api/records/1ad26741-322b-4906-9869-a7f21dd14375), [Somme](https://www.geo2france.fr/geonetwork/srv/api/records/b01a1325-2863-4727-9ca7-c86e121bf412)). transport.data.gouv.fr affiche « non spécifiée ». `fr-hdfcars` cite la Région Hauts-de-France et reste sous ODbL.
* **Fins de validité proches** : une vingtaine de réseaux n'ont pas encore publié leurs horaires au-delà du 31/12/2026 au 03/01/2027 (Dunkerque, Lens-Béthune, Compiègne, Nevers, Auxerre, Chalon, Sens…). Ces flux sont facultatifs : le paquet se construit sans eux, avec une alerte.

> **Ordre de déploiement recommandé** : valider d'abord toute la chaîne technique sur `fr-trains` + `fr-cvl` en pilote (Chartres → Paris-Montparnasse), puis activer les 4 autres régions par configuration.

---

## 3. Architecture des paquets de données

Le `manifest.json` publié chaque semaine sur GitHub Releases évolue pour exposer une liste de paquets indépendants, chacun avec son propre `dataset_id` et ses dates de validité.

### Exemple de `manifest.json` v2
Un seul paquet est montré ; les autres ont la même forme. Chaque fichier garde ses empreintes, que l'app vérifie, et son nom publié contient la version et le début de l'empreinte.
```json
{
  "version": "2027.01.11",
  "schema_version": 2,
  "generated_at": "2027-01-11T03:40:00Z",
  "packs": [
    {
      "id": "fr-cvl",
      "name": "Centre-Val de Loire (Rémi, Filibus, Linéad, Amelys, TAO)",
      "required": false,
      "depends_on": ["fr-trains"],
      "format": 3,
      "version": "20270111-14",
      "dataset_id": "36f680dcd8c493e4",
      "valid_from": "2027-01-11",
      "valid_until": "2027-01-24",
      "files": {
        "network": {
          "name": "network-cvl.sqlite",
          "size": 3076096,
          "sha256": "…",
          "compressed_name": "network-cvl.sqlite.20270111-14-32b54a53.zst",
          "compressed_size": 623337,
          "compressed_sha256": "…"
        },
        "timetable": { "name": "timetable-cvl.bin", "…": "…" }
      },
      "size_bytes": 1102872,
      "attribution": ["Région Centre-Val de Loire (JVMalin), ODbL", "…"]
    }
  ]
}
```

Le flux d'Île-de-France Mobilités est sous **Licence Mobilités** : `fr-idfm` cite la source et reste sous cette licence. Les flux SNCF, Rémi, Linéad et les cars des Hauts-de-France sont sous **ODbL** : les paquets qui en dérivent doivent citer la source et rester sous cette licence. L'app affiche `attribution`.

### Poids
* Mesuré : chaque paquet régional de cars pèse entre **0,02 et 1,2 Mo** compressé. `fr-trains` pèse moins de 1 Mo.
* Le Bassin Parisien complet pèse environ **13 Mo** avec l'Île-de-France (environ 2 Mo sans elle).
* Le vrai poste lourd est la carte hors ligne (`carte-idf` : 276 Mo), voir 5.3.

---

## 4. Jonctions inter-réseaux

Pour permettre des itinéraires de bout en bout (ex. *Chartres → Paris-Montparnasse*, *Beauvais → La Défense*, *Sens → Gare de Lyon*), le moteur relie les arrêts physiques partagés entre paquets.

### Constat de l'audit
* Un TER Chartres → Montparnasse ne change pas à Rambouillet : les vraies jonctions sont les **gares parisiennes** et toutes les gares où un train régional croise le réseau IDFM.
* Le GTFS IDFM contient déjà **2 459 courses TER coupées en bordure** : Sens, Laroche-Migennes, Chartres, Châteaudun, Montargis, Évreux, Dreux, Vernon, Creil, Beauvais, Crépy-en-Valois, Château-Thierry.

### Jonctions automatiques
* Une gare SNCF (`StopArea:OCE<UIC>`) est reliée à la gare IDFM de même nom située à moins de **150 m**. L'audit retrouve ainsi 22 gares sur 22, gares parisiennes comprises (de 33 à 142 m).
* Les arrêts de cars régionaux sont reliés aux gares voisines par la même règle (distance + marche à pied), comme les correspondances « dans une même gare » que fait déjà `carbogo-builder`.
* Règle écrite le 23/12 (`carbogo-core/src/merge.rs`) : une gare SNCF à 150 m au plus d'une gare ferrée du socle (centre ou quais), avec un mot du nom en commun, est **la même gare**. 60 gares sur 60, aucune fausse jonction. Le TER y reprend les temps de correspondance que donne IDFM ; les autres sont estimés à pied (3 min au moins).
* Entre réseaux différents, deux arrêts sont reliés à pied à 400 m au plus si l'un est une gare, 200 m sinon.
* `junctions.toml` ne sert qu'aux **exceptions** : forcer ou interdire une jonction, corriger un temps de correspondance. Aucune n'est nécessaire à ce jour : le fichier n'existe pas encore.
* Les jonctions sont décrites par des **identifiants texte stables** (`stop_id`, code UIC), jamais par des index, pour qu'une mise à jour d'un paquet ne casse pas celles d'un autre.

### Dédoublonnage des TER
* Quand `fr-trains` est installé, les TER IDFM coupés sont retirés au profit du train complet.
* Vérifié le 23/12 sur 14 jours : les 4 000 passages (numéro, jour) de TER du flux IDFM se retrouvent tous dans le flux SNCF.
* La clé est le **numéro de train et le jour** (table `train_numbers` des paquets) : `trip_short_name` côté IDFM (ex. 891205), `trip_headsign` côté SNCF.
* Sans `fr-trains`, l'app garde les TER IDFM tels quels (comportement V1).

### Stratégie technique dans `carbogo-raptor`
* Chaque paquet conserve ses identifiants et index denses locaux (`station_idx`, `line_idx`) : pas besoin de recompiler `fr-idfm` lorsqu'une région change.
* **Fusion sur le téléphone** : quand l'utilisateur coche, met à jour ou supprime un paquet, l'app fusionne les paquets actifs en un seul `timetable.bin` local (quelques secondes, en Rust), avec les jonctions et sans les TER en double. RAPTOR reste inchangé et garde son `mmap` unique.
* Une table de correspondance (paquet, index local) ↔ index fusionné est conservée pour le temps réel, les favoris et l'affichage.

---

## 5. Évolutions techniques par brique

### 5.1. `carbogo-builder` (Pipeline GitHub Actions)
* Fichier déclaratif `regions.toml` : pour chaque paquet, **plusieurs flux** (l'Oise en a 4, plus les réseaux urbains) désignés par leur identifiant de ressource transport.data.gouv.fr, avec un filtre facultatif par départements ou par réseau.
* **Téléchargement** depuis l'archive de transport.data.gouv.fr (`history[].permanent_url`) plutôt que depuis les serveurs d'origine : un seul hôte, un fichier validé, et les versions précédentes disponibles.
* **Classification par source** : le produit SNCF (TER, Intercités, TGV, car TER…) se lit dans le `stop_id`, course par course ; une même ligne TER mêle des trains et des cars, qui deviennent deux lignes. Modes ajoutés : Intercités et Autocar.
* **Tolérance aux pannes** : la construction prend moins de 2 s par flux. Un seul job traite tous les paquets l'un après l'autre et note les échecs, puis écrit le manifeste une seule fois. Ça évite que plusieurs jobs écrivent dans la même release. En cas d'échec, on garde le paquet précédent, et une **alerte** se déclenche s'il lui reste moins de 7 jours de validité. Un paquet expiré est retiré du manifeste.
* **Normalisation rurale** :
  * **Circuits scolaires retirés** des paquets, sans réglage dans l'app ni tri ville par ville. Une ligne est retirée si elle a le type 712 ou un nom de circuit (« Scolaire », « Circuit »…). Une ligne qui porte seulement le nom d'un établissement n'est retirée que si elle a au plus 6 courses le jour le plus chargé et aucune le week-end. Les listes `school` et `not_school` de `regions.toml` corrigent les erreurs. Quelques circuits peuvent rester : c'est accepté.
  * **Arrêts mal renseignés** : une zone sans coordonnées prend la moyenne de ses arrêts, des coordonnées inversées sont remises à l'endroit, et un arrêt inconnu ne retire que la course concernée.
  * Gestion stricte des exceptions `calendar_dates.txt` (vacances scolaires zones B et C, jours de marché). Les mesures de taille se font hors vacances, car l'offre de cars y est divisée par deux.

### 5.2. `carbogo-realtime` (Temps réel)
* **Île-de-France (`fr-idfm`)** : conserve le relais Cloudflare existant vers **PRIM / SIRI Lite**.
* **Trains (`fr-trains`)** : GTFS-RT national SNCF (trip updates, alertes). Le flux couvre toute la France et se met à jour toutes les 2 minutes. Le téléphone le télécharge directement (environ 130 Ko).
* **Cars régionaux** : GTFS-RT disponible pour Rémi, l'agrégat normand et plusieurs réseaux de l'Oise (Corolis, AXO, TIC). Rien pour Mobigo et Fluo sur ces départements.
* **Réseaux urbains** (relevé du 24/12/2026) : 72 réseaux des cinq régions répondent avec des identifiants de course identiques à ceux des horaires. Liste, et réseaux écartés avec leur raison, dans `relay/src/flux.js`. Licences : celles des horaires (Licence Ouverte 2.0 ou ODbL), les flux étant sur les mêmes fiches.
* **Lecture** (depuis le 26/12/2026) : le téléphone demande le fichier de chaque réseau au réseau lui-même et n'y décode que les courses du trajet (`RegionalFeeds.kt`, `GtfsRt.kt`, liste dans `assets/temps-reel.json`). Le relais ne sert qu'à compresser les fichiers de plus de 200 Ko que leur réseau envoie sans les compresser (`/flux`, `relay-essai/`).
* **Rapprochement** : par `trip_id` exact ; par numéro de train et jour pour la SNCF, dont les identifiants changent à chaque version des horaires.
* En V2.0, tous les nouveaux paquets fonctionnent en **horaires théoriques 100 % hors ligne**. Le GTFS-RT est activé en V2.1. Sans temps réel, l'app le dit et garde l'horaire prévu.
* **Pas encore repris** : info trafic des régions (alertes GTFS-RT), réseaux en SIRI seulement (Strasbourg, Besançon, Dunkerque, Montbéliard, Chartres).

### 5.3. Application Android (`android/`)
* **Régions** : aucun réglage, tout est installé. La liste à cocher des premiers essais a été retirée le 24/12/2026.
* **Badge tarifaire** : adapter la logique du badge « Hors forfait Navigo » pour afficher le nom du réseau régional concerné (*Rémi*, *Nomad*, *Mobigo*, *Fluo*, *TER*).
* **Calcul CO₂** : ajouter les facteurs ADEME manquants dans `network.sqlite`, notamment *Autocar interurbain thermique* et *TER* distinct du Transilien.
* **Carte (MapLibre)** : la carte IDF pèse déjà 276 Mo. Depuis le 24/12/2026, plus de carte à choisir : l'app garde seule les morceaux autour de la position, des trajets et des favoris (release `carte-auto-v2`, voir la spécification, « Carte »).

---

## 6. Feuille de route de mise en œuvre

1. **Prérequis** : V1 publiée sur GitHub Releases. ChatCarbo a lancé la V2 le 23/12/2026 sans attendre F-Droid.
2. **Audit des flux** : ✅ fait le 19/12/2026 ([audit-flux-gtfs.md](audit-flux-gtfs.md)). À refaire chaque trimestre et à la rentrée de septembre (fin de validité de la plupart des flux).
3. **`carbogo-builder`** (✅ écrit le 23/12/2026 pour `fr-idfm`, `fr-trains` et `fr-cvl` ; publication prête dans `paquets.yml`, active seulement une fois la V2 dans `main`) : `regions.toml`, téléchargement depuis l'archive transport.data.gouv.fr, classification TER / Intercités / Autocar, paquets `network-<id>.sqlite` et `timetable-<id>.bin`, job CI unique avec repli et alerte.
4. **Jonctions et dédoublonnage** (✅ écrit le 23/12/2026) : jonctions automatiques, `junctions.toml` d'exceptions, retrait des TER IDFM en double. Tests Rust : Chartres → Paris-Montparnasse en un seul train, Beauvais → La Défense, Sens → Gare de Lyon.
5. **Fusion sur le téléphone** (✅ écrite le 23/12/2026, moins d'une seconde sur ordinateur) : fusion des paquets actifs en un `timetable.bin` local. Le socle garde ses numéros, ceux des autres paquets sont décalés : la table `packs` de `network.sqlite` garde ces décalages.
6. **Interface Android** (✅ première version le 23/12/2026) : nom du réseau et réservation sur chaque étape, facteurs CO₂. Carte hors ligne automatique autour de la position et des trajets. Depuis le 24/12/2026 : aucun réglage. L'Île-de-France et les trains sont toujours installés ; une région s'ajoute seule dès qu'un trajet, un favori ou la position mène à moins de 2 km d'un de ses arrêts, et reste ensuite. La liste des arrêts de chaque région (`files.stops` du manifeste, environ 0,8 Mo en tout) est toujours sur le téléphone : elle dit quelle région installer et complète la recherche. Depuis la V2.5, l'Île-de-France s'ajoute de la même façon (sa liste est dans le champ `stops` du paquet, que la V2 ignore). L'APK publié embarque l'Île-de-France, les trains et ces listes ; la version F-Droid les télécharge au premier lancement ; l'APK d'essai embarque tout.
7. **Déploiement progressif** : `fr-trains` + `fr-cvl` dans le premier APK de test, puis `fr-hdf`, `fr-nor`, `fr-bfc` et `fr-ges` (✅ paquets écrits le 23/12/2026, en test interne).
8. **V2.1** (✅ écrite le 24/12/2026, en test) : temps réel GTFS-RT via le relais.
