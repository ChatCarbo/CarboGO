//! Tests de régression de l'audit (C01-C12, C35, C36) sur le moteur.

use carbogo_core::{
    CancelledTrip, Engine, JourneyLeg, JourneyPlan, LegKind, Place, PlanOptions, distance_m,
};
use chrono::NaiveDate;
use std::fmt::Write as _;
use std::path::Path;

const START: (i32, u32, u32) = (2026, 12, 14);

fn epoch(y: i32, m: u32, d: u32) -> u32 {
    (NaiveDate::from_ymd_opt(y, m, d).unwrap() - NaiveDate::from_ymd_opt(1970, 1, 1).unwrap())
        .num_days() as u32
}

fn day0() -> u32 {
    epoch(START.0, START.1, START.2)
}

fn build(gtfs: &Path, start: NaiveDate, validations: bool) -> tempfile::TempDir {
    let dir = tempfile::tempdir().unwrap();
    carbogo_builder::run(&carbogo_builder::Options {
        gtfs: gtfs.to_path_buf(),
        out: dir.path().to_path_buf(),
        start,
        days: 3,
        zstd_level: 1,
        validations: validations.then(|| {
            concat!(
                env!("CARGO_MANIFEST_DIR"),
                "/../carbogo-builder/tests/fixtures/validations"
            )
            .into()
        }),
    })
    .unwrap();
    dir
}

fn open(dir: &Path) -> carbogo_core::Result<Engine> {
    Engine::open(&dir.join("network.sqlite"), &dir.join("timetable.bin"))
}

fn mini() -> &'static Path {
    Path::new(concat!(
        env!("CARGO_MANIFEST_DIR"),
        "/../carbogo-builder/tests/fixtures/mini"
    ))
}

fn start(offset_days: i64) -> NaiveDate {
    NaiveDate::from_ymd_opt(START.0, START.1, START.2).unwrap()
        + chrono::Duration::days(offset_days)
}

const ROWS: usize = 11;
const COLS: usize = 41;

fn hms(m: u32) -> String {
    format!("{:02}:{:02}:00", m / 60, m % 60)
}

/// Réseau en grille : 11 lignes est-ouest (gares tous les 0,004° de longitude,
/// ~290 m) espacées de 0,01° de latitude, 5 lignes nord-sud, et une ligne de
/// nuit avec des courses à 23:55, 00:15 et 25:00.
fn grid() -> tempfile::TempDir {
    let dir = tempfile::tempdir().unwrap();
    let w = |n: &str, s: String| std::fs::write(dir.path().join(n), s).unwrap();
    w("agency.txt", "agency_id,agency_name\nA,RATP\n".into());
    w(
        "calendar.txt",
        "service_id,monday,tuesday,wednesday,thursday,friday,saturday,sunday,start_date,end_date\nS,1,1,1,1,1,1,1,20261201,20270131\n".into(),
    );
    let mut stops = String::from("stop_id,stop_name,stop_lat,stop_lon\n");
    for r in 0..ROWS {
        for c in 0..COLS {
            writeln!(
                stops,
                "g{r}_{c},G{r}-{c},{:.4},{:.4}",
                48.80 + r as f64 * 0.01,
                2.20 + c as f64 * 0.004
            )
            .unwrap();
        }
    }
    stops.push_str("na,Nuit A,48.95,2.50\nnb,Nuit B,48.96,2.51\n");
    w("stops.txt", stops);
    let mut routes = String::from("route_id,agency_id,route_short_name,route_type\n");
    let mut trips = String::from("route_id,service_id,trip_id\n");
    let mut st = String::from("trip_id,arrival_time,departure_time,stop_id,stop_sequence\n");
    for r in 0..ROWS {
        writeln!(routes, "R{r},A,R{r},1").unwrap();
        for k in 0..7u32 {
            let t = format!("r{r}_{k}");
            writeln!(trips, "R{r},S,{t}").unwrap();
            let t0 = 6 * 60 + k * 30 + r as u32 * 3;
            for c in 0..COLS {
                let m = hms(t0 + c as u32);
                writeln!(st, "{t},{m},{m},g{r}_{c},{c}").unwrap();
            }
        }
    }
    for c in (0..COLS).step_by(10) {
        writeln!(routes, "C{c},A,C{c},0").unwrap();
        for k in 0..10u32 {
            let t = format!("c{c}_{k}");
            writeln!(trips, "C{c},S,{t}").unwrap();
            let t0 = 6 * 60 + 7 + k * 20 + c as u32 / 5;
            for r in 0..ROWS {
                let m = hms(t0 + 2 * r as u32);
                writeln!(st, "{t},{m},{m},g{r}_{c},{r}").unwrap();
            }
        }
    }
    routes.push_str("N,A,N,0\n");
    for (t, dep) in [("n1", 25 * 60), ("n2", 15), ("n3", 23 * 60 + 55)] {
        writeln!(trips, "N,S,{t}").unwrap();
        writeln!(st, "{t},{0},{0},na,1", hms(dep)).unwrap();
        writeln!(st, "{t},{0},{0},nb,2", hms(dep + 10)).unwrap();
    }
    w("routes.txt", routes);
    w("trips.txt", trips);
    w("stop_times.txt", st);
    dir
}

fn station(e: &Engine, name: &str) -> u32 {
    e.network
        .stations()
        .iter()
        .find(|s| s.name == name)
        .unwrap_or_else(|| panic!("{name}"))
        .idx
}

/// C01 : `nearby` rend exactement les gares d'un balayage exhaustif, pour
/// 400 m, 1 km et 5 km, dans toutes les directions.
#[test]
fn gares_proches_comme_un_balayage_exhaustif() {
    let g = grid();
    let out = build(g.path(), start(0), false);
    let e = open(out.path()).unwrap();
    let mut seed = 12345u64;
    let mut rnd = || {
        seed = seed
            .wrapping_mul(6364136223846793005)
            .wrapping_add(1442695040888963407);
        (seed >> 11) as f64 / (1u64 << 53) as f64
    };
    for radius in [400.0, 1000.0, 5000.0] {
        for _ in 0..60 {
            let lat = 48.80 + rnd() * 0.10;
            let lon = 2.20 + rnd() * 0.16;
            let mut got: Vec<u32> = e
                .network
                .nearby(lat, lon, radius, usize::MAX)
                .iter()
                .map(|x| x.0)
                .collect();
            let mut want: Vec<u32> = e
                .network
                .stations()
                .iter()
                .filter(|s| distance_m((lat, lon), (s.lat, s.lon)) <= radius)
                .map(|s| s.idx)
                .collect();
            got.sort_unstable();
            want.sort_unstable();
            assert_eq!(got, want, "rayon {radius} autour de {lat},{lon}");
        }
    }
    // Entrées invalides : aucune gare, pas de panique (C09).
    assert!(e.network.nearby(f64::NAN, 2.3, 500.0, 10).is_empty());
    assert!(e.network.nearby(48.85, 2.3, f64::INFINITY, 10).is_empty());
    assert!(e.network.nearby(48.85, 2.3, -1.0, 10).is_empty());
}

/// C02 : « Arriver à » donne le départ le plus tardif, comparé à un oracle qui
/// essaie toutes les minutes en descendant depuis l'heure voulue.
#[test]
fn arriver_a_comparaison_avec_un_oracle() {
    let g = grid();
    let out = build(g.path(), start(0), false);
    let e = open(out.path()).unwrap();
    let opts = |m: u32| PlanOptions {
        epoch_day: day0(),
        minutes: m,
        max_walk_m: 0.0,
        departures: 0,
        ..Default::default()
    };
    let arrive = |a: u32, b: u32, t: u32| {
        e.plan(Place::Station(a), Place::Station(b), &opts(t))
            .unwrap()
            .iter()
            .map(|p| p.arrive)
            .min()
            .unwrap_or(u32::MAX)
    };
    let cases = [
        ("G0-0", "G0-40", 6 * 60 + 40), // premier train, juste à temps
        ("G0-0", "G0-40", 6 * 60 + 39), // aucun trajet à temps
        ("G0-0", "G0-40", 8 * 60 + 15), // ligne à la demi-heure
        ("G0-0", "G10-40", 9 * 60),     // avec correspondance
        ("G3-5", "G9-30", 10 * 60),
        ("G10-40", "G0-0", 9 * 60 + 30),
        ("G2-0", "G7-20", 7 * 60 + 5),
        ("G0-0", "G0-40", 12 * 60), // dernier train bien avant l'heure voulue
        ("G3-5", "G9-30", 13 * 60),
    ];
    for (a, b, deadline) in cases {
        let (a, b) = (station(&e, a), station(&e, b));
        let oracle = (0..=deadline).rev().find(|&t| arrive(a, b, t) <= deadline);
        let plans = e
            .suggest_arrive_by(Place::Station(a), Place::Station(b), &opts(deadline))
            .unwrap();
        assert!(plans.iter().all(|p| p.arrive <= deadline));
        assert_eq!(
            plans.first().map(|p| p.depart),
            oracle,
            "{a} -> {b} avant {deadline}"
        );
        let exact = e
            .latest_departure(
                &Place::Station(a),
                &Place::Station(b),
                &opts(deadline),
                0,
                deadline,
            )
            .unwrap();
        assert_eq!(exact, oracle);
    }
}

/// C03 : départs de la veille (après minuit), du jour et du lendemain dans le
/// repère du jour demandé, avec les arrêts suivants et l'étape correspondante.
#[test]
fn departs_autour_de_minuit() {
    let g = grid();
    let out = build(g.path(), start(0), false);
    let e = open(out.path()).unwrap();
    let na = station(&e, "Nuit A");
    // Jour 0 à 23:50 : 23:55 du jour, 00:15 du lendemain (1455), 25:00 du jour (1500).
    let deps = e.departures(na, day0(), 23 * 60 + 50, 120, 5).unwrap();
    let got: Vec<(u32, i8)> = deps.iter().map(|d| (d.depart, d.day_offset)).collect();
    assert_eq!(got, [(1435, 0), (1455, 1), (1500, 0)], "{deps:?}");
    let next = deps[1];
    let stops = e.trip_stops(&next).unwrap();
    assert_eq!(stops.len(), 1);
    assert_eq!(stops[0].arrive, 1465);
    let leg = e.ride_leg(&next, stops[0].pos).unwrap();
    assert_eq!((leg.depart, leg.arrive), (1455, 1465));
    // Jour 1 à 00:00 : 00:15 du jour et 25:00 de la veille (60).
    let deps = e.departures(na, day0() + 1, 0, 90, 5).unwrap();
    let got: Vec<(u32, i8)> = deps.iter().map(|d| (d.depart, d.day_offset)).collect();
    assert_eq!(got, [(15, 0), (60, -1)], "{deps:?}");
    let stops = e.trip_stops(&deps[1]).unwrap();
    assert_eq!(stops[0].arrive, 70);
    // Dernier jour : pas de lendemain dans le paquet, pas d'erreur.
    let deps = e.departures(na, day0() + 2, 23 * 60 + 50, 120, 5).unwrap();
    assert!(deps.iter().all(|d| d.day_offset <= 0));
}

/// C05 / D02 : deux générations différentes (même nombre de gares) sont
/// refusées ensemble ; un paquet tronqué aussi.
#[test]
fn generations_melangees_refusees() {
    let a = build(mini(), start(0), true);
    let b = build(mini(), start(1), true);
    let ea = open(a.path()).unwrap();
    let eb = open(b.path()).unwrap();
    assert_ne!(ea.dataset_id(), eb.dataset_id());
    assert_ne!(ea.dataset_id(), 0);
    assert_eq!(ea.network.stations().len(), eb.network.stations().len());
    let mixed = Engine::open(
        &a.path().join("network.sqlite"),
        &b.path().join("timetable.bin"),
    );
    assert!(mixed.is_err());
    let bytes = std::fs::read(a.path().join("timetable.bin")).unwrap();
    let cut = a.path().join("tronque.bin");
    std::fs::write(&cut, &bytes[..bytes.len() - 8]).unwrap();
    assert!(Engine::open(&a.path().join("network.sqlite"), &cut).is_err());
}

/// Réouverture d'un paquet déjà vérifié : mêmes trajets, et les fichiers tronqués ou de
/// générations différentes sont toujours refusés.
#[test]
fn reouverture_sans_tout_relire() {
    let a = build(mini(), start(0), true);
    let b = build(mini(), start(1), true);
    let (net, tt) = (
        a.path().join("network.sqlite"),
        a.path().join("timetable.bin"),
    );
    let full = Engine::open(&net, &tt).unwrap();
    let fast = Engine::open_verified(&net, &tt).unwrap();
    assert_eq!(full.dataset_id(), fast.dataset_id());
    let opts = PlanOptions {
        epoch_day: day0(),
        minutes: 480,
        ..Default::default()
    };
    let n = full.network.stations().len() as u32;
    let plans = |e: &Engine| {
        (1..n)
            .map(|to| format!("{:?}", e.plan(Place::Station(0), Place::Station(to), &opts)))
            .collect::<Vec<_>>()
    };
    let expected = plans(&full);
    assert!(expected.iter().any(|p| p.contains("legs")));
    assert_eq!(expected, plans(&fast));
    assert!(Engine::open_verified(&net, &b.path().join("timetable.bin")).is_err());
    let bytes = std::fs::read(&tt).unwrap();
    let cut = a.path().join("tronque.bin");
    std::fs::write(&cut, &bytes[..bytes.len() - 8]).unwrap();
    assert!(Engine::open_verified(&net, &cut).is_err());
}

/// Fichiers abîmés sans changer de taille : retrouvés par la relecture complète.
#[test]
fn fichiers_abimes_retrouves() {
    let a = build(mini(), start(0), true);
    let (net, tt) = (
        a.path().join("network.sqlite"),
        a.path().join("timetable.bin"),
    );
    Engine::check_files(&net, &tt).unwrap();
    for file in [&net, &tt] {
        let good = std::fs::read(file).unwrap();
        let mut bad = good.clone();
        let half = bad.len() / 2;
        bad[half..].fill(0xff);
        std::fs::write(file, &bad).unwrap();
        assert!(Engine::check_files(&net, &tt).is_err(), "{file:?}");
        std::fs::write(file, &good).unwrap();
    }
    Engine::check_files(&net, &tt).unwrap();
}

fn tamper(dir: &Path, sql: &str) -> carbogo_core::Result<Engine> {
    let copy = tempfile::tempdir().unwrap();
    for f in ["network.sqlite", "timetable.bin"] {
        std::fs::copy(dir.join(f), copy.path().join(f)).unwrap();
    }
    rusqlite::Connection::open(copy.path().join("network.sqlite"))
        .unwrap()
        .execute_batch(sql)
        .unwrap();
    let r = open(copy.path());
    drop(copy);
    r
}

/// C07 : une base réseau incohérente est refusée à l'ouverture.
#[test]
fn base_reseau_incoherente_refusee() {
    let a = build(mini(), start(0), true);
    assert!(tamper(a.path(), "SELECT 1").is_ok());
    for sql in [
        "UPDATE crowd SET levels = '12' WHERE station_idx = (SELECT MIN(station_idx) FROM crowd)",
        "UPDATE crowd SET levels = '9' || substr(levels, 2) WHERE station_idx = (SELECT MIN(station_idx) FROM crowd)",
        "UPDATE stations SET station_idx = station_idx + 1000 WHERE station_idx = (SELECT MAX(station_idx) FROM stations)",
        "UPDATE stations SET lat = 'x' WHERE station_idx = 0",
        "INSERT INTO station_lines VALUES (0, 9999)",
        "UPDATE meta SET value = '0000000000000001' WHERE key = 'dataset_id'",
    ] {
        assert!(tamper(a.path(), sql).is_err(), "accepté : {sql}");
    }
}

/// C09 / C35 : paramètres invalides rejetés sans panique.
#[test]
fn parametres_invalides() {
    let a = build(mini(), start(0), true);
    let e = open(a.path()).unwrap();
    let s = e.network.stations()[0].idx;
    let n = e.network.stations().len() as u32;
    let ok = PlanOptions {
        epoch_day: day0(),
        minutes: 480,
        ..Default::default()
    };
    let bad = [
        PlanOptions {
            walk_speed: 0.0,
            ..ok.clone()
        },
        PlanOptions {
            walk_speed: f64::NAN,
            ..ok.clone()
        },
        PlanOptions {
            max_walk_m: f64::INFINITY,
            ..ok.clone()
        },
        PlanOptions {
            max_walk_m: -5.0,
            ..ok.clone()
        },
        PlanOptions {
            minutes: u32::MAX,
            ..ok.clone()
        },
    ];
    for o in &bad {
        assert!(
            e.plan(Place::Station(s), Place::Station(s + 1), o).is_err(),
            "{o:?}"
        );
        assert!(
            e.suggest(Place::Station(s), Place::Station(s + 1), o)
                .is_err(),
            "{o:?}"
        );
    }
    let nan = Place::Point {
        lat: f64::NAN,
        lon: 2.3,
    };
    assert!(e.plan(nan.clone(), Place::Station(s), &ok).is_err());
    assert!(e.suggest_arrive_by(Place::Station(s), nan, &ok).is_err());
    assert!(e.plan(Place::Station(n), Place::Station(s), &ok).is_err());
    assert!(e.departures(n, day0(), 480, 60, 2).is_err());
    assert!(e.departures(s, day0(), 480, u32::MAX, 2).is_err());
    assert!(e.departures(s, day0(), u32::MAX, 60, 2).is_err());
    assert!(
        e.plan(Place::Station(s), Place::Station(s + 1), &ok)
            .is_ok()
    );
}

/// C10 / C36 : un départ d'une autre génération, ou incohérent, est refusé.
#[test]
fn depart_d_une_autre_generation_refuse() {
    let a = build(mini(), start(0), true);
    let b = build(mini(), start(1), true);
    let (ea, eb) = (open(a.path()).unwrap(), open(b.path()).unwrap());
    let chat = ea.network.search("Châtelet", 1).unwrap()[0].idx;
    let dep = ea.departures(chat, day0() + 1, 7 * 60 + 59, 60, 2).unwrap()[0];
    assert_eq!(dep.dataset_id, ea.dataset_id());
    assert!(ea.trip_stops(&dep).is_ok());
    assert!(eb.trip_stops(&dep).is_err());
    assert!(eb.ride_leg(&dep, dep.pos + 1).is_err());
    let mut forged = dep;
    forged.trip = 10_000;
    assert!(ea.trip_stops(&forged).is_err());
    let mut forged = dep;
    forged.from_station = forged.direction;
    assert!(ea.trip_stops(&forged).is_err());
    let mut forged = dep;
    forged.day_offset = 7;
    assert!(ea.trip_stops(&forged).is_err());
}

/// C12 : sans la position du quai de correspondance, pas de conseil de placement
/// (le centre de la gare ne dit rien de l'escalier).
#[test]
fn pas_de_conseil_sans_quai() {
    let a = build(mini(), start(0), true);
    let e = open(a.path()).unwrap();
    let st = |n: &str| e.network.search(n, 1).unwrap()[0].idx;
    let line = |n: &str| {
        e.network
            .lines()
            .iter()
            .find(|l| l.short_name == n)
            .unwrap()
            .idx
    };
    let (chat, gdl, nation) = (st("Châtelet"), st("Gare de Lyon"), st("Nation"));
    let (m1, ra) = (line("1"), line("A"));
    let ride = |l: u32, s: Vec<u32>| JourneyLeg {
        kind: LegKind::Ride,
        line: Some(l),
        from_station: s.first().copied(),
        to_station: s.last().copied(),
        direction: None,
        depart: 480,
        arrive: 490,
        stops: s.len() as u32 - 1,
        path: Vec::new(),
        times: vec![480; s.len()],
        stations: s,
        trip_id: None,
        service_day: None,
        exit: None,
    };
    let plan = JourneyPlan {
        depart: 480,
        arrive: 500,
        transfers: 1,
        legs: vec![ride(m1, vec![chat, gdl]), ride(ra, vec![gdl, nation])],
    };
    assert!(e.placements(&plan)[0].is_some());
    for sql in [
        format!("DELETE FROM quays WHERE station_idx = {gdl} AND line_idx = {ra}"),
        format!("DELETE FROM quays WHERE station_idx = {gdl} AND line_idx = {m1}"),
    ] {
        let t = tamper(a.path(), &sql).unwrap();
        assert_eq!(t.placements(&plan)[0], None, "{sql}");
    }
}

/// C08 : dans « Sobre », la marche entre deux gares compte dans les 30 minutes de
/// vélo et de marche ; le changement de quai dans une gare, non.
#[test]
fn sobre_compte_la_marche_entre_deux_gares() {
    let dir = tempfile::tempdir().unwrap();
    let w = |n: &str, s: &str| std::fs::write(dir.path().join(n), s).unwrap();
    w("agency.txt", "agency_id,agency_name\nA,RATP\n");
    w(
        "calendar.txt",
        "service_id,monday,tuesday,wednesday,thursday,friday,saturday,sunday,start_date,end_date\nS,1,1,1,1,1,1,1,20261201,20270131\n",
    );
    // A -> B en métro, 18 min à pied de B à C (transfers.txt), C -> D en métro.
    w(
        "stops.txt",
        "stop_id,stop_name,stop_lat,stop_lon\na,Alpha,48.8500,2.3000\nb,Bravo,48.8500,2.3400\nc,Charlie,48.8600,2.3500\nd,Delta,48.8600,2.4000\n",
    );
    w(
        "routes.txt",
        "route_id,agency_id,route_short_name,route_type\nM1,A,1,1\nM2,A,2,1\n",
    );
    w(
        "trips.txt",
        "route_id,service_id,trip_id\nM1,S,t1\nM2,S,t2\n",
    );
    w(
        "stop_times.txt",
        "trip_id,arrival_time,departure_time,stop_id,stop_sequence\n\
         t1,08:20:00,08:20:00,a,1\nt1,08:30:00,08:30:00,b,2\n\
         t2,09:00:00,09:00:00,c,1\nt2,09:10:00,09:10:00,d,2\n",
    );
    w(
        "transfers.txt",
        "from_stop_id,to_stop_id,transfer_type,min_transfer_time\nb,c,2,1080\n",
    );
    let out = build(dir.path(), start(0), false);
    let e = open(out.path()).unwrap();
    let delta = station(&e, "Delta");
    let opts = PlanOptions {
        epoch_day: day0(),
        minutes: 8 * 60,
        ..Default::default()
    };
    // Point à ~1 km d'Alpha : 18 min à pied (1,3 × 1 km à 75 m/min), 8 min à vélo
    // avec le stationnement. À pied, 18 + 18 = 36 min > 30 : écarté. À vélo,
    // 8 + 18 = 26 min : gardé.
    let from = Place::Point {
        lat: 48.8590,
        lon: 2.3000,
    };
    let plans = e.suggest_sober(from, Place::Station(delta), &opts).unwrap();
    assert!(!plans.is_empty());
    assert!(
        plans.iter().all(|p| p.legs[0].kind == LegKind::Bike),
        "{plans:?}"
    );
    for p in &plans {
        let soft: u32 = p
            .legs
            .iter()
            .filter(|l| l.kind != LegKind::Ride)
            .filter(|l| {
                l.from_station.is_none() || l.to_station.is_none() || l.from_station != l.to_station
            })
            .map(|l| l.arrive - l.depart)
            .sum();
        assert!(soft <= 30, "{soft} min : {p:?}");
    }
}

/// C16 : chaque étape en véhicule garde le `trip_id` GTFS de sa course pour son
/// jour de service, y compris quand des courses identiques de jours différents
/// sont fusionnées ; deux courses GTFS identiques le même jour : aucun choix.
#[test]
fn identite_gtfs_des_courses() {
    let dir = tempfile::tempdir().unwrap();
    let w = |n: &str, s: &str| std::fs::write(dir.path().join(n), s).unwrap();
    w("agency.txt", "agency_id,agency_name\nA,RATP\n");
    w(
        "calendar_dates.txt",
        "service_id,date,exception_type\nL,20261214,1\nM,20261215,1\nX,20261216,1\n",
    );
    w(
        "stops.txt",
        "stop_id,stop_name,stop_lat,stop_lon\na,Alpha,48.85,2.30\nb,Bravo,48.86,2.31\n",
    );
    w(
        "routes.txt",
        "route_id,agency_id,route_short_name,route_type\nM1,A,1,1\n",
    );
    w(
        "trips.txt",
        "route_id,service_id,trip_id\nM1,L,lundi\nM1,M,mardi\nM1,X,mercredi-1\nM1,X,mercredi-2\n",
    );
    let mut st = String::from("trip_id,arrival_time,departure_time,stop_id,stop_sequence\n");
    for t in ["lundi", "mardi", "mercredi-1", "mercredi-2"] {
        st.push_str(&format!(
            "{t},08:00:00,08:00:00,a,1\n{t},08:10:00,08:10:00,b,2\n"
        ));
    }
    w("stop_times.txt", &st);
    let out = build(dir.path(), start(0), false);
    let e = open(out.path()).unwrap();
    let (a, b) = (station(&e, "Alpha"), station(&e, "Bravo"));
    let ride = |d: u32| {
        let opts = PlanOptions {
            epoch_day: day0() + d,
            minutes: 7 * 60 + 50,
            ..Default::default()
        };
        let p = e.plan(Place::Station(a), Place::Station(b), &opts).unwrap();
        p[0].legs
            .iter()
            .find(|l| l.kind == LegKind::Ride)
            .map(|l| (l.trip_id.clone(), l.service_day))
            .unwrap()
    };
    assert_eq!(ride(0), (Some("lundi".into()), Some(day0())));
    assert_eq!(ride(1), (Some("mardi".into()), Some(day0() + 1)));
    assert_eq!(ride(2), (None, Some(day0() + 2)));
    // Courses annoncées supprimées : écartées le jour dit, ou au passage le plus proche si
    // le réseau ne donne pas le jour. Fusionnée avec une autre : seulement si les deux le sont.
    let runs = |d: u32, trips: &[(&str, Option<u32>)], at: u32| {
        let opts = PlanOptions {
            epoch_day: day0() + d,
            minutes: 7 * 60 + 50,
            cancelled: trips
                .iter()
                .map(|&(id, day)| CancelledTrip {
                    trip_id: id.into(),
                    service_day: day.map(|n| day0() + n),
                })
                .collect(),
            cancelled_at: (day0() + at) * 1440 + 7 * 60,
            ..Default::default()
        };
        let p = e.plan(Place::Station(a), Place::Station(b), &opts).unwrap();
        p.iter()
            .any(|p| p.legs.iter().any(|l| l.kind == LegKind::Ride))
    };
    assert!(!runs(0, &[("lundi", Some(0))], 0));
    assert!(runs(0, &[("lundi", Some(1)), ("mardi", Some(1))], 0));
    assert!(!runs(1, &[("mardi", None)], 1));
    assert!(runs(1, &[("mardi", None)], 0));
    assert!(runs(2, &[("mercredi-1", None)], 2));
    assert!(!runs(
        2,
        &[("mercredi-1", None), ("mercredi-2", Some(2))],
        2
    ));
    // Table incohérente avec le paquet horaires : refusée.
    assert!(tamper(out.path(), "INSERT INTO trip_ids VALUES (999, 1, 'x')").is_err());
    assert!(tamper(out.path(), "INSERT INTO trip_ids VALUES (0, 0, 'y')").is_err());
    // Ancien paquet sans la table : accepté, sans identité.
    let old = tamper(out.path(), "DROP TABLE trip_ids").unwrap();
    let p = old
        .plan(
            Place::Station(a),
            Place::Station(b),
            &PlanOptions {
                epoch_day: day0(),
                minutes: 470,
                ..Default::default()
            },
        )
        .unwrap();
    assert!(p[0].legs.iter().all(|l| l.trip_id.is_none()));
}

/// Un trajet direct plus lent reste proposé, mais pas des heures plus tard (retour du 28/12 :
/// Montparnasse → Gare de Lyon à 8 h 40 proposait le bus de nuit N02 de 23 h 55).
#[test]
fn trajet_direct_propose_seulement_s_il_part_bientot() {
    let direct_kept = |depart: &str, arrive: &str| {
        let dir = tempfile::tempdir().unwrap();
        let w = |n: &str, s: &str| std::fs::write(dir.path().join(n), s).unwrap();
        w("agency.txt", "agency_id,agency_name\nA,RATP\n");
        w(
            "calendar_dates.txt",
            "service_id,date,exception_type\nL,20261214,1\n",
        );
        w(
            "stops.txt",
            "stop_id,stop_name,stop_lat,stop_lon\na,Alpha,48.80,2.20\nb,Bravo,48.90,2.40\nc,Charlie,48.85,2.30\n",
        );
        w(
            "routes.txt",
            "route_id,agency_id,route_short_name,route_type\nM4,A,4,1\nM14,A,14,1\nBUS,A,N02,3\n",
        );
        w(
            "trips.txt",
            "route_id,service_id,trip_id\nM4,L,m4\nM14,L,m14\nBUS,L,bus\n",
        );
        w(
            "stop_times.txt",
            &format!(
                "trip_id,arrival_time,departure_time,stop_id,stop_sequence\n\
                 m4,08:00:00,08:00:00,a,1\nm4,08:10:00,08:10:00,c,2\n\
                 m14,08:15:00,08:15:00,c,1\nm14,08:25:00,08:25:00,b,2\n\
                 bus,{depart},{depart},a,1\nbus,{arrive},{arrive},b,2\n"
            ),
        );
        let out = build(dir.path(), start(0), false);
        let e = open(out.path()).unwrap();
        let opts = PlanOptions {
            epoch_day: day0(),
            minutes: 7 * 60 + 55,
            ..Default::default()
        };
        let (a, b) = (station(&e, "Alpha"), station(&e, "Bravo"));
        let plans = e
            .suggest(Place::Station(a), Place::Station(b), &opts)
            .unwrap();
        assert!(plans.iter().any(|p| p.transfers == 1), "{plans:?}");
        plans.iter().any(|p| p.transfers == 0)
    };
    assert!(direct_kept("08:30:00", "09:20:00"));
    assert!(!direct_kept("23:55:00", "24:13:00"));
}
