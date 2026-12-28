//! Paquets régionaux de bout en bout, sur de petits flux écrits par le test.

use carbogo_builder::packs::{Manifest, Outcome, PackOptions, run};
use carbogo_raptor::format::{AlignedBytes, Timetable};
use chrono::{Days, NaiveDate};
use rusqlite::Connection;
use std::collections::BTreeMap;
use std::path::Path;

fn day(n: u64) -> NaiveDate {
    // Un lundi.
    NaiveDate::from_ymd_opt(2027, 1, 11).unwrap() + Days::new(n)
}

/// Écrit un GTFS : arrêts (id, nom, lat, lon), lignes (id, nom, nom long, type) et
/// courses (id, ligne, numéro, arrêts), une heure entre deux arrêts.
fn feed(
    dir: &Path,
    end: &str,
    stops: &[(&str, &str, f64, f64)],
    routes: &[(&str, &str, &str, u32)],
    trips: &[(&str, &str, &str, &[&str])],
) {
    std::fs::create_dir_all(dir).unwrap();
    let w = |name: &str, head: &str, rows: Vec<String>| {
        std::fs::write(dir.join(name), format!("{head}\n{}\n", rows.join("\n"))).unwrap()
    };
    w(
        "agency.txt",
        "agency_id,agency_name,agency_url,agency_timezone",
        vec![",Exploitant,https://example.org,Europe/Paris".into()],
    );
    w(
        "calendar.txt",
        "service_id,monday,tuesday,wednesday,thursday,friday,saturday,sunday,start_date,end_date",
        vec![format!("S,1,1,1,1,1,1,1,20261201,{end}")],
    );
    let v = stops.iter();
    w(
        "stops.txt",
        "stop_id,stop_name,stop_lat,stop_lon",
        v.map(|(i, n, a, o)| format!("{i},{n},{a},{o}")).collect(),
    );
    let v = routes.iter();
    w(
        "routes.txt",
        "route_id,agency_id,route_short_name,route_long_name,route_type",
        v.map(|(i, s, l, t)| format!("{i},,{s},{l},{t}")).collect(),
    );
    let v = trips.iter();
    w(
        "trips.txt",
        "route_id,service_id,trip_id,trip_headsign",
        v.map(|(i, r, n, _)| format!("{r},S,{i},{n}")).collect(),
    );
    let mut st = Vec::new();
    for (id, _, _, at) in trips {
        for (k, s) in at.iter().enumerate() {
            let h = 8 + k;
            st.push(format!("{id},{h:02}:00:00,{h:02}:00:00,{s},{k}"));
        }
    }
    w(
        "stop_times.txt",
        "trip_id,arrival_time,departure_time,stop_id,stop_sequence",
        st,
    );
}

const REGIONS: &str = r#"
[[pack]]
id = "fr-trains"
name = "Trains"
always = true
departments = ["28", "75"]
national = ["OUIGO"]
[[pack.feed]]
name = "SNCF"
network = "TER"
source = "sncf"
file = "sncf"
reservation = ["560?"]
attribution = "SNCF"

[[pack]]
id = "fr-cvl"
name = "Centre"
depends_on = ["fr-trains"]
[[pack.feed]]
name = "Rémi"
network = "Rémi"
source = "regional"
file = "remi"
coach = true
attribution = "Rémi"
verified = { "Rémi" = "2026-12-20" }
verified_lines = { "R:L1" = "2026-12" }
[[pack.feed]]
name = "Filibus"
network = "Filibus"
source = "regional"
file = "filibus"
prefix = "filibus:"
optional = true
compared = { "Filibus" = "2026-12-26" }
attribution = "Filibus"
"#;

const TER_CH: &str = "StopPoint:OCETrain TER-87394007";
const TER_PM: &str = "StopPoint:OCETrain TER-87391003";
const CAR_CH: &str = "StopPoint:OCECar TER-87394007";
const CAR_PM: &str = "StopPoint:OCECar TER-87391003";
const TGV_CH: &str = "StopPoint:OCETGV INOUI-87394007";
const TGV_PM: &str = "StopPoint:OCETGV INOUI-87391003";
const OUIGO_PM: &str = "StopPoint:OCEOUIGO-87391003";
const OUIGO_LY: &str = "StopPoint:OCEOUIGO-87722025";
const TGV_LY: &str = "StopPoint:OCETGV INOUI-87722025";
const ICE_CH: &str = "StopPoint:OCEICE-87394007";
const ICE_PM: &str = "StopPoint:OCEICE-87391003";
const IC_PM: &str = "StopPoint:OCEINTERCITES-87391003";
const IC_CH: &str = "StopPoint:OCEINTERCITES-87394007";
const TER_LY: &str = "StopPoint:OCETrain TER-87722025";
const TER_VI: &str = "StopPoint:OCETrain TER-87722413";

fn setup() -> tempfile::TempDir {
    let d = tempfile::tempdir().unwrap();
    std::fs::write(d.path().join("regions.toml"), REGIONS).unwrap();
    let (ch, pm) = ((48.4477, 1.4811), (48.8412, 2.3206));
    feed(
        &d.path().join("sncf"),
        "20270601",
        &[
            (TER_CH, "Chartres", ch.0, ch.1),
            (CAR_CH, "Chartres", ch.0, ch.1),
            (TGV_CH, "Chartres", ch.0, ch.1),
            (IC_CH, "Chartres", ch.0, ch.1),
            (TER_PM, "Paris Montparnasse", pm.0, pm.1),
            (CAR_PM, "Paris Montparnasse", pm.0, pm.1),
            (TGV_PM, "Paris Montparnasse", pm.0, pm.1),
            (IC_PM, "Paris Montparnasse", pm.0, pm.1),
            (ICE_CH, "Chartres", ch.0, ch.1),
            (ICE_PM, "Paris Montparnasse", pm.0, pm.1),
            (OUIGO_PM, "Paris Montparnasse", pm.0, pm.1),
            (OUIGO_LY, "Lyon", 45.7606, 4.8594),
            (TGV_LY, "Lyon", 45.7606, 4.8594),
            (TER_LY, "Lyon", 45.7606, 4.8594),
            (TER_VI, "Vienne", 45.5215, 4.8742),
        ],
        &[
            ("L1", "P13", "Paris - Chartres", 2),
            ("L2", "INCONNU", " -", 2),
            ("L3", "560A", "Paris - Brive", 2),
            ("L4", "633D", "Paris - Lyon", 2),
            ("L5", "601A", "Paris - Lyon TGV", 2),
        ],
        &[
            ("t1", "L1", "862400", &[TER_CH, TER_PM]),
            ("t2", "L1", "39000", &[CAR_CH, CAR_PM]),
            ("t3", "L2", "8400", &[TGV_CH, TGV_PM]),
            ("t4", "L2", "862402", &[TER_CH, TER_PM]),
            ("t5", "L3", "3600", &[IC_PM, IC_CH]),
            ("t6", "L1", "886000", &[TER_LY, TER_VI]),
            // Un seul arrêt dans le Bassin : gardé pour OUIGO, déclaré « national ».
            ("t7", "L4", "7800", &[OUIGO_PM, OUIGO_LY]),
            ("t8", "L5", "6600", &[TGV_PM, TGV_LY]),
            ("t9", "L2", "9550", &[ICE_CH, ICE_PM]),
        ],
    );
    feed(
        &d.path().join("remi"),
        "20270601",
        &[
            ("R:1", "Gare", 48.4470, 1.4800),
            ("R:2", "Dreux", 48.7300, 1.3700),
        ],
        &[
            ("R:L1", "1", "Dreux - Chartres", 3),
            ("R:L300", "300", "Navettes scolaires", 3),
        ],
        &[
            ("R:a", "R:L1", "Dreux", &["R:1", "R:2"]),
            ("R:b", "R:L300", "Dreux", &["R:2", "R:1"]),
        ],
    );
    filibus(d.path(), "20270601");
    d
}

fn filibus(dir: &Path, end: &str) {
    feed(
        &dir.join("filibus"),
        end,
        &[
            ("1", "Forum", 48.4440, 1.4900),
            ("2", "Madeleine", 48.4500, 1.5200),
        ],
        &[("A", "A", "Forum - Madeleine", 3)],
        &[("1", "A", "Madeleine", &["1", "2"])],
    );
}

fn pack(dir: &Path, start: NaiveDate, previous: bool) -> anyhow::Result<Outcome> {
    // Le manifeste publié d'une semaine sert de « précédent » à la suivante.
    let old = previous.then(|| {
        let p = dir.join("ancien.json");
        std::fs::copy(dir.join("out/manifest.json"), &p).unwrap();
        p
    });
    run(&PackOptions {
        regions: dir.join("regions.toml"),
        out: dir.join("out"),
        cache: dir.join("cache"),
        start,
        days: 14,
        zstd_level: 1,
        only: vec![],
        previous: old,
        validations: None,
    })
}

fn rows(db: &Connection, sql: &str) -> Vec<String> {
    db.prepare(sql)
        .unwrap()
        .query_map([], |r| {
            Ok((0..r.as_ref().column_count())
                .map(|i| match r.get_ref(i).unwrap() {
                    rusqlite::types::ValueRef::Integer(n) => n.to_string(),
                    v => v.as_str().unwrap().to_string(),
                })
                .collect::<Vec<_>>()
                .join("|"))
        })
        .unwrap()
        .collect::<Result<_, _>>()
        .unwrap()
}

#[test]
fn trains_et_cars() {
    let d = setup();
    let r = pack(d.path(), day(0), false).unwrap();
    assert_eq!(r.alerts, Vec::<String>::new());
    let out = d.path().join("out");

    // Trains : ICE et courses hors du Bassin écartés, TGV à réservation, le car TER est une ligne à part.
    let db = Connection::open(out.join("network-trains.sqlite")).unwrap();
    assert_eq!(
        rows(
            &db,
            "SELECT line_id, short_name, long_name, mode, network, reservation FROM lines ORDER BY line_id"
        ),
        [
            "L1|P13|Paris - Chartres|6|TER|0",
            "L1#car|P13|Paris - Chartres|8|TER|0",
            "L2|TER||6|TER|0",
            "L2#tgv|TGV INOUI||9|TGV INOUI|1",
            "L3|Intercités|Paris - Brive|7|Intercités|1",
            "L4#tgv|OUIGO|Paris - Lyon|9|OUIGO|1",
        ]
    );
    assert_eq!(
        rows(&db, "SELECT name, navigo FROM stations ORDER BY name"),
        ["Chartres|0", "Lyon|0", "Paris Montparnasse|0"]
    );
    // Les quatorze jours, pour chaque train ; un car typé « Rail » garde son numéro.
    assert_eq!(
        rows(
            &db,
            "SELECT number, days FROM train_numbers ORDER BY number"
        ),
        [
            "3600|16383",
            "39000|16383",
            "7800|16383",
            "8400|16383",
            "862400|16383",
            "862402|16383"
        ]
    );

    // Centre : autocars et bus, identifiants préfixés, circuit scolaire retiré.
    let db = Connection::open(out.join("network-cvl.sqlite")).unwrap();
    assert_eq!(
        rows(
            &db,
            "SELECT line_id, mode, network FROM lines ORDER BY line_id"
        ),
        ["R:L1|8|Rémi", "filibus:A|4|Filibus"]
    );

    // Manifeste : fichiers présents, empreintes justes, sources citées.
    let m: Manifest =
        serde_json::from_slice(&std::fs::read(out.join("manifest.json")).unwrap()).unwrap();
    assert_eq!((m.version.as_str(), m.schema_version), ("2027.01.11", 2));
    let cvl = &m.packs[1];
    assert_eq!((cvl.valid_from, cvl.valid_until), (day(0), day(13)));
    assert_eq!(cvl.attribution, ["Rémi", "Filibus"]);
    // Seul le réseau essayé est vérifié ; les trains n'ont rien au manifeste.
    let verified: Vec<_> = cvl
        .verified
        .iter()
        .map(|(n, d)| format!("{n} {d}"))
        .collect();
    assert_eq!(verified, ["Rémi 2026-12-20"]);
    assert!(m.packs[0].verified.is_empty());
    assert_eq!(cvl.compared.keys().collect::<Vec<_>>(), ["Filibus"]);
    assert!(m.packs[0].compared.is_empty());
    assert_eq!(cvl.verified_lines["R:L1"], "2026-12");
    for f in m
        .packs
        .iter()
        .flat_map(|p| [&p.files.network, &p.files.timetable])
        .chain(&cvl.files.stops)
    {
        let z = std::fs::read(out.join(&f.compressed_name)).unwrap();
        assert_eq!(z.len() as u64, f.compressed_size);
        assert_eq!(zstd::decode_all(&z[..]).unwrap().len() as u64, f.size);
    }

    // Arrêts de la région, sans ceux d'Île-de-France ; aucune liste pour les trains.
    assert!(m.packs[0].files.stops.is_none() && m.packs[0].stops.is_none());
    let stops = std::fs::read_to_string(out.join("stops-cvl.tsv")).unwrap();
    assert!(!stops.is_empty());
    for l in stops.lines() {
        let f: Vec<&str> = l.split('\t').collect();
        assert_eq!(f.len(), 7, "{l}");
        assert!(!f[5].is_empty(), "commune absente : {l}");
        let at = (f[1].parse().unwrap(), f[2].parse().unwrap());
        assert!(!carbogo_builder::zones::in_ile_de_france(at.0, at.1), "{l}");
    }
}

#[test]
fn ligne_verifiee_renumerotee() {
    let d = setup();
    let regions = REGIONS.replace("\"R:L1\" =", "\"R:L9\" =");
    std::fs::write(d.path().join("regions.toml"), regions).unwrap();
    let r = pack(d.path(), day(0), false).unwrap();
    assert_eq!(r.alerts, ["fr-cvl : ligne vérifiée introuvable : R:L9"]);
}

#[test]
fn panne_isolee_puis_expiration() {
    let d = setup();
    let first = pack(d.path(), day(0), false).unwrap().manifest;
    std::fs::write(d.path().join("remi/trips.txt"), "cassé\n").unwrap();

    // Une semaine après : le paquet d'avant est gardé, les trains sont renouvelés.
    let r = pack(d.path(), day(7), true).unwrap();
    assert_eq!(r.manifest.packs[0].valid_from, day(7));
    assert_eq!(r.manifest.packs[1].dataset_id, first.packs[1].dataset_id);
    assert_eq!(r.alerts.len(), 1, "{:?}", r.alerts);
    assert!(r.alerts[0].contains("fr-cvl : construction échouée"));

    // Moins de sept jours restants : seconde alerte.
    let r = pack(d.path(), day(10), true).unwrap();
    assert_eq!(r.alerts.len(), 2, "{:?}", r.alerts);
    assert!(r.alerts[1].contains("4 jour(s)"));

    // Expiré : retiré du manifeste.
    let r = pack(d.path(), day(14), true).unwrap();
    assert_eq!(r.manifest.packs.len(), 1);
    assert!(r.alerts[1].contains("retiré"));
    let alerts = std::fs::read_to_string(d.path().join("out/alertes.txt")).unwrap();
    assert_eq!(alerts.lines().count(), 2);
}

/// Un réseau qui n'a pas publié la suite garde ses arrêts et ses lignes, sans aucun départ, et le
/// manifeste donne son dernier jour ; au bout de deux mois, il sort du paquet.
#[test]
fn reseau_aux_horaires_finis() {
    let d = setup();
    let last = NaiveDate::from_ymd_opt(2027, 1, 14).unwrap();
    filibus(d.path(), "20270114");
    let at = |start: u64| {
        let r = pack(d.path(), day(start), false).unwrap();
        let db = Connection::open(d.path().join("out/network-cvl.sqlite")).unwrap();
        let count = |sql: &str| rows(&db, sql)[0].parse::<u32>().unwrap();
        (
            r.manifest.packs[1].clone(),
            count("SELECT COUNT(*) FROM stations WHERE stop_id LIKE 'filibus:%'"),
            count("SELECT COUNT(*) FROM lines WHERE network = 'Filibus'"),
            count("SELECT COUNT(*) FROM trip_ids WHERE trip_id LIKE 'filibus:%'"),
        )
    };
    let ended = BTreeMap::from([("Filibus".to_string(), last)]);

    // Encore quelques jours.
    let (entry, stops, lines, trips) = at(0);
    assert_eq!((&entry.ended, stops, lines, trips), (&ended, 2, 1, 1));
    // Le flux principal, lui, va au bout du paquet.
    assert_eq!(entry.valid_until, day(13));

    let (entry, stops, lines, trips) = at(7);
    assert_eq!((&entry.ended, stops, lines, trips), (&ended, 2, 1, 0));
    let bytes = std::fs::read(d.path().join("out/timetable-cvl.bin")).unwrap();
    let words = carbogo_raptor::format::AlignedBytes::new(&bytes);
    let tt = carbogo_raptor::Timetable::from_bytes(words.as_bytes()).unwrap();
    assert!(tt.calendars.contains(&0));

    let (entry, stops, lines, _) = at(70);
    assert_eq!((entry.ended.len(), stops, lines), (0, 0, 0));
}

/// La fin du réseau principal n'enlève pas sa région : les autres réseaux continuent. Son
/// calendrier va plus loin que sa dernière course, seule date utile au voyageur.
#[test]
fn reseau_principal_aux_horaires_finis() {
    let d = setup();
    let calendar = d.path().join("remi/calendar.txt");
    let head =
        "service_id,monday,tuesday,wednesday,thursday,friday,saturday,sunday,start_date,end_date";
    // Le vendredi 15 janvier, puis plus rien jusqu'au jeudi 21.
    std::fs::write(
        &calendar,
        format!("{head}\nS,0,0,0,0,1,0,0,20270101,20270121\n"),
    )
    .unwrap();
    let last = NaiveDate::from_ymd_opt(2027, 1, 15).unwrap();
    for start in [0, 7] {
        let r = pack(d.path(), day(start), false).unwrap();
        let entry = &r.manifest.packs[1];
        assert_eq!(entry.valid_until, day(start + 13), "{:?}", r.alerts);
        assert_eq!(entry.ended.values().collect::<Vec<_>>(), [&last]);
        let db = Connection::open(d.path().join("out/network-cvl.sqlite")).unwrap();
        assert_eq!(rows(&db, "SELECT COUNT(*) FROM lines"), ["2"]);
    }
    // Plus aucun réseau en service : pas de paquet vide.
    filibus(d.path(), "20270115");
    let r = pack(d.path(), day(7), false).unwrap();
    assert_eq!(r.manifest.packs.len(), 1);
    assert!(
        r.alerts.iter().any(|a| a.contains("expiré depuis")),
        "{:?}",
        r.alerts
    );
}

/// Les types étendus d'un réseau disent les circuits scolaires (712) et les lignes à la
/// demande (715), sans liste de numéros.
#[test]
fn types_etendus_scolaire_et_a_la_demande() {
    let d = setup();
    feed(
        &d.path().join("filibus"),
        "20270601",
        &[
            ("1", "Forum", 48.4440, 1.4900),
            ("2", "Madeleine", 48.4500, 1.5200),
        ],
        &[
            ("A", "501", "Forum - Madeleine", 3),
            ("B", "515", "Forum - Madeleine", 712),
            ("C", "807", "Forum - Madeleine", 715),
        ],
        &[
            ("1", "A", "Madeleine", &["1", "2"]),
            ("2", "B", "Madeleine", &["1", "2"]),
            ("3", "C", "Madeleine", &["1", "2"]),
        ],
    );
    pack(d.path(), day(0), false).unwrap();
    let db = Connection::open(d.path().join("out/network-cvl.sqlite")).unwrap();
    assert_eq!(
        rows(
            &db,
            "SELECT short_name, mode, reservation FROM lines
             WHERE network = 'Filibus' ORDER BY line_id"
        ),
        ["501|4|0", "807|4|1"]
    );
}

/// Bateaux : sans numéro ni couleur lisible, et une traversée sur réservation reste proposée.
#[test]
fn bateaux() {
    let d = setup();
    let dir = d.path().join("filibus");
    feed(
        &dir,
        "20270601",
        &[
            ("1", "Embarcadère nord", 48.4440, 1.4900),
            ("2", "Embarcadère sud", 48.4500, 1.5200),
        ],
        &[
            ("A", "", "LA BOUILLE  SAHURS", 4),
            ("B", "YEU", "Fromentine - Île d'Yeu", 4),
        ],
        &[
            ("1", "A", "Sud", &["1", "2"]),
            ("2", "B", "Sud", &["1", "2"]),
        ],
    );
    // Ligne A blanche ; les deux lignes sur réservation, mais seule B est déclarée comme telle.
    let edit = |name: &str, columns: &str, extra: &dyn Fn(&str) -> &'static str| {
        let t = std::fs::read_to_string(dir.join(name)).unwrap();
        let (head, body) = t.split_once('\n').unwrap();
        let body: String = body
            .lines()
            .map(|l| format!("{l},{}\n", extra(l)))
            .collect();
        std::fs::write(dir.join(name), format!("{head},{columns}\n{body}")).unwrap();
    };
    edit("routes.txt", "route_color,route_text_color", &|l| {
        if l.starts_with('A') {
            "FFFFFF,000000"
        } else {
            "112233,FFFFFF"
        }
    });
    edit("stop_times.txt", "pickup_type,drop_off_type", &|_| "3,3");
    let regions = d.path().join("regions.toml");
    let t = std::fs::read_to_string(&regions).unwrap();
    let t = t.replace(
        "file = \"filibus\"\n",
        "file = \"filibus\"\nreservation = [\"YEU\"]\nsea = [\"YEU\"]\n",
    );
    std::fs::write(&regions, t).unwrap();
    pack(d.path(), day(0), false).unwrap();
    let db = Connection::open(d.path().join("out/network-cvl.sqlite")).unwrap();
    assert_eq!(
        rows(
            &db,
            "SELECT short_name, long_name, mode, printf('%06X', color),
                    printf('%06X', text_color), reservation
             FROM lines WHERE network = 'Filibus' ORDER BY line_id"
        ),
        [
            "Bateau|LA BOUILLE - SAHURS|10|1F527B|FFFFFF|0",
            "YEU|Fromentine - Île d'Yeu|10|112233|FFFFFF|1"
        ]
    );
    assert_eq!(
        rows(
            &db,
            "SELECT short_name FROM lines JOIN sea_lines USING (line_idx)"
        ),
        ["YEU"]
    );
    let tt = std::fs::read(d.path().join("out/timetable-cvl.bin")).unwrap();
    let tt = AlignedBytes::new(&tt);
    let tt = Timetable::from_bytes(tt.as_bytes()).unwrap();
    // On embarque pour Yeu ; la ligne A, à la demande sans être déclarée, reste écartée.
    let boat = |name: &str| {
        let line: u32 = db
            .query_row(
                "SELECT line_idx FROM lines WHERE short_name = ?1",
                [name],
                |r| r.get(0),
            )
            .unwrap();
        (0..tt.n_routes())
            .any(|r| tt.route_line[r] == line && tt.can_board(r, 0) && tt.can_alight(r, 1))
    };
    assert!(boat("YEU"));
    assert!(!boat("Bateau"));
}

/// Compagnie étrangère à réservation : heures UTC, arrêts hors de France retirés, noms repris.
#[test]
fn compagnie_a_reservation() {
    let d = setup();
    let dir = d.path().join("filibus");
    feed(
        &dir,
        "20270601",
        &[
            ("1", "Paris-Gare-de-Lyon", 48.8447, 2.3736),
            ("2", "Lyon BUS STATION", 45.7600, 4.8597),
            ("3", "Torino", 45.0720, 7.6650),
            ("4", "Milano", 45.4860, 9.2040),
        ],
        &[
            ("A", "x", "Paris-Gare-de-Lyon/Torino", 2),
            ("B", "y", "Lyon - Milano", 2),
        ],
        &[
            ("1", "A", "", &["1", "2", "3"]),
            ("2", "B", "", &["2", "3", "4"]),
        ],
    );
    let agency = std::fs::read_to_string(dir.join("agency.txt")).unwrap();
    std::fs::write(
        dir.join("agency.txt"),
        agency.replace("Europe/Paris", "UTC"),
    )
    .unwrap();
    let regions = d.path().join("regions.toml");
    let t = std::fs::read_to_string(&regions).unwrap();
    let t = t.replace(
        "file = \"filibus\"\n",
        "file = \"filibus\"\nfrance_only = true\nhigh_speed = true\nreservation = [\"*\"]\n\
         stop_words = [[\"bus station\", \"gare routière\"]]\n",
    );
    std::fs::write(&regions, t).unwrap();
    pack(d.path(), day(0), false).unwrap();
    let db = Connection::open(d.path().join("out/network-cvl.sqlite")).unwrap();
    assert_eq!(
        rows(
            &db,
            "SELECT short_name, long_name, mode, reservation FROM lines WHERE network = 'Filibus'"
        ),
        ["Filibus|Paris-Gare-de-Lyon - Torino|9|1"]
    );
    assert_eq!(
        rows(
            &db,
            "SELECT s.name FROM stations s JOIN station_lines USING (station_idx)
             JOIN lines USING (line_idx) WHERE network = 'Filibus' ORDER BY s.name"
        ),
        ["Lyon gare routière", "Paris-Gare-de-Lyon"]
    );
    let line: u32 = db
        .query_row(
            "SELECT line_idx FROM lines WHERE network = 'Filibus'",
            [],
            |r| r.get(0),
        )
        .unwrap();
    let tt = std::fs::read(d.path().join("out/timetable-cvl.bin")).unwrap();
    let tt = AlignedBytes::new(&tt);
    let tt = Timetable::from_bytes(tt.as_bytes()).unwrap();
    let r = (0..tt.n_routes())
        .find(|&r| tt.route_line[r] == line)
        .unwrap();
    // 8 h UTC, 9 h à Paris en janvier.
    assert_eq!(tt.departures[tt.time_index(r, 0, 0)] as u32, 9 * 60);
}

/// Un lycée pour terminus ne fait pas un circuit scolaire : l'offre décide.
#[test]
fn terminus_au_lycee() {
    let d = setup();
    let at: &[&str] = &["1", "2"];
    let ids: Vec<String> = (0..7).map(|i| format!("c{i}")).collect();
    let mut trips = vec![("a", "A", "", at), ("b", "B", "", at)];
    trips.extend(ids.iter().map(|i| (i.as_str(), "C", "", at)));
    let dir = d.path().join("filibus");
    feed(
        &dir,
        "20270601",
        &[
            ("1", "Forum", 48.4440, 1.4900),
            ("2", "Madeleine", 48.4500, 1.5200),
        ],
        &[
            ("A", "A", "Gare - Lycée Monnet", 0),
            ("B", "B", "Gare - Lycée Fulbert", 3),
            ("C", "C", "Gare - Collège Moulin", 3),
        ],
        &trips,
    );
    // B ne roule qu'en semaine, et peu ; A roule le week-end ; C souvent, en semaine.
    std::fs::write(
        dir.join("calendar.txt"),
        "service_id,monday,tuesday,wednesday,thursday,friday,saturday,sunday,start_date,end_date\n\
         S,1,1,1,1,1,0,0,20261201,20270601\nT,1,1,1,1,1,1,0,20261201,20270601\n",
    )
    .unwrap();
    let t = std::fs::read_to_string(dir.join("trips.txt")).unwrap();
    std::fs::write(dir.join("trips.txt"), t.replace("A,S,a", "A,T,a")).unwrap();
    pack(d.path(), day(0), false).unwrap();
    let db = Connection::open(d.path().join("out/network-cvl.sqlite")).unwrap();
    assert_eq!(
        rows(
            &db,
            "SELECT short_name FROM lines WHERE network = 'Filibus' ORDER BY line_id"
        ),
        ["A", "C"]
    );
    let report = std::fs::read_to_string(d.path().join("out/rapport.md")).unwrap();
    assert!(report.contains("Filibus B (Gare - Lycée Fulbert)"));
}

/// Une zone sans position ou un arrêt inconnu ne coûte plus le paquet entier.
#[test]
fn arrets_mal_renseignes() {
    let d = setup();
    let dir = d.path().join("filibus");
    std::fs::write(
        dir.join("stops.txt"),
        "stop_id,stop_name,stop_lat,stop_lon,parent_station\n\
         Z,Forum,,,\n1,Forum,48.4440,1.4900,Z\n2,Madeleine,48.4500,1.5200,\n",
    )
    .unwrap();
    std::fs::write(
        dir.join("trips.txt"),
        "route_id,service_id,trip_id\nA,S,1\nA,S,2\n",
    )
    .unwrap();
    let st = dir.join("stop_times.txt");
    let t = std::fs::read_to_string(&st).unwrap();
    std::fs::write(
        &st,
        t + "2,09:00:00,09:00:00,1,0\n2,10:00:00,10:00:00,INCONNU,1\n",
    )
    .unwrap();
    let r = pack(d.path(), day(0), false).unwrap();
    assert_eq!(r.alerts, Vec::<String>::new());
    let db = Connection::open(d.path().join("out/network-cvl.sqlite")).unwrap();
    assert_eq!(
        rows(
            &db,
            "SELECT name, CAST(round(lat * 1000) AS INTEGER) FROM stations
             WHERE stop_id LIKE 'filibus:%' ORDER BY name"
        ),
        ["Forum|48444", "Madeleine|48450"]
    );
}

/// D'un agrégat régional, on ne prend que les exploitants demandés.
#[test]
fn agregat_filtre_par_exploitant() {
    let d = setup();
    let dir = d.path().join("filibus");
    std::fs::write(
        dir.join("agency.txt"),
        "agency_id,agency_name\nX,Altobus (Alençon)\nY,Nomad Train\n",
    )
    .unwrap();
    std::fs::write(
        dir.join("routes.txt"),
        "route_id,agency_id,route_short_name,route_long_name,route_type\n\
         T,Y,TER,Caen - Alençon,2\nA,X,A,Forum - Madeleine,3\n",
    )
    .unwrap();
    std::fs::write(
        dir.join("trips.txt"),
        "route_id,service_id,trip_id\nT,S,9\nA,S,1\n",
    )
    .unwrap();
    let regions = REGIONS.replace(
        "file = \"filibus\"",
        "file = \"filibus\"\nagencies = [\"Altobus*\"]",
    );
    std::fs::write(d.path().join("regions.toml"), regions).unwrap();
    let r = pack(d.path(), day(0), false).unwrap();
    assert_eq!(r.alerts, Vec::<String>::new());
    let db = Connection::open(d.path().join("out/network-cvl.sqlite")).unwrap();
    assert_eq!(
        rows(
            &db,
            "SELECT line_id, mode FROM lines WHERE network = 'Filibus'"
        ),
        ["filibus:A|4"]
    );
}

#[test]
fn flux_secondaire_absent_ou_court() {
    let d = setup();
    // Le réseau urbain s'arrête en cours de route : alerte, le paquet reste valable.
    filibus(d.path(), "20270115");
    let r = pack(d.path(), day(0), false).unwrap();
    assert!(r.alerts[0].contains("Filibus s'arrête le 2027-01-15"));
    assert_eq!(r.manifest.packs[1].valid_until, day(13));

    // Illisible : construit sans lui.
    std::fs::remove_file(d.path().join("filibus/stops.txt")).unwrap();
    let r = pack(d.path(), day(0), false).unwrap();
    assert!(
        r.alerts[0].contains("construit sans Filibus"),
        "{:?}",
        r.alerts
    );
    let db = Connection::open(d.path().join("out/network-cvl.sqlite")).unwrap();
    assert_eq!(rows(&db, "SELECT COUNT(*) FROM lines"), ["1"]);
}

#[test]
fn paquet_suspect_et_socle_absent() {
    let d = setup();
    pack(d.path(), day(0), false).unwrap();
    // Le paquet précédent pesait bien plus : flux tronqué, on garde l'ancien.
    let p = d.path().join("out/manifest.json");
    let mut m: Manifest = serde_json::from_slice(&std::fs::read(&p).unwrap()).unwrap();
    m.packs[0].size_bytes *= 3;
    std::fs::write(&p, serde_json::to_string(&m).unwrap()).unwrap();
    let r = pack(d.path(), day(1), true).unwrap();
    assert!(r.alerts[0].contains("paquet suspect"));
    assert_eq!(r.manifest.packs[0].valid_from, day(0));

    // Paquet indispensable en échec sans version précédente : erreur, pas de manifeste.
    let toml = REGIONS.replace("name = \"Centre\"", "name = \"Centre\"\nrequired = true");
    std::fs::write(d.path().join("regions.toml"), toml).unwrap();
    std::fs::remove_dir_all(d.path().join("remi")).unwrap();
    std::fs::remove_dir_all(d.path().join("out")).unwrap();
    assert!(pack(d.path(), day(0), false).is_err());
    assert!(!d.path().join("out/manifest.json").exists());
}

/// Deux réseaux aux mêmes identifiants sans préfixe : refusé, pas mélangé.
#[test]
fn identifiants_en_collision() {
    let d = setup();
    let toml = REGIONS
        .replace("prefix = \"filibus:\"", "prefix = \"\"")
        .replace("file = \"remi\"", "file = \"filibus\"");
    std::fs::write(d.path().join("regions.toml"), toml).unwrap();
    let r = pack(d.path(), day(0), false).unwrap();
    assert_eq!(r.manifest.packs.len(), 1);
    assert!(r.alerts[0].contains("préfixe"), "{:?}", r.alerts);
}
