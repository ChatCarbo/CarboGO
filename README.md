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

Les règles de calcul et tous les détails sont dans la [spécification](docs/SPECIFICATION.md).

**Chercher un trajet**

- Métro, RER, Transilien, TER, tram, câble et tous les bus, plus la marche, le vélo et
  le Vélib. « Partir à » ou « Arriver à », au jour et à l'heure voulus.
- Trois onglets, sans doublon entre eux :
  - **Rapide** : le temps de trajet le plus court parmi les départs des 20 prochaines
    minutes ;
  - **Confort** : moins de correspondances ou moins de marche ; l'onglet n'apparaît que
    s'il apporte quelque chose ;
  - **Écolo** : à pied, à vélo, en Vélib, ou vélo ou marche jusqu'à une gare puis
    transports.
- Une feuille « Le plus écolo » signale le trajet en transport qui émet le moins de CO₂,
  et les trajets se comparent : « + 6 min mais − 85 % de CO₂ ».
- Départ et arrivée : gare, adresse, position, favori ou point choisi sur la carte.
- Lignes, modes et gares à éviter, pour une recherche ou de façon permanente.

**Voir le détail**

- Tous les arrêts avec leur heure de passage, et les prochains passages de la ligne avec
  l'heure d'arrivée.
- Affluence estimée et conseil de placement dans la rame avant une correspondance.
- Badge « Couvert par le forfait Navigo », ou nom de la première gare hors forfait.

**Se laisser guider (« Y aller »)**

- Consigne en cours à l'écran et dans une notification, même écran éteint, avec les
  alertes « départ dans 2 min » et « Descends à la prochaine ».
- À pied et à vélo : carte orientée dans le sens de la marche, prochaine manœuvre et nom
  de la rue. Hors du chemin (plus de 30 m), l'itinéraire est recalculé depuis la position,
  de préférence devant soi, sans demi-tour imposé. Loin du trajet, l'app propose de
  recalculer.

**Suivre le trafic**

- Prochains départs en direct (à l'heure, retardé, supprimé), voie et longueur du train
  quand elles sont connues.
- Lignes perturbées ou interrompues, avec le message officiel d'Île-de-France Mobilités
  et un contournement si toute la ligne est coupée.
- Gares non desservies évitées dans les recherches du jour et listées dans « État du
  trafic ».
- Passe par le [relais gratuit](relay/README.md) ou par sa propre clé PRIM.

**Compter le CO₂ évité**

- Économie par rapport à la voiture sur chaque trajet (facteurs de l'ADEME), bilan par
  mois et par an, et six succès. Tout reste sur le téléphone.
- En option, le compteur en « litres de prout », avec sa vache.

**Garder ses données, avec ou sans réseau**

- Horaires de 14 jours dans le téléphone, mis à jour chaque semaine (environ 12 Mo, en
  Wi-Fi par défaut).
- Carte de l'Île-de-France hors ligne, en option (environ 275 Mo).
- Favoris, réglages, compteur et succès exportables et importables dans un fichier.

Le réseau ne sert qu'au temps réel, aux adresses, au chemin dans les rues, au Vélib, à la
carte en ligne et aux mises à jour.

## Avancement

L'app a été testée en conditions réelles par 3 testeurs (décembre 2026) : le design et les
corrections sont validés.

| Étape | État |
|---|---|
| Calcul d'itinéraire, carte, favoris, évitements, CO₂, onglets, succès | fait |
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

Ensuite : la [V2 Grand Bassin Parisien](docs/v2/SPECIFICATION-V2.md), encore à l'état de
spécification.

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

Le dossier `out/` contient (tailles du 21/12/2026 : 4,1 Mo + 7,6 Mo compressés) :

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

Les optimisations prévues sont à l'étape 8 de l'[avancement](#avancement).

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
