# Règles de confidentialité de CarboGO

[English version](PRIVACY.md)

Application Android `io.github.chatcarbo.carbogo`, développée par ChatCarbo.
Dernière mise à jour : 2 janvier 2027.

Cette page décrit la version 2. La version 1, limitée à l'Île-de-France, envoie moins de données : ni météo,
ni réseaux des autres régions, ni signalement d'erreur.

CarboGO n'a ni compte, ni publicité, ni statistiques, ni pistage. Les trajets sont calculés sur
le téléphone. Certaines fonctions ont besoin d'Internet : cette page dit ce qu'elles envoient, et à qui.

## Ta position

Android te demande l'autorisation, et l'app fonctionne aussi sans. La position sert à :

- montrer les départs autour de toi et partir de là où tu es, app ouverte ;
- te guider pendant « Y aller », même écran éteint ou app en arrière-plan. Une notification reste
  affichée. Le guidage s'arrête à l'arrivée ou avec « Arrêter ».

Le calcul se fait sur le téléphone. **Ta position précise est envoyée dans un cas** : quand un
chemin à pied part de là où tu es, ou doit être recalculé en route, elle est transmise à l'IGN
comme point de départ. Ta position n'est jamais envoyée aux développeurs de CarboGO.

## Ce qui est envoyé, et à qui

| Fonction | Destinataire | Données envoyées |
|---|---|---|
| Chemins à pied | Géoplateforme de l'IGN | points de départ et d'arrivée de la marche, parfois ta position |
| Recherche d'adresse | Géoplateforme de l'IGN | texte saisi |
| Prochains passages | relais de CarboGO, hébergé par Cloudflare, qui interroge Île-de-France Mobilités | numéros des arrêts du trajet |
| Temps réel des trains et des réseaux hors Île-de-France | SNCF, réseau de transport concerné ou transport.data.gouv.fr | nom du réseau, dont tout le fichier public est téléchargé : ni la ligne, ni l'arrêt, ni le trajet |
| Prochains passages et info trafic, si tu as saisi ta propre clé PRIM | Île-de-France Mobilités | numéros des arrêts et ta clé |
| Info trafic | relais de CarboGO, hébergé par Cloudflare | aucune donnée sur toi |
| Fond de carte en ligne, hors des secteurs gardés sur le téléphone | OpenFreeMap | zone de carte affichée |
| Pluie probable, pour un trajet d'aujourd'hui ou de demain | Open-Meteo | les secteurs où tu marches ou roules à vélo, arrondis à environ 10 km : voir ci-dessous |
| Vélib, pour un trajet à Paris et autour | Vélib Métropole | aucune donnée sur toi |
| Vélo'v, pour un trajet à Lyon et autour | Métropole de Lyon | aucune donnée sur toi |
| Horaires des trains | GitHub | aucune donnée sur toi |
| Horaires d'une région, Île-de-France comprise | GitHub | nom de la région téléchargée |
| « Signaler une erreur », si tu touches « Ouvrir GitHub » | GitHub | le texte affiché dans la fenêtre : voir ci-dessous |
| Carte hors ligne | GitHub | les morceaux de carte téléchargés, des carrés d'environ 6 km ou plus : voir ci-dessous |
| Nouvelle version de l'app, si tu l'as prise sur GitHub | GitHub, une fois par jour au plus | aucune donnée sur toi |
| Nouvelle version de l'app, si tu l'as prise sur Google Play | le Play Store de ton téléphone | le nom de l'app et sa version |

La version F-Droid ne cherche pas de nouvelle version de l'app : F-Droid s'en charge. La version Google Play
contient pour cela un composant de Google, absent des autres.

Les horaires d'une région se téléchargent tout seuls dès qu'un trajet, un favori ou ta
position y mène, puis chaque semaine. Par ces horaires, GitHub voit donc, avec ton adresse IP, quelle région
t'intéresse, et rien de plus précis : ni la ville, ni le trajet, ni la position. C'est le téléphone qui
reconnaît la région, avec une liste d'arrêts qu'il a déjà.

« Ouvrir SNCF Connect » ouvre le site ou l'application de SNCF Connect ; pour Trenitalia, FlixBus, Corsica Linea et Yeu Continent, le bouton ouvre le leur. CarboGO n'y envoie rien de ton trajet.

**Signaler une erreur** : la fenêtre montre le texte exact avant tout envoi. Il contient la ligne, le
réseau, la version de l'app et celle des horaires. Les deux arrêts, la date et l'heure de cette ligne n'y sont
que si tu coches la case. Ta position et les adresses saisies n'y sont jamais. « Ouvrir GitHub »
transmet ce texte à GitHub dans l'adresse de la page. Il ne devient un ticket, **public**, que si tu le valides
sur GitHub, avec ton compte. « Copier » n'envoie rien.

**Carte hors ligne** : l'app la présente au premier lancement et ne télécharge rien avant ton choix.
GitHub voit quels carrés sont téléchargés, jamais ta position précise. Avec le temps, ces carrés
peuvent indiquer la zone, à quelques kilomètres près, où tu habites, travailles ou vas souvent.
Garder une région entière ne montre que le nom de cette région, par ses carrés et ses horaires.
Tu peux la couper dans Réglages → Carte hors ligne : la carte s'affiche alors en ligne, et
OpenFreeMap voit la zone affichée.

**Météo** : Open-Meteo reçoit, avec ton adresse IP, des coordonnées arrondies à environ 10 km : jamais ta
position précise, ni l'adresse, ni l'heure du trajet. Il indique pouvoir garder ces demandes dans ses journaux
90 jours au plus. Tu peux couper cette fonction dans Réglages → Météo : plus rien n'est alors envoyé.

Comme pour tout accès à Internet, chaque service voit aussi l'adresse IP de l'appareil. Toutes les
connexions sont chiffrées (HTTPS). Rien n'est vendu, ni utilisé pour la publicité.

Le relais de CarboGO garde l'adresse IP en mémoire vive, le temps de limiter les abus,
sans l'enregistrer. Les autres services appliquent leurs propres règles.

## Ce qui reste sur le téléphone

Favoris, réglages, rappels de départ (le trajet et son heure, effacés une fois passés), compteur de CO₂, succès, gares visitées (avec la date du premier passage) et les
200 derniers chemins à pied restent sur le téléphone. Ils ne sont pas copiés dans la sauvegarde en ligne d'Android. Ils en sortent seulement si
tu exportes une sauvegarde, partages un trajet ou transfères tes données vers un nouveau téléphone.

## Effacer tes données

La liste des gares visitées s'efface dans Mon CO₂ → Gares visitées → « Effacer la liste ».

Désinstalle l'app, ou efface ses données dans les réglages d'Android. Tu peux aussi retirer
l'accès à la position à tout moment. CarboGO ne garde aucune donnée sur toi en ligne : il n'y a rien
à y supprimer.

## Contact

Par l'adresse e-mail affichée sur la fiche Google Play de CarboGO, ou par un
[ticket public sur GitHub](https://github.com/ChatCarbo/CarboGO/issues) (n'y écris rien de personnel).

Tout changement de ces règles est visible dans
[l'historique de cette page](https://github.com/ChatCarbo/CarboGO/commits/main/docs/CONFIDENTIALITE.md).
