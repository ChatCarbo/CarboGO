<p align="center"><img src="docs/logo.png" alt="Logo CarboGO" width="160"></p>

# CarboGO

**Vos trajets en Île-de-France, CO₂ économisé.**

Spécification à jour (fonctions, données, choix techniques, feuille de route) :
[docs/SPECIFICATION.md](docs/SPECIFICATION.md).
Cadrage de la V2 Grand Bassin Parisien : [docs/v2/SPECIFICATION-V2.md](docs/v2/SPECIFICATION-V2.md).

Application Android gratuite, rapide et sobre pour se déplacer dans toute
l'Île-de-France (zones Navigo 1 à 5, Transilien compris). Les itinéraires sont
calculés sur le téléphone, sans réseau, avec le CO₂ économisé par rapport à la
voiture. L'app n'a ni statistiques, ni collecte de
données, ni services Google.

<p align="center">
  <img src="docs/captures/telephone-rapide.jpg" alt="Onglet Rapide : Gare Montparnasse vers Gare de Lyon en 21 min" width="200">
  <img src="docs/captures/telephone-detail.jpg" alt="Détail du trajet : arrêts et heures de passage, affluence, placement dans la rame" width="200">
</p>
<p align="center">
  <img src="docs/captures/01-accueil.png" alt="Accueil : favoris et CO₂ économisé" width="160">
  <img src="docs/captures/03-confort.png" alt="Onglet Confort et feuille « Le plus écolo »" width="160">
  <img src="docs/captures/04-ecolo.png" alt="Onglet Écolo : vélo et trajets mixtes" width="160">
  <img src="docs/captures/06-co2.png" alt="Mon CO₂ : bilan par mois" width="160">
  <img src="docs/captures/07-succes.png" alt="Succès" width="160">
</p>

<sub>En haut, l'app sur un téléphone le 21/12/2026 (Gare Montparnasse → Gare de Lyon).
En bas, captures de la version du 18/12/2026 (Nation → Gare Montparnasse, un lundi à
8 h 40), calculées par l'app sur les vrais horaires IDFM. L'historique de CO₂ et les
succès sont des données d'exemple ; le Vélib n'était pas joignable pendant la capture.
Pour refaire celles du bas : [Captures d'écran](#captures-décran).</sub>

## Fonctions

**Déjà dans l'app**

- Tous les itinéraires possibles : métro, RER, Transilien, TER, tram, câble et tous les
  bus, plus la marche, le vélo et le Vélib.
- Trois onglets de recherche, avec « Partir à » ou « Arriver à » un jour et une heure
  modifiables. Un trajet n'apparaît que dans un seul onglet :
  - Rapide : le temps de trajet le plus court parmi les départs des 20 prochaines
    minutes ;
  - Confort : les trajets avec moins de correspondances, ou au moins 3 min de marche
    en moins, que le plus rapide ; l'onglet n'apparaît que s'il y en a ;
  - Écolo : à pied, à vélo (12 km/h) ou en Vélib, puis les trajets mixtes (vélo
    personnel ou marche jusqu'à une gare, puis transports, avec 30 min au plus de vélo
    et de marche en tout, 2 min comptées pour garer le vélo).
  Une feuille « Le plus écolo » signale le trajet en transport qui émet le moins de
  CO₂. Chaque trajet se compare au premier de la liste : « + 6 min mais − 85 % de CO₂ »
  ou « + 7 min · 2× plus de CO₂ ». Les trajets qui empruntent une ligne interrompue
  passent à la fin, et les contournements évitent toutes les lignes interrompues.
  Un trajet battu sur tous les plans (départ, arrivée, correspondances, marche, CO₂)
  n'est pas proposé.
- Tout le panneau des résultats défile ; sa poignée l'agrandit pour masquer la carte.
- Prochains passages : un appui sur la ligne d'une étape (ou « Prochains passages »)
  affiche les départs suivants de cette ligne et leur heure d'arrivée, comme dans
  Citymapper.
- Détail d'un trajet : un double tap (ou « Voir les arrêts ») sur une étape en véhicule
  affiche tous les arrêts avec leur heure de passage, recalée sur le temps réel quand un
  retard est annoncé au départ ; pendant le trajet, les arrêts passés sont grisés.
- CO₂ économisé par rapport à la voiture sur chaque trajet, calculé hors ligne avec
  les facteurs d'émission de l'ADEME (Base Empreinte). Compteur gardé uniquement sur
  le téléphone, bilan par mois et par an avec des équivalences du quotidien.
- Litres de prout (option, désactivée par défaut) : une unité ludique, avec la vache
  qui pète, pour compter le CO₂ évité. Par convention de jeu, le prout compte comme du méthane pur, et un litre
  vaut : 0,668 g de méthane à 20 °C × PRG100 27,0 (rapport AR6 du GIEC,
  [GHG Protocol](https://ghgprotocol.org/sites/default/files/2024-08/Global-Warming-Potential-Values%20%28August%202024%29.pdf)),
  soit environ 18 g de CO₂e. Aucune source ne mesure le volume d'un pet de vache.
  Compteur de prout du jour face à la voiture et six succès (Petite vache, Vache verte,
  Reine des prés, Troupeau, Pâturage sans moteur, Mois au vert).
- Lignes, modes et gares à éviter, pour une recherche ou de façon permanente. Une
  gare évitée n'est même pas traversée.
- Choix des stations de départ et d'arrivée sur la carte. Un appui long sur la carte
  en fait une destination.
- Recherche de gares (sans accents) et d'adresses (Géoplateforme IGN), autour de moi
  avec les prochains départs, favoris (Maison, Travail, trajets).
- Gares Transilien hors Île-de-France marquées « hors forfait Navigo ». Chaque
  trajet dit s'il est « couvert par le forfait Navigo » ; sinon le badge nomme la
  première gare hors forfait où il passe (montée, gares desservies ou descente), d'après
  les zones tarifaires du GTFS. Ce n'est pas la grille tarifaire officielle.
- Export et import (en test) : dans Réglages, favoris, éléments à éviter, réglages,
  compteur de CO₂ et succès partent dans un fichier JSON choisi avec le sélecteur de
  fichiers d'Android (aucune permission). Les gares y sont notées par leurs zones
  d'arrêt IDFM et les lignes par leur identifiant, pour rester valables d'un paquet
  horaires à l'autre. L'import ajoute aux données du téléphone sans rien effacer et
  reprend les réglages du fichier. La clé PRIM personnelle n'est jamais exportée.
- Marche guidée (en test) : position en direct sur la carte pendant « Y aller », vrai
  chemin piéton dans les rues (service d'itinéraire de la Géoplateforme IGN, gratuit,
  sans clé), recalculé si l'on s'en écarte de plus de 40 m. Les 200 derniers chemins
  restent en cache sur le téléphone ; sans réseau, la ligne droite reste affichée.
- Temps réel (en test) : état du prochain départ (« à l'heure », « retardé 22:50 »,
  « supprimé ») et prochains passages en direct sur chaque étape ; pastilles « i »
  orange (perturbé) ou rouge (interrompu) sur les lignes, écran « État du trafic »
  avec le message officiel IDFM, et trajet de contournement proposé en tête de liste
  quand une ligne est interrompue. Par le [relais gratuit](relay/README.md), ou avec sa
  propre clé PRIM (Réglages → Temps réel, chiffrée sur le téléphone).
- Horaires de la semaine (en test) : chaque lundi, une routine GitHub Actions publie
  un nouveau paquet de 14 jours ; l'app le télécharge toute seule (Wi-Fi par défaut,
  environ 10 Mo, empreintes vérifiées) sans nouvelle version de l'APK. Favoris et
  évitements sont conservés. Réglages → Horaires : dates couvertes, « Vérifier
  maintenant », réseau mobile autorisé ou non.
- Guidage (en test) : pendant « Y aller », la consigne en cours (« Métro 4 direction
  Porte de Clignancourt · Descends à Strasbourg–Saint-Denis dans 3 arrêts ») en haut du
  trajet et dans une notification permanente, même écran éteint. Alertes qui sonnent :
  départ dans 2 min, puis « Descends à la prochaine » avec la correspondance suivante.
  Calcul hors ligne à partir des horaires (sous terre) et du GPS (en surface).
  Dans un train, un métro ou un bus (ou au-delà de 20 km/h), le GPS ne sert qu'à
  compter les arrêts : jamais de « trajet quitté », et une position toutes les 30 s
  seulement, puis GPS précis 2 min avant la descente et à pied. À pied, un écart
  affiche « Tu t'es écarté du trajet : recalculer ? » au lieu d'un recalcul imposé.
- Navigation à pied : carte centrée sur toi et orientée dans ton sens de marche
  (cap GPS, boussole à l'arrêt), bouton « Recentrer » si tu la déplaces, panneau du
  bas réduit. Un double tapotement sur la carte, un appui sur la poignée du panneau ou
  un glissé vers le haut ou le bas fait passer de la carte en grand au trajet en grand,
  et inversement. Bandeau vert : flèche de la prochaine manœuvre, distance, rue (étapes
  du service piéton IGN) et reste du chemin. Position posée sur le chemin à moins de
  25 m ; une position réseau est ignorée si le GPS a répondu il y a moins de 10 s.
- Vélo et Vélib (en test), dans l'onglet Écolo : le Vélo (vélo personnel, 12 km/h, plus
  2 min pour le détacher et l'attacher) s'ouvre comme la marche, avec le chemin IGN et
  le guidage. Le Vélib choisit les stations à
  moins de 800 m de chaque bout, avec des vélos (mécaniques ou électriques) au départ
  et des places libres à l'arrivée, d'après le flux GBFS public de Vélib Métropole lu
  directement par le téléphone (stations gardées un jour, disponibilités relues chaque
  minute, licence ODbL). Conventions : 1 min pour prendre le vélo et 1 min pour le
  rendre, 3 min de plus si la station n'a qu'un vélo ou qu'une place.
- Départs : voie ou quai et, quand l'exploitant l'indique, train long ou court,
  d'après les passages en direct PRIM.
- Carte hors ligne (en test, en option) : Réglages → Carte hors ligne télécharge la
  carte de l'Île-de-France (taille affichée avant), qui s'affiche ensuite sans réseau ;
  plus aucune tuile n'est demandée en ligne. Construite chaque mois par la CI à partir
  d'OpenStreetMap (extraits Geofabrik de l'Île-de-France et des régions voisines, tuiles vectorielles PMTiles au schéma
  OpenMapTiles avec Planetiler), avec le même style Liberty d'OpenFreeMap que la
  carte en ligne, ses polices et ses pictogrammes. Vérifiée chaque semaine, en Wi-Fi
  sauf si le réseau mobile est autorisé. Elle couvre toutes les gares desservies, y
  compris hors Île-de-France (Épernon, Creil, Château-Thierry…), plus environ 5 km.
  Désactiver l'option supprime la carte du téléphone.
- Affluence estimée (en test) : pour chaque étape en train, métro ou tram, la foule
  attendue à la gare de montée et la gare la plus chargée du parcours, de « calme » à
  « très chargée ». Calcul : entrées validées par jour (moyenne par type de jour :
  semaine, samedi, dimanche et fêtes) × part de chaque heure dans le profil horaire de
  la gare, d'après les validations du réseau ferré publiées chaque trimestre par
  Île-de-France Mobilités. Niveau retenu : le plus bas de deux échelles, l'une par
  rapport à toutes les gares (50e, 80e et 95e centiles des heures de semaine de 6 h à
  22 h), l'autre par rapport à l'heure de pointe de la gare en semaine (moins de 30 %,
  60 %, 85 % de ce pic). Ainsi une grande gare n'est pas « très chargée » toute la
  journée, ni une petite gare à son heure de pointe. Ce sont des entrées en gare, pas
  l'occupation des trains, qui n'est pas une donnée ouverte. Les arrêts de tram n'ont
  pas de comptage publié avec le réseau ferré : pas d'affluence pour eux.
- Placement dans la rame (en test) : avant une correspondance, « monte plutôt en tête,
  au milieu ou en queue de rame », en comparant dans le sens de marche la position du
  quai de descente et celle du quai de la ligne suivante (positions moyennes des arrêts
  du GTFS). Au milieu si l'écart est sous 20 m (métro, tram) ou 50 m (RER, train). Pas
  de conseil pour la dernière descente : les sorties des gares ne sont pas une donnée
  ouverte.

**Feuille de route, dans l'ordre** (toutes les fonctionnalités d'abord, puis des
essais en conditions réelles, puis la diffusion ; voir l'état de chacune dans [Avancement](#avancement)) :

1. Temps réel PRIM (via un relais gratuit), perturbations et contournements proposés
   automatiquement.
2. Horaires mis à jour chaque semaine par une routine automatique (GitHub Actions),
   sans nouvelle version de l'app.
3. Guidage et notifications : départ, correspondance, « Descends à la prochaine ».
4. Vélib (disponibilités en direct). Le vélo personnel se gère comme la marche.
5. Affluence estimée et conseil de placement dans la rame.
6. Carte hors ligne en option.
7. Export et import des données, badge « couvert par le forfait Navigo ».
8. Finitions : retouches de l'interface (boutons), vérification du système de succès,
   relais qui ne réécrit l'info trafic que si elle a changé, et recherche plus rapide
   (alternatives calculées en parallèle, « Arriver à » par une recherche à rebours,
   Range RAPTOR pour les départs suivants, puis élagage des correspondances).
9. Essais en conditions réelles, dont une comparaison avec une autre application
   d'itinéraires sur les mêmes trajets.
10. Diffusion : première version signée sur GitHub Releases, puis publication sur
    F-Droid.

## Avancement

| Étape | État |
|---|---|
| Builder GTFS et mesures | fait |
| RAPTOR sur PC | fait |
| Squelette Android (carte, recherche, calcul hors ligne) | fait |
| Favoris, GPS, évitements, nouvelle interface | fait |
| Quota PRIM augmenté par IDFM | fait |
| Nouvel écran de résultats (liste « Suggérés », filtres) | fait |
| Choix des stations sur la carte | fait |
| Renommage CarboGO | fait |
| Localisation instantanée | fait |
| CO₂ économisé, « Y aller » et recalcul du trajet | fait |
| Onglets Rapide / Confort / Écolo, feuille « Le plus écolo », litres de prout, succès | fait |
| Marche guidée en temps réel | fait |
| 1. Temps réel PRIM, perturbations et contournements | fait |
| 2. Horaires hebdomadaires (routine automatique) | fait |
| 3. Guidage, notifications et navigation à pied | fait |
| 4. Vélib | en test |
| 5. Affluence et placement dans la rame | en test |
| 6. Carte hors ligne | en test |
| 7. Export / import des données et badge forfait Navigo | en test |
| 8. Finitions : interface et succès | fait |
| 8. Finitions : écritures du relais et recherche plus rapide | à faire |
| 9. Essais en conditions réelles (3 testeurs) | fait |
| 10. Version signée sur GitHub Releases, puis F-Droid | à faire |

## Organisation

```
Cargo.toml                 workspace Rust
crates/
  carbogo-raptor/         format du paquet horaires et algorithme RAPTOR, sans I/O
  carbogo-builder/        CLI : GTFS IDFM -> paquets de données
  carbogo-core/           réseau (SQLite), recherche de gares, itinéraires
  carbogo-ffi/            façade UniFFI appelée par l'app (Kotlin)
android/                   app Kotlin/Jetpack Compose + MapLibre Native
.github/workflows/         tests Rust, APK Android, construction des données
```

`relay/` : relais temps réel (Worker Cloudflare gratuit et bucket R2 privé), voir
[relay/README.md](relay/README.md).

## Construire les paquets de données

Il faut Rust (https://rustup.rs). Puis :

```sh
curl -L -o IDFM-gtfs.zip https://eu.ftp.opendatasoft.com/stif/GTFS/IDFM-gtfs.zip
cargo run --release -p carbogo-builder -- --gtfs IDFM-gtfs.zip --out out
```

Pour l'affluence estimée, ajouter `--validations validations` après avoir téléchargé
les validations IDFM du réseau ferré avec
[`.github/scripts/telecharger-validations.sh`](.github/scripts/telecharger-validations.sh)
(huit fichiers CSV trimestriels ; sans eux, le paquet n'a simplement pas d'affluence).

Le dossier `out/` contient (tailles du 11/12/2026 : 1,5 Mo + 7,9 Mo compressés) :

| Fichier | Contenu |
|---|---|
| `network.sqlite` | lignes, gares (regroupées), index FTS5 des noms (la recherche de l'app se fait en mémoire sur les mots sans accents), tracés, quais, affluence estimée, identifiant de génération |
| `timetable.bin` | tous les horaires : métro, RER, Transilien, TER, tram, câble et tous les bus ; format 2 : restrictions de montée et de descente, identifiant de génération commun avec `network.sqlite` |
| `*.zst` | versions compressées, publiées pour l'app |
| `manifest.json` | format, identifiant de génération, version, jours couverts, tailles et empreintes SHA-256 (intégrité, pas authenticité) |
| `rapport.md` | mesures : tailles, lignes ferrées, gares hors forfait Navigo, TER, affluence, temps de calcul |

**Format des paquets : 2** (depuis l'audit de décembre 2026). Les deux fichiers portent le
même identifiant de génération (`dataset_id`) : l'app refuse un mélange de deux paquets
et revient à celui de l'APK. Les horaires gardent les restrictions de montée et de
descente du GTFS, et `network.sqlite` les `trip_id` (temps réel). Une app qui lit le
format 1 ne sait pas lire le format 2 : elle reste sur la release `donnees-v1`, qui n'est
plus mise à jour.

Options : `--start AAAA-MM-JJ` (premier jour, aujourd'hui par défaut), `--days 14`,
`--validations <dossier>`.

Le workflow **Carte** (premier lundi du mois, ou à la demande) construit la carte
hors ligne ([`.github/scripts/construire-carte.sh`](.github/scripts/construire-carte.sh) :
Planetiler sur l'extrait OpenStreetMap de l'Île-de-France, style, polices et
pictogrammes d'OpenFreeMap) et la publie sur la release `carte-v1`.

Sur GitHub, le workflow **Données** fait la même chose chaque lundi à 3 h 30 UTC
avec les validations du moment (ou à la demande : onglet Actions, « Run workflow »),
affiche le rapport dans le
résumé de l'exécution et publie le paquet sur la release `donnees-v<format>` (`donnees-v2` depuis l'audit de décembre 2026)
([`.github/scripts/publier-donnees.sh`](.github/scripts/publier-donnees.sh)) :

- fichiers nommés avec leur version, manifeste envoyé en dernier, la version
  précédente gardée en ligne pour les téléphones en cours de téléchargement ;
- garde-fou : un paquet deux fois plus petit que le précédent n'est pas publié ;
- le chiffre de la release est le **format** des paquets (`DATA_FORMAT` du builder,
  `CarboData.FORMAT` de l'app) : à augmenter quand la base change d'une façon que
  les anciennes versions de l'app ne savent pas lire. Elles gardent alors leur
  release, et les nouvelles passent à `donnees-v2`.

GitHub suspend les tâches planifiées d'un dépôt public après 60 jours sans commit :
un e-mail prévient, il suffit de réactiver le workflow dans l'onglet Actions.

## Calcul d'itinéraire

`carbogo-raptor` implémente RAPTOR : il donne en une passe les trajets les plus
rapides pour 0, 1, 2… correspondances, avec des lignes, modes et gares à éviter,
et les courses de la veille qui circulent après minuit.

Conventions (audit de décembre 2026, voir `AUDIT_GLOBAL_RESULTATS.md`) :

- heures du GTFS à la seconde arrondies prudemment à la minute : arrivées vers le
  haut, départs vers le bas, pour ne jamais proposer une correspondance impossible ;
- courses du lendemain prises en compte jusqu'à 4 h après l'heure de départ demandée ;
- `pickup_type` / `drop_off_type` = 1 respectés, correspondances interdites
  (`transfer_type` = 3) appliquées ; courses de `frequencies.txt` écartées (signalé
  dans `rapport.md`) ;
- « Arriver à » : départ le plus tardif exact pour les options données, mais pas de
  départ la veille de la date demandée ;
- « Écolo » (trajets mixtes) : au plus 30 min de vélo et de marche en tout, correspondances à pied
  entre deux gares comprises (pas les changements de quai) ;
- `network.sqlite` garde les `trip_id` GTFS de chaque course (table `trip_ids`) ; le
  temps réel prend la course de même référence SIRI quand elle existe, sinon un
  rapprochement prudent (ligne, heure prévue à 90 s, destination), sans certitude.

```sh
# temps de calcul sur un vrai paquet (médiane, 95e centile)
cargo run --release -p carbogo-raptor --example mesure -- out/timetable.bin
# trajets types, calculés comme dans l'app (« Partir à » et « Arriver à »)
cargo run --release -p carbogo-core --example mesure_trajets -- out/network.sqlite out/timetable.bin
# mesures criterion sur un réseau synthétique
cargo bench -p carbogo-raptor
```

Le workflow **Mesures** (onglet Actions, lancement manuel) fait ces deux mesures sur
le GTFS IDFM du jour, sans rien publier. Résultats du 16/12/2026 (runner GitHub, pas un
téléphone ; paquet de 7 jours, un mardi) :

**RAPTOR seul**, 1 000 requêtes entre gares tirées au hasard (756 avec un trajet) :
14,8 ms en médiane, 23,5 ms au 95e centile, 30,1 ms au pire.

**Recherche complète de l'app** sur des trajets types, médiane de 5 essais (mesures
antérieures à l'audit de décembre 2026, qui a changé « Arriver à » : à refaire). « Partir à »
enchaîne jusqu'à 18 passes RAPTOR (départs suivants, trajet sans bus, alternatives qui
évitent chacune une ligne) ; « Arriver à » refait la recherche plusieurs fois pour
trouver le départ le plus tardif.

| Trajet | Heure | Trajets proposés | « Partir à » | « Arriver à » |
|---|---|---|---|---|
| Épernon → Montparnasse | 8 h | 1 | 6 ms | 20 ms |
| | 18 h | 1 | 6 ms | 17 ms |
| Gare du Nord → Châtelet | 8 h | 5 | 49 ms | 140 ms |
| | 18 h | 5 | 40 ms | 116 ms |
| La Défense → Marne-la-Vallée Chessy | 8 h | 2 | 177 ms | 517 ms |
| | 18 h | 2 | 145 ms | 463 ms |
| Créteil Préfecture → aéroport d'Orly | 8 h | 8 | 198 ms | 601 ms |
| | 18 h | 10 | 127 ms | 414 ms |
| Meaux → Rambouillet | 8 h | 2 | 299 ms | 1 038 ms |
| | 18 h | 3 | 192 ms | 541 ms |
| Cergy Préfecture → Évry-Courcouronnes | 8 h | 4 | 336 ms | 1 038 ms |
| | 18 h | 6 | 185 ms | 608 ms |
| Châtelet → Versailles (château) | 8 h | 5 | 297 ms | 1 148 ms |
| | 18 h | 5 | 341 ms | 995 ms |

Les optimisations prévues sont à l'étape 8 de la feuille de route.

## App Android

Outils à installer une fois : Rust, les cibles Android
(`rustup target add aarch64-linux-android armv7-linux-androideabi x86_64-linux-android`),
`cargo install cargo-ndk`, un JDK 17 et le SDK Android avec le NDK r30
(Android Studio > Settings > Android SDK > SDK Tools > « NDK (Side by side) »).

```sh
# 1. paquets de données (une fois par semaine suffit), écrits dans out/
cargo run --release -p carbogo-builder -- --gtfs IDFM-gtfs.zip --out out
# 2. APK de debug : Gradle compile aussi le cœur Rust et génère les liaisons Kotlin
export ANDROID_NDK_HOME=$ANDROID_HOME/ndk/30.0.16248370
cd android && ./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-arm64-v8a-debug.apk
```

Pour aller plus vite en développement, mettre `carbogo.abis=arm64-v8a` dans
`android/gradle.properties`. Android Studio ouvre directement le dossier `android/`.

Sur GitHub, le workflow **Android** produit l'APK de debug à chaque push (onglet
Actions, artefact `apk`).

## Captures d'écran

Les captures `telephone-*.jpg` viennent d'un vrai téléphone. Les autres captures du README
sont faites sans émulateur : `CapturesTest` lance la vraie app
sous Robolectric, avec le cœur Rust compilé pour l'ordinateur et le paquet de `out/`. La
carte MapLibre ne s'affiche pas hors du téléphone : [`docs/captures/carte.mjs`](docs/captures/carte.mjs)
peint ensuite dessous la carte hors ligne de la release `carte-v1` (MapLibre GL JS dans
Chromium) et le trajet.

```sh
cd android
./gradlew testDebugUnitTest -x cargoNdk -Pcarbogo.captures --tests '*CapturesTest*'
# -Pcarbogo.from=… -Pcarbogo.to=… pour un autre trajet ; captures brutes dans docs/captures/brut/
cd .. && npm i --prefix /tmp/carte-js maplibre-gl pmtiles playwright
node docs/captures/carte.mjs docs/captures/brut <carte-idf dézippée> /tmp/carte-js/node_modules <sortie>
```

Sans `-Pcarbogo.captures`, le test est ignoré (CI).

## Tests

```sh
cargo test --workspace
```

Le test `croise` compare RAPTOR à une recherche exhaustive sur 1 000 trajets
tirés au hasard dans des réseaux aléatoires.

## Licence et données

Code sous licence AGPL-3.0-or-later (voir `LICENSE`) depuis le 16/12/2026 ; les versions
antérieures restent sous GPL-3.0-or-later. Toute version modifiée proposée par le réseau
(par exemple le moteur RAPTOR ou le relais sur un serveur) doit en publier le code.

Données horaires : Île-de-France Mobilités, publiées sous Licence Ouverte Etalab 2.0.
Carte hors ligne : © contributeurs OpenStreetMap (ODbL), schéma OpenMapTiles (CC-BY 4.0),
style Liberty d'OpenFreeMap.
Affluence : validations sur le réseau ferré, Île-de-France Mobilités, licence ODbL
(certains trimestres sous Licence Ouverte Etalab 2.0) ; la table `crowd` du paquet de
données qui en est tirée reste publique, sous la même licence.
Adresses : Géoplateforme IGN. Fond de carte : OpenFreeMap, données © OpenStreetMap.
