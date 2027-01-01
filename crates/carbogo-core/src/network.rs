//! Lecture de `network.sqlite` : lignes, gares, recherche plein texte et
//! grille spatiale en mémoire pour les gares à proximité.

use crate::{Result, distance_m};
use carbogo_raptor::Mode;
use rusqlite::{Connection, OpenFlags};
use std::collections::{HashMap, HashSet};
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
    /// Réseau hors Île-de-France (« Rémi », « TER ») ; vide pour IDFM.
    pub network: String,
    pub reservation: bool,
}

#[derive(Debug, Clone, PartialEq)]
pub struct Station {
    pub idx: u32,
    pub name: String,
    /// Commune ; vide si elle est inconnue (étranger, paquet plus ancien).
    pub city: String,
    pub lat: f64,
    pub lon: f64,
    pub navigo: bool,
    pub lines: Vec<u32>,
}

/// Sortie d'une gare vers la rue.
#[derive(Debug, Clone, PartialEq)]
pub struct Exit {
    /// Numéro affiché dans la gare (« 4 ») ; vide s'il est inconnu.
    pub code: String,
    /// « boulevard Voltaire » ; vide s'il est inconnu.
    pub name: String,
    pub lat: f64,
    pub lon: f64,
}

/// Une ligne absente des sorties (un TGV du paquet des trains) prend celles de la ligne de
/// train dont les quais sont les plus proches des siens, jusqu'à cette distance.
const SAME_TRACKS_M: f64 = 400.0;

/// Détour d'une marche par rapport au vol d'oiseau, comme les longueurs de `exit_lines`.
const WALK_DETOUR: f64 = 1.2;

/// Taille d'une case de la grille : environ 500 m.
const CELL_DEG: f64 = 0.005;

pub struct Network {
    db: Mutex<Connection>,
    /// La base garde-t-elle les `trip_id` GTFS (table `trip_ids`, C16) ?
    trip_ids: bool,
    /// Sorties des gares (table `station_exits`), lues à la demande.
    exits: bool,
    /// (gare, ligne) → quais accessibles sans escalier ; absente = inconnu.
    step_free: HashMap<(u32, u32), bool>,
    lines: Vec<Line>,
    stations: Vec<Station>,
    grid: HashMap<(i32, i32), Vec<u32>>,
    co2: crate::co2::Co2Factors,
    /// Lignes de bateau en mer, au facteur « ferry ».
    sea_lines: HashSet<u32>,
    /// Noms des gares découpés en mots normalisés, pour la recherche.
    search_names: Vec<Vec<String>>,
    /// Villes en mots normalisés (une fois chacune), et celle de chaque gare.
    cities: Vec<Vec<String>>,
    station_city: Vec<u32>,
    /// Zones d'arrêt IDFM de chaque gare (« IDFM:71264 »), pour le temps réel.
    areas: Vec<Vec<String>>,
    /// Numéro de zone d'arrêt -> gare.
    area_station: HashMap<String, u32>,
    /// Zone d'arrêt d'un paquet régional (identifiant entier) -> gare.
    foreign_areas: HashMap<String, u32>,
    /// Affluence estimée : (gare, type de jour) -> niveau de chaque heure.
    crowd: HashMap<(u32, u8), [u8; 24]>,
    /// Position moyenne des quais : (gare, ligne) -> (lat, lon).
    quays: HashMap<(u32, u32), (f64, f64)>,
}

/// Clé de tri d'un résultat : rang (voir `search`), mots de liaison absents, mots
/// trouvés seulement dans la ville, hors forfait, nom qui ne commence pas par la
/// saisie, desserte.
type SearchRank = (u8, usize, usize, bool, bool, std::cmp::Reverse<usize>);

/// Mots qui peuvent manquer dans le nom d'une gare sans l'exclure.
const FILLER: [&str; 12] = [
    "paris", "gare", "station", "de", "du", "des", "la", "le", "les", "l", "d", "sncf",
];

/// Texte cherché, découpé une fois pour toutes les gares.
pub(crate) struct Query {
    words: Vec<String>,
    pub joined: String,
}

impl Query {
    pub fn new(text: &str) -> Self {
        let words = words(text);
        let joined = words.join(" ");
        Query { words, joined }
    }

    pub fn is_empty(&self) -> bool {
        self.words.is_empty()
    }

    /// Mots de liaison absents d'un nom, ou `None` si le nom ne correspond pas : les mots
    /// significatifs (tous, s'il n'y a que des mots de liaison) doivent y commencer un mot.
    pub fn missing_filler<'a>(&self, name: impl Iterator<Item = &'a str> + Clone) -> Option<usize> {
        let filler = |w: &String| FILLER.contains(&w.as_str());
        let only_filler = self.words.iter().all(filler);
        let mut missing = 0;
        for w in &self.words {
            if name.clone().any(|n| n.starts_with(w.as_str())) {
                continue;
            }
            if only_filler || !filler(w) {
                return None;
            }
            missing += 1;
        }
        Some(missing)
    }

    /// Mots qui ne commencent aucun mot du nom.
    pub fn absent<'a>(&self, name: impl Iterator<Item = &'a str> + Clone) -> usize {
        let found = |w: &&String| name.clone().any(|n| n.starts_with(w.as_str()));
        self.words.iter().filter(|w| !found(w)).count()
    }

    /// La saisie commence-t-elle par cette ville, seule ou suivie d'un arrêt ? Les mots de
    /// liaison du début ne comptent pas (« gare de lille »).
    pub fn starts_with_city(&self, city: &[String]) -> bool {
        let filler = |w: &String| w != "paris" && FILLER.contains(&w.as_str());
        let start = self.words.iter().position(|w| !filler(w)).unwrap_or(0);
        !city.is_empty() && (self.words.starts_with(city) || self.words[start..].starts_with(city))
    }

    /// Cette ville est-elle nommée dans la saisie, où que ce soit ? Son dernier mot peut être
    /// en cours de frappe (« aéroport de borde »).
    fn names_city(&self, city: &[String]) -> bool {
        let Some((last, start)) = city.split_last() else {
            return false;
        };
        let n = self.words.len();
        (0..(n + 1).saturating_sub(city.len())).any(|i| {
            let end = i + start.len();
            let typed = &self.words[end];
            self.words[i..end] == *start
                && (typed == last
                    || (end + 1 == n
                        && typed.chars().count() >= 4
                        && last.starts_with(typed.as_str())))
        })
    }
}

/// Un lieu porte souvent le nom de la grande ville voisine et non celui de sa commune :
/// l'aéroport de Bordeaux est à Mérignac, celui de Nantes à Bouguenais.
const NEAR_CITY_M: f64 = 20_000.0;

/// Mots d'une ville, et positions de ses arrêts.
type CityStops<'a> = (&'a [String], Vec<(f64, f64)>);

/// Villes nommées dans la saisie.
pub(crate) struct NamedCities<'a> {
    found: Vec<CityStops<'a>>,
    /// Mots de la saisie qu'aucune de ces villes n'explique : le nom de l'arrêt doit les avoir.
    others: Vec<String>,
}

impl<'a> NamedCities<'a> {
    /// `cities` : mots de chaque commune ; `stops` : commune et position de chaque arrêt.
    pub fn new(
        q: &Query,
        cities: impl Iterator<Item = &'a [String]>,
        stops: impl Iterator<Item = (usize, (f64, f64))>,
    ) -> Self {
        let mut found = Vec::new();
        let slot: Vec<Option<usize>> = cities
            .map(|c| {
                q.names_city(c).then(|| {
                    found.push((c, Vec::new()));
                    found.len() - 1
                })
            })
            .collect();
        if !found.is_empty() {
            for (city, at) in stops {
                if let Some(i) = slot[city] {
                    found[i].1.push(at);
                }
            }
        }
        let explained =
            |w: &String| (found.iter()).any(|(c, _)| c.iter().any(|n| n.starts_with(w.as_str())));
        let others = (q.words.iter())
            .filter(|w| !FILLER.contains(&w.as_str()) && !explained(w))
            .cloned()
            .collect();
        NamedCities { found, others }
    }

    /// Arrêt qui répond à la saisie une fois retiré le nom d'une ville voisine : nombre de mots
    /// de son nom qui ne sont pas dans la saisie (« Aéroport » passe avant « Rue de l'Aéroport »).
    pub fn beside<'n>(
        &self,
        q: &Query,
        name: impl Iterator<Item = &'n str> + Clone,
        city: impl Iterator<Item = &'n str> + Clone,
        at: (f64, f64),
    ) -> Option<usize> {
        let has = |w: &String| {
            name.clone()
                .chain(city.clone())
                .any(|n| n.starts_with(w.as_str()))
        };
        // Écarte presque tous les arrêts dès le premier mot.
        if self.found.is_empty() || !self.others.iter().all(has) {
            return None;
        }
        let mut named = false;
        let mut missing: Vec<&String> = Vec::new();
        for w in q.words.iter().filter(|w| !FILLER.contains(&w.as_str())) {
            if name.clone().any(|n| n.starts_with(w.as_str())) {
                named = true;
            } else if !city.clone().any(|n| n.starts_with(w.as_str())) {
                missing.push(w);
            }
        }
        // Sans un mot du nom, toute la banlieue répondrait à « gare de Bordeaux ».
        if !named || missing.is_empty() {
            return None;
        }
        let near = self.found.iter().any(|(c, stops)| {
            missing
                .iter()
                .all(|w| c.iter().any(|n| n.starts_with(w.as_str())))
                && stops
                    .iter()
                    .any(|&s| crate::distance_m(at, s) <= NEAR_CITY_M)
        });
        let extra =
            |n: &&str| !FILLER.contains(n) && !q.words.iter().any(|w| n.starts_with(w.as_str()));
        near.then(|| name.filter(extra).count())
    }
}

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
            c if c.is_alphanumeric() => c,
            _ => ' ',
        })
        .collect::<String>()
        // Ligatures : « Œuvre », « Lætitia » s'écrivent aussi « oeuvre », « laetitia ».
        .replace('œ', "oe")
        .replace('æ', "ae");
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

/// Identifiant d'un autre réseau qu'IDFM (paquets régionaux) ?
fn is_foreign(id: &str) -> bool {
    id.contains(':') && !id.split(':').any(|p| p == "IDFM" || p == "STIF")
}

/// La table existe-t-elle ? Les paquets plus anciens n'ont pas toutes les tables :
/// une table absente est normale, mais une table présente et illisible est une erreur.
pub(crate) fn has_table(db: &Connection, name: &str) -> Result<bool> {
    Ok(db.query_row(
        "SELECT COUNT(*) FROM sqlite_schema WHERE type = 'table' AND name = ?1",
        [name],
        |r| r.get::<_, i64>(0),
    )? > 0)
}

/// Bus ou autocar ?
fn is_road(mode: u32) -> bool {
    [Mode::Bus as u32, Mode::Autocar as u32].contains(&mode)
}

pub(crate) fn has_column(db: &Connection, table: &str, column: &str) -> Result<bool> {
    Ok(db.query_row(
        "SELECT COUNT(*) FROM pragma_table_info(?1) WHERE name = ?2",
        [table, column],
        |r| r.get::<_, i64>(0),
    )? > 0)
}

fn invalid(m: &str) -> crate::Error {
    crate::Error::Invalid(format!("base réseau invalide : {m}"))
}

fn cell(lat: f64, lon: f64) -> (i32, i32) {
    (
        (lat / CELL_DEG).floor() as i32,
        (lon / CELL_DEG).floor() as i32,
    )
}

impl Network {
    pub fn open(path: &Path) -> Result<Network> {
        Self::open_with(path, true)
    }

    /// `full` : contrôle aussi toutes les courses GTFS (voir `Engine::open_verified`).
    /// Contrôle de SQLite sur toutes les pages de la base.
    pub(crate) fn quick_check(&self) -> Result<()> {
        let found: String = self
            .db
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .query_row("PRAGMA quick_check(1)", [], |r| r.get(0))?;
        if found == "ok" {
            Ok(())
        } else {
            Err(crate::Error::Invalid(format!(
                "base réseau abîmée : {found}"
            )))
        }
    }

    pub(crate) fn open_with(path: &Path, full: bool) -> Result<Network> {
        let db = Connection::open_with_flags(
            path,
            OpenFlags::SQLITE_OPEN_READ_ONLY | OpenFlags::SQLITE_OPEN_NO_MUTEX,
        )?;
        // Colonnes ajoutées par le format 3 (paquets régionaux).
        let extra = if has_column(&db, "lines", "network")? {
            "network, reservation"
        } else {
            "'', 0"
        };
        let lines = db
            .prepare(&format!(
                "SELECT line_idx, line_id, short_name, long_name, mode, color, text_color, replacement, {extra}
                 FROM lines ORDER BY line_idx",
            ))?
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
                    network: r.get(8)?,
                    reservation: r.get(9)?,
                })
            })?
            .collect::<rusqlite::Result<Vec<_>>>()?;
        // Commune, ajoutée le 24/12/2026 sans changer de format : une app plus ancienne l'ignore.
        let city = if has_column(&db, "stations", "city")? {
            "city"
        } else {
            "''"
        };
        let mut stations = db
            .prepare(&format!(
                "SELECT station_idx, name, lat, lon, navigo, {city} FROM stations ORDER BY station_idx",
            ))?
            .query_map([], |r| {
                Ok(Station {
                    idx: r.get(0)?,
                    name: r.get(1)?,
                    lat: r.get(2)?,
                    lon: r.get(3)?,
                    navigo: r.get(4)?,
                    city: r.get(5)?,
                    lines: Vec::new(),
                })
            })?
            .collect::<rusqlite::Result<Vec<_>>>()?;
        // Index denses (C07) : chaque ligne et chaque gare à sa place dans le vecteur.
        if lines.iter().enumerate().any(|(i, l)| l.idx as usize != i) {
            return Err(invalid("line_idx non contigus"));
        }
        if stations
            .iter()
            .enumerate()
            .any(|(i, s)| s.idx as usize != i)
        {
            return Err(invalid("station_idx non contigus"));
        }
        if stations.iter().any(|s| !crate::valid_point(s.lat, s.lon)) {
            return Err(invalid("coordonnées de gare"));
        }
        {
            let mut st = db.prepare(
                "SELECT station_idx, line_idx FROM station_lines ORDER BY station_idx, line_idx",
            )?;
            let mut rows = st.query([])?;
            while let Some(r) = rows.next()? {
                let (s, l): (u32, u32) = (r.get(0)?, r.get(1)?);
                if l as usize >= lines.len() {
                    return Err(invalid("station_lines : ligne inconnue"));
                }
                match stations.get_mut(s as usize) {
                    Some(station) => station.lines.push(l),
                    None => return Err(invalid("station_lines : gare inconnue")),
                }
            }
        }
        let mut grid: HashMap<(i32, i32), Vec<u32>> = HashMap::new();
        for s in &stations {
            grid.entry(cell(s.lat, s.lon)).or_default().push(s.idx);
        }
        // Facteurs CO₂ du paquet ; un paquet plus ancien n'a pas la table.
        let rows: Vec<(String, f64)> = if has_table(&db, "co2_factors")? {
            db.prepare("SELECT key, g_per_km FROM co2_factors")?
                .query_map([], |r| Ok((r.get(0)?, r.get(1)?)))?
                .collect::<rusqlite::Result<Vec<_>>>()?
        } else {
            Vec::new()
        };
        let co2 = crate::co2::Co2Factors::default().with(&rows);
        let sea_lines = if has_table(&db, "sea_lines")? {
            db.prepare("SELECT line_idx FROM sea_lines")?
                .query_map([], |r| r.get(0))?
                .collect::<rusqlite::Result<_>>()?
        } else {
            HashSet::new()
        };
        let search_names = stations.iter().map(|s| words(&s.name)).collect();
        let mut cities: Vec<Vec<String>> = Vec::new();
        let mut known: HashMap<&str, u32> = HashMap::new();
        let station_city = stations
            .iter()
            .map(|s| {
                *known.entry(s.city.as_str()).or_insert_with(|| {
                    cities.push(words(&s.city));
                    cities.len() as u32 - 1
                })
            })
            .collect();
        // Zones d'arrêt ; un paquet plus ancien n'a que la zone principale.
        let mut pairs: Vec<(String, u32)> = if has_table(&db, "station_areas")? {
            db.prepare("SELECT stop_id, station_idx FROM station_areas")?
                .query_map([], |r| Ok((r.get(0)?, r.get(1)?)))?
                .collect::<rusqlite::Result<Vec<_>>>()?
        } else {
            Vec::new()
        };
        if pairs.is_empty() {
            pairs = db
                .prepare("SELECT stop_id, station_idx FROM stations")?
                .query_map([], |r| Ok((r.get(0)?, r.get(1)?)))?
                .collect::<rusqlite::Result<Vec<_>>>()?;
        }
        let mut areas = vec![Vec::new(); stations.len()];
        let mut foreign_areas = HashMap::new();
        // Numéro de zone -> gare ; `None` si deux gares le revendiquent (ambigu :
        // pas de rapprochement plutôt qu'une fusion arbitraire).
        let mut claims: HashMap<String, Option<u32>> = HashMap::new();
        for (id, s) in pairs {
            let Some(a) = areas.get_mut(s as usize) else {
                return Err(invalid("station_areas : gare inconnue"));
            };
            // Seulement les zones IDFM : « tao:…:00001046 » n'a rien à voir avec
            // « IDFM:1046 », et ne doit pas la rendre ambiguë.
            if let Some(num) = area_number(&id).filter(|_| !is_foreign(&id)) {
                let e = claims.entry(num.to_string()).or_insert(Some(s));
                if *e != Some(s) {
                    *e = None;
                }
            }
            if is_foreign(&id) {
                foreign_areas.insert(id.clone(), s);
            }
            a.push(id);
        }
        let area_station: HashMap<String, u32> = claims
            .into_iter()
            .filter_map(|(k, v)| v.map(|s| (k, s)))
            .collect();
        // Affluence et quais ; un paquet plus ancien n'a pas ces tables.
        let mut crowd: HashMap<(u32, u8), [u8; 24]> = HashMap::new();
        if has_table(&db, "crowd")? {
            let rows = db
                .prepare("SELECT station_idx, day_type, levels FROM crowd")?
                .query_map([], |r| {
                    Ok((
                        r.get::<_, u32>(0)?,
                        r.get::<_, u8>(1)?,
                        r.get::<_, String>(2)?,
                    ))
                })?
                .collect::<rusqlite::Result<Vec<_>>>()?;
            for (s, t, text) in rows {
                // Exactement 24 chiffres de 0 à 4 (C07), pour une gare et un type de jour connus.
                if text.len() != 24 || !text.bytes().all(|b| (b'0'..=b'4').contains(&b)) {
                    return Err(invalid("crowd : niveaux"));
                }
                if s as usize >= stations.len() || t > 2 {
                    return Err(invalid("crowd : gare ou type de jour"));
                }
                let mut l = [0u8; 24];
                for (h, b) in text.bytes().enumerate() {
                    l[h] = b - b'0';
                }
                crowd.insert((s, t), l);
            }
        }
        let mut quays: HashMap<(u32, u32), (f64, f64)> = HashMap::new();
        if has_table(&db, "quays")? {
            let rows = db
                .prepare("SELECT station_idx, line_idx, lat, lon FROM quays")?
                .query_map([], |r| {
                    Ok((
                        (r.get::<_, u32>(0)?, r.get::<_, u32>(1)?),
                        (r.get(2)?, r.get(3)?),
                    ))
                })?
                .collect::<rusqlite::Result<Vec<((u32, u32), (f64, f64))>>>()?;
            for ((s, l), (lat, lon)) in rows {
                if s as usize >= stations.len()
                    || l as usize >= lines.len()
                    || !crate::valid_point(lat, lon)
                {
                    return Err(invalid("quays"));
                }
                quays.insert((s, l), (lat, lon));
            }
        }
        let mut step_free: HashMap<(u32, u32), bool> = HashMap::new();
        if has_table(&db, "step_free")? {
            let mut st = db.prepare("SELECT station_idx, line_idx, ok FROM step_free")?;
            let mut rows = st.query([])?;
            while let Some(r) = rows.next()? {
                let (s, l): (u32, u32) = (r.get(0)?, r.get(1)?);
                if s as usize >= stations.len() || l as usize >= lines.len() {
                    return Err(invalid("step_free"));
                }
                step_free.insert((s, l), r.get(2)?);
            }
        }
        // Courses GTFS d'origine (C16) : lues à la demande, contrôlées à la première ouverture.
        let trip_ids = has_table(&db, "trip_ids")?;
        let exits = has_table(&db, "station_exits")? && has_table(&db, "exit_lines")?;
        if trip_ids && full {
            let bad: i64 = db.query_row(
                "SELECT COUNT(*) FROM trip_ids WHERE typeof(trip) != 'integer' OR trip < 0 \
                 OR typeof(days) != 'integer' OR days <= 0 OR days > 4294967295 \
                 OR typeof(trip_id) != 'text' OR trip_id = ''",
                [],
                |r| r.get(0),
            )?;
            if bad > 0 {
                return Err(invalid("trip_ids"));
            }
        }
        Ok(Network {
            trip_ids,
            exits,
            step_free,
            crowd,
            quays,
            db: Mutex::new(db),
            lines,
            stations,
            grid,
            co2,
            sea_lines,
            search_names,
            cities,
            station_city,
            areas,
            area_station,
            foreign_areas,
        })
    }

    /// Niveaux d'affluence estimée d'une gare pour un type de jour
    /// (0 semaine, 1 samedi, 2 dimanche et fêtes), heure par heure.
    pub fn crowd(&self, station: u32, day_type: u8) -> Option<&[u8; 24]> {
        self.crowd.get(&(station, day_type))
    }

    /// Les horaires disent-ils, au moins quelque part, où il y a des escaliers ?
    pub fn knows_steps(&self) -> bool {
        !self.step_free.is_empty()
    }

    /// Peut-on prendre `line` à `station` sans escalier, d'après son réseau ? Un métro, un train
    /// ou un bateau dont l'accès est inconnu ne compte pas. Un bus se prend sur le trottoir, et
    /// un tram au niveau de la rue, sauf si son réseau dit le contraire.
    pub fn without_steps(&self, station: u32, line: u32) -> bool {
        let known = || self.step_free.get(&(station, line)).copied();
        match self.line(line).and_then(|l| Mode::from_u32(l.mode)) {
            Some(Mode::Bus | Mode::Autocar) => true,
            Some(Mode::Tram | Mode::Cable) => known() != Some(false),
            _ => known() == Some(true),
        }
    }

    /// Position moyenne des quais d'une ligne dans une gare.
    pub fn quay(&self, station: u32, line: u32) -> Option<(f64, f64)> {
        self.quays.get(&(station, line)).copied()
    }

    /// Sortie à prendre en descendant de `line` à `station` pour aller à pied vers `to` : celle
    /// qui donne le chemin le plus court, couloirs compris. `None` s'il n'y a pas de choix à
    /// faire, ou si la meilleure n'a ni numéro ni nom.
    pub fn exit_towards(&self, station: u32, line: u32, to: (f64, f64)) -> Option<Exit> {
        if !self.exits {
            return None;
        }
        let rows: Vec<(u32, f64, Exit)> = {
            let db = self.db.lock().unwrap_or_else(|e| e.into_inner());
            let mut st = db
                .prepare_cached(
                    "SELECT l.line_idx, l.metres, e.code, e.name, e.lat, e.lon FROM station_exits e \
                     JOIN exit_lines l USING (station_idx, exit) WHERE station_idx = ?1 ORDER BY exit",
                )
                .ok()?;
            let rows = st.query_map([station], |r| {
                Ok((
                    r.get(0)?,
                    r.get(1)?,
                    Exit {
                        code: r.get(2)?,
                        name: r.get(3)?,
                        lat: r.get(4)?,
                        lon: r.get(5)?,
                    },
                ))
            });
            // Un conseil illisible n'empêche pas le trajet.
            rows.ok()?.collect::<rusqlite::Result<_>>().ok()?
        };
        let known = |l: u32| rows.iter().any(|r| r.0 == l);
        let line = if known(line) {
            line
        } else {
            self.same_tracks(station, line, known)?
        };
        let choices: Vec<_> = (rows.iter())
            .filter(|(l, _, e)| *l == line && crate::valid_point(e.lat, e.lon))
            .collect();
        if choices.len() < 2 {
            return None;
        }
        let walk = |(_, inside, e): &(u32, f64, Exit)| {
            inside + WALK_DETOUR * distance_m((e.lat, e.lon), to)
        };
        choices
            .into_iter()
            .min_by(|a, b| walk(a).total_cmp(&walk(b)))
            .map(|(_, _, e)| e.clone())
            .filter(|e| !e.code.is_empty() || !e.name.is_empty())
    }

    /// Ligne de train aux sorties connues dont les quais sont les plus proches de ceux de `line`.
    fn same_tracks(&self, station: u32, line: u32, known: impl Fn(u32) -> bool) -> Option<u32> {
        let train = |l: u32| {
            [
                Mode::Rer,
                Mode::Transilien,
                Mode::Ter,
                Mode::Intercites,
                Mode::Tgv,
            ]
            .iter()
            .any(|&m| self.lines[l as usize].mode == m as u32)
        };
        let here = self.quay(station, line).filter(|_| train(line))?;
        self.station(station)?
            .lines
            .iter()
            .filter(|&&l| train(l) && known(l))
            .filter_map(|&l| Some((l, distance_m(here, self.quay(station, l)?))))
            .filter(|&(_, d)| d <= SAME_TRACKS_M)
            .min_by(|a, b| a.1.total_cmp(&b.1))
            .map(|(l, _)| l)
    }

    /// Zones d'arrêt IDFM d'une gare (« IDFM:71264 »).
    pub fn station_areas(&self, idx: u32) -> &[String] {
        self.areas
            .get(idx as usize)
            .map(Vec::as_slice)
            .unwrap_or(&[])
    }

    /// Tous les identifiants d'arrêt d'une gare que le temps réel des régions peut citer :
    /// ses zones, et ses quais si le paquet les garde (V2.1).
    pub fn live_stops(&self, idx: u32) -> Vec<String> {
        let mut out = self.station_areas(idx).to_vec();
        let db = self.db.lock().unwrap_or_else(|e| e.into_inner());
        // Un paquet plus ancien n'a pas la table : les zones suffisent alors aux réseaux sans quais.
        if let Ok(mut st) =
            db.prepare_cached("SELECT stop_id FROM stop_points WHERE station_idx = ?1")
            && let Ok(rows) = st.query_map([idx], |r| r.get::<_, String>(0))
        {
            out.extend(rows.flatten());
        }
        out
    }

    /// Gare qui regroupe une zone d'arrêt IDFM. Accepte « IDFM:71264 »,
    /// « stop_area:IDFM:71264 » ou « STIF:StopArea:SP:71264: ».
    pub fn station_for_area(&self, id: &str) -> Option<u32> {
        if is_foreign(id) {
            return self.foreign_areas.get(id).copied();
        }
        self.area_station.get(area_number(id)?).copied()
    }

    /// Facteurs d'émission (g CO₂e par voyageur-km).
    /// g de CO₂e par voyageur et par km sur cette ligne.
    pub fn line_g_per_km(&self, line: &Line) -> f64 {
        if self.sea_lines.contains(&line.idx) {
            return self.co2.ferry;
        }
        Mode::from_u32(line.mode).map_or(0.0, |m| self.co2.for_mode(m))
    }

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
    /// La ville compte comme le nom : « lille république » trouve « République » à Lille.
    /// Classement : gare ferrée du nom exact, puis arrêts de la ville par laquelle commence
    /// la saisie, puis arrêt de bus du nom exact ; ensuite le nom avant la ville, les gares
    /// du forfait Navigo, le nom qui commence par la saisie et les gares les plus desservies.
    pub fn search(&self, query: &str, limit: u32) -> Result<Vec<Station>> {
        let q = Query::new(query);
        if q.is_empty() {
            return Ok(Vec::new());
        }
        let named: Vec<bool> = self.cities.iter().map(|c| q.starts_with_city(c)).collect();
        let positions = (self.stations.iter().zip(&self.station_city))
            .map(|(s, &c)| (c as usize, (s.lat, s.lon)));
        let around = NamedCities::new(&q, self.cities.iter().map(Vec::as_slice), positions);
        let mut hits: Vec<(u32, SearchRank)> = Vec::new();
        for (i, name) in self.search_names.iter().enumerate() {
            let c = self.station_city[i] as usize;
            let name_words = name.iter().map(String::as_str);
            let city = self.cities[c].iter().map(String::as_str);
            let st = &self.stations[i];
            let own = q.missing_filler(name_words.clone().chain(city.clone()));
            let beside = || around.beside(&q, name_words.clone(), city, (st.lat, st.lon));
            let Some(missing_filler) = own.or_else(beside) else {
                continue;
            };
            let flat = name.join(" ");
            // À nom égal, une gare ferrée passe avant un arrêt de bus : « Chartres » est la
            // gare, pas l'arrêt francilien du même nom.
            let rail = st
                .lines
                .iter()
                .any(|&l| !is_road(self.lines[l as usize].mode));
            hits.push((
                i as u32,
                (
                    match (flat == q.joined, rail, named[c]) {
                        // Près de la ville demandée, mais dans une autre commune.
                        _ if own.is_none() => 5,
                        (true, true, _) => 0,
                        (_, true, true) | (true, false, true) => 1,
                        (_, false, true) => 2,
                        (true, false, false) => 3,
                        _ => 4,
                    },
                    missing_filler,
                    // Ville déjà reconnue : ses arrêts se valent, au plus desservi.
                    if named[c] { 0 } else { q.absent(name_words) },
                    !st.navigo,
                    !flat.starts_with(&q.joined),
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

    /// Gares dans un rayon donné, de la plus proche à la plus lointaine. Le
    /// nombre de cases parcourues en longitude tient compte de la latitude (une
    /// case de 0,005° fait ~370 m d'est en ouest à Paris, pas 555 m) (C01).
    /// Coordonnées ou rayon invalides : aucune gare ; rayon borné à 50 km.
    pub fn nearby(&self, lat: f64, lon: f64, radius_m: f64, limit: usize) -> Vec<(u32, f64)> {
        if !crate::valid_point(lat, lon)
            || !radius_m.is_finite()
            || radius_m < 0.0
            || lat.abs() > 85.0
        {
            return Vec::new();
        }
        let radius_m = radius_m.min(crate::engine::MAX_WALK_M);
        const M_PER_DEG: f64 = 111_000.0;
        let reach_lat = (radius_m / M_PER_DEG / CELL_DEG).ceil() as i32 + 1;
        let reach_lon =
            (radius_m / (M_PER_DEG * lat.to_radians().cos()) / CELL_DEG).ceil() as i32 + 1;
        let (cy, cx) = cell(lat, lon);
        let mut out = Vec::new();
        for dy in -reach_lat..=reach_lat {
            for dx in -reach_lon..=reach_lon {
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

    /// Plus grand rang de course cité par `trip_ids` (vérifié par le moteur).
    pub(crate) fn max_trip(&self) -> Result<Option<u32>> {
        if !self.trip_ids {
            return Ok(None);
        }
        let db = self.db.lock().unwrap_or_else(|e| e.into_inner());
        let m: Option<i64> = db.query_row("SELECT MAX(trip) FROM trip_ids", [], |r| r.get(0))?;
        Ok(m.map(|v| u32::try_from(v).unwrap_or(u32::MAX)))
    }

    /// `trip_id` GTFS de la course `trip` (rang global dans le paquet horaires)
    /// le jour de service `day` (0 = premier jour du paquet), si le paquet le
    /// garde (C16). Plusieurs courses GTFS identiques le même jour : aucune
    /// (pas de choix arbitraire).
    pub fn trip_id(&self, trip: u32, day: u32) -> Option<String> {
        if !self.trip_ids || day >= 32 {
            return None;
        }
        let db = self.db.lock().unwrap_or_else(|e| e.into_inner());
        let mut st = db
            .prepare_cached(
                "SELECT trip_id FROM trip_ids WHERE trip = ?1 AND (days >> ?2) & 1 = 1 LIMIT 2",
            )
            .ok()?;
        let ids: Vec<String> = st
            .query_map(rusqlite::params![trip, day], |r| r.get(0))
            .ok()?
            .collect::<rusqlite::Result<_>>()
            .ok()?;
        match ids.as_slice() {
            [one] => Some(one.clone()),
            _ => None,
        }
    }

    /// Courses du paquet et jours (0 = premier jour) dont toutes les courses GTFS d'origine
    /// répondent à `test` (identifiant, rang global, jour).
    pub(crate) fn trips_all(
        &self,
        test: impl Fn(&str, u32, u32) -> bool,
    ) -> Result<Vec<(u32, u32)>> {
        if !self.trip_ids {
            return Ok(Vec::new());
        }
        let db = self.db.lock().unwrap_or_else(|e| e.into_inner());
        let mut st = db.prepare_cached("SELECT trip, days, trip_id FROM trip_ids ORDER BY trip")?;
        let mut rows = st.query([])?;
        let mut out = Vec::new();
        // Course en cours de lecture : jours où une course GTFS y répond, et où une autre non.
        let (mut trip, mut yes, mut no) = (0u32, 0u32, 0u32);
        let mut close = |trip: u32, days: u32| {
            out.extend((0..32).filter(|d| days >> d & 1 == 1).map(|d| (trip, d)));
        };
        while let Some(r) = rows.next()? {
            let t: u32 = r.get(0)?;
            let days = r.get::<_, i64>(1)? as u32;
            let id = r.get_ref(2)?.as_str().map_err(rusqlite::Error::from)?;
            if t != trip {
                close(trip, yes & !no);
                (trip, yes, no) = (t, 0, 0);
            }
            let hit = (0..32)
                .filter(|&d| days >> d & 1 == 1 && test(id, t, d))
                .fold(0, |m, d| m | 1 << d);
            yes |= hit;
            no |= days & !hit;
        }
        close(trip, yes & !no);
        Ok(out)
    }

    pub fn meta(&self, key: &str) -> Option<String> {
        let db = self.db.lock().unwrap_or_else(|e| e.into_inner());
        db.query_row("SELECT value FROM meta WHERE key = ?1", [key], |r| r.get(0))
            .ok()
    }
}
