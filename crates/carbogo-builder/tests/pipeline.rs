//! Construction complète sur un petit GTFS d'exemple (tests/fixtures/mini).

use carbogo_builder::{Options, run};
use carbogo_raptor::format::AlignedBytes;
use carbogo_raptor::{Mode, Timetable};
use chrono::NaiveDate;
use rusqlite::Connection;
use std::path::PathBuf;

fn build() -> (tempfile::TempDir, carbogo_builder::build::Model) {
    let dir = tempfile::tempdir().unwrap();
    let opts = Options {
        gtfs: PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("tests/fixtures/mini"),
        out: dir.path().to_path_buf(),
        start: NaiveDate::from_ymd_opt(2026, 12, 14).unwrap(), // un lundi
        days: 14,
        zstd_level: 3,
        validations: Some(
            PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("tests/fixtures/validations"),
        ),
    };
    let model = run(&opts).unwrap();
    (dir, model)
}

fn load(dir: &tempfile::TempDir, name: &str) -> AlignedBytes {
    AlignedBytes::new(&std::fs::read(dir.path().join(name)).unwrap())
}

#[test]
fn fichiers_produits() {
    let (dir, _) = build();
    for f in [
        "network.sqlite",
        "network.sqlite.zst",
        "timetable.bin",
        "timetable.bin.zst",
        "manifest.json",
        "rapport.md",
    ] {
        assert!(dir.path().join(f).exists(), "{f} manquant");
    }
    let manifest: serde_json::Value =
        serde_json::from_str(&std::fs::read_to_string(dir.path().join("manifest.json")).unwrap())
            .unwrap();
    assert_eq!(manifest["files"].as_array().unwrap().len(), 2);
    assert_eq!(manifest["service_start"], "2026-12-14");
}

#[test]
fn lignes_et_paquets() {
    let (_, m) = build();
    let line = |sn: &str| {
        m.lines
            .iter()
            .find(|l| l.short_name == sn && !l.replacement)
            .unwrap()
    };
    assert_eq!(line("1").mode, Mode::Metro);
    assert_eq!(line("A").mode, Mode::Rer);
    assert_eq!(line("P").mode, Mode::Transilien);
    assert_eq!(line("38").mode, Mode::Bus);
    assert!(!line("38").replacement);
    let bus_a = m
        .lines
        .iter()
        .find(|l| l.short_name == "A" && l.mode == Mode::Bus)
        .unwrap();
    assert!(bus_a.replacement, "bus de remplacement du RER A");
    // Un bateau reste un bateau dans le réseau, mais `timetable.bin` le note comme un bus :
    // l'app 2.0.0-beta.1 refuserait un mode inconnu.
    let boat = m.lines.iter().position(|l| l.short_name == "V1").unwrap();
    assert_eq!(m.lines[boat].mode, Mode::Bateau);
    assert_eq!(m.timetable.line_mode[boat], Mode::Bus as u32);
}

#[test]
fn gares_regroupees_et_hors_navigo() {
    let (_, m) = build();
    let chatelet: Vec<_> = m
        .stations
        .iter()
        .filter(|s| s.name.starts_with("Ch") && s.name.contains("telet"))
        .collect();
    assert_eq!(
        chatelet.len(),
        1,
        "Châtelet métro et RER forment une seule gare"
    );
    assert_eq!(
        chatelet[0].lines.len(),
        3,
        "métro 1, RER A et bus de remplacement"
    );
    let gare = |n: &str| m.stations.iter().find(|s| s.name == n).unwrap();
    assert!(
        !gare("Château-Thierry").navigo,
        "forcée hors forfait malgré sa zone 5"
    );
    assert!(gare("Meaux").navigo);
    assert_eq!(gare("Nation").city, "Paris");
    assert_eq!(gare("Vélizy 2").city, "Vélizy-Villacoublay");
    assert!(gare("Gare de l'Est").navigo);
    assert!(
        gare("Versailles Château").navigo,
        "un arrêt de bus n'est jamais marqué hors forfait"
    );
}

#[test]
fn paquet_horaires() {
    let (dir, m) = build();
    let bytes = load(&dir, "timetable.bin");
    let tt = Timetable::from_bytes(bytes.as_bytes()).unwrap();
    let rer_a = m
        .lines
        .iter()
        .position(|l| l.short_name == "A" && l.mode == Mode::Rer)
        .unwrap() as u32;
    let metro = m.lines.iter().position(|l| l.short_name == "1").unwrap() as u32;

    // La course rapide double la lente : deux routes distinctes pour le RER A.
    let rer_routes: Vec<usize> = (0..tt.n_routes())
        .filter(|&r| tt.route_line[r] == rer_a)
        .collect();
    assert_eq!(rer_routes.len(), 2);
    // La course de 2025 hors fenêtre est écartée (sinon une 3e route à 2 arrêts existerait).
    assert!(rer_routes.iter().all(|&r| tt.route_stops(r).len() == 3));

    // Métro : m1_a et m1_a_we fusionnées (semaine + week-end), m1_b interpolée.
    let r = (0..tt.n_routes())
        .find(|&r| tt.route_line[r] == metro)
        .unwrap();
    assert_eq!(tt.route_n_trips(r), 2);
    assert!(tt.trip_runs(r, 0, 0), "lundi");
    assert!(tt.trip_runs(r, 0, 5), "samedi");
    assert!(!tt.trip_runs(r, 1, 5), "m1_b ne circule pas le samedi");
    assert!(!tt.trip_runs(r, 1, 11), "m1_b supprimée le 25 décembre");
    assert!(
        tt.trip_runs(r, 0, 11),
        "service du week-end ajouté le 25 décembre"
    );
    assert_eq!(
        tt.departures[tt.time_index(r, 0, 1)],
        8 * 60 + 4,
        "départ 08:04:30 arrondi à la minute inférieure (C19)"
    );
    assert_eq!(
        tt.arrivals[tt.time_index(r, 1, 1)],
        8 * 60 + 10,
        "heure interpolée"
    );

    // Correspondance Châtelet métro -> RER : 5 minutes (transfers.txt).
    let chat_m = (0..tt.n_stops())
        .find(|&s| {
            tt.routes_at(s)
                .iter()
                .any(|sr| sr.route as usize == r && sr.pos == 0)
        })
        .unwrap();
    let t = tt.transfers_from(chat_m);
    assert!(t.iter().any(|t| t.minutes == 5));

    // Tous les bus sont dans le paquet, banlieue comprise.
    let bus = m.lines.iter().position(|l| l.short_name == "9999").unwrap() as u32;
    assert!((0..tt.n_routes()).any(|r| tt.route_line[r] == bus));
}

#[test]
fn recherche_sans_accents() {
    let (dir, _) = build();
    let db = Connection::open(dir.path().join("network.sqlite")).unwrap();
    let names: Vec<String> = db
        .prepare("SELECT s.name FROM stations_fts f JOIN stations s ON s.station_idx = f.rowid WHERE stations_fts MATCH ?1")
        .unwrap()
        .query_map(["chateau*"], |r| r.get(0))
        .unwrap()
        .map(Result::unwrap)
        .collect();
    assert!(names.contains(&"Château-Thierry".to_string()), "{names:?}");
    assert!(
        names.contains(&"Versailles Château".to_string()),
        "{names:?}"
    );
    let shapes: i64 = db
        .query_row("SELECT count(*) FROM line_shapes", [], |r| r.get(0))
        .unwrap();
    assert!(shapes >= 5);
}

#[test]
fn affluence_et_quais() {
    let (dir, m) = build();
    let db = Connection::open(dir.path().join("network.sqlite")).unwrap();
    let gdl: i64 = db
        .query_row(
            "SELECT station_idx FROM stations WHERE name = 'Gare de Lyon'",
            [],
            |r| r.get(0),
        )
        .unwrap();
    let levels: String = db
        .query_row(
            "SELECT levels FROM crowd WHERE station_idx = ?1 AND day_type = 0",
            [gdl],
            |r| r.get(0),
        )
        .unwrap();
    assert_eq!(levels.len(), 24);
    // 100 000 entrées par jour, la moitié à 8 h, l'autre à 18 h : les heures les plus chargées.
    assert_eq!(&levels[8..9], "4");
    assert_eq!(&levels[18..19], "4");
    assert_eq!(&levels[12..13], "0");
    // Châtelet : un samedi compté (12/12), donc un profil de samedi.
    let samedi: i64 = db
        .query_row("SELECT COUNT(*) FROM crowd WHERE day_type = 1", [], |r| {
            r.get(0)
        })
        .unwrap();
    assert_eq!(samedi, 1);
    let period: String = db
        .query_row(
            "SELECT value FROM meta WHERE key = 'crowd_period'",
            [],
            |r| r.get(0),
        )
        .unwrap();
    assert_eq!(period, "2026-12-09/2026-12-12");
    // Quais de Gare de Lyon : métro 1, RER A et navette fluviale.
    let quais: i64 = db
        .query_row(
            "SELECT COUNT(*) FROM quays WHERE station_idx = ?1",
            [gdl],
            |r| r.get(0),
        )
        .unwrap();
    assert_eq!(quais, 3);
    // Pas de quai dans une gare desservie seulement par des bus.
    assert!(m.quays.iter().all(|q| {
        m.stations[q.station as usize]
            .lines
            .iter()
            .any(|&l| m.lines[l as usize].mode != Mode::Bus)
    }));
    let rapport = std::fs::read_to_string(dir.path().join("rapport.md")).unwrap();
    assert!(rapport.contains("## Affluence estimée"));
}

/// C05 / C33 / D02 : même identifiant de génération dans les trois fichiers, base
/// vérifiée, aucun dossier temporaire laissé.
#[test]
fn generation_commune() {
    let (dir, _) = build();
    let bytes = load(&dir, "timetable.bin");
    let tt = Timetable::from_bytes_checked(bytes.as_bytes()).unwrap();
    assert_eq!(tt.header.version, carbogo_raptor::format::VERSION);
    let id = format!("{:016x}", tt.dataset_id());
    assert_ne!(tt.dataset_id(), 0);
    let db = Connection::open(dir.path().join("network.sqlite")).unwrap();
    let meta: String = db
        .query_row("SELECT value FROM meta WHERE key = 'dataset_id'", [], |r| {
            r.get(0)
        })
        .unwrap();
    assert_eq!(meta, id);
    let manifest: serde_json::Value =
        serde_json::from_str(&std::fs::read_to_string(dir.path().join("manifest.json")).unwrap())
            .unwrap();
    assert_eq!(manifest["dataset_id"], id.as_str());
    assert_eq!(manifest["format"], carbogo_builder::DATA_FORMAT);
    assert!(std::fs::read_dir(dir.path()).unwrap().all(|e| {
        !e.unwrap()
            .file_name()
            .to_string_lossy()
            .starts_with(".construction")
    }));
    carbogo_builder::network::check(&dir.path().join("network.sqlite"), &tt).unwrap();
    // Une base d'une autre génération est refusée.
    drop(db);
    let db = Connection::open(dir.path().join("network.sqlite")).unwrap();
    db.execute(
        "UPDATE meta SET value = '0000000000000001' WHERE key = 'dataset_id'",
        [],
    )
    .unwrap();
    drop(db);
    assert!(carbogo_builder::network::check(&dir.path().join("network.sqlite"), &tt).is_err());
    let rapport = std::fs::read_to_string(dir.path().join("rapport.md")).unwrap();
    assert!(rapport.contains("## Contrôles du GTFS"));
}

#[test]
fn sorties_de_gare() {
    let (_dir, m) = build();
    let gdl = (m.stations.iter())
        .position(|s| s.name == "Gare de Lyon")
        .unwrap() as u32;
    let line = |id: &str| m.lines.iter().position(|l| l.line_id == id).unwrap() as u32;
    let (metro, rer) = (line("M1"), line("RERA"));
    let metres =
        |e: &carbogo_builder::exits::Exit, l: u32| e.lines.iter().find(|x| x.0 == l).map(|x| x.1);
    let found: Vec<_> = (m.exits.iter())
        .map(|e| (e.station, e.rank, e.code.as_str(), e.name.as_str()))
        .collect();
    // La sortie décrite deux fois est réunie, l'accès à sens unique vers le quai est écarté.
    assert_eq!(
        found,
        [
            (gdl, 0, "1", "boulevard Diderot"),
            (gdl, 1, "2", "rue de Chalon"),
            (gdl, 2, "", ""),
        ]
    );
    assert_eq!(metres(&m.exits[0], metro), Some(200));
    assert_eq!(metres(&m.exits[0], rer), Some(120));
    // Sans longueur dans le GTFS : vol d'oiseau et détour.
    let guess = metres(&m.exits[1], rer).unwrap();
    assert!((250..400).contains(&guess), "{guess}");
    assert_eq!(metres(&m.exits[2], rer), None);
}

/// Un quai sans réponse reprend celle de sa gare, un bus n'est pas noté, et une gare muette reste
/// inconnue.
#[test]
fn acces_sans_escalier() {
    let (_dir, m) = build();
    let found: std::collections::BTreeSet<_> = (m.step_free.iter())
        .map(|a| {
            let (s, l) = (&m.stations[a.station as usize], &m.lines[a.line as usize]);
            (s.name.as_str(), l.line_id.as_str(), a.ok)
        })
        .collect();
    let expected = [
        ("Châtelet", "M1", false),
        ("Châtelet", "RERA", true),
        // Le bateau de l'essai part de la zone de la gare.
        ("Gare de Lyon", "BATEAU", true),
        ("Gare de Lyon", "M1", true),
        ("Gare de Lyon", "RERA", true),
        ("Nation", "M1", true),
        ("Nation", "RERA", true),
    ];
    assert_eq!(found, expected.into_iter().collect());
}
