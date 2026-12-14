<p align="center"><img src="docs/logo.png" alt="Logo CarboGo" width="160"></p>

# CarboGo

**Vos trajets en Île-de-France, CO₂ économisé.**

Application Android gratuite, rapide et sobre pour se déplacer dans toute
l'Île-de-France (zones Navigo 1 à 5, Transilien compris). Les itinéraires sont
calculés sur le téléphone, sans réseau, avec le CO₂ économisé par rapport à la
voiture. L'app n'a ni statistiques, ni collecte de
données, ni services Google.

## Fonctions

**Déjà dans l'app**

- Tous les itinéraires possibles dans une seule liste « Suggérés », du plus rapide au
  plus lent : métro, RER, Transilien, TER, tram, câble et tous les bus (les trajets
  avec bus à la fin). Filtres : Classique, Moins de correspondances, Moins de marche,
  Sans bus.
- Tuiles À pied et Vélo, avec la durée estimée.
- Lignes, modes et gares à éviter, pour une recherche ou de façon permanente. Une
  gare évitée n'est même pas traversée.
- Choix des stations de départ et d'arrivée sur la carte. Un appui long sur la carte
  en fait une destination.
- Recherche de gares (sans accents) et d'adresses (Géoplateforme IGN), autour de moi
  avec les prochains départs, favoris (Maison, Travail, trajets).
- Gares Transilien hors Île-de-France marquées « hors forfait Navigo ».

**À venir**

- **CO₂ économisé** (en test) : sur chaque trajet, le CO₂ évité par rapport à la
  voiture, calculé hors ligne avec les facteurs d'émission de l'ADEME (Base
  Empreinte). Un compteur gardé uniquement sur le téléphone, et un bilan par mois et
  par an avec des équivalences parlantes.
- **Quatre modes de recherche** : Rapide, Confort (moins de correspondances), Écolo
  (le meilleur compromis entre temps et CO₂) et Sobre (le moins émetteur), avec
  « Partir à » ou « Arriver à » une heure modifiable. Chaque trajet se compare au
  plus rapide : « + 6 min mais − 85 % de CO₂ », avec l'écart en heures de pets de vache.
- **Heures de pets de vache** : une unité ludique, avec sa petite vache, pour compter
  le CO₂ évité. Une heure de pets d'une vache laitière vaut environ 27 g de CO₂e
  (méthane : [Teagasc](https://teagasc.ie/environment/climate-change-air-quality/methane/),
  320 à 330 g par jour dont 5 à 10 % par les pets ; PRG100 du méthane non fossile
  27,0, rapport AR6 du GIEC, [GHG Protocol](https://ghgprotocol.org/sites/default/files/2024-08/Global-Warming-Potential-Values%20%28August%202024%29.pdf)).
  Un compteur de pets en fin de journée face à la voiture, et six succès à débloquer
  (Petite vache, Vache verte, Reine des prés, Troupeau, Pâturage sans moteur, Mois
  au vert).
- Temps réel et info trafic (PRIM, via un relais gratuit) avec des trajets de
  contournement proposés automatiquement.
- Vélib (disponibilités en direct), tracés vélo Geovelo.
- Bouton « Y aller » : suivi du trajet et recalcul si l'on s'en écarte (en test),
  puis notifications de descente et de correspondance.
- Marche guidée : position en direct sur la carte et vrai chemin piéton dans les rues
  (Géoplateforme IGN), recalculé en temps réel.
- Mise à jour hebdomadaire des horaires sans nouvelle version de l'app, carte hors
  ligne en option, publication sur GitHub Releases et F-Droid.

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
| Renommage CarboGo | fait |
| Localisation instantanée | en test (PR 9) |
| CO₂ économisé, « Y aller » et recalcul du trajet | en test (PR 10) |
| Modes Rapide / Confort / Écolo / Sobre, pets de vache, succès | maquettes validées |
| Marche guidée en temps réel | à faire |
| Relais, temps réel et perturbations | à faire |
| Guidage et notifications | à faire |
| Vélo et Vélib | à faire |
| Mise à jour hebdomadaire des données | à faire |
| Carte hors ligne | à faire |
| Publication GitHub Releases et F-Droid | à faire |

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

À venir : `carbogo-realtime` (temps réel PRIM) et `relay/` (Worker Cloudflare).

## Construire les paquets de données

Il faut Rust (https://rustup.rs). Puis :

```sh
curl -L -o IDFM-gtfs.zip https://eu.ftp.opendatasoft.com/stif/GTFS/IDFM-gtfs.zip
cargo run --release -p carbogo-builder -- --gtfs IDFM-gtfs.zip --out out
```

Le dossier `out/` contient (tailles du 11/12/2026 : 1,5 Mo + 7,9 Mo compressés) :

| Fichier | Contenu |
|---|---|
| `network.sqlite` | lignes, gares (regroupées), recherche FTS5 sans accents, tracés |
| `timetable.bin` | tous les horaires : métro, RER, Transilien, TER, tram, câble et tous les bus |
| `*.zst` | versions compressées, publiées pour l'app |
| `manifest.json` | version, jours couverts, tailles et empreintes SHA-256 |
| `rapport.md` | mesures : tailles, lignes ferrées, gares hors forfait Navigo, TER, temps de calcul |

Options : `--start AAAA-MM-JJ` (premier jour, aujourd'hui par défaut), `--days 14`.

Sur GitHub, le workflow **Données** (onglet Actions, « Run workflow ») fait la même
chose et affiche le rapport dans le résumé de l'exécution.

## Calcul d'itinéraire

`carbogo-raptor` implémente RAPTOR : il donne en une passe les trajets les plus
rapides pour 0, 1, 2… correspondances, avec des lignes, modes et gares à éviter,
et les courses de la veille qui circulent après minuit.

```sh
# temps de calcul sur un vrai paquet (médiane, 95e centile)
cargo run --release -p carbogo-raptor --example mesure -- out/timetable.bin
# mesures criterion sur un réseau synthétique
cargo bench -p carbogo-raptor
```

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

## Tests

```sh
cargo test --workspace
```

Le test `croise` compare RAPTOR à une recherche exhaustive sur 1 000 trajets
tirés au hasard dans des réseaux aléatoires.

## Licence et données

Code sous licence GPL-3.0-or-later (voir `LICENSE`).

Données horaires : Île-de-France Mobilités, publiées sous Licence Ouverte Etalab 2.0.
Adresses : Géoplateforme IGN. Fond de carte : OpenFreeMap, données © OpenStreetMap.
