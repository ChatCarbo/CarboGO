# Spécification CarboGO V2 : données, régions et moteur

État au 01/01/2027, d'après le code de la branche `v2`. Ce que voit l'utilisateur est décrit dans
[ce que fait l'app](../SPECIFICATION.md) ; le temps réel hors Île-de-France a
[sa propre page](temps-reel-regions.md). Le cadrage du 19/12/2026, limité au Grand Bassin Parisien,
reste dans l'historique Git.

- [Objectif](#1-objectif)
- [Périmètre](#2-périmètre)
- [Paquets de données](#3-paquets-de-données)
- [Fabrication et publication](#4-fabrication-et-publication)
- [Jonctions et moteur](#5-jonctions-et-moteur)
- [Régions sur le téléphone](#6-régions-sur-le-téléphone)
- [Qualité des horaires](#7-qualité-des-horaires)
- [Temps réel et carte](#8-temps-réel-et-carte)
- [Avancement](#9-avancement)

## 1. Objectif

Couvrir toute la France, outre-mer compris, en gardant une app calculée sur le téléphone, sobre, sans
pisteur et compatible avec F-Droid.

- **Une seule application.** Pas de version par région : le moteur Rust et l'app Android sont uniques.
- **Un train n'existe qu'une fois.** Les trains viennent du flux national de la SNCF ; les paquets de
  région ne contiennent que les autres modes. Exception : la ligne Marseille – Toulon – Nice, absente
  du flux SNCF, vient de ZOU !. Trenitalia a son propre flux, rangé avec les trains.
- **Des données ouvertes**, prises dans l'archive de transport.data.gouv.fr : un seul hôte, des fichiers
  déjà validés, les versions précédentes disponibles. Le flux de Lyon demande un compte Grand Lyon.
- **Une panne reste isolée.** Le flux cassé d'un réseau ne bloque pas les autres paquets.
- **L'Île-de-France est une région comme les autres.** Seuls les trains sont toujours installés.

## 2. Périmètre

22 paquets, 423 flux, plus de 350 réseaux. La liste exacte, avec les sources et les licences, est dans
[regions.toml](../../crates/carbogo-builder/regions.toml). Tailles compressées des horaires publiés
le 29/12/2026, pour 14 jours.

| Paquet | Contenu | Flux | Taille |
|---|---|---|---|
| `fr-trains` | trains de toute la France : TER, Intercités de jour, TGV INOUI, OUIGO, trams-trains ; avec eux, Trenitalia, FlixBus et Corsica Linea | 4 | 1,7 Mo |
| `fr-idfm` | Île-de-France : métro, RER, Transilien, tram, câble, bus | 1 | 14,3 Mo |
| `fr-cvl` | Centre-Val de Loire : Rémi et réseaux urbains | 16 | 1,6 Mo |
| `fr-hdf` | Hauts-de-France, villes, dont Ilévia (Lille) | 37 | 2,4 Mo |
| `fr-hdfcars` | Hauts-de-France, cars interurbains | 11 | 1,3 Mo |
| `fr-nor` | Normandie : Nomad et réseaux urbains | 28 | 1,9 Mo |
| `fr-bfc` | Bourgogne-Franche-Comté : Mobigo et réseaux urbains | 18 | 1,6 Mo |
| `fr-ges` | Grand Est : Fluo et réseaux urbains | 39 | 4,0 Mo |
| `fr-pdl` | Pays de la Loire : Aléop et réseaux urbains, dont Naolib (Nantes) | 20 | 2,1 Mo |
| `fr-bre` | Bretagne : BreizhGo et réseaux urbains, dont STAR (Rennes) | 30 | 2,3 Mo |
| `fr-naq` | Nouvelle-Aquitaine : cars de la Région et réseaux urbains, dont TBM (Bordeaux) | 53 | 3,6 Mo |
| `fr-occ` | Occitanie : liO et réseaux urbains, dont Tisséo (Toulouse) et TaM (Montpellier) | 37 | 3,3 Mo |
| `fr-ara` | Auvergne-Rhône-Alpes sans Lyon : Cars Région et réseaux urbains, dont TAG (Grenoble) | 72 | 4,3 Mo |
| `fr-lyon` | Lyon et le Rhône : TCL | 1 | 1,4 Mo |
| `fr-paca` | Provence-Alpes-Côte d'Azur : ZOU ! et réseaux urbains, dont Marseille et Nice | 32 | 4,6 Mo |
| `fr-cor` | Corse : cars, Bastia, Ajaccio | 7 | 0,1 Mo |
| `fr-reu` | La Réunion | 6 | 0,8 Mo |
| `fr-mtq` | Martinique | 3 | 0,5 Mo |
| `fr-glp` | Guadeloupe | 5 | 0,2 Mo |
| `fr-guf` | Guyane | 1 | 0,1 Mo |
| `fr-myt` | Mayotte | 1 | moins de 0,1 Mo |
| `fr-ncl` | Nouvelle-Calédonie : Tanéo (Grand Nouméa) | 1 | moins de 0,1 Mo |

**Trains à réservation.** Les TGV INOUI et les OUIGO sont compris et toujours proposés, avec la mention
« Réservation obligatoire ». Elle vaut aussi pour les Intercités Paris – Clermont et Paris – Limoges –
Toulouse, Trenitalia, FlixBus, Corsica Linea et le bateau de l'île d'Yeu (`reservation = 1` sur la ligne).
De ces compagnies, seuls les trajets entre deux arrêts de France sont gardés. L'app ne donne pas de prix et ne vend pas de billet.

**Absents**

| Quoi | Pourquoi |
|---|---|
| ICE, Lyria, trains de nuit, OUIGO Train Classique | hors du périmètre choisi |
| BlaBlaCar Bus | dix jours d'horaires à la fois |
| Eurostar, Renfe | surtout l'étranger |
| Corsica Ferries | horaires finis le 31/12/2026 |
| Trains de Corse | fichier arrêté au 9/03/2026, revérifié chaque lundi |
| C'Bus (Châteaubriant) | aucune licence indiquée |
| Téléphérique Papang (La Réunion) | un rythme de passage, pas d'horaires |
| Circuits scolaires | réservés aux élèves |
| Transport à la demande par zone (GTFS-Flex) | pas d'horaire à un arrêt |
| Traversées en mer, bacs et bateaux hors des réseaux ci-dessus | à voir un par un ; les bateaux de ces réseaux sont compris |
| Navettes d'été, flux périmés | hors du périmètre ou inutilisables |

**Choix des flux**

- Un flux par réseau. Un agrégat régional, qui perd parfois un réseau entier, ne sert qu'aux réseaux
  sans flux utilisable, avec le filtre `agencies`.
- Mobigo et Fluo : le flux de la Région, sans les flux départementaux, qui le doublent.
- Les flux TER régionaux sont écartés : ils doublent celui de la SNCF.

**Licences.** `fr-idfm` et `fr-lyon` sont sous Licence Mobilités, d'où un paquet à part pour Lyon. La
SNCF et les cars des Hauts-de-France sont sous ODbL. Chaque paquet cite ses sources (`attribution`),
que l'app affiche. Un flux sans licence bloque la publication. Détail : [NOTICE](../NOTICE.md).

## 3. Paquets de données

Un paquet contient deux fichiers compressés avec Zstandard : `network-<id>.sqlite` (arrêts, lignes,
facteurs CO₂, attributions) et `timetable-<id>.bin` (horaires). Une liste d'arrêts, bien plus petite,
permet de reconnaître la région sans l'installer.

`network` porte aussi, quand le réseau les publie, les sorties de gare (`station_exits`, et `exit_lines` pour le
chemin du quai à la sortie ; Île-de-France seulement) et les quais accessibles sans escalier (`step_free` ; une
ligne absente veut dire « inconnu »). Le format ne change pas : une app plus ancienne ignore ces tables.

Le `manifest.json` de la release donne la liste des paquets. Extrait, pour un seul paquet :

```json
{
  "version": "2027.01.11",
  "schema_version": 2,
  "generated_at": "2027-01-11T04:40:00Z",
  "packs": [
    {
      "id": "fr-cvl",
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
        "timetable": { "name": "timetable-cvl.bin", "…": "…" },
        "stops": { "…": "…" }
      },
      "size_bytes": 1102872,
      "attribution": ["Région Centre-Val de Loire (JVMalin), ODbL", "…"]
    }
  ],
  "realtime": { "…": "…" }
}
```

- Les empreintes sont vérifiées après le téléchargement et après la décompression.
- `fr-idfm` reste marqué `required` pour les anciennes versions de l'app ; sa liste d'arrêts est dans un
  champ `stops` à part, que ces versions ignorent.
- `realtime` est la liste des réseaux suivis en temps réel. Elle peut donc changer sans nouvelle version
  de l'app, sauf dans la 2.0.0-beta.1, qui l'ignore.

## 4. Fabrication et publication

`carbogo-builder` lit `regions.toml`, télécharge les flux et construit les paquets l'un après l'autre.

- **Modes** : le produit SNCF (TER, Intercités, TGV, car) se lit course par course dans le `stop_id`.
  Une ligne TER qui mêle trains et cars devient deux lignes.
- **Circuits scolaires** : une ligne est retirée si elle a le type 712 ou un nom de circuit. Si elle
  porte seulement le nom d'un établissement, elle n'est retirée qu'avec 6 courses au plus le jour le
  plus chargé et aucune le week-end. Les listes `school` et `not_school` corrigent les erreurs ;
  quelques circuits peuvent rester.
- **Arrêts mal renseignés** : une zone sans coordonnées prend la moyenne de ses arrêts, des coordonnées
  inversées sont remises à l'endroit, un arrêt inconnu ne retire que la course concernée.
- **Flux en panne** : jusqu'à trois versions précédentes de l'archive sont essayées.
- **Réseau qui n'a pas publié la suite de ses horaires** : le reste de la région continue. Pendant 60
  jours, ses arrêts et ses lignes restent dans le paquet, sans départ, et le champ `ended` du manifeste
  donne son dernier jour (`"ended": {"TIG": "2026-12-31"}`). Après cette date, l'app affiche « TIG :
  horaires non disponibles après le 31/12/2026 » au lieu de « Aucun trajet ». La 2.0.0-beta.1 ignore ce
  champ, mais garde les arrêts et les favoris.
- **Paquet en échec ou bien trop petit** (moins du quart de sa taille précédente, ou de la moitié pour
  l'Île-de-France et les trains) : le précédent reste publié tant qu'il est valide, avec une alerte s'il
  lui reste moins de 7 jours. Expiré, il quitte le manifeste. Sans version valable de l'Île-de-France ou
  des trains, rien n'est publié.

**Publication.** Le workflow `paquets.yml`, dans `main`, publie 14 jours d'horaires sur la release
`donnees-v3` chaque lundi à partir de 4 h 23 UTC. GitHub retarde ou saute parfois ces tâches : sept passages
sont prévus le lundi, puis un par jour, et chacun ne refait que les paquets qui manquent. Chaque jour, les régions
dont un réseau n'a plus d'horaires sont refaites aussi, et publiées seulement si la suite est parue. Un e-mail part s'il en
manque encore le mardi ou le vendredi. Les horaires de Lyon sont demandés jusqu'à quatre fois, chaque fois depuis
une autre machine. Première publication le 28/12/2026. Comme rien en production ne dépend de `v2`, `main` garde une copie du
programme dans `horaires-v2/`, reportée par `.github/scripts/reprendre-horaires-v2.sh` : une
modification de `regions.toml` ou de `temps-reel.json` n'est publiée qu'après ce report. Les sorties de gare et les
accès sans escalier y sont depuis le 01/01/2027, donc dans les horaires à partir de la publication suivante.

La V1 lit une autre release, `donnees-v2`, qui continue.

## 5. Jonctions et moteur

**Fusion.** Le téléphone fusionne les paquets installés en un seul réseau. L'Île-de-France sert de base
si elle est là (ses noms, ses numéros et le forfait Navigo font foi), sinon les trains. Chaque paquet
garde ses numéros, décalés dans l'ensemble : changer une région n'oblige pas à refaire les autres.

**Jonctions**, trouvées automatiquement (`carbogo-core/src/merge.rs`) :

- une gare SNCF à 150 m au plus d'une gare d'Île-de-France, avec un mot du nom en commun, est la même
  gare ;
- entre deux réseaux, deux arrêts sont reliés à pied à 400 m au plus si l'un est une gare, 200 m sinon ;
- le changement prend le temps donné par le réseau, ou une estimation à pied de 3 min au moins.

**TER en double.** Le flux d'Île-de-France contient des TER coupés à la limite de la région. Ils sont
retirés au profit du train complet, reconnu par son numéro et son jour.

**Recherche** (RAPTOR, en Rust) :

- « Arriver à » part de l'arrivée et remonte le temps ;
- une même course se prend à l'arrêt qui demande le moins de marche ;
- un changement au même arrêt demande 2 min au moins ; d'un train à un autre, 4 min entre RER et
  Transilien, 5 min avec un TER, un Intercités ou un TGV ;
- hors Île-de-France, une course annoncée supprimée est écartée et un autre trajet est proposé ;
- si tous les trajets demandent une réservation, jusqu'à 3 trajets sans réservation sont ajoutés ;
- sans métro, le train d'après est ajouté s'il part moins d'une heure plus tard ;
- une attente de plus de 20 min à une correspondance retarde le départ, en gardant 10 min de marge ;
- « Éviter les escaliers » ne garde que les quais annoncés accessibles, ou supposés l'être pour le tram et le bus.

`tests/oracle.rs` compare à chaque fois 3 000 petits réseaux tirés au hasard à un calcul lent écrit à part. Le
détail des règles est dans [ce que fait l'app](../SPECIFICATION.md#moteur).

## 6. Régions sur le téléphone

- Une région, Île-de-France comprise, s'ajoute seule dès qu'un trajet, un favori ou la position mène à
  moins de **2 km** d'un de ses arrêts, ou si l'on garde sa carte entière. Elle n'est pas retirée.
- La reconnaissance se fait sur le téléphone, avec les listes d'arrêts de toutes les régions.
- Un trajet ou un favori peut télécharger sur réseau mobile. La position seule aussi, sauf si
  le voyageur a coupé le réseau mobile (permis par défaut). Un échec est réessayé après 10 min.
- Outre-mer, les horaires sont à l'heure locale (`Territory.kt`), sans carte hors ligne ni temps réel.

| Version | Horaires dans l'APK |
|---|---|
| APK publié | Île-de-France, trains, listes d'arrêts |
| Préversion « CarboGO beta » et APK d'essai | toute la France, 28 jours |
| F-Droid | rien : trains et listes d'arrêts téléchargés au premier lancement |

## 7. Qualité des horaires

L'app dit, réseau par réseau, ce qui a été contrôlé :

| Mention | Sens | Au 01/01/2027 |
|---|---|---|
| Vérifié par un vrai trajet | quelqu'un a fait le trajet, date affichée | métros 6, 12 et 13, T3b, RER C, Transilien N, TER Paris – Chartres |
| Comparé au calculateur officiel | des trajets tirés au hasard donnent le même résultat | Île-de-France, TAG et M Réso (Grenoble) |
| Au mieux | horaires repris tels que le réseau les publie | tous les autres |

- **Comparaison officielle** (`comparaison.yml`) : trajets comparés aux calculateurs d'Île-de-France
  Mobilités et de Grenoble. Celui de la SNCF attend une clé.
- **Contrôle de chaque réseau** (`reseaux.yml`, chaque mardi depuis `main`) : fiche de
  transport.data.gouv.fr pour tous, temps réel du réseau pour 155 d'entre eux. Le 31/12/2026, 114 sur
  155 concordaient ; les autres avaient surtout trop peu de courses à cette heure. 46 fichiers s'arrêtaient ce
  jour-là sans suite publiée.
- **« Signaler une erreur »** ouvre un ticket GitHub public prérempli, dont le texte est montré avant.

Un réseau est marqué dans `regions.toml` (`verified`, `verified_lines`, `compared`). Mode d'emploi :
[guide de développement](../DEVELOPPEMENT.md).

## 8. Temps réel et carte

- **Île-de-France** : par le relais Cloudflare, commun à la V1 et réservé à cette région.
- **Ailleurs en métropole** : le téléphone lit lui-même le fichier public de la SNCF ou du réseau, sans
  passer par le relais. Réseaux, rythme et données consommées : [temps réel des
  régions](temps-reel-regions.md).
- **Carte hors ligne** : morceaux gardés d'office autour de la position, des trajets et des favoris,
  150 Mo au plus ; régions entières au choix. Release `carte-auto-v2`, publiée chaque mois depuis
  `main`. Détail : [carte](../SPECIFICATION.md#carte).

## 9. Avancement

La 2.0.0-beta.1 est publiée sur GitHub depuis le 26/12/2026, sous le nom « CarboGO beta », à côté de la
V1. La 2.0.0-beta.2 l'a remplacée le 28/12/2026. La version finale, 2.0.0, est signée le 31/12/2026 :
même app que la V1, qu'elle met à jour. Elle est en test interne sur Google Play. La 2.1.0, préparée le
01/01/2027, y ajoute les fonctions marquées « dans la 2.1.0 » ci-dessous.

| Fonction | État |
|---|---|
| Paquets de toute la France, fusion, jonctions, TGV et OUIGO | dans la beta.1 |
| Régions et carte ajoutées d'office, régions entières au choix | dans la beta.1 |
| Réseaux vérifiés, « Signaler une erreur » | dans la beta.1 |
| Temps réel des régions lu par le téléphone, option pour le couper | dans la beta.2 |
| Arrêt qui demande le moins de marche, 2 min au même arrêt, courses supprimées écartées | dans la beta.2 |
| Mention « comparé », recherche par ville voisine, 11 lignes de Grenoble ajoutées | dans la beta.2 |
| Horaires d'une gare choisie dans la recherche, calculés sur le téléphone | dans la beta.2 |
| Liste des gares visitées avec « Y aller » | dans la beta.2 |
| Interface simplifiée, pluie probable, allure de marche, type de vélo, vrais tracés | dans la beta.2 |
| Lignes et tronçons interrompus écartés, bateaux, Trenitalia, FlixBus et Corsica Linea | dans la beta.2 |
| Au moins 4 ou 5 min entre deux trains, abonnement de la région sur chaque trajet | dans la 2.0.0 |
| Sortie à prendre en arrivant, en Île-de-France | dans la 2.1.0 |
| Correspondance serrée, risquée ou sans doute ratée | dans la 2.1.0 |
| Rappel de départ | dans la 2.1.0 |
| Éviter les escaliers des gares, d'après les réseaux qui le disent | dans la 2.1.0 |
| Sans métro, le train d'après proposé avec le premier | dans la 2.1.0 |
| App en anglais, info trafic d'Île-de-France rangée ligne par ligne | dans la 2.1.0 |
| Horaires publiés chaque semaine | en place depuis le 28/12/2026 |

**Reste à faire**

- La signature de la 2.1.0, puis son essai en test interne.
- Revérifier début janvier les 46 réseaux dont le fichier s'arrête le 31/12/2026.
- L'info trafic des régions, et les réseaux dont le temps réel est en SIRI seulement (Strasbourg,
  Besançon, Dunkerque, Montbéliard, Chartres).
- La carte hors ligne et le temps réel outre-mer.
- La sortie de la V2 sur Google Play, après celle de la V1, puis sur F-Droid.

**Ensuite**, dans l'ordre fixé par ChatCarbo le 28/12/2026, rien n'est commencé :

- V3 : guidage vocal, passage par un lieu ;
- V3.5, à confirmer : dernier départ, voiture et parkings relais.
