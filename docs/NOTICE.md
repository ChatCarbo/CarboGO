# Notice d'utilisation de CarboGO

[English version](USER-GUIDE.md)

Version 1.0.9 pour Android · 2 janvier 2027

CarboGO calcule vos trajets en Île-de-France directement sur le téléphone : métro, RER, Transilien, TER, tram, câble, bus, marche, vélo et Vélib. L'app est gratuite, sans compte ni publicité. Elle est indépendante d'Île-de-France Mobilités et des transporteurs, et ne vend pas de billets.

<p align="center">
  <img src="captures/01-accueil.png" alt="Accueil : favoris et CO₂ économisé" width="170">
  <img src="captures/telephone-rapide.jpg" alt="Résultats : onglet Rapide" width="170">
  <img src="captures/telephone-detail.jpg" alt="Détail d'un trajet : arrêts et heures de passage" width="170">
  <img src="captures/06-co2.png" alt="Mon CO₂ : bilan par mois" width="170">
</p>

## Bien démarrer

1. Installez CarboGO depuis [GitHub](https://github.com/ChatCarbo/CarboGO/releases/latest), ou depuis Google Play si vous participez au test. Sur GitHub, prenez le fichier `arm64-v8a` ; `armeabi-v7a` est pour les anciens téléphones 32 bits. Android peut vous demander d'autoriser l'installation depuis votre navigateur. Ouvrez ensuite l'app. Au premier démarrage, « Préparation des horaires… » peut s'afficher quelques secondes.
2. Si l'app affiche « Télécharger les horaires », touchez ce bouton (environ 12 Mo). Les trajets se calculent ensuite sans réseau.
3. Touchez « Activer la localisation » pour voir les départs proches et partir de votre position. Vous pouvez aussi vous en passer et saisir votre départ.
4. Au premier « Y aller », acceptez les notifications : elles portent les alertes du guidage.

| Téléphone | Minimum | Conseillé |
| --- | --- | --- |
| Android | 10 | 14 ou plus |
| Mémoire | 3 Go | 6 Go ou plus |
| Espace libre | 300 Mo, sans la carte hors ligne | 1,5 Go, avec la carte hors ligne |

L'app s'installe aussi sur Android 8 et 9, mais elle n'y a pas été essayée.

## Chercher un trajet

1. À l'accueil, touchez « Où allez-vous ? ».
2. Écrivez une gare, une station ou une adresse, puis choisissez-la dans la liste. Le champ devient vert quand le lieu est reconnu.
3. Vérifiez le départ. « Ma position » est proposée si la localisation est active, et relue à chaque recherche.
4. Touchez « Voir les itinéraires ».

Vous pouvez aussi rester appuyé sur la carte de l'accueil : ce point devient l'arrivée. Pour partir d'une station précise ou y arriver, touchez « Stations de départ » ou « Stations d'arrivée » sous les champs.

### Choisir l'heure

- « Partir à » et « Arriver à » indiquent si l'heure est celle du départ ou de l'arrivée.
- Touchez « Aujourd'hui · Maintenant » pour changer l'heure et le jour. Les horaires couvrent environ deux semaines.
- « −15m » et « +15m » décalent la recherche. La croix revient à maintenant.

### Choisir un onglet

| Onglet | Ce qu'il propose |
| --- | --- |
| Rapide | Les trajets les plus courts, parmi les départs des 20 prochaines minutes |
| Confort | Moins de correspondances ou de marche ; absent si le plus rapide est déjà le plus confortable |
| Écolo | À pied, à vélo, en Vélib, ou vélo et marche jusqu'aux transports |

La feuille « Le plus écolo » marque le trajet en transport qui émet le moins de CO₂.

### Éviter une ligne, une gare ou un mode

Touchez « Éviter… » sur l'écran de recherche, puis ajoutez ce que vous ne voulez pas prendre. Ce choix est gardé pour les recherches suivantes. Dans le détail d'un trajet, le bouton « Éviter » suivi du nom de la ligne ne vaut que pour la recherche en cours ; « Toujours éviter », dans les résultats, le garde.

## Lire un trajet

Touchez un trajet pour voir ses étapes. Pour chaque ligne, vous trouvez :

- la direction, le nombre d'arrêts et les prochains passages ;
- la liste des arrêts et leurs heures, à déplier pour suivre le parcours arrêt par arrêt ;
- l'état en temps réel : « à l'heure », « retardé » ou « supprimé » ;
- l'affluence estimée, de un à quatre points, d'après les entrées habituelles en gare ;
- parfois un conseil pour monter au bon endroit de la rame avant une correspondance.

Un badge indique si le trajet semble couvert par le forfait Navigo ou passe par une gare hors forfait. Il ne remplace pas la grille tarifaire officielle. « Partager le trajet » envoie les étapes sous forme de texte.

## Se faire guider avec « Y aller »

La localisation est nécessaire. Ouvrez un trajet, puis touchez « Y aller ».

- **En transport :** l'app compte les arrêts restants et vous alerte avec « Descends à la prochaine ». Sous terre, sans GPS, elle suit les horaires ; restez attentif aux annonces.
- **À pied :** un bandeau vert donne la prochaine direction et la distance. Si vous quittez le chemin, l'app le recalcule. Si vous vous éloignez beaucoup du trajet, elle vous propose « Recalculer ».
- **Écran éteint :** le guidage continue, avec une notification permanente.
- **À l'arrivée :** le guidage s'arrête seul et le CO₂ économisé s'ajoute à votre bilan. Pour arrêter avant, touchez « En route · arrêter le suivi » ou « Arrêter » dans la notification.

Si les alertes n'arrivent pas téléphone dans la poche, ouvrez Réglages, puis « Ne plus limiter CarboGO ». Avec la version de GitHub, acceptez la demande d'Android. Avec celle de Google Play, affichez toutes les applications dans la liste d'Android et choisissez CarboGO.

## Enregistrer ses favoris

- **Un lieu :** dans la liste de recherche, touchez l'étoile à droite d'une gare, puis nommez-la, par exemple « Maison » ou « Travail ». Les quatre premiers lieux s'affichent à l'accueil.
- **Un trajet vers une gare, depuis une gare ou votre position :** ouvrez-le et touchez l'étoile en haut de l'écran. Il apparaît dans « Trajets favoris ».

## Suivre le trafic

La ligne « Trafic » de l'accueil ouvre les perturbations en cours. Elle range les lignes touchées en deux rangées, « Interrompu » et « Perturbé ». Un « i » orange signale une ligne perturbée, un « i » rouge une ligne interrompue. L'app ne propose plus la ligne ou le tronçon interrompu, dit pourquoi au-dessus des trajets et montre le message officiel. Les bus de remplacement annoncés sans horaires ne sont pas proposés. L'app évite aussi les gares signalées comme non desservies pour les trajets du jour.

## Voir son CO₂ économisé

Touchez « Voir le bilan » à l'accueil pour lire votre total par mois ou par année, par rapport à la voiture. Seuls les trajets suivis avec « Y aller » jusqu'à l'arrivée comptent. Ce sont des estimations, d'après les facteurs de l'ADEME.

Pour changer d'unité, activez « Compter en litres de prout » dans Réglages. Cette unité ludique ajoute aussi des succès à débloquer.

## Régler l'app

Les réglages s'ouvrent avec l'icône à droite de la barre de recherche.

| Réglage | À quoi il sert |
| --- | --- |
| Langue · Language | Choisir le français, l'anglais ou la langue du téléphone |
| Lignes, gares et modes à éviter | Modifier ce que l'app écarte de tous les trajets |
| Temps réel | Saisir votre propre clé PRIM ; facultatif, l'app fonctionne sans |
| Guidage | Recevoir les alertes téléphone dans la poche |
| Horaires | Voir leurs dates, les vérifier, couper le réseau mobile |
| Carte hors ligne | Télécharger la carte (environ 105 Mo) ; la désactiver l'efface du téléphone |
| Sauvegarde | Exporter ou importer favoris, réglages et bilan |
| CO₂ | Choisir l'unité ludique |

## Utiliser CarboGO sans réseau

La recherche entre gares et stations, les horaires prévus et le guidage en transport fonctionnent sans Internet.

| Fonction | Sans réseau |
| --- | --- |
| Trajets et horaires prévus | Oui |
| Carte | Oui, si la carte hors ligne est téléchargée |
| Recherche d'adresse | Non |
| Chemin à pied dans les rues | Seulement s'il a déjà été chargé, sinon en ligne droite |
| Temps réel, info trafic à jour, disponibilité des Vélib | Non |

De nouveaux horaires sont publiés chaque semaine. L'app les télécharge (environ 10 Mo), en Wi-Fi ou sur réseau mobile. Pour ménager votre forfait, coupez « Télécharger aussi sur réseau mobile » dans Réglages → Horaires.

## Changer de téléphone

1. Sur l'ancien téléphone, ouvrez Réglages > Sauvegarde et touchez « Exporter ».
2. Copiez le fichier sur le nouveau téléphone.
3. Touchez « Importer » au même endroit. Vos données présentes sont gardées.

Faites de même avant de remplacer la version de GitHub par celle de Google Play : il faut désinstaller la première, ce qui efface ses données.

## Vie privée

Favoris, réglages et bilan restent sur le téléphone, sauf si vous les exportez, partagez un trajet ou transférez vos données vers un nouveau téléphone.

Certaines fonctions envoient des données. Pour tracer un chemin à pied, ses points de départ et d'arrivée, donc parfois votre position précise, partent à l'IGN. Les adresses que vous saisissez y sont aussi envoyées. La liste complète est dans les [règles de confidentialité](CONFIDENTIALITE.md).

## Résoudre un problème

| Ce que vous voyez | Que faire |
| --- | --- |
| « Position introuvable » | Allez dehors ou près d'une fenêtre, puis touchez « Réessayer ». Par GPS seul, comptez une à trois minutes. |
| « Position inconnue » | Activez la localisation, ou choisissez une gare de départ. |
| « Choisis dans la liste » | Touchez un lieu proposé sous les champs : le texte seul ne suffit pas. |
| « Plus aucun trajet à cette heure » | Touchez « Voir ce trajet » si un prochain départ est proposé, ou retirez un élément à éviter. |
| « Temps réel indisponible » | Vérifiez la connexion. Les horaires prévus restent valables. |
| « Horaires expirés » | Connectez-vous à Internet, puis touchez le message à l'accueil. |
| « Horaires non disponibles après le… » | Choisissez une date plus proche, ou touchez « Vérifier maintenant » dans Réglages. |
| Pas d'alerte pendant le guidage | Autorisez les notifications de CarboGO dans Android, puis touchez « Ne plus limiter CarboGO » dans Réglages. |

## Nous écrire

Ouvrez Réglages > À propos > « M'écrire / signaler un problème » : ce bouton mène à une page publique sur GitHub, où un compte gratuit est nécessaire. N'y écrivez rien de personnel. Avec la version de Google Play, vous pouvez aussi utiliser l'adresse e-mail affichée sur sa fiche.

Indiquez la version de l'app, le modèle du téléphone, le trajet cherché et l'heure.
