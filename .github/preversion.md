**Préversion de la V2, pour l'essayer et signaler les erreurs.** La version stable reste la V1.

**Nouveau depuis la beta.1**
- Interface plus simple : un cadre par trajet, un seul avertissement à la fois, détail et réglages repliés.
- Pluie probable signalée sur les parties à pied ou à vélo.
- Horaires d'une gare ou d'un arrêt, depuis la recherche, même sans réseau.
- Allure de marche au choix (lente, normale, rapide) ; Vélib et Vélo'v mécaniques ou électriques.
- Liste des gares visitées, dans « Mon CO₂ ».
- Vrais tracés des trains et des bateaux sur la carte, noms des lieux en français.
- De nouveaux réseaux, dont des bateaux (Yeu, Bréhat, bacs de Seine et de Gironde), le Grand Nouméa, Trenitalia, FlixBus et Corsica Linea en France.
- Temps réel dans environ 150 réseaux de toute la métropole, avec un réglage pour le couper hors Île-de-France.
- Une ligne ou un tronçon interrompu n'est plus proposé en Île-de-France, et l'app dit pourquoi. Ailleurs, les départs annoncés supprimés sont écartés.
- Corrigé : la gare la plus proche manquait parfois dans « Autour de toi », et Confort proposait des bus de nuit le matin.

**Par rapport à la V1**
- Trajets dans toute la France métropolitaine, avec les TER, les TGV et les réseaux des villes. La Réunion, la Martinique, la Guadeloupe, la Guyane, Mayotte et le Grand Nouméa ont leurs horaires, mais pas de carte hors ligne ni de temps réel.
- Régions ajoutées selon la position, ou choisies dans les réglages ; carte hors ligne autour de la position et des trajets, ou région entière.

**À savoir avant d'installer**
- L'app s'appelle « CarboGO beta » et s'installe à côté de la V1, sans toucher à ses données. Elle remplace la beta.1 en gardant ses favoris et ses réglages.
- **Horaires mis à jour chaque semaine**, téléchargés par l'app en Wi-Fi. Ceux de l'APK vont jusqu'au @FIN@.
- Certains réseaux n'ont pas encore publié leurs horaires de janvier : l'app le dit au lieu d'afficher « Aucun trajet ».
- La plupart des réseaux sont annoncés « au mieux » : ils n'ont pas encore été vérifiés sur le terrain. Le bouton « Signaler une erreur » ouvre un ticket.

**Quel fichier prendre ?** `CarboGO-@VERSION@-arm64-v8a.apk`, pour presque tous les téléphones (Android 8 ou plus). `armeabi-v7a` : vieux téléphones 32 bits, où l'app est plus lente.

Empreinte SHA-256 du certificat de signature : `@EMPREINTE@`

Logiciel libre (AGPL-3.0), sans services Google ni pistage. Données : Île-de-France Mobilités (Licence Mobilités), SNCF (ODbL), réseaux des régions (sources et licences dans Réglages > À propos et [regions.toml](https://github.com/@DEPOT@/blob/v@VERSION@/crates/carbogo-builder/regions.toml)), © contributeurs OpenStreetMap.
