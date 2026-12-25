**Préversion de la V2, pour l'essayer et signaler les erreurs.** La version stable reste la V1.

**Nouveau par rapport à la V1**
- Trajets dans toute la France métropolitaine, avec les TER, les TGV et les réseaux des villes. La Réunion, la Martinique, la Guadeloupe, la Guyane et Mayotte ont leurs horaires, mais pas de carte hors ligne ni de temps réel.
- Régions ajoutées selon la position, ou choisies dans les réglages.
- Carte hors ligne autour de la position et des trajets, ou région entière.
- Vélo'v à Lyon.

**À savoir avant d'installer**
- **Les horaires s'arrêtent le @FIN@.** Cette préversion ne les met pas à jour : il faudra installer la suivante.
- Temps réel : Île-de-France, trains, et une partie des réseaux du Centre-Val de Loire, des Hauts-de-France, de la Normandie, de la Bourgogne-Franche-Comté et du Grand Est. Ailleurs, les bus, trams et métros suivent l'horaire prévu.
- La plupart des réseaux sont annoncés « au mieux » : ils n'ont pas encore été vérifiés sur le terrain. Le bouton « Signaler une erreur » ouvre un ticket.
- L'app s'appelle « CarboGO beta » et s'installe à côté de la V1, sans toucher à ses données.

**Quel fichier prendre ?** `CarboGO-@VERSION@-arm64-v8a.apk`, pour presque tous les téléphones (Android 8 ou plus). `armeabi-v7a` : vieux téléphones 32 bits, où l'app est plus lente.

Empreinte SHA-256 du certificat de signature : `@EMPREINTE@`

Logiciel libre (AGPL-3.0), sans services Google ni pistage. Données : Île-de-France Mobilités (Licence Mobilités), SNCF (ODbL), réseaux des régions (sources et licences dans Réglages > À propos et [regions.toml](https://github.com/@DEPOT@/blob/v@VERSION@/crates/carbogo-builder/regions.toml)), © contributeurs OpenStreetMap.
