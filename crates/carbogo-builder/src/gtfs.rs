//! Lecture d'un jeu GTFS (archive zip ou dossier décompressé).
//!
//! Seules les colonnes utiles sont gardées, et les identifiants texte sont
//! remplacés par des indices denses dès la lecture pour tenir les ~11 millions
//! d'horaires du GTFS IDFM en mémoire raisonnable.

use crate::classify::SourceKind;
use anyhow::{Context, Result, bail};
use chrono::NaiveDate;
use std::collections::HashMap;
use std::fs::File;
use std::io::{BufReader, Read};
use std::path::{Path, PathBuf};

pub enum Source {
    Dir(PathBuf),
    Zip(zip::ZipArchive<BufReader<File>>),
}

impl Source {
    pub fn open(path: &Path) -> Result<Self> {
        if path.is_dir() {
            Ok(Source::Dir(path.to_path_buf()))
        } else {
            let f = File::open(path).with_context(|| format!("ouverture de {}", path.display()))?;
            Ok(Source::Zip(zip::ZipArchive::new(BufReader::new(f))?))
        }
    }

    /// Ouvre un fichier du jeu, ou `None` s'il est absent (fichiers optionnels).
    fn reader(&mut self, name: &str) -> Result<Option<Box<dyn Read + '_>>> {
        match self {
            Source::Dir(dir) => {
                let p = dir.join(name);
                if !p.exists() {
                    return Ok(None);
                }
                Ok(Some(Box::new(BufReader::new(File::open(p)?))))
            }
            Source::Zip(z) => {
                // Certains jeux rangent les fichiers dans un sous-dossier.
                let idx = (0..z.len()).find(|&i| {
                    z.name_for_index(i)
                        .and_then(|n| n.ok())
                        .is_some_and(|n| n == name || n.ends_with(&format!("/{name}")))
                });
                match idx {
                    None => Ok(None),
                    Some(i) => Ok(Some(Box::new(z.by_index(i)?))),
                }
            }
        }
    }

    fn csv(&mut self, name: &str) -> Result<Option<Table<'_>>> {
        let Some(r) = self.reader(name)? else {
            return Ok(None);
        };
        let mut rdr = csv::ReaderBuilder::new()
            .flexible(true)
            .trim(csv::Trim::All)
            .from_reader(r);
        let headers = rdr.byte_headers()?.clone();
        let cols = headers
            .iter()
            .enumerate()
            // Retire un éventuel BOM UTF-8 en tête de fichier.
            .map(|(i, h)| {
                (
                    String::from_utf8_lossy(h)
                        .trim_start_matches('\u{feff}')
                        .to_string(),
                    i,
                )
            })
            .collect();
        Ok(Some(Table {
            name: name.to_string(),
            rdr,
            cols,
        }))
    }

    fn required(&mut self, name: &str) -> Result<Table<'_>> {
        self.csv(name)?
            .with_context(|| format!("fichier GTFS obligatoire absent : {name}"))
    }
}

struct Table<'a> {
    name: String,
    rdr: csv::Reader<Box<dyn Read + 'a>>,
    cols: HashMap<String, usize>,
}

impl Table<'_> {
    fn col(&self, c: &str) -> Result<usize> {
        self.cols
            .get(c)
            .copied()
            .with_context(|| format!("colonne {c} absente de {}", self.name))
    }
    fn opt(&self, c: &str) -> Option<usize> {
        self.cols.get(c).copied()
    }
    fn for_each(mut self, mut f: impl FnMut(&Row) -> Result<()>) -> Result<()> {
        let mut rec = csv::ByteRecord::new();
        let name = self.name.clone();
        while self
            .rdr
            .read_byte_record(&mut rec)
            .with_context(|| format!("lecture de {name}"))?
        {
            f(&Row(&rec)).with_context(|| {
                format!("{name}, ligne {}", rec.position().map_or(0, |p| p.line()))
            })?;
        }
        Ok(())
    }
}

struct Row<'a>(&'a csv::ByteRecord);

impl Row<'_> {
    fn s(&self, i: usize) -> &str {
        self.0
            .get(i)
            .and_then(|b| std::str::from_utf8(b).ok())
            .unwrap_or("")
            .trim()
    }
    fn os(&self, i: Option<usize>) -> &str {
        i.map_or("", |i| self.s(i))
    }
}

#[derive(Debug, Clone)]
pub struct Agency {
    pub name: String,
}

#[derive(Debug, Clone, Default)]
pub struct Route {
    pub id: String,
    pub agency_id: String,
    pub short_name: String,
    pub long_name: String,
    pub route_type: u32,
    pub color: u32,
    pub text_color: u32,
    pub sort_order: Option<u32>,
    /// Règles de classement du flux d'où vient la ligne.
    pub source: SourceKind,
    /// Nom du réseau affiché (« Rémi », « Filibus ») ; vide pour l'Île-de-France.
    pub network: String,
    /// Réservation obligatoire.
    pub reservation: bool,
    /// Bateau en mer (voir `Feed::sea`).
    pub sea: bool,
}

#[derive(Debug, Clone)]
pub struct Stop {
    pub id: String,
    pub name: String,
    /// Coordonnées ; `NaN` si absentes, illisibles ou hors bornes (voir `has_coords`),
    /// complétées par celles de la zone d'arrêt parente quand elle en a.
    pub lat: f64,
    pub lon: f64,
    pub parent: Option<String>,
    pub zone_id: String,
    /// De la rue au quai sans escalier (`wheelchair_boarding`) : oui, non, ou inconnu. Un
    /// quai qui n'en dit rien reprend ce que dit sa gare.
    pub step_free: Option<bool>,
}

impl Stop {
    pub fn has_coords(&self) -> bool {
        valid_coords(self.lat, self.lon)
    }
}

/// Coordonnées finies, dans les bornes du globe, et pas le point (0, 0) que
/// produisent les champs vides de certains exports.
pub fn valid_coords(lat: f64, lon: f64) -> bool {
    lat.is_finite()
        && lon.is_finite()
        && (-90.0..=90.0).contains(&lat)
        && (-180.0..=180.0).contains(&lon)
        && !(lat == 0.0 && lon == 0.0)
}

/// Accès d'une gare vers la rue (`location_type` 2), relié à des quais par pathways.txt.
#[derive(Debug, Clone)]
pub struct Entrance {
    /// Arrêt correspondant dans `Gtfs::stops`.
    pub stop: u32,
    /// Numéro affiché dans la gare (« 4 ») ; vide si le GTFS n'en donne pas.
    pub code: String,
    /// Quais d'où l'on peut sortir par ici, et longueur du chemin (m) si elle est connue.
    pub from_quays: Vec<(u32, Option<f64>)>,
}

#[derive(Debug, Clone)]
pub struct Trip {
    /// `trip_id` du GTFS, gardé pour le temps réel (C16).
    pub id: String,
    pub route: u32,
    pub service: u32,
    pub shape: Option<u32>,
    /// Numéro de train (« 860512 »), commun aux flux IDFM et SNCF : il sert à
    /// reconnaître un même TER dans deux paquets.
    pub number: Option<String>,
}

/// Un passage d'une course à un arrêt. Heures en secondes depuis minuit
/// (`None` si absente du GTFS, à interpoler).
#[derive(Debug, Clone, Copy)]
pub struct StopTime {
    pub trip: u32,
    pub seq: u32,
    pub stop: u32,
    pub arr: Option<u32>,
    pub dep: Option<u32>,
    /// `pickup_type` et `drop_off_type` GTFS (0 régulier, 1 interdit, 2 et 3 sur réservation).
    pub pickup: u8,
    pub drop_off: u8,
    /// `shape_dist_traveled`, s'il est renseigné (interpolation des heures manquantes).
    pub dist: Option<f64>,
}

#[derive(Debug, Clone, Copy)]
pub struct GtfsTransfer {
    pub from: u32,
    pub to: u32,
    pub seconds: Option<u32>,
    /// `transfer_type` 3 : correspondance impossible de `from` vers `to` (sens unique).
    pub forbidden: bool,
}

/// Anomalies relevées à la lecture, reprises dans `rapport.md`.
#[derive(Debug, Default, Clone)]
pub struct Diagnostics {
    /// Arrêts aux coordonnées absentes ou invalides (sans parent pour les compléter).
    pub stops_bad_coords: Vec<String>,
    /// Arrêts complétés par les coordonnées de leur zone d'arrêt parente.
    pub stops_coords_from_parent: usize,
    /// Zones sans coordonnées, placées au milieu de leurs arrêts.
    pub stops_coords_from_children: usize,
    /// Horaires illisibles (« 8:65 », « 25:00:00:00 »…) : la course est écartée.
    pub bad_times: Vec<String>,
    /// stop_sequence en double dans une course : la course est écartée.
    pub duplicate_sequences: usize,
    /// Lignes de stop_times.txt dont la course est inconnue.
    pub stop_times_unknown_trip: usize,
    /// Passages à un arrêt absent de stops.txt (réseaux régionaux) : course écartée.
    pub stop_times_unknown_stop: usize,
    /// Circuits scolaires retirés du paquet.
    pub school_routes: Vec<String>,
    /// Services utilisés par des courses mais absents de calendar.txt et calendar_dates.txt.
    pub services_without_calendar: Vec<String>,
    /// Courses décrites par frequencies.txt : écartées (pas de départs inventés).
    pub frequency_trips: usize,
    /// Règles de transfers.txt propres à une ligne ou une course (non appliquées).
    pub transfers_route_or_trip_specific: usize,
    /// Règles de transfers.txt vers des arrêts inconnus.
    pub transfers_unknown_stop: usize,
}

/// Calendrier d'un service : jours de la semaine et dates d'exception.
#[derive(Debug, Clone, Default)]
pub struct Service {
    pub weekdays: [bool; 7],
    pub start: Option<NaiveDate>,
    pub end: Option<NaiveDate>,
    pub added: Vec<NaiveDate>,
    pub removed: Vec<NaiveDate>,
}

impl Service {
    pub fn runs_on(&self, d: NaiveDate) -> bool {
        use chrono::Datelike;
        if self.removed.contains(&d) {
            return false;
        }
        if self.added.contains(&d) {
            return true;
        }
        match (self.start, self.end) {
            (Some(s), Some(e)) => {
                d >= s && d <= e && self.weekdays[d.weekday().num_days_from_monday() as usize]
            }
            _ => false,
        }
    }
}

#[derive(Debug, Default)]
pub struct Gtfs {
    pub agencies: HashMap<String, Agency>,
    pub routes: Vec<Route>,
    pub stops: Vec<Stop>,
    /// Accès des gares, quand le GTFS les décrit (Île-de-France).
    pub entrances: Vec<Entrance>,
    pub trips: Vec<Trip>,
    pub services: Vec<Service>,
    pub stop_times: Vec<StopTime>,
    pub transfers: Vec<GtfsTransfer>,
    /// Tracés `shapes.txt` (lat, lon) triés, s'ils existent.
    pub shapes: Vec<Vec<(f64, f64)>>,
    pub has_frequencies: bool,
    /// Heures données en temps universel (Trenitalia, FlixBus) : voir [`Gtfs::utc_to_paris`].
    pub utc: bool,
    /// Courses de frequencies.txt (horaires-types, sans départs exacts).
    pub frequency_trip: Vec<bool>,
    /// Courses écartées à la lecture (horaire illisible, stop_sequence en double).
    pub invalid_trip: Vec<bool>,
    /// Courses hors du périmètre du paquet (voir `zones::exclude_outside`).
    pub outside_trip: Vec<bool>,
    /// Courses d'un réseau dont les horaires sont finis, gardées sans jour de service pour
    /// que ses arrêts et ses lignes restent connus (voir [`Gtfs::keep_ended`]).
    pub ended_trip: Vec<bool>,
    pub diagnostics: Diagnostics,
}

/// La métropole et ses abords, puis l'outre-mer : sud, nord, ouest, est.
const SERVED: [(f64, f64, f64, f64); 6] = [
    (41.0, 52.0, -6.0, 10.0),
    // Guadeloupe et Martinique.
    (14.3, 16.6, -61.9, -60.7),
    (2.0, 6.0, -54.7, -51.5),
    // La Réunion, Mayotte.
    (-21.5, -20.8, 55.1, 55.9),
    (-13.1, -12.5, 44.9, 45.4),
    // Nouvelle-Calédonie.
    (-22.8, -19.5, 163.5, 168.2),
];

/// Position d'un arrêt d'un réseau régional. Certains producteurs inversent latitude et
/// longitude (Berck), ou placent un arrêt au Sahara (Toul) : on rétablit ou on écarte.
fn regional_coords(lat: f64, lon: f64) -> (f64, f64) {
    let near = |la: f64, lo: f64| {
        SERVED
            .iter()
            .any(|&(s, n, w, e)| (s..=n).contains(&la) && (w..=e).contains(&lo))
    };
    if near(lat, lon) {
        (lat, lon)
    } else if near(lon, lat) {
        (lon, lat)
    } else {
        (f64::NAN, f64::NAN)
    }
}

/// Heure GTFS « HH:MM:SS » (heures au-delà de 24 permises) en secondes depuis
/// minuit. `Ok(None)` : champ vide (heure à interpoler) ; `Err` : champ illisible.
pub fn parse_time(s: &str) -> std::result::Result<Option<u32>, String> {
    let s = s.trim();
    if s.is_empty() {
        return Ok(None);
    }
    let bad = || format!("heure illisible : « {s} »");
    let parts: Vec<&str> = s.split(':').collect();
    if parts.len() != 3
        || parts
            .iter()
            .any(|p| p.is_empty() || !p.bytes().all(|b| b.is_ascii_digit()))
    {
        return Err(bad());
    }
    let n = |x: &str| x.parse::<u32>().map_err(|_| bad());
    let (h, m, sec) = (n(parts[0])?, n(parts[1])?, n(parts[2])?);
    if m >= 60 || sec >= 60 || parts[1].len() != 2 || parts[2].len() != 2 {
        return Err(bad());
    }
    h.checked_mul(3600)
        .and_then(|v| v.checked_add(m * 60 + sec))
        .map(Some)
        .ok_or_else(bad)
}

fn parse_color(s: &str, default: u32) -> u32 {
    u32::from_str_radix(s.trim_start_matches('#'), 16).unwrap_or(default)
}

fn parse_date(s: &str) -> Option<NaiveDate> {
    NaiveDate::parse_from_str(s, "%Y%m%d").ok()
}

/// Écart de Paris avec le temps universel, en heures, `seconds` après minuit UTC : 2 du
/// dernier dimanche de mars à 1 h UTC au dernier dimanche d'octobre à 1 h UTC, sinon 1.
fn paris_offset(day: NaiveDate, seconds: u32) -> u32 {
    use chrono::Datelike;
    let last_sunday = |month: u32| {
        let end = NaiveDate::from_ymd_opt(day.year(), month, 31).expect("mois de 31 jours");
        end - chrono::Days::new(end.weekday().num_days_from_sunday() as u64)
    };
    let hour = |d: NaiveDate, s: u32| d.num_days_from_ce() as i64 * 86_400 + s as i64;
    let now = hour(day, seconds);
    let summer = hour(last_sunday(3), 3600)..hour(last_sunday(10), 3600);
    if summer.contains(&now) { 2 } else { 1 }
}

impl Gtfs {
    /// Lit le GTFS d'Île-de-France Mobilités.
    pub fn load(path: &Path) -> Result<Gtfs> {
        Self::load_as(path, SourceKind::Idfm)
    }

    /// Lit un GTFS avec les règles de classement de sa source.
    pub fn load_as(path: &Path, source: SourceKind) -> Result<Gtfs> {
        let mut src = Source::open(path)?;
        let mut g = Gtfs::default();

        if let Some(t) = src.csv("agency.txt")? {
            let id = t.opt("agency_id");
            let name = t.col("agency_name")?;
            let zone = t.opt("agency_timezone");
            t.for_each(|r| {
                g.utc |= matches!(r.os(zone), "UTC" | "Etc/UTC");
                g.agencies.insert(
                    r.os(id).to_string(),
                    Agency {
                        name: r.s(name).to_string(),
                    },
                );
                Ok(())
            })?;
        }

        let mut route_ids = HashMap::new();
        {
            let t = src.required("routes.txt")?;
            let (id, ag, sn, ln, ty) = (
                t.col("route_id")?,
                t.opt("agency_id"),
                t.opt("route_short_name"),
                t.opt("route_long_name"),
                t.col("route_type")?,
            );
            let (co, tc, so) = (
                t.opt("route_color"),
                t.opt("route_text_color"),
                t.opt("route_sort_order"),
            );
            t.for_each(|r| {
                let rid = r.s(id);
                if rid.is_empty() {
                    bail!("route_id vide");
                }
                let route = Route {
                    id: r.s(id).to_string(),
                    agency_id: r.os(ag).to_string(),
                    short_name: r.os(sn).to_string(),
                    long_name: r.os(ln).to_string(),
                    route_type: r.s(ty).parse().context("route_type")?,
                    color: parse_color(r.os(co), 0x777777),
                    text_color: parse_color(r.os(tc), 0xFFFFFF),
                    sort_order: r.os(so).parse().ok(),
                    source,
                    ..Default::default()
                };
                if let Some(&first) = route_ids.get(rid) {
                    // Un réseau de région peut décrire deux fois la même ligne (Vitobus, à
                    // Vitré) : on garde le numéro que lisent les voyageurs, pas l'identifiant.
                    let first: &mut Route = &mut g.routes[first as usize];
                    let same = (&first.agency_id, first.route_type)
                        == (&route.agency_id, route.route_type);
                    if source != SourceKind::Regional || !same {
                        bail!("route_id en double : {rid}");
                    }
                    if first.short_name == rid {
                        *first = route;
                    }
                    return Ok(());
                }
                route_ids.insert(rid.to_string(), g.routes.len() as u32);
                g.routes.push(route);
                Ok(())
            })?;
        }

        let mut stop_ids = HashMap::new();
        {
            let t = src.required("stops.txt")?;
            let (id, name, lat, lon) = (
                t.col("stop_id")?,
                t.col("stop_name")?,
                t.col("stop_lat")?,
                t.col("stop_lon")?,
            );
            let (par, zone) = (t.opt("parent_station"), t.opt("zone_id"));
            let (kind, code) = (t.opt("location_type"), t.opt("stop_code"));
            let wheelchair = t.opt("wheelchair_boarding");
            t.for_each(|r| {
                let sid = r.s(id);
                if sid.is_empty() {
                    bail!("stop_id vide");
                }
                if stop_ids
                    .insert(sid.to_string(), g.stops.len() as u32)
                    .is_some()
                {
                    bail!("stop_id en double : {sid}");
                }
                let parent = r.os(par);
                let (la, lo) = (
                    r.s(lat).parse::<f64>().unwrap_or(f64::NAN),
                    r.s(lon).parse::<f64>().unwrap_or(f64::NAN),
                );
                let (la, lo) = match source {
                    SourceKind::Regional => regional_coords(la, lo),
                    _ => (la, lo),
                };
                let ok = valid_coords(la, lo);
                if ok && !parent.is_empty() && r.os(kind) == "2" {
                    g.entrances.push(Entrance {
                        stop: g.stops.len() as u32,
                        code: r.os(code).to_string(),
                        from_quays: Vec::new(),
                    });
                }
                g.stops.push(Stop {
                    id: sid.to_string(),
                    name: r.s(name).to_string(),
                    lat: if ok { la } else { f64::NAN },
                    lon: if ok { lo } else { f64::NAN },
                    parent: (!parent.is_empty()).then(|| parent.to_string()),
                    zone_id: r.os(zone).to_string(),
                    step_free: match r.os(wheelchair) {
                        "1" => Some(true),
                        "2" => Some(false),
                        _ => None,
                    },
                });
                Ok(())
            })?;
            for i in 0..g.stops.len() {
                if g.stops[i].step_free.is_none() {
                    let parent = g.stops[i].parent.as_deref().and_then(|p| stop_ids.get(p));
                    g.stops[i].step_free = parent.and_then(|&p| g.stops[p as usize].step_free);
                }
            }
            // Coordonnées manquantes : celles de la zone d'arrêt parente, sinon diagnostic.
            for i in 0..g.stops.len() {
                if g.stops[i].has_coords() {
                    continue;
                }
                let from_parent = g.stops[i]
                    .parent
                    .as_deref()
                    .and_then(|p| stop_ids.get(p))
                    .map(|&p| (g.stops[p as usize].lat, g.stops[p as usize].lon))
                    .filter(|&(la, lo)| valid_coords(la, lo));
                match from_parent {
                    Some((la, lo)) => {
                        g.stops[i].lat = la;
                        g.stops[i].lon = lo;
                        g.diagnostics.stops_coords_from_parent += 1;
                    }
                    None => g.diagnostics.stops_bad_coords.push(g.stops[i].id.clone()),
                }
            }
            // À l'inverse, une zone sans position prend le milieu de ses arrêts : la gare
            // affichée porte les coordonnées de la zone.
            let mut middle: HashMap<usize, (f64, f64, f64)> = HashMap::new();
            for s in g.stops.iter().filter(|s| s.has_coords()) {
                let Some(&p) = s.parent.as_deref().and_then(|p| stop_ids.get(p)) else {
                    continue;
                };
                if !g.stops[p as usize].has_coords() {
                    let m = middle.entry(p as usize).or_default();
                    *m = (m.0 + s.lat, m.1 + s.lon, m.2 + 1.0);
                }
            }
            g.diagnostics.stops_coords_from_children += middle.len();
            for (p, (lat, lon, n)) in middle {
                g.stops[p].lat = lat / n;
                g.stops[p].lon = lon / n;
                let id = &g.stops[p].id;
                g.diagnostics.stops_bad_coords.retain(|s| s != id);
            }
        }

        if !g.entrances.is_empty()
            && let Some(t) = src.csv("pathways.txt")?
        {
            let by_stop: HashMap<u32, usize> = (g.entrances.iter().enumerate())
                .map(|(i, e)| (e.stop, i))
                .collect();
            let (from, to) = (t.col("from_stop_id")?, t.col("to_stop_id")?);
            let (both, length) = (t.opt("is_bidirectional"), t.opt("length"));
            t.for_each(|r| {
                let (Some(&a), Some(&b)) = (stop_ids.get(r.s(from)), stop_ids.get(r.s(to))) else {
                    return Ok(());
                };
                // Un accès à sens unique vers le quai est une entrée : on n'en sort pas.
                let (exit, quay) = match (by_stop.get(&a), by_stop.get(&b)) {
                    (None, Some(&e)) => (e, a),
                    (Some(&e), None) if r.os(both) == "1" => (e, b),
                    _ => return Ok(()),
                };
                let m = r.os(length).parse::<f64>().ok();
                g.entrances[exit]
                    .from_quays
                    .push((quay, m.filter(|m| m.is_finite() && *m >= 0.0)));
                Ok(())
            })?;
        }

        let mut service_ids: HashMap<String, u32> = HashMap::new();
        let mut service = |g: &mut Gtfs, sid: &str| -> u32 {
            *service_ids.entry(sid.to_string()).or_insert_with(|| {
                g.services.push(Service::default());
                g.services.len() as u32 - 1
            })
        };
        if let Some(t) = src.csv("calendar.txt")? {
            let id = t.col("service_id")?;
            let days: Vec<usize> = [
                "monday",
                "tuesday",
                "wednesday",
                "thursday",
                "friday",
                "saturday",
                "sunday",
            ]
            .iter()
            .map(|d| t.col(d))
            .collect::<Result<_>>()?;
            let (s, e) = (t.col("start_date")?, t.col("end_date")?);
            t.for_each(|r| {
                let i = service(&mut g, r.s(id)) as usize;
                let sv = &mut g.services[i];
                for (k, &c) in days.iter().enumerate() {
                    sv.weekdays[k] = r.s(c) == "1";
                }
                sv.start = Some(parse_date(r.s(s)).context("start_date illisible")?);
                sv.end = Some(parse_date(r.s(e)).context("end_date illisible")?);
                if sv.start > sv.end {
                    bail!("start_date après end_date");
                }
                Ok(())
            })?;
        }
        if let Some(t) = src.csv("calendar_dates.txt")? {
            let (id, d, ex) = (
                t.col("service_id")?,
                t.col("date")?,
                t.col("exception_type")?,
            );
            t.for_each(|r| {
                let i = service(&mut g, r.s(id)) as usize;
                let date = parse_date(r.s(d)).context("date")?;
                match r.s(ex) {
                    "1" => g.services[i].added.push(date),
                    "2" => g.services[i].removed.push(date),
                    _ => {}
                }
                Ok(())
            })?;
        }

        let mut shape_ids: HashMap<String, u32> = HashMap::new();
        if let Some(t) = src.csv("shapes.txt")? {
            let (id, lat, lon, seq) = (
                t.col("shape_id")?,
                t.col("shape_pt_lat")?,
                t.col("shape_pt_lon")?,
                t.col("shape_pt_sequence")?,
            );
            let mut pts: Vec<Vec<(u32, f64, f64)>> = Vec::new();
            t.for_each(|r| {
                let i = *shape_ids.entry(r.s(id).to_string()).or_insert_with(|| {
                    pts.push(Vec::new());
                    pts.len() as u32 - 1
                });
                pts[i as usize].push((
                    r.s(seq).parse().unwrap_or(0),
                    r.s(lat).parse().unwrap_or(0.0),
                    r.s(lon).parse().unwrap_or(0.0),
                ));
                Ok(())
            })?;
            g.shapes = pts
                .into_iter()
                .map(|mut v| {
                    v.sort_by_key(|p| p.0);
                    v.into_iter().map(|p| (p.1, p.2)).collect()
                })
                .collect();
        }

        let mut trip_ids = HashMap::new();
        {
            let t = src.required("trips.txt")?;
            let (rid, sid, tid, shp) = (
                t.col("route_id")?,
                t.col("service_id")?,
                t.col("trip_id")?,
                t.opt("shape_id"),
            );
            // Où lire le numéro de train : trip_short_name chez IDFM, trip_headsign
            // chez SNCF.
            let number = match source {
                SourceKind::Idfm => t.opt("trip_short_name"),
                SourceKind::Sncf => t.opt("trip_headsign"),
                SourceKind::Regional => None,
            };
            t.for_each(|r| {
                let Some(&route) = route_ids.get(r.s(rid)) else {
                    bail!("route_id inconnu : {}", r.s(rid))
                };
                let trip_id = r.s(tid);
                if trip_id.is_empty() {
                    bail!("trip_id vide");
                }
                let svc = service(&mut g, r.s(sid));
                if trip_ids
                    .insert(trip_id.to_string(), g.trips.len() as u32)
                    .is_some()
                {
                    bail!("trip_id en double : {trip_id}");
                }
                g.trips.push(Trip {
                    id: trip_id.to_string(),
                    route,
                    service: svc,
                    shape: shape_ids.get(r.os(shp)).copied(),
                    number: Some(r.os(number))
                        .filter(|n| {
                            !n.is_empty() && is_rail_type(g.routes[route as usize].route_type)
                        })
                        .map(str::to_string),
                });
                Ok(())
            })?;
        }

        // Services sans calendrier ni exception : leurs courses ne circulent jamais.
        {
            let mut used = vec![false; g.services.len()];
            for t in &g.trips {
                used[t.service as usize] = true;
            }
            let mut names: Vec<(&String, &u32)> = service_ids.iter().collect();
            names.sort();
            for (name, &i) in names {
                let sv = &g.services[i as usize];
                if used[i as usize]
                    && sv.start.is_none()
                    && sv.added.is_empty()
                    && sv.removed.is_empty()
                {
                    g.diagnostics.services_without_calendar.push(name.clone());
                }
            }
        }

        g.invalid_trip = vec![false; g.trips.len()];
        {
            let t = src.required("stop_times.txt")?;
            let (tid, arr, dep, sid, seq) = (
                t.col("trip_id")?,
                t.col("arrival_time")?,
                t.col("departure_time")?,
                t.col("stop_id")?,
                t.col("stop_sequence")?,
            );
            let (pu, dro, dist) = (
                t.opt("pickup_type"),
                t.opt("drop_off_type"),
                t.opt("shape_dist_traveled"),
            );
            let flag = |v: &str| -> Result<u8> {
                match v {
                    "" | "0" => Ok(0),
                    "1" | "2" | "3" => Ok(v.as_bytes()[0] - b'0'),
                    _ => bail!("pickup_type/drop_off_type inconnu : {v}"),
                }
            };
            let diag = &mut g.diagnostics;
            let invalid = &mut g.invalid_trip;
            let stop_times = &mut g.stop_times;
            t.for_each(|r| {
                let Some(&trip) = trip_ids.get(r.s(tid)) else {
                    diag.stop_times_unknown_trip += 1;
                    return Ok(());
                };
                let Some(&stop) = stop_ids.get(r.s(sid)) else {
                    // Un petit réseau mal exporté ne perd que la course concernée.
                    if source == SourceKind::Regional {
                        diag.stop_times_unknown_stop += 1;
                        invalid[trip as usize] = true;
                        return Ok(());
                    }
                    bail!("stop_id inconnu : {}", r.s(sid))
                };
                let (a, d) = (parse_time(r.s(arr)), parse_time(r.s(dep)));
                let (a, d) = match (a, d) {
                    (Ok(a), Ok(d)) => (a, d),
                    (Err(e), _) | (_, Err(e)) => {
                        if diag.bad_times.len() < 20 {
                            diag.bad_times.push(format!("{} : {e}", r.s(tid)));
                        }
                        invalid[trip as usize] = true;
                        (None, None)
                    }
                };
                stop_times.push(StopTime {
                    trip,
                    seq: r.s(seq).parse().context("stop_sequence")?,
                    stop,
                    arr: a,
                    dep: d,
                    pickup: flag(r.os(pu))?,
                    drop_off: flag(r.os(dro))?,
                    dist: r
                        .os(dist)
                        .parse::<f64>()
                        .ok()
                        .filter(|v| v.is_finite() && *v >= 0.0),
                });
                Ok(())
            })?;
        }

        if let Some(t) = src.csv("transfers.txt")? {
            let (f, to, mt) = (
                t.col("from_stop_id")?,
                t.col("to_stop_id")?,
                t.opt("min_transfer_time"),
            );
            let ty = t.opt("transfer_type");
            // Règles propres à une ligne ou une course : hors du modèle par arrêt.
            let specific: Vec<usize> =
                ["from_route_id", "to_route_id", "from_trip_id", "to_trip_id"]
                    .iter()
                    .filter_map(|c| t.opt(c))
                    .collect();
            let diag = &mut g.diagnostics;
            let transfers = &mut g.transfers;
            t.for_each(|r| {
                if specific.iter().any(|&c| !r.s(c).is_empty()) {
                    diag.transfers_route_or_trip_specific += 1;
                    return Ok(());
                }
                let forbidden = match r.os(ty) {
                    "" | "0" | "1" | "2" => false,
                    // transfer_type 3 = correspondance impossible, dans ce sens-là.
                    "3" => true,
                    // 4 et 5 (rester à bord) : pas de correspondance à pied à créer.
                    "4" | "5" => return Ok(()),
                    v => bail!("transfer_type inconnu : {v}"),
                };
                match (stop_ids.get(r.s(f)), stop_ids.get(r.s(to))) {
                    (Some(&a), Some(&b)) => transfers.push(GtfsTransfer {
                        from: a,
                        to: b,
                        seconds: r.os(mt).parse().ok(),
                        forbidden,
                    }),
                    _ => diag.transfers_unknown_stop += 1,
                }
                Ok(())
            })?;
        }

        g.outside_trip = vec![false; g.trips.len()];
        g.frequency_trip = vec![false; g.trips.len()];
        if let Some(t) = src.csv("frequencies.txt")? {
            g.has_frequencies = true;
            let tid = t.col("trip_id")?;
            let freq = &mut g.frequency_trip;
            t.for_each(|r| {
                if let Some(&i) = trip_ids.get(r.s(tid)) {
                    freq[i as usize] = true;
                }
                Ok(())
            })?;
            g.diagnostics.frequency_trips = g.frequency_trip.iter().filter(|&&b| b).count();
        }
        Ok(g)
    }
}

/// Type de ligne ferrée, de base ou étendu.
fn is_rail_type(t: u32) -> bool {
    t == 2 || (100..=117).contains(&t)
}

/// Fusion de plusieurs flux dans un même paquet.
impl Gtfs {
    /// Ajoute `prefix` à tous les identifiants : deux réseaux urbains ont chacun
    /// une ligne « 1 » et un arrêt « GARE ».
    pub fn prefix_ids(&mut self, prefix: &str) {
        if prefix.is_empty() {
            return;
        }
        let add = |s: &mut String| s.insert_str(0, prefix);
        self.routes.iter_mut().for_each(|r| add(&mut r.id));
        self.trips.iter_mut().for_each(|t| add(&mut t.id));
        for s in &mut self.stops {
            add(&mut s.id);
            if let Some(p) = &mut s.parent {
                add(p);
            }
        }
    }

    /// Passe à l'heure de Paris un flux en temps universel, pour les `days` jours qui suivent
    /// `start`. L'écart d'une course est celui de son départ : si l'heure change pendant ces
    /// jours, chaque course est dédoublée, avant et après.
    pub fn utc_to_paris(&mut self, start: NaiveDate, days: u32) {
        // La veille aussi : une course de nuit déborde sur le premier jour.
        let dates: Vec<NaiveDate> = start
            .pred_opt()
            .into_iter()
            .chain(start.iter_days())
            .take(days as usize + 1)
            .collect();
        let mut first = vec![u32::MAX; self.trips.len()];
        for s in &self.stop_times {
            if let Some(t) = s.dep.or(s.arr) {
                let f = &mut first[s.trip as usize];
                *f = (*f).min(t);
            }
        }
        let running: Vec<Vec<NaiveDate>> = self
            .services
            .iter()
            .map(|s| dates.iter().copied().filter(|d| s.runs_on(*d)).collect())
            .collect();
        // Une course par écart, avec un calendrier réduit à ses jours.
        let mut services: HashMap<(u32, Vec<NaiveDate>), u32> = HashMap::new();
        let mut copies: Vec<Vec<(u32, u32)>> = vec![Vec::new(); self.trips.len()];
        let old = std::mem::take(&mut self.services);
        for i in 0..copies.len() {
            let service = self.trips[i].service;
            for hours in [1, 2] {
                let on: Vec<NaiveDate> = running[service as usize]
                    .iter()
                    .copied()
                    .filter(|d| first[i] != u32::MAX && paris_offset(*d, first[i]) == hours)
                    .collect();
                if on.is_empty() {
                    continue;
                }
                let new = *services.entry((service, on.clone())).or_insert_with(|| {
                    self.services.push(Service {
                        added: on,
                        ..Service::default()
                    });
                    self.services.len() as u32 - 1
                });
                if copies[i].is_empty() {
                    self.trips[i].service = new;
                    copies[i].push((i as u32, hours));
                } else {
                    let mut t = self.trips[i].clone();
                    t.service = new;
                    t.id.push_str("#ete-hiver");
                    copies[i].push((self.trips.len() as u32, hours));
                    self.trips.push(t);
                    for v in [
                        &mut self.frequency_trip,
                        &mut self.invalid_trip,
                        &mut self.outside_trip,
                        &mut self.ended_trip,
                    ] {
                        if let Some(&x) = v.get(i) {
                            v.push(x);
                        }
                    }
                }
            }
        }
        // Une course qui ne roule pas ces jours-là garde son calendrier, sans être décalée.
        for (i, c) in copies.iter().enumerate() {
            if c.is_empty() {
                let s = self.trips[i].service;
                let new = *services.entry((s, Vec::new())).or_insert_with(|| {
                    self.services.push(old[s as usize].clone());
                    self.services.len() as u32 - 1
                });
                self.trips[i].service = new;
            }
        }
        let mut shifted = Vec::with_capacity(self.stop_times.len());
        for s in &self.stop_times {
            let c = &copies[s.trip as usize];
            if c.is_empty() {
                shifted.push(*s);
            }
            for &(trip, hours) in c {
                let later = |t: Option<u32>| t.map(|t| t + hours * 3600);
                shifted.push(StopTime {
                    trip,
                    arr: later(s.arr),
                    dep: later(s.dep),
                    ..*s
                });
            }
        }
        // Les passages d'une course restent groupés.
        shifted.sort_by_key(|s| s.trip);
        self.stop_times = shifted;
        self.utc = false;
    }

    /// Retire les lignes refusées par `keep` (selon leur rang), avec leurs courses.
    pub fn retain_routes(&mut self, keep: &[bool]) {
        fn retain<T>(v: &mut Vec<T>, keep: &[bool]) {
            let mut i = 0;
            v.retain(|_| {
                i += 1;
                keep[i - 1]
            });
        }
        // Nouveau rang de chaque élément gardé.
        let ranks = |keep: &[bool]| -> Vec<u32> {
            keep.iter()
                .scan(0, |n, &k| {
                    *n += k as u32;
                    Some(n.saturating_sub(1))
                })
                .collect()
        };
        let trips: Vec<bool> = self.trips.iter().map(|t| keep[t.route as usize]).collect();
        let (route_rank, trip_rank) = (ranks(keep), ranks(&trips));
        retain(&mut self.routes, keep);
        retain(&mut self.trips, &trips);
        for v in [
            &mut self.frequency_trip,
            &mut self.invalid_trip,
            &mut self.outside_trip,
            &mut self.ended_trip,
        ] {
            retain(v, &trips);
        }
        for t in &mut self.trips {
            t.route = route_rank[t.route as usize];
        }
        self.stop_times.retain(|s| trips[s.trip as usize]);
        for s in &mut self.stop_times {
            s.trip = trip_rank[s.trip as usize];
        }
    }

    /// Horaires finis : garde une course par ligne et par suite d'arrêts, qui ne roulera aucun jour.
    pub fn keep_ended(&mut self) {
        let mut stops: Vec<Vec<(u32, u32)>> = vec![Vec::new(); self.trips.len()];
        for st in &self.stop_times {
            stops[st.trip as usize].push((st.seq, st.stop));
        }
        let mut seen = std::collections::HashSet::new();
        self.ended_trip = stops
            .into_iter()
            .zip(&self.trips)
            .map(|(mut v, t)| {
                v.sort_unstable();
                let path: Vec<u32> = v.into_iter().map(|(_, s)| s).collect();
                seen.insert((t.route, path))
            })
            .collect();
    }

    /// Dernier jour décrit par les calendriers.
    pub fn last_day(&self) -> Option<NaiveDate> {
        self.services
            .iter()
            .flat_map(|s| s.end.into_iter().chain(s.added.iter().copied()))
            .max()
    }

    /// Dernier jour où une course roule, dans les `days` jours qui finissent à `end` ; `end` s'il
    /// n'y en a pas. Un calendrier peut finir une semaine après sa dernière course.
    pub fn last_running_day(&self, end: NaiveDate, days: usize) -> NaiveDate {
        let mut used = vec![false; self.services.len()];
        for t in &self.trips {
            used[t.service as usize] = true;
        }
        let used: Vec<_> = self.services.iter().zip(used).filter(|x| x.1).collect();
        std::iter::successors(Some(end), NaiveDate::pred_opt)
            .take(days)
            .find(|d| used.iter().any(|(s, _)| s.runs_on(*d)))
            .unwrap_or(end)
    }

    /// Ajoute les lignes, arrêts et courses d'un autre flux. Un identifiant présent
    /// dans les deux est une erreur : il faut alors un préfixe dans `regions.toml`.
    pub fn append(&mut self, mut o: Gtfs) -> Result<()> {
        fn clash<'a>(
            what: &str,
            a: impl Iterator<Item = &'a String>,
            b: impl Iterator<Item = &'a String>,
        ) -> Result<()> {
            let seen: std::collections::HashSet<&String> = a.collect();
            for id in b {
                if seen.contains(id) {
                    bail!("{what} commun à deux flux : {id} (ajouter un préfixe)");
                }
            }
            Ok(())
        }
        clash(
            "route_id",
            self.routes.iter().map(|r| &r.id),
            o.routes.iter().map(|r| &r.id),
        )?;
        clash(
            "stop_id",
            self.stops.iter().map(|s| &s.id),
            o.stops.iter().map(|s| &s.id),
        )?;
        clash(
            "trip_id",
            self.trips.iter().map(|t| &t.id),
            o.trips.iter().map(|t| &t.id),
        )?;
        let (routes, stops, trips, services, shapes) = (
            self.routes.len() as u32,
            self.stops.len() as u32,
            self.trips.len() as u32,
            self.services.len() as u32,
            self.shapes.len() as u32,
        );
        // Les exploitants n'ont pas d'identifiant unique d'un flux à l'autre (il est
        // souvent vide) : le rang de la première ligne du flux les distingue.
        let agency = |id: &str| format!("{routes}/{id}");
        for r in &mut o.routes {
            r.agency_id = agency(&r.agency_id);
        }
        self.agencies
            .extend(o.agencies.into_iter().map(|(k, v)| (agency(&k), v)));
        for t in &mut o.trips {
            t.route += routes;
            t.service += services;
            t.shape = t.shape.map(|s| s + shapes);
        }
        for st in &mut o.stop_times {
            st.trip += trips;
            st.stop += stops;
        }
        for t in &mut o.transfers {
            t.from += stops;
            t.to += stops;
        }
        self.routes.append(&mut o.routes);
        self.stops.append(&mut o.stops);
        self.trips.append(&mut o.trips);
        self.services.append(&mut o.services);
        self.shapes.append(&mut o.shapes);
        self.stop_times.append(&mut o.stop_times);
        self.transfers.append(&mut o.transfers);
        self.frequency_trip.append(&mut o.frequency_trip);
        self.invalid_trip.append(&mut o.invalid_trip);
        self.outside_trip.append(&mut o.outside_trip);
        self.ended_trip.resize(trips as usize, false);
        self.ended_trip.append(&mut o.ended_trip);
        self.has_frequencies |= o.has_frequencies;
        self.diagnostics.append(o.diagnostics);
        Ok(())
    }
}

impl Diagnostics {
    fn append(&mut self, o: Diagnostics) {
        self.stops_bad_coords.extend(o.stops_bad_coords);
        self.stops_coords_from_parent += o.stops_coords_from_parent;
        self.stops_coords_from_children += o.stops_coords_from_children;
        self.bad_times.extend(o.bad_times);
        self.duplicate_sequences += o.duplicate_sequences;
        self.stop_times_unknown_trip += o.stop_times_unknown_trip;
        self.stop_times_unknown_stop += o.stop_times_unknown_stop;
        self.school_routes.extend(o.school_routes);
        self.services_without_calendar
            .extend(o.services_without_calendar);
        self.frequency_trips += o.frequency_trips;
        self.transfers_route_or_trip_specific += o.transfers_route_or_trip_specific;
        self.transfers_unknown_stop += o.transfers_unknown_stop;
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// L'heure de Paris change le 28 mars 2027 à 1 h UTC, et le 31 octobre.
    #[test]
    fn heure_de_paris() {
        let d = |m, j| NaiveDate::from_ymd_opt(2027, m, j).unwrap();
        for (day, hour, want) in [
            (d(1, 5), 12, 1),
            (d(3, 28), 0, 1),
            (d(3, 28), 1, 2),
            (d(3, 27), 26, 2),
            (d(7, 1), 0, 2),
            (d(10, 31), 0, 2),
            (d(10, 31), 1, 1),
        ] {
            assert_eq!(paris_offset(day, hour * 3600), want, "{day} {hour} h");
        }
        // Une course de tous les jours à 8 h UTC : 9 h jusqu'au 27 mars, 10 h ensuite.
        let time = |stop, h: u32| StopTime {
            trip: 0,
            seq: stop,
            stop,
            arr: Some(h * 3600),
            dep: Some(h * 3600),
            pickup: 0,
            drop_off: 0,
            dist: None,
        };
        let mut g = Gtfs {
            trips: vec![Trip {
                id: "a".into(),
                route: 0,
                service: 0,
                shape: None,
                number: None,
            }],
            services: vec![Service {
                weekdays: [true; 7],
                start: Some(d(1, 1)),
                end: Some(d(12, 31)),
                ..Service::default()
            }],
            stop_times: vec![time(0, 8), time(1, 11)],
            invalid_trip: vec![false],
            ..Gtfs::default()
        };
        g.utc_to_paris(d(3, 22), 14);
        assert_eq!((g.trips.len(), g.invalid_trip.len()), (2, 2));
        for (day, want) in [(d(3, 22), 9), (d(3, 27), 9), (d(3, 28), 10), (d(4, 4), 10)] {
            let run: Vec<u32> = (0..2)
                .filter(|&t| g.services[g.trips[t].service as usize].runs_on(day))
                .map(|t| t as u32)
                .collect();
            assert_eq!(run.len(), 1, "{day}");
            let dep: Vec<u32> = g
                .stop_times
                .iter()
                .filter(|s| s.trip == run[0])
                .map(|s| s.dep.unwrap() / 3600)
                .collect();
            assert_eq!(dep, [want, want + 3], "{day}");
        }
    }

    /// C25 : heures valides, absentes et illisibles distinguées.
    #[test]
    fn heures_gtfs() {
        assert_eq!(parse_time("08:05:30"), Ok(Some(8 * 3600 + 5 * 60 + 30)));
        assert_eq!(parse_time("25:00:00"), Ok(Some(25 * 3600)));
        assert_eq!(parse_time(" 7:05:00"), Ok(Some(7 * 3600 + 300)));
        assert_eq!(parse_time(""), Ok(None));
        for bad in [
            "08:65:00",
            "08:05:60",
            "08:05",
            "08:05:00:00",
            "8h05",
            "-1:00:00",
            "08:5:00",
            "99999999999:00:00",
            "08: 05:00",
        ] {
            assert!(parse_time(bad).is_err(), "{bad} accepté");
        }
    }

    /// C23 : coordonnées absentes, illisibles ou hors bornes.
    #[test]
    fn coordonnees() {
        assert!(valid_coords(48.85, 2.35));
        for (la, lo) in [
            (f64::NAN, 2.0),
            (48.0, f64::INFINITY),
            (91.0, 2.0),
            (48.0, 181.0),
            (0.0, 0.0),
        ] {
            assert!(!valid_coords(la, lo), "{la} {lo}");
        }
    }

    #[test]
    fn coordonnees_regionales() {
        assert_eq!(regional_coords(48.68, 5.89), (48.68, 5.89));
        assert_eq!(regional_coords(1.594, 50.415), (50.415, 1.594));
        assert!(regional_coords(27.14, -3.40).0.is_nan());
        assert!(regional_coords(f64::NAN, 2.0).0.is_nan());
    }
}
