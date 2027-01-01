//! Essai aléatoire : RAPTOR comparé à un calcul lent, écrit à part, sur des milliers de petits
//! réseaux. En plus de `croise.rs` : tous les compromis « arrivée × véhicules », des arrêts
//! évités et des lignes en boucle.
//!
//! `NETS=100000 cargo test --release -p carbogo-raptor --test oracle` en essaie davantage.

#![allow(clippy::needless_range_loop)]

use carbogo_raptor::format::{AlignedBytes, Mode, StopRoute, TimetableData};
use carbogo_raptor::synth::{Params, Rng, network};
use carbogo_raptor::{Avoid, Query, Raptor, ReverseTransfers, Timetable, latest_departure};

const INF: u32 = u32::MAX;

/// Règle attendue, écrite sans reprendre celle du moteur : minutes au moins d'un véhicule de
/// la famille `a` à un de la famille `b` (0 métro, tram, bus ; 1 RER, Transilien ; 2 TER, TGV).
const TRAIN_CHANGE: [[u32; 3]; 3] = [[0, 0, 0], [0, 4, 5], [0, 5, 5]];
const SAME_STOP: u32 = 2;

fn family(tt: &Timetable, r: usize) -> usize {
    match tt.route_mode(r) {
        Some(Mode::Rer | Mode::Transilien) => 1,
        Some(Mode::Ter | Mode::Intercites | Mode::Tgv) => 2,
        _ => 0,
    }
}

/// Fait repasser une route sur trois par un arrêt déjà desservi. Renvoie le nombre de boucles.
fn add_loops(d: &mut TimetableData, rng: &mut Rng) -> usize {
    let mut made = 0;
    let mut by_stop: Vec<Vec<StopRoute>> = vec![Vec::new(); d.stop_station.len()];
    for r in 0..d.route_line.len() {
        let span = d.route_stops_idx[r] as usize..d.route_stops_idx[r + 1] as usize;
        let stops = &mut d.route_stops[span];
        let n = stops.len() as u32;
        if n >= 4 && rng.range(0, 3) == 0 {
            let i = rng.range(0, n - 2);
            let j = rng.range(i + 2, n);
            stops[j as usize] = stops[i as usize];
            made += 1;
        }
        for (pos, &s) in stops.iter().enumerate() {
            by_stop[s as usize].push(StopRoute {
                route: r as u32,
                pos: pos as u32,
            });
        }
    }
    d.stop_routes = by_stop.concat();
    d.stop_routes_idx = vec![0];
    for v in by_stop {
        d.stop_routes_idx
            .push(d.stop_routes_idx.last().unwrap() + v.len() as u32);
    }
    made
}

/// Compromis (véhicules, arrivée) : à chaque véhicule de plus, toutes les courses de toutes
/// les routes sont relues, sans aucun des raccourcis du moteur.
fn front(tt: &Timetable, q: &Query, closed: &[bool]) -> Vec<(u32, u32)> {
    let n = tt.n_stops();
    // Arrivée à chaque arrêt, par famille du dernier véhicule.
    let mut at = vec![[INF; 3]; n];
    for &(s, walk) in &q.origins {
        if !closed[s as usize] {
            let t = at[s as usize][0].min(q.depart + walk);
            at[s as usize] = [t; 3];
        }
    }
    let (mut out, mut best) = (Vec::new(), INF);
    for vehicles in 0..=u32::from(q.max_transfers) + 1 {
        let first = vehicles == 0;
        let mut here = vec![INF; n];
        let mut ready = vec![[INF; 3]; n];
        for s in 0..n {
            for from in (0..3).filter(|&f| at[s][f] != INF) {
                let t0 = at[s][from];
                let change = |to: usize| if first { 0 } else { TRAIN_CHANGE[from][to] };
                here[s] = here[s].min(t0);
                for to in 0..3 {
                    let spot = change(to).max(if first { 0 } else { SAME_STOP });
                    ready[s][to] = ready[s][to].min(t0 + spot);
                }
                for tr in tt.transfers_from(s) {
                    let stop = tr.to as usize;
                    if closed[stop] {
                        continue;
                    }
                    let walk = (tr.minutes * q.walk_pct).div_ceil(100);
                    here[stop] = here[stop].min(t0 + walk);
                    for to in 0..3 {
                        ready[stop][to] = ready[stop][to].min(t0 + walk.max(change(to)));
                    }
                }
            }
        }
        let ends = q.targets.iter().filter(|t| !closed[t.0 as usize]);
        let arrive = ends.map(|&(s, walk)| here[s as usize].saturating_add(walk));
        if let Some(arrive) = arrive.min().filter(|&a| a < best) {
            best = arrive;
            out.push((vehicles, arrive));
        }
        at = vec![[INF; 3]; n];
        for r in 0..tt.n_routes() {
            let f = family(tt, r);
            for trip in 0..tt.route_n_trips(r) {
                for offset in [-1i64, 0, 1] {
                    let day = i64::from(q.day) + offset;
                    let runs = (0..i64::from(tt.header.num_days)).contains(&day)
                        && tt.trip_runs(r, trip, day as u32);
                    if !runs {
                        continue;
                    }
                    let mut aboard = false;
                    for (p, &s) in tt.route_stops(r).iter().enumerate() {
                        let s = s as usize;
                        if closed[s] {
                            aboard = false;
                            continue;
                        }
                        let i = tt.time_index(r, trip, p);
                        if aboard && tt.can_alight(r, p) {
                            let t = i64::from(tt.arrivals[i]) + offset * 1440;
                            at[s][f] = at[s][f].min(t as u32);
                        }
                        let leave = i64::from(tt.departures[i]) + offset * 1440;
                        let soon = offset < 1 || leave <= i64::from(q.depart) + 240;
                        let ready = ready[s][f];
                        aboard |=
                            tt.can_board(r, p) && soon && ready != INF && i64::from(ready) <= leave;
                    }
                }
            }
        }
    }
    out
}

#[test]
fn moteur_egale_le_calcul_lent() {
    let nets: u64 = std::env::var("NETS").map_or(3000, |n| n.parse().expect("NETS : un nombre"));
    let (mut found, mut several, mut loops, mut arrive_by) = (0, 0, 0, 0);
    for seed in 1..=nets {
        let mut rng = Rng::new(seed + 777_000);
        let params = Params {
            stops: rng.range(8, 26),
            routes: rng.range(4, 16),
            stops_per_route: (3, 7),
            trips_per_route: (1, 10),
            transfers_per_stop: rng.range(0, 3),
            days: rng.range(2, 5),
        };
        let mut data = network(&params, seed);
        loops += add_loops(&mut data, &mut rng);
        let bytes = AlignedBytes::new(&data.to_bytes());
        let tt = Timetable::from_bytes_checked(bytes.as_bytes()).unwrap();
        let transfers = ReverseTransfers::new(&tt);
        let mut raptor = Raptor::new(&tt);
        for _ in 0..12 {
            let place = |rng: &mut Rng| (rng.range(0, params.stops), rng.range(0, 5));
            // Une gare par arrêt dans ces réseaux ; une recherche sur deux en évite une ou deux.
            let avoided: Vec<u32> = (0..rng.range(0, 4).saturating_sub(1))
                .map(|_| place(&mut rng).0)
                .collect();
            let mut closed = vec![false; params.stops as usize];
            avoided.iter().for_each(|&s| closed[s as usize] = true);
            let avoid = Avoid::new(&tt, &[], &[], &avoided);
            let q = Query {
                origins: vec![place(&mut rng), place(&mut rng)],
                targets: vec![place(&mut rng)],
                day: rng.range(0, params.days),
                depart: if rng.range(0, 3) == 0 {
                    rng.range(1300, 1500)
                } else {
                    rng.range(0, 700)
                },
                max_transfers: rng.range(0, 6) as u8,
                walk_pct: [82, 100, 129][seed as usize % 3],
            };
            let context = || format!("graine {seed}, {q:?}, arrêts évités {avoided:?}");
            let expected = front(&tt, &q, &closed);
            let got: Vec<(u32, u32)> = raptor
                .route(&q, &avoid)
                .iter()
                .map(|j| (j.rides().count() as u32, j.arrive))
                .collect();
            assert_eq!(got, expected, "{}", context());
            several += usize::from(expected.len() > 1);
            let Some(&(_, deadline)) = expected.last() else {
                continue;
            };
            found += 1;
            // « Arriver à » : le départ trouvé convient, une minute plus tard ne convient plus.
            // Le soir, les courses du lendemain suivent une autre limite (voir `croise.rs`).
            if deadline < 1200 {
                let (depart, _) =
                    latest_departure(&tt, &transfers, &q, &avoid, deadline, 0).unwrap();
                let in_time = |depart| {
                    let q = Query {
                        depart,
                        ..q.clone()
                    };
                    let last = front(&tt, &q, &closed).last().copied();
                    last.is_some_and(|(_, arrive)| arrive <= deadline)
                };
                assert!(in_time(depart), "{} : départ {depart}", context());
                assert!(!in_time(depart + 1), "{} : départ {depart}", context());
                arrive_by += 1;
            }
        }
    }
    // Les réseaux tirés doivent rester variés, sinon l'essai ne prouve rien.
    let nets = nets as usize;
    assert!(
        found > 3 * nets && several > nets / 5 && loops > nets && arrive_by > 2 * nets,
        "{found} trajets, {several} à plusieurs compromis, {loops} boucles, {arrive_by} inversées"
    );
}
