//! Fusion de paquets régionaux : petits flux écrits par le test -> paquets -> fusion ->
//! itinéraires d'un réseau à l'autre.

use carbogo_builder::packs::{PackOptions, run};
use carbogo_core::merge::{MergeStats, PackFiles, merge};
use carbogo_core::{Engine, JourneyPlan, LegKind, Place, PlanOptions};
use chrono::{Days, NaiveDate};
use rusqlite::Connection;
use std::path::{Path, PathBuf};

const REGIONS: &str = r#"
[[pack]]
id = "fr-idfm"
name = "Île-de-France"
required = true
[[pack.feed]]
name = "IDFM"
source = "idfm"
file = "idfm"
attribution = "IDFM"

[[pack]]
id = "fr-trains"
name = "Trains"
departments = ["28", "75", "78"]
[[pack.feed]]
name = "SNCF"
network = "TER"
source = "sncf"
file = "sncf"
attribution = "SNCF"

[[pack]]
id = "fr-cvl"
name = "Centre"
[[pack.feed]]
name = "Rémi"
network = "Rémi"
source = "regional"
file = "remi"
coach = true
attribution = "Rémi"
"#;

fn write(dir: &Path, files: &[(&str, &str)]) {
    std::fs::create_dir_all(dir).unwrap();
    for (name, body) in files {
        std::fs::write(dir.join(name), body.trim_start()).unwrap();
    }
    std::fs::write(
        dir.join("agency.txt"),
        "agency_id,agency_name,agency_url,agency_timezone\nX,SNCF,https://example.org,Europe/Paris\n",
    )
    .unwrap();
    std::fs::write(
        dir.join("calendar.txt"),
        "service_id,monday,tuesday,wednesday,thursday,friday,saturday,sunday,start_date,end_date\n\
         S,1,1,1,1,1,1,1,20261201,20270601\n\
         LUNDI,1,0,0,0,0,0,0,20261201,20270601\n",
    )
    .unwrap();
}

/// Un lundi.
fn monday() -> NaiveDate {
    NaiveDate::from_ymd_opt(2027, 1, 11).unwrap()
}

fn epoch(d: NaiveDate) -> u32 {
    (d - NaiveDate::from_ymd_opt(1970, 1, 1).unwrap()).num_days() as u32
}

/// IDFM : le métro 6 et la partie francilienne des TER 862400 (tous les jours) et 862402
/// (que la SNCF ne donne que le lundi). SNCF : les mêmes trains depuis Chartres. Rémi :
/// un car qui part à 200 m de la gare de Chartres.
fn feeds(d: &Path) {
    std::fs::write(d.join("regions.toml"), REGIONS).unwrap();
    write(
        &d.join("idfm"),
        &[
            (
                "stops.txt",
                "
stop_id,stop_name,stop_lat,stop_lon,zone_id,location_type,parent_station
IDFM:71139,Gare Montparnasse,48.8420,2.3215,1,1,
IDFM:Q1,Gare Montparnasse,48.8412,2.3206,1,0,IDFM:71139
IDFM:Q2,Montparnasse Bienvenue,48.8425,2.3220,1,0,IDFM:71139
IDFM:Q3,Rambouillet,48.6436,1.8320,5,0,
IDFM:Q4,Nation,48.8483,2.3959,1,0,
IDFM:Q5,Chartres,48.7800,2.2000,3,0,
",
            ),
            (
                "routes.txt",
                "
route_id,agency_id,route_short_name,route_long_name,route_type
IDFM:C1,X,6,Étoile - Nation,1
IDFM:C2,X,TER,TER Centre - Val de Loire,2
IDFM:C3,X,12,Nation - Chartres,3
",
            ),
            (
                "trips.txt",
                "
route_id,service_id,trip_id,trip_short_name
IDFM:C1,S,m1,
IDFM:C1,S,m2,
IDFM:C2,S,i1,862400
IDFM:C2,S,i2,862402
IDFM:C3,S,b1,
",
            ),
            (
                "stop_times.txt",
                "
trip_id,arrival_time,departure_time,stop_id,stop_sequence
m1,09:05:00,09:05:00,IDFM:Q2,1
m1,09:25:00,09:25:00,IDFM:Q4,2
m2,09:08:00,09:08:00,IDFM:Q2,1
m2,09:28:00,09:28:00,IDFM:Q4,2
i1,08:30:00,08:30:00,IDFM:Q3,1
i1,09:00:00,09:00:00,IDFM:Q1,2
i2,10:30:00,10:30:00,IDFM:Q3,1
i2,11:00:00,11:00:00,IDFM:Q1,2
b1,12:00:00,12:00:00,IDFM:Q4,1
b1,13:00:00,13:00:00,IDFM:Q5,2
",
            ),
            (
                "transfers.txt",
                "
from_stop_id,to_stop_id,transfer_type,min_transfer_time
IDFM:Q1,IDFM:Q2,2,420
IDFM:Q2,IDFM:Q1,2,420
",
            ),
        ],
    );
    let (ch, ra, pm) = (
        "StopPoint:OCETrain TER-87394007",
        "StopPoint:OCETrain TER-87393314",
        "StopPoint:OCETrain TER-87391003",
    );
    write(
        &d.join("sncf"),
        &[
            (
                "stops.txt",
                &format!(
                    "stop_id,stop_name,stop_lat,stop_lon\n{ch},Chartres,48.4477,1.4811\n\
                     {ra},Rambouillet,48.6437,1.8321\n\
                     {pm},Paris Montparnasse Hall 1 - 2,48.8412,2.3207\n"
                ),
            ),
            (
                "routes.txt",
                "route_id,agency_id,route_short_name,route_long_name,route_type\nP13,X,P13,Paris - Chartres,2\n",
            ),
            (
                "trips.txt",
                "route_id,service_id,trip_id,trip_headsign\nP13,S,t1,862400\nP13,LUNDI,t2,862402\n",
            ),
            (
                "stop_times.txt",
                &format!(
                    "trip_id,arrival_time,departure_time,stop_id,stop_sequence\n\
                     t1,08:00:00,08:00:00,{ch},1\nt1,08:30:00,08:30:00,{ra},2\nt1,09:00:00,09:00:00,{pm},3\n\
                     t2,10:00:00,10:00:00,{ch},1\nt2,10:30:00,10:30:00,{ra},2\nt2,11:00:00,11:00:00,{pm},3\n"
                ),
            ),
        ],
    );
    write(
        &d.join("remi"),
        &[
            (
                "stops.txt",
                "
stop_id,stop_name,stop_lat,stop_lon,location_type,parent_station
REMI28:Quay:71139,Gare routière,48.4490,1.4830,0,
REMI28:Zone:2,Voves,48.2700,1.6250,1,
REMI28:Quay:2,Voves,48.2700,1.6250,0,REMI28:Zone:2
",
            ),
            (
                "routes.txt",
                "route_id,agency_id,route_short_name,route_long_name,route_type\nR1,X,1,Voves - Chartres,3\n",
            ),
            (
                "trips.txt",
                "route_id,service_id,trip_id,trip_headsign\nR1,S,c1,Chartres\n",
            ),
            (
                "stop_times.txt",
                "
trip_id,arrival_time,departure_time,stop_id,stop_sequence
c1,07:10:00,07:10:00,REMI28:Quay:2,1
c1,07:45:00,07:45:00,REMI28:Quay:71139,2
",
            ),
        ],
    );
}

fn build(d: &Path, out: &str, start: NaiveDate, only: &[&str]) {
    run(&PackOptions {
        regions: d.join("regions.toml"),
        out: d.join(out),
        cache: d.join("cache"),
        start,
        days: 14,
        zstd_level: 1,
        only: only.iter().map(|s| s.to_string()).collect(),
        previous: None,
        validations: None,
    })
    .unwrap();
}

fn files(dir: PathBuf, name: &str) -> PackFiles {
    PackFiles {
        network: dir.join(format!("network-{name}.sqlite")),
        timetable: dir.join(format!("timetable-{name}.bin")),
    }
}

fn merged() -> (tempfile::TempDir, MergeStats, Engine) {
    let d = tempfile::tempdir().unwrap();
    feeds(d.path());
    build(d.path(), "a", monday(), &["fr-idfm", "fr-trains"]);
    // Les cars viennent d'un paquet plus ancien de trois jours.
    build(d.path(), "b", monday() - Days::new(3), &["fr-cvl"]);
    let (net, tt) = (d.path().join("network.sqlite"), d.path().join("tt.bin"));
    let stats = merge(
        &[
            files(d.path().join("a"), "idfm"),
            files(d.path().join("a"), "trains"),
            files(d.path().join("b"), "cvl"),
        ],
        &net,
        &tt,
    )
    .unwrap();
    let e = Engine::open(&net, &tt).unwrap();
    (d, stats, e)
}

fn find(e: &Engine, name: &str) -> u32 {
    let hits = e.network.search(name, 5).unwrap();
    assert_eq!(hits.len(), 1, "{name} : {hits:?}");
    hits[0].idx
}

fn plans(e: &Engine, from: &str, to: &str, day: NaiveDate, minutes: u32) -> Vec<JourneyPlan> {
    e.plan(
        Place::Station(find(e, from)),
        Place::Station(find(e, to)),
        &PlanOptions {
            epoch_day: epoch(day),
            minutes,
            ..PlanOptions::default()
        },
    )
    .unwrap()
}

fn rides(e: &Engine, p: &JourneyPlan) -> Vec<String> {
    p.legs
        .iter()
        .filter(|l| l.kind == LegKind::Ride)
        .map(|l| {
            e.network.lines()[l.line.unwrap() as usize]
                .short_name
                .clone()
        })
        .collect()
}

#[test]
fn trajet_du_car_au_metro() {
    let (_d, stats, e) = merged();
    // Montparnasse et Rambouillet sont les mêmes gares dans les deux paquets.
    assert_eq!(stats.shared_stations, 2);
    let p = &plans(&e, "Voves", "Nation", monday(), 7 * 60)[0];
    assert_eq!(rides(&e, p), ["1", "P13", "6"]);
    // La correspondance IDFM (7 min) écarte le métro de 9 h 05.
    assert_eq!(p.arrive, 9 * 60 + 28);
    // Pas de conseil de placement : le flux SNCF ne situe pas ses quais.
    assert!(e.placements(p).iter().all(|x| x.is_none()));
    let car = p.legs.iter().find_map(|l| l.line).unwrap();
    assert_eq!(e.network.lines()[car as usize].network, "Rémi");
}

/// Sans l'Île-de-France, les trains servent de socle : le car mène au train, et la gare
/// parisienne garde son nom SNCF.
#[test]
fn sans_l_ile_de_france() {
    let d = tempfile::tempdir().unwrap();
    feeds(d.path());
    build(d.path(), "a", monday(), &["fr-trains", "fr-cvl"]);
    let (net, tt) = (d.path().join("network.sqlite"), d.path().join("tt.bin"));
    let packs = ["trains", "cvl"].map(|p| files(d.path().join("a"), p));
    let stats = merge(&packs, &net, &tt).unwrap();
    assert_eq!((stats.shared_stations, stats.duplicate_runs), (0, 0));
    let e = Engine::open(&net, &tt).unwrap();
    let p = &plans(&e, "Voves", "Montparnasse", monday(), 7 * 60)[0];
    assert_eq!(rides(&e, p), ["1", "P13"]);
    assert_eq!(p.arrive, 9 * 60);
    assert!(e.network.search("nation", 5).unwrap().is_empty());
}

#[test]
fn un_seul_train_par_numero_et_par_jour() {
    let (d, stats, e) = merged();
    // 862400 chaque jour (14) et 862402 les deux lundis.
    assert_eq!(stats.duplicate_runs, 16);
    let trains = |day: NaiveDate| -> Vec<String> {
        let mut v: Vec<String> = plans(&e, "Rambouillet", "Montparnasse", day, 8 * 60)
            .iter()
            .map(|p| format!("{} {}", p.depart, rides(&e, p).join(",")))
            .collect();
        v.sort();
        v
    };
    // Le mardi, la SNCF n'a pas le 862402 : celui d'IDFM reste.
    assert_eq!(trains(monday()), ["510 P13", "630 P13"]);
    assert_eq!(trains(monday() + Days::new(1)), ["510 P13", "630 TER"]);

    // Les numéros du socle ne bougent pas, ceux des autres sont décalés.
    let db = Connection::open(d.path().join("network.sqlite")).unwrap();
    let base = Connection::open(d.path().join("a/network-idfm.sqlite")).unwrap();
    let stations = |db: &Connection| -> Vec<String> {
        db.prepare("SELECT stop_id FROM stations ORDER BY station_idx")
            .unwrap()
            .query_map([], |r| r.get(0))
            .unwrap()
            .collect::<Result<_, _>>()
            .unwrap()
    };
    let (all, first) = (stations(&db), stations(&base));
    assert_eq!(all[..first.len()], first[..]);
    let packs: Vec<(String, u32)> = db
        .prepare("SELECT pack_id, first_line FROM packs ORDER BY first_line")
        .unwrap()
        .query_map([], |r| Ok((r.get(0)?, r.get(1)?)))
        .unwrap()
        .collect::<Result<_, _>>()
        .unwrap();
    assert_eq!(packs, [("fr-trains".into(), 3), ("fr-cvl".into(), 4)]);
}

#[test]
fn identifiants_regionaux() {
    let (_d, _, e) = merged();
    // « REMI28:Quay:71139 » n'est pas la zone IDFM 71139.
    let (paris, chartres) = (find(&e, "Montparnasse"), find(&e, "Gare routière"));
    assert_eq!(e.network.station_for_area("IDFM:71139"), Some(paris));
    assert_eq!(
        e.network.station_for_area("REMI28:Quay:71139"),
        Some(chartres)
    );
}

/// Le temps réel des régions cite les quais ; ceux d'Île-de-France ne sont pas gardés.
#[test]
fn quais_pour_le_temps_reel() {
    let (_d, _, e) = merged();
    let mut voves = e.network.live_stops(find(&e, "Voves"));
    voves.sort();
    assert_eq!(voves, ["REMI28:Quay:2", "REMI28:Zone:2"]);
    let paris = e.network.live_stops(find(&e, "Montparnasse"));
    assert!(paris.contains(&"StopPoint:OCETrain TER-87391003".to_string()));
    assert!(paris.contains(&"IDFM:71139".to_string()), "{paris:?}");
    assert!(!paris.contains(&"IDFM:Q1".to_string()), "{paris:?}");
}

#[test]
fn la_gare_avant_l_arret_de_bus_du_meme_nom() {
    let (_d, _, e) = merged();
    let hits = e.network.search("chartres", 5).unwrap();
    // Puis les arrêts de la ville de Chartres, et enfin l'arrêt francilien du même nom.
    assert_eq!(hits.len(), 3);
    assert_eq!((hits[0].lat, hits[2].lat), (48.4477, 48.78));
    assert_eq!(
        (hits[1].name.as_str(), hits[1].city.as_str()),
        ("Gare routière", "Chartres")
    );
}

#[test]
fn echec_sans_degat() {
    let d = tempfile::tempdir().unwrap();
    feeds(d.path());
    build(d.path(), "a", monday(), &["fr-idfm", "fr-trains"]);
    let (net, tt) = (d.path().join("network.sqlite"), d.path().join("tt.bin"));
    std::fs::write(&net, "ancien").unwrap();
    let bad = files(d.path().join("a"), "trains");
    std::fs::write(&bad.timetable, "cassé").unwrap();
    assert!(merge(&[files(d.path().join("a"), "idfm"), bad], &net, &tt).is_err());
    assert_eq!(std::fs::read(&net).unwrap(), b"ancien");
    let left = std::fs::read_dir(d.path())
        .unwrap()
        .filter(|f| {
            let name = f.as_ref().unwrap().file_name();
            name.to_string_lossy().contains("tmp")
        })
        .count();
    assert_eq!(left, 0);
}

/// Les arrêts franciliens ne sont cités que par le paquet d'Île-de-France, et lui ne cite
/// qu'eux ; sa liste est à part dans le manifeste, que l'app V2 lit encore.
#[test]
fn listes_d_arrets() {
    let d = tempfile::tempdir().unwrap();
    feeds(d.path());
    let toml = REGIONS.replace("name = \"Trains\"", "name = \"Trains\"\nalways = true");
    std::fs::write(d.path().join("regions.toml"), toml).unwrap();
    build(d.path(), "a", monday(), &[]);
    let out = d.path().join("a");
    let names = |p: &str| -> Vec<String> {
        let mut v: Vec<String> = std::fs::read_to_string(out.join(format!("stops-{p}.tsv")))
            .unwrap()
            .lines()
            .map(|l| l.rsplit('\t').next().unwrap().to_string())
            .collect();
        v.sort();
        v
    };
    assert_eq!(
        names("idfm"),
        ["Chartres", "Gare Montparnasse", "Nation", "Rambouillet"]
    );
    assert_eq!(names("cvl"), ["Gare routière", "Voves"]);
    let m: carbogo_builder::packs::Manifest =
        serde_json::from_slice(&std::fs::read(out.join("manifest.json")).unwrap()).unwrap();
    let kept: Vec<_> = (m.packs.iter())
        .map(|p| (p.id.as_str(), p.files.stops.is_some(), p.stops.is_some()))
        .collect();
    assert_eq!(
        kept,
        [
            ("fr-idfm", false, true),
            ("fr-trains", false, false),
            ("fr-cvl", true, false)
        ]
    );
}

/// Du bus au bateau, à 230 m : plus loin que d'un bus à l'autre, sans aller à l'autre rive.
#[test]
fn du_bus_a_l_embarcadere() {
    let at = |boat: bool| {
        let d = tempfile::tempdir().unwrap();
        feeds(d.path());
        let edit = |name: &str, from: &str, to: &str| {
            let p = d.path().join("remi").join(name);
            let t = std::fs::read_to_string(&p).unwrap();
            assert!(t.contains(from));
            std::fs::write(p, t.replace(from, to)).unwrap();
        };
        // À côté de l'arrêt francilien « Chartres » (48.7800, 2.2000).
        edit("stops.txt", "48.4490,1.4830", "48.78207,2.2000");
        edit(
            "stop_times.txt",
            "c1,07:10:00,07:10:00,REMI28:Quay:2,1\nc1,07:45:00,07:45:00,REMI28:Quay:71139,2",
            "c1,13:20:00,13:20:00,REMI28:Quay:71139,1\nc1,14:00:00,14:00:00,REMI28:Quay:2,2",
        );
        if boat {
            edit("routes.txt", "Chartres,3", "Chartres,4");
            let regions = d.path().join("regions.toml");
            let t = std::fs::read_to_string(&regions).unwrap();
            let t = t.replace("file = \"remi\"\n", "file = \"remi\"\nsea = [\"*\"]\n");
            std::fs::write(&regions, t).unwrap();
        }
        build(d.path(), "a", monday(), &["fr-idfm", "fr-cvl"]);
        let (net, tt) = (d.path().join("network.sqlite"), d.path().join("tt.bin"));
        merge(
            &[
                files(d.path().join("a"), "idfm"),
                files(d.path().join("a"), "cvl"),
            ],
            &net,
            &tt,
        )
        .unwrap();
        let e = Engine::open(&net, &tt).unwrap();
        let p = plans(&e, "Nation", "Voves", monday(), 11 * 60);
        p.first().map(|p| {
            // Bateau en mer : 310 g par km, même après la fusion des paquets.
            let (m, g) = *e
                .co2(p)
                .legs
                .iter()
                .max_by(|a, b| a.1.total_cmp(&b.1))
                .unwrap();
            assert!((g - m / 1000.0 * 310.0).abs() < 0.01, "{g} g pour {m} m");
            rides(&e, p)
        })
    };
    assert_eq!(at(true), Some(vec!["12".into(), "1".into()]));
    assert_eq!(at(false), None);
}
