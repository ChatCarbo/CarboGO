//! Contrôles du GTFS et règles de construction (audit C14, C15, C19, C23-C30).

use carbogo_builder::build::{TimesError, Window, build, times_in_minutes};
use carbogo_builder::gtfs::{Gtfs, StopTime};
use carbogo_raptor::format::{AlignedBytes, NO_DROP_OFF, NO_PICKUP};
use carbogo_raptor::{Avoid, Query, Raptor, Timetable};
use chrono::NaiveDate;
use std::path::Path;

/// Écrit un petit GTFS dans un dossier temporaire. `extra` : fichiers en plus ou remplacés.
fn gtfs(extra: &[(&str, &str)]) -> tempfile::TempDir {
    let dir = tempfile::tempdir().unwrap();
    let base = [
        ("agency.txt", "agency_id,agency_name\nA,RATP\n"),
        (
            "routes.txt",
            "route_id,agency_id,route_short_name,route_type\nM1,A,1,1\nM2,A,2,1\n",
        ),
        (
            "stops.txt",
            "stop_id,stop_name,stop_lat,stop_lon,location_type,parent_station\n\
             P,Gare,48.85,2.35,1,\n\
             S1,Gare,48.8501,2.3501,0,P\n\
             S2,Gare,48.8502,2.3502,0,P\n\
             X,Loin,48.86,2.36,0,\n\
             Y,Ailleurs,48.87,2.37,0,\n",
        ),
        (
            "calendar.txt",
            "service_id,monday,tuesday,wednesday,thursday,friday,saturday,sunday,start_date,end_date\nS,1,1,1,1,1,1,1,20261201,20270131\n",
        ),
        (
            "trips.txt",
            "route_id,service_id,trip_id\nM1,S,t1\nM2,S,t2\n",
        ),
        (
            "stop_times.txt",
            "trip_id,arrival_time,departure_time,stop_id,stop_sequence\n\
             t1,08:00:00,08:00:00,X,1\nt1,08:10:00,08:10:00,S1,2\n\
             t2,08:20:00,08:20:00,S2,1\nt2,08:30:00,08:30:00,Y,2\n",
        ),
    ];
    for (name, text) in base {
        if !extra.iter().any(|(n, _)| *n == name) {
            std::fs::write(dir.path().join(name), text).unwrap();
        }
    }
    for (name, text) in extra {
        std::fs::write(dir.path().join(name), text).unwrap();
    }
    dir
}

fn window() -> Window {
    Window {
        start: NaiveDate::from_ymd_opt(2026, 12, 14).unwrap(),
        days: 2,
    }
}

fn load(dir: &Path) -> Gtfs {
    Gtfs::load(dir).unwrap()
}

/// Arrêt du paquet horaires de la gare « Gare » desservi par la ligne GTFS `route`
/// (S1 par M1, S2 par M2 dans le GTFS de base).
fn tt_stop(tt: &Timetable, m: &carbogo_builder::build::Model, route: &str) -> u32 {
    let station = m.stations.iter().position(|s| s.name == "Gare").unwrap() as u32;
    let line = m.lines.iter().position(|l| l.line_id == route).unwrap() as u32;
    (0..tt.n_stops() as u32)
        .find(|&s| {
            tt.stop_station[s as usize] == station
                && tt
                    .routes_at(s as usize)
                    .iter()
                    .any(|sr| tt.route_line[sr.route as usize] == line)
        })
        .unwrap()
}

fn journey(tt: &Timetable, from: u32, to: u32) -> Option<u32> {
    let mut r = Raptor::new(tt);
    r.route(
        &Query {
            origins: vec![(from, 0)],
            targets: vec![(to, 0)],
            day: 0,
            depart: 470,
            max_transfers: 3,
            walk_pct: 100,
        },
        &Avoid::none(tt),
    )
    .iter()
    .map(|j| j.arrive)
    .min()
}

/// R04 / C14 : S1 -> S2 interdit (transfer_type 3) dans la même gare : la
/// génération automatique ne la recrée pas ; S2 -> S1 reste permise.
#[test]
fn correspondance_interdite_dans_une_gare() {
    let x = |forbid: &str| {
        let dir = gtfs(&[("transfers.txt", forbid)]);
        let g = load(dir.path());
        let m = build(&g, window());
        let b = AlignedBytes::new(&m.timetable.to_bytes());
        let tt = Timetable::from_bytes_checked(b.as_bytes()).unwrap();
        let (s1, s2) = (tt_stop(&tt, &m, "M1"), tt_stop(&tt, &m, "M2"));
        let s1_to_s2 = tt.transfers_from(s1 as usize).iter().any(|t| t.to == s2);
        let s2_to_s1 = tt.transfers_from(s2 as usize).iter().any(|t| t.to == s1);
        (s1_to_s2, s2_to_s1, m.stats.transfers_forbidden)
    };
    assert_eq!(
        x("from_stop_id,to_stop_id,transfer_type\n"),
        (true, true, 0)
    );
    assert_eq!(
        x("from_stop_id,to_stop_id,transfer_type\nS1,S2,3\n"),
        (false, true, 1)
    );
    // Règle donnée pour la zone d'arrêt parente : vaut pour tous ses arrêts.
    assert!(
        !x("from_stop_id,to_stop_id,transfer_type
P,P,3
")
        .0
    );
    // Règle explicite de 7 min : pas remplacée par le minimum automatique.
    let dir = gtfs(&[(
        "transfers.txt",
        "from_stop_id,to_stop_id,transfer_type,min_transfer_time\nS1,S2,2,420\n",
    )]);
    let g = load(dir.path());
    let m = build(&g, window());
    let b = AlignedBytes::new(&m.timetable.to_bytes());
    let tt = Timetable::from_bytes_checked(b.as_bytes()).unwrap();
    let (s1, s2) = (tt_stop(&tt, &m, "M1"), tt_stop(&tt, &m, "M2"));
    assert!(
        tt.transfers_from(s1 as usize)
            .iter()
            .any(|t| t.to == s2 && t.minutes == 7)
    );
}

/// R04 de bout en bout : avec S1 -> S2 interdit, pas de trajet X -> Y.
#[test]
fn trajet_par_une_correspondance_interdite() {
    for (rule, expected) in [("", Some(510)), ("S1,S2,3\n", None)] {
        let dir = gtfs(&[(
            "transfers.txt",
            &format!("from_stop_id,to_stop_id,transfer_type\n{rule}"),
        )]);
        let g = load(dir.path());
        let m = build(&g, window());
        let b = AlignedBytes::new(&m.timetable.to_bytes());
        let tt = Timetable::from_bytes_checked(b.as_bytes()).unwrap();
        let st = |name: &str| {
            (0..tt.n_stops() as u32)
                .find(|&s| m.stations[tt.stop_station[s as usize] as usize].name == name)
                .unwrap()
        };
        assert_eq!(
            journey(&tt, st("Loin"), st("Ailleurs")),
            expected,
            "règle « {rule} »"
        );
    }
}

/// C15 : pickup_type / drop_off_type lus ; deux courses aux restrictions
/// différentes ne sont pas fusionnées.
#[test]
fn restrictions_de_montee_et_descente() {
    let dir = gtfs(&[
        ("trips.txt", "route_id,service_id,trip_id\nM1,S,a\nM1,S,b\n"),
        (
            "stop_times.txt",
            "trip_id,arrival_time,departure_time,stop_id,stop_sequence,pickup_type,drop_off_type\n\
             a,08:00:00,08:00:00,X,1,0,1\na,08:10:00,08:10:00,Y,2,1,0\n\
             b,08:00:00,08:00:00,X,1,0,1\nb,08:10:00,08:10:00,Y,2,2,2\n",
        ),
    ]);
    let g = load(dir.path());
    let m = build(&g, window());
    let t = &m.timetable;
    assert_eq!(
        t.route_line.len(),
        2,
        "restrictions différentes : deux routes"
    );
    assert_eq!(m.stats.trips_merged, 0);
    assert_eq!(t.route_stop_flags[0], NO_DROP_OFF);
    assert_eq!(t.route_stop_flags[1] & NO_PICKUP, NO_PICKUP);
    assert_eq!(m.stats.on_demand_positions, 2);
}

fn st(seq: u32, arr: Option<u32>, dep: Option<u32>, dist: Option<f64>) -> StopTime {
    StopTime {
        trip: 0,
        seq,
        stop: seq,
        arr,
        dep,
        pickup: 0,
        drop_off: 0,
        dist,
    }
}

/// R06 / C19 : arrivée 08:00:25 et départ 08:00:05 ne deviennent pas tous deux
/// 08:00 : l'arrivée passe à 08:01, le départ reste à 08:00.
#[test]
fn arrondi_prudent_a_la_seconde() {
    let h = |m: u32, s: u32| 8 * 3600 + m * 60 + s;
    let a = times_in_minutes(&[
        st(1, Some(h(0, 0)), Some(h(0, 0)), None),
        st(2, Some(h(0, 25)), Some(h(0, 25)), None),
    ])
    .unwrap();
    let b = times_in_minutes(&[
        st(1, Some(h(0, 5)), Some(h(0, 5)), None),
        st(2, Some(h(5, 0)), Some(h(5, 0)), None),
    ])
    .unwrap();
    assert_eq!(a.arr[1], 8 * 60 + 1);
    assert_eq!(b.dep[0], 8 * 60);
    assert!(
        a.arr[1] > b.dep[0],
        "correspondance impossible à la seconde : impossible en minutes"
    );
    // Juste possible : arrivée 08:00:00, départ 08:00:00.
    let c = times_in_minutes(&[
        st(1, Some(h(0, 0)), Some(h(0, 0)), None),
        st(2, Some(h(1, 0)), Some(h(1, 0)), None),
    ])
    .unwrap();
    assert!(a.arr[0] <= c.dep[0]);
    // Heures au-delà de 24 h conservées.
    let n = times_in_minutes(&[
        st(1, Some(25 * 3600), None, None),
        st(2, None, Some(25 * 3600 + 600), None),
    ])
    .unwrap();
    assert_eq!((n.dep[0], n.arr[1]), (1500, 1510));
}

/// C30 : une heure qui recule écarte la course ; un départ avant l'arrivée au même
/// arrêt est ramené à l'arrivée et compté, sans max() silencieux.
#[test]
fn horaires_incoherents() {
    let r = times_in_minutes(&[
        st(1, Some(600), Some(600), None),
        st(2, Some(500), Some(500), None),
    ]);
    assert_eq!(r, Err(TimesError::Backwards));
    let r = times_in_minutes(&[
        st(1, Some(600), Some(600), None),
        st(2, Some(700), Some(650), None),
        st(3, Some(800), Some(800), None),
    ])
    .unwrap();
    assert_eq!(r.dep_before_arr, 1);
    assert_eq!(r.dep[1], 700 / 60);
    assert_eq!(
        times_in_minutes(&[st(1, None, None, None), st(2, Some(1), Some(1), None)]),
        Err(TimesError::Missing)
    );
}

/// C29 : interpolation selon shape_dist_traveled, sinon selon le rang.
#[test]
fn interpolation_par_distance() {
    // 0 m à 8h00, 900 m (heure absente), 1 000 m à 8h10 : 8h09 par la distance, 8h05 par le rang.
    let chunk = [
        st(1, Some(28800), Some(28800), Some(0.0)),
        st(2, None, None, Some(900.0)),
        st(3, Some(29400), Some(29400), Some(1000.0)),
    ];
    let r = times_in_minutes(&chunk).unwrap();
    assert_eq!((r.arr[1], r.by_distance), (8 * 60 + 9, 1));
    let chunk = [
        st(1, Some(28800), Some(28800), None),
        st(2, None, None, None),
        st(3, Some(29400), Some(29400), None),
    ];
    let r = times_in_minutes(&chunk).unwrap();
    assert_eq!((r.arr[1], r.by_distance), (8 * 60 + 5, 0));
}

/// C24 : identifiants en double ou vides refusés avec le fichier et la ligne.
#[test]
fn identifiants_en_double() {
    for (file, text, needle) in [
        (
            "routes.txt",
            "route_id,agency_id,route_short_name,route_type\nM1,A,1,1\nM1,A,2,1\n",
            "route_id en double",
        ),
        (
            "stops.txt",
            "stop_id,stop_name,stop_lat,stop_lon\nX,a,48.8,2.3\nX,b,48.8,2.3\n",
            "stop_id en double",
        ),
        (
            "trips.txt",
            "route_id,service_id,trip_id\nM1,S,t1\nM2,S,t1\n",
            "trip_id en double",
        ),
        (
            "routes.txt",
            "route_id,agency_id,route_short_name,route_type\n,A,1,1\n",
            "route_id vide",
        ),
    ] {
        let dir = gtfs(&[(file, text)]);
        let e = format!("{:#}", Gtfs::load(dir.path()).unwrap_err());
        assert!(e.contains(needle) && e.contains(file), "{e}");
    }
    // stop_sequence en double : course écartée et comptée.
    let dir = gtfs(&[(
        "stop_times.txt",
        "trip_id,arrival_time,departure_time,stop_id,stop_sequence\nt1,08:00:00,08:00:00,X,1\nt1,08:10:00,08:10:00,S1,1\nt2,08:20:00,08:20:00,S2,1\nt2,08:30:00,08:30:00,Y,2\n",
    )]);
    let m = build(&load(dir.path()), window());
    assert_eq!(m.stats.trips_rejected_invalid, 1);
}

/// C25 / G01 : heure illisible : course écartée, diagnostic avec la course.
#[test]
fn heure_illisible() {
    let dir = gtfs(&[(
        "stop_times.txt",
        "trip_id,arrival_time,departure_time,stop_id,stop_sequence\nt1,08:00:00,08:00:00,X,1\nt1,08:75:00,08:75:00,S1,2\nt2,08:20:00,08:20:00,S2,1\nt2,08:30:00,08:30:00,Y,2\n",
    )]);
    let g = load(dir.path());
    assert!(g.diagnostics.bad_times[0].starts_with("t1"));
    let m = build(&g, window());
    assert_eq!(
        (m.stats.trips_rejected_invalid, m.stats.trips_in_window),
        (1, 1)
    );
}

/// C23 : coordonnées invalides : complétées par le parent, sinon course écartée.
#[test]
fn coordonnees_invalides() {
    let dir = gtfs(&[(
        "stops.txt",
        "stop_id,stop_name,stop_lat,stop_lon,location_type,parent_station\n\
         P,Gare,48.85,2.35,1,\nS1,Gare,abc,2.3501,0,P\nS2,Gare,NaN,,0,P\nX,Loin,95,2.36,0,\nY,Ailleurs,48.87,2.37,0,\n",
    )]);
    let g = load(dir.path());
    assert_eq!(g.diagnostics.stops_coords_from_parent, 2);
    assert_eq!(g.diagnostics.stops_bad_coords, vec!["X".to_string()]);
    assert!(g.stops.iter().all(|s| s.id == "X" || s.has_coords()));
    let m = build(&g, window());
    assert_eq!(m.stats.trips_rejected_coords, 1, "t1 passe par X");
    assert!(
        m.stations
            .iter()
            .all(|s| s.lat.is_finite() && s.lon.is_finite())
    );
}

/// C26 : service sans calendrier signalé ; calendar_dates seul accepté.
#[test]
fn services_sans_calendrier() {
    let dir = gtfs(&[
        (
            "trips.txt",
            "route_id,service_id,trip_id\nM1,FANTOME,t1\nM2,DATES,t2\n",
        ),
        (
            "calendar_dates.txt",
            "service_id,date,exception_type\nDATES,20261214,1\n",
        ),
    ]);
    let g = load(dir.path());
    assert_eq!(
        g.diagnostics.services_without_calendar,
        vec!["FANTOME".to_string()]
    );
    let m = build(&g, window());
    assert_eq!(
        m.stats.trips_in_window, 1,
        "la course DATES circule le 14/12"
    );
    // Date illisible dans calendar.txt : erreur.
    let dir = gtfs(&[(
        "calendar.txt",
        "service_id,monday,tuesday,wednesday,thursday,friday,saturday,sunday,start_date,end_date\nS,1,1,1,1,1,1,1,2026-12-01,20270131\n",
    )]);
    assert!(Gtfs::load(dir.path()).is_err());
}

/// C27 : les courses de frequencies.txt sont écartées et comptées.
#[test]
fn frequences_ecartees() {
    let dir = gtfs(&[(
        "frequencies.txt",
        "trip_id,start_time,end_time,headway_secs,exact_times\nt1,06:00:00,22:00:00,600,0\n",
    )]);
    let g = load(dir.path());
    assert!(g.has_frequencies);
    let m = build(&g, window());
    assert_eq!(
        (m.stats.trips_rejected_frequencies, m.stats.trips_in_window),
        (1, 1)
    );
}

/// C28 : deux gares homonymes éloignées restent distinctes ; une zone d'arrêt à
/// moins de 400 m de deux gares homonymes est signalée comme ambiguë.
#[test]
fn gares_homonymes() {
    let dir = gtfs(&[
        (
            "stops.txt",
            "stop_id,stop_name,stop_lat,stop_lon,location_type,parent_station\n\
             A1,Mairie,48.8500,2.3500,0,\nA2,Mairie,48.9500,2.4500,0,\nA3,Mairie,48.8560,2.3500,0,\nA4,Mairie,48.8530,2.3500,0,\n",
        ),
        (
            "trips.txt",
            "route_id,service_id,trip_id\nM1,S,t1\nM2,S,t2\n",
        ),
        (
            "stop_times.txt",
            "trip_id,arrival_time,departure_time,stop_id,stop_sequence\nt1,08:00:00,08:00:00,A1,1\nt1,08:10:00,08:10:00,A2,2\nt2,08:20:00,08:20:00,A4,1\nt2,08:30:00,08:30:00,A3,2\n",
        ),
    ]);
    let m = build(&load(dir.path()), window());
    let mairies = m.stations.iter().filter(|s| s.name == "Mairie").count();
    assert_eq!(
        mairies, 3,
        "A1, A2 (à 11 km) et A3 (à 670 m de A1) distinctes ; A4 rattachée"
    );
    assert_eq!(
        m.stats.ambiguous_merges,
        vec!["A4".to_string()],
        "A4 est à moins de 400 m de A1 et de A3"
    );
}

/// C32 : sans aucune zone tarifaire, le forfait est « inconnu », pas « couvert ».
#[test]
fn forfait_inconnu_sans_zones() {
    let m = build(&load(gtfs(&[]).path()), window());
    assert!(!m.navigo_zones_known);
}
