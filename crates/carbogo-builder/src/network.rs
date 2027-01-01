//! Écriture de `network.sqlite` : lignes, gares, recherche plein texte, tracés.

use crate::build::Model;
use crate::gtfs::Gtfs;
use crate::traces::{self, Kind};
use crate::validations::{self, CrowdData, DAY_TYPES};
use anyhow::Result;
use rusqlite::{Connection, params};
use std::collections::HashMap;
use std::collections::HashSet;
use std::path::Path;

pub const SCHEMA: &str = r#"
CREATE TABLE meta (key TEXT PRIMARY KEY, value TEXT NOT NULL);

CREATE TABLE lines (
    line_idx INTEGER PRIMARY KEY,     -- index dense, partagé avec les paquets horaires
    line_id TEXT NOT NULL UNIQUE,     -- ex. "IDFM:C01371"
    short_name TEXT NOT NULL,
    long_name TEXT NOT NULL,
    mode INTEGER NOT NULL,            -- 0 métro, 1 RER, 2 Transilien, 3 tram, 4 bus, 5 câble, 6 TER, 7 Intercités, 8 autocar, 9 TGV, 10 bateau
    color INTEGER NOT NULL,           -- 0xRRGGBB
    text_color INTEGER NOT NULL,
    sort_order INTEGER NOT NULL,
    replacement INTEGER NOT NULL,     -- 1 = bus de remplacement d'un RER ou Transilien
    network TEXT NOT NULL DEFAULT '', -- réseau hors Île-de-France : « Rémi », « TER »…
    reservation INTEGER NOT NULL DEFAULT 0 -- 1 = réservation obligatoire
);

CREATE TABLE stations (
    station_idx INTEGER PRIMARY KEY,  -- index dense
    stop_id TEXT NOT NULL UNIQUE,     -- zone d'arrêt IDFM
    name TEXT NOT NULL,
    lat REAL NOT NULL,
    lon REAL NOT NULL,
    navigo INTEGER NOT NULL DEFAULT 1, -- 0 = hors forfait Navigo
    city TEXT NOT NULL DEFAULT ''     -- commune ; vide si inconnue
);

CREATE TABLE station_areas (          -- zones d'arrêt IDFM d'une gare regroupée (temps réel)
    stop_id TEXT PRIMARY KEY,         -- ex. "IDFM:71264" (STIF:StopArea:SP:71264: en SIRI)
    station_idx INTEGER NOT NULL
) WITHOUT ROWID;

CREATE TABLE stop_points (            -- quais et poteaux d'une gare, hors Île-de-France (temps réel)
    station_idx INTEGER NOT NULL,
    stop_id TEXT NOT NULL,            -- ex. "StopPoint:OCETrain TER-87394007"
    PRIMARY KEY (station_idx, stop_id)
) WITHOUT ROWID;

CREATE VIRTUAL TABLE stations_fts USING fts5(
    name, content='stations', content_rowid='station_idx',
    tokenize='unicode61 remove_diacritics 2'
);

CREATE TABLE station_lines (
    station_idx INTEGER NOT NULL,
    line_idx INTEGER NOT NULL,
    PRIMARY KEY (station_idx, line_idx)
) WITHOUT ROWID;

CREATE TABLE line_shapes (            -- une ligne peut avoir plusieurs branches
    line_idx INTEGER NOT NULL,
    seq INTEGER NOT NULL,
    polyline BLOB NOT NULL,           -- Douglas-Peucker puis encodage polyline (précision 1e-5)
    PRIMARY KEY (line_idx, seq)
) WITHOUT ROWID;

CREATE TABLE quays (                  -- position moyenne des quais d'une ligne ferrée dans une gare
    station_idx INTEGER NOT NULL,
    line_idx INTEGER NOT NULL,
    lat REAL NOT NULL,
    lon REAL NOT NULL,
    PRIMARY KEY (station_idx, line_idx)
) WITHOUT ROWID;

CREATE TABLE station_exits (          -- sorties d'une gare vers la rue ; une app plus ancienne les ignore
    station_idx INTEGER NOT NULL,
    exit INTEGER NOT NULL,            -- rang dans la gare
    code TEXT NOT NULL,               -- numéro affiché (« 4 »), vide si inconnu
    name TEXT NOT NULL,               -- « boulevard Voltaire », vide si inconnu
    lat REAL NOT NULL,
    lon REAL NOT NULL,
    PRIMARY KEY (station_idx, exit)
) WITHOUT ROWID;

CREATE TABLE exit_lines (             -- lignes d'où l'on accède à une sortie
    station_idx INTEGER NOT NULL,
    exit INTEGER NOT NULL,
    line_idx INTEGER NOT NULL,
    metres INTEGER NOT NULL,          -- chemin du quai à la sortie
    PRIMARY KEY (station_idx, exit, line_idx)
) WITHOUT ROWID;

CREATE TABLE step_free (               -- quais d'une ligne accessibles sans escalier ; ligne absente = inconnu
    station_idx INTEGER NOT NULL,
    line_idx INTEGER NOT NULL,
    ok INTEGER NOT NULL,              -- 1 = sans escalier depuis la rue, 0 = avec
    PRIMARY KEY (station_idx, line_idx)
) WITHOUT ROWID;

CREATE TABLE trip_ids (               -- courses GTFS d'origine de chaque course du paquet (C16)
    trip INTEGER NOT NULL,            -- rang global de la course dans timetable.bin
    days INTEGER NOT NULL,            -- jours de service (bit 0 = premier jour du paquet)
    trip_id TEXT NOT NULL,            -- trip_id du GTFS
    PRIMARY KEY (trip, trip_id)
) WITHOUT ROWID;

CREATE TABLE train_numbers (          -- numéros des TER, Intercités et TGV, communs à IDFM et SNCF
    trip INTEGER NOT NULL,            -- rang global de la course dans timetable.bin
    days INTEGER NOT NULL,            -- jours de service (bit 0 = premier jour du paquet)
    number TEXT NOT NULL,             -- ex. "860512"
    PRIMARY KEY (trip, number)
) WITHOUT ROWID;

CREATE TABLE crowd (                  -- affluence estimée en gare (validations IDFM)
    station_idx INTEGER NOT NULL,
    day_type INTEGER NOT NULL,        -- 0 semaine, 1 samedi, 2 dimanche et fêtes
    levels TEXT NOT NULL,             -- 24 chiffres, un par heure : 0 inconnu, 1 calme … 4 très chargé
    PRIMARY KEY (station_idx, day_type)
) WITHOUT ROWID;

CREATE TABLE co2_factors (            -- g CO₂e par voyageur-km (ADEME, Base Empreinte)
    key TEXT PRIMARY KEY,             -- car, metro, rail, tram, bus, ter, intercites, tgv, coach, boat, ferry, bike, ebike
    g_per_km REAL NOT NULL
);

CREATE TABLE sea_lines (              -- bateaux en mer : facteur « ferry » au lieu de « boat »
    line_idx INTEGER PRIMARY KEY
);
"#;

/// Facteurs d'émission ADEME (Base Empreinte, via Impact CO₂), relevés le
/// 14/12/2026. Ils voyagent avec le paquet de données : les changer ne demande
/// pas de nouvelle version de l'app.
pub const CO2_FACTORS: &[(&str, f64)] = &[
    // Base Carbone, relevé le 26/12/2026 : voiture moyenne, tous trajets, par passager (facteur 43809).
    ("car", 160.0),
    ("metro", 4.44),
    ("rail", 9.78),
    ("tram", 4.28),
    ("bus", 122.0),
    // Relevés le 23/12/2026 dans le code d'Impact CO₂ (usage et fabrication).
    ("ter", 27.69),
    ("intercites", 8.98),
    ("tgv", 2.93),
    ("coach", 37.56),
    // Base Carbone, relevé le 27/12/2026 : navette fluviale (facteur 28259).
    ("boat", 64.3),
    // Même relevé : navette inter-îles Petite Terre - Grande Terre (facteur 28250), faute d'un
    // facteur valide pour un ferry de métropole. Choix de ChatCarbo.
    ("ferry", 310.0),
    ("bike", 0.17),
    ("ebike", 11.0),
    // g de CO₂e par « litre de prout de vache » (pas des g/km ; voir carbogo-core co2.rs).
    ("fart_litre", 18.0),
];

pub fn write(
    path: &Path,
    g: &Gtfs,
    m: &Model,
    meta: &[(&str, String)],
    crowd: Option<&CrowdData>,
) -> Result<()> {
    if path.exists() {
        std::fs::remove_file(path)?;
    }
    let mut db = Connection::open(path)?;
    db.execute_batch("PRAGMA journal_mode=OFF; PRAGMA synchronous=OFF; PRAGMA page_size=4096;")?;
    db.execute_batch(SCHEMA)?;
    let tx = db.transaction()?;
    {
        let mut co2 = tx.prepare("INSERT INTO co2_factors VALUES (?1, ?2)")?;
        for (k, v) in CO2_FACTORS {
            co2.execute(params![k, v])?;
        }
        let mut st = tx.prepare("INSERT INTO meta VALUES (?1, ?2)")?;
        for (k, v) in meta {
            st.execute(params![k, v])?;
        }
        let mut st =
            tx.prepare("INSERT INTO lines VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11)")?;
        for (i, l) in m.lines.iter().enumerate() {
            let so = g.routes[l.gtfs_route as usize]
                .sort_order
                .unwrap_or(i as u32);
            st.execute(params![
                i as i64,
                l.line_id,
                l.short_name,
                l.long_name,
                l.mode as u32,
                l.color,
                l.text_color,
                so,
                l.replacement,
                l.network,
                l.reservation
            ])?;
        }
        let mut st = tx.prepare("INSERT INTO sea_lines VALUES (?1)")?;
        for (i, _) in m.lines.iter().enumerate().filter(|(_, l)| l.sea) {
            st.execute([i as i64])?;
        }
        let mut st = tx.prepare("INSERT INTO stations VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7)")?;
        let mut sl = tx.prepare("INSERT INTO station_lines VALUES (?1, ?2)")?;
        // Une zone d'arrêt appartient à une seule gare : une collision est une erreur.
        let mut sa = tx.prepare("INSERT INTO station_areas VALUES (?1, ?2)")?;
        let mut sp = tx.prepare("INSERT INTO stop_points VALUES (?1, ?2)")?;
        for (i, s) in m.stations.iter().enumerate() {
            st.execute(params![
                i as i64, s.stop_id, s.name, s.lat, s.lon, s.navigo, s.city
            ])?;
            for a in &s.areas {
                sa.execute(params![a, i as i64])?;
            }
            for p in &s.stop_points {
                sp.execute(params![i as i64, p])?;
            }
            for &l in &s.lines {
                sl.execute(params![i as i64, l])?;
            }
        }
        let mut st = tx.prepare("INSERT INTO trip_ids VALUES (?1, ?2, ?3)")?;
        for (trip, sources) in m.trip_sources.iter().enumerate() {
            for (id, days) in sources {
                st.execute(params![trip as i64, *days as i64, id])?;
            }
        }
        let mut st = tx.prepare("INSERT INTO train_numbers VALUES (?1, ?2, ?3)")?;
        for (trip, days, number) in &m.train_numbers {
            st.execute(params![trip, days, number])?;
        }
        let mut st = tx.prepare("INSERT INTO quays VALUES (?1, ?2, ?3, ?4)")?;
        for q in &m.quays {
            st.execute(params![q.station, q.line, q.lat, q.lon])?;
        }
        let mut st = tx.prepare("INSERT INTO station_exits VALUES (?1, ?2, ?3, ?4, ?5, ?6)")?;
        let mut el = tx.prepare("INSERT INTO exit_lines VALUES (?1, ?2, ?3, ?4)")?;
        for e in &m.exits {
            st.execute(params![e.station, e.rank, e.code, e.name, e.lat, e.lon])?;
            for (line, metres) in &e.lines {
                el.execute(params![e.station, e.rank, line, metres])?;
            }
        }
        let mut st = tx.prepare("INSERT INTO step_free VALUES (?1, ?2, ?3)")?;
        for a in &m.step_free {
            st.execute(params![a.station, a.line, a.ok])?;
        }
        if let Some(c) = crowd {
            let mut st = tx.prepare("INSERT INTO crowd VALUES (?1, ?2, ?3)")?;
            for (station, levels) in crowd_by_station(m, c) {
                for (t, l) in levels.iter().enumerate() {
                    if l.iter().any(|&v| v > 0) {
                        let text: String = l.iter().map(|v| char::from(b'0' + v)).collect();
                        st.execute(params![station, t as i64, text])?;
                    }
                }
            }
        }
        let mut st = tx.prepare("INSERT INTO line_shapes VALUES (?1, ?2, ?3)")?;
        for (line, polys) in shapes(g, m).into_iter().enumerate() {
            for (seq, p) in polys.into_iter().enumerate() {
                st.execute(params![line as i64, seq as i64, p])?;
            }
        }
    }
    tx.execute_batch("INSERT INTO stations_fts(stations_fts) VALUES ('rebuild');")?;
    tx.commit()?;
    db.execute_batch("PRAGMA optimize; VACUUM;")?;
    Ok(())
}

/// Contrôles avant publication (C33) : intégrité SQLite, index denses, références
/// des gares, lignes et zones, et accord avec le paquet horaires (identifiant de
/// génération, gares des arrêts, lignes des routes).
pub fn check(path: &Path, tt: &carbogo_raptor::Timetable) -> Result<()> {
    use anyhow::{bail, ensure};
    let db = Connection::open_with_flags(path, rusqlite::OpenFlags::SQLITE_OPEN_READ_ONLY)?;
    let ok: String = db.query_row("PRAGMA integrity_check", [], |r| r.get(0))?;
    ensure!(ok == "ok", "intégrité SQLite : {ok}");
    let count = |sql: &str| -> Result<i64> { Ok(db.query_row(sql, [], |r| r.get(0))?) };
    let n_lines = count("SELECT COUNT(*) FROM lines")?;
    let n_stations = count("SELECT COUNT(*) FROM stations")?;
    ensure!(
        count(
            "SELECT COUNT(*) FROM lines WHERE line_idx < 0 OR line_idx >= (SELECT COUNT(*) FROM lines)"
        )? == 0,
        "line_idx non dense"
    );
    ensure!(
        count(
            "SELECT COUNT(*) FROM stations WHERE station_idx < 0 OR station_idx >= (SELECT COUNT(*) FROM stations)"
        )? == 0,
        "station_idx non dense"
    );
    for (sql, what) in [
        (
            "SELECT COUNT(*) FROM station_lines WHERE station_idx NOT IN (SELECT station_idx FROM stations) OR line_idx NOT IN (SELECT line_idx FROM lines)",
            "station_lines",
        ),
        (
            "SELECT COUNT(*) FROM station_areas WHERE station_idx NOT IN (SELECT station_idx FROM stations)",
            "station_areas",
        ),
        (
            "SELECT COUNT(*) FROM stop_points WHERE station_idx NOT IN (SELECT station_idx FROM stations)",
            "stop_points",
        ),
        (
            "SELECT COUNT(*) FROM quays WHERE station_idx NOT IN (SELECT station_idx FROM stations) OR line_idx NOT IN (SELECT line_idx FROM lines)",
            "quays",
        ),
        (
            "SELECT COUNT(*) FROM station_exits WHERE station_idx NOT IN (SELECT station_idx FROM stations)",
            "station_exits",
        ),
        (
            "SELECT COUNT(*) FROM step_free WHERE station_idx NOT IN (SELECT station_idx FROM stations) OR line_idx NOT IN (SELECT line_idx FROM lines) OR ok NOT IN (0, 1)",
            "step_free",
        ),
        (
            "SELECT COUNT(*) FROM exit_lines WHERE line_idx NOT IN (SELECT line_idx FROM lines) OR (station_idx, exit) NOT IN (SELECT station_idx, exit FROM station_exits)",
            "exit_lines",
        ),
        (
            "SELECT COUNT(*) FROM crowd WHERE station_idx NOT IN (SELECT station_idx FROM stations) OR length(levels) != 24 OR levels GLOB '*[^0-4]*'",
            "crowd",
        ),
        (
            "SELECT COUNT(*) FROM line_shapes WHERE line_idx NOT IN (SELECT line_idx FROM lines)",
            "line_shapes",
        ),
        (
            "SELECT COUNT(*) FROM stations WHERE NOT (lat BETWEEN -90 AND 90 AND lon BETWEEN -180 AND 180)",
            "coordonnées des gares",
        ),
    ] {
        ensure!(count(sql)? == 0, "références invalides dans {what}");
    }
    let id: String = db.query_row("SELECT value FROM meta WHERE key = 'dataset_id'", [], |r| {
        r.get(0)
    })?;
    if id != format!("{:016x}", tt.dataset_id()) {
        bail!("dataset_id différent entre network.sqlite ({id}) et timetable.bin");
    }
    ensure!(
        tt.header.n_lines as i64 == n_lines,
        "nombre de lignes différent du paquet horaires"
    );
    ensure!(
        tt.stop_station.iter().all(|&s| (s as i64) < n_stations),
        "arrêt rattaché à une gare inconnue"
    );
    let n_trips = tt.trip_calendar.len() as i64;
    let bad_trips: i64 = db.query_row(
        "SELECT COUNT(*) FROM trip_ids WHERE trip < 0 OR trip >= ?1 OR days <= 0 OR trip_id = ''",
        [n_trips],
        |r| r.get(0),
    )?;
    ensure!(bad_trips == 0, "références invalides dans trip_ids");
    let bad_numbers: i64 = db.query_row(
        "SELECT COUNT(*) FROM train_numbers WHERE trip < 0 OR trip >= ?1 OR days <= 0 OR number = ''",
        [n_trips],
        |r| r.get(0),
    )?;
    ensure!(bad_numbers == 0, "références invalides dans train_numbers");
    Ok(())
}

/// Tracés encodés de chaque ligne : on garde les motifs qui ajoutent au moins
/// un tronçon (paire d'arrêts consécutifs) pas encore dessiné. Un train ou un bateau sans
/// tracé publié suit les voies d'OpenStreetMap, tronçon par tronçon (voir `traces`).
fn shapes(g: &Gtfs, m: &Model) -> Vec<Vec<Vec<u8>>> {
    let at = |s: u32| (g.stops[s as usize].lat, g.stops[s as usize].lon);
    let mut by_line: Vec<Vec<usize>> = vec![Vec::new(); m.lines.len()];
    for (i, p) in m.patterns.iter().enumerate() {
        by_line[p.line as usize].push(i);
    }
    let mut known: HashMap<(Kind, u32, u32), Option<Vec<traces::Point>>> = HashMap::new();
    by_line
        .into_iter()
        .enumerate()
        .map(|(line, mut pats)| {
            pats.sort_by_key(|&i| std::cmp::Reverse(m.patterns[i].stops.len()));
            let kind = Kind::of(m.lines[line].mode);
            let mut seen: HashSet<(u32, u32)> = HashSet::new();
            let mut out = Vec::new();
            let mut keep = |pts: &[(f64, f64)]| {
                out.push(encode_polyline(&simplify(pts, 0.00012)).into_bytes());
            };
            for i in pats {
                let p = &m.patterns[i];
                let edge = |w: &[u32]| (w[0].min(w[1]), w[0].max(w[1]));
                if p.stops.windows(2).all(|w| seen.contains(&edge(w))) {
                    continue;
                }
                let published = p
                    .shape
                    .and_then(|s| g.shapes.get(s as usize))
                    .filter(|s| s.len() >= 2);
                match (published, kind) {
                    // Un point par arrêt n'est pas un tracé.
                    (Some(s), None) => keep(s),
                    (Some(s), _) if s.len() > p.stops.len() => keep(s),
                    (_, Some(kind)) => {
                        // Seulement les tronçons nouveaux : ces lignes ont beaucoup de
                        // motifs, sur les mêmes voies.
                        let mut pts: Vec<(f64, f64)> = Vec::new();
                        for w in p.stops.windows(2) {
                            if seen.contains(&edge(w)) {
                                if pts.len() >= 2 {
                                    keep(&pts);
                                }
                                pts.clear();
                                continue;
                            }
                            let (a, b) = edge(w);
                            let way = known
                                .entry((kind, a, b))
                                .or_insert_with(|| traces::between(kind, at(a), at(b)));
                            match way {
                                Some(way) if a == w[0] => pts.extend(way.iter()),
                                Some(way) => pts.extend(way.iter().rev()),
                                None => pts.extend([at(w[0]), at(w[1])]),
                            }
                        }
                        if pts.len() >= 2 {
                            keep(&pts);
                        }
                    }
                    (None, None) => {
                        keep(&p.stops.iter().map(|&s| at(s)).collect::<Vec<_>>());
                    }
                }
                seen.extend(p.stops.windows(2).map(edge));
            }
            out
        })
        .collect()
}

/// Simplification de Douglas-Peucker (tolérance en degrés, ~13 m pour 0,00012).
pub fn simplify(pts: &[(f64, f64)], eps: f64) -> Vec<(f64, f64)> {
    if pts.len() < 3 {
        return pts.to_vec();
    }
    let mut keep = vec![false; pts.len()];
    keep[0] = true;
    keep[pts.len() - 1] = true;
    let mut stack = vec![(0usize, pts.len() - 1)];
    while let Some((a, b)) = stack.pop() {
        let (mut best, mut idx) = (0.0, 0);
        for i in a + 1..b {
            let d = seg_dist(pts[i], pts[a], pts[b]);
            if d > best {
                best = d;
                idx = i;
            }
        }
        if best > eps {
            keep[idx] = true;
            stack.push((a, idx));
            stack.push((idx, b));
        }
    }
    pts.iter()
        .zip(keep)
        .filter(|(_, k)| *k)
        .map(|(p, _)| *p)
        .collect()
}

fn seg_dist(p: (f64, f64), a: (f64, f64), b: (f64, f64)) -> f64 {
    let (dx, dy) = (b.0 - a.0, b.1 - a.1);
    let len2 = dx * dx + dy * dy;
    let t = if len2 == 0.0 {
        0.0
    } else {
        (((p.0 - a.0) * dx + (p.1 - a.1) * dy) / len2).clamp(0.0, 1.0)
    };
    let (x, y) = (a.0 + t * dx, a.1 + t * dy);
    ((p.0 - x).powi(2) + (p.1 - y).powi(2)).sqrt()
}

/// Encodage « polyline » de Google, précision 1e-5.
pub fn encode_polyline(pts: &[(f64, f64)]) -> String {
    let mut out = String::new();
    let (mut plat, mut plon) = (0i64, 0i64);
    for &(lat, lon) in pts {
        let (la, lo) = ((lat * 1e5).round() as i64, (lon * 1e5).round() as i64);
        enc(la - plat, &mut out);
        enc(lo - plon, &mut out);
        plat = la;
        plon = lo;
    }
    out
}

fn enc(v: i64, out: &mut String) {
    let mut v = if v < 0 { !(v << 1) } else { v << 1 } as u64;
    while v >= 0x20 {
        out.push((((v & 0x1f) | 0x20) as u8 + 63) as char);
        v >>= 5;
    }
    out.push((v as u8 + 63) as char);
}

/// Niveaux d'affluence par gare regroupée : les entrées des zones de
/// correspondance d'une même gare s'additionnent.
/// Les numéros de zone sont normalisés comme côté validations (dernier segment
/// de l'identifiant) ; un numéro rattaché à deux gares différentes est
/// ambigu et ignoré plutôt que fusionné. Les seuils sont recalculés sur les gares
/// regroupées, la population réellement affichée.
pub fn crowd_by_station(m: &Model, c: &CrowdData) -> Vec<(u32, [[u8; 24]; DAY_TYPES])> {
    let mut by_zdc: HashMap<&str, Option<u32>> = HashMap::new();
    for (i, s) in m.stations.iter().enumerate() {
        for a in s.areas.iter().chain(std::iter::once(&s.stop_id)) {
            let n = a.trim_end_matches(':').rsplit(':').next().unwrap_or("");
            if n.is_empty() {
                continue;
            }
            let e = by_zdc.entry(n).or_insert(Some(i as u32));
            if *e != Some(i as u32) {
                *e = None;
            }
        }
    }
    type Sums = ([[u32; 24]; DAY_TYPES], [[bool; 24]; DAY_TYPES]);
    let mut sums: HashMap<u32, Sums> = HashMap::new();
    for z in &c.stations {
        if let Some(&Some(s)) = by_zdc.get(z.zdc.as_str()) {
            let e = sums
                .entry(s)
                .or_insert(([[0; 24]; DAY_TYPES], [[false; 24]; DAY_TYPES]));
            for (t, (row, known)) in z.entries.iter().zip(&z.known).enumerate() {
                for (h, (&v, &k)) in row.iter().zip(known).enumerate() {
                    e.0[t][h] += v;
                    e.1[t][h] |= k;
                }
            }
        }
    }
    let thresholds = validations::thresholds_of(sums.values().map(|s| &s.0));
    let mut out: Vec<_> = sums
        .into_iter()
        .map(|(s, (e, k))| (s, validations::levels_of(&e, &k, thresholds)))
        .collect();
    out.sort_by_key(|x| x.0);
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Une zone rattachée à deux gares (identifiants qui se terminent pareil) est
    /// ambiguë : pas d'affluence attribuée plutôt qu'une fusion.
    #[test]
    fn zone_ambigue_ignoree() {
        use crate::build::{Model, Station, Stats};
        let st = |id: &str, areas: &[&str]| Station {
            stop_id: id.into(),
            areas: areas.iter().map(|a| a.to_string()).collect(),
            stop_points: vec![],
            name: id.into(),
            city: String::new(),
            lat: 48.8,
            lon: 2.3,
            navigo: true,
            lines: vec![],
        };
        let m = Model {
            lines: vec![],
            stations: vec![
                st("IDFM:1", &["IDFM:71264"]),
                st("IDFM:2", &["STIF:StopArea:SP:71264:"]),
                st("IDFM:3", &["IDFM:5"]),
            ],
            patterns: vec![],
            timetable: Default::default(),
            stats: Stats::default(),
            quays: vec![],
            exits: vec![],
            step_free: vec![],
            navigo_zones_known: true,
            trip_sources: Vec::new(),
            train_numbers: Vec::new(),
        };
        let z = |zdc: &str| crate::validations::Crowd {
            zdc: zdc.into(),
            levels: [[0; 24]; DAY_TYPES],
            entries: [[100; 24]; DAY_TYPES],
            known: [[true; 24]; DAY_TYPES],
        };
        let c = CrowdData {
            stations: vec![z("71264"), z("5")],
            ..Default::default()
        };
        let out = crowd_by_station(&m, &c);
        assert_eq!(out.iter().map(|x| x.0).collect::<Vec<_>>(), vec![2]);
    }

    #[test]
    fn polyline_reference_google() {
        // Exemple de la documentation Google.
        let pts = [(38.5, -120.2), (40.7, -120.95), (43.252, -126.453)];
        assert_eq!(encode_polyline(&pts), "_p~iF~ps|U_ulLnnqC_mqNvxq`@");
    }

    #[test]
    fn douglas_peucker() {
        let pts = [(0.0, 0.0), (0.5, 0.00001), (1.0, 0.0), (1.0, 1.0)];
        assert_eq!(
            simplify(&pts, 0.001),
            vec![(0.0, 0.0), (1.0, 0.0), (1.0, 1.0)]
        );
    }
}
