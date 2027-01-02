# Notice d'utilisation de CarboGO V2

[English version](USER-GUIDE.md)

Version 2.1.0 pour Android · 1er janvier 2027

CarboGO calcule tes trajets dans toute la France directement sur le téléphone : trains, TGV et OUIGO, métro, RER, tram, câble, bus, cars, bateaux, marche, vélo, Vélib et Vélo'v. L'app est gratuite, sans compte ni publicité. Elle est indépendante des transporteurs et ne vend pas de billets.

Cette notice décrit la V2. Pour la V1, limitée à l'Île-de-France, lis la [notice de la V1](https://github.com/ChatCarbo/CarboGO/blob/main/docs/NOTICE.md).

<p align="center">
  <img src="captures/01-accueil.png" alt="Accueil : favoris, départs autour de toi et CO₂ économisé" width="170">
  <img src="captures/02-rapide.png" alt="Résultats : onglet Rapide" width="170">
  <img src="captures/05-detail.png" alt="Détail d'un trajet : prochains passages, où monter et arrêts" width="170">
  <img src="captures/06-co2.png" alt="Mon CO₂ : bilan par mois" width="170">
</p>

## Bien démarrer

1. Installe CarboGO depuis Google Play ou [GitHub](https://github.com/ChatCarbo/CarboGO/releases/latest). Sur GitHub, prends le fichier `arm64-v8a` ; `armeabi-v7a` est pour les anciens téléphones 32 bits. Android peut te demander d'autoriser l'installation depuis ton navigateur. Si tu as déjà la V1 venue du même endroit, la V2 la met à jour en gardant favoris, réglages et bilan CO₂. Pour passer de GitHub à Google Play, ou l'inverse, exporte tes données (Réglages > Sauvegarde), désinstalle, installe, puis importe.
2. Au premier démarrage, l'app télécharge les derniers horaires s'ils sont plus récents que les siens (une quinzaine de Mo au plus). « Continuer sans attendre » ouvre l'accueil tout de suite, et sans réseau l'app s'en passe. Elle demande ensuite quelles cartes garder (« Cartes et temps réel »). « Garder la carte autour de moi » est déjà activé et prend en général de 10 à 25 Mo. Tu peux aussi garder une région entière. Avec un petit forfait, désactive « Temps réel hors Île-de-France » : dans les autres régions, il télécharge souvent moins de 1 Mo pour 15 minutes sur un trajet, mais jusqu'à 15 Mo dans quelques villes. Ni carte ni temps réel des régions ne sont téléchargés avant ton choix, modifiable ensuite dans Réglages.
3. Touche « Activer la localisation » pour voir les départs proches et partir de ta position. Tu peux aussi t'en passer et saisir ton départ.
4. Au premier « Y aller », accepte les notifications : elles portent les alertes du guidage.

| Téléphone | Minimum | Conseillé |
| --- | --- | --- |
| Android | 10 | 14 ou plus |
| Mémoire | 3 Go | 6 Go ou plus |
| Espace libre | 500 Mo | 1 Go, avec la carte hors ligne |

L'app s'installe aussi sur Android 8 et 9, mais elle n'y a pas été essayée.

**Horaires :** ceux des trains et de l'Île-de-France sont déjà dans l'app, pour environ deux semaines. Ceux d'une autre région se téléchargent quand tu en as besoin (5 Mo au plus). L'app prend ensuite les nouveaux chaque semaine, en Wi-Fi ou sur réseau mobile. Pour ménager ton forfait, coupe « Télécharger aussi sur réseau mobile » dans Réglages → Horaires.

**Nouvelle version de l'app :** à l'ouverture, CarboGO te la propose, sur l'écran de Google Play ou par un message qui mène à GitHub, selon l'endroit d'où vient ton app. Tu peux refuser : la proposition revient à une ouverture suivante, pas avant le lendemain. Si l'app vient de F-Droid, c'est F-Droid qui s'en occupe.

## Voyager dans toute la France

L'app couvre les treize régions de France métropolitaine, la Guadeloupe, la Martinique, la Guyane, La Réunion, Mayotte et le Grand Nouméa. Les trains de Corse manquent encore.

- **Les trains sont toujours là**, pour toute la France, TGV et OUIGO compris.
- **Les métros, trams, bus et cars d'une région s'ajoutent tout seuls** quand un trajet, un favori ou ta position y mène. Dans la recherche, ces arrêts sont sous « Dans d'autres régions ». Un lieu se trouve aussi par la grande ville voisine : « aéroport de Bordeaux » donne l'arrêt Aéroport de Mérignac.
- **Un message suit cet ajout**, qui prend quelques secondes. Les trajets se mettent ensuite à jour tout seuls.
- **Outre-mer**, les heures sont celles du lieu de départ. Il n'y a ni carte hors ligne ni temps réel.

## Chercher un trajet

1. À l'accueil, touche « Où vas-tu ? ».
2. Écris une gare, une station ou une adresse, puis choisis-la dans la liste. Le champ devient vert quand le lieu est reconnu.
3. Vérifie le départ. « Ma position » est proposée si la localisation est active.
4. Touche « Voir les itinéraires ».

Tu peux aussi rester appuyé sur la carte de l'accueil : ce point devient l'arrivée. Pour partir d'une station précise ou y arriver, touche « Stations de départ » ou « Stations d'arrivée » sous les champs.

### Voir les horaires d'une gare

Dans la liste de recherche, touche l'horloge à droite d'une gare, d'un arrêt ou d'un lieu favori. Tu vois les trois prochains départs de chaque ligne, dans chaque direction, sans localisation ni réseau. Ce sont les horaires prévus, sans le temps réel. Les départs dans plus de deux heures sont sous « Voir les départs plus tard ». « Aller à cette gare » lance la recherche d'un trajet.

### Choisir l'heure

- « Partir à » et « Arriver à » indiquent si l'heure est celle du départ ou de l'arrivée.
- Touche « Partir maintenant » pour changer l'heure et le jour. Les horaires couvrent environ deux semaines.
- « − 15 » et « + 15 » décalent l'heure de 15 minutes.

### Choisir un onglet

| Onglet | Ce qu'il propose |
| --- | --- |
| Rapide | Les trajets les plus courts, parmi les départs des 20 prochaines minutes. Sans métro, le train suivant de l'heure est montré aussi |
| Confort | Moins de correspondances ou de marche ; absent si le plus rapide est déjà le plus confortable |
| Écolo | À pied, à vélo, en Vélib (Paris) ou Vélo'v (Lyon), ou à vélo ou à pied jusqu'aux transports, 30 min au plus |

La feuille marque le trajet en transport qui émet le moins de CO₂.

### Prendre un TGV, ou s'en passer

Un trajet à réserver porte « Réservation obligatoire » ; les autres trajets de la même liste portent alors « Sans réservation ». Si les trajets les plus rapides demandent tous une réservation, l'app ajoute jusqu'à trois trajets qui n'en demandent pas.

Pour acheter un billet, ouvre le trajet et touche « Ouvrir SNCF Connect » : tu y choisis ton aller et ton retour. Pour Trenitalia, FlixBus, Corsica Linea et le bateau de l'île d'Yeu, le bouton ouvre le site de la compagnie. CarboGO ne connaît ni les prix ni les places restantes.

### Éviter une ligne, une gare ou un mode

Touche « Éviter… » sur l'écran de recherche, puis ajoute ce que tu ne veux pas prendre. Ce choix est gardé pour les recherches suivantes. Dans le détail d'un trajet, le bouton « Éviter » (suivi du nom de la ligne, ou « Éviter cette ligne ») ne vaut que pour la recherche en cours ; « Toujours éviter », dans les résultats, le garde.

### Éviter les escaliers des gares

Touche « Éviter… », puis « Escaliers des gares ». CarboGO ne propose alors que les métros et les trains pris dans une gare que son réseau annonce accessible sans escalier, de la rue au quai, souvent par ascenseur. Les bus et les trams restent proposés.

Avant de partir, garde trois choses en tête :

- L'app ne sait pas si un ascenseur est en panne : vérifie auprès du réseau si tu ne peux pas prendre d'escalier.
- Elle ne connaît pas les escaliers dans les rues.
- Hors d'Île-de-France, l'accès aux trains est inconnu, donc ils ne sont pas proposés. Pour les métros, Lille, Rennes et Toulouse l'annoncent ; Marseille n'annonce aucune station sans escalier.

En fauteuil roulant, tu peux aussi avoir besoin d'un agent pour monter dans le train : l'app ne le dit pas.

## Lire un trajet

Touche un trajet pour voir ses étapes. Pour chaque ligne, tu trouves :

- la direction, le nombre d'arrêts et les prochains passages ;
- la liste des arrêts et leurs heures, à déplier pour suivre le parcours arrêt par arrêt ;
- l'état en temps réel, là où le réseau le publie ; hors Île-de-France, un départ annoncé supprimé n'est plus proposé et l'app cherche un autre trajet ;
- en Île-de-France, l'affluence estimée, de un à quatre points, d'après les entrées habituelles en gare ;
- parfois, en Île-de-France, un conseil pour monter au bon endroit de la rame avant une correspondance.

Chaque trajet nomme les abonnements qui lui correspondent : Navigo en Île-de-France, celui de la région dans ses trains (Rémi, Nomad, Aléop…), celui du réseau dans ses bus, trams et cars. Vérifie les conditions avant d'acheter : dans les trains, un abonnement régional vaut souvent pour un seul parcours. « Partager le trajet » envoie les étapes sous forme de texte.

« Correspondance serrée » apparaît quand il reste peu de marge pour changer et que rater le véhicule te ferait attendre longtemps. L'étape dit combien de minutes tu as et quand passe le suivant. Si un retard est annoncé, elle peut devenir « risquée » ou « sans doute ratée ». Pas d'avertissement dans le métro si le suivant passe tout de suite.

« Pluie probable » apparaît si une partie à pied ou à vélo risque d'être sous la pluie, aujourd'hui ou demain. Tu peux couper cet avertissement dans Réglages > Météo.

### Savoir si un réseau est vérifié

Le détail d'un trajet indique si ses réseaux ont été contrôlés :

- « Vérifié par un vrai trajet » : quelqu'un a pris ce réseau avec l'app, à la date affichée ;
- « Comparé au calculateur officiel » : des trajets tirés au hasard donnent le même résultat que l'outil du réseau, à la date affichée ;
- « Au mieux » : les horaires sont ceux que le réseau publie, pas encore contrôlés. C'est le cas de la plupart des réseaux.

### Signaler une erreur

Dans le détail du trajet, touche « Signaler une erreur », puis choisis ce qui ne va pas : horaire faux, arrêt mal placé, ligne manquante ou autre. Tu vois le texte exact avant tout envoi. « Ouvrir GitHub » prépare un message public, à valider avec un compte gratuit ; « Copier » te laisse l'envoyer autrement.

## Être prévenu avant de partir

Dans le détail d'un trajet, touche la cloche, puis choisis quand être prévenu : au moment de partir, ou de 5 min à 1 h avant. La notification dit à quelle heure partir et quoi prendre. Touche-la pour revoir le trajet avec les retards : elle ne connaît que les heures prévues.

Tes rappels à venir sont à l'accueil ; la croix les retire. Si le trajet commence directement par un train ou un bus, l'heure est celle de son départ : ajoute le temps d'aller à l'arrêt.

Si l'app te le propose, touche « Autoriser les rappels à l'heure ». Sans cet accord, Android peut retarder le rappel, parfois d'une heure.

## Se faire guider avec « Y aller »

La localisation est nécessaire. Ouvre un trajet, puis touche « Y aller ».

- **En transport :** l'app compte les arrêts restants et t'alerte avec « Descends à la prochaine ». Sous terre, sans GPS, elle suit les horaires ; reste attentif aux annonces.
- **Correspondance menacée :** si un retard annoncé risque de te la faire rater, l'app t'alerte et donne l'heure du véhicule suivant.
- **En descendant :** en Île-de-France, l'app dit quelle sortie prendre pour aller à une adresse, par exemple « Sortie 4, boulevard Voltaire ». Si la sortie est fermée, suis la signalétique.
- **À pied :** un bandeau vert donne la prochaine direction et la distance. Si tu quittes le chemin, l'app le recalcule. Si tu t'éloignes beaucoup du trajet, elle te propose « Recalculer ».
- **Écran éteint :** le guidage continue, avec une notification permanente.
- **À l'arrivée :** le guidage s'arrête seul et le CO₂ économisé s'ajoute à ton bilan. Pour arrêter avant, touche « Arrêter », dans l'app ou dans la notification.

Si les alertes n'arrivent pas téléphone dans la poche, ouvre Réglages, puis « Ne plus limiter CarboGO ». Accepte ensuite la demande d'Android.

## Enregistrer ses favoris

- **Un lieu :** dans la liste de recherche, touche l'étoile à droite d'une gare, puis nomme-la, par exemple « Maison » ou « Travail ». Les quatre premiers lieux s'affichent à l'accueil.
- **Un trajet vers une gare, depuis une gare ou ta position :** ouvre-le et touche l'étoile en haut de l'écran. Il apparaît dans « Trajets favoris ».

## Suivre le trafic

- **En Île-de-France :** la ligne « Trafic » de l'accueil ouvre les perturbations en cours, avec une rangée par ligne : d'abord les lignes interrompues, puis les lignes perturbées, puis les informations. Chaque rangée dit ce qui se passe et jusqu'à quand. Touche-la pour lire les messages officiels. Un « i » orange signale une ligne perturbée, un « i » rouge une ligne interrompue. L'app ne propose plus la ligne ou le tronçon interrompu, dit pourquoi au-dessus des trajets, et évite les gares non desservies.
- **Ailleurs en métropole :** l'app affiche les retards et les suppressions des trains et des réseaux qu'elle suit en direct. Pour les autres, elle écrit « horaire prévu ».

## Voir son CO₂ économisé

Touche la ligne du CO₂ économisé à l'accueil pour lire ton total par mois ou par année, par rapport à la voiture. Seuls les trajets suivis avec « Y aller » jusqu'à l'arrivée comptent. Ce sont des estimations, d'après les facteurs de l'ADEME.

Pour changer d'unité, active « Compter en litres de prout » dans Réglages. Cette unité ludique ajoute aussi des succès à débloquer.

## Retrouver les gares où tu es passé

Dans « Mon CO₂ », touche « Gares visitées ». Les gares et stations de train, métro, tram ou câble où tu montes, changes ou descends pendant « Y aller » s'y cochent, avec la date de ton premier passage. Les arrêts de bus, de car et de bateau n'y sont pas. « Effacer la liste » la vide.

## Régler l'app

Les réglages s'ouvrent avec l'icône à droite de la barre de recherche.

| Réglage | À quoi il sert |
| --- | --- |
| Langue · Language | Choisir le français, l'anglais ou la langue du téléphone |
| À éviter | Lignes, gares, modes et escaliers des gares que l'app écarte de tous les trajets |
| Marche | Choisir ton allure : lente, normale ou rapide. Les correspondances en tiennent compte |
| Temps réel | Couper le temps réel hors Île-de-France, pour un petit forfait. Saisir ta propre clé PRIM pour l'Île-de-France ; facultatif, l'app fonctionne sans |
| Guidage | Recevoir les alertes téléphone dans la poche |
| Horaires | Voir leurs dates, les régions ajoutées et les réseaux vérifiés ; couper le réseau mobile |
| Carte hors ligne | Garder la carte autour de toi, ajouter ou retirer une région entière |
| Sauvegarde | Exporter ou importer favoris, réglages, bilan et gares visitées |
| CO₂ | Choisir l'unité ludique |

## Utiliser CarboGO sans réseau

La recherche entre gares et arrêts, les horaires prévus et le guidage en transport fonctionnent sans Internet.

| Fonction | Sans réseau |
| --- | --- |
| Trajets, horaires prévus et horaires d'une gare | Oui |
| Carte | Oui, autour de ta position, de tes favoris et des trajets ouverts, et dans les régions gardées en entier |
| Recherche d'adresse | Non |
| Chemin à pied dans les rues | Seulement s'il a déjà été chargé, sinon en ligne droite |
| Temps réel, info trafic à jour, disponibilité des Vélib et Vélo'v | Non |

La carte d'une région entière se télécharge seulement en Wi-Fi.

## Changer de téléphone

1. Sur l'ancien téléphone, ouvre Réglages > Sauvegarde et touche « Exporter ».
2. Copie le fichier sur le nouveau téléphone.
3. Touche « Importer » au même endroit. Tes données présentes sont gardées.

Fais de même pour reprendre dans CarboGO les favoris et le bilan de « CarboGO beta », que tu peux ensuite désinstaller.

## Vie privée

Favoris, réglages, bilan et gares visitées restent sur le téléphone, sauf si tu les exportes, partages un trajet ou transfères tes données vers un nouveau téléphone.

Certaines fonctions envoient des données. Pour tracer un chemin à pied, ses points de départ et d'arrivée, donc parfois ta position précise, partent à l'IGN. Les adresses que tu saisis y sont aussi envoyées. Télécharger une région ou un morceau de carte montre à GitHub la zone demandée, un carré d'environ 6 km au plus précis, jamais ta position exacte. La liste complète est dans les [règles de confidentialité](CONFIDENTIALITE.md).

## Résoudre un problème

| Ce que tu vois | Que faire |
| --- | --- |
| « Position introuvable » | Va dehors ou près d'une fenêtre, puis touche « Réessayer ». Par GPS seul, compte une à trois minutes. |
| « Position inconnue » ou « Position pas encore trouvée » | Active la localisation, attends un peu, ou choisis une gare de départ. |
| « Horaires pas encore ajoutés » | Touche « Ajouter » ou « Réessayer », avec Internet. |
| « Choisis dans la liste » | Touche un lieu proposé sous les champs : le texte seul ne suffit pas. |
| « Plus aucun trajet à cette heure » | Touche « Voir ce trajet » si un prochain départ est proposé, ou retire un élément à éviter. |
| « Temps réel indisponible » | Vérifie la connexion. Les horaires prévus restent valables. |
| « Horaires expirés » | Connecte-toi à Internet et rouvre l'app : elle télécharge les horaires de la semaine. |
| Rappel de départ absent ou en retard | Ouvre la cloche du trajet : elle dit quoi autoriser. Un arrêt forcé de l'app efface l'alarme jusqu'à sa prochaine ouverture. |
| Pas d'alerte pendant le guidage | Autorise les notifications de CarboGO dans Android, puis touche « Ne plus limiter CarboGO » dans Réglages. |

## Nous écrire

Ouvre Réglages > À propos > « M'écrire / signaler un problème » : ce bouton mène à une page publique sur GitHub, où un compte gratuit est nécessaire. N'y écris rien de personnel. Pour un horaire faux, préfère « Signaler une erreur » dans le détail du trajet.

Indique la version de l'app, le modèle du téléphone, le trajet cherché et l'heure.
