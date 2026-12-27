//! Tracé réel des trains et des bateaux entre deux arrêts, quand le réseau n'en publie pas :
//! la SNCF ne donne que ses gares, plusieurs réseaux deux points par traversée.
//!
//! `traces.bin.zst` contient les voies ferrées et les lignes de bateau d'OpenStreetMap
//! (© les contributeurs d'OpenStreetMap, ODbL), simplifiées à quelques mètres. Le tracé
//! est le chemin le plus court sur ces voies ; sans chemin vraisemblable, la ligne droite reste.
//! Voir `examples/traces.rs` et `.github/workflows/traces.yml` pour le refaire.

use anyhow::{Context, Result, ensure};
use carbogo_core::distance_m;
use carbogo_raptor::format::Mode;
use std::cmp::{Ordering, Reverse};
use std::collections::{BinaryHeap, HashMap};
use std::sync::LazyLock;

/// Point en degrés (lat, lon), et en pas de [`SCALE`].
pub type Point = (f64, f64);
pub type Step = (i32, i32);

/// Pas des points : 1e-5 degré, environ un mètre.
pub const SCALE: f64 = 1e5;
/// Ligne à grande vitesse.
pub const HIGH_SPEED: u8 = 1;
/// Voie sans caténaire.
pub const DIESEL: u8 = 2;
/// Ligne secondaire.
pub const BRANCH: u8 = 4;
/// Ligne de bateau.
pub const FERRY: u8 = 8;

/// Cases de l'index : 0,01°, plus grand que [`SNAP_M`].
const CELL: i32 = 1000;
/// Distance maximale entre un arrêt et sa voie.
const SNAP_M: f64 = 500.0;
/// Un mètre d'écart à l'arrêt coûte autant que cinq le long des voies.
const SNAP_COST: f64 = 5.0;

/// Voie entre deux aiguillages (ou deux bouts), en pas (lat, lon).
#[derive(Debug, Clone, PartialEq)]
pub struct Track {
    pub flags: u8,
    pub points: Vec<Step>,
}

/// Ce qui circule : chaque genre préfère d'autres voies.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum Kind {
    Tgv,
    Train,
    Boat,
}

impl Kind {
    pub fn of(mode: Mode) -> Option<Kind> {
        match mode {
            Mode::Tgv => Some(Kind::Tgv),
            Mode::Ter | Mode::Intercites | Mode::Transilien | Mode::Rer => Some(Kind::Train),
            Mode::Bateau => Some(Kind::Boat),
            _ => None,
        }
    }

    /// Coût d'un mètre de voie ; `None` : ne passe pas là.
    fn cost(self, flags: u8) -> Option<f64> {
        if (self == Kind::Boat) != (flags & FERRY != 0) {
            return None;
        }
        Some(match self {
            Kind::Boat => 1.0,
            Kind::Tgv if flags & HIGH_SPEED != 0 => 0.6,
            Kind::Tgv if flags & DIESEL != 0 => 2.0,
            Kind::Train if flags & HIGH_SPEED != 0 => 1.4,
            _ if flags & BRANCH != 0 => 1.2,
            _ => 1.0,
        })
    }

    /// Le coût le plus bas, pour estimer ce qui reste à parcourir.
    fn least(self) -> f64 {
        if self == Kind::Tgv { 0.6 } else { 1.0 }
    }
}

struct Edge {
    flags: u8,
    points: Vec<Point>,
    /// Distance depuis le premier point, à chaque point.
    along: Vec<f64>,
    nodes: [u32; 2],
}

impl Edge {
    fn len(&self) -> f64 {
        *self.along.last().unwrap_or(&0.0)
    }
}

pub struct Tracks {
    edges: Vec<Edge>,
    /// Coordonnées de chaque nœud, et tronçons qui en partent : `2 × tronçon + sens`.
    nodes: Vec<Point>,
    out: Vec<Vec<u32>>,
    cells: HashMap<Step, Vec<u32>>,
}

static TRACKS: LazyLock<Tracks> = LazyLock::new(|| {
    let raw = zstd::decode_all(&include_bytes!("traces.bin.zst")[..]).expect("traces.bin.zst");
    Tracks::new(decode(&raw).expect("traces.bin.zst"))
});

/// Tracé entre deux arrêts consécutifs, extrémités comprises.
pub fn between(kind: Kind, a: Point, b: Point) -> Option<Vec<Point>> {
    TRACKS.between(kind, a, b)
}

/// Arrêt posé sur un tronçon : distance le long du tronçon et coût de l'écart.
#[derive(Clone, Copy)]
struct Snap {
    edge: u32,
    at: f64,
    cost: f64,
}

/// File de Dijkstra : le plus petit total d'abord.
#[derive(PartialEq)]
struct Next(f64, u32);
impl Eq for Next {}
impl PartialOrd for Next {
    fn partial_cmp(&self, other: &Self) -> Option<Ordering> {
        Some(self.cmp(other))
    }
}
impl Ord for Next {
    fn cmp(&self, other: &Self) -> Ordering {
        self.0.total_cmp(&other.0).then(self.1.cmp(&other.1))
    }
}

impl Tracks {
    pub fn new(tracks: Vec<Track>) -> Tracks {
        let mut ids: HashMap<Step, u32> = HashMap::new();
        let (mut nodes, mut out) = (Vec::new(), Vec::<Vec<u32>>::new());
        let mut edges: Vec<Edge> = Vec::new();
        let mut cells: HashMap<Step, Vec<u32>> = HashMap::new();
        for t in tracks {
            let (Some(&first), Some(&last)) = (t.points.first(), t.points.last()) else {
                continue;
            };
            let e = edges.len() as u32;
            let ends = [first, last].map(|p| {
                *ids.entry(p).or_insert_with(|| {
                    nodes.push(degrees(p));
                    out.push(Vec::new());
                    nodes.len() as u32 - 1
                })
            });
            out[ends[0] as usize].push(2 * e);
            out[ends[1] as usize].push(2 * e + 1);
            for w in t.points.windows(2) {
                let span = |a: i32, b: i32| a.min(b).div_euclid(CELL)..=a.max(b).div_euclid(CELL);
                for y in span(w[0].0, w[1].0) {
                    for x in span(w[0].1, w[1].1) {
                        let cell = cells.entry((y, x)).or_default();
                        if cell.last() != Some(&e) {
                            cell.push(e);
                        }
                    }
                }
            }
            let points: Vec<Point> = t.points.iter().map(|&p| degrees(p)).collect();
            let mut along = vec![0.0];
            for w in points.windows(2) {
                along.push(along[along.len() - 1] + distance_m(w[0], w[1]));
            }
            edges.push(Edge {
                flags: t.flags,
                points,
                along,
                nodes: ends,
            });
        }
        Tracks {
            edges,
            nodes,
            out,
            cells,
        }
    }

    fn snap(&self, kind: Kind, p: Point) -> Vec<Snap> {
        let (y, x) = (
            ((p.0 * SCALE) as i32).div_euclid(CELL),
            ((p.1 * SCALE) as i32).div_euclid(CELL),
        );
        let mut near: Vec<u32> = (y - 1..=y + 1)
            .flat_map(|y| (x - 1..=x + 1).map(move |x| (y, x)))
            .filter_map(|c| self.cells.get(&c))
            .flatten()
            .copied()
            .collect();
        near.sort_unstable();
        near.dedup();
        near.into_iter()
            .filter(|&e| kind.cost(self.edges[e as usize].flags).is_some())
            .filter_map(|edge| {
                let e = &self.edges[edge as usize];
                let (d, at) = e
                    .points
                    .windows(2)
                    .zip(&e.along)
                    .map(|(w, &from)| {
                        let q = nearest(p, w[0], w[1]);
                        (distance_m(p, q), from + distance_m(w[0], q))
                    })
                    .min_by(|a, b| a.0.total_cmp(&b.0))?;
                (d <= SNAP_M).then_some(Snap {
                    edge,
                    at: at.min(e.len()),
                    cost: d * SNAP_COST,
                })
            })
            .collect()
    }

    pub fn between(&self, kind: Kind, a: Point, b: Point) -> Option<Vec<Point>> {
        let direct = distance_m(a, b);
        let (from, to) = (self.snap(kind, a), self.snap(kind, b));
        if from.is_empty() || to.is_empty() {
            return None;
        }
        // Un trajet bien plus long que la ligne droite n'est pas le bon.
        let limit = direct * 2.5 + 3000.0;
        let weight = |e: u32| kind.cost(self.edges[e as usize].flags).unwrap_or(f64::MAX);
        let len = |e: u32| self.edges[e as usize].len();
        let mut ends: HashMap<u32, Vec<Snap>> = HashMap::new();
        for s in &to {
            ends.entry(s.edge).or_default().push(*s);
        }
        // État : tronçon parcouru dans un sens jusqu'à son bout. Un train ne rebrousse pas
        // chemin entre deux arrêts : le sens compte à chaque aiguillage.
        let mut best: HashMap<u32, (f64, Option<u32>)> = HashMap::new();
        let mut queue = BinaryHeap::new();
        let rest = |s: u32| {
            let e = &self.edges[(s / 2) as usize];
            distance_m(self.nodes[e.nodes[1 - (s % 2) as usize] as usize], b) * kind.least()
        };
        // Arrivée : coût total, dernier état traversé avant, départ si même tronçon, arrivée.
        let mut goal: Option<(f64, Option<u32>, Snap, u32)> = None;
        let mut start: HashMap<u32, Snap> = HashMap::new();
        for s in &from {
            for dir in 0..2u32 {
                let state = 2 * s.edge + dir;
                let left = if dir == 0 { len(s.edge) - s.at } else { s.at };
                let cost = s.cost + left * weight(s.edge);
                best.insert(state, (cost, None));
                start.insert(state, *s);
                queue.push(Reverse(Next(cost + rest(state), state)));
            }
            for end in ends.get(&s.edge).into_iter().flatten() {
                let cost = s.cost + end.cost + (end.at - s.at).abs() * weight(s.edge);
                let dir = u32::from(end.at < s.at);
                if goal.as_ref().is_none_or(|g| cost < g.0) {
                    goal = Some((cost, None, *end, 2 * s.edge + dir));
                }
            }
        }
        while let Some(Reverse(Next(total, state))) = queue.pop() {
            if goal.as_ref().is_some_and(|g| total >= g.0) || total > limit * 2.0 {
                break;
            }
            let (cost, _) = best[&state];
            if total > cost + rest(state) + 1e-6 {
                continue;
            }
            let edge = &self.edges[(state / 2) as usize];
            let node = edge.nodes[1 - (state % 2) as usize];
            let heading = self.heading(state, true);
            for &next in &self.out[node as usize] {
                if next / 2 == state / 2
                    || kind.cost(self.edges[(next / 2) as usize].flags).is_none()
                {
                    continue;
                }
                let turn = self.heading(next, false);
                // Demi-tour sur un aiguillage. Un bateau tourne où il veut.
                if kind != Kind::Boat && heading.0 * turn.0 + heading.1 * turn.1 <= 0.0 {
                    continue;
                }
                let (e, w) = (next / 2, weight(next / 2));
                for end in ends.get(&e).into_iter().flatten() {
                    let run = if next % 2 == 0 {
                        end.at
                    } else {
                        len(e) - end.at
                    };
                    let c = cost + run * w + end.cost;
                    if goal.as_ref().is_none_or(|g| c < g.0) {
                        goal = Some((c, Some(state), *end, next));
                    }
                }
                let c = cost + len(e) * w;
                if best.get(&next).is_none_or(|b| c < b.0) {
                    best.insert(next, (c, Some(state)));
                    start.remove(&next);
                    queue.push(Reverse(Next(c + rest(next), next)));
                }
            }
        }
        let (_, mut previous, end, last) = goal?;
        let mut states = vec![last];
        while let Some(s) = previous {
            states.push(s);
            previous = best[&s].1;
        }
        states.reverse();
        let first = if states.len() == 1 {
            // Même tronçon : le départ le mieux placé de ce tronçon.
            *from.iter().find(|s| s.edge == last / 2)?
        } else {
            start[&states[0]]
        };
        let mut path = vec![a];
        let count = states.len();
        for (i, &s) in states.iter().enumerate() {
            let e = &self.edges[(s / 2) as usize];
            let forward = s % 2 == 0;
            let mut enter = if forward { 0.0 } else { e.len() };
            let mut leave = e.len() - enter;
            if i == 0 {
                enter = first.at;
            }
            if i + 1 == count {
                leave = end.at;
            }
            path.push(e.point(enter));
            let inside = |d: f64| d > enter.min(leave) && d < enter.max(leave);
            let mut between: Vec<Point> = (0..e.points.len())
                .filter(|&k| inside(e.along[k]))
                .map(|k| e.points[k])
                .collect();
            if !forward {
                between.reverse();
            }
            path.extend(between);
            path.push(e.point(leave));
        }
        path.push(b);
        path.dedup();
        let length: f64 = path.windows(2).map(|w| distance_m(w[0], w[1])).sum();
        // L'arrêt n'est pas sur la voie : le tracé va d'une voie à l'autre, sans crochet au quai.
        if path.len() > 3 {
            path.remove(0);
            path.pop();
        }
        (length <= limit).then_some(path)
    }

    /// Direction au bout (`end`) ou au début d'un tronçon parcouru dans un sens.
    fn heading(&self, state: u32, end: bool) -> Point {
        let p = &self.edges[(state / 2) as usize].points;
        let forward = state.is_multiple_of(2);
        let n = p.len();
        let (a, b) = match (forward, end) {
            (true, true) => (p[n - 2], p[n - 1]),
            (true, false) => (p[0], p[1]),
            (false, true) => (p[1], p[0]),
            (false, false) => (p[n - 1], p[n - 2]),
        };
        (b.0 - a.0, (b.1 - a.1) * a.0.to_radians().cos())
    }
}

impl Edge {
    fn point(&self, at: f64) -> Point {
        let i = self
            .along
            .partition_point(|&d| d <= at)
            .clamp(1, self.points.len() - 1);
        let (a, b) = (self.points[i - 1], self.points[i]);
        let span = self.along[i] - self.along[i - 1];
        let t = if span > 0.0 {
            ((at - self.along[i - 1]) / span).clamp(0.0, 1.0)
        } else {
            0.0
        };
        (a.0 + (b.0 - a.0) * t, a.1 + (b.1 - a.1) * t)
    }
}

fn degrees(p: Step) -> Point {
    (p.0 as f64 / SCALE, p.1 as f64 / SCALE)
}

/// Point du segment [a, b] le plus proche de `p`.
fn nearest(p: Point, a: Point, b: Point) -> Point {
    let k = p.0.to_radians().cos();
    let (dy, dx) = (b.0 - a.0, (b.1 - a.1) * k);
    let n = dy * dy + dx * dx;
    if n == 0.0 {
        return a;
    }
    let t = (((p.0 - a.0) * dy + (p.1 - a.1) * k * dx) / n).clamp(0.0, 1.0);
    (a.0 + (b.0 - a.0) * t, a.1 + (b.1 - a.1) * t)
}

/// Points voisins d'un point, avec la nature de la voie qui y mène.
type Links = HashMap<Step, Vec<(Step, u8)>>;

/// Voies d'OpenStreetMap coupées à chaque aiguillage, voies bout à bout réunies.
pub fn assemble(ways: &[Track]) -> Vec<Track> {
    // Voisins de chaque point : deux de même nature, on continue ; sinon, on coupe.
    let mut links: Links = HashMap::new();
    for w in ways {
        for s in w.points.windows(2).filter(|s| s[0] != s[1]) {
            for (a, b) in [(s[0], s[1]), (s[1], s[0])] {
                let l = links.entry(a).or_default();
                if !l.contains(&(b, w.flags)) {
                    l.push((b, w.flags));
                }
            }
        }
    }
    let inner = |p: &Step| {
        let l = &links[p];
        l.len() == 2 && l[0].1 == l[1].1
    };
    let mut ends: Vec<_> = links.keys().filter(|p| !inner(p)).copied().collect();
    ends.sort_unstable();
    let mut out = Vec::new();
    for a in ends {
        for &(mut p, flags) in &links[&a] {
            let mut points = vec![a, p];
            while inner(&p) {
                let before = points[points.len() - 2];
                let l = &links[&p];
                p = if l[0].0 == before { l[1].0 } else { l[0].0 };
                points.push(p);
            }
            // Chaque voie est trouvée par ses deux bouts : une seule fois suffit.
            if points[0] < p || (points[0] == p && points[1] <= points[points.len() - 2]) {
                out.push(Track { flags, points });
            }
        }
    }
    out.sort_by(|a, b| a.points.cmp(&b.points));
    out
}

fn put(out: &mut Vec<u8>, v: i32) {
    let mut v = ((v << 1) ^ (v >> 31)) as u32;
    while v > 127 {
        out.push((v & 127) as u8 | 128);
        v >>= 7;
    }
    out.push(v as u8);
}

/// Nombre de points puis nature de chaque voie, et les points en écarts successifs.
pub fn encode(tracks: &[Track]) -> Vec<u8> {
    let mut out = Vec::new();
    let mut last = (0, 0);
    for t in tracks {
        put(&mut out, t.points.len() as i32);
        out.push(t.flags);
        for &p in &t.points {
            put(&mut out, p.0 - last.0);
            put(&mut out, p.1 - last.1);
            last = p;
        }
    }
    out
}

pub fn decode(raw: &[u8]) -> Result<Vec<Track>> {
    let mut at = 0;
    let mut byte = || -> Result<u8> {
        at += 1;
        raw.get(at - 1).copied().context("fichier coupé")
    };
    let mut out = Vec::new();
    let mut last = (0i32, 0i32);
    let get = |byte: &mut dyn FnMut() -> Result<u8>| -> Result<i32> {
        let (mut v, mut shift) = (0u32, 0);
        loop {
            let b = byte()?;
            v |= ((b & 127) as u32) << shift;
            if b < 128 {
                return Ok((v >> 1) as i32 ^ -((v & 1) as i32));
            }
            shift += 7;
            ensure!(shift < 35, "nombre trop long");
        }
    };
    while let Ok(n) = get(&mut byte) {
        ensure!(n >= 2, "voie sans longueur");
        let flags = byte()?;
        let mut points = Vec::with_capacity(n as usize);
        for _ in 0..n {
            last = (last.0 + get(&mut byte)?, last.1 + get(&mut byte)?);
            points.push(last);
        }
        out.push(Track { flags, points });
    }
    Ok(out)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn track(flags: u8, points: &[Step]) -> Track {
        Track {
            flags,
            points: points.to_vec(),
        }
    }

    #[test]
    fn aller_et_retour_du_fichier() {
        let t = vec![
            track(HIGH_SPEED, &[(4_800_000, 230_000), (4_800_100, 229_000)]),
            track(
                FERRY,
                &[
                    (4_700_000, -160_000),
                    (4_700_010, -160_500),
                    (4_699_000, -161_000),
                ],
            ),
        ];
        assert_eq!(decode(&encode(&t)).unwrap(), t);
        assert!(decode(&encode(&t)[..12]).is_err());
    }

    #[test]
    fn voies_reunies_entre_deux_aiguillages() {
        // Deux voies bout à bout, puis une bifurcation.
        let ways = [
            track(0, &[(0, 0), (0, 100)]),
            track(0, &[(0, 100), (0, 200), (0, 300)]),
            track(0, &[(0, 300), (0, 400)]),
            track(0, &[(0, 300), (50, 400)]),
        ];
        let t = assemble(&ways);
        assert_eq!(t.len(), 3);
        assert_eq!(t[0].points, [(0, 0), (0, 100), (0, 200), (0, 300)]);
    }

    #[test]
    fn le_train_suit_la_voie_sans_rebrousser() {
        // Une boucle vers le nord relie les deux gares ; un raccourci demanderait un demi-tour.
        let north = [
            (4_700_000, 200_000),
            (4_702_000, 201_000),
            (4_702_000, 204_000),
            (4_700_000, 205_000),
        ];
        let tracks = Tracks::new(assemble(&[
            track(0, &north),
            track(FERRY, &[(4_700_000, 200_000), (4_700_000, 205_000)]),
        ]));
        let (a, b) = ((47.0, 2.0), (47.0, 2.05));
        let path = tracks.between(Kind::Train, a, b).unwrap();
        assert!(path.iter().any(|p| p.0 > 47.019), "{path:?}");
        let boat = tracks.between(Kind::Boat, a, b).unwrap();
        assert!(boat.iter().all(|p| p.0 < 47.001), "{boat:?}");
        // Trop loin de toute voie : ligne droite.
        assert!(tracks.between(Kind::Train, (46.0, 2.0), b).is_none());

        // Embranchement en « Y » : de la branche au nord-est vers celle au sud-est, il
        // faudrait rebrousser au point de jonction.
        let tracks = Tracks::new(assemble(&[
            track(0, &[(4_700_000, 200_000), (4_700_000, 201_000)]),
            track(0, &[(4_700_000, 201_000), (4_700_800, 203_000)]),
            track(0, &[(4_700_000, 201_000), (4_699_200, 203_000)]),
        ]));
        let (up, down) = ((47.008, 2.03), (46.992, 2.03));
        assert!(tracks.between(Kind::Train, up, down).is_none());
        assert!(tracks.between(Kind::Train, (47.0, 2.0), down).is_some());
    }

    #[test]
    fn traces_livres_avec_le_programme() {
        let length = |p: &[Point]| p.windows(2).map(|w| distance_m(w[0], w[1])).sum::<f64>();
        // Paris Gare de Lyon à Lyon Part-Dieu : par la ligne à grande vitesse (427 km), pas
        // par Dijon (512 km).
        let (paris, lyon) = ((48.8443, 2.3743), (45.7605, 4.8596));
        let tgv = between(Kind::Tgv, paris, lyon).unwrap();
        assert!((415e3..440e3).contains(&length(&tgv)), "{}", length(&tgv));
        assert!(length(&between(Kind::Train, paris, lyon).unwrap()) > 480e3);
        // Navibus N1, à Nantes : la Loire tourne entre la gare maritime et Trentemoult.
        let boat = between(Kind::Boat, (47.2056, -1.5731), (47.1939, -1.5881)).unwrap();
        assert!(boat.len() > 5, "{boat:?}");
    }
}
