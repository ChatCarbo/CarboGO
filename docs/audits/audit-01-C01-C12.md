# CarboGO : audit statique et corrections proposées

## Périmètre
Revue de README.md, engine.rs, network.rs, crowd.rs, lib.rs et co2.rs. Aucun build ni test exécuté. Les modules RAPTOR, builder, UniFFI et Android restent à examiner. Les corrections ci-dessous sont des propositions, non des modifications appliquées. Les fonctions sont utilisées comme repères stables.

## P1 — Corrections prioritaires

### 1. network.rs — nearby : couverture spatiale incomplète
Le rayon de grille utilise 111 km/degré pour les deux axes. À 49° de latitude, une cellule longitudinale est nettement plus étroite. Des gares peuvent manquer, surtout en mode vélo. Valider les coordonnées et un rayon fini positif, puis remplacer le calcul de reach et les boucles par :
```rust
let reach_lat = (radius_m / 111_000.0 / CELL_DEG).ceil() as i32 + 1;
let reach_lon = (radius_m / (111_000.0 * lat.to_radians().cos()) / CELL_DEG).ceil() as i32 + 1;
let (cy, cx) = cell(lat, lon);
for dy in -reach_lat..=reach_lat {
    for dx in -reach_lon..=reach_lon {
        // Conserver le corps existant et le filtrage distance_m.
    }
}
```
Ce calcul est adapté à la zone francilienne ; borner le domaine et le rayon avant conversion. Test : comparer les résultats à un balayage exhaustif des gares pour des rayons de 400 m, 1 km et 5 km, dans toutes les directions, avant troncature.

### 2. engine.rs — suggest_arrive_by : faux négatifs
Le sondage à deadline - 120 retourne immédiatement une liste vide si aucune course n'existe à cette heure. La fenêtre de 40 minutes et la durée minimale observée ne garantissent pas le départ le plus tardif. Le saturating_sub empêche également de chercher un départ la veille pour une arrivée juste après minuit.
Correction durable : implémenter RAPTOR inverse (horaires d'arrivée, correspondances inversées, jours de service adjacents), maximiser l'heure de départ sous contrainte arrive <= deadline. Ne pas prétendre qu'une simple extension de fenêtre est exacte. En attendant, supprimer l'abandon sur sondage vide et explorer des fenêtres supplémentaires avec une borne documentée ; qualifier ce mode d'heuristique.
Tests : premier train, ligne horaire, trajet nocturne, arrivée à 00:15, comparaison à un oracle exhaustif sur petit réseau.

### 3. engine.rs — departures / trip_stops / ride_leg : passage au lendemain
La boucle ne visite que day-1 et day. Ajouter day+1 lorsque disponible et convertir tous les horaires dans le repère de la requête. Ne pas simplement ajouter +1 à la boucle : les consommateurs actuels ne traitent que le décalage négatif.
```rust
fn query_minutes(raw: u32, day_offset: i8) -> Option<u32> {
    u32::try_from(i64::from(raw) + i64::from(day_offset) * 1440).ok()
}
```
Utiliser cette conversion pour filtrer les départs et construire les étapes, avec gestion explicite des erreurs. Vérifier aussi le contrat day_offset dans RAPTOR et UniFFI, ainsi que le classement avant limitation per_direction. Test : départ à 23:50, course du lendemain à 00:15 (1455 minutes), course de la veille à 25:00 (60 minutes).

### 4. engine.rs — identité des itinéraires et des courses
plan dédoublonne sur (depart, arrive, transfers), puis élimine les égalités via dominance. suggest et suggest_arrive_by utilisent essentiellement les suites de lignes. Des branches, gares de montée et missions différentes peuvent disparaître. Définir deux signatures : identité exacte (route, trip, day_offset, board_pos, alight_pos et accès/sortie), diversité commerciale (ligne, montée, descente, terminus). Conserver une politique explicite de limitation par signature commerciale. Ne pas confondre égalité de coût et identité du trajet ; si une dominance stricte est souhaitée, exiger au moins une inégalité stricte. Le RAPTOR interne peut néanmoins avoir déjà éliminé des alternatives : à vérifier.
Autre point : JourneyLeg ne conserve pas route/trip/day_offset dans le code fourni. Préserver une identité de course stable pour le temps réel, idéalement trip_id GTFS et date de service ou correspondance PRIM validée ; les indices du paquet seuls ne survivent pas à une mise à jour.
Test : deux trajets de mêmes horaires et nombre de changements mais lignes ou branches différentes.

### 5. engine.rs / network.rs — cohérence des paquets
Engine::open vérifie les bornes des indices stop_station mais pas l'identité de génération des deux fichiers. Ajouter dataset_id commun dans le manifeste, SQLite et le header binaire ; vérifier égalité, format, indices et empreintes avant activation. Publier et activer la paire atomiquement, conserver l'ancienne génération tant qu'un moteur mmap l'utilise. Le README annonce déjà SHA-256 et publication du manifeste en dernier ; vérifier l'implémentation Android avant de modifier. Une empreinte n'est pas une signature d'authenticité.
Tests : paire de générations différentes avec même nombre de gares, fichier tronqué, mise à jour interrompue.

## P2 — Robustesse et précision

### 6. crowd.rs — leg_crowd : panic potentiel
at(0) accède à times[0] sans contrôle. Remplacer la garde par :
```rust
if leg.kind != LegKind::Ride || leg.stations.is_empty()
    || leg.stations.len() != leg.times.len() {
    return None;
}
```
Tester un segment vide, des vecteurs désalignés et un segment valide. L'affluence observée reste une estimation des entrées en gare, non de l'occupation des trains.

### 7. network.rs — erreurs SQLite masquées et indices
Les unwrap_or_default masquent aussi les erreurs de lecture et de schéma. Tester explicitement l'existence des tables optionnelles via sqlite_schema ; si présentes, propager les erreurs avec ?. Vérifier que chaque line.idx et station.idx correspond à sa position dans le vecteur, que les coordonnées sont finies et que les références sont valides. Pour crowd, exiger 24 caractères ASCII compris entre 0 et 4, plutôt que saturer les caractères invalides. Vérifier les collisions de area_number avant insertion : ne pas fusionner des espaces d'identifiants sans preuve d'équivalence.
Tests : ancien schéma valide, table présente mais corrompue, indices non contigus, identifiants ambigus.

### 8. engine.rs — suggest_sober : contrainte de marche
Le total soft ne compte que Access et Egress, pas Leg::Walk. Si les 30 minutes annoncées incluent les correspondances, ajouter Leg::Walk { minutes, .. } au match ; si les changements de quai doivent être exclus, distinguer les stations avant addition. Clarifier si les deux minutes de stationnement font partie du plafond. Le commentaire du code limite actuellement la contrainte aux extrémités : arbitrage fonctionnel nécessaire.
Autre limite : filtrer après RAPTOR peut éliminer un trajet dominant dépassant le plafond alors qu'un autre trajet admissible existe. Pour garantir la contrainte, intégrer le temps de mobilité douce au routage multicritère.

### 9. lib.rs / engine.rs — coordonnées et durées
walk_minutes accepte une vitesse nulle, négative ou non finie ; les conversions flottant-entier peuvent masquer une entrée invalide. Valider PlanOptions à l'entrée (vitesse strictement positive et finie, rayon borné, coordonnées valides, transferts et départs bornés). Dans distance_m, utiliser h.clamp(0.0, 1.0).sqrt().asin() après validation des coordonnées afin de limiter les erreurs d'arrondi. Définir explicitement si une distance nulle doit coûter une minute. Tester NaN, infini, zéro, coordonnées identiques et extrêmes. Dans Place::Stations, max_walk_m n'est pas appliqué : confirmer que le choix manuel doit outrepasser le rayon.

### 10. engine.rs — ride_leg : validation de position
check_trip vérifie to_pos ; la condition to_pos > dep.pos assure alors la borne de dep.pos. Pas de panic évident sur ce seul point. En revanche, Departure peut être incohérent avec from_station, line ou depart, ou provenir d'un ancien paquet. Valider l'identité de génération et les champs dérivés, ou reconstruire les champs depuis le paquet. Ne pas accepter silencieusement une course périmée.

### 11. co2.rs / engine.rs — précision du bilan carbone
Les distances sont des segments entre gares et la voiture utilise un détour fixe de 1,3. Utiliser les tracés GTFS propres à chaque mission lorsqu'ils sont disponibles, pas un tracé arbitraire de ligne. Preserver la méthode actuelle comme repli documenté. Enregistrer la version des facteurs avec les bilans ; préciser que les économies sont relatives à un scénario voiture, non des émissions réellement évitées mesurées. Refuser fart_litre <= 0 si utilisé comme diviseur. Vérifier les unités et les facteurs ADEME avant diffusion. Tests existants à conserver (10 km directs : 1846 g voiture, 1720 g économisés après arrondi pour 13 km RER).

### 12. crowd.rs — conseil de placement
Le vecteur reliant les deux dernières gares est une approximation de l'orientation du quai ; les positions moyennes par ligne ne distinguent pas forcément les sens. Un quai manquant entraîne un repli sur le centre de gare. Préférer aucun conseil si géométrie de quai insuffisante, puis améliorer avec tangente du tracé de la mission et données directionnelles. Ne pas présenter le conseil comme une localisation certaine des escaliers. Valider sur place tête/milieu/queue dans plusieurs gares, y compris voies courbes.

## P3 — Performance et maintenance
- engine.rs : mesurer le coût de Timetable::from_bytes à chaque appel avant d'envisager une structure de métadonnées validées réutilisables. Éviter toute structure auto-référentielle unsafe improvisée.
- suggest : MAX_DISTINCT limite la génération, pas nécessairement la taille finale ; expliciter le nombre maximal affiché si nécessaire. La fenêtre de 20 minutes ne filtre que les départs successifs, pas toutes les alternatives : vérifier son sens fonctionnel.
- Ordre sans bus en premier dans suggest : peut masquer un bus plus rapide si Kotlin ne reclasse pas selon le mode Rapide. Vérifier la couche Android ; ne pas modifier sans ce contrôle.
- Range RAPTOR et RAPTOR inverse avant parallélisation Rayon. Mesurer les allocations et la consommation énergétique sur ARM64 ; aucun gain garanti sans benchmark.
- README annonce FTS5, mais Network::search parcourt les noms en mémoire. Mesurer avant changement ; corriger la documentation si nécessaire. Normaliser œ en oe et envisager Unicode NFD pour les accents combinés.
- Ajouter cargo clippy --workspace --all-targets, cargo test --workspace, fuzzing du lecteur binaire et tests d'intégration sur paquets réels en CI.

## Qualification avant publication
| ID | Essai | Attendu |
|---|---|---|
| GEO-01 | Grille vs balayage exhaustif | Mêmes gares avant limitation |
| TIME-01 | Départs veille/jour/lendemain | Horaires et dates cohérents |
| TIME-02 | Arriver à, oracle exhaustif | Départ optimal, arrivée à temps |
| ROUT-01 | Alternatives de coût égal | Diversité préservée selon politique |
| ROUT-02 | Évitements lignes/modes/gares | Aucun passage interdit |
| DATA-01 | Générations incompatibles | Rejet explicite |
| DATA-02 | Mise à jour interrompue | Ancien paquet opérationnel |
| ROB-01 | Entrées invalides et crowd désaligné | Pas de panic |
| CO2-01 | Cas de référence et facteurs invalides | Calcul conforme, valeurs invalides rejetées |
| PERF-01 | Smartphone ARM64, trajets simples/complexes | Mesurer P50/P95, RAM, démarrage à froid |
| RT-01 | Deux missions proches sur même ligne | Appariement exact ou état inconnu |

## Bilan
Le cœur Rust présente une séparation claire réseau/routage/CO₂/affluence, un stockage compact et des choix cohérents. La priorité est la correction temporelle et l'identité des trajets, puis la qualification. Les performances README (RAPTOR P50 14,8 ms, P95 23,5 ms sur runner GitHub) ne sont pas des mesures mobiles. Aucune refonte globale recommandée.

## Sources internes à la revue
README.md ; engine.rs (Engine et fonctions de routage) ; network.rs (Network, nearby, search) ; crowd.rs (leg_crowd, placement) ; lib.rs (distance_m, walk_minutes) ; co2.rs (Co2Factors, saved_g, tests). Toute correction doit être compilée et testée dans le dépôt complet avant fusion.
