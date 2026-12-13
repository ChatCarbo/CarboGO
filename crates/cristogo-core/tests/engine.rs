//! Bout en bout : mini GTFS -> paquets -> recherche et itinéraires.

use chrono::NaiveDate;
use cristogo_core::{Engine, LegKind, Place, PlanOptions};

fn engine() -> (tempfile::TempDir, Engine) {
    let dir = tempfile::tempdir().unwrap();
    let start = NaiveDate::from_ymd_opt(2026, 12, 14).unwrap();
    cristogo_builder::run(&cristogo_builder::Options {
        gtfs: concat!(
            env!("CARGO_MANIFEST_DIR"),
            "/../cristogo-builder/tests/fixtures/mini"
        )
        .into(),
        out: dir.path().to_path_buf(),
        start,
        days: 14,
        zstd_level: 1,
    })
    .unwrap();
    let e = Engine::open(
        &dir.path().join("network.sqlite"),
        &dir.path().join("timetable.bin"),
    )
    .unwrap();
    (dir, e)
}

fn epoch(y: i32, m: u32, d: u32) -> u32 {
    (NaiveDate::from_ymd_opt(y, m, d).unwrap() - NaiveDate::from_ymd_opt(1970, 1, 1).unwrap())
        .num_days() as u32
}

fn station(e: &Engine, name: &str) -> u32 {
    e.network.search(name, 1).unwrap()[0].idx
}

#[test]
fn recherche_et_proximite() {
    let (_d, e) = engine();
    let hits = e.network.search("chat", 5).unwrap();
    assert_eq!(hits[0].name, "Châtelet", "{hits:?}");
    assert!(
        e.network
            .search("thierry", 5)
            .unwrap()
            .iter()
            .any(|s| s.name == "Château-Thierry" && !s.navigo)
    );
    assert!(e.network.search("   ", 5).unwrap().is_empty());
    let near = e.network.nearby(48.8586, 2.3472, 300.0, 5);
    assert_eq!(e.network.station(near[0].0).unwrap().name, "Châtelet");
    assert!(!e.network.line_shapes(0).unwrap().is_empty());
    assert_eq!(e.service_days(), (epoch(2026, 12, 14), epoch(2026, 12, 27)));
}

#[test]
fn itineraire_entre_deux_gares() {
    let (_d, e) = engine();
    let opts = PlanOptions {
        epoch_day: epoch(2026, 12, 14),
        minutes: 7 * 60 + 59,
        ..Default::default()
    };
    let plans = e
        .plan(
            Place::Station(station(&e, "Châtelet")),
            Place::Station(station(&e, "Nation")),
            &opts,
        )
        .unwrap();
    // Le RER rapide (8h02 -> 8h07) arrive le premier.
    let best = &plans[0];
    assert_eq!(
        (best.depart, best.arrive, best.transfers),
        (8 * 60 + 2, 8 * 60 + 7, 0)
    );
    let ride = &best.legs[0];
    assert_eq!(ride.kind, LegKind::Ride);
    let line = e.network.line(ride.line.unwrap()).unwrap();
    assert_eq!(line.short_name, "A");
    assert_eq!(
        e.network.station(ride.direction.unwrap()).unwrap().name,
        "Nation"
    );
    assert_eq!(ride.path.len(), 3);
    // Le métro est proposé ensuite.
    assert!(
        plans
            .iter()
            .any(|p| e.network.line(p.legs[0].line.unwrap()).unwrap().short_name == "1")
    );
}

#[test]
fn eviter_le_rer() {
    let (_d, e) = engine();
    let opts = PlanOptions {
        epoch_day: epoch(2026, 12, 14),
        minutes: 7 * 60 + 59,
        avoid_modes: vec![1],
        ..Default::default()
    };
    let plans = e
        .plan(
            Place::Station(station(&e, "Châtelet")),
            Place::Station(station(&e, "Nation")),
            &opts,
        )
        .unwrap();
    assert!(!plans.is_empty());
    for p in &plans {
        for l in p.legs.iter().filter(|l| l.kind == LegKind::Ride) {
            assert_ne!(e.network.line(l.line.unwrap()).unwrap().mode, 1);
        }
    }
    assert_eq!(plans[0].arrive, 8 * 60 + 9);
}

#[test]
fn depart_d_un_point_gps() {
    let (_d, e) = engine();
    let opts = PlanOptions {
        epoch_day: epoch(2026, 12, 14),
        minutes: 7 * 60 + 50,
        ..Default::default()
    };
    // À ~200 m de Châtelet.
    let plans = e
        .plan(
            Place::Point {
                lat: 48.8602,
                lon: 2.3450,
            },
            Place::Station(station(&e, "Nation")),
            &opts,
        )
        .unwrap();
    let best = &plans[0];
    assert_eq!(best.legs[0].kind, LegKind::Walk);
    assert!(best.legs[0].arrive > best.legs[0].depart);
    assert_eq!(best.legs[1].kind, LegKind::Ride);
}

#[test]
fn horaires_expires() {
    let (_d, e) = engine();
    let opts = PlanOptions {
        epoch_day: epoch(2027, 3, 1),
        minutes: 480,
        ..Default::default()
    };
    let err = e
        .plan(Place::Station(0), Place::Station(1), &opts)
        .unwrap_err();
    assert!(err.to_string().contains("mettez à jour"));
}

#[test]
fn prochains_departs_et_composition_manuelle() {
    let (_d, e) = engine();
    let day = epoch(2026, 12, 14);
    let chatelet = station(&e, "Châtelet");
    let nation = station(&e, "Nation");
    let deps = e.departures(chatelet, day, 7 * 60 + 59, 60, 2).unwrap();
    assert!(!deps.is_empty());
    assert!(deps.windows(2).all(|w| w[0].depart <= w[1].depart));
    assert!(
        deps.iter()
            .all(|d| d.depart >= 7 * 60 + 59 && d.from_station == chatelet)
    );
    // Pas plus de 2 départs par ligne et direction.
    for d in &deps {
        let n = deps
            .iter()
            .filter(|x| (x.line, x.direction) == (d.line, d.direction))
            .count();
        assert!(n <= 2);
    }
    // Deux RER A vers Nation : l'omnibus de 8h00 et le direct de 8h02.
    let rers: Vec<_> = deps
        .iter()
        .filter(|d| e.network.line(d.line).unwrap().short_name == "A" && d.direction == nation)
        .collect();
    assert_eq!(
        rers.iter().map(|d| d.depart).collect::<Vec<_>>(),
        [8 * 60, 8 * 60 + 2]
    );
    let rer = rers[1];
    let stops = e.trip_stops(rer).unwrap();
    let last = stops.iter().find(|s| s.station == nation).unwrap();
    assert_eq!(last.arrive, 8 * 60 + 7);
    let leg = e.ride_leg(rer, last.pos).unwrap();
    assert_eq!(leg.kind, LegKind::Ride);
    assert_eq!((leg.depart, leg.arrive), (8 * 60 + 2, 8 * 60 + 7));
    assert_eq!(leg.from_station, Some(chatelet));
    assert_eq!(leg.to_station, Some(nation));
    assert_eq!(leg.path.len(), leg.stops as usize + 1);
    assert!(e.ride_leg(rer, rer.pos).is_err());
    // Jour hors des horaires : erreur claire.
    assert!(
        e.departures(chatelet, epoch(2027, 3, 1), 480, 60, 2)
            .is_err()
    );
}

#[test]
fn marche_vers_les_gares_voisines() {
    let (_d, e) = engine();
    let chatelet = station(&e, "Châtelet");
    let walks = e.walks_from(chatelet);
    assert!(walks.iter().all(|&(s, m)| s != chatelet && m > 0));
}

#[test]
fn suggestions_toutes_possibilites_bus_a_la_fin() {
    let (_d, e) = engine();
    let chatelet = station(&e, "Châtelet");
    let nation = station(&e, "Nation");
    let opts = PlanOptions {
        epoch_day: epoch(2026, 12, 14),
        minutes: 7 * 60 + 59,
        ..Default::default()
    };
    let plans = e
        .suggest(Place::Station(chatelet), Place::Station(nation), &opts)
        .unwrap();
    let short = |p: &cristogo_core::JourneyPlan| -> Vec<String> {
        p.legs
            .iter()
            .filter_map(|l| l.line)
            .map(|l| e.network.line(l).unwrap().short_name.clone())
            .collect()
    };
    // Le RER A rapide d'abord, et le métro 1 aussi proposé.
    assert_eq!(short(&plans[0]), ["A"]);
    assert_eq!(plans[0].arrive, 8 * 60 + 7);
    assert!(plans.iter().any(|p| short(p) == ["1"]));
    // Pas de doublon exact.
    for (i, a) in plans.iter().enumerate() {
        for b in &plans[i + 1..] {
            assert!(!(a.depart == b.depart && a.arrive == b.arrive && short(a) == short(b)));
        }
    }
}

#[test]
fn gare_evitee_non_traversee() {
    let (_d, e) = engine();
    let chatelet = station(&e, "Châtelet");
    let nation = station(&e, "Nation");
    let gdl = station(&e, "Gare de Lyon");
    // À 7h59, le métro 1 et le RER A passent tous deux par Gare de Lyon.
    let opts = PlanOptions {
        epoch_day: epoch(2026, 12, 14),
        minutes: 7 * 60 + 59,
        avoid_stations: vec![gdl],
        ..Default::default()
    };
    let plans = e
        .suggest(Place::Station(chatelet), Place::Station(nation), &opts)
        .unwrap();
    let gdl_pos = {
        let s = e.network.station(gdl).unwrap();
        (s.lat, s.lon)
    };
    for p in &plans {
        for l in &p.legs {
            assert!(
                !l.path.contains(&gdl_pos),
                "trajet par Gare de Lyon : {p:?}"
            );
        }
    }
    // Le soir, le bus de remplacement direct (sans Gare de Lyon) reste proposé.
    let soir = PlanOptions {
        minutes: 21 * 60 + 50,
        ..opts
    };
    let plans = e
        .suggest(Place::Station(chatelet), Place::Station(nation), &soir)
        .unwrap();
    assert!(!plans.is_empty());
    assert!(plans.iter().all(|p| {
        p.legs
            .iter()
            .all(|l| l.line.is_none_or(|x| e.network.line(x).unwrap().mode == 4))
    }));
}

#[test]
fn depart_depuis_les_gares_choisies_sur_la_carte() {
    let (_d, e) = engine();
    let chatelet = station(&e, "Châtelet");
    let gdl = station(&e, "Gare de Lyon");
    let nation = station(&e, "Nation");
    let opts = PlanOptions {
        epoch_day: epoch(2026, 12, 14),
        minutes: 7 * 60,
        ..Default::default()
    };
    // Adresse près de Châtelet, mais l'utilisateur ne veut monter qu'à Gare de Lyon.
    let from = Place::Stations {
        lat: 48.8602,
        lon: 2.3450,
        stations: vec![gdl],
    };
    let plans = e.suggest(from, Place::Station(nation), &opts).unwrap();
    assert!(!plans.is_empty());
    for p in &plans {
        assert_eq!(p.legs[0].kind, LegKind::Walk);
        assert_eq!(p.legs[0].to_station, Some(gdl));
        let first_ride = p.legs.iter().find(|l| l.kind == LegKind::Ride).unwrap();
        assert_eq!(first_ride.from_station, Some(gdl));
        assert_ne!(first_ride.from_station, Some(chatelet));
    }
}
