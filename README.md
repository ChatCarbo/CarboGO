<p align="center"><img src="docs/logo.png" alt="Logo CarboGO" width="160"></p>

# CarboGO

**Vos trajets en Île-de-France, CO₂ économisé.**

Application Android gratuite pour se déplacer dans toute l'Île-de-France. Les itinéraires
sont calculés sur le téléphone, sans réseau. Ni publicité, ni collecte de données, ni
services Google.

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
| Mémoire vive utilisée\*\* | 230 Mo | 530 Mo | 280 Mo | 320 Mo | 340 Mo |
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
CarboGO. Mémoire : `adb shell dumpsys meminfo` (total PSS) sur un trajet Provins – Mantes-la-Jolie,
moyenne de 10 essais par app, app relancée à chaque fois. Du plus bas au plus haut : CarboGO 199 à 256 Mo,
Île-de-France Mobilités 445 à 647, Bonjour RATP 236 à 311, Citymapper 305 à 368, Google Maps 302 à 403. Taille : app installée, données effacées ; la carte hors ligne de
CarboGO, en option, ajoute 105 Mo à télécharger.</sub>

## Vitesse d'ouverture

Deux séries de mesures, à ne pas comparer entre elles : la version de CarboGO et le jour changent.

**26/12/2026, CarboGO 1.0.3 signée**, celle à installer (5 ouvertures par app) :

| | CarboGO | Google Maps |
|---|---|---|
| Première image | 0,4 s | 0,9 s |
| Prêt à chercher un trajet | 1,9 s | 1,8 s |

**25/12/2026, CarboGO 1.0.3 d'essai**, plus lente que la version signée (4 ouvertures par app) :

| | CarboGO (essai) | Île-de-France Mobilités | Bonjour RATP | Citymapper | Google Maps |
|---|---|---|---|---|---|
| Première image | 3,0 s | 3,7 s | 1,1 s | 3,4 s | 0,8 s |
| Prêt à chercher un trajet | 7,5 s | 9,8 s | 6,5 s | 6,3 s | 3,5 s |

<sub>Moyennes sur un Zenfone Max Pro M1 (Android 10), apps en alternance, relancées à chaque fois.
Première image : temps donné par Android (`adb`). Prêt à chercher : chronométré à la main. D'une série à
l'autre, Google Maps passe de 3,5 à 1,8 s : les autres applications n'ont pas été remesurées le 26/12 et
pourraient, elles aussi, donner d'autres temps.</sub>

## Avancement

L'app a été testée en conditions réelles par 3 testeurs.

| Étape | État |
|---|---|
| Itinéraires, onglets, CO₂, succès, guidage, temps réel, horaires hebdomadaires | fait |
| Vélib, affluence, carte hors ligne, export / import, badge Navigo | fait |
| Recherche plus rapide, relais plus économe | fait |
| Version signée sur GitHub | [publiée](https://github.com/ChatCarbo/CarboGO/releases/latest) |
| Google Play | test fermé en préparation ([dossier](docs/google-play/README.md)) |
| F-Droid | prêt, demande prévue en juin 2027 |
| [V2 Grand Bassin Parisien](docs/v2/SPECIFICATION-V2.md) | spécification |

En savoir plus : [spécification](docs/SPECIFICATION.md) ·
[développement](docs/DEVELOPPEMENT.md) ·
[confidentialité](docs/CONFIDENTIALITE.md).

## Licence et données

Code sous AGPL-3.0-or-later (voir `LICENSE`), GPL-3.0-or-later avant le 16/12/2026.

Horaires et temps réel : Île-de-France Mobilités
([Licence Mobilités](https://data.grandlyon.com/portail/fr/assets/licences/Licence_mobilit%C3%A9s_V_02_2021.pdf)).
Affluence : validations Île-de-France Mobilités, table `crowd` publiée sous ODbL.
Vélib : Vélib Métropole (ODbL). CO₂ : ADEME. Adresses et chemins : Géoplateforme IGN.
Ville de chaque arrêt : contours Admin Express (IGN, 2018) et noms de l'INSEE (Licence Ouverte).
Cartes : © contributeurs OpenStreetMap (ODbL), schéma OpenMapTiles (CC-BY 4.0), style Liberty
d'OpenFreeMap.

<p align="right"><sub><a href="https://liberapay.com/ChatCarbo/donate">Faire un don</a></sub></p>
