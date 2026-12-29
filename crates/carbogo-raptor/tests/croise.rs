//! Test croisé : RAPTOR comparé à une relaxation exhaustive sur des réseaux aléatoires.

#![allow(clippy::needless_range_loop)]

use carbogo_raptor::format::AlignedBytes;
use carbogo_raptor::synth::{Params, Rng, network};
use carbogo_raptor::{
    Avoid, Bound, Family, Leg, Query, Raptor, ReverseTransfers, SAME_STOP_CHANGE, Section,
    Timetable, latest_departure, min_change,
};

const INF: u32 = u32::MAX;

/// Allures essayées tour à tour : rapide, normale, lente.
const PACES: [u32; 3] = [82, 100, 129];

/// Minutes d'une correspondance à pied à l'allure de la requête.
fn at_pace(minutes: u32, q: &Query) -> u32 {
    (f64::from(minutes * q.walk_pct) / 100.0).ceil() as u32
}

const FAMILIES: [Family; 3] = [Family::Urban, Family::Suburban, Family::Train];

/// Heure d'arrivée au plus tôt par relaxation jusqu'à stabilité (même modèle que
/// RAPTOR : pas deux correspondances à pied d'affilée, et un temps minimum pour changer
/// de véhicule au même arrêt).
fn brute_force(tt: &Timetable, q: &Query) -> u32 {
    brute_force_closed(tt, q, &[])
}

/// Tronçon touché : route, position de début, position de fin, traversé sans arrêt.
type ClosedSpan = (usize, usize, usize, bool);

fn brute_force_closed(tt: &Timetable, q: &Query, closed: &[ClosedSpan]) -> u32 {
    let n = tt.n_stops();
    let mut origin = vec![INF; n];
    for &(s, w) in &q.origins {
        origin[s as usize] = origin[s as usize].min(q.depart + w);
    }
    // Arrivée en véhicule, par famille.
    let mut veh = vec![[INF; 3]; n];
    loop {
        // Arrivée à l'arrêt, et heure à laquelle on peut y monter, par famille à prendre.
        let mut any = origin.clone();
        let mut ready: Vec<[u32; 3]> = origin.iter().map(|&t| [t; 3]).collect();
        for s in 0..n {
            // Venir de l'origine : aucun temps de changement.
            let from = std::iter::once((origin[s], None))
                .chain(FAMILIES.map(|f| (veh[s][f as usize], Some(f))));
            for (t0, family) in from.filter(|&(t, _)| t != INF) {
                let change = |next| family.map_or(0, |f| min_change(f, next));
                any[s] = any[s].min(t0);
                for next in FAMILIES {
                    let spot = family.map_or(0, |_| SAME_STOP_CHANGE);
                    let r = &mut ready[s][next as usize];
                    *r = (*r).min(t0 + change(next).max(spot));
                }
                for t in tt.transfers_from(s) {
                    let to = t.to as usize;
                    let walk = at_pace(t.minutes, q);
                    any[to] = any[to].min(t0 + walk);
                    for next in FAMILIES {
                        let r = &mut ready[to][next as usize];
                        *r = (*r).min(t0 + walk.max(change(next)));
                    }
                }
            }
        }
        let mut changed = false;
        for r in 0..tt.n_routes() {
            let stops = tt.route_stops(r);
            let f = Family::of(tt.route_mode(r)) as usize;
            for k in 0..tt.route_n_trips(r) {
                for (off, day) in [
                    (-1440i64, q.day.wrapping_sub(1)),
                    (0, q.day),
                    (1440, q.day + 1),
                ] {
                    if day >= tt.header.num_days || !tt.trip_runs(r, k, day) {
                        continue;
                    }
                    let mut boarded = false;
                    for p in 0..stops.len() {
                        let s = stops[p] as usize;
                        let hit = |f: fn(usize, usize, usize) -> bool, through: bool| {
                            closed
                                .iter()
                                .any(|&(x, a, b, t)| x == r && t == through && f(p, a, b))
                        };
                        if hit(|p, a, b| a < p && p <= b, false) {
                            boarded = false;
                        }
                        if hit(|p, a, b| a < p && p < b, true) {
                            continue;
                        }
                        if boarded && tt.can_alight(r, p) {
                            let a = tt.arrivals[tt.time_index(r, k, p)] as i64 + off;
                            if a >= 0 && (a as u32) < veh[s][f] {
                                veh[s][f] = a as u32;
                                changed = true;
                            }
                        }
                        let d = tt.departures[tt.time_index(r, k, p)] as i64 + off;
                        let horizon = off <= 0 || d <= q.depart as i64 + 240;
                        if tt.can_board(r, p)
                            && horizon
                            && ready[s][f] != INF
                            && ready[s][f] as i64 <= d
                        {
                            boarded = true;
                        }
                    }
                }
            }
        }
        if !changed {
            return q
                .targets
                .iter()
                .map(|&(t, w)| any[t as usize].saturating_add(w))
                .min()
                .unwrap();
        }
    }
}

fn check_journey(tt: &Timetable, q: &Query, j: &carbogo_raptor::Journey) {
    let mut t = q.depart;
    let mut last_stop = None;
    let mut after_ride = false;
    // Dernier véhicule : heure de descente et famille.
    let mut last_ride: Option<(u32, Family)> = None;
    for leg in &j.legs {
        let change = if after_ride { SAME_STOP_CHANGE } else { 0 };
        after_ride = matches!(leg, Leg::Ride { .. });
        match *leg {
            Leg::Access { to, minutes } => {
                assert!(q.origins.contains(&(to, minutes)));
                t += minutes;
                last_stop = Some(to);
            }
            Leg::Walk { from, to, minutes } => {
                assert_eq!(Some(from), last_stop);
                assert!(
                    tt.transfers_from(from as usize)
                        .iter()
                        .any(|x| x.to == to && at_pace(x.minutes, q) == minutes)
                );
                t += minutes;
                last_stop = Some(to);
            }
            Leg::Ride {
                from,
                to,
                depart,
                arrive,
                route,
                ..
            } => {
                assert_eq!(Some(from), last_stop);
                let family = Family::of(tt.route_mode(route as usize));
                if let Some((off, before)) = last_ride {
                    assert!(
                        depart >= off + min_change(before, family),
                        "changement trop court : {j:?}"
                    );
                }
                last_ride = Some((arrive, family));
                assert!(depart >= t + change, "montée avant d'être prêt à l'arrêt");
                assert!(arrive >= depart);
                t = arrive;
                last_stop = Some(to);
            }
            Leg::Egress { from, minutes } => {
                assert_eq!(Some(from), last_stop);
                t += minutes;
            }
        }
    }
    assert_eq!(t, j.arrive);
}

#[test]
fn raptor_egale_la_relaxation() {
    let params = Params {
        stops: 60,
        routes: 25,
        stops_per_route: (3, 8),
        trips_per_route: (1, 12),
        transfers_per_stop: 2,
        days: 3,
    };
    let mut checked = 0;
    for seed in 0..40 {
        let bytes = AlignedBytes::new(&network(&params, seed).to_bytes());
        let tt = Timetable::from_bytes_checked(bytes.as_bytes()).unwrap();
        let mut raptor = Raptor::new(&tt);
        let mut rng = Rng::new(seed + 1000);
        for _ in 0..25 {
            let q = Query {
                origins: vec![
                    (rng.range(0, 60), rng.range(0, 5)),
                    (rng.range(0, 60), rng.range(0, 5)),
                ],
                targets: vec![(rng.range(0, 60), rng.range(0, 5))],
                day: rng.range(0, 3),
                depart: if rng.range(0, 3) == 0 {
                    rng.range(1300, 1500)
                } else {
                    rng.range(0, 700)
                },
                max_transfers: 20,
                walk_pct: PACES[seed as usize % 3],
            };
            let expected = brute_force(&tt, &q);
            let res = raptor.route(&q, &Avoid::none(&tt));
            let got = res.iter().map(|j| j.arrive).min().unwrap_or(INF);
            assert_eq!(got, expected, "graine {seed}, requête {q:?}");
            for j in &res {
                check_journey(&tt, &q, j);
            }
            // Front de Pareto : plus de correspondances => arrivée strictement plus tôt.
            for w in res.windows(2) {
                assert!(w[1].transfers > w[0].transfers && w[1].arrive < w[0].arrive);
            }
            checked += (expected != INF) as u32;
        }
    }
    assert!(
        checked > 150,
        "trop peu de requêtes avec solution : {checked}"
    );
}

/// Vérifie chaque étape en véhicule contre le paquet : la course circule ce
/// jour-là, les heures annoncées sont celles du paquet, la chronologie est tenue.
fn check_rides(tt: &Timetable, q: &Query, j: &carbogo_raptor::Journey) {
    let mut t = q.depart;
    for leg in &j.legs {
        match *leg {
            Leg::Access { minutes, .. }
            | Leg::Walk { minutes, .. }
            | Leg::Egress { minutes, .. } => t += minutes,
            Leg::Ride {
                route,
                trip,
                day_offset,
                board_pos,
                alight_pos,
                depart,
                arrive,
                ..
            } => {
                let (r, k) = (route as usize, trip as usize);
                let day = q.day as i64 + day_offset as i64;
                assert!(
                    day >= 0 && tt.trip_runs(r, k, day as u32),
                    "course hors service"
                );
                assert!(tt.can_board(r, board_pos as usize), "montée interdite");
                assert!(tt.can_alight(r, alight_pos as usize), "descente interdite");
                let shift = day_offset as i64 * 1440;
                let d = tt.departures[tt.time_index(r, k, board_pos as usize)] as i64 + shift;
                let a = tt.arrivals[tt.time_index(r, k, alight_pos as usize)] as i64 + shift;
                assert_eq!(
                    (depart as i64, arrive as i64),
                    (d, a),
                    "heures différentes du paquet"
                );
                assert!(depart >= t, "montée avant d'être arrivé à l'arrêt : {j:?}");
                t = arrive;
            }
        }
    }
}

#[test]
fn reconstruction_chronologique_sur_reseaux_denses() {
    let params = Params {
        stops: 40,
        routes: 40,
        stops_per_route: (3, 10),
        trips_per_route: (2, 20),
        transfers_per_stop: 4,
        days: 3,
    };
    for seed in 0..300 {
        let bytes = AlignedBytes::new(&network(&params, seed).to_bytes());
        let tt = Timetable::from_bytes_checked(bytes.as_bytes()).unwrap();
        let mut raptor = Raptor::new(&tt);
        let mut rng = Rng::new(seed + 7000);
        for _ in 0..30 {
            let q = Query {
                origins: vec![(rng.range(0, 40), rng.range(0, 5))],
                targets: vec![(rng.range(0, 40), rng.range(0, 5)), (rng.range(0, 40), 0)],
                day: rng.range(0, 3),
                depart: rng.range(0, 1500),
                max_transfers: 8,
                walk_pct: PACES[seed as usize % 3],
            };
            for j in raptor.route(&q, &Avoid::none(&tt)) {
                check_journey(&tt, &q, &j);
                check_rides(&tt, &q, &j);
            }
        }
    }
}

/// D03 : un paquet de 32 jours se construit, se valide, et le jour 31 circule.
#[test]
fn calendrier_de_32_jours() {
    let params = Params {
        stops: 10,
        routes: 4,
        stops_per_route: (2, 4),
        trips_per_route: (1, 3),
        transfers_per_stop: 1,
        days: 32,
    };
    let data = network(&params, 3);
    assert_eq!(data.calendars[0], u32::MAX);
    assert_eq!(data.calendars[3], 1 << 31);
    let bytes = AlignedBytes::new(&data.to_bytes());
    let tt = Timetable::from_bytes_checked(bytes.as_bytes()).unwrap();
    assert!((0..tt.n_routes()).any(|r| (0..tt.route_n_trips(r)).any(|k| tt.trip_runs(r, k, 31))));
    assert!(!tt.trip_runs(0, 0, 32));
    assert!(carbogo_raptor::synth::check(&Params { days: 33, ..params }).is_err());
}

/// Recherche bornée par une heure d'arrivée : exactement les trajets de `route` qui
/// arrivent à temps, et aucun s'il n'y en a pas.
#[test]
fn recherche_bornee_egale_la_recherche_filtree() {
    let params = Params {
        stops: 60,
        routes: 25,
        stops_per_route: (3, 8),
        trips_per_route: (1, 12),
        transfers_per_stop: 2,
        days: 3,
    };
    let (mut kept, mut dropped) = (0, 0);
    for seed in 0..40 {
        let bytes = AlignedBytes::new(&network(&params, seed).to_bytes());
        let tt = Timetable::from_bytes_checked(bytes.as_bytes()).unwrap();
        let mut raptor = Raptor::new(&tt);
        let avoid = Avoid::none(&tt);
        let mut rng = Rng::new(seed + 5000);
        for _ in 0..25 {
            let q = Query {
                origins: vec![(rng.range(0, 60), rng.range(0, 5))],
                targets: vec![(rng.range(0, 60), rng.range(0, 5))],
                day: rng.range(0, 3),
                depart: rng.range(0, 1400),
                max_transfers: 6,
                walk_pct: PACES[seed as usize % 3],
            };
            let all = raptor.route(&q, &avoid);
            // Bornes autour de chaque arrivée, là où une erreur d'une minute se verrait.
            for a in all.iter().map(|j| j.arrive).collect::<Vec<_>>() {
                for deadline in [a - 1, a, a + 1] {
                    let expected: Vec<u32> = all
                        .iter()
                        .map(|j| j.arrive)
                        .filter(|&x| x <= deadline)
                        .collect();
                    let got = raptor.route_by(&q, &avoid, Bound::by(deadline));
                    let arrivals: Vec<u32> = got.iter().map(|j| j.arrive).collect();
                    assert_eq!(arrivals, expected, "graine {seed}, {q:?}, avant {deadline}");
                    got.iter().for_each(|j| check_journey(&tt, &q, j));
                    kept += expected.len();
                    dropped += all.len() - expected.len();
                }
            }
            // Départs suivants : mêmes trajets, sans ceux d'après la limite.
            let last = q.depart + 60;
            let mut expected = raptor.successive(&q, &avoid, 6);
            expected.retain(|j| j.depart <= last);
            assert_eq!(
                raptor.successive_from(&q, &avoid, 6, &all, last, Bound::NONE),
                expected
            );
        }
    }
    assert!(
        kept > 100 && dropped > 100,
        "{kept} gardés, {dropped} écartés"
    );
}

/// Recherche inversée : le départ trouvé est celui de la recherche normale essayée
/// à chaque minute, et les heures limites ne changent aucun résultat, y compris
/// en évitant plus de lignes ou en partant un peu plus tôt.
#[test]
fn recherche_inversee_egale_tous_les_departs_essayes() {
    const KEEP: u32 = 40;
    let params = Params {
        stops: 50,
        routes: 30,
        stops_per_route: (3, 8),
        trips_per_route: (1, 15),
        transfers_per_stop: 3,
        days: 3,
    };
    let (mut found, mut horizon, mut none) = (0, 0, 0);
    for seed in 0..60 {
        let bytes = AlignedBytes::new(&network(&params, seed).to_bytes());
        let tt = Timetable::from_bytes_checked(bytes.as_bytes()).unwrap();
        let transfers = ReverseTransfers::new(&tt);
        let mut raptor = Raptor::new(&tt);
        let mut rng = Rng::new(seed + 9000);
        for _ in 0..12 {
            let mut avoid = Avoid::none(&tt);
            avoid.avoid_route(rng.range(0, 30) as usize);
            let deadline = if rng.range(0, 4) == 0 {
                rng.range(1300, 1700)
            } else {
                rng.range(300, 900)
            };
            let q = Query {
                origins: (0..3)
                    .map(|_| (rng.range(0, 50), rng.range(0, 6)))
                    .collect(),
                targets: (0..2)
                    .map(|_| (rng.range(0, 50), rng.range(0, 6)))
                    .collect(),
                day: rng.range(0, 3),
                depart: 0,
                max_transfers: rng.range(0, 5) as u8,
                walk_pct: PACES[seed as usize % 3],
            };
            let mut at = |t: u32, avoid: &Avoid, bound: Bound| {
                let q = Query {
                    depart: t,
                    ..q.clone()
                };
                let res = raptor.route_by(&q, avoid, bound);
                res.iter().for_each(|j| {
                    check_journey(&tt, &q, j);
                    check_rides(&tt, &q, j);
                });
                res.iter()
                    .map(|j| (j.arrive, j.transfers))
                    .collect::<Vec<_>>()
            };
            let by = Bound::by(deadline);
            let expected = (0..=deadline)
                .rev()
                .find(|&t| !at(t, &avoid, by).is_empty());
            let got = latest_departure(&tt, &transfers, &q, &avoid, deadline, KEEP);
            let Some((depart, limits)) = got else {
                assert_eq!(expected, None, "graine {seed}, {q:?}, avant {deadline}");
                none += 1;
                continue;
            };
            if expected == Some(depart) {
                found += 1;
            } else {
                // Seul écart admis : une course du lendemain, au-delà de 4 h d'attente.
                assert!(expected.is_none_or(|t| t < depart) && deadline > 1440);
                horizon += 1;
            }
            let bound = Bound {
                deadline,
                limits: Some(&limits),
            };
            let mut more = avoid.clone();
            more.avoid_route(rng.range(0, 30) as usize);
            for t in depart.saturating_sub(KEEP)..=depart {
                for a in [&avoid, &more] {
                    assert_eq!(at(t, a, bound), at(t, a, by), "graine {seed}, {q:?}, à {t}");
                }
            }
        }
    }
    assert!(
        found > 200 && none > 20,
        "{found} trouvés, {horizon} avec le lendemain, {none} sans trajet"
    );
}

/// Tronçons interrompus ou déviés : même arrivée que la relaxation exhaustive, dans les deux
/// sens de recherche, et le reste des lignes toujours proposé.
#[test]
fn troncons_fermes_egalent_la_relaxation() {
    let params = Params {
        stops: 40,
        routes: 30,
        stops_per_route: (3, 9),
        trips_per_route: (3, 15),
        transfers_per_stop: 2,
        days: 3,
    };
    let (mut changed, mut same) = (0, 0);
    for seed in 0..60 {
        let bytes = AlignedBytes::new(&network(&params, seed).to_bytes());
        let tt = Timetable::from_bytes_checked(bytes.as_bytes()).unwrap();
        let transfers = ReverseTransfers::new(&tt);
        let mut raptor = Raptor::new(&tt);
        let mut rng = Rng::new(seed + 9000);
        // Le réseau d'essai a une ligne par route et une gare par arrêt.
        let mut spans: Vec<ClosedSpan> = Vec::new();
        for r in 0..tt.n_routes() {
            let stops = tt.route_stops(r);
            let once = |p: usize| stops.iter().filter(|&&s| s == stops[p]).count() == 1;
            let a = rng.range(0, stops.len() as u32 - 1) as usize;
            let b = rng.range(a as u32 + 1, stops.len() as u32) as usize;
            if (0..stops.len()).all(once) {
                spans.push((r, a, b, rng.range(0, 2) == 0));
            }
        }
        let sections: Vec<Section> = spans
            .iter()
            .map(|&(r, a, b, through)| Section {
                line: tt.route_line[r],
                from: tt.stop_station[tt.route_stops(r)[a] as usize],
                to: tt.stop_station[tt.route_stops(r)[b] as usize],
                through,
            })
            .collect();
        let mut avoid = Avoid::none(&tt);
        avoid.avoid_sections(&tt, &sections);
        for _ in 0..25 {
            let q = Query {
                origins: vec![(rng.range(0, 40), rng.range(0, 5))],
                targets: vec![(rng.range(0, 40), rng.range(0, 5))],
                day: rng.range(0, 3),
                depart: rng.range(0, 700),
                max_transfers: 20,
                walk_pct: PACES[seed as usize % 3],
            };
            let expected = brute_force_closed(&tt, &q, &spans);
            let res = raptor.route(&q, &avoid);
            let got = res.iter().map(|j| j.arrive).min().unwrap_or(INF);
            assert_eq!(got, expected, "graine {seed}, requête {q:?}");
            for j in &res {
                check_journey(&tt, &q, j);
                check_rides(&tt, &q, j);
            }
            if expected == INF {
                continue;
            }
            if brute_force(&tt, &q) == expected {
                same += 1;
            } else {
                changed += 1;
            }
            // « Arriver à » : partir au départ trouvé arrive bien à l'heure.
            if expected < 1200 {
                let (depart, _) =
                    latest_departure(&tt, &transfers, &q, &avoid, expected, 0).unwrap();
                let at = |depart| {
                    let q = Query {
                        depart,
                        ..q.clone()
                    };
                    brute_force_closed(&tt, &q, &spans)
                };
                assert!(at(depart) <= expected && at(depart + 1) > expected);
            }
        }
    }
    assert!(
        changed > 100 && same > 100,
        "{changed} changés, {same} identiques"
    );
}
