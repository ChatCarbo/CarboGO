//! Fusion, sur le téléphone, des paquets choisis en un seul réseau (V2).
//!
//! Le premier paquet (l'Île-de-France si elle est installée, sinon les trains) est le
//! socle : ses gares, lignes et courses gardent leurs numéros, ceux des autres paquets
//! viennent à la suite. RAPTOR et l'app lisent
//! donc le résultat comme un paquet ordinaire, et la correspondance entre numéros
//! locaux et fusionnés se réduit à un décalage par paquet (table `packs`).
//!
//! - Une gare SNCF à moins de 150 m d'une gare ferrée du socle, avec un mot du nom en
//!   commun, est la même gare. Vérifié sur les données du 23/12/2026 : 60 gares sur 60.
//! - Les arrêts de cars restent des gares à part, reliées à pied.
//! - Un TER présent dans le socle et dans un autre paquet (même numéro, même jour) ne
//!   circule plus dans le socle, où il est coupé en bordure de région.

use crate::{
    Error, Result, distance_m,
    network::{has_column, has_table, words},
};
use carbogo_raptor::format::{MAX_DAYS, StopRoute, Transfer};
use carbogo_raptor::{Mode, Timetable, TimetableData};
use memmap2::Mmap;
use rusqlite::types::Value;
use rusqlite::{Connection, OpenFlags, params};
use std::collections::{HashMap, HashSet};
use std::fs::File;
use std::path::{Path, PathBuf};

/// Une gare SNCF et une gare du socle à cette distance ou moins n'en font qu'une.
const SAME_STATION_M: f64 = 150.0;
/// Marche entre une gare ferrée et un arrêt d'un autre réseau.
const RAIL_LINK_M: f64 = 400.0;
/// Marche entre deux arrêts de réseaux différents, sans train.
const BUS_LINK_M: f64 = 200.0;
/// Marche entre un embarcadère et un arrêt d'un autre réseau : à Royan, le bus s'arrête à
/// 202 m du bac. Au-delà, on marcherait d'une rive à l'autre de la Seine.
const BOAT_LINK_M: f64 = 250.0;
/// Correspondance la plus courte entre deux paquets : leurs quais ne sont connus qu'à
/// peu près, mieux vaut ne pas promettre moins.
const MIN_LINK_MIN: u32 = 3;
/// Vitesse et détour de la marche, comme dans `carbogo-builder`.
const WALK_M_PER_MIN: f64 = 75.0;
const DETOUR: f64 = 1.3;

/// Fichiers décompressés d'un paquet.
pub struct PackFiles {
    pub network: PathBuf,
    pub timetable: PathBuf,
}

/// Bilan d'une fusion.
#[derive(Debug, Default, Clone, PartialEq, Eq)]
pub struct MergeStats {
    /// Gares communes à deux paquets.
    pub shared_stations: usize,
    /// Passages (course du socle, jour) retirés parce qu'un autre paquet a le train entier.
    pub duplicate_runs: usize,
    /// Correspondances à pied ajoutées entre paquets.
    pub links: usize,
}

struct Station {
    name: String,
    lat: f64,
    lon: f64,
    rail: bool,
    boat: bool,
    /// Réseaux qui la desservent ; vide pour le socle.
    networks: HashSet<String>,
}

struct Pack {
    db: Connection,
    map: Mmap,
    stations: Vec<Station>,
    line_mode: Vec<Option<Mode>>,
    /// (gare, ligne) -> position des quais.
    quays: HashMap<(u32, u32), (f64, f64)>,
}

/// Premiers numéros d'un paquet dans le résultat, et son premier jour de service.
struct Offsets {
    line: u32,
    trip: u32,
    stop: u32,
    start_day: u32,
}

fn is_rail(m: Option<Mode>) -> bool {
    matches!(
        m,
        Some(Mode::Rer | Mode::Transilien | Mode::Ter | Mode::Intercites | Mode::Tgv)
    )
}

fn invalid(m: impl Into<String>) -> Error {
    Error::Invalid(m.into())
}

impl Pack {
    fn open(f: &PackFiles) -> Result<Pack> {
        // `Engine::open` fait tous les contrôles d'un paquet isolé : index denses,
        // références, générations. La fusion peut ensuite s'y fier.
        drop(crate::Engine::open(&f.network, &f.timetable)?);
        let db = Connection::open_with_flags(&f.network, OpenFlags::SQLITE_OPEN_READ_ONLY)?;
        let format: Option<String> = db
            .query_row("SELECT value FROM meta WHERE key = 'format'", [], |r| {
                r.get(0)
            })
            .ok();
        if format.as_deref().and_then(|v| v.parse::<u32>().ok()) < Some(3) {
            return Err(invalid("fusion : paquet d'un format trop ancien"));
        }
        // SAFETY : fichier remplacé par renommage, jamais modifié en place.
        let map = unsafe { Mmap::map(&File::open(&f.timetable)?)? };
        let lines: Vec<(Option<Mode>, String)> = db
            .prepare("SELECT mode, network FROM lines ORDER BY line_idx")?
            .query_map([], |r| Ok((Mode::from_u32(r.get(0)?), r.get(1)?)))?
            .collect::<rusqlite::Result<_>>()?;
        let mut stations: Vec<Station> = db
            .prepare("SELECT name, lat, lon FROM stations ORDER BY station_idx")?
            .query_map([], |r| {
                Ok(Station {
                    name: r.get(0)?,
                    lat: r.get(1)?,
                    lon: r.get(2)?,
                    rail: false,
                    boat: false,
                    networks: HashSet::new(),
                })
            })?
            .collect::<rusqlite::Result<_>>()?;
        for (s, l) in pairs(&db, "SELECT station_idx, line_idx FROM station_lines")? {
            let (mode, network) = &lines[l as usize];
            let st = &mut stations[s as usize];
            st.rail |= is_rail(*mode);
            st.boat |= *mode == Some(Mode::Bateau);
            st.networks.insert(network.clone());
        }
        let quays = db
            .prepare("SELECT station_idx, line_idx, lat, lon FROM quays")?
            .query_map([], |r| Ok(((r.get(0)?, r.get(1)?), (r.get(2)?, r.get(3)?))))?
            .collect::<rusqlite::Result<_>>()?;
        Ok(Pack {
            db,
            map,
            stations,
            line_mode: lines.into_iter().map(|l| l.0).collect(),
            quays,
        })
    }

    fn timetable(&self) -> Result<Timetable<'_>> {
        Ok(Timetable::from_bytes(&self.map)?)
    }

    /// Position de chaque arrêt : moyenne des quais de ses lignes, sinon la gare.
    fn stop_positions(&self) -> Result<Vec<(f64, f64)>> {
        let tt = self.timetable()?;
        Ok((0..tt.n_stops())
            .map(|s| {
                let station = tt.stop_station[s];
                let st = &self.stations[station as usize];
                let mut q: Vec<u32> = tt
                    .routes_at(s)
                    .iter()
                    .map(|r| tt.route_line[r.route as usize])
                    .collect();
                q.sort_unstable();
                q.dedup();
                let q: Vec<(f64, f64)> = q
                    .iter()
                    .filter_map(|&l| self.quays.get(&(station, l)).copied())
                    .collect();
                if q.is_empty() {
                    return (st.lat, st.lon);
                }
                let n = q.len() as f64;
                (
                    q.iter().map(|p| p.0).sum::<f64>() / n,
                    q.iter().map(|p| p.1).sum::<f64>() / n,
                )
            })
            .collect())
    }
}

fn pairs(db: &Connection, sql: &str) -> Result<Vec<(u32, u32)>> {
    Ok(db
        .prepare(sql)?
        .query_map([], |r| Ok((r.get(0)?, r.get(1)?)))?
        .collect::<rusqlite::Result<_>>()?)
}

fn walk_min(a: (f64, f64), b: (f64, f64)) -> u32 {
    ((distance_m(a, b) * DETOUR / WALK_M_PER_MIN).ceil() as u32).max(MIN_LINK_MIN)
}

/// Mots d'un nom de gare qui la distinguent : « Paris Montparnasse Hall 1 - 2 » et
/// « Gare Montparnasse » ont « montparnasse » en commun.
fn name_words(name: &str) -> HashSet<String> {
    const COMMON: [&str; 16] = [
        "paris", "gare", "station", "de", "du", "des", "la", "le", "les", "l", "d", "sncf", "hall",
        "en", "sur", "saint",
    ];
    let all = words(name);
    let mut w: HashSet<String> = all
        .iter()
        .filter(|w| !COMMON.contains(&w.as_str()) && w.parse::<u32>().is_err())
        .cloned()
        .collect();
    if w.is_empty() {
        w = all.into_iter().collect();
    }
    w
}

/// Grille d'environ 500 m, pour ne comparer que des points voisins.
struct Grid(HashMap<(i32, i32), Vec<u32>>);

impl Grid {
    const STEP: f64 = 0.006;
    fn cell(p: (f64, f64)) -> (i32, i32) {
        (
            (p.0 / Self::STEP).floor() as i32,
            (p.1 / Self::STEP).floor() as i32,
        )
    }
    fn new(points: impl Iterator<Item = (u32, (f64, f64))>) -> Grid {
        let mut g: HashMap<(i32, i32), Vec<u32>> = HashMap::new();
        for (i, p) in points {
            g.entry(Self::cell(p)).or_default().push(i);
        }
        Grid(g)
    }
    /// Points à moins de deux cases (au moins 660 m sous nos latitudes).
    fn near(&self, p: (f64, f64)) -> impl Iterator<Item = u32> + '_ {
        let (y, x) = Self::cell(p);
        (-2..=2)
            .flat_map(move |dy| (-2..=2).map(move |dx| (y + dy, x + dx)))
            .filter_map(|c| self.0.get(&c))
            .flatten()
            .copied()
    }
}

/// Fusionne `packs` (le socle d'abord) dans les deux fichiers de sortie, remplacés
/// seulement si tout a réussi. Les sorties sont relues et vérifiées avant.
pub fn merge(packs: &[PackFiles], network: &Path, timetable: &Path) -> Result<MergeStats> {
    let tmp_net = network.with_extension("fusion.tmp");
    let tmp_tt = timetable.with_extension("fusion.tmp");
    let clean = || {
        let _ = std::fs::remove_file(&tmp_net);
        let _ = std::fs::remove_file(&tmp_tt);
    };
    clean();
    let r = write_merged(packs, &tmp_net, &tmp_tt).and_then(|stats| {
        drop(crate::Engine::open(&tmp_net, &tmp_tt)?);
        std::fs::rename(&tmp_net, network)?;
        std::fs::rename(&tmp_tt, timetable)?;
        Ok(stats)
    });
    if r.is_err() {
        clean();
    }
    r
}

fn write_merged(files: &[PackFiles], out_net: &Path, out_tt: &Path) -> Result<MergeStats> {
    let (base_files, others) = files
        .split_first()
        .ok_or_else(|| invalid("fusion : aucun paquet"))?;
    let base = Pack::open(base_files)?;
    let others: Vec<Pack> = others.iter().map(Pack::open).collect::<Result<_>>()?;
    let mut stats = MergeStats::default();

    let base_tt = base.timetable()?;
    let start = base_tt.header.start_day;
    let days = base_tt.header.num_days;
    let mask = if days >= MAX_DAYS {
        u32::MAX
    } else {
        (1u32 << days) - 1
    };
    // Jours d'un autre paquet, ramenés à ceux du socle.
    let shift = |bits: u32, first: u32| -> u32 {
        let d = first as i64 - start as i64;
        (match d {
            0..32 => bits << d,
            -31..0 => bits >> -d,
            _ => 0,
        }) & mask
    };

    // 1. Gares : numéro fusionné de chaque gare de chaque paquet.
    let rail_points = Grid::new(base_rail_points(&base));
    let rail_quays = base_rail_quays(&base);
    let mut station_maps: Vec<Vec<u32>> = Vec::new();
    let n_base = base.stations.len() as u32;
    let mut next = n_base;
    for pack in &others {
        let mut map = Vec::with_capacity(pack.stations.len());
        for s in &pack.stations {
            let same = if s.rail {
                same_station(&base, &rail_points, &rail_quays, s)
            } else {
                None
            };
            map.push(same.unwrap_or_else(|| {
                next += 1;
                next - 1
            }));
            stats.shared_stations += same.is_some() as usize;
        }
        station_maps.push(map);
    }

    // 2. Horaires mis bout à bout.
    let mut tt = base_tt.to_data();
    let mut dataset_id = mix(0xcbf2_9ce4_8422_2325, base_tt.dataset_id());
    let mut offsets = Vec::new();
    for (pack, map) in others.iter().zip(&station_maps) {
        let o = pack.timetable()?;
        offsets.push(Offsets {
            line: tt.line_mode.len() as u32,
            trip: tt.trip_calendar.len() as u32,
            stop: tt.stop_station.len() as u32,
            start_day: o.header.start_day,
        });
        append(&mut tt, &o, map, |bits| shift(bits, o.header.start_day));
        dataset_id = mix(dataset_id, o.dataset_id());
    }
    tt.dataset_id = dataset_id.max(1);

    // 3. TER en double.
    let idle_lines = drop_duplicates(&base, &others, &mut tt, &shift, &mut stats)?;

    // 4. Marche entre les paquets.
    let mut positions = base.stop_positions()?;
    for p in &others {
        positions.extend(p.stop_positions()?);
    }
    link(
        &base,
        &others,
        &station_maps,
        &positions,
        &mut tt,
        &mut stats,
    )?;

    let mut w = std::io::BufWriter::new(File::create(out_tt)?);
    tt.write_to(&mut w)?;
    std::io::Write::flush(&mut w)?;
    w.get_ref().sync_all()?;
    drop(w);

    // 5. Base réseau : celle du socle, complétée.
    std::fs::copy(&base_files.network, out_net)?;
    write_network(
        out_net,
        &others,
        &station_maps,
        n_base,
        &offsets,
        &idle_lines,
        tt.dataset_id,
        &shift,
    )?;
    Ok(stats)
}

/// FNV-1a, octet par octet : l'identifiant du résultat dépend de tous les paquets et de
/// leur ordre.
fn mix(h: u64, v: u64) -> u64 {
    v.to_le_bytes().iter().fold(h, |h, &b| {
        (h ^ b as u64).wrapping_mul(0x0000_0100_0000_01b3)
    })
}

/// Quais et centre de chaque gare ferrée du socle.
fn base_rail_points(base: &Pack) -> impl Iterator<Item = (u32, (f64, f64))> + '_ {
    let centers = base
        .stations
        .iter()
        .enumerate()
        .filter(|(_, s)| s.rail)
        .map(|(i, s)| (i as u32, (s.lat, s.lon)));
    let quays = base
        .quays
        .iter()
        .filter(|((_, l), _)| is_rail(base.line_mode[*l as usize]))
        .map(|((s, _), p)| (*s, *p));
    centers.chain(quays)
}

/// Quais ferrés du socle, par gare.
fn base_rail_quays(base: &Pack) -> HashMap<u32, Vec<(f64, f64)>> {
    let mut by_station: HashMap<u32, Vec<(f64, f64)>> = HashMap::new();
    for ((s, l), p) in &base.quays {
        if is_rail(base.line_mode[*l as usize]) {
            by_station.entry(*s).or_default().push(*p);
        }
    }
    by_station
}

fn same_station(
    base: &Pack,
    grid: &Grid,
    quays: &HashMap<u32, Vec<(f64, f64)>>,
    s: &Station,
) -> Option<u32> {
    let here = (s.lat, s.lon);
    let wanted = name_words(&s.name);
    let mut seen = HashSet::new();
    grid.near(here)
        .filter(|i| seen.insert(*i))
        .filter_map(|i| {
            let b = &base.stations[i as usize];
            let d = quays
                .get(&i)
                .into_iter()
                .flatten()
                .map(|p| distance_m(here, *p))
                .fold(distance_m(here, (b.lat, b.lon)), f64::min);
            let named = !name_words(&b.name).is_disjoint(&wanted);
            (d <= SAME_STATION_M && named).then_some((i, d))
        })
        .min_by(|a, b| a.1.total_cmp(&b.1).then(a.0.cmp(&b.0)))
        .map(|(i, _)| i)
}

/// Ajoute les horaires d'un paquet après ceux déjà présents. Les correspondances et
/// l'index par arrêt se prolongent de la même façon.
fn append(tt: &mut TimetableData, o: &Timetable, stations: &[u32], shift: impl Fn(u32) -> u32) {
    let (stops, routes, lines, cals) = (
        tt.stop_station.len() as u32,
        tt.route_line.len() as u32,
        tt.line_mode.len() as u32,
        tt.calendars.len() as u32,
    );
    fn offsets(v: &mut Vec<u32>, o: &[u32]) {
        let last = *v.last().unwrap_or(&0);
        v.extend(o.iter().skip(1).map(|x| x + last));
    }
    if tt.route_stop_flags.is_empty() {
        tt.route_stop_flags = vec![0; tt.route_stops.len()];
    }
    if o.route_stop_flags.is_empty() {
        let n = tt.route_stop_flags.len() + o.route_stops.len();
        tt.route_stop_flags.resize(n, 0);
    } else {
        tt.route_stop_flags.extend_from_slice(o.route_stop_flags);
    }
    offsets(&mut tt.stop_routes_idx, o.stop_routes_idx);
    offsets(&mut tt.transfers_idx, o.transfers_idx);
    offsets(&mut tt.route_stops_idx, o.route_stops_idx);
    offsets(&mut tt.route_trips_idx, o.route_trips_idx);
    offsets(&mut tt.route_times_idx, o.route_times_idx);
    tt.stop_station
        .extend(o.stop_station.iter().map(|&s| stations[s as usize]));
    tt.stop_routes
        .extend(o.stop_routes.iter().map(|r| StopRoute {
            route: r.route + routes,
            pos: r.pos,
        }));
    tt.transfers.extend(o.transfers.iter().map(|t| Transfer {
        to: t.to + stops,
        minutes: t.minutes,
    }));
    tt.route_stops
        .extend(o.route_stops.iter().map(|s| s + stops));
    tt.route_line.extend(o.route_line.iter().map(|l| l + lines));
    tt.trip_calendar
        .extend(o.trip_calendar.iter().map(|c| c + cals));
    tt.calendars.extend(o.calendars.iter().map(|&c| shift(c)));
    tt.line_mode.extend_from_slice(o.line_mode);
    tt.arrivals.extend_from_slice(o.arrivals);
    tt.departures.extend_from_slice(o.departures);
}

/// Retire du socle les trains qu'un autre paquet a en entier. Les courses restent à leur
/// place, sans jour de circulation : aucun numéro ne change. Rend les lignes du socle
/// dont plus aucune course ne circule.
fn drop_duplicates(
    base: &Pack,
    others: &[Pack],
    tt: &mut TimetableData,
    shift: &impl Fn(u32, u32) -> u32,
    stats: &mut MergeStats,
) -> Result<Vec<u32>> {
    let numbers = |db: &Connection| -> Result<Vec<(u32, u32, String)>> {
        Ok(db
            .prepare("SELECT trip, days, number FROM train_numbers")?
            .query_map([], |r| Ok((r.get(0)?, r.get(1)?, r.get(2)?)))?
            .collect::<rusqlite::Result<_>>()?)
    };
    let mut elsewhere: HashMap<String, u32> = HashMap::new();
    for o in others {
        let first = o.timetable()?.header.start_day;
        for (_, days, n) in numbers(&o.db)? {
            *elsewhere.entry(n).or_default() |= shift(days, first);
        }
    }
    let mut cleared: HashMap<u32, u32> = HashMap::new();
    for (trip, days, n) in numbers(&base.db)? {
        let twice = days & elsewhere.get(&n).copied().unwrap_or(0);
        if twice != 0 {
            *cleared.entry(trip).or_default() |= twice;
        }
    }
    let mut known: HashMap<u32, u32> = HashMap::new();
    for (i, &c) in tt.calendars.iter().enumerate() {
        known.entry(c).or_insert(i as u32);
    }
    let mut cleared: Vec<(u32, u32)> = cleared.into_iter().collect();
    cleared.sort_unstable();
    for (trip, days) in cleared {
        let slot = tt
            .trip_calendar
            .get_mut(trip as usize)
            .ok_or_else(|| invalid("train_numbers : course inconnue"))?;
        let left = tt.calendars[*slot as usize] & !days;
        stats.duplicate_runs += (tt.calendars[*slot as usize] & days).count_ones() as usize;
        *slot = *known.entry(left).or_insert_with(|| {
            tt.calendars.push(left);
            tt.calendars.len() as u32 - 1
        });
    }
    let n = base.line_mode.len();
    let mut runs = vec![false; n];
    for r in 0..base.timetable()?.n_routes() {
        let trips = tt.route_trips_idx[r] as usize..tt.route_trips_idx[r + 1] as usize;
        if tt.trip_calendar[trips]
            .iter()
            .any(|&c| tt.calendars[c as usize] != 0)
        {
            runs[tt.route_line[r] as usize] = true;
        }
    }
    Ok((0..n as u32)
        .filter(|&l| base.line_mode[l as usize] == Some(Mode::Ter) && !runs[l as usize])
        .collect())
}

/// Correspondances à pied entre paquets, ajoutées à celles que chacun a déjà.
fn link(
    base: &Pack,
    others: &[Pack],
    maps: &[Vec<u32>],
    positions: &[(f64, f64)],
    tt: &mut TimetableData,
    stats: &mut MergeStats,
) -> Result<()> {
    let base_tt = base.timetable()?;
    let n_base = base_tt.n_stops() as u32;
    let mut stops_of: HashMap<u32, Vec<u32>> = HashMap::new();
    for (i, &s) in tt.stop_station.iter().enumerate() {
        stops_of.entry(s).or_default().push(i as u32);
    }
    let walk = |a: u32, b: u32| walk_min(positions[a as usize], positions[b as usize]);
    let mut added: HashMap<(u32, u32), u32> = HashMap::new();

    // Gares communes. Le train SNCF part des mêmes quais que le TER du socle, dont IDFM
    // donne les vraies durées de correspondance (métro compris) : elles passent avant
    // l'estimation à vol d'oiseau.
    let is_ter = |stop: u32| {
        base_tt.routes_at(stop as usize).iter().any(|r| {
            let l = base_tt.route_line[r.route as usize];
            base.line_mode[l as usize] == Some(Mode::Ter)
        })
    };
    let mut shared: Vec<u32> = maps
        .iter()
        .flatten()
        .copied()
        .filter(|&s| (s as usize) < base.stations.len())
        .collect();
    shared.sort_unstable();
    shared.dedup();
    for s in shared {
        let (old, new): (Vec<u32>, Vec<u32>) = stops_of[&s].iter().partition(|&&x| x < n_base);
        let mut minutes: HashMap<u32, u32> = HashMap::new();
        let twins: Vec<u32> = old.iter().copied().filter(|&x| is_ter(x)).collect();
        for t in twins
            .iter()
            .flat_map(|&t| base_tt.transfers_from(t as usize))
        {
            if !twins.contains(&t.to) {
                let m = minutes.entry(t.to).or_insert(u32::MAX);
                *m = (*m).min(t.minutes.max(MIN_LINK_MIN));
            }
        }
        for &x in &new {
            for &b in &old {
                let m = minutes.get(&b).copied().unwrap_or_else(|| walk(x, b));
                added.insert((x, b), m);
                added.insert((b, x), m);
            }
            for (&b, &m) in &minutes {
                added.insert((x, b), m);
                added.insert((b, x), m);
            }
        }
    }

    // Autres gares : à pied, d'un réseau à l'autre.
    struct Place<'a> {
        at: (f64, f64),
        rail: bool,
        boat: bool,
        pack: usize,
        networks: &'a HashSet<String>,
    }
    fn place(s: &Station, pack: usize) -> Place<'_> {
        Place {
            at: (s.lat, s.lon),
            rail: s.rail,
            boat: s.boat,
            pack,
            networks: &s.networks,
        }
    }
    let mut places: Vec<Place> = base.stations.iter().map(|s| place(s, 0)).collect();
    for (p, (pack, map)) in others.iter().zip(maps).enumerate() {
        for (s, &m) in pack.stations.iter().zip(map) {
            if m as usize >= base.stations.len() {
                debug_assert_eq!(m as usize, places.len());
                places.push(place(s, p + 1));
            }
        }
    }
    let grid = Grid::new(places.iter().enumerate().map(|(i, p)| (i as u32, p.at)));
    for a in base.stations.len() as u32..places.len() as u32 {
        let pa = &places[a as usize];
        for b in grid.near(pa.at) {
            let pb = &places[b as usize];
            // Chaque paire de gares ajoutées une seule fois.
            if (b as usize >= base.stations.len() && b <= a)
                || (pa.pack == pb.pack && !pa.networks.is_disjoint(pb.networks))
            {
                continue;
            }
            let reach = if pa.rail || pb.rail {
                RAIL_LINK_M
            } else if pa.boat || pb.boat {
                BOAT_LINK_M
            } else {
                BUS_LINK_M
            };
            if distance_m(pa.at, pb.at) > reach {
                continue;
            }
            let (Some(from), Some(to)) = (stops_of.get(&a), stops_of.get(&b)) else {
                continue;
            };
            for &x in from {
                for &y in to {
                    let m = walk(x, y);
                    added.entry((x, y)).or_insert(m);
                    added.entry((y, x)).or_insert(m);
                }
            }
        }
    }

    let mut by_stop: Vec<Vec<Transfer>> = vec![Vec::new(); tt.stop_station.len()];
    for ((a, b), minutes) in added {
        by_stop[a as usize].push(Transfer { to: b, minutes });
    }
    let mut idx = Vec::with_capacity(tt.transfers_idx.len());
    let mut all = Vec::with_capacity(tt.transfers.len());
    idx.push(0);
    for (s, extra) in by_stop.iter_mut().enumerate() {
        let own = &tt.transfers[tt.transfers_idx[s] as usize..tt.transfers_idx[s + 1] as usize];
        extra.retain(|t| own.iter().all(|o| o.to != t.to));
        stats.links += extra.len();
        let from = all.len();
        all.extend_from_slice(own);
        all.extend_from_slice(extra);
        all[from..].sort_unstable_by_key(|t: &Transfer| t.to);
        idx.push(all.len() as u32);
    }
    tt.transfers_idx = idx;
    tt.transfers = all;
    Ok(())
}

/// Complète la copie de la base réseau du socle avec les autres paquets.
#[allow(clippy::too_many_arguments)]
fn write_network(
    path: &Path,
    others: &[Pack],
    maps: &[Vec<u32>],
    n_base: u32,
    offsets: &[Offsets],
    idle_lines: &[u32],
    dataset_id: u64,
    shift: &impl Fn(u32, u32) -> u32,
) -> Result<()> {
    let mut db = Connection::open(path)?;
    // Fichier provisoire, relu avant d'être installé : pas besoin de journal.
    db.execute_batch(
        "PRAGMA journal_mode = OFF; PRAGMA synchronous = OFF;
         CREATE TABLE packs (             -- décalage des numéros de chaque paquet ajouté
             pack_id TEXT PRIMARY KEY, dataset_id TEXT NOT NULL,
             first_line INTEGER NOT NULL, first_trip INTEGER NOT NULL, first_stop INTEGER NOT NULL
         );
         -- Absente d'un socle construit avant la V2.1.
         CREATE TABLE IF NOT EXISTS stop_points (
             station_idx INTEGER NOT NULL, stop_id TEXT NOT NULL,
             PRIMARY KEY (station_idx, stop_id)
         ) WITHOUT ROWID;
         -- Absente d'un socle construit avant les bateaux en mer.
         CREATE TABLE IF NOT EXISTS sea_lines (line_idx INTEGER PRIMARY KEY);
         -- Absente d'un socle construit avant la V2.5.
         CREATE TABLE IF NOT EXISTS step_free (
             station_idx INTEGER NOT NULL, line_idx INTEGER NOT NULL, ok INTEGER NOT NULL,
             PRIMARY KEY (station_idx, line_idx)
         ) WITHOUT ROWID;",
    )?;
    // Ville absente d'un socle plus ancien.
    if !has_column(&db, "stations", "city")? {
        db.execute_batch("ALTER TABLE stations ADD COLUMN city TEXT NOT NULL DEFAULT ''")?;
    }
    let tx = db.transaction()?;
    for l in idle_lines {
        // Un TER entièrement repris par un autre paquet ne dessert plus aucune gare.
        tx.execute("DELETE FROM station_lines WHERE line_idx = ?1", [l])?;
    }
    let mut sources = vec![meta(&tx, "source")?];
    for ((pack, map), o) in others.iter().zip(maps).zip(offsets) {
        let src = &pack.db;
        sources.push(meta(src, "source")?);
        tx.execute(
            "INSERT INTO packs VALUES (?1, ?2, ?3, ?4, ?5)",
            params![
                meta(src, "pack_id")?,
                meta(src, "dataset_id")?,
                o.line,
                o.trip,
                o.stop
            ],
        )?;
        // Copie d'une table ligne à ligne, numéros traduits par `change`.
        let copy =
            |table: &str, columns: &str, change: &dyn Fn(&mut Vec<Value>) -> bool| -> Result<()> {
                let n = columns.split(',').count();
                let marks = vec!["?"; n].join(", ");
                let mut put = tx.prepare(&format!(
                    "INSERT OR IGNORE INTO {table} ({columns}) VALUES ({marks})"
                ))?;
                let mut get = src.prepare(&format!("SELECT {columns} FROM {table}"))?;
                let mut rows = get.query([])?;
                while let Some(r) = rows.next()? {
                    let mut v = (0..n)
                        .map(|i| r.get::<_, Value>(i))
                        .collect::<rusqlite::Result<Vec<_>>>()?;
                    if change(&mut v) {
                        put.execute(rusqlite::params_from_iter(v))?;
                    }
                }
                Ok(())
            };
        let add = |v: &mut Value, n: u32| {
            if let Value::Integer(i) = v {
                *i += n as i64;
            }
        };
        let station = |v: &mut Value| {
            if let Value::Integer(i) = v {
                *i = map[*i as usize] as i64;
            }
        };
        let days = |v: &mut Value| {
            if let Value::Integer(i) = v {
                *i = shift(*i as u32, o.start_day) as i64;
            }
            *v != Value::Integer(0)
        };
        copy(
            "lines",
            "line_idx, line_id, short_name, long_name, mode, color, text_color, sort_order, \
             replacement, network, reservation",
            &|v| {
                add(&mut v[0], o.line);
                true
            },
        )?;
        copy(
            "stations",
            if has_column(src, "stations", "city")? {
                "station_idx, stop_id, name, lat, lon, navigo, city"
            } else {
                "station_idx, stop_id, name, lat, lon, navigo"
            },
            &|v| {
                station(&mut v[0]);
                // Une gare commune garde le nom et le forfait du socle.
                !matches!(v[0], Value::Integer(i) if i < n_base as i64)
            },
        )?;
        copy("station_areas", "stop_id, station_idx", &|v| {
            station(&mut v[1]);
            true
        })?;
        if has_table(src, "stop_points")? {
            copy("stop_points", "station_idx, stop_id", &|v| {
                station(&mut v[0]);
                true
            })?;
        }
        copy("station_lines", "station_idx, line_idx", &|v| {
            station(&mut v[0]);
            add(&mut v[1], o.line);
            true
        })?;
        if has_table(src, "sea_lines")? {
            copy("sea_lines", "line_idx", &|v| {
                add(&mut v[0], o.line);
                true
            })?;
        }
        if has_table(src, "step_free")? {
            copy("step_free", "station_idx, line_idx, ok", &|v| {
                station(&mut v[0]);
                add(&mut v[1], o.line);
                true
            })?;
        }
        copy("line_shapes", "line_idx, seq, polyline", &|v| {
            add(&mut v[0], o.line);
            true
        })?;
        copy("quays", "station_idx, line_idx, lat, lon", &|v| {
            station(&mut v[0]);
            add(&mut v[1], o.line);
            true
        })?;
        copy("trip_ids", "trip, days, trip_id", &|v| {
            add(&mut v[0], o.trip);
            days(&mut v[1])
        })?;
        copy("train_numbers", "trip, days, number", &|v| {
            add(&mut v[0], o.trip);
            days(&mut v[1])
        })?;
    }
    for (k, v) in [
        ("dataset_id", format!("{dataset_id:016x}")),
        ("source", sources.join(" ; ")),
    ] {
        tx.execute("UPDATE meta SET value = ?2 WHERE key = ?1", [k, &v])?;
    }
    tx.execute_batch("INSERT INTO stations_fts(stations_fts) VALUES ('rebuild');")?;
    tx.commit()?;
    Ok(())
}

fn meta(db: &Connection, key: &str) -> Result<String> {
    Ok(db.query_row("SELECT value FROM meta WHERE key = ?1", [key], |r| r.get(0))?)
}
