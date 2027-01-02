# Développer CarboGO

Organisation du code, construction des données et de l'app, mesures et tests.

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
[relay/README.md](../relay/README.md).

## Construire les paquets de données

Il faut Rust (https://rustup.rs). Puis :

```sh
curl -L -o IDFM-gtfs.zip https://eu.ftp.opendatasoft.com/stif/GTFS/IDFM-gtfs.zip
cargo run --release -p carbogo-builder -- --gtfs IDFM-gtfs.zip --out out
```

Pour l'affluence estimée, ajouter `--validations validations` après avoir téléchargé
les validations IDFM du réseau ferré avec
[`.github/scripts/telecharger-validations.sh`](../.github/scripts/telecharger-validations.sh)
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

La colonne `stations.city` donne la commune de chaque arrêt, que l'app affiche devant son nom
(« Paris · Nation », règles dans `carbogo-core/src/cities.rs`). Les contours viennent de
`communes.bin.zst`, le même fichier que dans la branche `v2`, où se trouve l'outil pour le refaire.

Le workflow **Carte** (le 1er du mois, ou à la demande) construit la carte
hors ligne ([`.github/scripts/construire-carte.sh`](../.github/scripts/construire-carte.sh) :
Planetiler sur l'extrait OpenStreetMap de l'Île-de-France, style, polices et
pictogrammes d'OpenFreeMap) et la publie sur la release `carte-v1`, pour les versions 1.0.0 à 1.0.2.
Les suivantes utilisent `construire-carte.sh <dossier> auto` : toute la France métropolitaine,
découpée en morceaux par [`decouper-carte.py`](../.github/scripts/decouper-carte.py), sur `carte-auto-v2`.

Sur GitHub, le workflow **Données** fait la même chose chaque lundi à partir de 3 h 23 UTC
avec les validations du moment (ou à la demande : onglet Actions, « Run workflow »),
affiche le rapport dans le
résumé de l'exécution et publie le paquet sur la release `donnees-v<format>` (`donnees-v2` depuis l'audit de décembre 2026)
([`.github/scripts/publier-donnees.sh`](../.github/scripts/publier-donnees.sh)) :

- fichiers nommés avec leur version, manifeste envoyé en dernier, la version
  précédente gardée en ligne pour les téléphones en cours de téléchargement ;
- garde-fou : un paquet deux fois plus petit que le précédent n'est pas publié ;
- le chiffre de la release est le **format** des paquets (`DATA_FORMAT` du builder,
  `CarboData.FORMAT` de l'app) : à augmenter quand la base change d'une façon que
  les anciennes versions de l'app ne savent pas lire. Elles gardent alors leur
  release, et les nouvelles passent à `donnees-v2`.

GitHub lance souvent les tâches planifiées avec des heures de retard, et peut en sauter. La tâche
repasse donc toutes les 3 heures le lundi, puis une fois par jour, et s'arrête aussitôt si les horaires
de la semaine sont déjà en ligne. Si la construction échoue à partir du mardi, GitHub envoie un e-mail.

GitHub suspend les tâches planifiées d'un dépôt public après 60 jours sans activité :
un e-mail prévient, il suffit de réactiver chaque workflow dans l'onglet Actions (« Enable workflow »).

### Horaires de la V2 (toute la France)

Le workflow **Paquets V2** ([`paquets.yml`](../.github/workflows/paquets.yml)) construit et publie
sans intervention les horaires de la V2 sur la release `donnees-v3`. La V1 ne les lit pas, et sa
release `donnees-v2` n'en dépend pas.

- Le lundi à partir de 4 h 23 UTC, tous les paquets : trains, Île-de-France et régions, 14 jours.
- Toutes les 3 heures le lundi, puis une fois par jour, seulement ceux qui n'ont pas encore été
  renouvelés cette semaine.
- Chaque jour aussi, les régions où un réseau n'a plus d'horaires : elles sont refaites, et publiées
  seulement si l'un de ces réseaux a mis la suite en ligne.
- Un paquet qui échoue, ou trop petit par rapport au précédent (`min_size_ratio`), garde sa version
  publiée tant qu'elle est valable. S'il en manque encore le mardi ou le vendredi, la tâche échoue
  après avoir publié les autres : GitHub envoie alors un e-mail.
- Le serveur du Grand Lyon ne répond pas à toutes les machines de GitHub : les horaires de Lyon sont
  demandés jusqu'à quatre fois à chaque passage, chaque fois depuis une autre machine.
- Le texte de la release cite toutes les sources et leurs licences. Une source sans licence connue
  bloque la publication.

Le programme est dans [`horaires-v2/`](../horaires-v2) : une copie des crates de la branche `v2`, car la
production ne lit que `main`. Ne pas y faire de changement à la main. Quand un changement de `v2`
(nouveau réseau, réseau vérifié) doit atteindre les téléphones :

```sh
git fetch origin v2
bash .github/scripts/reprendre-horaires-v2.sh origin/v2
```

puis une pull request vers `main`, qui construit tous les paquets sans rien publier. Quand la V2 passera
dans `main`, supprimer `horaires-v2/` et ce script, et remettre les chemins `crates/` dans `paquets.yml`,
`publier-paquets.sh`, `reseaux.yml`, `controler-reseaux.py`, `co2.yml` et `.gitignore`.

**Contrôle des réseaux de la V2.** Chaque mardi (6 h 23 UTC, souvent quelques heures plus tard), ou à la main, le workflow **Contrôle des réseaux**
([`reseaux.yml`](../.github/workflows/reseaux.yml)) passe en revue chaque fichier de `horaires-v2/`, sans clé et
sans rien publier. Le résultat est dans le résumé de la tâche :

- sur transport.data.gouv.fr, le point d'accès national : fichier encore proposé, dernier jour couvert
  (avertissement sous 14 jours), erreurs graves relevées par le validateur du site ;
- dans le temps réel du réseau, quand il existe : ses courses du moment sont-elles dans les horaires, à la même heure ?

La fiche officielle ne prouve pas que les heures sont justes : c'est le même fichier.

```sh
python3 .github/scripts/controler-reseaux.py rapport.md            # tous, environ 3 minutes
python3 .github/scripts/controler-reseaux.py rapport.md Twisto     # un seul
```

**Chiffres CO₂ de l'ADEME.** Le 5 de chaque mois, le workflow **Chiffres CO₂** ([`co2.yml`](../.github/workflows/co2.yml))
compare les facteurs de `crates/` (V1) et de `horaires-v2/` (V2) à Impact CO₂, d'où viennent nos valeurs (sauf la voiture), et à la Base Carbone, sans clé. Si un chiffre
de l'ADEME change ou ne se lit plus, la tâche échoue et GitHub prévient par e-mail. Rien n'est modifié : après
examen, corriger la valeur ou noter celle de l'ADEME dans `MODES`, en tête du script.

```sh
python3 .github/scripts/verifier-co2.py horaires-v2/crates/carbogo-builder/src/network.rs rapport.md
```

## Calcul d'itinéraire

`carbogo-raptor` implémente RAPTOR : il donne en une passe les trajets les plus
rapides pour 0, 1, 2… correspondances, avec des lignes, modes et gares à éviter,
et les courses de la veille qui circulent après minuit.

Conventions (audit de décembre 2026, voir [`AUDIT_GLOBAL_RESULTATS.md`](audits/AUDIT_GLOBAL_RESULTATS.md)) :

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
évitent chacune une ligne) ; « Arriver à » refaisait alors la recherche plusieurs fois pour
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

Ces temps datent d'avant l'accélération du 21/12/2026 : voir les
[performances mesurées](SPECIFICATION.md#performances-mesurées). Le moteur est compilé en `release` par ces
commandes ; pour mesurer celui de l'APK, remplacer `--release` par `--profile release-android`.

**« Arriver à » par recherche inversée** (23/12/2026) : une passe RAPTOR qui remonte le temps depuis
l'heure voulue (`carbogo-raptor/src/reverse.rs`) donne le départ le plus tardif et l'heure limite à
chaque arrêt. Les recherches suivantes ignorent les arrêts atteints après cette heure. L'idée vient
du « pong » de [nigiri](https://github.com/motis-project/nigiri) (MIT), sans reprise de code.

Sur les horaires d'Île-de-France seuls (paquet du 21/12/2026), 14 recherches de `mesure_trajets` :
médiane de 668 ms avant, 93 ms après.

Sur la V2, profil `release-android`, huit paquets fusionnés, un mardi, ordinateur à 4 cœurs (Xeon 2,3 GHz) ;
62 recherches, médiane de 3 essais chacune :

| | Avant | Après |
|---|---|---|
| « Arriver à », médiane | 350 ms | 96 ms |
| « Arriver à », pire cas | 1 101 ms | 193 ms |
| « Partir à », médiane (inchangé) | 96 ms | 101 ms |

Comparaison des trajets sur 222 recherches : départ le plus tardif et nombre minimal de
correspondances toujours identiques, durée la plus courte jamais plus longue ; 954 trajets
proposés contre 882. Sept trajets secondaires sur 882 ne sont plus proposés tels quels, sans
trajet au moins aussi bon sur tous les plans.

## App Android

Outils à installer une fois : Rust, les cibles Android
(`rustup target add aarch64-linux-android armv7-linux-androideabi`),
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

L'app est distribuée en `arm64-v8a` et `armeabi-v7a`. Pour un émulateur : `rustup target add x86_64-linux-android`,
puis `./gradlew assembleDebug -Pcarbogo.abis=x86_64`. Android Studio ouvre directement le dossier `android/`.

Sur GitHub, le workflow **Android** produit l'APK de debug à chaque push (onglet
Actions, artefact `apk`). `-Pcarbogo.essai=v1` en fait une app à part, « CarboGO v1 »,
qui s'installe à côté de la version publiée.

## Version signée

Le workflow **Version signée** ([`version.yml`](../.github/workflows/version.yml)) construit
les APK pour GitHub et l'app au format Google Play (AAB), ouvre sur un émulateur le même code compilé en x86_64,
puis attend un accord avant de signer. Les APK vont dans un **brouillon** de release,
l'AAB dans les fichiers de l'exécution. Rien n'est envoyé à Google ni publié sans un geste à la main.

### La clé, une seule fois

Cette clé signe les APK de GitHub : **perdue, plus aucune mise à jour possible** pour ceux qui les ont
installés. Pour Google Play, elle sert seulement de clé d'importation :
Google signe l'app installée avec une clé qu'il crée lui-même, et peut remplacer la clé
d'importation si elle est perdue. On ne passe donc pas d'un APK de GitHub à la version du Play Store
sans désinstaller. La clé et son mot de passe ne vont ni dans le dépôt, ni dans une
conversation, ni dans un ticket.

1. Créer la clé, dans PowerShell (`keytool` vient avec un JDK ; celui d'Android Studio est
   dans `C:\Program Files\Android\Android Studio\jbr\bin`). Il demande un mot de passe :
   en choisir un long, créé par un gestionnaire de mots de passe.

   ```powershell
   keytool -genkeypair -v -keystore "$HOME\carbogo-release.jks" -alias carbogo -keyalg RSA -keysize 4096 -validity 10000 -dname "CN=ChatCarbo"
   ```

2. Sauvegarder `carbogo-release.jks` à deux endroits hors de l'ordinateur (clé USB,
   gestionnaire de mots de passe), et le mot de passe dans le gestionnaire.
3. Sur GitHub, Settings > Environments > New environment, nom exact `signature`. Cocher
   « Required reviewers », s'y ajouter, enregistrer. Dans « Deployment branches and tags »,
   n'autoriser que `main`.
4. Copier la clé en texte dans le presse-papiers :

   ```powershell
   [Convert]::ToBase64String([IO.File]::ReadAllBytes("$HOME\carbogo-release.jks")) | Set-Clipboard
   ```

5. Dans ce même environnement, « Add environment secret », deux fois :
   `KEYSTORE_BASE64` (coller le presse-papiers) et `KEYSTORE_PASSWORD` (le mot de passe).
   Copier ensuite autre chose, pour vider le presse-papiers.

### Publier une version

1. Augmenter `versionCode` (+1) et `versionName` dans `android/app/build.gradle.kts`,
   et mettre le même numéro dans `Cargo.toml` (`cargo update --workspace` met `Cargo.lock` à jour)
   (déjà bons pour la première version), fusionner dans `main`.
2. Actions > **Version signée** > Run workflow, sur `main`.
3. Quand GitHub le demande, « Review deployments » > approuver `signature`.
4. Page Releases : installer l'APK du brouillon sur un téléphone, puis « Publish release ».
   GitHub crée alors le tag `v<version>`, à partir duquel F-Droid construira.
5. Dans la page de l'exécution, télécharger `aab-google-play`, le dézipper et l'envoyer dans la
   Play Console, en test interne d'abord.

## Google Play

`./gradlew bundlePlay -Pcarbogo.play` produit l'AAB (`app/build/outputs/bundle/play/`), et
`assemblePlay` un APK d'essai du même code. Cette version n'a pas la permission d'optimisation de
batterie, que Google restreint. Son code de version est `versionCode × 10 + 4`.

Fiche, déclarations et étapes : [`docs/google-play/`](google-play/README.md).

## F-Droid

F-Droid construit l'app lui-même, à partir du tag `v<version>`. Sa version n'embarque pas
d'horaires : ils changent chaque semaine et seraient périmés avant la publication. L'app
propose de les télécharger au premier lancement.

- Recette, à proposer dans [fdroiddata](https://gitlab.com/fdroid/fdroiddata) :
  [`docs/fdroid/io.github.chatcarbo.carbogo.yml`](fdroid/io.github.chatcarbo.carbogo.yml).
  Elle contient l'adresse du relais (`carbogo.relayUrl`), à changer là-bas aussi si le relais déménage.
- Textes et images de la fiche : `fastlane/metadata/android/`. À chaque version, ajouter un
  fichier de nouveautés par APK (`changelogs/<versionCode × 10 + 1 ou 2>.txt`), et un pour Google Play (`+ 4`).
- Le job `fdroid` du workflow **Version signée** construit l'app avec les versions de Rust et
  de cargo-ndk de la recette, puis essaie le premier lancement sur un émulateur.

## Captures d'écran

Les captures `telephone-*.jpg` viennent d'un vrai téléphone. Les autres captures du README
sont faites sans émulateur : `CapturesTest` lance la vraie app
sous Robolectric, avec le cœur Rust compilé pour l'ordinateur et le paquet de `out/`. La
carte MapLibre ne s'affiche pas hors du téléphone : [`docs/captures/carte.mjs`](captures/carte.mjs)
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
