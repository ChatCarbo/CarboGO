//! Lecture de `network.sqlite` : lignes, gares, recherche plein texte et
//! grille spatiale en mémoire pour les gares à proximité.

use crate::{Result, distance_m};
use rusqlite::{Connection, OpenFlags};
use std::collections::HashMap;
use std::path::Path;
use std::sync::Mutex;

#[derive(Debug, Clone, PartialEq)]
pub struct Line {
    pub idx: u32,
    pub id: String,
    pub short_name: String,
    pub long_name: String,
    pub mode: u32,
    pub color: u32,
    pub text_color: u32,
    pub replacement: bool,
}

#[derive(Debug, Clone, PartialEq)]
pub struct Station {
    pub idx: u32,
    pub name: String,
    pub lat: f64,
    pub lon: f64,
    pub navigo: bool,
    pub lines: Vec<u32>,
}

/// Taille d'une case de la grille : environ 500 m.
const CELL_DEG: f64 = 0.005;

pub struct Network {
    db: Mutex<Connection>,
    lines: Vec<Line>,
    stations: Vec<Station>,
    grid: HashMap<(i32, i32), Vec<u32>>,
    co2: crate::co2::Co2Factors,
    /// Noms des gares découpés en mots normalisés, pour la recherche.
    search_names: Vec<Vec<String>>,
    /// Zones d'arrêt IDFM de chaque gare (« IDFM:71264 »), pour le temps réel.
    areas: Vec<Vec<String>>,
    /// Numéro de zone d'arrêt -> gare.
    area_station: HashMap<String, u32>,
    /// Affluence estimée : (gare, type de jour) -> niveau de chaque heure.
    crowd: HashMap<(u32, u8), [u8; 24]>,
    /// Position moyenne des quais : (gare, ligne) -> (lat, lon).
    quays: HashMap<(u32, u32), (f64, f64)>,
}

/// Clé de tri d'un résultat : nom différent de la saisie, mots de liaison
/// absents, hors forfait, nom qui ne commence pas par la saisie, desserte.
type SearchRank = (bool, usize, bool, bool, std::cmp::Reverse<usize>);

/// Mots qui peuvent manquer dans le nom d'une gare sans l'exclure.
const FILLER: [&str; 12] = [
    "paris", "gare", "station", "de", "du", "des", "la", "le", "les", "l", "d", "sncf",
];

/// Découpe un nom en mots sans accents, en minuscules ; « st » devient « saint ».
pub fn words(s: &str) -> Vec<String> {
    let folded: String = s
        .chars()
        .flat_map(char::to_lowercase)
        .map(|c| match c {
            'à' | 'â' | 'ä' | 'á' => 'a',
            'é' | 'è' | 'ê' | 'ë' => 'e',
            'î' | 'ï' | 'í' => 'i',
            'ô' | 'ö' | 'ó' => 'o',
            'û' | 'ù' | 'ü' | 'ú' => 'u',
            'ç' => 'c',
            'ÿ' => 'y',
            'œ' => 'o',
            c if c.is_alphanumeric() => c,
            _ => ' ',
        })
        .collect();
    folded
        .split_whitespace()
        .map(|w| match w {
            "st" => "saint".to_string(),
            "ste" => "sainte".to_string(),
            w => w.to_string(),
        })
        .collect()
}

/// Numéro d'une zone d'arrêt IDFM, quelle que soit la forme de l'identifiant :
/// « IDFM:71264 », « IDFM:monomodalStopPlace:71264 », « STIF:StopArea:SP:71264: ».
pub fn area_number(id: &str) -> Option<&str> {
    let num = id.trim_end_matches(':').rsplit(':').next()?;
    (!num.is_empty() && num.bytes().all(|b| b.is_ascii_digit())).then_some(num)
}

fn cell(lat: f64, lon: f64) -> (i32, i32) {
    (
        (lat / CELL_DEG).floor() as i32,
        (lon / CELL_DEG).floor() as i32,
    )
}

impl Network {
    pub fn open(path: &Path) -> Result<Network> {
        let db = Connection::open_with_flags(
            path,
            OpenFlags::SQLITE_OPEN_READ_ONLY | OpenFlags::SQLITE_OPEN_NO_MUTEX,
        )?;
        let lines = db
            .prepare(
                "SELECT line_idx, line_id, short_name, long_name, mode, color, text_color, replacement
                 FROM lines ORDER BY line_idx",
            )?
            .query_map([], |r| {
                Ok(Line {
                    idx: r.get(0)?,
                    id: r.get(1)?,
                    short_name: r.get(2)?,
                    long_name: r.get(3)?,
                    mode: r.get(4)?,
                    color: r.get(5)?,
                    text_color: r.get(6)?,
                    replacement: r.get(7)?,
                })
            })?
            .collect::<rusqlite::Result<Vec<_>>>()?;
        let mut stations = db
            .prepare(
                "SELECT station_idx, name, lat, lon, navigo FROM stations ORDER BY station_idx",
            )?
            .query_map([], |r| {
                Ok(Station {
                    idx: r.get(0)?,
                    name: r.get(1)?,
                    lat: r.get(2)?,
                    lon: r.get(3)?,
                    navigo: r.get(4)?,
                    lines: Vec::new(),
                })
            })?
            .collect::<rusqlite::Result<Vec<_>>>()?;
        {
            let mut st = db.prepare(
                "SELECT station_idx, line_idx FROM station_lines ORDER BY station_idx, line_idx",
            )?;
            let mut rows = st.query([])?;
            while let Some(r) = rows.next()? {
                let (s, l): (u32, u32) = (r.get(0)?, r.get(1)?);
                if let Some(station) = stations.get_mut(s as usize) {
                    station.lines.push(l);
                }
            }
        }
        let mut grid: HashMap<(i32, i32), Vec<u32>> = HashMap::new();
        for s in &stations {
            grid.entry(cell(s.lat, s.lon)).or_default().push(s.idx);
        }
        // Facteurs CO₂ du paquet ; un paquet plus ancien n'a pas la table.
        let rows: Vec<(String, f64)> = db
            .prepare("SELECT key, g_per_km FROM co2_factors")
            .and_then(|mut st| {
                st.query_map([], |r| Ok((r.get(0)?, r.get(1)?)))?
                    .collect::<rusqlite::Result<Vec<_>>>()
            })
            .unwrap_or_default();
        let co2 = crate::co2::Co2Factors::default().with(&rows);
        let search_names = stations.iter().map(|s| words(&s.name)).collect();
        // Zones d'arrêt ; un paquet plus ancien n'a que la zone principale.
        let mut pairs: Vec<(String, u32)> = db
            .prepare("SELECT stop_id, station_idx FROM station_areas")
            .and_then(|mut st| {
                st.query_map([], |r| Ok((r.get(0)?, r.get(1)?)))?
                    .collect::<rusqlite::Result<Vec<_>>>()
            })
            .unwrap_or_default();
        if pairs.is_empty() {
            pairs = db
                .prepare("SELECT stop_id, station_idx FROM stations")?
                .query_map([], |r| Ok((r.get(0)?, r.get(1)?)))?
                .collect::<rusqlite::Result<Vec<_>>>()?;
        }
        let mut areas = vec![Vec::new(); stations.len()];
        let mut area_station = HashMap::new();
        for (id, s) in pairs {
            if let Some(a) = areas.get_mut(s as usize) {
                if let Some(num) = area_number(&id) {
                    area_station.insert(num.to_string(), s);
                }
                a.push(id);
            }
        }
        // Affluence et quais ; un paquet plus ancien n'a pas ces tables.
        let crowd: HashMap<(u32, u8), [u8; 24]> = db
            .prepare("SELECT station_idx, day_type, levels FROM crowd")
            .and_then(|mut st| {
                st.query_map([], |r| {
                    let text: String = r.get(2)?;
                    let mut l = [0u8; 24];
                    for (h, b) in text.bytes().take(24).enumerate() {
                        l[h] = b.saturating_sub(b'0').min(4);
                    }
                    Ok(((r.get(0)?, r.get(1)?), l))
                })?
                .collect::<rusqlite::Result<HashMap<_, _>>>()
            })
            .unwrap_or_default();
        let quays: HashMap<(u32, u32), (f64, f64)> = db
            .prepare("SELECT station_idx, line_idx, lat, lon FROM quays")
            .and_then(|mut st| {
                st.query_map([], |r| Ok(((r.get(0)?, r.get(1)?), (r.get(2)?, r.get(3)?))))?
                    .collect::<rusqlite::Result<HashMap<_, _>>>()
            })
            .unwrap_or_default();
        Ok(Network {
            crowd,
            quays,
            db: Mutex::new(db),
            lines,
            stations,
            grid,
            co2,
            search_names,
            areas,
            area_station,
        })
    }

    /// Niveaux d'affluence estimée d'une gare pour un type de jour
    /// (0 semaine, 1 samedi, 2 dimanche et fêtes), heure par heure.
    pub fn crowd(&self, station: u32, day_type: u8) -> Option<&[u8; 24]> {
        self.crowd.get(&(station, day_type))
    }

    /// Position moyenne des quais d'une ligne dans une gare.
    pub fn quay(&self, station: u32, line: u32) -> Option<(f64, f64)> {
        self.quays.get(&(station, line)).copied()
    }

    /// Zones d'arrêt IDFM d'une gare (« IDFM:71264 »).
    pub fn station_areas(&self, idx: u32) -> &[String] {
        self.areas
            .get(idx as usize)
            .map(Vec::as_slice)
            .unwrap_or(&[])
    }

    /// Gare qui regroupe une zone d'arrêt IDFM. Accepte « IDFM:71264 »,
    /// « stop_area:IDFM:71264 » ou « STIF:StopArea:SP:71264: ».
    pub fn station_for_area(&self, id: &str) -> Option<u32> {
        self.area_station.get(area_number(id)?).copied()
    }

    /// Facteurs d'émission (g CO₂e par voyageur-km).
    pub fn co2(&self) -> &crate::co2::Co2Factors {
        &self.co2
    }

    pub fn lines(&self) -> &[Line] {
        &self.lines
    }

    pub fn line(&self, idx: u32) -> Option<&Line> {
        self.lines.get(idx as usize)
    }

    pub fn stations(&self) -> &[Station] {
        &self.stations
    }

    pub fn station(&self, idx: u32) -> Option<&Station> {
        self.stations.get(idx as usize)
    }

    /// Recherche de gares par nom, tolérante : sans accents ni casse, tirets
    /// et apostrophes comme des espaces, mots dans n'importe quel ordre, chaque
    /// mot tapé étant un début de mot du nom (« gare l » trouve « Gare de
    /// Lyon », « st denis » trouve « Saint-Denis »). Les mots de liaison
    /// (« paris », « gare », « de »…) qui ne figurent pas dans le nom sont
    /// ignorés : « paris Montparnasse » trouve « Montparnasse ».
    /// Classement : tous les mots trouvés, gares du forfait Navigo d'abord,
    /// nom qui commence par la saisie, puis les gares les plus desservies.
    pub fn search(&self, query: &str, limit: u32) -> Result<Vec<Station>> {
        let q = words(query);
        if q.is_empty() {
            return Ok(Vec::new());
        }
        let wanted: Vec<&String> = q.iter().filter(|w| !FILLER.contains(&w.as_str())).collect();
        let joined = q.join(" ");
        let mut hits: Vec<(u32, SearchRank)> = Vec::new();
        for (i, name) in self.search_names.iter().enumerate() {
            let has = |w: &str| name.iter().any(|n| n.starts_with(w));
            // Mots significatifs : tous obligatoires ; mots de liaison : bonus s'ils y sont.
            if !wanted.iter().all(|w| has(w)) {
                continue;
            }
            if wanted.is_empty() && !q.iter().all(|w| has(w)) {
                continue;
            }
            let missing_filler = q.iter().filter(|w| !has(w)).count();
            let st = &self.stations[i];
            let flat = name.join(" ");
            hits.push((
                i as u32,
                (
                    flat != joined,
                    missing_filler,
                    !st.navigo,
                    !flat.starts_with(&joined),
                    std::cmp::Reverse(st.lines.len()),
                ),
            ));
        }
        hits.sort_by_key(|a| a.1);
        Ok(hits
            .into_iter()
            .take(limit as usize)
            .map(|(i, _)| self.stations[i as usize].clone())
            .collect())
    }

    /// Gares dans un rayon donné, de la plus proche à la plus lointaine.
    pub fn nearby(&self, lat: f64, lon: f64, radius_m: f64, limit: usize) -> Vec<(u32, f64)> {
        let reach = (radius_m / 111_000.0 / CELL_DEG).ceil() as i32 + 1;
        let (cy, cx) = cell(lat, lon);
        let mut out = Vec::new();
        for dy in -reach..=reach {
            for dx in -reach..=reach {
                if let Some(v) = self.grid.get(&(cy + dy, cx + dx)) {
                    for &i in v {
                        let s = &self.stations[i as usize];
                        let d = distance_m((lat, lon), (s.lat, s.lon));
                        if d <= radius_m {
                            out.push((i, d));
                        }
                    }
                }
            }
        }
        out.sort_by(|a, b| a.1.total_cmp(&b.1));
        out.truncate(limit);
        out
    }

    /// Tracés encodés (polyline Google, précision 1e-5) d'une ligne.
    pub fn line_shapes(&self, line_idx: u32) -> Result<Vec<String>> {
        let db = self.db.lock().unwrap_or_else(|e| e.into_inner());
        let v = db
            .prepare_cached("SELECT polyline FROM line_shapes WHERE line_idx = ?1 ORDER BY seq")?
            .query_map([line_idx], |r| r.get::<_, Vec<u8>>(0))?
            .map(|r| r.map(|b| String::from_utf8_lossy(&b).into_owned()))
            .collect::<rusqlite::Result<_>>()?;
        Ok(v)
    }

    pub fn meta(&self, key: &str) -> Option<String> {
        let db = self.db.lock().unwrap_or_else(|e| e.into_inner());
        db.query_row("SELECT value FROM meta WHERE key = ?1", [key], |r| r.get(0))
            .ok()
    }
}
