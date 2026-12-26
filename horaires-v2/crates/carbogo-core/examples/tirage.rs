//! Tire des trajets au hasard et les calcule comme l'app (`Engine::suggest`), pour les
//! comparer ensuite à un calculateur officiel (`.github/scripts/comparer-officiel.py`).
//!
//! ```text
//! cargo run --release -p carbogo-core --example tirage -- network.sqlite timetable.bin NOMBRE GRAINE [LAT LON RAYON_KM]
//! ```
//!
//! Le même paquet et la même graine redonnent les mêmes trajets. Un point sur deux est
//! près d'une gare ou d'un arrêt de métro ou de tram, l'autre près d'un arrêt
//! quelconque. Sortie en JSON, une ligne par trajet, après une première ligne qui donne
//! les lignes du paquet.

use carbogo_core::{Engine, JourneyPlan, LegKind, Place, PlanOptions, distance_m};
use serde_json::{Value, json};
use std::path::Path;

/// Bus dans `Line::mode`.
const BUS: u32 = 4;
const TER: u32 = 6;
/// Distance à vol d'oiseau entre le départ et l'arrivée, en mètres.
const MIN_M: f64 = 2_000.0;
const MAX_M: f64 = 40_000.0;
/// Jours et heures de départ : (jour de la semaine, 0 = lundi ; minutes depuis minuit).
const SLOTS: &[(u32, u32)] = &[
    (1, 8 * 60),
    (1, 12 * 60 + 30),
    (1, 18 * 60),
    (1, 21 * 60 + 30),
    (5, 14 * 60),
    (6, 10 * 60),
];

/// Générateur SplitMix64 : reproductible, sans dépendance.
struct Rng(u64);

impl Rng {
    fn next(&mut self) -> u64 {
        self.0 = self.0.wrapping_add(0x9e37_79b9_7f4a_7c15);
        let mut z = self.0;
        z = (z ^ (z >> 30)).wrapping_mul(0xbf58_476d_1ce4_e5b9);
        z = (z ^ (z >> 27)).wrapping_mul(0x94d0_49bb_1331_11eb);
        z ^ (z >> 31)
    }
    fn below(&mut self, n: usize) -> usize {
        (self.next() % n as u64) as usize
    }
    /// Entre -1 et 1.
    fn unit(&mut self) -> f64 {
        (self.next() >> 11) as f64 / (1u64 << 52) as f64 - 1.0
    }
}

fn plan_json(engine: &Engine, p: &JourneyPlan) -> Value {
    let name = |s: Option<u32>| {
        s.and_then(|i| engine.network.station(i))
            .map(|s| s.name.clone())
    };
    let legs: Vec<Value> = p
        .legs
        .iter()
        .filter(|l| l.kind == LegKind::Ride)
        .map(|l| {
            let line = l.line.and_then(|i| engine.network.line(i));
            json!({
                "ligne": line.map(|l| l.short_name.as_str()),
                "reseau": line.map(|l| l.network.as_str()),
                "de": name(l.from_station),
                "a": name(l.to_station),
                "depart": l.depart,
                "arrivee": l.arrive,
            })
        })
        .collect();
    json!({"depart": p.depart, "arrivee": p.arrive, "etapes": legs})
}

fn main() {
    let a: Vec<String> = std::env::args().skip(1).collect();
    if a.len() != 4 && a.len() != 7 {
        eprintln!("usage : tirage network.sqlite timetable.bin NOMBRE GRAINE [LAT LON RAYON_KM]");
        std::process::exit(2);
    }
    let engine = Engine::open(Path::new(&a[0]), Path::new(&a[1])).expect("ouverture du paquet");
    let count: usize = a[2].parse().expect("nombre de trajets");
    let mut rng = Rng(a[3].parse().expect("graine"));
    let zone = (a.len() == 7).then(|| {
        let f = |i: usize| a[i].parse::<f64>().expect("zone");
        ((f(4), f(5)), f(6) * 1000.0)
    });

    let net = &engine.network;
    let in_zone = |lat, lon| zone.is_none_or(|(c, r)| distance_m(c, (lat, lon)) <= r);
    let all: Vec<(f64, f64, &str, bool)> = net
        .stations()
        .iter()
        .filter(|s| !s.lines.is_empty())
        .filter(|s| in_zone(s.lat, s.lon))
        .map(|s| {
            let rail = s
                .lines
                .iter()
                .any(|&l| net.line(l).is_some_and(|l| l.mode != BUS));
            (s.lat, s.lon, s.name.as_str(), rail)
        })
        .collect();
    let rail: Vec<_> = all.iter().filter(|s| s.3).collect();
    assert!(all.len() > 1, "aucun arrêt dans la zone");

    // Un train et un bus peuvent porter le même nom (« C11 ») : on laisse les trains de
    // côté, sauf dans un paquet qui n'a qu'eux. Pour la même raison, seules comptent les
    // lignes de la zone.
    let only_trains = net.lines().iter().all(|l| l.mode == TER);
    let mut names: Vec<&str> = net
        .stations()
        .iter()
        .filter(|s| in_zone(s.lat, s.lon))
        .flat_map(|s| &s.lines)
        .filter_map(|&l| net.line(l))
        .filter(|l| only_trains || l.mode != TER)
        .map(|l| l.short_name.as_str())
        .collect();
    names.sort_unstable();
    names.dedup();
    println!("{}", json!({"lignes": names}));

    let (first, last) = engine.service_days();
    let mut done = 0;
    let mut tries = 0;
    while done < count {
        tries += 1;
        assert!(tries < count * 1000, "trop peu de trajets dans la zone");
        let mut pick = || {
            let s = if rng.below(2) == 0 && !rail.is_empty() {
                rail[rng.below(rail.len())]
            } else {
                &all[rng.below(all.len())]
            };
            // Jusqu'à environ 250 m autour de l'arrêt, comme une adresse.
            let lat = s.0 + rng.unit() * 0.0016;
            let lon = s.1 + rng.unit() * 0.0024;
            ((lat, lon), s.2)
        };
        let (from, from_name) = pick();
        let (to, to_name) = pick();
        let (weekday, minutes) = SLOTS[rng.below(SLOTS.len())];
        if !(MIN_M..=MAX_M).contains(&distance_m(from, to)) {
            continue;
        }
        // Le 1er janvier 1970 était un jeudi.
        let Some(day) = (first..=last).find(|d| (d + 3) % 7 == weekday) else {
            continue;
        };
        let opts = PlanOptions {
            epoch_day: day,
            minutes,
            ..PlanOptions::default()
        };
        let at = |(lat, lon)| Place::Point { lat, lon };
        let plans = engine.suggest(at(from), at(to), &opts).expect("calcul");
        println!(
            "{}",
            json!({
                "de": {"nom": from_name, "lat": from.0, "lon": from.1},
                "a": {"nom": to_name, "lat": to.0, "lon": to.1},
                "jour": day,
                "minutes": minutes,
                "trajets": plans.iter().map(|p| plan_json(&engine, p)).collect::<Vec<_>>(),
            })
        );
        done += 1;
    }
}
