# Règles de confidentialité de CarboGO

Application Android `io.github.chatcarbo.carbogo`, développée par ChatCarbo.
Dernière mise à jour : 27 décembre 2026.

CarboGO n'a ni compte, ni publicité, ni statistiques, ni pistage. Les trajets sont calculés sur
le téléphone. Certaines fonctions ont besoin d'Internet : cette page dit ce qu'elles envoient, et à qui.

## Votre position

Android vous demande l'autorisation, et l'app fonctionne aussi sans. La position sert à :

- montrer les départs autour de vous et partir de là où vous êtes, app ouverte ;
- vous guider pendant « Y aller », même écran éteint ou app en arrière-plan. Une notification reste
  affichée. Le guidage s'arrête à l'arrivée ou avec « Arrêter ».

Le calcul se fait sur le téléphone. **Votre position précise est envoyée dans un cas** : quand un
chemin à pied part de là où vous êtes, ou doit être recalculé en route, elle est transmise à l'IGN
comme point de départ. Votre position n'est jamais envoyée aux développeurs de CarboGO.

## Ce qui est envoyé, et à qui

| Fonction | Destinataire | Données envoyées |
|---|---|---|
| Chemins à pied | Géoplateforme de l'IGN | points de départ et d'arrivée de la marche, parfois votre position |
| Recherche d'adresse | Géoplateforme de l'IGN | texte saisi |
| Prochains passages | relais de CarboGO, hébergé par Cloudflare, qui interroge Île-de-France Mobilités | numéros des arrêts du trajet |
| Temps réel des trains et des réseaux hors Île-de-France | SNCF, réseau de transport concerné ou transport.data.gouv.fr | nom du réseau, dont tout le fichier public est téléchargé : ni la ligne, ni l'arrêt, ni le trajet |
| Prochains passages et info trafic, si vous avez saisi votre propre clé PRIM | Île-de-France Mobilités | numéros des arrêts et votre clé |
| Info trafic | relais de CarboGO, hébergé par Cloudflare | aucune donnée sur vous |
| Fond de carte en ligne, hors des secteurs gardés sur le téléphone | OpenFreeMap | zone de carte affichée |
| Pluie probable, pour un trajet d'aujourd'hui ou de demain | Open-Meteo | les secteurs où vous marchez ou roulez à vélo, arrondis à environ 10 km : voir ci-dessous |
| Vélib, pour un trajet à Paris et autour | Vélib Métropole | aucune donnée sur vous |
| Vélo'v, pour un trajet à Lyon et autour | Métropole de Lyon | aucune donnée sur vous |
| Horaires des trains | GitHub | aucune donnée sur vous |
| Horaires d'une région, Île-de-France comprise | GitHub | nom de la région téléchargée |
| « Signaler une erreur », si vous touchez « Ouvrir GitHub » | GitHub | le texte affiché dans la fenêtre : voir ci-dessous |
| Carte hors ligne | GitHub | les morceaux de carte téléchargés, des carrés d'environ 6 km ou plus : voir ci-dessous |

Les horaires d'une région se téléchargent tout seuls dès qu'un trajet, un favori ou votre
position y mène, puis chaque semaine. Par ces horaires, GitHub voit donc, avec votre adresse IP, quelle région vous
intéresse, et rien de plus précis : ni la ville, ni le trajet, ni la position. C'est le téléphone qui
reconnaît la région, avec une liste d'arrêts qu'il a déjà.

« Réserver sur SNCF Connect » ouvre le site ou l'application de SNCF Connect et copie votre trajet
(gares, date et heure) dans le presse-papiers du téléphone. CarboGO ne l'envoie pas : SNCF Connect
le reçoit seulement si vous le collez dans sa recherche.

**Signaler une erreur** : la fenêtre montre le texte exact avant tout envoi. Il contient la ligne, le
réseau, la version de l'app et celle des horaires. Les deux arrêts, la date et l'heure de cette ligne n'y sont
que si vous cochez la case. Votre position et les adresses saisies n'y sont jamais. « Ouvrir GitHub »
transmet ce texte à GitHub dans l'adresse de la page. Il ne devient un ticket, **public**, que si vous le validez
sur GitHub, avec votre compte. « Copier » n'envoie rien.

**Carte hors ligne** : l'app la présente au premier lancement et ne télécharge rien avant votre choix.
GitHub voit quels carrés sont téléchargés, jamais votre position précise. Avec le temps, ces carrés
peuvent indiquer la zone, à quelques kilomètres près, où vous habitez, travaillez ou allez souvent.
Garder une région entière ne montre que le nom de cette région, par ses carrés et ses horaires.
Vous pouvez la couper dans Réglages → Carte hors ligne : la carte s'affiche alors en ligne, et
OpenFreeMap voit la zone affichée.

**Météo** : Open-Meteo reçoit, avec votre adresse IP, des coordonnées arrondies à environ 10 km : jamais votre
position précise, ni l'adresse, ni l'heure du trajet. Il indique pouvoir garder ces demandes dans ses journaux
90 jours au plus. Vous pouvez couper cette fonction dans Réglages → Météo : plus rien n'est alors envoyé.

Comme pour tout accès à Internet, chaque service voit aussi l'adresse IP de l'appareil. Toutes les
connexions sont chiffrées (HTTPS). Rien n'est vendu, ni utilisé pour la publicité.

Le relais de CarboGO garde l'adresse IP en mémoire vive, le temps de limiter les abus,
sans l'enregistrer. Les autres services appliquent leurs propres règles.

## Ce qui reste sur le téléphone

Favoris, réglages, compteur de CO₂, succès et les 200 derniers chemins à pied restent sur le
téléphone. Ils ne sont pas copiés dans la sauvegarde en ligne d'Android. Ils en sortent seulement si
vous exportez une sauvegarde, partagez un trajet ou transférez vos données vers un nouveau téléphone.

## Effacer vos données

Désinstallez l'app, ou effacez ses données dans les réglages d'Android. Vous pouvez aussi retirer
l'accès à la position à tout moment. CarboGO ne garde aucune donnée sur vous en ligne : il n'y a rien
à y supprimer.

## Contact

Par l'adresse e-mail affichée sur la fiche Google Play de CarboGO, ou par un
[ticket public sur GitHub](https://github.com/ChatCarbo/CarboGO/issues) (n'y écrivez rien de personnel).

Tout changement de ces règles est visible dans
[l'historique de cette page](https://github.com/ChatCarbo/CarboGO/commits/main/docs/CONFIDENTIALITE.md).
