//! Temps de calcul de trajets types sur le vrai paquet, tels que l'app les
//! demande (`Engine::suggest` : front de Pareto, alternatives et départs
//! suivants ; puis `suggest_arrive_by`).
//!
//! ```text
//! cargo run --release -p carbogo-core --example mesure_trajets -- out/network.sqlite out/timetable.bin
//! ```
//!
//! Chaque trajet est calculé un mardi du paquet, à 8 h et à 18 h, cinq fois de
//! suite : on garde la médiane. Sortie au format Markdown, et une ligne
//! `::notice` par trajet pour les annotations de GitHub Actions.

use carbogo_core::{Engine, Place, PlanOptions};
use std::path::Path;
use std::time::Instant;

/// Trajets types : (nom, départ (lat, lon), arrivée (lat, lon)). Adresses
/// approximatives : l'app part d'un point et cherche les gares à moins de 1 km.
/// (latitude, longitude)
type LatLon = (f64, f64);

const TRIPS: &[(&str, LatLon, LatLon)] = &[
    (
        "Châtelet → Versailles (château)",
        (48.8584, 2.3470),
        (48.8049, 2.1204),
    ),
    (
        "Épernon → Montparnasse",
        (48.6100, 1.6760),
        (48.8412, 2.3209),
    ),
    (
        "Gare du Nord → Châtelet",
        (48.8809, 2.3553),
        (48.8584, 2.3470),
    ),
    (
        "La Défense → Marne-la-Vallée Chessy",
        (48.8919, 2.2380),
        (48.8697, 2.7828),
    ),
    (
        "Créteil Préfecture → aéroport d'Orly",
        (48.7797, 2.4590),
        (48.7262, 2.3652),
    ),
    (
        "Cergy Préfecture → Évry-Courcouronnes",
        (49.0365, 2.0786),
        (48.6245, 2.4295),
    ),
    ("Meaux → Rambouillet", (48.9606, 2.8785), (48.6437, 1.8297)),
];

fn median(mut v: Vec<f64>) -> f64 {
    v.sort_by(f64::total_cmp);
    v[v.len() / 2]
}

fn main() {
    let mut args = std::env::args().skip(1);
    let network = args.next().expect("chemin de network.sqlite");
    let timetable = args.next().expect("chemin de timetable.bin");
    let t0 = Instant::now();
    let engine =
        Engine::open(Path::new(&network), Path::new(&timetable)).expect("ouverture du paquet");
    let open_ms = t0.elapsed().as_secs_f64() * 1000.0;

    // Premier mardi du paquet (1970-01-01 était un jeudi : (jour + 3) % 7 == 0 le lundi).
    let (first, last) = engine.service_days();
    let day = (first..=last).find(|d| (d + 3) % 7 == 1).unwrap_or(first);

    println!("### Trajets types (calcul complet de l'app)\n");
    println!(
        "{} : ouverture du paquet {:.0} ms. Mardi (jour {day}), médiane de 5 calculs.\n",
        Path::new(&timetable)
            .file_name()
            .and_then(|f| f.to_str())
            .unwrap_or("?"),
        open_ms
    );
    println!(
        "| Trajet | Heure | Trajets proposés | « Partir à » | « Arriver à » |\n|---|---|---|---|---|"
    );
    let mut worst: f64 = 0.0;
    for &(name, (alat, alon), (blat, blon)) in TRIPS {
        let mut notes = Vec::new();
        for minutes in [8 * 60, 18 * 60] {
            let opts = PlanOptions {
                epoch_day: day,
                minutes,
                ..PlanOptions::default()
            };
            let from = || Place::Point {
                lat: alat,
                lon: alon,
            };
            let to = || Place::Point {
                lat: blat,
                lon: blon,
            };
            let mut dep = Vec::new();
            let mut arr = Vec::new();
            let mut found = 0;
            for _ in 0..5 {
                let t = Instant::now();
                let plans = engine.suggest(from(), to(), &opts).expect("calcul");
                dep.push(t.elapsed().as_secs_f64() * 1000.0);
                found = plans.len();
                // « Arriver à » : même heure, prise comme heure d'arrivée (+ 1 h).
                let by = PlanOptions {
                    minutes: minutes + 60,
                    ..opts.clone()
                };
                let t = Instant::now();
                engine.suggest_arrive_by(from(), to(), &by).expect("calcul");
                arr.push(t.elapsed().as_secs_f64() * 1000.0);
            }
            let (d, a) = (median(dep), median(arr));
            worst = worst.max(d).max(a);
            println!(
                "| {name} | {}h | {found} | {d:.1} ms | {a:.1} ms |",
                minutes / 60
            );
            notes.push(format!(
                "{}h : {found} trajets, partir à {d:.1} ms, arriver à {a:.1} ms",
                minutes / 60
            ));
        }
        eprintln!("::notice title=Mesure {name}::{}", notes.join(" ; "));
    }
    println!(
        "\nPire cas : {worst:.1} ms. Mesuré sur la machine de construction (runner GitHub), pas sur un téléphone."
    );
}
