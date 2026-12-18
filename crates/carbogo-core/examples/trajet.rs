//! Affiche les trajets proposés entre deux points, comme l'app (`suggest`).
//!
//! ```text
//! cargo run --release -p carbogo-core --example trajet -- network.sqlite timetable.bin LAT LON LAT LON [HH:MM] [mardi|samedi|dimanche]
//! ```
use carbogo_core::{Engine, Place, PlanOptions};
use std::path::Path;

fn main() {
    let a: Vec<String> = std::env::args().skip(1).collect();
    let engine = Engine::open(Path::new(&a[0]), Path::new(&a[1])).expect("ouverture du paquet");
    let f = |i: usize| a[i].parse::<f64>().expect("coordonnée");
    let minutes = a
        .get(6)
        .and_then(|t| t.split_once(':'))
        .map(|(h, m)| h.parse::<u32>().unwrap() * 60 + m.parse::<u32>().unwrap())
        .unwrap_or(8 * 60);
    let want = match a.get(7).map(String::as_str) {
        Some("samedi") => 3,
        Some("dimanche") => 4,
        _ => 1,
    };
    let (first, last) = engine.service_days();
    let day = (first..=last)
        .find(|d| (d + 3) % 7 == want)
        .unwrap_or(first);
    let opts = PlanOptions {
        epoch_day: day,
        minutes,
        ..PlanOptions::default()
    };
    let plans = engine
        .suggest(
            Place::Point {
                lat: f(2),
                lon: f(3),
            },
            Place::Point {
                lat: f(4),
                lon: f(5),
            },
            &opts,
        )
        .expect("calcul");
    let name = |s: Option<u32>| {
        s.and_then(|i| engine.network.station(i))
            .map(|st| st.name.clone())
            .unwrap_or_else(|| "·".into())
    };
    let line = |l: Option<u32>| {
        l.and_then(|i| engine.network.line(i))
            .map(|l| l.short_name.clone())
            .unwrap_or_else(|| "à pied".into())
    };
    let hm = |m: u32| format!("{:02}:{:02}", m / 60 % 24, m % 60);
    for p in &plans {
        let legs: Vec<String> = p
            .legs
            .iter()
            .map(|l| {
                format!(
                    "{} {}→{} ({}-{})",
                    line(l.line),
                    name(l.from_station),
                    name(l.to_station),
                    hm(l.depart),
                    hm(l.arrive)
                )
            })
            .collect();
        println!(
            "{}→{} ({} min, {} corresp.) : {}",
            hm(p.depart),
            hm(p.arrive),
            p.arrive - p.depart,
            p.transfers,
            legs.join(" | ")
        );
    }
}
