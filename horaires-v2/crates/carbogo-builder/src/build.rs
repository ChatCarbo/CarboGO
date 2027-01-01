//! Transformation du GTFS en modèle CarboGo : lignes, gares regroupées,
//! paquet horaires unique (tous les modes, tous les bus).

use crate::classify::{
    SourceKind, is_forced_out_of_navigo, is_navigo_zone, is_rail_name, mode_of, sncf_product,
    trip_mode,
};
use crate::exits::{Exit, exits_of};
use crate::gtfs::{Gtfs, Route, StopTime};
use carbogo_raptor::format::{MAX_DAYS, NO_DROP_OFF, NO_PICKUP, StopRoute, Transfer};
use carbogo_raptor::{Mode, TimetableData};
use chrono::NaiveDate;
use std::collections::{BTreeMap, HashMap, HashSet};

/// Vitesse de marche pour les correspondances : 4,5 km/h.
pub const WALK_M_PER_MIN: f64 = 75.0;
/// Facteur appliqué à la distance à vol d'oiseau pour estimer la marche réelle.
pub const DETOUR: f64 = 1.3;
/// Deux zones d'arrêt de même nom à moins de cette distance forment une seule gare.
pub const MERGE_RADIUS_M: f64 = 400.0;

#[derive(Debug, Clone)]
pub struct Line {
    pub gtfs_route: u32,
    pub line_id: String,
    pub short_name: String,
    pub long_name: String,
    pub mode: Mode,
    pub color: u32,
    pub text_color: u32,
    /// Bus de remplacement d'un train (nommé comme une ligne de RER ou de Transilien).
    pub replacement: bool,
    pub agency: String,
    /// Réseau affiché hors Île-de-France (« Rémi », « TER ») ; vide sinon.
    pub network: String,
    pub reservation: bool,
    /// Bateau en mer : son CO₂ est plus élevé.
    pub sea: bool,
}

#[derive(Debug, Clone)]
pub struct Station {
    pub stop_id: String,
    /// Toutes les zones d'arrêt IDFM regroupées dans cette gare (temps réel, info trafic).
    pub areas: Vec<String>,
    /// Quais et poteaux rattachés à ces zones, hors Île-de-France : le temps réel des
    /// régions les cite à la place de la zone (V2.1).
    pub stop_points: Vec<String>,
    pub name: String,
    /// Commune ; vide hors des départements couverts (voir `communes`).
    pub city: String,
    pub lat: f64,
    pub lon: f64,
    pub navigo: bool,
    pub lines: Vec<u32>,
}

/// Une suite d'arrêts (`stop` GTFS) parcourue par au moins une course, avec son tracé.
#[derive(Debug, Clone)]
pub struct Pattern {
    pub line: u32,
    pub stops: Vec<u32>,
    pub shape: Option<u32>,
}

pub struct Model {
    pub lines: Vec<Line>,
    pub stations: Vec<Station>,
    pub patterns: Vec<Pattern>,
    pub timetable: TimetableData,
    pub stats: Stats,
    /// Le GTFS renseigne-t-il des zones tarifaires ? Sinon, le forfait Navigo des
    /// gares est inconnu (`meta.navigo_zones` = « absentes »).
    pub navigo_zones_known: bool,
    /// Courses GTFS d'origine de chaque course du paquet (dans l'ordre des courses
    /// du paquet) : (`trip_id` GTFS, jours de service dans la fenêtre).
    pub trip_sources: Vec<Vec<(String, u32)>>,
    /// Numéros des trains TER, Intercités et TGV : (rang de la course dans le paquet, jours,
    /// numéro). Un même train a le même numéro chez IDFM et chez SNCF.
    pub train_numbers: Vec<(u32, u32, String)>,
    /// Position moyenne des quais (ou arrêts) de chaque ligne dans les gares ferrées,
    /// pour le conseil de placement dans la rame.
    pub quays: Vec<Quay>,
    /// Sorties des gares, avec les lignes d'où l'on y accède (voir `exits`).
    pub exits: Vec<Exit>,
    /// Accès sans escalier aux quais d'une ligne dans une gare, quand le réseau le dit.
    pub step_free: Vec<StepFree>,
}

#[derive(Debug, Clone, PartialEq)]
pub struct StepFree {
    pub station: u32,
    pub line: u32,
    pub ok: bool,
}

#[derive(Debug, Clone, PartialEq)]
pub struct Quay {
    pub station: u32,
    pub line: u32,
    pub lat: f64,
    pub lon: f64,
}

#[derive(Debug, Default, Clone)]
pub struct Stats {
    pub ignored_route_types: HashMap<u32, usize>,
    pub trips_total: usize,
    pub trips_in_window: usize,
    pub trips_merged: usize,
    pub interpolated_times: usize,
    pub gtfs_transfers_kept: usize,
    pub station_transfers_added: usize,
    /// Correspondances interdites (transfer_type 3), après expansion des zones d'arrêt.
    pub transfers_forbidden: usize,
    /// Courses écartées : horaires qui reculent d'un arrêt au suivant.
    pub trips_rejected_times: usize,
    /// Courses écartées : horaire illisible ou stop_sequence en double à la lecture.
    pub trips_rejected_invalid: usize,
    /// Courses écartées : décrites par frequencies.txt.
    pub trips_rejected_frequencies: usize,
    /// Courses écartées : elles desservent un arrêt sans coordonnées valides.
    pub trips_rejected_coords: usize,
    /// Courses écartées parce que leur produit n'entre pas dans le paquet (ICE, trains
    /// de nuit…), par produit SNCF.
    pub excluded_products: BTreeMap<String, usize>,
    /// Courses de la fenêtre hors du périmètre géographique du paquet.
    pub trips_outside: usize,
    /// Départs antérieurs à l'arrivée au même arrêt, ramenés à l'arrivée.
    pub times_dep_before_arr: usize,
    /// Heures interpolées selon shape_dist_traveled (le reste : selon le rang de l'arrêt).
    pub interpolated_by_distance: usize,
    /// Positions où la montée ou la descente est interdite (pickup/drop_off_type 1).
    pub restricted_positions: usize,
    /// Positions sur réservation (pickup/drop_off_type 2 ou 3), traitées comme interdites,
    /// sauf sur un bateau à réservation.
    pub on_demand_positions: usize,
    /// Zones d'arrêt de même nom à moins de 400 m de plusieurs gares déjà créées.
    pub ambiguous_merges: Vec<String>,
}

pub fn distance_m(a: (f64, f64), b: (f64, f64)) -> f64 {
    let r = 6_371_000.0;
    let (la1, la2) = (a.0.to_radians(), b.0.to_radians());
    let dla = la2 - la1;
    let dlo = (b.1 - a.1).to_radians();
    let h = (dla / 2.0).sin().powi(2) + la1.cos() * la2.cos() * (dlo / 2.0).sin().powi(2);
    2.0 * r * h.sqrt().asin()
}

pub fn walk_minutes(dist_m: f64) -> u32 {
    ((dist_m * DETOUR / WALK_M_PER_MIN).ceil() as u32).max(1)
}

fn normalize_name(s: &str) -> String {
    s.chars()
        .filter_map(|c| {
            let c = match c {
                'à' | 'â' | 'ä' | 'À' | 'Â' => 'a',
                'é' | 'è' | 'ê' | 'ë' | 'É' | 'È' | 'Ê' => 'e',
                'î' | 'ï' | 'Î' => 'i',
                'ô' | 'ö' | 'Ô' => 'o',
                'ù' | 'û' | 'ü' | 'Û' => 'u',
                'ç' | 'Ç' => 'c',
                c => c,
            };
            c.is_alphanumeric().then(|| c.to_ascii_lowercase())
        })
        .collect()
}

/// Jours de service couverts par les paquets.
#[derive(Debug, Clone, Copy)]
pub struct Window {
    pub start: NaiveDate,
    pub days: u32,
}

impl Window {
    pub fn epoch_day(&self) -> u32 {
        (self.start - NaiveDate::from_ymd_opt(1970, 1, 1).unwrap()).num_days() as u32
    }
}

pub fn build(g: &Gtfs, window: Window) -> Model {
    assert!(window.days >= 1 && window.days <= MAX_DAYS);
    let mut stats = Stats {
        trips_total: g.trips.len(),
        ..Default::default()
    };

    // 1. Lignes prises en charge en Île-de-France : toutes, même sans course dans la
    // fenêtre. Celles des autres sources sont créées avec leurs courses (étape 3 bis).
    let agency_of = |r: &Route| {
        g.agencies
            .get(&r.agency_id)
            .map(|a| a.name.clone())
            .unwrap_or_default()
    };
    let mut line_of: HashMap<(u32, Mode), u32> = HashMap::new();
    let mut supported = vec![true; g.routes.len()];
    let mut lines: Vec<Line> = Vec::new();
    for (i, r) in g.routes.iter().enumerate() {
        if r.source != SourceKind::Idfm {
            continue;
        }
        let agency = agency_of(r);
        match mode_of(r, &agency) {
            None => {
                *stats.ignored_route_types.entry(r.route_type).or_default() += 1;
                supported[i] = false;
            }
            Some(mode) => {
                line_of.insert((i as u32, mode), lines.len() as u32);
                lines.push(Line {
                    gtfs_route: i as u32,
                    line_id: r.id.clone(),
                    short_name: r.short_name.clone(),
                    long_name: r.long_name.clone(),
                    mode,
                    color: r.color,
                    text_color: r.text_color,
                    replacement: mode == Mode::Bus && is_rail_name(&r.short_name),
                    agency,
                    network: r.network.clone(),
                    reservation: r.reservation,
                    sea: false,
                });
            }
        }
    }

    // 2. Calendriers : bits des jours de la fenêtre.
    let dates: Vec<NaiveDate> = (0..window.days)
        .map(|d| window.start + chrono::Days::new(d as u64))
        .collect();
    let service_bits: Vec<u32> = g
        .services
        .iter()
        .map(|s| {
            dates.iter().enumerate().fold(
                0u32,
                |acc, (i, &d)| if s.runs_on(d) { acc | 1 << i } else { acc },
            )
        })
        .collect();

    // 3. Horaires regroupés par course, triés, interpolés, en minutes.
    let flagged = |v: &[bool], i: u32| v.get(i as usize).copied().unwrap_or(false);
    let in_window = |trip: u32| {
        let t = &g.trips[trip as usize];
        supported[t.route as usize]
            && (service_bits[t.service as usize] != 0 || flagged(&g.ended_trip, trip))
    };
    let mut sts: Vec<StopTime> = g
        .stop_times
        .iter()
        .copied()
        .filter(|st| in_window(st.trip))
        .collect();
    sts.sort_unstable_by_key(|st| (st.trip, st.seq));

    struct TripTimes {
        source: u32,
        route: u32,
        mode: Mode,
        line: u32,
        calendar: u32,
        shape: Option<u32>,
        stops: Vec<u32>,
        arr: Vec<u16>,
        dep: Vec<u16>,
        flags: Vec<u8>,
    }
    let mut trips: Vec<TripTimes> = Vec::new();
    for chunk in sts.chunk_by(|a, b| a.trip == b.trip) {
        let trip = chunk[0].trip;
        if flagged(&g.frequency_trip, trip) {
            stats.trips_rejected_frequencies += 1;
            continue;
        }
        if flagged(&g.invalid_trip, trip) || chunk.windows(2).any(|w| w[0].seq == w[1].seq) {
            stats.trips_rejected_invalid += 1;
            continue;
        }
        if chunk.len() < 2 {
            continue;
        }
        if chunk
            .iter()
            .any(|st| !g.stops[st.stop as usize].has_coords())
        {
            stats.trips_rejected_coords += 1;
            continue;
        }
        let t = &g.trips[trip as usize];
        if flagged(&g.outside_trip, trip) {
            stats.trips_outside += 1;
            continue;
        }
        let route = &g.routes[t.route as usize];
        let first_stop = g.stops[chunk[0].stop as usize].id.as_str();
        let Some(mode) = trip_mode(route, &agency_of(route), first_stop) else {
            let product = sncf_product(first_stop).unwrap_or("type de ligne inconnu");
            *stats
                .excluded_products
                .entry(product.to_string())
                .or_default() += 1;
            continue;
        };
        let times = match times_in_minutes(chunk) {
            Ok(t) => t,
            Err(TimesError::Backwards) => {
                stats.trips_rejected_times += 1;
                continue;
            }
            Err(TimesError::Missing) => continue,
        };
        stats.interpolated_times += times.interpolated;
        stats.interpolated_by_distance += times.by_distance;
        stats.times_dep_before_arr += times.dep_before_arr;
        let booked_boat = mode == Mode::Bateau && g.routes[t.route as usize].reservation;
        let flags: Vec<u8> = chunk
            .iter()
            .map(|st| {
                stats.restricted_positions +=
                    (st.pickup == 1) as usize + (st.drop_off == 1) as usize;
                stats.on_demand_positions +=
                    (st.pickup >= 2) as usize + (st.drop_off >= 2) as usize;
                // Traversée sur réservation : le bateau suit son horaire, le voyageur réserve.
                let forbidden = |t: u8| t == 1 || (t >= 2 && !booked_boat);
                (if forbidden(st.pickup) { NO_PICKUP } else { 0 })
                    | (if forbidden(st.drop_off) {
                        NO_DROP_OFF
                    } else {
                        0
                    })
            })
            .collect();
        trips.push(TripTimes {
            source: trip,
            route: t.route,
            mode,
            line: 0,
            calendar: service_bits[t.service as usize],
            shape: t.shape,
            stops: chunk.iter().map(|s| s.stop).collect(),
            arr: times.arr,
            dep: times.dep,
            flags,
        });
    }
    drop(sts);
    stats.trips_in_window = trips.len();

    // 3 bis. Lignes des autres sources : une par ligne GTFS et par mode, seulement si
    // elle circule dans la fenêtre.
    // Avec un de ses arrêts, qui donne le produit SNCF (TGV INOUI ou OUIGO).
    let mut used: BTreeMap<(u32, Mode), u32> = BTreeMap::new();
    for t in &trips {
        if !line_of.contains_key(&(t.route, t.mode)) {
            used.entry((t.route, t.mode)).or_insert(t.stops[0]);
        }
    }
    for ((route, mode), stop) in used {
        let r = &g.routes[route as usize];
        let product = sncf_product(&g.stops[stop as usize].id);
        line_of.insert((route, mode), lines.len() as u32);
        lines.push(outer_line(route, r, mode, product, agency_of(r)));
    }
    for t in &mut trips {
        t.line = line_of[&(t.route, t.mode)];
    }

    // 4. Gares : arrêt -> zone d'arrêt parente -> regroupement par nom et proximité.
    let stop_index: HashMap<&str, u32> = g
        .stops
        .iter()
        .enumerate()
        .map(|(i, s)| (s.id.as_str(), i as u32))
        .collect();
    // Gare regroupée par zone d'arrêt parente (parent_station) d'abord, puis par nom
    // et proximité (règle des 400 m) pour les zones d'une même gare multimodale.
    let mut used_stop = vec![false; g.stops.len()];
    for t in &trips {
        for &s in &t.stops {
            used_stop[s as usize] = true;
        }
    }
    let parent_of = |s: u32| -> u32 {
        g.stops[s as usize]
            .parent
            .as_deref()
            .and_then(|p| stop_index.get(p).copied())
            .unwrap_or(s)
    };
    let mut area_station: HashMap<u32, u32> = HashMap::new();
    let mut stations: Vec<Station> = Vec::new();
    let mut by_name: HashMap<String, Vec<u32>> = HashMap::new();
    let mut stop_station = vec![u32::MAX; g.stops.len()];
    let mut areas: Vec<u32> = (0..g.stops.len() as u32)
        .filter(|&s| used_stop[s as usize])
        .map(parent_of)
        .collect();
    areas.sort_unstable();
    areas.dedup();
    for &a in &areas {
        let st = &g.stops[a as usize];
        let key = normalize_name(&st.name);
        let cands = by_name.entry(key).or_default();
        let near: Vec<u32> = cands
            .iter()
            .copied()
            .filter(|&c| {
                distance_m(
                    (stations[c as usize].lat, stations[c as usize].lon),
                    (st.lat, st.lon),
                ) < MERGE_RADIUS_M
            })
            .collect();
        // Plusieurs gares candidates : le regroupement dépend de l'ordre de lecture.
        if near.len() > 1 {
            stats.ambiguous_merges.push(st.id.clone());
        }
        let found = near.first().copied();
        let idx = found.unwrap_or_else(|| {
            stations.push(Station {
                stop_id: st.id.clone(),
                areas: Vec::new(),
                stop_points: Vec::new(),
                name: st.name.clone(),
                city: crate::communes::commune_of(&st.name, st.lat, st.lon)
                    .unwrap_or_default()
                    .to_string(),
                lat: st.lat,
                lon: st.lon,
                navigo: false,
                lines: Vec::new(),
            });
            let i = stations.len() as u32 - 1;
            cands.push(i);
            i
        });
        stations[idx as usize].areas.push(st.id.clone());
        area_station.insert(a, idx);
    }
    for s in 0..g.stops.len() as u32 {
        if used_stop[s as usize] {
            let station = area_station[&parent_of(s)];
            stop_station[s as usize] = station;
            let id = &g.stops[s as usize].id;
            // PRIM répond par zone d'arrêt : ses 40 000 quais seraient inutiles.
            if parent_of(s) != s && !id.starts_with("IDFM:") {
                stations[station as usize].stop_points.push(id.clone());
            }
        }
    }

    // 5. Lignes desservies par chaque gare.
    let mut station_lines: Vec<Vec<u32>> = vec![Vec::new(); stations.len()];
    for t in &trips {
        for &s in &t.stops {
            station_lines[stop_station[s as usize] as usize].push(t.line);
        }
    }
    for (i, mut ls) in station_lines.into_iter().enumerate() {
        ls.sort_unstable();
        ls.dedup();
        stations[i].lines = ls;
    }

    // 6. Hors forfait Navigo : gare desservie uniquement par le train, sans zone 1 à 5.
    let mut station_zone = vec![false; stations.len()];
    for s in 0..g.stops.len() {
        if stop_station[s] != u32::MAX {
            let z = is_navigo_zone(&g.stops[s].zone_id)
                || g.stops[s]
                    .parent
                    .as_deref()
                    .and_then(|p| stop_index.get(p))
                    .is_some_and(|&p| is_navigo_zone(&g.stops[p as usize].zone_id));
            station_zone[stop_station[s] as usize] |= z;
        }
    }
    let any_zone = station_zone.iter().any(|&z| z);
    for (i, st) in stations.iter_mut().enumerate() {
        let train_only = st
            .lines
            .iter()
            .all(|&l| matches!(lines[l as usize].mode, Mode::Transilien | Mode::Ter));
        // Si le jeu ne renseigne aucune zone, on ne peut rien conclure : tout reste « Navigo ».
        st.navigo =
            (!any_zone || !train_only || station_zone[i]) && !is_forced_out_of_navigo(&st.name);
    }
    // Un paquet régional est hors forfait Navigo : c'est la gare d'Île-de-France, dans
    // son propre paquet, qui dit si le forfait y est valable.
    let regional = g.routes.iter().all(|r| r.source != SourceKind::Idfm) && !g.routes.is_empty();
    if regional {
        stations.iter_mut().for_each(|s| s.navigo = false);
    }
    let navigo_zones_known = any_zone || regional;

    // 6 bis. Quais : moyenne des arrêts GTFS d'une ligne dans une gare ferrée.
    let quays = quays_of(
        g,
        trips.iter().map(|t| (t.line, t.stops.as_slice())),
        &stop_station,
        &lines,
        &stations,
    );

    // 6 ter. Sorties vers la rue.
    let exits = exits_of(
        g,
        trips.iter().map(|t| (t.line, t.stops.as_slice())),
        |s| area_station.get(&parent_of(s)).copied(),
        &lines,
    );

    // 6 quater. Quais accessibles sans escalier.
    let step_free = step_free_of(
        g,
        trips.iter().map(|t| (t.line, t.stops.as_slice())),
        &stop_station,
        &lines,
    );

    // 7. Motifs (pour les tracés) et paquets horaires.
    let mut pattern_ids: HashMap<(u32, &[u32]), u32> = HashMap::new();
    let mut patterns: Vec<Pattern> = Vec::new();
    for t in &trips {
        let n = patterns.len() as u32;
        let id = *pattern_ids.entry((t.line, &t.stops)).or_insert(n);
        if id == n {
            patterns.push(Pattern {
                line: t.line,
                stops: t.stops.clone(),
                shape: t.shape,
            });
        }
    }

    let input: Vec<RawTrip> = trips
        .iter()
        .map(|t| RawTrip {
            source: t.source,
            line: t.line,
            calendar: t.calendar,
            stops: &t.stops,
            arr: &t.arr,
            dep: &t.dep,
            flags: &t.flags,
        })
        .collect();
    let line_mode = lines.iter().map(|l| l.mode.in_timetable() as u32).collect();
    let mut trip_sources = Vec::new();
    let timetable = assemble(
        g,
        &input,
        &stop_station,
        line_mode,
        window,
        &mut stats,
        &mut trip_sources,
    );

    let numbers: HashMap<&str, &str> = trips
        .iter()
        .filter(|t| {
            matches!(t.mode, Mode::Ter | Mode::Intercites)
                || g.routes[t.route as usize].source == SourceKind::Sncf
        })
        .filter_map(|t| {
            let t = &g.trips[t.source as usize];
            Some((t.id.as_str(), t.number.as_deref()?))
        })
        .collect();
    let mut by_number: BTreeMap<(u32, &str), u32> = BTreeMap::new();
    for (i, sources) in trip_sources.iter().enumerate() {
        for (id, days) in sources {
            if let Some(&n) = numbers.get(id.as_str()) {
                *by_number.entry((i as u32, n)).or_default() |= days;
            }
        }
    }
    let train_numbers = by_number
        .into_iter()
        .map(|((trip, n), days)| (trip, days, n.to_string()))
        .collect();

    Model {
        lines,
        train_numbers,
        stations,
        patterns,
        timetable,
        stats,
        quays,
        exits,
        step_free,
        navigo_zones_known,
        trip_sources,
    }
}

/// Ligne d'une source autre qu'IDFM.
fn outer_line(route: u32, r: &Route, mode: Mode, product: Option<&str>, agency: String) -> Line {
    let sncf = r.source == SourceKind::Sncf;
    // Les cars d'une ligne TER et les TGV forment une ligne à part ; l'identifiant ne dépend pas
    // de ce qui circule cette semaine-là, pour rester stable d'un paquet à l'autre.
    let line_id = match mode {
        Mode::Autocar if sncf => format!("{}#car", r.id),
        Mode::Tgv => format!("{}#tgv", r.id),
        _ => r.id.clone(),
    };
    // SNCF nomme « INCONNU » les lignes sans nom, et numérote les Intercités (« 560A »)
    // avec un code interne qu'aucun voyageur ne connaît.
    let known = |s: &str| !s.is_empty() && s != "INCONNU";
    let short_name = match mode {
        Mode::Intercites => "Intercités".to_string(),
        Mode::Tgv if sncf => product.unwrap_or("TGV").to_string(),
        Mode::Tgv => r.network.clone(),
        _ if sncf && !known(&r.short_name) => "TER".to_string(),
        // Bateliers d'Arcachon : aucune ligne n'a de numéro.
        Mode::Bateau if r.short_name.trim().is_empty() => "Bateau".to_string(),
        _ => r.short_name.clone(),
    };
    let long_name = Some(r.long_name.trim())
        .filter(|n| n.chars().any(char::is_alphanumeric))
        .unwrap_or_default()
        .to_string();
    // Trenitalia : « Paris-Gare-de-Lyon/Lyon-Perrache-Voyageurs ».
    let long_name = if mode == Mode::Tgv && !sncf {
        long_name.replace("-Voyageurs", "").replace('/', " - ")
    } else {
        long_name
    };
    // Bacs de Seine : « LA BOUILLE  SAHURS », le tiret manque.
    let long_name = if mode == Mode::Bateau && long_name.contains("  ") {
        let ends: Vec<&str> = long_name
            .split("  ")
            .map(|p| p.trim_matches([' ', '-']))
            .filter(|p| !p.is_empty())
            .collect();
        ends.join(" - ")
    } else {
        long_name
    };
    // Bacs de Seine, Bréhat : blanche, la ligne ne se verrait ni sur la carte ni en pastille.
    let white_boat = mode == Mode::Bateau && r.color == 0xFFFFFF;
    Line {
        gtfs_route: route,
        line_id,
        short_name,
        long_name,
        mode,
        // SNCF ne donne pas de couleur à ses TGV : grise, la ligne se perdrait sur la carte.
        color: match (mode, product) {
            (Mode::Tgv, Some("OUIGO")) => 0xD6006D,
            (Mode::Tgv, _) => 0x9B2743,
            _ if white_boat => 0x1F527B,
            _ => r.color,
        },
        text_color: if white_boat { 0xFFFFFF } else { r.text_color },
        replacement: false,
        agency,
        network: match mode {
            Mode::Intercites => "Intercités".to_string(),
            Mode::Tgv if sncf => product.unwrap_or("TGV").to_string(),
            _ => r.network.clone(),
        },
        reservation: r.reservation || mode == Mode::Tgv,
        sea: r.sea && mode == Mode::Bateau,
    }
}

fn quays_of<'a>(
    g: &Gtfs,
    trips: impl Iterator<Item = (u32, &'a [u32])>,
    stop_station: &[u32],
    lines: &[Line],
    stations: &[Station],
) -> Vec<Quay> {
    let is_bus = |l: u32| matches!(lines[l as usize].mode, Mode::Bus | Mode::Autocar);
    let rail_station: Vec<bool> = stations
        .iter()
        .map(|s| s.lines.iter().any(|&l| !is_bus(l)))
        .collect();
    let mut seen: HashMap<(u32, u32), Vec<u32>> = HashMap::new();
    for (line, stops) in trips {
        for &s in stops {
            let station = stop_station[s as usize];
            if !rail_station[station as usize] {
                continue;
            }
            let v = seen.entry((station, line)).or_default();
            if !v.contains(&s) {
                v.push(s);
            }
        }
    }
    let mut out: Vec<Quay> = seen
        .into_iter()
        .map(|((station, line), stops)| {
            let n = stops.len() as f64;
            let lat = stops.iter().map(|&s| g.stops[s as usize].lat).sum::<f64>() / n;
            let lon = stops.iter().map(|&s| g.stops[s as usize].lon).sum::<f64>() / n;
            Quay {
                station,
                line,
                lat,
                lon,
            }
        })
        .collect();
    out.sort_by_key(|q| (q.station, q.line));
    out
}

/// Accès sans escalier, gare par gare et ligne par ligne. Un seul quai avec escalier suffit
/// pour dire non : le voyageur ne choisit pas son quai. Un quai inconnu laisse la réponse
/// inconnue. Les bus et les cars, pris sur le trottoir, n'y sont pas.
fn step_free_of<'a>(
    g: &Gtfs,
    trips: impl Iterator<Item = (u32, &'a [u32])>,
    stop_station: &[u32],
    lines: &[Line],
) -> Vec<StepFree> {
    // Du pire au meilleur : escalier, inconnu, sans escalier.
    let rank = |a: Option<bool>| match a {
        Some(false) => 0,
        None => 1,
        Some(true) => 2,
    };
    let mut worst: BTreeMap<(u32, u32), Option<bool>> = BTreeMap::new();
    for (line, stops) in trips {
        if matches!(lines[line as usize].mode, Mode::Bus | Mode::Autocar) {
            continue;
        }
        for &s in stops {
            let here = g.stops[s as usize].step_free;
            let e = worst
                .entry((stop_station[s as usize], line))
                .or_insert(here);
            if rank(here) < rank(*e) {
                *e = here;
            }
        }
    }
    worst
        .into_iter()
        .filter_map(|((station, line), ok)| {
            Some(StepFree {
                station,
                line,
                ok: ok?,
            })
        })
        .collect()
}

/// Horaires d'une course en minutes, prêts pour le paquet.
#[derive(Debug, PartialEq)]
pub struct TripMinutes {
    pub arr: Vec<u16>,
    pub dep: Vec<u16>,
    pub interpolated: usize,
    pub by_distance: usize,
    pub dep_before_arr: usize,
}

#[derive(Debug, PartialEq)]
pub enum TimesError {
    /// Première ou dernière heure absente : rien à interpoler.
    Missing,
    /// L'heure recule d'un arrêt au suivant (ou dépasse la plage du format).
    Backwards,
}

/// Convertit les heures d'une course en minutes :
/// - heures manquantes interpolées selon `shape_dist_traveled` quand il est
///   renseigné et croissant, sinon selon le rang des arrêts ;
/// - un départ antérieur à l'arrivée au même arrêt est ramené à l'arrivée
///   (compté) ; une heure qui recule d'un arrêt au suivant écarte la course ;
/// - arrondi prudent : arrivées à la minute supérieure, départs à la minute
///   inférieure. Une correspondance possible en minutes l'est donc à la seconde
///   près (08:00:25 → 08:01 n'attrape pas un départ 08:00:05 → 08:00).
pub fn times_in_minutes(chunk: &[StopTime]) -> Result<TripMinutes, TimesError> {
    let n = chunk.len();
    let mut arr: Vec<Option<u32>> = chunk.iter().map(|s| s.arr.or(s.dep)).collect();
    let mut dep: Vec<Option<u32>> = chunk.iter().map(|s| s.dep.or(s.arr)).collect();
    if arr[0].is_none() || arr[n - 1].is_none() {
        return Err(TimesError::Missing);
    }
    let (mut interp, mut by_distance) = (0, 0);
    let mut i = 0;
    while i < n {
        if arr[i].is_none() {
            let prev = i - 1;
            let next = (i..n).find(|&j| arr[j].is_some()).unwrap();
            let (a, b) = (dep[prev].unwrap() as f64, arr[next].unwrap() as f64);
            let dist = |k: usize| chunk[k].dist;
            let use_dist = (prev..=next).all(|k| dist(k).is_some())
                && (prev..next).all(|k| dist(k) <= dist(k + 1))
                && dist(next) > dist(prev);
            for k in i..next {
                let f = if use_dist {
                    let (d0, d1) = (dist(prev).unwrap(), dist(next).unwrap());
                    (dist(k).unwrap() - d0) / (d1 - d0)
                } else {
                    (k - prev) as f64 / (next - prev) as f64
                };
                let v = (a + (b - a) * f).round() as u32;
                arr[k] = Some(v);
                dep[k] = Some(v);
                interp += 1;
                by_distance += use_dist as usize;
            }
            i = next;
        }
        i += 1;
    }
    let mut dep_before_arr = 0;
    let (mut a, mut d) = (Vec::with_capacity(n), Vec::with_capacity(n));
    for k in 0..n {
        let ak = arr[k].unwrap();
        let mut dk = dep[k].unwrap();
        if dk < ak {
            dk = ak;
            dep_before_arr += 1;
        }
        if k > 0 && ak < dep[k - 1].unwrap().max(arr[k - 1].unwrap()) {
            return Err(TimesError::Backwards);
        }
        dep[k] = Some(dk);
        let am = ak.div_ceil(60);
        let dm = dk / 60;
        if am > u16::MAX as u32 || dm > u16::MAX as u32 {
            return Err(TimesError::Backwards);
        }
        a.push(am as u16);
        d.push(dm as u16);
    }
    Ok(TripMinutes {
        arr: a,
        dep: d,
        interpolated: interp,
        by_distance,
        dep_before_arr,
    })
}

pub struct RawTrip<'a> {
    /// Indice de la course dans `Gtfs::trips`.
    pub source: u32,
    pub line: u32,
    pub calendar: u32,
    pub stops: &'a [u32],
    pub arr: &'a [u16],
    pub dep: &'a [u16],
    /// `NO_PICKUP` / `NO_DROP_OFF` par position.
    pub flags: &'a [u8],
}

/// Construit un paquet horaires à partir de courses déjà converties.
pub fn assemble(
    g: &Gtfs,
    trips: &[RawTrip],
    stop_station: &[u32],
    line_mode: Vec<u32>,
    window: Window,
    stats: &mut Stats,
    sources: &mut Vec<Vec<(String, u32)>>,
) -> TimetableData {
    // Arrêts du paquet, indexés densément.
    let mut stop_map: HashMap<u32, u32> = HashMap::new();
    let mut stops: Vec<u32> = Vec::new();
    for t in trips {
        for &s in t.stops {
            stop_map.entry(s).or_insert_with(|| {
                stops.push(s);
                stops.len() as u32 - 1
            });
        }
    }

    // Courses identiques (même motif, mêmes restrictions, mêmes heures) fusionnées :
    // calendriers réunis. Les restrictions font partie du motif : deux courses qui
    // diffèrent par la montée ou la descente permise vont dans des routes distinctes.
    type Key<'b> = (u32, &'b [u32], &'b [u8]);
    let mut groups: HashMap<Key, Vec<usize>> = HashMap::new();
    for (i, t) in trips.iter().enumerate() {
        groups
            .entry((t.line, t.stops, t.flags))
            .or_default()
            .push(i);
    }
    let mut keys: Vec<_> = groups.keys().copied().collect();
    keys.sort_unstable();

    let mut calendars: Vec<u32> = Vec::new();
    let mut cal_idx: HashMap<u32, u32> = HashMap::new();
    let mut cal = |bits: u32| -> u32 {
        *cal_idx.entry(bits).or_insert_with(|| {
            calendars.push(bits);
            calendars.len() as u32 - 1
        })
    };

    let mut out = TimetableData {
        start_day: window.epoch_day(),
        num_days: window.days,
        line_mode,
        ..Default::default()
    };
    out.route_stops_idx.push(0);
    out.route_trips_idx.push(0);
    out.route_times_idx.push(0);

    for key in keys {
        let mut idxs = groups.remove(&key).unwrap();
        idxs.sort_by(|&a, &b| (trips[a].dep, trips[a].arr).cmp(&(trips[b].dep, trips[b].arr)));
        // Fusion des doublons ; chaque course fusionnée garde ses courses GTFS
        // d'origine et leurs jours (C16).
        let mut merged: Vec<(usize, u32)> = Vec::new();
        let mut origin: Vec<Vec<(u32, u32)>> = Vec::new();
        for i in idxs {
            let src = (trips[i].source, trips[i].calendar);
            match merged.last_mut() {
                Some((j, bits))
                    if trips[*j].arr == trips[i].arr && trips[*j].dep == trips[i].dep =>
                {
                    *bits |= trips[i].calendar;
                    origin.last_mut().unwrap().push(src);
                    stats.trips_merged += 1;
                }
                _ => {
                    merged.push((i, trips[i].calendar));
                    origin.push(vec![src]);
                }
            }
        }
        let mut origin_of: HashMap<usize, Vec<(u32, u32)>> =
            merged.iter().map(|m| m.0).zip(origin).collect();
        // Découpage en routes sans dépassement (exigence de RAPTOR).
        let mut sub: Vec<Vec<(usize, u32)>> = Vec::new();
        for m in merged {
            let t = &trips[m.0];
            let slot = sub.iter_mut().find(|r| {
                let last = &trips[r.last().unwrap().0];
                (0..t.stops.len()).all(|p| t.arr[p] >= last.arr[p] && t.dep[p] >= last.dep[p])
            });
            match slot {
                Some(r) => r.push(m),
                None => sub.push(vec![m]),
            }
        }
        for r in sub {
            out.route_line.push(key.0);
            out.route_stops.extend(key.1.iter().map(|s| stop_map[s]));
            out.route_stop_flags.extend_from_slice(key.2);
            for &(i, bits) in &r {
                sources.push(
                    origin_of
                        .remove(&i)
                        .unwrap_or_default()
                        .into_iter()
                        // Une course sans aucun jour (réseau aux horaires finis) n'a pas de temps réel.
                        .filter(|&(_, days)| days != 0)
                        .map(|(t, days)| (g.trips[t as usize].id.clone(), days))
                        .collect(),
                );
                out.trip_calendar.push(cal(bits));
                out.arrivals.extend_from_slice(trips[i].arr);
                out.departures.extend_from_slice(trips[i].dep);
            }
            out.route_stops_idx.push(out.route_stops.len() as u32);
            out.route_trips_idx.push(out.trip_calendar.len() as u32);
            out.route_times_idx.push(out.arrivals.len() as u32);
        }
    }
    out.calendars = calendars;

    // Index arrêt -> routes.
    let n = stops.len();
    let mut by_stop: Vec<Vec<StopRoute>> = vec![Vec::new(); n];
    for r in 0..out.route_line.len() {
        let rs =
            &out.route_stops[out.route_stops_idx[r] as usize..out.route_stops_idx[r + 1] as usize];
        for (p, &s) in rs.iter().enumerate() {
            by_stop[s as usize].push(StopRoute {
                route: r as u32,
                pos: p as u32,
            });
        }
    }
    out.stop_routes_idx.push(0);
    for v in by_stop {
        out.stop_routes.extend(v);
        out.stop_routes_idx.push(out.stop_routes.len() as u32);
    }

    // Correspondances : transfers.txt + arrêts d'une même gare. Une règle donnée
    // pour une zone d'arrêt (parent_station) vaut pour tous ses arrêts. Les
    // correspondances interdites (transfer_type 3) le restent, dans leur sens, et
    // ne sont jamais recréées par la génération automatique.
    let mut children: HashMap<u32, Vec<u32>> = HashMap::new();
    {
        let ids: HashMap<&str, u32> = g
            .stops
            .iter()
            .enumerate()
            .map(|(i, s)| (s.id.as_str(), i as u32))
            .collect();
        for (i, s) in g.stops.iter().enumerate() {
            if let Some(&p) = s.parent.as_deref().and_then(|p| ids.get(p)) {
                children.entry(p).or_default().push(i as u32);
            }
        }
    }
    let expand = |s: u32| -> Vec<u32> {
        let mut v = vec![s];
        if let Some(c) = children.get(&s) {
            v.extend(c);
        }
        v.into_iter()
            .filter_map(|x| stop_map.get(&x).copied())
            .collect()
    };
    let mut forbidden: HashSet<(u32, u32)> = HashSet::new();
    for t in g.transfers.iter().filter(|t| t.forbidden) {
        for a in expand(t.from) {
            for b in expand(t.to) {
                forbidden.insert((a, b));
            }
        }
    }
    stats.transfers_forbidden = forbidden.len();
    let mut tr: Vec<HashMap<u32, u32>> = vec![HashMap::new(); n];
    let pos = |s: u32| (g.stops[s as usize].lat, g.stops[s as usize].lon);
    let add = |tr: &mut Vec<HashMap<u32, u32>>, a: u32, b: u32, m: u32| {
        if a != b && !forbidden.contains(&(a, b)) {
            let e = tr[a as usize].entry(b).or_insert(m);
            *e = (*e).min(m);
        }
    };
    for t in g.transfers.iter().filter(|t| !t.forbidden) {
        for a in expand(t.from) {
            for b in expand(t.to) {
                let (sa, sb) = (stops[a as usize], stops[b as usize]);
                let m = match t.seconds {
                    Some(s) => s.div_ceil(60).max(1),
                    None => walk_minutes(distance_m(pos(sa), pos(sb))),
                };
                add(&mut tr, a, b, m);
                stats.gtfs_transfers_kept += 1;
            }
        }
    }
    let mut by_station: HashMap<u32, Vec<u32>> = HashMap::new();
    for (i, &s) in stops.iter().enumerate() {
        by_station
            .entry(stop_station[s as usize])
            .or_default()
            .push(i as u32);
    }
    for members in by_station.values() {
        for &a in members {
            for &b in members {
                if a != b && !tr[a as usize].contains_key(&b) && !forbidden.contains(&(a, b)) {
                    let m =
                        walk_minutes(distance_m(pos(stops[a as usize]), pos(stops[b as usize])));
                    add(&mut tr, a, b, m.max(2));
                    stats.station_transfers_added += 1;
                }
            }
        }
    }
    out.transfers_idx.push(0);
    for m in tr {
        let mut v: Vec<Transfer> = m
            .into_iter()
            .map(|(to, minutes)| Transfer { to, minutes })
            .collect();
        v.sort_unstable_by_key(|t| t.to);
        out.transfers.extend(v);
        out.transfers_idx.push(out.transfers.len() as u32);
    }
    out.stop_station = stops.iter().map(|&s| stop_station[s as usize]).collect();
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn noms_normalises() {
        assert_eq!(
            normalize_name("Gare de l'Est"),
            normalize_name("Gare de l’Est")
        );
        assert_eq!(normalize_name("Châtelet"), "chatelet");
    }

    #[test]
    fn marche() {
        // Châtelet -> Les Halles, environ 300 m.
        let d = distance_m((48.8584, 2.3470), (48.8621, 2.3464));
        assert!((380.0..440.0).contains(&d), "{d}");
        assert_eq!(walk_minutes(d), 8);
    }
}
