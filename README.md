<p align="center"><img src="docs/logo.png" alt="Logo CarboGO" width="160"></p>

# CarboGO

**Vos trajets en Île-de-France, CO₂ économisé.**

Application Android gratuite pour se déplacer dans toute l'Île-de-France. Les itinéraires
sont calculés sur le téléphone, sans réseau. Ni publicité, ni collecte de données, ni
services Google.

**[Notice d'utilisation](docs/NOTICE.md)** ([in English](docs/USER-GUIDE.md)) : installer l'app, chercher un trajet, se faire guider,
résoudre un problème.

<p align="center">
  <img src="docs/captures/telephone-rapide.jpg" alt="Onglet Rapide : Gare Montparnasse vers Gare de Lyon en 21 min" width="200">
  <img src="docs/captures/telephone-detail.jpg" alt="Détail du trajet : arrêts et heures de passage, affluence, placement dans la rame" width="200">
</p>
<p align="center">
  <img src="docs/captures/01-accueil.png" alt="Accueil : favoris et CO₂ économisé" width="130">
  <img src="docs/captures/03-confort.png" alt="Onglet Confort et feuille « Le plus écolo »" width="130">
  <img src="docs/captures/04-ecolo.png" alt="Onglet Écolo : vélo et trajets mixtes" width="130">
  <img src="docs/captures/06-co2.png" alt="Mon CO₂ : bilan par mois" width="130">
  <img src="docs/captures/07-succes.png" alt="Succès" width="130">
  <img src="docs/captures/08-panne.png" alt="Temps réel indisponible : un message, et les horaires prévus" width="130">
</p>

## Rapide et légère

**Sur notre téléphone d'essai, CarboGO est la plus rapide à ouvrir et la moins gourmande en mémoire des
applications testées**, face à Google Maps, Citymapper, Bonjour RATP et Île-de-France Mobilités.

| | Première image | Prêt à chercher un trajet | Mémoire vive |
|---|---|---|---|
| **CarboGO** (1.0.3) | 0,5 s | 1,8 s (1,0 à 3,9) | 198 Mo (190 à 203) |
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

- **Tous les transports** : métro, RER, Transilien, TER, tram, câble, bus, marche, vélo et
  Vélib.
- **Trois onglets** : Rapide, Confort (moins de correspondances ou de marche) et Écolo (à
  pied, à vélo, en Vélib ou combinés aux transports).
- **CO₂ économisé** par rapport à la voiture, avec bilans et succès, et même en litres de
  prout.
- **Guidage** « Y aller » : consignes, alerte « Descends à la prochaine » et recalcul depuis
  la position.
- **Temps réel** : prochains passages, perturbations, contournements et gares non
  desservies.
- **À éviter** : lignes, modes et gares de son choix.
- **Affluence estimée** et conseil de placement dans la rame.
- **Hors ligne** : horaires mis à jour chaque semaine, carte en option.

À partir de la 1.0.4 : un message clair quand les horaires s'arrêtent avant la date choisie, au moins
2 minutes pour changer de ligne au même arrêt, pas de marche en arrière pour prendre un bus, et moins de
demandes de temps réel loin du départ.

À partir de la 1.0.5 : une ligne ou un tronçon interrompu n'est plus proposé, et l'app dit pourquoi ; la gare
la plus proche n'est plus cachée par des arrêts de bus sur l'accueil.

À partir de la 1.0.6 : les gares juste après l'Île-de-France (Dreux, Montargis, Vernon, Chantilly, Orry-la-Ville…)
ne sont plus annoncées couvertes par le forfait Navigo.

À partir de la 1.0.7 : l'app existe aussi en anglais, au choix dans Réglages ou selon la langue du téléphone.

À partir de la 1.0.8 : l'accueil range à part les lignes interrompues et les lignes perturbées, chaque rangée avec
son nom.

À partir de la 1.0.9 : « Ma position » est relue à chaque recherche, et les horaires se téléchargent aussi sur réseau
mobile, sauf si vous le coupez dans Réglages.

## Téléphone

À partir de la 1.0.3 :

| | Minimum | Conseillé |
|---|---|---|
| Processeur | 32 bits (`armeabi-v7a`), plus lent | 64 bits (`arm64-v8a`) récent |
| Android | 10 | 14 ou plus |
| Mémoire | 3 Go | 6 Go ou plus |
| Espace libre | 300 Mo, sans la carte hors ligne | 1,5 Go, avec la carte hors ligne |

<sub>D'après nos essais de décembre 2026 sur un OnePlus One, un Zenfone de 2018, un Meizu Note 21 et
un Nothing Phone. L'app s'installe dès Android 8, mais les versions 8 et 9 n'ont pas été
essayées. L'espace libre est une estimation ; il comprend la place nécessaire aux mises à jour.</sub>

## Carte plus légère

À partir de la 1.0.3, la carte hors ligne de l'Île-de-France passe de 276 à
105 Mo à télécharger (62 % de moins), pour le même territoire.

| | Avant | Maintenant |
|---|---|---|
| Format des tuiles | MVT (Mapbox Vector Tile) | [MLT](https://github.com/maplibre/maplibre-tile-spec) (MapLibre Tile) |
| Compression du téléchargement | gzip, tuile par tuile | Zstandard (niveau 19), par morceau de carte |
| Lecture sur le téléphone | gzip | gzip : MapLibre lit les tuiles directement |
| Zooms des rues | 13 et 14, enregistrés deux fois | 13 seulement, agrandi au-delà |
| Bâtiments | un par un, en 3D | réunis en blocs, à plat |

<sub>Chaque morceau est décompressé une seule fois, à son arrivée : la compression forte ne ralentit pas
l'affichage. Mesuré le 24/12/2026 ; les numéros de maison, les sommets et les noms en langues étrangères,
absents de la carte affichée, sont retirés.</sub>

## Comparatif

| | CarboGO | Île-de-France Mobilités | Bonjour RATP | Citymapper | Google Maps |
|---|---|---|---|---|---|
| Itinéraires sans réseau | ✅ | plans seuls | non annoncé | plans et horaires | ❌ |
| Temps réel | ✅ | ✅ | ✅ | ✅ | ✅ |
| Alerte de descente | ✅ | non annoncé | non annoncé | ✅ | ✅ |
| Affluence | estimée | trains et RER | non annoncé | non annoncé | estimée |
| Placement dans la rame | ✅ | non annoncé | ✅ | ✅ | non annoncé |
| CO₂ économisé | ✅ | non annoncé | non annoncé | en arbres | non annoncé |
| Taille installée\*\* | 57 Mo | 96 Mo | 100 Mo | 104 Mo | non mesuré |
| Billets et Navigo | ❌ | ✅ | ✅ | non annoncé | via Google Wallet |
| Publicité | aucune | non annoncée | oui | oui, sauf abonnement | oui |
| Données collectées par l'éditeur | aucune* | oui | oui | oui | oui |
| Code libre | ✅ | ❌ | ❌ | ❌ | ❌ |
| iPhone | ❌ | ✅ | ✅ | ✅ | ✅ |

<sub>D'après les pages des éditeurs et la presse, consultées en décembre 2026. « Non annoncé » : pas
trouvé dans ces pages. * Certaines fonctions en ligne envoient des données à des services tiers, dont
parfois la position à l'IGN pour les chemins à pied : [détail](docs/CONFIDENTIALITE.md).
\*\* Mesuré le 25/12/2026 sur un Zenfone Max Pro M1 (Android 10), avec un APK d'essai de la 1.0.3 pour
CarboGO. Taille : app installée, données effacées ; la carte hors ligne de
CarboGO, en option, ajoute 105 Mo à télécharger.</sub>

## Chiffres du CO₂

Chaque trajet est comparé au même déplacement en voiture, avec les chiffres publics de l'ADEME, l'agence de
la transition écologique. Le calcul se fait sur le téléphone, sans réseau.

| Transport | g de CO₂e par voyageur et par km |
|---|---|
| Voiture moyenne (la référence) | 160 |
| Bus | 122 |
| TER | 27,69 |
| Vélib électrique | 11 |
| RER, Transilien | 9,78 |
| Métro | 4,44 |
| Tram, tram-train, câble | 4,28 |
| Vélo personnel, Vélib mécanique | 0,17 |
| Marche | 0 |

<sub>Source : ADEME, [Impact CO₂](https://impactco2.fr/outils/transport), relevé le 14/12/2026, fabrication du
véhicule comprise. Voiture : [Base Carbone](https://data.ademe.fr/datasets/base-carboner), facteur 43809, voiture
moyenne par passager, relevé le 26/12/2026, sur 1,3 × la distance à vol d'oiseau. Les versions jusqu'à la 1.0.3 comptaient
142 g. Impact CO₂ donne 256 g pour une personne seule dans une voiture diesel moyenne. Ce sont
des estimations : [méthode](docs/SPECIFICATION.md).</sub>

## Avancement

L'app a été testée en conditions réelles par 3 testeurs.

| Étape | État |
|---|---|
| Itinéraires, onglets, CO₂, succès, guidage, temps réel, horaires hebdomadaires | fait |
| Vélib, affluence, carte hors ligne, export / import, badge Navigo | fait |
| Recherche plus rapide, relais plus économe | fait |
| Version signée sur GitHub | [publiée](https://github.com/ChatCarbo/CarboGO/releases/latest) |
| Google Play | en test fermé ([dossier](docs/google-play/README.md)) |
| F-Droid | prêt, demande prévue en juin 2027 |
| [V2, toute la France](https://github.com/ChatCarbo/CarboGO/blob/v2/docs/v2/SPECIFICATION-V2.md) | en test interne sur Google Play, préversion 2.0.0-beta.2 publiée |

En savoir plus : [notice d'utilisation](docs/NOTICE.md) ·
[spécification](docs/SPECIFICATION.md) ·
[développement](docs/DEVELOPPEMENT.md) ·
[confidentialité](docs/CONFIDENTIALITE.md).

## Licence et données

Code sous AGPL-3.0-or-later (voir `LICENSE`), GPL-3.0-or-later avant le 16/12/2026.

Horaires et temps réel : Île-de-France Mobilités
([Licence Mobilités](https://data.grandlyon.com/portail/fr/assets/licences/Licence_mobilit%C3%A9s_V_02_2021.pdf)).
Affluence : validations Île-de-France Mobilités, table `crowd` publiée sous ODbL.
Vélib : Vélib Métropole (ODbL). CO₂ : ADEME. Adresses et chemins : Géoplateforme IGN.
Ville de chaque arrêt : contours Admin Express (IGN, 2018) et noms de l'INSEE (Licence Ouverte).
Tracé des trains et de bateaux dans les horaires de la V2 : © contributeurs OpenStreetMap (ODbL).
Cartes : © contributeurs OpenStreetMap (ODbL), schéma OpenMapTiles (CC-BY 4.0), style Liberty
d'OpenFreeMap.

<p align="right"><sub><a href="https://liberapay.com/ChatCarbo/donate">Faire un don</a></sub></p>
