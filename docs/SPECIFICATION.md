# Spécification CarboGO V2 : ce que fait l'app

**Tes trajets dans toute la France, CO₂ économisé.**

État au 01/01/2027. Ce document décrit ce que fait l'app **aujourd'hui**, d'après le code de la
branche `v2`, dont vient la version 2.1.0. Deux pages le complètent :

- [Spécification V2 : données, régions et moteur](v2/SPECIFICATION-V2.md) ;
- [Temps réel hors Île-de-France](v2/temps-reel-regions.md).

La V1, limitée à l'Île-de-France, a sa
[propre spécification](https://github.com/ChatCarbo/CarboGO/blob/main/docs/SPECIFICATION.md), dans `main`.

Développeur : ChatCarbo, sur GitHub. Code sous licence AGPL-3.0-or-later.

## Sommaire

1. [Principes](#principes)
2. [Périmètre](#périmètre)
3. [Architecture](#architecture)
4. [Recherche d'itinéraires](#recherche-ditinéraires)
5. [Écran de résultats et onglets](#écran-de-résultats-et-onglets)
6. [Détail d'un trajet](#détail-dun-trajet)
7. [Horaires d'une gare](#horaires-dune-gare)
8. [Marche, vélo et Vélib](#marche-vélo-et-vélib)
9. [Rappel de départ](#rappel-de-départ)
10. [« Y aller » : guidage et notifications](#-y-aller---guidage-et-notifications)
11. [Temps réel et perturbations](#temps-réel-et-perturbations)
12. [CO₂ économisé](#co₂-économisé)
13. [Litres de prout et succès](#litres-de-prout-et-succès)
14. [Affluence et placement dans la rame](#affluence-et-placement-dans-la-rame)
15. [Favoris, évitements, export et import](#favoris-évitements-export-et-import)
16. [Données hors ligne](#données-hors-ligne)
17. [Carte](#carte)
18. [Relais temps réel](#relais-temps-réel)
19. [Vie privée et permissions](#vie-privée-et-permissions)
20. [Performances mesurées](#performances-mesurées)
21. [Build et intégration continue](#build-et-intégration-continue)
22. [Identité visuelle](#identité-visuelle)
23. [Feuille de route](#feuille-de-route)
24. [Sources](#sources)

## Principes

- **Gratuite, sans publicité, sans statistiques, sans services Google.** Versions sur GitHub et Google
  Play ; F-Droid ensuite. Seule exception : l'écran de mise à jour de Google, dans la version Google Play.
- **Hors ligne d'abord.** Les itinéraires sont calculés sur le téléphone, sans réseau.
  Le réseau ne sert qu'au temps réel, aux adresses, au chemin piéton dans les rues, au
  Vélib, au fond de carte en ligne et à la mise à jour hebdomadaire des horaires.
- **Seulement ce qui sert.** Les trains de toute la France sont toujours là ; les horaires d'une région
  et les morceaux de carte arrivent au premier besoin.
- **Sobre.** Aucune activité en arrière-plan hors mise à jour des horaires, rappel de départ demandé et trajet
  lancé par l'utilisateur ; le GPS ne tourne que l'app ouverte ou pendant « Y aller ».
- **Rien ne quitte le téléphone** : favoris, compteur de CO₂ et succès restent en local
  et sont exclus des sauvegardes Android dans le cloud.

## Périmètre

Les treize régions de France métropolitaine, la Guadeloupe, la Martinique, la Guyane, La Réunion,
Mayotte et le Grand Nouméa. La liste des paquets et des réseaux est dans la
[spécification V2](v2/SPECIFICATION-V2.md#2-périmètre).

| Mode | Contenu |
|---|---|
| Métro, tramway, câble | tous les réseaux des paquets, dont métro d'Île-de-France 1 à 14, 3bis, 7bis, C1 et funiculaire de Montmartre |
| RER, Transilien | RER A à E, Transilien H, J, K, L, N, P, R, U, V |
| TER, Intercités de jour, trams-trains | toute la France, d'un bout à l'autre |
| TGV INOUI, OUIGO | toute la France, avec réservation obligatoire signalée |
| Trenitalia, FlixBus, Corsica Linea | leurs trajets entre deux arrêts de France, avec réservation obligatoire signalée |
| Bateaux | les lignes régulières des réseaux des paquets : Navibus à Nantes, Bato à Bordeaux, Passeur et Bus de Mer à La Rochelle, île d'Yeu (sur réservation), Bréhat, bacs de Seine et de Gironde, Arcachon – Cap Ferret… |
| Bus et autocars | Île-de-France et plus de 350 réseaux des régions |

Absents : trains de Corse (fichier périmé), trains de nuit, OUIGO Train Classique, ICE, Lyria, circuits
scolaires, transport à la demande par zone, traversées en mer et bacs hors de ces réseaux,
BlaBlaCar Bus (dix jours d'horaires à la fois), Eurostar et Renfe (surtout l'étranger).

Pas de trottinettes, de véhicules en libre-service sans station, de VTC ni de taxis
(choix du projet). Pas de prix des billets.

## Architecture

| Couche | Choix |
|---|---|
| Interface | Kotlin + Jetpack Compose (Material 3), une seule activité |
| Carte | MapLibre Native Android ; fond OpenFreeMap (style Liberty) en ligne, ou carte gardée sur le téléphone autour de l'utilisateur |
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
  carbogo-builder/        CLI : GTFS de tous les réseaux -> paquets de données (regions.toml)
  carbogo-core/           réseau (SQLite), fusion des régions, recherche de gares, itinéraires, CO₂
  carbogo-ffi/            façade UniFFI appelée par l'app
android/                   app Kotlin/Compose + MapLibre Native
relay/                     Worker Cloudflare + bucket R2 privé : relais PRIM
.github/workflows/         tests, contrôles des horaires et des réseaux, versions signées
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
- Un lieu se trouve aussi par la grande ville voisine, à moins de 20 km : « aéroport de Bordeaux »
  donne l'arrêt Aéroport de Mérignac.
- Les arrêts des régions pas encore installées sont proposés sous « Dans d'autres régions ». En
  choisir un installe la région.
- Outre-mer, le jour et l'heure sont ceux du lieu de départ.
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
   tour, jusqu'à **10** suites de lignes distinctes ;
5. **sans métro, le train d'après** : pour un trajet en RER, Transilien, TER ou Intercités (avec ou sans
   bus ou tram), le train suivant est ajouté s'il part moins d'une heure après le premier, même après les
   20 minutes. Avec deux trains par heure, les deux sont donc proposés. Il peut être d'une autre ligne et
   compter une correspondance de plus. En « Arriver à », c'est le train d'avant.

Puis :

- doublons retirés ;
- un trajet plus lent que le plus rapide de **10 à 30 min** selon la durée du trajet,
  sans moins de correspondances, est écarté ;
- un trajet avec moins de correspondances peut arriver plus tard, mais pas des heures après : au plus **1 h**
  après le plus rapide, plus une fois le temps qui sépare l'heure demandée de l'arrivée de celui-ci. Sans cette
  limite, un bus de nuit direct était proposé le matin ;
- un trajet **battu sur tous les plans** (départ, arrivée, correspondances, marche,
  CO₂) par un autre n'est pas proposé ;
- quand une correspondance fait attendre plus de **20 min**, le départ est retardé (mêmes lignes, même
  arrivée) en gardant au moins **10 min** de marge ; le détail d'un trajet affiche une attente dès 10 min ;
- un trajet sans véhicule, vers une adresse proche, devient une **marche directe**, proposée une seule
  fois, au lieu de deux marches bout à bout par une gare.

« Arriver à » cherche le départ le plus tardif qui arrive à l'heure (`suggest_arrive_by`),
par une recherche inversée depuis l'heure voulue, sans remonter à la veille de la date demandée.

**TGV et trains à réservation** : si tous les trajets trouvés demandent une réservation, l'app ajoute
jusqu'à 3 trajets « Sans réservation ». Pendant « Y aller », un recalcul ne propose pas de train à
réserver qui n'était pas dans le trajet.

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
  à 4,5 km/h entre gares proches. Ces durées, fixées dans les paquets, sont adaptées à l'allure
  choisie au moment de la recherche (voir [Marche, vélo et Vélib](#marche-vélo-et-vélib)).
- Changer de véhicule **au même arrêt** prend au moins **2 min** ; rien n'est ajouté pour le
  premier véhicule.
- **D'un train à un autre**, au moins **4 min** entre RER et Transilien (deux RER compris) et **5 min**
  si l'un des deux est un TER, un Intercités ou un TGV. Cette durée vaut aussi en marchant d'un quai à
  l'autre : elle ne s'ajoute pas à la marche, on compte la plus longue des deux. Dans les horaires, une
  grande gare n'est souvent qu'un seul arrêt.
- Une **gare évitée** n'accepte ni montée, ni descente, ni correspondance, et une course
  qui la traverse y est coupée.

## Écran de résultats et onglets

Règle de l'interface : rien ne s'affiche sans raison. L'écran donne ce qui sert à choisir ou à avancer ;
le reste s'ouvre d'un appui.

En-tête : départ → arrivée, puis l'heure en une phrase (« Demain, partir à 8:40 »). Un appui ouvre un
panneau : partir ou arriver, jour, heure, −15 / +15 min ; rien n'est recherché avant « Voir les trajets ».
Le panneau des résultats défile en entier ; sa poignée (ou un glissé) l'agrandit jusqu'à masquer la carte.

Trois onglets se partagent la liste. **Un trajet n'apparaît que dans un seul onglet.**

| Onglet | Contenu | Ordre |
|---|---|---|
| **Rapide** (par défaut) | les trajets qui ne sont pas dans Confort | d'abord, parmi les départs des 20 prochaines minutes, le temps de trajet le plus court (sauf si un autre trajet part après et arrive avant : il passe devant) ; puis les autres par heure d'arrivée (de départ en « Arriver à ») |
| **Confort** | les trajets avec moins de correspondances que le plus rapide, ou au moins **3 min de marche en moins** à correspondances égales ; l'onglet disparaît s'il n'y en a aucun | correspondances, puis marche, puis heure |
| **Écolo** | à pied, à vélo, en Vélib, puis les trajets mixtes vélo ou marche + transports | voir [Marche, vélo et Vélib](#marche-vélo-et-vélib) |

**Un cadre par trajet** : la durée en grand, les pastilles des lignes, le départ, l'arrivée et les
correspondances (la marche aussi dans Confort). D'abord le meilleur départ de chaque suite de lignes, puis au
plus trois autres départs de chacune, par heure. Dans Rapide, sans métro, le train d'après est placé juste sous
le premier s'il part 10 à 59 min plus tard.

- **Un seul avertissement par trajet**, le plus important, dans cet ordre : ligne interrompue, départ supprimé
  ou retardé, correspondance menacée par un retard, contournement, réservation obligatoire, correspondance serrée,
  « Sans réservation » (quand d'autres trajets en demandent une), pluie, affluence. Le détail les montre tous.
- **Correspondance serrée** (« Correspondance serrée à Juvisy ») : 2 min de marge au plus, en plus du temps
  nécessaire pour changer, et au moins 20 min perdues si on la rate, d'après le véhicule suivant vers la même gare,
  toutes lignes permises. Un métro raté ne coûte que quelques minutes : rien n'est dit. Avec les retards annoncés,
  elle devient « risquée » quand le temps nécessaire n'y est plus, ou « sans doute ratée » quand le suivant part
  avant l'arrivée, dès 10 min perdues. Le détail ajoute à l'étape « 5 min pour changer. Suivant à 9:12 ». Limites :
  le véhicule suivant est celui des horaires, et la liste ne connaît que les retards du premier départ.
- **Abonnements** : chaque trajet en transport nomme ceux qui lui correspondent (« Navigo + Rémi »), voir le détail.
- **Pluie** : « Pluie probable à l'arrivée » (au départ, ou « vers 9:00 »), si au moins 2 min à pied ou à vélo
  tombent dans un quart d'heure pluvieux ; le détail ajoute la durée dehors, « Y aller » le dit à l'étape. Aujourd'hui
  et demain seulement. Seuil : 0,1 mm en un quart d'heure et une probabilité de 50 % sur l'heure (Open-Meteo).
  Sans réseau ou sans pluie, rien ne s'affiche. L'attente à l'arrêt n'est pas comptée.
- **Feuille** : le trajet en transport qui émet le moins de CO₂ porte une petite feuille, dans l'onglet où il se
  trouve (seulement s'il émet moins qu'au moins un autre).
- Les lignes et tronçons interrompus ne sont pas proposés (voir [Temps réel et perturbations](#temps-réel-et-perturbations)).
  Un trajet dont PRIM ne précise pas le tronçon coupé est placé à la fin.
- Évitements actifs rappelés au-dessus de la liste, retirables d'un geste.
- La carte, derrière la liste, montre le premier trajet de l'onglet ouvert.

## Détail d'un trajet

- Durée, horaires et correspondances, puis les avertissements du trajet dans un seul cadre.
- Chaque étape en véhicule est **repliée** : arrêt, ligne, direction, nombre d'arrêts et durée. Un retard, une
  suppression, une ligne perturbée, un bus de remplacement ou une réservation restent visibles.
- Un appui **déplie l'étape** : prochains passages en direct (avec voie ou quai et train long ou court quand PRIM
  les donne), messages de trafic, prochains départs sur 2 h avec leur heure d'arrivée, affluence, conseil de
  placement dans la rame, arrêts avec leur heure de passage (recalée sur le temps réel, arrêts passés grisés),
  ligne, réseau, distance, CO₂, et « Éviter » cette ligne.
- **CO₂** : une ligne (« 1,0 kg de CO₂ de moins qu'en voiture ») ; un appui montre la comparaison en deux barres.
- **Abonnements et billets** : « Couvert par le forfait Navigo » si tout le trajet se fait avec, sinon la liste, avec les
  lignes où chacun sert.
  - Trains (RER, Transilien, TER) : Navigo jusqu'à la dernière gare d'Île-de-France, et à Malesherbes ; dès que le train
    en sort, l'abonnement de la région desservie (Rémi, Nomad, TER Hauts-de-France, Fluo, Mobigo, TER illico, ZOU !, liO,
    TER Nouvelle-Aquitaine, Aléop, BreizhGo), ou les deux s'il en traverse deux (« Rémi ou Aléop »).
  - Bus, trams, métros, cars et bateaux : celui de leur réseau (« Naolib », « Cars Rémi »).
  - « Billet » pour les trains et cars à réservation, les Intercités hors d'Île-de-France et Orlyval.
  - La région d'une gare vient des contours des départements (IGN). L'app ne connaît ni les tarifs, ni les réseaux
    gratuits, ni les abonnements combinés, et le dit : hors Navigo, elle nomme sans affirmer que le trajet est couvert.
- **Réservation** : « Réservation obligatoire » sur les TGV, les OUIGO, les Intercités concernés, Trenitalia, FlixBus,
  Corsica Linea et le bateau de l'île d'Yeu.
  « Ouvrir SNCF Connect » ouvre leur site ou leur app, sans rien y envoyer ; les autres compagnies ont
  un bouton vers leur propre site.
- **Confiance dans les horaires**, réseau par réseau : « Vérifié par un vrai trajet », avec sa date (un
  réseau, ou seulement les lignes prises) ; comparé au calculateur officiel ; sinon « Au mieux »,
  c'est-à-dire repris tels que le réseau les publie. Voir la
  [spécification V2](v2/SPECIFICATION-V2.md#7-qualité-des-horaires).
- **Signaler une erreur** : horaire faux, arrêt mal placé, ligne manquante ou autre. L'app montre le
  texte exact, puis ouvre un ticket GitHub prérempli ou le copie. Arrêts, date et heure n'y sont que
  si l'on coche la case ; jamais la position ni une adresse.
- **Sortie à prendre** en arrivant (« Sortie 4, boulevard Voltaire »), au-dessus de la marche vers une adresse :
  celle qui donne le chemin le plus court, couloirs compris, et le chemin dans les rues part d'elle. Île-de-France
  seulement, d'après le GTFS (`stops.txt` et `pathways.txt`) ; les accès réservés à l'entrée sont écartés. Rien
  n'est affiché si la gare n'a qu'une sortie, si la meilleure n'a ni numéro ni nom, ou si l'arrivée est une gare.
- Menu « ⋮ » : partager le trajet en texte, l'ajouter aux favoris, signaler une erreur.
- Pendant **« Y aller »**, une seule consigne en grand en haut de la carte (« Descends dans 3 arrêts »), et en
  bas l'heure d'arrivée et les deux étapes suivantes. « Tout le trajet » montre toutes les étapes.

## Horaires d'une gare

L'horloge à droite d'une gare, d'un arrêt ou d'un lieu favori, dans la recherche, ouvre ses prochains départs,
calculés sur le téléphone avec les horaires installés, sans localisation ni réseau.

- Trois départs par ligne et par direction, sur 24 h ; trains, métros et trams d'abord, bus et cars à la fin.
- Une ligne dont le premier départ est dans plus de 2 h est rangée sous « Voir les départs plus tard ».
- Ce sont les horaires prévus, sans le temps réel, et l'écran le dit. Il signale aussi une gare non desservie et un
  réseau dont les horaires sont arrêtés.
- L'heure est celle de la gare, outre-mer compris. La liste suit l'heure tant que l'écran est ouvert.
- « Aller à cette gare » lance la recherche d'un trajet.

## Marche, vélo et Vélib

Tous dans l'onglet **Écolo**, jusqu'à 1 h 30 de trajet pour la marche, le vélo et le
Vélib.

**Allure de marche** (Réglages → Marche) : lente (3,5 km/h), normale (4,5 km/h, par défaut) ou rapide
(5,5 km/h). Elle compte pour rejoindre un arrêt, pour les correspondances à pied et pour les trajets à
pied. Une correspondance de 4 min en prend 6 à l'allure lente ; les minutes au même arrêt ne changent pas.
Changer d'allure recalcule les trajets affichés en quittant les réglages.

| Mode | Calcul |
|---|---|
| À pied | vol d'oiseau × 1,3 à l'allure choisie |
| Vélo (personnel) | vol d'oiseau × 1,3 à **12 km/h**, plus 2 min pour détacher et attacher le vélo |
| Vélib | marche jusqu'à une station de départ, vélo à 12 km/h (**14 km/h** en électrique), marche depuis la station d'arrivée |
| Mixte | vélo ou marche jusqu'à une gare, puis transports ; au plus **30 min** de vélo et de marche en tout (correspondances à pied entre deux gares comprises, pas les changements de quai) ; 2 min comptées pour garer le vélo ; au plus 4 propositions, une par suite de lignes et par mode d'accès |

**Vélib** autour de Paris et **Vélo'v** autour de Lyon, seulement si les deux bouts du trajet sont dans
la zone du service : au plus 8 stations à moins de 800 m de chaque bout ; au départ une station
qui loue et a au moins un vélo (mécanique ou électrique), à l'arrivée une station qui
accepte les retours et a au moins une place. Conventions annoncées comme telles : 1 min
pour prendre le vélo, 1 min pour le rendre, 3 min de plus si la station n'a qu'un vélo
ou qu'une place. Données : flux GBFS publics de Vélib Métropole (ODbL) et de la Métropole
de Lyon (Licence Ouverte 2.0), lus directement par le téléphone ; stations gardées un
jour, disponibilités relues au plus chaque minute, pas pendant un trajet Vélib suivi.

**Mécanique ou électrique** (Réglages → Vélib et Vélo'v) : « Peu importe » (par défaut) prend un vélo
mécanique, ou un électrique s'il ne reste que cela à la station ; « Mécanique » et « Électrique » ne
gardent que les stations qui ont ce type de vélo. Le nombre de vélos, la durée et le CO₂ sont ceux du type
retenu. S'il n'y a que l'autre type à proximité, l'onglet le dit (« Vélib : pas de vélo électrique à
proximité. »). Sans réseau, le type choisi est supposé disponible. Le choix ne touche pas le vélo personnel.
Les 14 km/h viennent d'[un million de trajets Vélib](https://alc.io/fr/posts/2025-11-22-data-velib/), où
l'électrique va 15 % plus vite que le mécanique.

Les trajets mixtes ne sont pas calculés en « Arriver à ».

## Rappel de départ

La cloche du détail demande une notification avant le départ : au moment de partir (trajet qui commence à pied ou
à vélo), 5, 10, 15, 30 min ou 1 h avant. Seules les avances encore possibles sont proposées ; la cloche disparaît
quand il est trop tard. Valable pour tous les trajets, dans toute la France, jusqu'au dernier jour des horaires.

- **La notification** dit « Pars à 8:02 » avec un compte à rebours, puis le premier véhicule et l'arrivée. Un trajet
  qui commence par un véhicule dit « RER C à 8:10 » : l'app ne sait pas d'où l'on vient.
- **Un appui** cherche de nouveau le trajet à la même heure, pour avoir les retards. Les heures de la notification
  sont celles des horaires : rien n'est lu en ligne avant l'appui.
- **À venir** : les rappels sont à l'accueil, avec une croix pour les retirer. « Y aller » retire celui du trajet.
- **Heure exacte** : depuis Android 14, le voyageur l'accorde dans « Alarmes et rappels » ; la fenêtre de la cloche le
  propose. Sans cet accord, Android peut retarder le rappel, parfois d'une heure.
- **Téléphone éteint** : le rappel est reprogrammé au démarrage, et dit en retard jusqu'à 15 min après le départ.
- Une seule alarme Android à la fois, pour le prochain rappel ; aucun service ne tourne entre-temps.

## « Y aller » : guidage et notifications

Un appui sur « Y aller » lance un **service au premier plan** avec une notification
permanente (étape en cours, bouton « Arrêter »). Il s'arrête à l'arrivée ou après 3 h.

- **Consigne en cours**, en haut du trajet et dans la notification : « Métro 4 direction
  Porte de Clignancourt · Descends à Strasbourg–Saint-Denis dans 3 arrêts ».
- **Alertes sonores** : départ dans 2 min (ligne, direction, voie si connue), puis
  « Descends à la prochaine » avec la correspondance suivante (en disant si elle est serrée), ou la sortie à prendre.
  Une alerte aussi, une seule fois, quand un retard annoncé rend une correspondance risquée ou sans doute ratée.
- **Dans la gare d'arrivée** : la consigne est la sortie (« Sortie 4, boulevard Voltaire »), sans suivre le chemin ni
  juger un écart, jusqu'à la rue ou 5 min après l'heure de descente.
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

**En Île-de-France** : par le [relais gratuit](#relais-temps-réel) de CarboGO, ou avec sa propre clé
PRIM (Réglages → Temps réel, chiffrée avec Android Keystore, jamais exportée).

**Ailleurs en métropole** : le téléphone télécharge lui-même le fichier public de la SNCF ou du réseau
et y lit les courses du trajet. Rien ne passe par le relais. Activé d'office, ce temps réel se coupe
au premier lancement ou dans Réglages, pour un petit forfait. Réseaux couverts, réseaux écartés et
données consommées : [temps réel des régions](v2/temps-reel-regions.md). Un réseau non couvert garde
« horaire prévu ». Pas de temps réel outre-mer.

L'info trafic, les gares non desservies et le contournement n'existent qu'en Île-de-France.

- **Prochains départs** : état du départ de chaque étape (« à l'heure », « retardé
  22:50 », « supprimé ») et prochains passages en direct ; voie ou quai, train long ou
  court quand l'exploitant l'indique.
- **Rapprochement avec les horaires**, en Île-de-France : par la référence de course SIRI quand elle
  correspond au `trip_id` GTFS gardé dans le paquet, sinon prudemment (ligne, heure prévue
  à 90 s près, destination). Ailleurs : par l'identifiant exact de la course, ou par le numéro et le
  jour pour un train SNCF.
- **Info trafic** : pastilles « i » orange (perturbé) ou rouge (interrompu) sur les lignes,
  à côté de leur nom ; sur l'accueil, une rangée « Interrompu » et une rangée « Perturbé »,
  écran « État du trafic » avec le message officiel IDFM (bus seulement s'ils figurent
  dans les trajets affichés). Une rangée par ligne (`LineStatus.kt`), en trois parties : lignes interrompues,
  lignes perturbées, informations. Chaque rangée donne l'état, la date de fin et un titre court ; le message
  entier s'ouvre en touchant la ligne. Dernière info connue affichée sans réseau.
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
- **Départs supprimés, hors Île-de-France** : une course que le réseau annonce supprimée est écartée de la
  recherche. Si un trajet du jour déjà affiché en prend une, la liste est recalculée sans elle, avec
  « Un départ supprimé par le réseau a été écarté des trajets. » Un trajet ouvert ne change pas : le départ y est
  marqué « supprimé ». En Île-de-France, le départ est seulement marqué « supprimé ».
- Rafraîchissement seulement quand l'écran est visible, ou pendant « Y aller ». Son rythme dépend du
  départ (`LivePace.kt`) : toutes les 30 s dans les 10 minutes qui le précèdent (chaque minute pendant
  « Y aller », écran éteint) ; pour une correspondance, une fois à la moitié du transport précédent, puis
  toutes les 2 min à partir de 10 min avant d'y arriver ; pour le premier départ, toutes les 2 min dans
  l'heure qui précède, toutes les 10 min avant. Info trafic toutes les 5 min. Sans « Y aller », tout
  s'arrête après 10 min sans toucher l'app. Un fichier de réseau est gardé 30 s, ou 2 min s'il pèse
  plus de 100 Ko à recevoir.
- **Panne** (relais injoignable, quota épuisé, clé refusée, pas de réseau) : un message
  au-dessus des trajets et dans « État du trafic » dit que le temps réel est indisponible,
  que les horaires prévus restent valables et, avec le relais, qu'on peut saisir sa propre
  clé PRIM. Une info trafic que le relais n'a pas pu renouveler depuis 90 min compte comme
  une panne : l'app n'affiche alors plus « Trafic normal ».

## CO₂ économisé

Chaque trajet affiche le CO₂ évité par rapport au même déplacement en voiture
thermique, calculé hors ligne.

| Mode | g CO₂e par voyageur-km |
|---|---|
| Voiture moyenne, par passager (référence) | 160 |
| Bus | 122 (valeur « bus thermique », prudente) |
| RER, Transilien | 9,78 |
| TER | 27,69 |
| Intercités | 8,98 |
| TGV, OUIGO | 2,93 |
| Bateau (fleuve, port, rade) | 64,3 (navette fluviale, donnée de 2009) |
| Bateau en mer, bassin ou estuaire (`sea` dans `regions.toml`) | 310 (navette Petite Terre - Grande Terre, à Mayotte : aucun facteur valide en métropole) |
| Autocar interurbain | 37,56 |
| Métro | 4,44 |
| Tramway, tram-train, câble | 4,28 |
| Vélib électrique | 11 |
| Vélo personnel, Vélib mécanique | 0,17 |
| Marche | 0 |

Source : ADEME, Base Empreinte, via Impact CO₂ (relevés des 14 et 23/12/2026) ; voiture :
Base Carbone, facteur 43809 (relevé du 26/12/2026) ; bateaux : facteurs 28259 et 28250 (relevé du 27/12/2026). Les facteurs sont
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

**Gares visitées** (« Mon CO₂ ») : liste cochée des gares et stations où l'on est monté, a changé ou est
descendu pendant « Y aller », la plus récente d'abord, avec la date du premier passage. Ni points, ni
objectif. Bus, cars et bateaux n'y comptent pas.

- Les gares du trajet s'ajoutent à l'arrivée. Une gare vue à moins de 150 m s'ajoute dès que l'on a roulé
  à plus de 20 km/h, même si le trajet est ensuite recalculé ou arrêté ; sous terre, sans GPS, seule l'arrivée compte.
- Une gare est reconnue par ses zones d'arrêt et gardée avec son nom : elle s'affiche même sans sa région.
- Gardée sur le téléphone, hors des sauvegardes d'Android, avec « Effacer la liste ».

## Affluence et placement dans la rame

En Île-de-France seulement.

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

- **Favoris** : Maison, Travail, autres gares, et trajets (menu du détail), affichés sur
  l'accueil. **Autour de toi**, en premier : les deux prochains départs de chaque ligne proche, quand la
  localisation est accordée, avec l'état du trafic. Tous les arrêts à moins de 800 m sont lus, jusqu'à 12 lignes, et la gare
  ou la station la plus proche y garde sa place. Le CO₂ économisé tient sur une ligne, en bas.
- **À éviter** : modes, lignes et gares, pour une recherche ou de façon permanente.
- **Escaliers des gares** (dans « À éviter ») : on ne monte, ne descend et ne change que là où le GTFS annonce un accès
  sans escalier de la rue au quai (`wheelchair_boarding` du quai, sinon de sa gare). Une gare à escaliers est traversée à bord.
  - Métro, train, bateau : accès annoncé seulement ; inconnu, il ne compte pas. Un seul quai avec escalier suffit à écarter
    la ligne dans cette gare. Tram et câble : sauf refus annoncé. Bus et cars : toujours, ils se prennent sur le trottoir.
  - Couverture relevée le 31/12/2026 : tous les métros et trams d'Île-de-France ; ses RER et Transilien en partie (oui ou
    inconnu, jamais non) ; métros de Lille, Rennes et Toulouse ; aucun accès au métro à Marseille. Rien dans le flux SNCF :
    hors d'Île-de-France, aucun train n'est proposé.
  - Aucune sortie n'est conseillée : les données ne disent pas laquelle a l'ascenseur.
  - Inconnus, et dits à l'écran ou dans la notice : ascenseurs en panne, escaliers dans les rues, aide pour monter à bord.
- **Réglages** : une carte fermée par thème, comme « À propos », avec son état en une ligne (« Activé partout »,
  « Valables jusqu'au 22 janv. ») : langue, à éviter, marche, temps réel, météo, horaires, carte hors ligne, guidage, CO₂, sauvegarde.
  On touche une carte pour l'ouvrir. La carte « Mesures » n'existe que dans l'app d'essai.
- **Langue** (en tête des réglages) : automatique, français ou anglais. Automatique suit le téléphone :
  français s'il est en français, sinon anglais. Chaque texte est écrit dans les deux langues avec `tr()`
  (`Lang.kt`). Restent en français : les noms des gares et des rues, et les messages d'info trafic d'IDFM.
- **Export / import** (Réglages) : favoris, évitements, réglages, compteur de CO₂,
  succès et gares visitées dans un fichier JSON, via le sélecteur de fichiers d'Android (aucune
  permission). Gares notées par leurs zones d'arrêt et lignes par leur identifiant
  GTFS, pour rester valables d'un paquet à l'autre. L'import fusionne sans rien effacer :
  trajets réunis sans doublon, chaque jour garde le plus grand total, chaque succès et chaque
  gare visitée sa date la plus ancienne ; les réglages du fichier sont repris. La clé PRIM n'est jamais
  exportée. Si une gare de la sauvegarde est dans une région absente, l'app installe d'abord la région.

## Données hors ligne

Les horaires sont des **paquets** : les trains de toute la France, l'Île-de-France, et un ou deux
paquets par région. Leur contenu, leur fabrication et leur fusion sont décrits dans la
[spécification V2](v2/SPECIFICATION-V2.md#3-paquets-de-données).

**Ce qui est installé**

- Les trains, TGV et OUIGO compris, toujours.
- Une région, Île-de-France comprise, dès qu'un trajet, un favori ou la position mène à moins de
  **2 km** d'un de ses arrêts, ou si l'on garde sa carte entière. Elle reste ensuite.
- C'est le téléphone qui reconnaît la région, avec une liste d'arrêts qu'il a déjà. Rien n'est demandé
  en ligne avant le téléchargement. GitHub voit alors quelle région est téléchargée, pas le trajet.
- Un trajet, un favori ou un import télécharge aussi sur réseau mobile (5 Mo au plus par paquet,
  14 Mo pour l'Île-de-France). La position seule, ou une carte choisie, aussi, sauf si le réglage
  « Télécharger aussi sur réseau mobile » (activé par défaut) est coupé : elle attend alors le Wi-Fi.
- Un bandeau suit l'ajout, qui prend quelques secondes ; la recherche affichée est ensuite relancée.

L'APK publié embarque les horaires de l'Île-de-France et des trains, et les listes d'arrêts. La
version F-Droid les télécharge au premier lancement. La préversion « CarboGO beta » embarque toute la
France, 28 jours d'horaires.

**Mise à jour** : de nouveaux horaires, pour 14 jours, sont publiés chaque lundi sur la release
`donnees-v3` depuis le 28/12/2026, avec un rattrapage chaque jour s'il en manque. L'app vérifie au plus une fois par
20 h et ne reprend que les paquets installés, sur tout réseau par défaut. Réseau mobile coupé dans les
réglages, elle attend le Wi-Fi, sauf sur demande ou quand les horaires expirent dans moins de 3 jours,
et reprend dès qu'il revient. Les réglages suivent l'avancée : vérification, téléchargement, installation.
Empreintes vérifiées, installation atomique, sans nouvelle version de l'APK. Réglages → Horaires : dates couvertes,
régions ajoutées, réseaux vérifiés ou comparés, « Vérifier maintenant ».

**Premier lancement** : tant qu'aucune vérification n'a réussi, elle passe avant l'accueil, avec son avancée et
« Continuer sans attendre ». Sans réseau, l'accueil s'ouvre aussitôt et l'app réessaie à l'ouverture suivante.

**Nouvelle version de l'app**, proposée à l'accueil, jamais pendant un trajet guidé, et au plus une fois par 20 h.
La refuser n'empêche pas de se servir de l'app. Le même code donne trois variantes (`AppUpdatePrompt`) :

| Version | Construction | Comportement |
|---|---|---|
| Google Play | `-Pcarbogo.play` | écran « Mettre à jour » de Google, si Google Play propose une version plus récente à ce compte |
| GitHub | `-Pcarbogo.maj=github` | message vers la page de la version, d'après les tags `v<version>` du dépôt ; l'installation reste à faire à la main |
| F-Droid, essais et préversions | par défaut | rien, et aucun code pour cela |

**Favoris et évitements** suivent chaque changement d'horaires ou de région. Ils sont notés par zone d'arrêt et
identifiant de ligne avant de toucher au réseau : une coupure se termine au lancement suivant. Ce que le nouveau
réseau n'a pas est gardé, et revient avec le premier réseau qui l'a. Sans la place de préparer le nouveau réseau,
l'ancien reste en service.

**Réseau sans suite publiée** : après son dernier jour, l'app affiche « TIG : horaires non disponibles après le
31/12/2026 », au-dessus des trajets qui existent encore. Voir la
[spécification V2](v2/SPECIFICATION-V2.md#4-fabrication-et-publication).

**Fichiers abîmés** : les horaires installés sont vérifiés en entier une seule fois, puis ouverts
directement aux lancements suivants. Si une recherche échoue ou ne trouve rien, ils sont relus en
entier, une fois par lancement, et reconstruits au besoin.

## Carte

- **En ligne** : fond OpenFreeMap (style Liberty, gratuit, sans clé), cache de MapLibre.
- **Noms en français** (`name:fr`), sinon le nom local, sur la carte en ligne comme sur celle du téléphone.
- **Hors ligne** (Réglages → Carte hors ligne), en métropole seulement : aucune zone à choisir. Le
  premier lancement la présente, avec ce que GitHub en voit et l'interrupteur ; rien n'est
  téléchargé avant ce choix.
  L'app garde la carte autour de la position (3 km), des favoris et du trajet ouvert
  (1 km autour des gares et des marches, et le long du parcours). Elle télécharge ce qui
  manque en Wi-Fi, et en réseau mobile sauf si le réglage des horaires le coupe, et revérifie
  la carte chaque semaine. Au-delà de 150 Mo, ce qui n'a pas servi depuis longtemps part.
- **Régions entières** : au premier lancement ou dans les réglages, on peut aussi
  cocher des régions (de 12 Mo pour la Corse à 205 Mo pour Auvergne-Rhône-Alpes). Leur carte se télécharge en Wi-Fi seulement, hors du plafond de 150 Mo,
  et reprend où elle en était après une coupure ; leurs horaires s'ajoutent en même temps.
  Retirer une région rend la place de sa carte et laisse ses horaires. Les carrés de chaque
  région sont dans `assets/regions-carte.json`, écrit par `.github/scripts/regions-carte.py`.
- **Construction** : la routine **Carte** (le 1er du mois) produit avec Planetiler,
  depuis les extraits OpenStreetMap de Geofabrik (France métropolitaine), des tuiles au format MLT et au schéma OpenMapTiles. `decouper-carte.py` les
  range en morceaux compressés en Zstandard : une vue d'ensemble (zooms 0 à 8), des carrés
  d'environ 50 km (zooms 9 à 12) et d'environ 6 km (zoom 13). `ReunirZooms.java` met dans le
  zoom 13 tout le contenu du zoom 14, que MapLibre agrandit, et réunit les bâtiments en blocs
  à plat, sans hauteur ; les rues gardent leur tracé. Release `carte-auto-v2`, en plusieurs
  fichiers car GitHub les limite à 2 Gio (1,17 Go en deux fichiers le 1er/01/2027) ; la publication part
  de `main`. La construction échoue si une des villes de contrôle manque.
- **Sur le téléphone** : chaque morceau, demandé par plage d'octets, est vérifié (SHA-256),
  décompressé une fois, et ses tuiles sont rangées en gzip dans une base MBTiles que
  MapLibre lit directement : la compression forte ne ralentit pas l'affichage.
- **Choix du fond** : la carte du téléphone dès qu'elle couvre l'écran ; sinon la carte en
  ligne ; sans réseau, la carte du téléphone agrandie là où les rues manquent.
- Les cartes par région des premières V2 et la carte de la V1 sont effacées du téléphone
  une fois la nouvelle installée. La release `carte-v1` reste en ligne pour la V1.
- Tracés, gares et trajet sont dessinés par l'app depuis `network.sqlite`.
- **Tracé d'un trajet** : chaque véhicule suit le tracé de sa ligne, d'arrêt en arrêt
  (`Engine::ride_shape`). Le guidage et le CO₂ gardent les arrêts du trajet.
- **Trains et bateaux sans tracé publié** (SNCF, traversées décrites par un point par arrêt) : le
  builder cherche le chemin le plus court sur les voies ferrées et les lignes de bateau
  d'OpenStreetMap (`traces.rs`), sans demi-tour à un aiguillage ; les TGV préfèrent les lignes à
  grande vitesse, les autres trains les évitent. Sans chemin vraisemblable : la ligne droite.

## Relais temps réel

Le relais ne sert qu'à l'Île-de-France. Il est commun à la V1 et à la V2 : son code de référence est
dans `main`, d'où il est déployé, puis reporté ici.

La clé PRIM n'est jamais dans l'APK. Un Worker Cloudflare gratuit et un bucket R2 privé
la gardent (voir [`relay/README.md`](../relay/README.md)).

- `GET /arrivals?stops=…` (1 à 10 zones d'arrêt) : prochains passages, cache partagé de
  30 s par zone d'arrêt.
- `GET /traffic` : info trafic recopiée telle quelle depuis PRIM toutes les 2 min (10 min
  entre 1 h et 5 h) par une tâche planifiée, qui n'écrit rien si elle n'a pas changé ;
  c'est l'app qui la réduit. Cache de 60 s et ETag.
- `GET /health` : version, clé présente, état de la dernière copie.
- `GET /trips?t=…` : temps réel des régions pour la 2.0.0-beta.1. L'app ne s'en sert plus depuis le
  26/12/2026.
- Limite de 30 requêtes par minute et par IP, en mémoire ; aucun journal d'IP. Au-delà
  du quota gratuit de Cloudflare, l'app affiche les horaires théoriques.

Quotas PRIM obtenus d'IDFM : 1 000 000 d'appels par jour sur « Prochains passages
(requête unitaire) », 18 000 sur l'info trafic globale.

## Vie privée et permissions

| Permission | Usage |
|---|---|
| `INTERNET`, `ACCESS_NETWORK_STATE` | temps réel, adresses, chemin piéton, Vélib et Vélo'v, météo, carte, horaires |
| `ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION` | demandées au premier usage ; app ouverte et « Y aller » seulement |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_LOCATION`, `WAKE_LOCK` | guidage « Y aller » (verrou de 3 h au plus) |
| `POST_NOTIFICATIONS` | guidage, rappels de départ et succès, demandée au premier « Y aller » ou au premier rappel (Android 13+) |
| `SCHEDULE_EXACT_ALARM` | rappel de départ à la minute choisie ; à accorder par le voyageur depuis Android 14 |
| `RECEIVE_BOOT_COMPLETED` | reprogrammer le prochain rappel après un redémarrage |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | proposée pour le guidage écran éteint ; absente de la version Google Play, qui ouvre la liste des réglages |

Ce qui sort du téléphone : [règles de confidentialité](CONFIDENTIALITE.md).

Pas de `ACCESS_BACKGROUND_LOCATION`. Pas de bloc de dépendances chiffré par Google dans
l'APK (F-Droid).

## Performances mesurées

**Sur téléphone**, 2.0.0-beta.1 signée, Zenfone Max Pro M1 (Android 10), moyenne de 5 mesures le
26/12/2026 : première image en 0,5 s, prêt à chercher un trajet en 1,5 s (1,2 à 2,1), mémoire vive
244 Mo. L'accueil s'affiche avant la fin du chargement des horaires. Méthode et comparaison avec
d'autres applications : [README](../README.md#rapide-et-légère).

**Selon les régions installées**, app d'essai, 24/12/2026 :

| Téléphone | Contenu | Mémoire (pic) | Ouverture |
|---|---|---|---|
| Zenfone Max Pro M1 (3 Go) | Île-de-France, trains, Centre-Val de Loire | 221 Mo (341) | 2,5 s |
| Zenfone Max Pro M1 (3 Go) | Île-de-France, trains, cinq régions voisines | 214 Mo (360) | 4,1 s |
| Nothing A059 (8 Go) | trois paquets | 468 Mo (532) | 0,5 s |
| Nothing A059 (8 Go) | toute la France, outre-mer compris | 619 Mo (661) | 2,1 s |

**Moteur seul**, sur ordinateur (Xeon 2,3 GHz, 4 cœurs), huit paquets fusionnés, médiane de 62
recherches le 23/12/2026 : « Partir à » 101 ms ; « Arriver à » 96 ms, contre 350 ms avant la recherche
inversée. Détail : [guide de développement](DEVELOPPEMENT.md#calcul-ditinéraire).

Le moteur d'itinéraire est compilé pour la vitesse (le reste de la bibliothèque pour la taille) et les
passes indépendantes sont menées de front (4 fils au plus).

## Build et intégration continue

Cargo compile le cœur Rust en bibliothèques `.so` (via `cargo-ndk`), Gradle génère les
liaisons Kotlin UniFFI, embarque le paquet de données de `out/` et assemble un APK par
ABI, arm64-v8a et armeabi-v7a (x86_64 ne sert qu'aux émulateurs de la CI). Outils : Rust et ses cibles Android, `cargo-ndk`,
JDK 17, SDK Android avec le NDK r30. Détail des commandes dans le
[guide de développement](DEVELOPPEMENT.md#app-android).

| Workflow | Rôle |
|---|---|
| `rust.yml` | tests Rust, clippy |
| `android.yml` | tests unitaires Kotlin et APK d'essai « CarboGO v2 » sur les pull requests |
| `version.yml` | à la demande : lancé sur `v2`, il signe la version finale (APK en brouillon de release, AAB pour Google Play) ou la préversion |
| `comparaison.yml` | à la demande : trajets tirés au hasard, comparés aux calculateurs officiels |
| `reseaux.yml` | contrôle de chaque réseau auprès de sa source officielle, chaque mardi depuis `main` |
| `co2.yml` | facteurs CO₂ comparés à ceux de l'ADEME, chaque mois depuis `main` |
| `relais.yml` | tests du relais |
| `donnees.yml` | paquet horaires de la V1 chaque lundi, depuis `main` (release `donnees-v2`) |
| `paquets.yml` | paquets régionaux de la V2 : vérifiés ici sur les pull requests, publiés chaque lundi par `main`, avec un rattrapage chaque jour (release `donnees-v3`) |
| `traces.yml` | tracés des trains et des bateaux, cherchés dans OpenStreetMap |
| `carte.yml` | cartes hors ligne chaque mois (releases `carte-v1` pour la V1, `carte-auto-v2` pour la V2) |
| `mesures.yml` | mesures de temps de calcul, à la demande |

Les tâches planifiées ne tournent que depuis `main`. Les clés de signature sont hors du dépôt, qui
reste compilable sans secret ; la préversion a la sienne, à part de celle de la V1.

## Identité visuelle

Logo : un « C » formé de lignes de transport, avec deux arrêts et une flèche. Palette
de l'interface : bleu marine `#1E3A66` (texte, titres), vert forêt `#1F6B35` (CO₂,
boutons, onglet actif), orange `#E9A23B` (trajet le plus émetteur, perturbations), fonds
`#F6FAF4` et `#E3F3E6`, bordures `#D5E8D4`. Les couleurs officielles des lignes sont
gardées sur les pastilles.

## Feuille de route

Les fonctions de la V1 (étapes 1 à 9) sont toutes dans la V2. L'avancement propre à la V2 et ce qui
reste à faire sont dans la [spécification V2](v2/SPECIFICATION-V2.md#9-avancement).

## Sources

- SNCF : horaires et temps réel des trains (ODbL).
- Bus et cars des régions : sources et licences dans
  [regions.toml](../crates/carbogo-builder/regions.toml), affichées dans Réglages → À propos.
- Île-de-France Mobilités : [GTFS IDFM](https://transport.data.gouv.fr/datasets/reseau-urbain-et-interurbain-dile-de-france-mobilites) et API PRIM
  ([Licence Mobilités](https://data.grandlyon.com/portail/fr/assets/licences/Licence_mobilit%C3%A9s_V_02_2021.pdf)),
  validations du réseau ferré (ODbL, certains trimestres Etalab).
- ADEME : Base Empreinte et équivalents, via Impact CO₂ (Licence Ouverte).
- Open-Meteo : prévisions de pluie (CC BY 4.0), gratuites pour une app sans publicité ni abonnement.
- Géoplateforme IGN : géocodage et itinéraire piéton.
- Vélib Métropole : flux GBFS public (ODbL).
- Vélo'v, Métropole de Lyon et JCDecaux : flux GBFS public (Licence Ouverte 2.0).
- Ville de chaque arrêt : contours Admin Express (IGN, 2018) et noms de l'INSEE (Licence Ouverte).
- OpenStreetMap (ODbL) : cartes, voies ferrées et lignes de bateau ; OpenMapTiles (CC-BY 4.0), OpenFreeMap (style Liberty).
- GIEC AR6 / GHG Protocol (août 2024) : PRG100 du méthane.
