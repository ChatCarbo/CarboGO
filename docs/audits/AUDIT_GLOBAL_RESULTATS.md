# Audit CarboGO C01-C43 : résultats

Revue et corrections du 18/12/2026 sur la branche `claude/project-thread-fotccf`, à
partir des trois rapports rangés dans ce dossier :

- [`audit-01-C01-C12.md`](audit-01-C01-C12.md) : cœur (`carbogo-core`) ;
- [`audit-02-C13-C33.md`](audit-02-C13-C33.md) : RAPTOR, format du paquet, constructeur GTFS, tests d'acceptation R/D/G/A ;
- [`audit-03-C34-C43.md`](audit-03-C34-C43.md) : façade UniFFI, Android, relais.

Chaque constat a été vérifié sur le code avant correction. « Confirmé » veut dire
reproduit par un test qui échoue sur le code d'origine (commit `05c45d4`), ou établi
par lecture du code quand un test n'était pas possible : c'est alors indiqué. Une
correction n'est dite validée qu'avec le test qui la couvre et son résultat observé.

## Commandes exécutées

| Commande | Avant (05c45d4) | Après |
|---|---|---|
| `cargo test --workspace` | 51 réussis | **98 réussis, 0 échec** (96 avec la PR #37, +2 pour C08 et C16) |
| `cargo clippy --workspace --all-targets -- -D warnings` | 2 avertissements (`needless_range_loop`, builder `network.rs`) | **0 avertissement** |
| `cargo fmt --all -- --check` | propre | propre |
| `npm test` (relais, `node --test`) | 4 réussis | **7 réussis, 0 échec** |
| `LiveMatchTest` (JUnit 4, compilé avec `kotlinc` 2.2.21 hors Gradle) | n/a | **6 réussis** |
| `./gradlew assembleDebug testDebugUnitTest` (SDK 37.2, NDK r30, JDK 21) | non exécutable (SDK inaccessible) | **BUILD SUCCESSFUL** : 3 APK (arm64-v8a, armeabi-v7a, x86_64), cœur Rust compilé pour les trois ABI, `LiveMatchTest` 5/5 ; 16 avertissements Kotlin, aucun dans le code modifié |

Tests de reproduction lancés sur le code d'origine (copie de travail à `05c45d4`) :

- RAPTOR : `courses_de_deux_jours_qui_se_depassent`, `course_du_lendemain_apres_minuit`,
  `montee_et_descente_interdites` **échouent** ; l'oracle croisé étendu échoue
  (graine 1) et la reconstruction **panique** (dépassement dans `then_some(t + w)`).
- Constructeur : 5/5 tests de `ancien.rs` **échouent** (C14, C15, C19, C23, C24).
- Moteur : 6/6 tests de `tests/audit.rs` portables sur l'ancienne API **échouent**
  (C01, C02, C03, C07, C09, C12).
- Relais : le nouveau test « info trafic : bornes et dates » **échoue** (C40).
- Kotlin : l'ancienne règle de rapprochement temps réel attribue un train de sens
  inverse et choisit arbitrairement entre deux trains à égale distance (C39).

Commandes **non exécutées** et pourquoi :

- Tests Android sur appareil ou émulateur (tests instrumentés, sauvegarde réelle,
  guidage) : pas d'appareil. L'app a été **compilée** (`assembleDebug`, après
  autorisation de `dl.google.com`) et ses tests unitaires passent, mais elle n'a
  pas été lancée. Les APK ont été construits sans paquet horaires (pas de `out/`).
- Mesures sur le GTFS IDFM réel (C27, C31, performances) : hôte
  `eu.ftp.opendatasoft.com` refusé par le proxy.
- Cible ARMv7 (C18) : compilée (`armeabi-v7a`), mais pas exécutée (ni appareil ni émulateur).
- Requêtes réseau de l'APK et sauvegardes sur appareil (C41, C42) : nécessitent un
  appareil. Le manifeste fusionné a été relu : `allowBackup="true"`,
  `dataExtractionRules` et `fullBackupContent` pointent bien vers les règles modifiées.

## Lots de corrections (commits locaux, non publiés)

| Commit | Contenu |
|---|---|
| `3fd4d9a` | Lot 1 : RAPTOR et format de paquet 2 |
| `0066eb6` | Lot 2 : constructeur GTFS |
| `0e31617` | Lot 3 : moteur et façade FFI |
| `f384ae1` | Lot 4 : Android et relais |
| `0e4ce17` | « Arriver à » : recherche exponentielle puis dichotomie ; README |

**Changement de format (migration).** `format::VERSION` = 2, `DATA_FORMAT` = 2,
`CarboData.FORMAT` = 2. L'en-tête binaire porte un `dataset_id` (SHA-256 des
horaires, des `stop_id` des gares et des identifiants de lignes) repris dans
`network.sqlite` (`meta.dataset_id`) et `manifest.json`. Une nouvelle section
`route_stop_flags` porte les restrictions de montée et de descente. Le lecteur
accepte encore le format 1 (sans restrictions, `dataset_id` = 0). La publication
passe d'elle-même à la release `donnees-v2` (script `publier-donnees.sh`, qui lit
le format du manifeste) ; `donnees-v1` n'est pas écrasée mais **n'est plus mise à
jour** : les anciennes versions de l'app gardent leur dernier paquet v1 jusqu'à
expiration. Un paquet v1 installé est remplacé par celui de l'APK.

## Résultats par point

Légende des statuts : **Corrigé** (anomalie confirmée, corrigée, testée) ;
**Corrigé (lecture)** (anomalie établie par lecture, corrigée, testée) ;
**Durci** (non reproduit, protection ajoutée) ; **Partiel** ; **Non modifié**.

### Audit 1 : cœur (C01-C12)

| ID | Statut | Anomalie | Correction (fichier, fonction) | Test de régression | Résultat obtenu | Risque résiduel |
|---|---|---|---|---|---|---|
| C01 | Corrigé | Confirmée : à 5 km, des gares à l'est et à l'ouest manquaient (portée en longitude calculée avec 111 km/°) | `core/src/network.rs` `nearby` : portées séparées en latitude et longitude (cos φ), entrées validées, rayon borné à 50 km | `tests/audit.rs` `gares_proches_comme_un_balayage_exhaustif` (180 points, 400 m, 1 km, 5 km, comparé à un balayage exhaustif) | Réussi ; échoue sur l'ancien code (rayon 5 km) | Bornée à \|lat\| ≤ 85° (sans objet en Île-de-France) |
| C02 | Corrigé | Confirmée : sans trajet dans la fenêtre sondée, « Arriver à » ne proposait rien (12 h, dernier train à 9 h : aucun résultat au lieu de 9 h) | `core/src/engine.rs` `latest_departure` (nouveau : recherche exponentielle puis dichotomie, exacte car l'arrivée au plus tôt croît avec l'heure de départ) ; `suggest_arrive_by` réécrit dessus | `arriver_a_comparaison_avec_un_oracle` (9 cas dont premier train, aucun trajet, correspondance, dernier train lointain ; oracle minute par minute) | Réussi ; échoue sur l'ancien code (`None` au lieu de 540) | Pas de départ la veille de la date demandée (arrivée à 00:15 par un train de 23:50) : limite documentée. Pas de RAPTOR inverse. Monotonie non garantie au-delà de minuit à cause de l'horizon de 4 h sur les courses du lendemain. Temps de calcul non mesuré sur données réelles |
| C03 | Corrigé | Confirmée : les courses du lendemain manquaient (23:50 → course de 00:15 absente) | `engine.rs` `departures`, `trip_stops`, `ride_leg` : décalages -1, 0, +1, conversion `query_minutes`, montée interdite ignorée | `departs_autour_de_minuit` (23:55, 00:15 = 1455, 25:00 = 60 la veille) ; `raptor` `course_du_lendemain_apres_minuit` | Réussis ; échouent sur l'ancien code | Dernier jour du paquet : pas de lendemain (pas d'erreur) |
| C04 | Corrigé (lecture) | Établie par lecture : `plan` dédoublonnait sur (départ, arrivée, correspondances) puis retirait les égalités ; `suggest` sur la suite de lignes seule | `engine.rs` : `prune` (doublon exact = mêmes courses et positions ; dominance stricte), `exact_signature`, `commercial_signature` (ligne, montée, descente) dans `suggest` et `suggest_arrive_by` | `engine::tests::memes_heures_lignes_differentes` | Réussi | RAPTOR ne garde qu'un trajet par tour : deux alternatives de même coût n'apparaissent que par les passes d'évitement de `suggest`. Pas de test sur l'ancien code (fonction privée) |
| C05 | Corrigé | Confirmée par lecture : aucune vérification de génération à l'ouverture | `format.rs` (en-tête `dataset_id`), `builder/src/lib.rs` (`dataset_id`, écriture dans un dossier temporaire puis renommages, manifeste en dernier), `engine.rs` `Engine::open` (égalité exigée), `CarboData.kt` (manifeste effacé avant installation, retour au paquet de l'APK si l'ouverture échoue) | `generations_melangees_refusees` (même nombre de gares, générations différentes, fichier tronqué) ; `builder` `generation_commune` | Réussis | Côté Android, compilé mais pas testé sur appareil. L'empreinte n'authentifie pas l'origine |
| C06 | Corrigé (lecture) | Établie : `leg_crowd` lisait `times[0]` sans contrôle | `core/src/crowd.rs` `leg_crowd` : garde sur étape vide ou désalignée ; `crowd_level` sans débordement | `crowd::tests::etape_desalignee` | Réussi | Affluence = entrées en gare, pas occupation des rames (inchangé, déjà affiché ainsi) |
| C07 | Corrigé | Confirmée : affluence corrompue acceptée (« 12 » lu comme profil) | `core/src/network.rs` `open` : tables optionnelles testées puis lues strictement, indices denses, coordonnées finies, références `station_lines`, 24 chiffres 0-4, collisions de zones → aucune gare | `base_reseau_incoherente_refusee` (6 corruptions) | Réussi ; échoue sur l'ancien code | Ancien schéma sans tables optionnelles : toujours accepté (voulu) |
| C08 | Corrigé | Confirmée par lecture puis par test : « Sobre » ne comptait que la marche et le vélo aux extrémités ; un trajet à 36 min de marche était proposé | Décision de ChatCarbo (18/12) : `engine.rs` `suggest_sober` compte aussi la marche entre deux gares différentes ; un changement de quai dans une même gare ne compte pas ; le stationnement du vélo (2 min) reste compté | `tests/audit.rs` `sobre_compte_la_marche_entre_deux_gares` | Réussi ; échoue sur l'ancien code | Le filtre s'applique après RAPTOR : un trajet admissible plus lent peut ne pas être proposé si le plus rapide dépasse le plafond |
| C09 | Corrigé | Confirmée : vitesse de marche nulle acceptée | `engine.rs` `PlanOptions::validate`, `check_place`, `check_request` ; `lib.rs` `walk_minutes`, `distance_m` (clamp) | `parametres_invalides` (NaN, infini, 0, négatif, `u32::MAX`, gare inconnue) ; `marche_et_distances` | Réussis ; échoue sur l'ancien code | Le choix manuel de gares (`Place::Stations`) outrepasse toujours le rayon de marche (comportement conservé) |
| C10 | Corrigé (lecture) | Établie : un départ d'un ancien paquet était accepté | `engine.rs` `check_departure` (génération, gare, terminus, montée permise) ; `Departure.dataset_id` | `depart_d_une_autre_generation_refuse` | Réussi | Kotlin n'appelle pas `trip_stops` ni `ride_leg` aujourd'hui |
| C11 | Partiel | Confirmée : `fart_litre` ≤ 0 accepté comme diviseur | `core/src/co2.rs` `with`, `saved_g` | `co2::tests::facteurs_invalides` ; tests de référence conservés | Réussis | Distances entre gares et voiture à 1,3 × vol d'oiseau inchangées (tracés par mission non disponibles) |
| C12 | Corrigé | Confirmée : sans quai, conseil calculé depuis le centre de la gare (« milieu », 0 m) | `crowd.rs` `placement` : exige les quais de la ligne de descente et de la suivante | `pas_de_conseil_sans_quai` | Réussi ; échoue sur l'ancien code | Orientation du quai toujours approchée par les deux dernières gares ; pas de validation sur place |

### Audit 2 : RAPTOR et constructeur (C13-C33)

| ID | Statut | Anomalie | Correction | Test | Résultat | Risque résiduel |
|---|---|---|---|---|---|---|
| C13 | Durci | Non reproduite (test ciblé et 9 000 requêtes aléatoires) | `raptor.rs` : le label de montée garde son tour exact (`board_round`), reconstruction depuis ce tour | `reconstruction_depuis_le_label_de_montee`, `croise.rs` `reconstruction_chronologique_sur_reseaux_denses` (300 graines) | Réussis | — |
| C14 | Corrigé | Confirmée : trajet proposé via `transfer_type` 3 | `gtfs.rs` (lecture, types 4-5 et règles par ligne ou course comptées et ignorées), `build.rs` (interdictions étendues aux arrêts de la gare, jamais recréées) | `correspondance_interdite_dans_une_gare`, `trajet_par_une_correspondance_interdite` | Réussis ; échoue sur l'ancien code | Règles par ligne ou course non appliquées (comptées dans `rapport.md`) |
| C15 | Corrigé | Confirmée (RAPTOR et constructeur) | `gtfs.rs`, `build.rs` (regroupement par motif et restrictions), `format.rs` `route_stop_flags`, `raptor.rs` `can_board` / `can_alight`, `engine.rs` | `montee_et_descente_interdites`, `restrictions_de_montee_et_descente` | Réussis ; échouent sur l'ancien code | `pickup_type` 2-3 (sur réservation) traités comme permis |
| C16 | Corrigé | Confirmée par lecture : les `trip_id` GTFS étaient perdus | Décision de ChatCarbo (18/12) : `gtfs.rs` garde le `trip_id` ; `build.rs` `assemble` garde les courses GTFS d'origine de chaque course fusionnée et leurs jours ; nouvelle table `trip_ids` de `network.sqlite` (comprise dans le `dataset_id`, contrôlée à la construction et à l'ouverture) ; `JourneyLeg` / `LegInfo` portent `trip_id` et `service_day` ; relais et app transmettent la référence SIRI (`j`) ; `LiveMatch` prend la course de même référence si elle est seule | `identite_gtfs_des_courses` (courses fusionnées de deux jours, doublon le même jour = aucune, table incohérente refusée, ancienne base acceptée), FFI `facade_bout_en_bout`, relais `référence de course`, `LiveMatchTest.referenceDeCourseExacte` | Réussis | **L'égalité entre `trip_id` GTFS et `DatedVehicleJourneyRef` SIRI n'est pas vérifiée sur les données IDFM** : sans égalité, le rapprochement prudent (C39) s'applique. Taille ajoutée au paquet non mesurée ici (voir `rapport.md` du workflow). Table optionnelle : pas de changement de format ; `ride_leg` ne porte pas d'identité |
| C17 | Corrigé (lecture) | Établie : `Engine::open` n'appelait que `from_bytes` | `format.rs` `from_bytes_checked` / `validate_indices` (offsets CSR, références, calendriers, jours 1-32, horaires, dépassements) ; utilisé par le moteur et le constructeur | `verification_complete`, `mutations_sans_panique`, `lit_le_format_1` | Réussis | Pas de fuzzing continu (mutations déterministes seulement) |
| C18 | Durci | Arithmétique non vérifiée sur tailles d'en-tête | `format.rs` `Cursor::take` (`checked_mul`, `checked_add`), `s+1`, `r+1` | `tailles_extremes` | Réussi | ARMv7 compilé, **pas exécuté** |
| C19 | Corrigé | Confirmée : 08:00:25 → 08:00:05 proposé | `build.rs` `times_in_minutes` : arrivées arrondies vers le haut, départs vers le bas | `arrondi_prudent_a_la_seconde` ; `pipeline` (départ 08:04) | Réussis ; échoue sur l'ancien code | Une correspondance réelle de moins d'une minute peut disparaître (choix prudent) |
| C20 | Corrigé | Confirmée : course du jour qui dépasse celle de la veille ignorée | `raptor.rs` : une course courante par jour de service | `courses_de_deux_jours_qui_se_depassent`, oracle croisé | Réussis ; échouent sur l'ancien code | — |
| C21 | Corrigé (documentation) | Comportement : pas de marche en chaîne ; commentaire trompeur | Commentaire de tête de `raptor.rs` corrigé, politique documentée | `pas_de_marche_en_chaine` | Réussi | Choix produit maintenu |
| C22 | Corrigé (documentation) | Commentaire contradictoire | Commentaire corrigé ; comportement conservé | `engine.rs` `gare_evitee_non_traversee` (R09) | Réussi | Une gare traversée sans arrêt n'est pas connue du GTFS |
| C23 | Corrigé | Confirmée : latitude illisible → 0.0 | `gtfs.rs` (NaN si invalide, reprise de la gare parente), `build.rs` (courses écartées, comptées) | `coordonnees_invalides` | Réussi ; échoue sur l'ancien code | — |
| C24 | Corrigé | Confirmée : `stop_id` en double accepté | `gtfs.rs` `load` : doublons et identifiants vides refusés ; `stop_sequence` en double écarte la course | `identifiants_en_double` | Réussi ; échoue sur l'ancien code | Le constructeur échoue sur un GTFS avec doublons (voulu) |
| C25 | Corrigé (lecture) | `parse_time` laxiste | `gtfs.rs` `parse_time` strict ; heure illisible = course écartée | `heure_illisible` | Réussi | — |
| C26 | Corrigé (lecture) | Services sans calendrier ignorés en silence | `gtfs.rs` : dates illisibles ou inversées refusées, services sans calendrier listés | `services_sans_calendrier` | Réussi | — |
| C27 | Partiel | Courses de `frequencies.txt` traitées comme horaires précis | Courses écartées et comptées dans `rapport.md` | `frequences_ecartees` | Réussi | **Contenu réel du GTFS IDFM non mesuré** (hôte refusé) |
| C28 | Partiel | Regroupement nom + 400 m non qualifié | Regroupements ambigus détectés et listés (`Stats.ambiguous_merges`) ; règle inchangée | `gares_homonymes` | Réussi | Règle de regroupement à qualifier sur données réelles |
| C29 | Corrigé | Interpolation linéaire seulement | `build.rs` : `shape_dist_traveled` utilisé quand valide | `interpolation_par_distance` | Réussi | — |
| C30 | Corrigé | Incohérences masquées par `max()` | `build.rs` : départ avant arrivée ramené et compté ; heures décroissantes = course écartée | `horaires_incoherents` | Réussi | — |
| C31 | Partiel | « RER A » de remplacement mal classé | `classify.rs` `is_rail_name` : préfixes « RER » et « LIGNE » retirés | `classify::tests::bus_de_remplacement` | Réussi | **Non vérifié sur le GTFS réel** |
| C32 | Corrigé | Absence de zones assimilée à « couvert » | Constructeur : `meta.navigo_zones` ; FFI `navigo_known` ; app : aucun badge (ni « couvert » ni « hors forfait ») si zones absentes | `forfait_inconnu_sans_zones` ; FFI `facade_bout_en_bout` | Réussis (Rust) | Partie Kotlin compilée, pas testée sur appareil ; grille tarifaire officielle non reprise |
| C33 | Corrigé | `INSERT OR IGNORE` sur les zones | `builder/src/network.rs` : `INSERT` (collision = erreur), `check` (intégrité, références) ; dossier temporaire | `zone_ambigue_ignoree`, `generation_commune` | Réussis | — |

**Affluence (P2) et A01.** `validations.rs` : lecture CSV (`;`, champs cités),
doublons (zone, date, exploitant, catégorie) retirés, valeurs invalides rejetées,
profils pondérés par exploitant, masque « connu », seuils recalculés après
regroupement. Tests `ponderation_par_exploitant` (1 300 et 8 700 entrées, cas de
l'audit) et `valeurs_invalides_et_doublons` : réussis. Risque : un seul profil
(hors vacances) utilisé toute l'année. `synth.rs` : 32 jours (`u32::MAX`) et
paramètres validés.

**Tests d'acceptation.** R01 `reconstruction_*` ; R02 `courses_de_deux_jours_qui_se_depassent` ;
R03 `arriver_a_comparaison_avec_un_oracle` ; R04 `trajet_par_une_correspondance_interdite` ;
R05 `montee_et_descente_interdites` ; R06 `arrondi_prudent_a_la_seconde` ; R07
`pas_de_marche_en_chaine` ; R08 `arret_repete_dans_une_boucle` ; R09
`gare_evitee_non_traversee` ; D01 `tailles_extremes`, `mutations_sans_panique` ;
D02 `generations_melangees_refusees` ; D03 `calendrier_de_32_jours` ; G01
`heure_illisible`, `coordonnees_invalides`, `identifiants_en_double` ; G02
`LiveMatchTest`, `identite_gtfs_des_courses` (aucun rapprochement arbitraire ; `trip_id` conservés, voir C16) ; A01 `ponderation_par_exploitant`. Tous réussis.

### Audit 3 : FFI, Android, relais (C34-C43)

| ID | Statut | Anomalie | Correction | Test | Résultat | Risque résiduel |
|---|---|---|---|---|---|---|
| C34 | Corrigé (lecture) | Établie : décompression sans plafond, temporaire fixe `dst.tmp`, rien d'effacé sur erreur | `ffi/src/lib.rs` `decompress` : flux borné (plafond local 1 Gio), temporaire unique effacé sur toute erreur, `sync_all`, taille et SHA-256 vérifiés avant renommage ; `decompress_zstd_checked` ; `DataUpdater.kt` (téléchargement borné), `CarboData.kt` | `decompression_verifiee` (flux tronqué, taille ±1, mauvaise empreinte, plafond, 4 appels simultanés, ancien fichier intact) | Réussi | Les deux fichiers sont toujours activés par deux renommages ; la cohérence est garantie à l'ouverture (C05) et par le retour au paquet de l'APK. Disque plein non simulé |
| C35 | Corrigé | Voir C09 | Validation centralisée dans le cœur ; `nearby` borné à 200 gares ; `departures` refuse gare inconnue et paramètres hors bornes ; `crowd_level` invalide = 0 (inconnu) | `parametres_invalides`, `facade_bout_en_bout` | Réussis | `nearby` invalide rend une liste vide (pas d'erreur), pour ne pas changer le contrat Kotlin |
| C36 | Corrigé | Voir C10 | `DepartureInfo.dataset_id` transmis aller-retour ; `CarboGo.dataset_id()` | `depart_d_une_autre_generation_refuse`, `facade_bout_en_bout` | Réussis | `LegInfo` ne porte toujours pas la course (pas utilisé par l'app) |
| C37 | Non modifié | Confirmée par lecture : `ride_leg` n'est pas enrichi, mais **Kotlin n'appelle ni `ride_leg` ni `trip_stops`** | Aucune (fonction inutilisée) | — | — | À reprendre si la composition manuelle est branchée |
| C38 | Corrigé (durci) | Non observée en fonctionnement (producteurs alignés) | `plan_infos` : longueurs contrôlées, erreur explicite ; conversions flottantes bornées (`to_u32`, `to_i32`) | `conversions_bornees`, `facade_bout_en_bout` | Réussis | — |
| C39 | Corrigé | Confirmée : l'ancienne règle (ligne + heure à 90 s) attribue un train de sens inverse et choisit au hasard entre deux trains équidistants | `LiveMatch.kt` (nouveau) : ligne, heure à 90 s, destination compatible avec le terminus, doublons fusionnés, ambiguïté = aucun passage ; utilisé par `PlannerViewModel.liveVisit` et `ui/Live.kt` `legLive` | `LiveMatchTest` (5 tests) ; relais `prochains passages : cas limites` | Réussis | Pas d'identifiant de course commun GTFS / PRIM (C16) : rapprochement prudent, pas exact. Destinations comparées par mots : un nom très différent côté PRIM peut faire perdre un rapprochement juste (on n'affiche alors rien plutôt qu'un faux retard) |
| C40 | Corrigé | Confirmée : fin de période vide ou au mauvais format → perturbation en cours retirée | `relay/src/prim.js` `periodStamp`, `reduceDisruptions` ; `Realtime.kt` `PrimParse.periodStamp`, `bulkDisruptions` (même règle) | `info trafic : bornes et dates` (bornes exactes, périodes multiples, future, vide, illisible, changements d'heure) | Réussi ; échoue sur l'ancien code | Heure ambiguë du passage à l'heure d'hiver (02:00-03:00) : inhérente au format PRIM en heure locale |
| C41 | Corrigé (lecture) | Établie : favoris (`carbogo.xml`), paquets, carte et info trafic partaient dans les sauvegardes, alors que `Prefs` annonce « Rien ne quitte le téléphone » | `backup_rules.xml`, `data_extraction_rules.xml` : favoris hors sauvegarde cloud (gardés pour le transfert direct sous Android 12+), fichiers recréables exclus ; export manuel inchangé | Aucun test automatique possible ici | XML vérifié (bien formé) | **Non vérifié sur appareil** ; sous Android 11 et avant, les favoris ne suivent plus un transfert (l'export manuel reste) |
| C42 | Non modifié | Non confirmée : `GuideService` prend le wake lock avec délai de 3 h, le libère dans `onDestroy`, `START_NOT_STICKY` | Aucune | — | — | Consommation non mesurée sur appareil |
| C43 | Corrigé (lecture) | Établie : `plan()` lançait une coroutine sans annuler la précédente ; un ancien résultat pouvait écraser le nouveau | `PlannerViewModel.kt` `plan` : `planJob` annulé à chaque recherche (le retour de `withContext` d'un travail annulé lève `CancellationException`) | Compilé ; pas de test automatique (comportement de coroutines dans l'app) | — | L'appel natif en cours n'est pas interrompu (il finit en arrière-plan, résultat ignoré) |

## Ce qui reste à faire avant publication

1. Lancer l'app sur un téléphone avec un vrai paquet : installation du paquet v2,
   mise à jour depuis `donnees-v2`, temps réel, sauvegarde réelle (C41). La
   compilation et les tests unitaires passent déjà.
2. Construire un paquet sur le GTFS IDFM réel : relire `rapport.md` (section
   « Contrôles du GTFS » : fréquences, services sans calendrier, regroupements
   ambigus, règles de correspondance ignorées) pour C27, C28, C31.
3. Refaire les mesures de temps (« Arriver à » a changé) avec le workflow **Mesures**.
4. Vérifier sur des réponses PRIM réelles si `DatedVehicleJourneyRef` reprend le
   `trip_id` GTFS (C16) ; sinon, établir la correspondance avant de s'y fier.
5. Mesurer la taille ajoutée par la table `trip_ids` (rapport du workflow Données).
