# Audit des flux GTFS : CarboGO V2 Grand Bassin Parisien

*19 décembre 2026. Sources : API de transport.data.gouv.fr (métadonnées et validateur), fichiers téléchargés depuis son archive, `carbogo-builder` (main, 63394be) lancé tel quel sur 11 flux, pour 14 jours à partir du 21/12/2026 et du 11/01/2027. Rien n'a été modifié dans le dépôt.*

## 1. Les constats qui changent la spec

1. **Le GTFS IDFM contient déjà des TER**, sous forme de 2 459 courses coupées en bordure de région. Le GTFS des Régions et celui de SNCF contiennent les mêmes trains en entier. Sans dédoublonnage, chaque train apparaîtra deux fois.
   - TER BFC : jusqu'à Sens et Laroche-Migennes.
   - TER Centre-Val de Loire : Chartres, Châteaudun, Montargis.
   - TER Normandie : Évreux, Dreux, Vernon.
   - TER Hauts-de-France : Creil, Beauvais, Crépy-en-Valois.
   - TER Grand Est : Château-Thierry.
   - Côté IDFM, le numéro de train est dans `trip_short_name` (ex. 891205). Côté SNCF, il est dans `trip_headsign`. Le dédoublonnage par numéro de train et par jour est donc simple.
2. **Les trains des 5 régions sont dans un seul flux** : le GTFS national SNCF (TER, Intercités et TGV, 151 jours). Ce flux n'est vraiment indispensable que pour les TER Centre-Val de Loire et Bourgogne-Franche-Comté, que leurs Régions ne publient pas à part. Il existe d'autres flux TER : celui des Hauts-de-France (avec les mêmes identifiants SNCF) et les agrégats de Normandie et du Grand Est. Ils feraient doublon entre eux. **Proposition : un paquet `fr-trains` unique, construit à partir du flux SNCF**, et des paquets régionaux limités aux cars et aux bus.
3. **Les paquets sont bien plus petits que prévu.** Le paquet national SNCF entier (toute la France) ne pèse que 0,93 Mo. Les paquets régionaux de cars font entre 0,02 et 0,5 Mo. Le Bassin Parisien complet pèserait environ 12 à 13 Mo avec l'IDF, et environ 2 Mo sans elle.
4. **Les jonctions peuvent être automatiques.** Les arrêts SNCF (`StopArea:OCE<UIC>`) retrouvent leur gare IDFM du même nom à moins de 150 m dans 22 cas sur 22, gares parisiennes comprises (33 à 142 m). La seule fausse piste est Nogent-sur-Seine, absente d'IDFM : la plus proche est à 848 m, donc elle est correctement écartée. `junctions.toml` n'est donc utile que pour les exceptions.
5. **`carbogo-builder` lit déjà ces GTFS sans modification**, en moins de 2 s par flux. En revanche, il classe les trains SNCF en « Transilien » et les autocars en « Bus » (`classify.rs` est pensé pour IDFM). Cela fausse le CO₂ et les badges. Il faut une classification par source, et exclure ou marquer les TGV, qui se réservent.

## 2. Flux par région

Tailles mesurées avec `carbogo-builder` : network + timetable compressés en zstd. La fenêtre du 21/12 tombe pendant les vacances scolaires, donc la mesure de janvier donne la taille réaliste.

| Paquet | Flux retenu (transport.data.gouv.fr) | Validité | Taille du paquet | Remarques |
|---|---|---|---|---|
| `fr-trains` | Réseau SNCF TGV, Intercités et TER (GTFS national) | 18/12/26 → 31/05/27 | 0,93 Mo (toute la France) | GTFS-RT et SIRI Lite disponibles. Filtrer les TGV et les dédoublonner avec IDFM. |
| `fr-cvl` | Rémi (cars) | → 02/07/27 (Rémi 28), → 31/08/27 (Rémi 45) | 0,39 Mo en janv. | GTFS-RT Rémi (trip updates, positions, alertes). Pas de TER dans ce flux. |
| | Filibus (Chartres), Linéad (Dreux), Amelys (Montargis), TAO (Orléans) | jusqu'à juillet 2027 | 0,03 à 0,1 Mo chacun | Ou bien l'agrégat JVMalin : 19 réseaux, 41 Mo à télécharger, toute la région. |
| `fr-hdf` | Oise (60) en 4 « périmètres », Aisne (02) | → 31/08/27, sauf P4 → 05/02/27 | ≈ 0,25 Mo par périmètre, 0,2 Mo pour l'Aisne | 75 Mo à télécharger pour l'Oise. Corolis (Beauvais), AXO (Creil) et TIC (Compiègne) ont du GTFS-RT. |
| `fr-nor` | Nomad Car | → 01/09/27 | 0,48 Mo en janv. | Le GTFS-RT est dans l'agrégat normand (proxy transport.data.gouv.fr). Transurbain (Évreux) et SNgo! (Vernon) ont du GTFS-RT. |
| `fr-bfc` | Mobigo Yonne (89) | → 31/08/27 | 0,03 Mo | **À éviter :** le flux régional « lignes régulières » expire le 31/12/26 et a 2 038 arrêts sans coordonnées. Intercom (Sens) expire aussi le 31/12/26 et n'a pas été mis à jour depuis septembre. |
| `fr-ges` | Fluo 51 (Marne), Fluo 10 (Aube) | → 30/06/27 | 0,02 Mo chacun | Très peu d'offre (≈ 130 courses chacun). L'agrégat Grand Est (95 Mo, tout l'Est jusqu'à Strasbourg) n'est utile que pour TCAT Troyes. |
| `fr-idfm` (rappel) | IDFM, aussi sur transport.data.gouv.fr | → 17/01/27 | 10,7 Mo (release donnees-v1) | Même fichier que celui utilisé par la CI. |

## 3. Conséquences pour l'architecture

- **Sources.** Il vaut mieux télécharger depuis l'archive de transport.data.gouv.fr (`history[].permanent_url`) plutôt que depuis les serveurs d'origine (opendatasoft, cityway, geocatalogue). On obtient un seul hôte, un fichier déjà validé, et surtout les versions précédentes : c'est la solution toute trouvée pour « garder la dernière version valide ».
- **CI.** Avec moins de 2 s de construction par flux, une matrice GitHub Actions n'apporte pas grand-chose. Un seul job qui traite chaque région et note ses échecs suffit. Il évite aussi que plusieurs jobs écrivent dans la même release. Une alerte doit se déclencher si le paquet gardé a moins de 7 jours de validité restante.
- **`regions.toml`** doit lister plusieurs flux par paquet (l'Oise en a 4, plus les réseaux urbains), avec un filtre facultatif par départements ou par réseau.
- **Moteur.** La fusion sur le téléphone reste la piste la plus simple. Elle doit en plus retirer les TER IDFM coupés lorsque `fr-trains` est installé.
- **Temps réel V2.1.** Le GTFS-RT existe pour les trains (SNCF), Rémi, la Normandie (agrégat) et plusieurs réseaux de l'Oise. Il n'y a rien pour les cars Mobigo et Fluo de ces départements. Ces flux n'ont pas été testés en direct : leurs hôtes ne sont pas autorisés ici.

## 4. Points à vérifier ensuite

- Comparer, pour un même jour, les numéros de train IDFM et SNCF afin de mesurer le taux de dédoublonnage réel.
- Ajouter un test RAPTOR « Chartres → Paris-Montparnasse » sur IDFM + SNCF fusionnés : un seul train attendu, sans correspondance à Rambouillet.
- Choisir entre l'agrégat JVMalin et les réseaux urbains un par un pour Chartres, Dreux et Orléans.
