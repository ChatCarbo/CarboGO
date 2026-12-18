# Mission Claude Code : fiabilisation de CarboGO — RAPTOR et GTFS

## Objectif et règles impératives
Agis comme un mainteneur senior Rust spécialisé en routage de transports collectifs. Examine le dépôt actuel avant toute modification : l'audit repose sur les fichiers transmis le 18 décembre 2026, sans compilation ni exécution. Les constats statiques doivent être reproduits par des tests ; les hypothèses doivent être vérifiées avant correction. Ne refonds pas l'architecture, ne modifie pas l'interface graphique sauf adaptation indispensable d'un contrat de données, ne supprime aucune fonctionnalité. Préserve le fonctionnement hors ligne, l'absence de services Google et de pistage, le stockage compact et la licence existante. N'ajoute pas de dépendance sans justification. Travaille par lots cohérents avec tests de non-régression. Les chemins ci-dessous désignent les modules du workspace, à confirmer dans le dépôt.

## P1 — Exactitude et intégrité avant optimisation

### C13 — RAPTOR : reconstruction des prédécesseurs
Fichier `carbogo-raptor/src/raptor.rs`, `route`, `reconstruct`, `RideLabel`.
`prev_best` agrège les tours précédents, tandis que la reconstruction descend d'un tour et choisit `tau`. Risque : sélectionner un label différent de celui utilisé lors de la montée, notamment si une arrivée plus tardive par véhicule existe au tour précédent alors qu'une marche antérieure est meilleure. Reproduire ce cas avant modification. Si confirmé, conserver dans chaque label de montée l'identité exacte du prédécesseur (arrêt, tour, type ride/walk), et suivre cette chaîne lors de la reconstruction. Ne pas remplacer un état de provenance par une simple heure. Vérifier que chaque trajet reconstruit respecte départ demandé, chronologie, temps de transfert, nombre de véhicules et arrivée annoncée. Ajouter un oracle exhaustif indépendant sur petits réseaux ; comparer les fronts de Pareto et valider les étapes, pas seulement les heures finales.

### C14 — Correspondances interdites réintroduites
Fichiers `carbogo-builder/src/gtfs.rs` et `build.rs`, `GtfsTransfer`, `assemble`.
Le lecteur ignore transfer_type=3, puis assemble recrée les liens manquants entre arrêts d'une même gare. Conserver les interdictions et leur direction ; ne jamais les recréer par la génération automatique. Examiner aussi les transferts au niveau station, les règles spécifiques à une ligne/course et les temps minimaux. Une règle explicite ne doit pas être remplacée par un minimum arbitraire. Tester A→B interdit et B→A autorisé, arrêts d'une même gare, règles concurrentes et correspondances au même arrêt. Si certaines règles GTFS sont hors périmètre IDFM, les détecter et les documenter plutôt que les ignorer silencieusement.

### C15 — Montée et descente interdites
`gtfs.rs`, `build.rs`, `format.rs`, `raptor.rs`, cœur `engine.rs`.
Lire pickup_type/drop_off_type, conserver les attributs par course et position, empêcher la montée ou la descente non autorisée dans RAPTOR et les départs/compositions manuels. Les arrêts interdits à la montée peuvent rester traversables. Ne pas fusionner des courses dont les restrictions diffèrent. Si les attributs varient entre courses, garantir que le balayage RAPTOR reste exact (partitionnement des motifs ou stratégie équivalente). Traiter explicitement les services sur réservation selon leur sémantique, sans les assimiler automatiquement à des services ordinaires. Tests : pickup=1, drop_off=1, restrictions différentes à horaires égaux, terminus, composition manuelle.

### C16 — Traçabilité exacte des courses
`gtfs.rs` conserve les trip_id seulement dans une table locale de lecture ; `build.rs` fusionne les calendriers des courses de même motif et horaires ; `JourneyLeg` ne conserve pas l'identité interne complète.
Conserver trip_id, route_id, service_id, stop_id, stop_sequence et date de service, ainsi qu'un dataset_id. Si la fusion reste utile, conserver un mapping des identifiants sources par jour et toutes les occurrences ambiguës ; ne jamais choisir arbitrairement une course. Vérifier le contrat réel des identifiants PRIM/SIRI dans le code Android/relais. Ne pas supposer que trip_id GTFS est directement identique au JourneyRef PRIM. En cas d'appariement non démontré, signaler un état inconnu. Transmettre les identifiants utiles via UniFFI sans casser les favoris. Tests : deux courses identiques avec calendriers distincts/chevauchants, deux missions proches, mise à jour entre sélection et guidage.

### C17 — Validation du paquet binaire
`carbogo-raptor/src/format.rs`, `Timetable::validate`, `validate_indices` ; `Engine::open`.
Les contrôles actuels portent surtout sur les derniers offsets et quelques références. Vérifier tous les tableaux CSR avant soustraction ou découpage : premier offset=0, monotonie, dernier offset=taille exacte. Vérifier route/pos des StopRoute et leur correspondance avec l'arrêt indexé, références de transfert, calendriers, modes, tailles par route, nombre de jours 1..=32, start_day et bornes temporelles, horaires croissants et invariant de non-dépassement. Vérifier les références de station et ligne côté SQLite. Effectuer la validation complète une fois par génération lors de l'ouverture/activation, conserver une vue sûre sans revalidation linéaire à chaque requête. Ne pas introduire de structure auto-référentielle unsafe non justifiée.

```rust
fn valid_offsets(offsets: &[u32], expected_len: usize) -> bool {
    offsets.first() == Some(&0)
        && offsets.windows(2).all(|w| w[0] <= w[1])
        && offsets.last().is_some_and(|&v| v as usize == expected_len)
}
```
Tests : offsets [0, 5, 2], première valeur non nulle, StopRoute hors borne ou incohérent, calendrier invalide, jours 0/33, horaires décroissants, fichier tronqué. Fuzzing du lecteur et de ses accesseurs après validation. Aucun panic pour données invalides.

### C18 — Arithmétique sûre, notamment ARMv7
`format.rs`, `Cursor::take`, `from_bytes`, `validate_indices`.
Remplacer les multiplications et additions de tailles issues de l'en-tête par checked_mul/checked_add ; vérifier également s+1, r+1, produits horaires et conversions usize/u32. Exemple :
```rust
let bytes = n.checked_mul(size_of::<T>()).ok_or(FormatError::Truncated)?;
let padded = bytes.checked_add(3).ok_or(FormatError::Truncated)? & !3;
```
Utiliser des limites raisonnables avant allocation. Contrôler la sérialisation des tailles, la convention little-endian et les valeurs réservées. Tester les en-têtes aux tailles maximales et la cible 32 bits si disponible. Ne pas annoncer un test ARMv7 exécuté si seul ARM64 est disponible.

### C19 — Précision temporelle GTFS
`build.rs`, `times_in_minutes` ; propagation dans toutes les couches.
Arrondir à la minute la plus proche peut transformer une correspondance impossible en correspondance possible : arrivée 08:00:25, départ 08:00:05, tous deux deviennent 08:00. Privilégier les secondes u32 pour la logique interne, après mesure de taille/RAM ; un format u16 à pas de 2 secondes reste une approximation (plafond 36 h 24 min 30 s) et nécessite politique conservatrice et validation de plage. Ne pas réintroduire un départ tardif artificiel en forçant les heures arrondies par max(). Garder l'affichage en minutes si souhaité. Auditer toutes les constantes 1440, durées de marche, horizons, calendriers, FFI et Kotlin lors du changement d'unité. Tests à une seconde près, correspondances juste possibles/impossibles, horaires >24 h et changement de jour.

### C20 — Chevauchement des jours de service
`raptor.rs`, earliest_trip et balayage ; `engine.rs`, departures, trip_stops, ride_leg.
Le builder garantit le non-dépassement dans un motif sur un jour, pas nécessairement entre courses de jours différents après projection. Exemple : course veille 24:10→25:00 et course du jour 00:20→00:30 sur même motif ; choisir la première uniquement par départ perd l'arrivée optimale. Vérifier ce scénario, puis partitionner les états par jour ou utiliser une stratégie exacte équivalente. Ajouter le lendemain dans l'horizon de recherche lorsque les données le permettent, avec décalage signé cohérent. Examiner également le premier jour du paquet qui ne contient pas la veille : prévoir un jour de service tampon avec métadonnées de couverture distinctes. Tester 23:50→00:15, veille à 25:00, chevauchement, premier/dernier jour du paquet. Mettre à jour les tests existants dont la sémantique change.

### C21 — Correspondances à pied en chaîne
`raptor.rs`, relax_transfers. Actuellement relaxation depuis un instantané des arrêts atteints en véhicule/origine ; aucune fermeture générale du graphe de marche. Tester A→B=3 min, B→C=4 min, aucun A→C direct, puis montée à C. Si le produit doit autoriser cette chaîne, implémenter Dijkstra borné ou fermeture transitive conforme aux restrictions et au budget de marche. Éviter les raccourcis qui réintroduisent une gare interdite. Préserver la provenance de chaque étape. Si les chaînes sont volontairement interdites, documenter cette politique et vérifier que les données fournissent les liens nécessaires.

### C22 — Évitement des gares
Le code coupe current lorsqu'il rencontre un arrêt évité : conserver ce comportement, corriger le commentaire de tête contradictoire. Distinguer gare desservie et gare physiquement traversée sans arrêt ; la seconde n'est pas garantie par les motifs GTFS. Ne pas promettre un évitement physique sans données suffisantes. Vérifier aussi les exclusions en mode manuel si le produit les applique.

## P2 — Fiabilité du builder et données

| ID | Fichier / fonction | Correction attendue et test |
|---|---|---|
| C23 | gtfs.rs / load | Distinguer coordonnées absentes, invalides et valides ; contrôler finitude/plages, rejeter ou mettre en quarantaine les arrêts nécessaires au routage plutôt que les placer à (0,0). Tester NaN, texte et valeur hors plage. |
| C24 | gtfs.rs / load | Détecter doublons route_id, stop_id, trip_id et stop_sequence au sein d'une course, références inconnues, identifiants vides ; produire diagnostics avec fichier/ligne. Ne pas écraser silencieusement les mappings. |
| C25 | gtfs.rs / parse_time | Exiger champs valides, minutes/secondes <60, aucune composante excédentaire, arithmétique vérifiée, conserver heures >=24. Distinguer heure absente et malformée. |
| C26 | gtfs.rs / Service | Identifier services sans calendrier ni exceptions, dates invalides et conflits ; ne pas perdre silencieusement les courses. Conserver calendar_dates-only valide. |
| C27 | gtfs.rs / frequencies | Mesurer le contenu réel du GTFS IDFM. Si lignes de fréquences présentes, gérer exact_times et services non cadencés exactement selon leur sémantique, ou bloquer/indiquer la couverture partielle. Ne pas inventer des départs précis. |
| C28 | build.rs / regroupement | Prioriser parent_station et identifiants stables ; qualifier la règle nom+400 m, détecter regroupements ambigus et dépendance à l'ordre d'entrée. Tester homonymes et gares multimodales. |
| C29 | build.rs / interpolation | Préférer shape_dist_traveled valide pour les heures intermédiaires manquantes ; repli documenté. Tester segments de longueurs différentes. |
| C30 | build.rs / times_in_minutes | Détecter incohérences avant correction ; compter/rejeter les courses invalides selon une politique documentée, ne pas les masquer par max(). |
| C31 | classify.rs / mode_of | Vérifier les classifications à partir du GTFS IDFM réel ; conserver les identifiants et expliciter les cas ambigus, notamment bus de remplacement RER préfixé. |
| C32 | build.rs / Navigo | Remplacer la certitude par Covered/NotCovered/Unknown lorsque les données ne permettent pas de conclure. Ne pas assimiler absence de zones à couverture certaine ; utiliser des exceptions par ID stable et des règles tarifaires vérifiées. |
| C33 | builder/network.rs / write | Remplacer INSERT OR IGNORE non justifié par contrôle explicite des collisions ; valider intégrité SQLite et références avant publication. Générer dans un dossier temporaire, activer après succès. |

## P2 — Affluence et tests synthétiques
`validations.rs`, `compute`, `levels_of`, `Rows`, `network.rs/crowd_by_station` :
- Pondérer les profils horaires de chaque exploitant/période par les volumes correspondants lorsque les clés sont compatibles. Exemple synthétique : 9000 entrées à 10 % et 1000 à 40 % donnent 1300 entrées, pas 2500. Ne pas inventer de pondération si les données ne permettent pas de l'établir.
- Distinguer vacances scolaires et hors vacances, ou annoncer explicitement un profil hors vacances utilisé toute l'année. Distinguer zéro réel et inconnu avec un masque de disponibilité ; rejeter NaN, infinis, négatifs, pourcentages invalides. Détecter doublons de fichiers/périodes sans éliminer les catégories de titres légitimes.
- Utiliser le crate csv déjà employé par le builder avec séparateur ; et champs cités correctement. Uniformiser la normalisation des identifiants ZDC et vérifier les collisions.
- Calculer les seuils après regroupement si la population de référence est celle des gares affichées ; documenter la convention. Ne jamais présenter les entrées en gare comme occupation des rames.
- `synth.rs` : corriger `(1 << p.days) - 1` pour 32 jours (u32::MAX), valider les paramètres (bornes range, stops>0 si corridors non vides, longueurs, débordements u16). Générer des cas de nuit, boucles, calendriers partiels, correspondances dirigées et interdictions. Conserver seeds déterministes.

## Contrat commun de données et déploiement
Coordonner `DATA_FORMAT`, `format::VERSION`, lecteur Rust, builder, UniFFI, `CarboData.FORMAT`, scripts CI et manifestes. Si incompatible, créer une nouvelle génération de format (p. ex. donnees-v2 si v1 toujours actuelle), sans écraser la release consommée par les anciens APK. Ajouter dataset_id commun au binaire, SQLite et manifeste ; la date+durée seule ne distingue pas deux reconstructions. Vérifier SHA-256, taille, références et génération avant activation atomique ; conserver le paquet précédent si échec. Vérifier la fenêtre générée avec l'heure Europe/Paris et les cas de changement d'heure. Empreinte de fichier ≠ signature d'origine. Ne pas lancer de publication GitHub ni signature sans instruction explicite.

## Tests d'acceptation obligatoires
| ID | Cas | Résultat attendu |
|---|---|---|
| R01 | Prédécesseur meilleur d'un tour antérieur | Reconstruction chronologique exacte |
| R02 | Deux courses de jours différents se dépassent | Meilleure arrivée trouvée |
| R03 | Premier train, arrivée à heure imposée | Pas de faux négatif |
| R04 | Transfert interdit dans une gare | Aucun trajet via ce transfert |
| R05 | Montée/descente interdite | Restriction respectée |
| R06 | Transfert à une seconde près | Pas de correspondance impossible |
| R07 | Marche A→B→C | Politique documentée respectée |
| R08 | Arrêt répété dans une boucle | Positions et étapes exactes |
| R09 | Gare évitée desservie | Pas de traversée dans le motif |
| D01 | Paquet malformé et tailles extrêmes | Erreur explicite, aucun panic |
| D02 | Générations incompatibles | Rejet, ancien paquet conservé |
| D03 | Calendrier 32 jours | Jour 31 correctement représenté |
| G01 | Heure/ID/coordonnée invalide | Diagnostic exploitable |
| G02 | Courses fusionnées et PRIM ambigu | Identité préservée, pas de rapprochement arbitraire |
| A01 | Profils de volumes différents | Résultat pondéré conforme |

## Ordre d'exécution pour Claude
1. Lire le workspace et les tests ; établir pour C13–C33 le statut confirmé, hypothèse, déjà corrigé ou non applicable, avec preuve fichier:ligne.
2. Capturer les tests et benchmarks de référence avant changement.
3. Sécuriser lecteur binaire et builder ; corriger la reconstruction, les restrictions et les cas temporels par lots cohérents.
4. Traiter ensemble les changements de format, identité et précision temporelle, avec migration/versionnement.
5. Traiter P2, puis reprendre les anomalies C01–C12 du premier audit si le document correspondant est disponible (notamment nearby, Arriver à, dédoublonnage, cohérence des paquets). Ne pas les considérer déjà corrigées.
6. Exécuter `cargo fmt --all -- --check`, `cargo test --workspace`, `cargo clippy --workspace --all-targets -- -D warnings` et les tests ciblés ; compiler Android avec `gradlew assembleDebug` (ou `gradlew.bat` sous Windows). Signaler toute commande impossible et sa cause.
7. Comparer les résultats aux oracles et mesurer P50/P95, RAM et tailles avant/après sur environnement identique ; distinguer runner PC et téléphone. Ne lancer Range RAPTOR/Rayon qu'après validation de l'exactitude. RAPTOR inverse est prioritaire pour Arriver à, mais doit être validé comme algorithme à part entière.
8. Livrer un rapport `AUDIT_CORRECTIONS_RESULTATS.md` contenant pour chaque ID : diagnostic, preuve, fichiers modifiés, test ajouté, résultat réel, éventuels risques restants et migration. Ne pas déclarer une anomalie corrigée sans test exécuté ou mention explicite de la limite. Ne pas modifier les parties hors périmètre.

## Sources de l'audit
Fichiers transmis : carbogo-raptor (format.rs, raptor.rs, synth.rs) ; carbogo-builder (lib.rs, build.rs, classify.rs, gtfs.rs, main.rs, network.rs, report.rs, validations.rs). Contexte précédent : README.md et carbogo-core (engine.rs, network.rs, crowd.rs, co2.rs, lib.rs). Audit statique uniquement ; ce document est une consigne de travail, pas une preuve de qualification.
