# Temps réel hors Île-de-France

Le téléphone lit lui-même le fichier GTFS-RT public de chaque réseau, demandé directement au réseau
(`RegionalFeeds.kt`). La liste est dans `crates/carbogo-builder/temps-reel.json`. Le programme des horaires
la met dans le manifeste (`realtime`), donc dans l'APK et, chaque semaine, dans la release `donnees-v3` : l'app
prend la plus récente des deux. Un changement n'atteint les téléphones qu'une fois repris dans `horaires-v2/` de `main`
(`reprendre-horaires-v2.sh`).

Un fichier est gardé 30 s, ou 2 min s'il pèse plus de 100 Ko à recevoir. Le voyageur peut couper ce temps réel au premier lancement
et dans Réglages (`regional_live`). La clé de la liste est le
préfixe des identifiants du réseau dans l'app (`prefix` dans `crates/carbogo-builder/regions.toml`),
les adresses, clés d'accès comprises, sont celles des fiches publiques de transport.data.gouv.fr.

Avant d'ajouter un réseau, vérifier que les courses du fichier sont dans les horaires de l'app, aux
mêmes arrêts et à des heures voisines.

## Courses supprimées

Le fichier d'un réseau de bus donne toutes ses courses supprimées, pas seulement celles des trajets affichés :
`RegionalFeeds.cancelled` les garde 15 min et la recherche les écarte. Un train n'a pas le même identifiant dans
les horaires de l'app : il n'est écarté qu'après avoir été vu dans un trajet proposé.

Tisséo (Toulouse) et STAR (Rennes) n'indiquent pas le jour de la course. La suppression vaut alors pour le passage
à moins de 12 h de sa lecture.

## Données téléchargées

Tailles reçues le 26/12/2026, et calcul pour 15 minutes sur un trajet, l'écran allumé, avant un départ :

| Fichier | Taille | En 15 minutes |
| --- | --- | --- |
| Médiane des 151 adresses | 5 Ko | 0,1 Mo |
| Trains SNCF | 131 Ko | 1 Mo |
| Naolib (Nantes) | 183 Ko | 1,5 Mo |
| Tisséo (Toulouse), non compressé | 918 Ko | 7 Mo |
| TBM (Bordeaux), non compressé | 1,6 Mo | 13 Mo |
| Réseaux normands (Atoumod), non compressé | 1,9 Mo | 15 Mo |

## Réseaux écartés (relevé des 24, 25 et 26/12/2026)

- **Identifiants de course différents de ceux des horaires** : Artis (Arras), Léo (Auxerre), Marinéo
  (Boulogne-sur-Mer), Semo (Louviers), Transvilles (Valenciennes), Cars de Corse, Chamonix Bus, RTCA
  (Carcassonne), Sankéo (Perpignan), Zest (Menton), Rubis (Bourg-en-Bresse), BUSS (Saintes), Cars Région
  Loire, Tout'enbus (Aubenas), BreizhGo 22, 29 et 56, Sud (Martinique).
- **Arrêts différents** : STAS (Saint-Étienne), Citibus (Narbonne).
- **Heures douteuses, à revoir** : TCVO (Orange, décalées de plusieurs heures), TLP (Tarbes), carSud (Le
  Tampon) et Agglobus (Cayenne), où plusieurs courses ont plus de 15 min d'écart.
- **Retard toujours à zéro**, sans suivi réel visible : Ondéa (Aix-les-Bains).
- **Fichier à jour une fois sur deux**, sinon vieux de 20 min : BreizhGo 35, Tilt (Lannion), Ar bus (Landerneau).
- **Serveur injoignable** : TCAT (Troyes), Tango (Nîmes), Centre et Nord (Martinique), Distribus (Lamballe).
- **Format SIRI seulement** : Filibus (Chartres), DK'Bus (Dunkerque), Ginko (Besançon), Évolity
  (Montbéliard), CTS (Strasbourg, avec une clé à demander), La Rochelle, Pau, Niort, Saint-Brieuc et d'autres.
