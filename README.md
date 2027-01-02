<p align="center"><img src="docs/logo.png" alt="Logo CarboGO" width="160"></p>

# CarboGO

**Tes trajets dans toute la France, CO₂ économisé.**

Application Android gratuite pour se déplacer dans les treize régions de France métropolitaine :
trains, métros, trams, cars et bus de plus de 350 réseaux. Les itinéraires
sont calculés sur le téléphone, sans réseau. Ni publicité, ni collecte de données, ni services
Google.

**[Notice d'utilisation](docs/NOTICE.md)** ([in English](docs/USER-GUIDE.md)) : installer l'app, chercher un trajet, se faire guider,
résoudre un problème.

<p align="center">
  <img src="docs/captures/02-rapide.png" alt="Onglet Rapide : Nation vers Trocadéro en 26 min, chaque trajet dans son cadre" width="200">
  <img src="docs/captures/05-detail.png" alt="Détail du trajet : prochains passages, où monter, arrêts, distance et CO₂" width="200">
  <img src="docs/captures/09-y-aller.png" alt="« Y aller » : une consigne en grand, la suite en dessous" width="200">
</p>
<p align="center">
  <img src="docs/captures/01-accueil.png" alt="Accueil : favoris, départs autour de toi et CO₂ économisé" width="130">
  <img src="docs/captures/03-confort.png" alt="Onglet Confort : trajets directs" width="130">
  <img src="docs/captures/04-ecolo.png" alt="Onglet Écolo : vélo et trajets mixtes" width="130">
  <img src="docs/captures/06-co2.png" alt="Mon CO₂ : bilan par mois et gares visitées" width="130">
  <img src="docs/captures/07-succes.png" alt="Succès" width="130">
  <img src="docs/captures/08-panne.png" alt="Temps réel indisponible : un message, et les horaires prévus" width="130">
</p>

## Rapide et légère

**Sur notre téléphone d'essai, CarboGO V2 est la plus rapide à ouvrir et la moins gourmande en mémoire des
applications testées**, face à Google Maps, Citymapper, Bonjour RATP et Île-de-France Mobilités.

| | Première image | Prêt à chercher un trajet | Mémoire vive |
|---|---|---|---|
| **CarboGO V2** (2.0.0-beta.1) | 0,5 s | 1,5 s (1,2 à 2,1) | 244 Mo (232 à 273) |
| Google Maps (26.50.01) | 1,5 s | 3,1 s (2,3 à 4,8) | 325 Mo (289 à 343) |
| Citymapper (11.64) | 3,9 s | 6,1 s (5,7 à 6,6) | 312 Mo (303 à 326) |
| Bonjour RATP (9.22.0) | 1,2 s | 6,0 s (4,9 à 7,0) | 300 Mo (280 à 313) |
| Île-de-France Mobilités (10.2.0) | 3,9 s | 7,9 s (4,3 à 10,3) | 288 Mo (273 à 296) |

<sub>Moyenne de 5 mesures par app, avec la plus basse et la plus haute, le 26/12/2026 sur un Zenfone Max Pro
M1 (Android 10). Apps ouvertes à tour de rôle, toutes fermées avant chaque ouverture. Première image : temps
donné par Android (`adb`). Prêt à chercher : chronométré à la main, jusqu'au moment où l'on peut taper une
destination. Mémoire : `adb shell dumpsys meminfo` (total PSS), après une recherche Provins –
Mantes-la-Jolie.</sub>

## Fonctions

- **Tous les transports** : métro, RER, Transilien, TER, tram, câble, bus, bateau, marche, vélo,
  Vélib et Vélo'v.
- **Toute la France**, avec la Guadeloupe, la Martinique, la Guyane, La Réunion, Mayotte et le Grand Nouméa : les trains sont toujours là ; le reste d'une région (métro, bus, cars) s'ajoute tout seul dès qu'un trajet, un favori ou la position y mène.
- **TGV et OUIGO** de toute la France, avec les trajets sans réservation à côté. « Ouvrir SNCF Connect » ouvre leur site.
- **Trenitalia, FlixBus et Corsica Linea** en France, avec un lien vers le site où réserver.
- **Trois onglets** : Rapide, Confort (moins de correspondances ou de marche) et Écolo (à
  pied, à vélo, en Vélib ou Vélo'v, ou combinés aux transports).
- **CO₂ économisé** par rapport à la voiture, avec bilans et succès, et même en litres de
  prout.
- **Gares visitées** : la liste des gares et stations où l'on est passé, gardée sur le téléphone.
- **Guidage** « Y aller » : consignes, alerte « Descends à la prochaine » et recalcul depuis
  la position.
- **Temps réel** en Île-de-France : prochains passages, perturbations, contournements et
  gares non desservies. Dans les autres régions : retards et suppressions des trains, des
  cars Rémi et de plus de 70 réseaux urbains.
- **Horaires d'une gare** : les prochains départs de chaque ligne, même sans réseau ni localisation.
- **À éviter** : lignes, modes et gares de son choix.
- **Affluence estimée** et conseil de placement dans la rame.
- **Hors ligne** : horaires mis à jour chaque semaine, carte gardée toute seule autour de toi, de
  tes favoris et de tes trajets.

## Téléphone

| | Minimum | Conseillé |
|---|---|---|
| Processeur | 32 bits (`armeabi-v7a`), plus lent | 64 bits récent (`arm64-v8a`) |
| Android | 10 | 14 ou plus |
| Mémoire | 3 Go | 6 Go ou plus |
| Espace libre | 500 Mo | 1 Go, avec la carte hors ligne |

<sub>D'après nos essais de décembre 2026 sur un OnePlus One de 2014 (32 bits), un Zenfone de 2018, un
Meizu Note 21 et un Nothing Phone. L'app s'installe dès Android 8, mais les versions 8 et 9 n'ont pas été
essayées. L'espace libre est une estimation, cinq régions et mises à jour comprises.</sub>

## Réseaux et lignes

Tout ce que l'app sait calculer sans réseau, région par région. Chaque réseau et chaque ligne sont dans la [liste complète](docs/RESEAUX.md).

<!-- réseaux -->
| Région | Réseaux | Métro, RER, tram, câble | Bus et cars | Bateaux |
|---|---:|---:|---:|---:|
| Île-de-France | 1 | 49 | 1 948 |  |
| Centre-Val de Loire (villes et cars Rémi) | 16 | 3 | 486 |  |
| Hauts-de-France, villes (Lille, Amiens, Valenciennes…) | 35 | 5 | 812 |  |
| Hauts-de-France, cars interurbains | 5 |  | 411 |  |
| Normandie (villes et cars Nomad) | 28 | 8 | 482 | 9 |
| Bourgogne-Franche-Comté (villes et cars Mobigo) | 18 | 4 | 494 |  |
| Grand Est (villes et cars Fluo) | 39 | 12 | 2 150 |  |
| Pays de la Loire (Nantes, Angers, Le Mans…) | 20 | 8 | 421 | 4 |
| Bretagne (Rennes, Brest, Lorient…) | 26 | 5 | 748 | 6 |
| Nouvelle-Aquitaine (Bordeaux, Limoges, Poitiers…) | 43 | 6 | 845 | 10 |
| Occitanie (Toulouse, Montpellier, Perpignan…) | 34 | 9 | 986 |  |
| Auvergne-Rhône-Alpes (Grenoble, Saint-Étienne, Clermont-Ferrand…) | 59 | 11 | 1 560 |  |
| Lyon et le Rhône (TCL) | 1 | 13 | 189 | 1 |
| Provence-Alpes-Côte d'Azur (Marseille, Nice, Toulon…) | 30 | 11 | 1 240 | 6 |
| Corse (Ajaccio, Bastia…) | 6 |  | 49 |  |
| La Réunion | 6 |  | 299 |  |
| Martinique | 3 |  | 177 |  |
| Guadeloupe | 4 |  | 84 |  |
| Guyane (Cayenne) | 1 |  | 8 |  |
| Mayotte | 1 |  | 2 |  |
| Nouvelle-Calédonie (Nouméa) | 1 |  | 11 |  |
| **Total** | **377** | **144** | **13 402** | **36** |

Trains de toute la France : 454 lignes TER, 226 lignes de cars TER, 11 Intercités, 78 TGV INOUI et OUIGO.

Autres compagnies, sur réservation : Trenitalia (24 lignes), FlixBus (309 lignes), Corsica Linea (1 ligne).
<!-- /réseaux -->

<sub>Lignes qui circulent dans les quatre semaines du relevé (deux pour Lyon), bus de remplacement non comptés. Un réseau
présent dans deux régions compte deux fois. Ce qui manque et pourquoi : [spécification V2](docs/v2/SPECIFICATION-V2.md#2-périmètre).</sub>

### Et les autres applis ?

| | Couverture annoncée en France | Itinéraires sans réseau |
|---|---|---|
| **CarboGO V2** (en test) | toutes les régions, cinq territoires d'outre-mer et Nouméa : [voir au-dessus](#réseaux-et-lignes) (sans les trains de Corse) | ✅ |
| [Transit](https://apps.apple.com/FR/app/id498151501) | l'Île-de-France et une trentaine de villes | ✅ |
| [Moovit](https://apps.apple.com/FR/app/id498477945) | plus de 30 villes | plans seuls |
| [Citymapper](https://citymapper.com/i/2271/new-cities-launched-across-france) | Paris, Lyon, Toulouse, Lille, Marseille, Nantes, Strasbourg, Bordeaux | [plans et horaires de métro](https://apps.apple.com/FR/app/id469463298) |
| [Île-de-France Mobilités](https://apps.apple.com/fr/app/%C3%AEle-de-france-mobilit%C3%A9s/id484527651) | Île-de-France | plans seuls |
| SNCF Connect | les trains de toute la France ; [transports de plusieurs villes](https://www.sncf-connect.com/aide/transport-en-commun), sans chiffre | non annoncé |
| Google Maps | non chiffrée | [❌](https://support.google.com/maps/answer/6291838?hl=en) |

<sub>D'après les pages des éditeurs, relevées en décembre 2026, sans essai de chaque appli ; une ville annoncée peut
cacher plusieurs réseaux, et la liste de Citymapper n'est pas datée. Le temps réel de CarboGO ne couvre qu'une partie de ses réseaux.</sub>

## Comparatif

| | CarboGO V2 (en test) | Île-de-France Mobilités | SNCF Connect | Google Maps |
|---|---|---|---|---|
| Zone | France métropolitaine : trains, TGV, OUIGO, Trenitalia, FlixBus, bus et cars de plus de 350 réseaux (Corse sans ses trains) | Île-de-France | France et Europe | monde |
| Itinéraires sans réseau | ✅ | plans seuls | non annoncé | ❌ |
| Temps réel | Île-de-France, trains et plus de 70 réseaux des régions | ✅ | ✅ | ✅ |
| CO₂ du trajet | ✅ | non annoncé | ✅ | non annoncé |
| Billets | ❌ | ✅ | ✅ | via Google Wallet (Navigo) |
| Publicité | aucune | non annoncée | oui | oui |
| Données collectées par l'éditeur | aucune* | oui | oui | oui |
| Code libre | ✅ | ❌ | ❌ | ❌ |
| iPhone | ❌ | ✅ | ✅ | ✅ |

<sub>D'après les pages des éditeurs et la presse, consultées en décembre 2026. « Non annoncé » : pas
trouvé dans ces pages. * Certaines fonctions en ligne envoient des données à des services tiers, dont
parfois la position à l'IGN pour les chemins à pied : [détail](docs/CONFIDENTIALITE.md).</sub>

## Vitesse de recherche

| | « Partir à » 8 h | « Arriver à » 9 h | « Arriver à » avant le 23/12 |
|---|---|---|---|
| Châtelet → Versailles | 278 ms | 191 ms | 809 ms |
| La Défense → Marne-la-Vallée Chessy | 196 ms | 92 ms | 537 ms |
| Meaux → Rambouillet | 136 ms | 102 ms | 657 ms |
| Chartres → Nation | 73 ms | 150 ms | 220 ms |
| Lille → Amiens | 126 ms | 68 ms | 296 ms |
| **Médiane de 62 recherches** | **101 ms** | **96 ms** | **350 ms** |

<sub>Calcul sans réseau, cinq régions comprises ; la médiane couvre aussi d'autres heures. Mesuré le
23/12/2026 sur un ordinateur (Xeon 2,3 GHz, 4 cœurs), pas sur un téléphone.</sub>

## Carte légère

L'app télécharge seulement les morceaux de carte utiles, des carrés d'environ 6 km, au lieu d'une
région entière.

| | Avant | Maintenant |
|---|---|---|
| Format des tuiles | MVT (Mapbox Vector Tile) | [MLT](https://github.com/maplibre/maplibre-tile-spec) (MapLibre Tile) |
| Compression du téléchargement | gzip, tuile par tuile | Zstandard (niveau 19), par morceau de carte |
| Lecture sur le téléphone | gzip | gzip : MapLibre lit les tuiles directement |
| Zooms des rues | 13 et 14, enregistrés deux fois | 13 seulement, agrandi au-delà |
| Bâtiments | un par un, en 3D | réunis en blocs, à plat |
| Tuiles de la Champagne-Ardenne | 86 Mo | 33 Mo (62 % de moins) |

<sub>Chaque morceau est décompressé une seule fois, à son arrivée : la compression forte ne ralentit pas
l'affichage. Même territoire, mesuré le 24/12/2026 ; les numéros de maison, les sommets et les noms en
langues étrangères, absents de la carte affichée, sont retirés.</sub>

## Chiffres du CO₂

Chaque trajet est comparé au même déplacement en voiture, avec les chiffres publics de l'ADEME, l'agence de
la transition écologique. Le calcul se fait sur le téléphone, sans réseau.

| g de CO₂e par voyageur et par km | CarboGO | Impact CO₂ | Base Carbone |
|---|---|---|---|
| Voiture moyenne (la référence) | 160 | 256 | 160 |
| Bus | 122 | 122 | 122 |
| Bateau en mer (navette entre îles) | 310 | absent | 310 |
| Bateau (navette fluviale ou portuaire) | 64,3 | absent | 64,3 |
| Autocar interurbain | 37,56 | 37,56 | 37,6 |
| TER | 27,69 | 27,69 | 27,7 |
| Vélib et Vélo'v électriques | 11 | 10,95 | 11 |
| RER, Transilien | 9,78 | 9,78 | 9,78 |
| Intercités | 8,98 | 8,98 | 7,5 |
| Métro | 4,44 | 4,44 | 4,42 |
| Tram, tram-train, câble | 4,28 | 4,28 | 4,21 |
| TGV, OUIGO | 2,93 | 2,93 | 2,93 |
| Vélo personnel, Vélib et Vélo'v mécaniques | 0,17 | 0,17 | absent |
| Marche | 0 | 0 | absent |

Une fois par mois, GitHub [compare ces valeurs](.github/scripts/verifier-co2.py) à celles de l'ADEME et prévient si
l'une d'elles change. Une correction arrive ensuite avec les horaires, sans nouvelle version de l'app.

<sub>Deux sources de l'ADEME, lues le 26/12/2026 : [Impact CO₂](https://impactco2.fr/outils/transport), d'où
viennent nos valeurs sauf la voiture et les bateaux, et la [Base Carbone](https://www.data.gouv.fr/dataservices/api-base-carbone), facteur valide le
plus récent. Fabrication du véhicule comprise. Voiture : valeur de la Base Carbone, par
passager, sur 1,3 × la distance à vol d'oiseau ; Impact CO₂ donne 256 g pour une personne seule dans une diesel moyenne. Bateau en mer : aucun chiffre valide pour la métropole, nous prenons celui de la navette entre les deux îles de Mayotte. Ce sont des estimations : [méthode](docs/SPECIFICATION.md).</sub>

## Avancement

L'app a été testée en conditions réelles par 3 testeurs.

| Étape | État |
|---|---|
| Itinéraires, onglets, CO₂, succès, guidage, temps réel, horaires hebdomadaires | fait |
| Vélib, affluence, carte hors ligne, export / import, abonnements du trajet | fait |
| Recherche plus rapide, relais plus économe | fait |
| Version signée sur GitHub | [publiée](https://github.com/ChatCarbo/CarboGO/releases/latest) |
| Google Play | V1 en test fermé, V2 en test interne ([dossier](docs/google-play/README.md)) |
| F-Droid | prêt, demande prévue en juin 2027 |
| [V2, toute la France](docs/v2/SPECIFICATION-V2.md) : outre-mer compris, TGV et OUIGO, « Arriver à » plus rapide, choix des cartes au premier lancement, Vélo'v, sorties de gare, rappel de départ | en test, [préversions 2.0.0](https://github.com/ChatCarbo/CarboGO/releases) |

En savoir plus : [notice d'utilisation](docs/NOTICE.md) ·
[spécification](docs/SPECIFICATION.md) ·
[développement](docs/DEVELOPPEMENT.md) ·
[confidentialité](docs/CONFIDENTIALITE.md) ([in English](docs/PRIVACY.md)).

L'app existe en français et en anglais, au choix dans Réglages ou selon la langue du téléphone.

## Licence et données

Code sous AGPL-3.0-or-later (voir `LICENSE`), GPL-3.0-or-later avant le 16/12/2026.

Horaires et temps réel d'Île-de-France : Île-de-France Mobilités
([Licence Mobilités](https://data.grandlyon.com/portail/fr/assets/licences/Licence_mobilit%C3%A9s_V_02_2021.pdf)).
Trains : SNCF (ODbL). Bus et cars des régions, horaires et temps réel : sources et licences dans
[regions.toml](crates/carbogo-builder/regions.toml) ; les paquets tirés de sources ODbL
restent sous [ODbL](https://opendatacommons.org/licenses/odbl/1-0/).
Affluence : validations Île-de-France Mobilités, table `crowd` publiée sous ODbL.
Vélib : Vélib Métropole (ODbL). Vélo'v : Métropole de Lyon et JCDecaux (Licence Ouverte 2.0). CO₂ : ADEME. Adresses et chemins : Géoplateforme IGN.
Ville de chaque arrêt : contours Admin Express (IGN, 2018) et noms de l'INSEE (Licence Ouverte).
Tracé des trains et de bateaux : © contributeurs OpenStreetMap (ODbL) ; les paquets qui en contiennent sont sous ODbL.
Cartes : © contributeurs OpenStreetMap (ODbL), schéma OpenMapTiles (CC-BY 4.0), style Liberty
d'OpenFreeMap.

<p align="right"><sub><a href="https://liberapay.com/ChatCarbo/donate">Faire un don</a></sub></p>
