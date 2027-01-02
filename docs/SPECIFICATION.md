# Spécification CarboGO V1

**Vos trajets en Île-de-France, CO₂ économisé.**

État au 02/01/2027, version **1.0.9**. Ce document décrit ce que fait l'app **aujourd'hui**, d'après
le code de la branche `main`. La V1 couvre l'Île-de-France et ne reçoit plus que des corrections,
jusqu'à son acceptation par Google Play. Le développement continue dans la V2, toute la France :
voir sa [spécification](https://github.com/ChatCarbo/CarboGO/blob/v2/docs/v2/SPECIFICATION-V2.md).

Développeur : ChatCarbo, sur GitHub. Code sous licence AGPL-3.0-or-later.

## Sommaire

1. [Principes](#principes)
2. [Périmètre](#périmètre)
3. [Architecture](#architecture)
4. [Recherche d'itinéraires](#recherche-ditinéraires)
5. [Écran de résultats et onglets](#écran-de-résultats-et-onglets)
6. [Détail d'un trajet](#détail-dun-trajet)
7. [Marche, vélo et Vélib](#marche-vélo-et-vélib)
8. [« Y aller » : guidage et notifications](#-y-aller---guidage-et-notifications)
9. [Temps réel et perturbations](#temps-réel-et-perturbations)
10. [CO₂ économisé](#co₂-économisé)
11. [Litres de prout et succès](#litres-de-prout-et-succès)
12. [Affluence et placement dans la rame](#affluence-et-placement-dans-la-rame)
13. [Favoris, évitements, export et import](#favoris-évitements-export-et-import)
14. [Données hors ligne](#données-hors-ligne)
15. [Carte](#carte)
16. [Relais temps réel](#relais-temps-réel)
17. [Vie privée et permissions](#vie-privée-et-permissions)
18. [Performances mesurées](#performances-mesurées)
19. [Build et intégration continue](#build-et-intégration-continue)
20. [Identité visuelle](#identité-visuelle)
21. [Feuille de route](#feuille-de-route)
22. [Sources](#sources)

## Principes

- **Gratuite, sans publicité, sans statistiques, sans services Google.** Distribution sur GitHub
  Releases et Google Play (test fermé d'abord), puis F-Droid.
- **Hors ligne d'abord.** Les itinéraires sont calculés sur le téléphone, sans réseau.
  Le réseau ne sert qu'au temps réel, aux adresses, au chemin piéton dans les rues, au
  Vélib, au fond de carte en ligne et à la mise à jour hebdomadaire des horaires.
- **Sobre.** Aucune activité en arrière-plan hors mise à jour des horaires et trajet
  lancé par l'utilisateur ; le GPS ne tourne que l'app ouverte ou pendant « Y aller ».
- **Rien ne quitte le téléphone** : favoris, compteur de CO₂ et succès restent en local
  et sont exclus des sauvegardes Android dans le cloud.

## Périmètre

Toute la zone Navigo (Île-de-France, zones 1 à 5), d'après le GTFS d'Île-de-France
Mobilités :

| Mode | Contenu |
|---|---|
| Métro | lignes 1 à 14, 3bis, 7bis |
| Ferré | RER A à E, Transilien H, J, K, L, N, P, R, U, V, TER dans le GTFS IDFM |
| Tramway et tram-train | toutes les lignes de tram et de tram-train |
| Câble | C1, funiculaire de Montmartre |
| Bus | tous les bus (RATP, Optile, Noctilien) |

Les gares Transilien hors Île-de-France restent desservies et portent la mention
« hors forfait Navigo ». Le paquet horaires complet, bus compris, pèse environ 14 Mo
compressé (28/12/2026).

Pas de trottinettes, de véhicules en libre-service sans station, de VTC ni de taxis
(choix du projet). Pas de prix des billets.

## Architecture

| Couche | Choix |
|---|---|
| Interface | Kotlin + Jetpack Compose (Material 3), une seule activité |
| Carte | MapLibre Native Android ; fond OpenFreeMap (style Liberty) en ligne, ou carte hors ligne en option |
| Cœur | Rust : RAPTOR, recherche de gares, réseau SQLite, CO₂, affluence |
| Pont | UniFFI (liaisons Kotlin générées, via JNA) |
| Temps réel, guidage, Vélib, export | Kotlin, côté app |
| Localisation | `LocationManager` d'Android, sans Google Play Services ; GPS seul s'il le faut, cherché jusqu'à 3 min |

**Téléphones** : Android 8 au moins pour installer l'app, Android 10 et 3 Go de mémoire au moins
d'après les essais (Android 8 et 9 pas essayés). APK en `arm64-v8a` et `armeabi-v7a` (32 bits, plus
lent). La carte se dessine avec Vulkan, ou OpenGL si le téléphone n'a pas Vulkan
(`android-sdk-vulkan-opengl`).

```
Cargo.toml                 workspace Rust
crates/
  carbogo-raptor/         format du paquet horaires et algorithme RAPTOR, sans I/O
  carbogo-builder/        CLI : GTFS IDFM -> paquets de données
  carbogo-core/           réseau (SQLite), recherche de gares, itinéraires, CO₂
  carbogo-ffi/            façade UniFFI appelée par l'app
android/                   app Kotlin/Compose + MapLibre Native
relay/                     Worker Cloudflare + bucket R2 privé : relais PRIM
.github/workflows/         rust, android, relais (tests) ; donnees, carte (publication) ; mesures
```

## Recherche d'itinéraires

### Départ, arrivée et heure

- Saisie d'une gare (recherche en mémoire, sans accents), d'une adresse (géocodage en
  ligne de la Géoplateforme IGN, après une courte pause de frappe), de « Ma position »
  ou d'un favori.
- La **ville** s'affiche devant le nom d'un arrêt (« Paris · Nation »), en italique dans les
  recherches, sauf si le nom la dit déjà (« Versailles Rive Droite »). Elle se cherche aussi : taper
  une ville donne d'abord ses gares.
- Un départ choisi n'est jamais remplacé par « Ma position » quand la localisation arrive après.
- « Ma position » est **relue à chaque recherche** : en ouvrant l'écran de recherche, puis en lançant le
  calcul. Les trajets s'affichent tout de suite depuis la dernière position connue ; si la position relue en
  est à 100 m ou plus, ils sont refaits. Un trajet déjà ouvert ne change pas : la liste est refaite au retour.
- Appui long sur la carte : le point devient la destination.
- **Choix des stations sur la carte** : autour d'un point, l'app montre les gares et
  arrêts proches avec le tracé de leurs lignes ; l'utilisateur en touche une ou
  plusieurs, qui deviennent les seuls points de montée (ou de descente). Sans choix,
  toutes les stations à distance de marche sont prises.
- « Partir à » ou « Arriver à », un jour (jusqu'à 13 jours plus tard, dans la limite des
  horaires installés) et une heure modifiables ; boutons −15 min et +15 min.

### Moteur

RAPTOR (`carbogo-raptor`) donne en une passe les trajets les plus rapides pour 0, 1,
2… correspondances, en tenant compte des lignes, modes et gares évités, et des courses
de la veille qui circulent après minuit.

Une même course qui passe à plusieurs arrêts accessibles se prend à celui qui demande le
moins de marche : on ne marche pas en arrière vers un bus qui va passer devant soi, et on
l'attend sur place après une correspondance.

La liste « Suggérés » (`suggest`) enchaîne plusieurs passes et fusionne les résultats :

1. calcul de base, tous modes, plus les départs suivants dans les **20 minutes** ;
2. calcul sans bus, pour que les meilleures options ferrées apparaissent même quand un
   bus est plus rapide ;
3. calcul avec au plus **400 m** de marche au départ et à l'arrivée, pour ne pas
   masquer les trajets en transport derrière une longue marche vers une gare lointaine ;
4. alternatives : la ligne principale de chaque trajet trouvé est interdite tour à
   tour, jusqu'à **10** suites de lignes distinctes.

Puis :

- doublons retirés ;
- un trajet plus lent que le plus rapide de **10 à 30 min** selon la durée du trajet,
  sans moins de correspondances, est écarté ;
- un trajet **battu sur tous les plans** (départ, arrivée, correspondances, marche,
  CO₂) par un autre n'est pas proposé ;
- un trajet sans véhicule, vers une adresse proche, devient une **marche directe**, proposée une seule
  fois, au lieu de deux marches bout à bout par une gare.

« Arriver à » cherche le départ le plus tardif qui arrive à l'heure (`suggest_arrive_by`),
par une recherche inversée depuis l'heure voulue, sans remonter à la veille de la date demandée.

Sans aucun trajet à l'heure demandée (le soir, par exemple), l'app cherche dans les trois jours
suivants et propose le premier trajet, avec un bouton pour l'ouvrir.

### Conventions de calcul (audit de décembre 2026)

- Heures du GTFS à la seconde arrondies prudemment à la minute : arrivées vers le haut,
  départs vers le bas, pour ne jamais proposer une correspondance impossible.
- Courses du lendemain prises en compte jusqu'à 4 h après l'heure demandée.
- `pickup_type` / `drop_off_type` = 1 respectés, correspondances interdites
  (`transfer_type` = 3) appliquées ; courses de `frequencies.txt` écartées et signalées
  dans le rapport du builder.
- Correspondances à pied : `transfers.txt` du GTFS d'abord ; en repli, ligne droite × 1,3
  à 4,5 km/h entre gares proches.
- Changer de véhicule **au même arrêt** (même quai) prend au moins **2 min** ; rien n'est
  ajouté pour le premier véhicule, ni après une correspondance à pied.
- Une **gare évitée** n'accepte ni montée, ni descente, ni correspondance, et une course
  qui la traverse y est coupée.

## Écran de résultats et onglets

En-tête : départ → arrivée, sélecteur « Partir à / Arriver à », jour et heure, −15 /
+15 min. Le panneau des résultats défile en entier ; sa poignée (ou un glissé) l'agrandit
jusqu'à masquer la carte.

Trois onglets se partagent la liste. **Un trajet n'apparaît que dans un seul onglet.**

| Onglet | Contenu | Ordre |
|---|---|---|
| **Rapide** (par défaut) | les trajets qui ne sont pas dans Confort | d'abord, parmi les départs des 20 prochaines minutes, le temps de trajet le plus court ; puis les autres par heure d'arrivée (de départ en « Arriver à ») |
| **Confort** | les trajets avec moins de correspondances que le plus rapide, ou au moins **3 min de marche en moins** à correspondances égales ; l'onglet disparaît s'il n'y en a aucun | correspondances, puis marche, puis heure |
| **Écolo** | à pied, à vélo, en Vélib, puis les trajets mixtes vélo ou marche + transports | voir [Marche, vélo et Vélib](#marche-vélo-et-vélib) |

Une **carte par suite de lignes** : les départs suivants du même trajet s'affichent
dessous (« Aussi à 8:51 »). Chaque carte montre les pastilles des lignes, une barre
proportionnelle aux étapes, la durée, le départ, l'arrivée, les correspondances et la
marche, le CO₂ économisé et l'affluence estimée.

- Le trajet de référence (le plus rapide hors lignes interrompues) porte « Le plus
  rapide ».
- **Feuille « Le plus écolo »** : le trajet en transport qui émet le moins de CO₂ porte
  une petite feuille, dans l'onglet où il se trouve (seulement s'il émet moins qu'au
  moins un autre).
- **Ligne de comparaison** sous chaque autre trajet : « + 2 min mais − 58 % de CO₂ » ou
  « + 7 min · 2× plus de CO₂ ».
- Les lignes et tronçons interrompus ne sont pas proposés (voir [Temps réel et perturbations](#temps-réel-et-perturbations)).
  Un trajet dont PRIM ne précise pas le tronçon coupé est placé à la fin.
- Évitements actifs rappelés au-dessus de la liste, retirables d'un geste.

## Détail d'un trajet

- Durée, horaires, correspondances, CO₂ du trajet comparé à la voiture (deux barres).
- Badge **« Couvert par le forfait Navigo »**, ou badge orange qui nomme la première
  gare hors forfait (montée, gares desservies ou descente). Le forfait s'arrête à la dernière gare
  d'Île-de-France ; au-delà, seule Malesherbes l'accepte. Seuls les trains, et les bus qui les remplacent,
  en font sortir : un bus d'Île-de-France Mobilités reste couvert, même devant la gare de Dreux. D'après les
  zones tarifaires du GTFS, corrigées par une liste de gares (`classify.rs`). Ce n'est pas la grille
  tarifaire officielle.
- Pour chaque étape en véhicule : ligne, direction, nombre d'arrêts, durée, distance,
  CO₂ ; voie ou quai et train long ou court quand PRIM les donne ; affluence ; conseil de
  placement dans la rame avant une correspondance.
- **Voir les arrêts** (ou double tap sur l'étape) : tous les arrêts avec leur heure de
  passage, recalée sur le temps réel quand un retard est annoncé au départ ; pendant le
  trajet, les arrêts passés sont grisés.
- **Prochains passages** (ou appui sur la ligne de l'étape) : les départs suivants de
  cette ligne depuis la gare de montée (sur 2 h), avec leur heure d'arrivée à la gare de
  descente.
- Éviter cette ligne ou cette gare et recalculer ; partager le trajet en texte ;
  ajouter le trajet aux favoris (étoile).

## Marche, vélo et Vélib

Tous dans l'onglet **Écolo**, jusqu'à 1 h 30 de trajet pour la marche, le vélo et le
Vélib.

| Mode | Calcul |
|---|---|
| À pied | vol d'oiseau × 1,3 à 4,5 km/h |
| Vélo (personnel) | vol d'oiseau × 1,3 à **12 km/h**, plus 2 min pour détacher et attacher le vélo |
| Vélib | marche jusqu'à une station de départ, vélo à 12 km/h, marche depuis la station d'arrivée |
| Mixte | vélo ou marche jusqu'à une gare, puis transports ; au plus **30 min** de vélo et de marche en tout (correspondances à pied entre deux gares comprises, pas les changements de quai) ; 2 min comptées pour garer le vélo ; au plus 4 propositions, une par suite de lignes et par mode d'accès |

**Vélib** : au plus 8 stations à moins de 800 m de chaque bout ; au départ une station
qui loue et a au moins un vélo (mécanique ou électrique), à l'arrivée une station qui
accepte les retours et a au moins une place. Conventions annoncées comme telles : 1 min
pour prendre le vélo, 1 min pour le rendre, 3 min de plus si la station n'a qu'un vélo
ou qu'une place. Données : flux GBFS public de Vélib Métropole (licence ODbL), lu
directement par le téléphone ; stations gardées un jour, disponibilités relues au plus
chaque minute, pas pendant un trajet Vélib suivi. Le CO₂ prend le facteur du vélo
électrique quand il ne reste aucun vélo mécanique au départ.

Les trajets mixtes ne sont pas calculés en « Arriver à ».

## « Y aller » : guidage et notifications

Un appui sur « Y aller » lance un **service au premier plan** avec une notification
permanente (étape en cours, bouton « Arrêter »). Il s'arrête à l'arrivée ou après 3 h.

- **Consigne en cours**, en haut du trajet et dans la notification : « Métro 4 direction
  Porte de Clignancourt · Descends à Strasbourg–Saint-Denis dans 3 arrêts ».
- **Alertes sonores** : départ dans 2 min (ligne, direction, voie si connue), puis
  « Descends à la prochaine » avec la correspondance suivante.
- **Progression** : estimée par les horaires (sous terre), recalée par le GPS en surface.
  Dans un véhicule, ou au-delà de 20 km/h dans les 3 dernières minutes, le GPS ne sert
  qu'à compter les arrêts : jamais de « trajet quitté » ; une position toutes les 30 s,
  puis GPS précis 2 min avant la descente et à pied. Positions de plus de 100 m d'erreur
  ignorées.
- **Hors du chemin, à pied ou à vélo** (plus de 30 m) : recalcul depuis la position, de
  tout le trajet s'il reste un train ou un bus, sinon du chemin seul. Le nouveau chemin
  part de préférence devant soi ; jamais de demi-tour imposé.
- **Loin du trajet** (plus de 250 m) : « Tu t'es écarté du trajet », avec « Recalculer »
  ou « Ignorer ».
- **Arrivée** : à moins de 60 m de la gare de l'étape suivante, la marche est terminée. Un
  trajet qui finit à pied ou à vélo s'arrête à moins de 10 m de l'arrivée ; si le GPS est décalé,
  après 2 min à moins de 30 m (60 m pour une gare), ou 10 min à moins de 150 m. Un trajet qui
  finit en véhicule s'arrête à moins de 150 m de la gare. Déjà arrivé au départ, l'app prévient
  « Tu es déjà à X m de … ».
- **Navigation à pied** : carte centrée sur l'utilisateur et orientée dans son sens de
  marche (cap GPS, boussole à l'arrêt), bouton « Recentrer », bandeau vert avec la flèche
  de la prochaine manœuvre, sa distance, la rue et le reste du chemin. Double tap sur la
  carte, appui sur la poignée, ou glissé sur le haut du panneau (poignée, durée et
  heures) : carte en grand ou trajet en grand.
- **Chemin piéton réel** : service d'itinéraire de la Géoplateforme IGN (gratuit, sans
  clé), appelé par le téléphone ; recalculé à plus de 30 m d'écart ; 200 derniers
  chemins en cache ; sans réseau, ligne droite. Position recalée sur le chemin à moins de
  25 m ; position réseau ignorée si le GPS a répondu il y a moins de 10 s.
- Le vélo personnel et le Vélib s'ouvrent comme la marche (chemin IGN, guidage).
- Seuls les trajets suivis jusqu'à l'arrivée comptent dans le compteur de CO₂.

Sans localisation, « Y aller » ne démarre pas : un message l'explique et le bouton « Activer la
localisation » s'affiche au-dessus.

L'app propose, au premier « Y aller », de l'exclure de l'optimisation de batterie pour
que le guidage continue écran éteint.

## Temps réel et perturbations

Par le [relais gratuit](#relais-temps-réel) de CarboGO, ou avec sa propre clé PRIM
(Réglages → Temps réel, chiffrée avec Android Keystore, jamais exportée).

- **Prochains départs** : état du départ de chaque étape (« à l'heure », « retardé
  22:50 », « supprimé ») et prochains passages en direct ; voie ou quai, train long ou
  court quand l'exploitant l'indique.
- **Rapprochement avec les horaires** : par la référence de course SIRI quand elle
  correspond au `trip_id` GTFS gardé dans le paquet, sinon prudemment (ligne, heure prévue
  à 90 s près, destination).
- **Info trafic** : pastilles « i » orange (perturbé) ou rouge (interrompu) sur les lignes,
  à côté de leur nom ; sur l'accueil, une rangée « Interrompu » et une rangée « Perturbé »,
  écran « État du trafic » avec le message officiel IDFM (bus seulement s'ils figurent
  dans les trajets affichés). Dernière info connue affichée sans réseau.
- **Gares non desservies** : évitées à la montée et à la descente pour les recherches du
  jour, et listées dans « État du trafic ». Des arrêts non desservis rendent la ligne
  « perturbée », jamais « interrompue ». Une gare évitée l'est pour toutes ses lignes.
- **Trafic interrompu** : la ligne, ou seulement le tronçon entre deux gares, est écarté de la recherche
  pour un départ pendant l'interruption, un autre jour compris. La ligne reste proposée ailleurs. Si le
  trajet habituel y passait, l'app le dit au-dessus de la liste (« RER B interrompu entre Antony et Le
  Guichet. Les trajets proposés l'évitent. »), avec le message officiel. Une interruption apprise après la
  recherche fait recalculer la liste. Les bus de remplacement que l'opérateur annonce sans horaires ne
  sont pas proposés.
  - Le tronçon vient de `impactedSections`, l'interruption du texte : PRIM classe « perturbée » une ligne
    coupée sur un tronçon et ralentie ailleurs. Dans ce cas, les gares du tronçon doivent être celles du
    texte, et des travaux dont « les horaires tiennent compte » ne sont pas écartés une seconde fois.
  - Tronçon coupé que PRIM ne précise pas : le trajet passe à la fin, et un contournement est cherché.
- **Ligne déviée** : elle reste proposée, sans monter ni descendre aux arrêts sautés, dans le sens annoncé.
- Rafraîchissement seulement quand l'écran est visible, ou pendant « Y aller ». Son rythme dépend du
  départ (`LivePace.kt`) : toutes les 30 s dans les 10 minutes qui le précèdent (chaque minute pendant
  « Y aller », écran éteint) ; pour une correspondance, une fois à la moitié du transport précédent, puis
  toutes les 2 min à partir de 10 min avant d'y arriver ; pour le premier départ, toutes les 2 min dans
  l'heure qui précède, toutes les 10 min avant. Info trafic toutes les 5 min. Sans « Y aller », tout
  s'arrête après 10 min sans toucher l'app.
- **Panne** (relais injoignable, quota épuisé, clé refusée, pas de réseau) : un message
  au-dessus des trajets et dans « État du trafic » dit que le temps réel est indisponible,
  que les horaires prévus restent valables et, avec le relais, qu'on peut saisir sa propre
  clé PRIM. Une info trafic que le relais n'a pas pu renouveler depuis 90 min compte comme
  une panne : l'app n'affiche alors plus « Trafic normal ».

## CO₂ économisé

Chaque trajet affiche le CO₂ évité par rapport au même déplacement en voiture,
calculé hors ligne.

| Mode | g CO₂e par voyageur-km |
|---|---|
| Voiture moyenne, par passager (référence) | 160 |
| Bus | 122 (valeur « bus thermique », prudente) |
| RER, Transilien | 9,78 |
| TER | 27,69 |
| Métro | 4,44 |
| Tramway, tram-train, câble | 4,28 |
| Vélib électrique | 11 |
| Vélo personnel, Vélib mécanique | 0,17 |
| Marche | 0 |

Source : ADEME, Base Empreinte, via Impact CO₂ (relevé du 14/12/2026). Voiture : Base Carbone, facteur
43809, voiture moyenne, tous trajets (relevé du 26/12/2026) ; 142 g jusqu'à la 1.0.3. Les facteurs sont
dans `network.sqlite` et suivent le paquet de données.

- Trajet : somme, par étape, de la distance le long du tracé × facteur du mode.
- Voiture : vol d'oiseau entre départ et arrivée × 1,3 × 160 g.
- **CO₂ économisé = voiture arrondie à 10 g − trajet arrondi à 10 g** ; rien n'est
  affiché si le résultat est nul ou négatif. Ainsi marche, vélo et Vélib affichent la
  même économie pour un même déplacement.

### Compteur et « Mon CO₂ »

- Accueil : cette semaine, ce mois, depuis le début, avec une équivalence.
- Écran **Mon CO₂** : vue mois (histogramme des 12 derniers mois, mois en cours mis en
  avant) et vue année, meilleur mois, régularité (semaines d'affilée avec au moins un
  trajet suivi), classement des mois.
- Chaque ajout ne garde que la date, l'heure d'arrivée, les grammes (trajet, voiture,
  économie) et le libellé du trajet. Bouton « Remettre à zéro ».
- **Équivalences** choisies pour que le nombre reste lisible : km en voiture (0,16 kg),
  repas avec du bœuf (4,97), repas végétarien (0,85), aller-retour Paris–Marseille en TGV
  (4,4), jean (25,09), smartphone (80,16), aller-retour Paris–New York en avion (2 060).
  Source : équivalents d'Impact CO₂ (ADEME, Licence Ouverte).

## Litres de prout et succès

**Litres de prout** (réglage, désactivé par défaut) : une unité ludique, avec une petite
vache dessinée, remplace les kg de CO₂ dans les pastilles, les comparaisons et les
compteurs. Par convention de jeu annoncée comme telle, le prout compte comme du méthane
pur : 0,668 g de méthane par litre à 20 °C × PRG100 27,0 (GIEC AR6, GHG Protocol)
≈ 18 g de CO₂e. Aucune source ne mesure le volume d'un pet de vache. Écran « Compteur de
prout » : le CO₂ évité du jour face à la voiture.

**Sans l'unité ludique**, « Mon CO₂ » montre seulement le CO₂ économisé et un graphe, par mois ou
par an : ni vache (un nuage vert « CO₂ » à la place), ni compteur du jour, ni succès, ni leurs
notifications.

**Succès**, montrés avec l'unité ludique, calculés et gardés sur le téléphone :

| Succès | Condition |
|---|---|
| Petite vache | premier trajet Écolo suivi jusqu'au bout |
| Vache verte | 1 kg de CO₂ évité au total |
| Reine des prés | 100 kg de CO₂ évités au total |
| Troupeau | 7 jours d'affilée avec un trajet Écolo suivi |
| Pâturage sans moteur | 10 trajets entièrement à pied ou à vélo (vélo personnel ou Vélib) |
| Mois au vert | un mois civil entier, avec au moins un trajet suivi, sans prendre le trajet le plus émetteur |

L'écran « Succès » affiche le nombre obtenu (« 5 sur 6 »), la date de chaque succès et
une barre de progression pour les autres ; une notification salue chaque nouveau succès
(désactivable). Les seuils sont des choix de jeu, pas des données scientifiques.

## Affluence et placement dans la rame

**Affluence estimée** (étapes en train, métro ou tram) : foule attendue à la gare de
montée et gare la plus chargée du parcours, de « calme » à « très chargée ».

- Entrées par heure = validations par jour (moyenne par type de jour : semaine, samedi,
  dimanche et fêtes) × part de l'heure dans le profil horaire de la gare, d'après les
  validations du réseau ferré publiées chaque trimestre par IDFM.
- Niveau = le plus bas de deux échelles : par rapport à toutes les gares (50e, 80e et 95e
  centiles des heures de semaine de 6 h à 22 h) et par rapport à l'heure de pointe de la
  gare (moins de 30 %, 60 %, 85 % du pic).
- Ce sont des entrées en gare, pas l'occupation des trains (donnée non ouverte). Pas de
  comptage publié pour les arrêts de tram.

**Placement dans la rame** : avant une correspondance, « monte plutôt en tête, au
milieu ou en queue de rame », en comparant dans le sens de marche la position du quai de
descente et celle du quai de la ligne suivante (positions moyennes des arrêts du GTFS).
Au milieu sous 20 m (métro, tram) ou 50 m (RER, train) ; rien au-delà de 500 m ; pas de
conseil pour la dernière descente.

## Favoris, évitements, export et import

- **Favoris** : Maison, Travail, autres gares, et trajets (étoile du détail), affichés sur
  l'accueil. **Autour de vous** : prochains départs des gares proches, quand la
  localisation est accordée. Tous les arrêts à moins de 800 m sont lus, jusqu'à 12 lignes, et la gare
  ou la station la plus proche y garde sa place.
- **À éviter** : modes, lignes et gares, pour une recherche ou de façon permanente.
- **Langue** (en tête des réglages) : automatique, français ou anglais. Automatique suit le téléphone :
  français s'il est en français, sinon anglais. Chaque texte est écrit dans les deux langues avec `tr()`
  (`Lang.kt`). Restent en français : les noms des gares et des rues, et les messages d'info trafic d'IDFM.
- **Export / import** (Réglages) : favoris, évitements, réglages, compteur de CO₂ et
  succès dans un fichier JSON, via le sélecteur de fichiers d'Android (aucune
  permission). Gares notées par leurs zones d'arrêt IDFM et lignes par leur identifiant
  GTFS, pour rester valables d'un paquet à l'autre. L'import fusionne sans rien effacer :
  trajets réunis sans doublon, chaque jour garde le plus grand total, chaque succès sa
  date la plus ancienne ; les réglages du fichier sont repris. La clé PRIM n'est jamais
  exportée.

## Données hors ligne

Le réseau n'est pas figé dans l'APK : la routine **Données** (GitHub Actions, chaque
lundi à partir de 3 h 23 UTC) compile le GTFS IDFM en un paquet publié sur la release
`donnees-v<format>`. L'APK de GitHub et la version Google Play embarquent un paquet pour fonctionner
dès l'installation ; la version F-Droid le télécharge au premier lancement.
GitHub retarde ou saute parfois ces tâches : sept passages sont prévus le lundi, puis un par jour. Chacun
s'arrête aussitôt si les horaires de la semaine sont en ligne.

| Fichier | Contenu |
|---|---|
| `network.sqlite` | lignes, gares regroupées, recherche, tracés, quais, zones tarifaires, affluence, facteurs de CO₂, `trip_id` GTFS, identifiant de génération |
| `timetable.bin` | horaires de tous les modes sur 14 jours, lus sans copie par RAPTOR |
| `manifest.json` | format, version, jours couverts, tailles et empreintes SHA-256 |

**Format 2** (depuis l'audit de décembre 2026, release `donnees-v2`) :

- un identifiant de génération (`dataset_id`) commun aux deux fichiers : l'app refuse
  un mélange de deux paquets et revient à celui de l'APK ;
- restrictions de montée et de descente (`pickup_type`, `drop_off_type`) dans les
  horaires ;
- le chiffre de la release est le format : il augmente quand une ancienne app ne sait
  plus lire le paquet. Les anciennes versions gardent `donnees-v1`, qui n'est plus mise
  à jour.

**Mise à jour dans l'app** : au plus une vérification par 20 h, sur tout réseau par défaut
(réseau mobile coupé dans les réglages : en Wi-Fi, sauf si les horaires expirent dans moins de
3 jours, avec reprise dès que le Wi-Fi revient),
environ 14 Mo, empreintes vérifiées, installation atomique sans nouvelle version de
l'APK. Favoris et évitements suivent le changement de paquet. Réglages → Horaires : dates
couvertes, « Vérifier maintenant », réseau mobile autorisé ou non. L'accueil prévient
quand les horaires expirent.

**Fin des horaires** (`DataEnd.kt`) : pour une date après le dernier jour couvert, la recherche dit
« Horaires non disponibles après le 3 janvier », et comment en obtenir de nouveaux. Même message
quand aucun trajet n'est trouvé et que les jours suivants ne sont pas couverts.

**Fichiers abîmés** : les horaires installés sont vérifiés en entier une seule fois, puis ouverts
directement aux lancements suivants. Si une recherche échoue ou ne trouve rien, ils sont relus en
entier, une fois par lancement, et reconstruits au besoin.

Garde-fous de publication : fichiers nommés avec leur version, manifeste envoyé en
dernier, version précédente gardée en ligne, et un paquet deux fois plus petit que le
précédent n'est pas publié.

## Carte

- **En ligne** : fond OpenFreeMap (style Liberty, gratuit, sans clé), cache de MapLibre.
- **Hors ligne** (option, Réglages → Carte hors ligne) : la carte de l'Île-de-France et des
  gares desservies au-delà, plus environ 5 km. La routine **Carte** (le 1er du mois)
  construit avec Planetiler, à partir d'OpenStreetMap, des tuiles au schéma OpenMapTiles et au
  format MLT, avec le style Liberty, ses polices et ses pictogrammes. Elle les découpe en
  morceaux compressés en Zstandard (niveau 19) sur la release `carte-auto-v2`, commune avec la
  V2. `ReunirZooms.java` y met dans le zoom 13 tout le contenu du zoom 14, que MapLibre agrandit,
  et réunit les bâtiments en blocs à plat, sans hauteur ; les rues gardent leur tracé. L'app télécharge tous les morceaux de la zone (105 Mo le 24/12/2026, contre 276 Mo avant),
  vérifie chaque empreinte, décompresse une fois et range les tuiles en gzip dans une base
  MBTiles que MapLibre lit directement. Un téléchargement interrompu reprend où il en était.
  La mise à jour, vérifiée chaque semaine (Wi-Fi seulement), ne reprend que ce
  qui a changé. Désactiver l'option supprime la carte.
  La release `carte-v1` reste en ligne et à jour pour les versions 1.0.0 à 1.0.2.
- Tracés, gares et trajet sont dessinés par l'app depuis `network.sqlite`.

## Relais temps réel

La clé PRIM n'est jamais dans l'APK. Un Worker Cloudflare gratuit et un bucket R2 privé
la gardent (voir [`relay/README.md`](../relay/README.md)).

- `GET /arrivals?stops=…` (1 à 10 zones d'arrêt) : prochains passages, cache partagé de
  30 s par zone d'arrêt.
- `GET /traffic` : info trafic recopiée telle quelle depuis PRIM toutes les 2 min (10 min
  entre 1 h et 5 h) par une tâche planifiée, qui n'écrit rien si elle n'a pas changé ;
  c'est l'app qui la réduit. Cache de 60 s et ETag.
- `GET /health` : version, clé présente, état de la dernière copie.
- `GET /trips?t=…` : temps réel des régions. La V1 ne l'appelle pas. Il ne sert plus qu'à la
  préversion 2.0.0-beta.1 : depuis le 26/12/2026, la V2 lit elle-même les fichiers des réseaux.
- Le relais est commun aux deux versions ; son code de référence est ici, dans `main`, d'où il est
  déployé.
- Limite de 30 requêtes par minute et par IP, en mémoire ; aucun journal d'IP. Au-delà
  du quota gratuit de Cloudflare, l'app affiche les horaires théoriques.

Quotas PRIM obtenus d'IDFM : 1 000 000 d'appels par jour sur « Prochains passages
(requête unitaire) », 18 000 sur l'info trafic globale.

## Vie privée et permissions

| Permission | Usage |
|---|---|
| `INTERNET`, `ACCESS_NETWORK_STATE` | temps réel, adresses, chemin piéton, Vélib, carte, horaires |
| `ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION` | demandées au premier usage ; app ouverte et « Y aller » seulement |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_LOCATION`, `WAKE_LOCK` | guidage « Y aller » (verrou de 3 h au plus) |
| `POST_NOTIFICATIONS` | guidage et succès, demandée au premier « Y aller » (Android 13+) |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | proposée pour le guidage écran éteint ; absente de la version Google Play, qui ouvre la liste des réglages |

Ce qui sort du téléphone : [règles de confidentialité](CONFIDENTIALITE.md).

Pas de `ACCESS_BACKGROUND_LOCATION`. Pas de bloc de dépendances chiffré par Google dans
l'APK (F-Droid).

## Performances mesurées

**Sur téléphone**, version 1.0.3 signée, Zenfone Max Pro M1 (Android 10), moyenne de 5 mesures le
26/12/2026 : première image en 0,5 s, prêt à chercher un trajet en 1,8 s (1,0 à 3,9), mémoire vive
198 Mo. L'accueil s'affiche avant la fin du chargement des horaires. Méthode et comparaison avec
d'autres applications : [README](../README.md#rapide-et-légère).

**Moteur seul**, sur ordinateur, pas sur un téléphone :

| Mesure | Résultat |
|---|---|
| RAPTOR seul, 1 000 requêtes au hasard (16/12, paquet de 7 jours) | 14,8 ms en médiane, 30,1 ms au pire |
| « Partir à », 40 trajets, avant et après l'accélération du 21/12 (4 cœurs) | médiane de 680 à 166 ms |
| « Arriver à », 14 trajets types, avant et après la recherche inversée (paquet du 21/12, 4 cœurs) | médiane de 668 à 93 ms |

Le moteur d'itinéraire est compilé pour la vitesse (le reste de la bibliothèque pour la taille) et les
passes indépendantes sont menées de front (4 fils au plus). Détail des mesures :
[guide de développement](DEVELOPPEMENT.md#calcul-ditinéraire).

## Build et intégration continue

Cargo compile le cœur Rust en bibliothèques `.so` (via `cargo-ndk`), Gradle génère les
liaisons Kotlin UniFFI, embarque le paquet de données de `out/` et assemble un APK par
ABI, arm64-v8a et armeabi-v7a (x86_64 pour les émulateurs de la CI). Outils : Rust et ses cibles Android, `cargo-ndk`,
JDK 17, SDK Android avec le NDK r30. Détail des commandes dans le
[guide de développement](DEVELOPPEMENT.md#app-android).

| Workflow | Rôle |
|---|---|
| `rust.yml` | tests Rust, clippy |
| `android.yml` | tests unitaires Kotlin et APK de debug à chaque push |
| `version.yml` | APK signés en brouillon de release et AAB signé pour Google Play, à la demande |
| `relais.yml` | tests du relais |
| `donnees.yml` | paquet horaires chaque lundi, avec un rattrapage chaque jour (release `donnees-v2`) |
| `paquets.yml` | horaires de la V2 chaque lundi, avec un rattrapage chaque jour (release `donnees-v3`) |
| `reseaux.yml` | contrôle de chaque réseau de la V2 auprès de sa source officielle, chaque mardi |
| `co2.yml` | facteurs CO₂ de la V2 comparés à ceux de l'ADEME, chaque mois |
| `carte.yml` | carte hors ligne chaque mois (releases `carte-auto-v2`, et `carte-v1` pour les versions 1.0.0 à 1.0.2) |
| `mesures.yml` | mesures de temps de calcul, à la demande |

La clé de signature est hors du dépôt, qui reste compilable sans secret. Google signe la version du
Play Store avec sa propre clé : pour passer de GitHub au Play Store, ou l'inverse, il faut exporter
ses données, désinstaller, réinstaller puis importer.

## Identité visuelle

Logo : un « C » formé de lignes de transport, avec deux arrêts et une flèche. Palette
de l'interface : bleu marine `#1E3A66` (texte, titres), vert forêt `#1F6B35` (CO₂,
boutons, onglet actif), orange `#E9A23B` (trajet le plus émetteur, perturbations), fonds
`#F6FAF4` et `#E3F3E6`, bordures `#D5E8D4`. Les couleurs officielles des lignes sont
gardées sur les pastilles.

## Feuille de route

Dans l'ordre fixé par ChatCarbo : toutes les fonctionnalités d'abord, puis des essais en
conditions réelles, puis la diffusion. Aucune nouvelle fonction n'est prévue dans la V1.

| Étape | État |
|---|---|
| 1. Temps réel PRIM, perturbations et contournements | fait |
| 2. Horaires hebdomadaires (routine automatique) | fait |
| 3. Guidage, notifications et navigation à pied | fait |
| 4. Vélib | fait |
| 5. Affluence et placement dans la rame | fait |
| 6. Carte hors ligne | fait |
| 7. Export / import des données et badge forfait Navigo | fait |
| 8. Finitions : interface et succès | fait |
| 8. Finitions : recherche plus rapide | fait |
| 8. Finitions : écritures du relais | fait |
| 9. Essais en conditions réelles (3 testeurs) | fait |
| 10. Version signée sur GitHub Releases | fait (1.0.0 le 23/12/2026, 1.0.3 le 26/12/2026) ; 1.0.4 signée le 27/12/2026 ; 1.0.5 signée le 28/12/2026 ; 1.0.6 signée le 29/12/2026 ; 1.0.7 (anglais) signée le 01/01/2027 ; 1.0.8 (rangées du trafic) signée le 02/01/2027 ; 1.0.9 (horaires sur réseau mobile, position relue) à signer |
| 10. Google Play | en test fermé : 1.0.3 acceptée par Google le 30/12/2026, puis 1.0.6 et 1.0.7 ; il faut 12 testeurs pendant 14 jours avant de demander la production |
| 10. F-Droid | prêt, demande prévue en juin 2027 (6 mois de développement public exigés) |

## Sources

- Île-de-France Mobilités : [GTFS IDFM](https://transport.data.gouv.fr/datasets/reseau-urbain-et-interurbain-dile-de-france-mobilites) et API PRIM
  ([Licence Mobilités](https://data.grandlyon.com/portail/fr/assets/licences/Licence_mobilit%C3%A9s_V_02_2021.pdf)),
  validations du réseau ferré (ODbL, certains trimestres Etalab).
- ADEME : Base Empreinte et équivalents, via Impact CO₂ (Licence Ouverte).
- Géoplateforme IGN : géocodage et itinéraire piéton.
- Vélib Métropole : flux GBFS public (ODbL).
- Ville de chaque arrêt : contours Admin Express (IGN, 2018) et noms de l'INSEE (Licence Ouverte).
- OpenStreetMap (ODbL), OpenMapTiles (CC-BY 4.0), OpenFreeMap (style Liberty).
- GIEC AR6 / GHG Protocol (août 2024) : PRG100 du méthane.
