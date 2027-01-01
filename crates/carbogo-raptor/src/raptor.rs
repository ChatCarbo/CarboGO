//! Algorithme RAPTOR (Delling, Pajor, Werneck, Microsoft Research, 2012).
//!
//! Le calcul se fait par tours : le tour `k` donne la meilleure heure
//! d'arrivée à chaque arrêt avec au plus `k` véhicules. On obtient ainsi
//! directement le front de Pareto « heure d'arrivée × correspondances ».
//!
//! Les évitements (lignes, modes, gares) sont des masques de bits consultés
//! pendant le balayage : une route masquée n'est jamais parcourue, et une gare
//! masquée ne permet ni de monter, ni de descendre, ni de marcher depuis ou vers
//! elle. Une course qui la dessert est coupée à cet arrêt : on ne peut pas y
//! rester à bord pour la traverser. Une gare traversée sans arrêt n'apparaît pas
//! dans les motifs GTFS : son évitement physique n'est pas garanti.
//!
//! Restrictions GTFS : la montée n'a lieu qu'aux positions où `pickup_type`
//! l'autorise, la descente qu'aux positions où `drop_off_type` l'autorise (les
//! autres arrêts restent traversés).
//!
//! Jours de service : une course peut appartenir à la veille (après minuit,
//! horaires au-delà de 24 h), au jour de la requête, ou au lendemain si elle part
//! moins de `NEXT_DAY_HORIZON` minutes après l'heure demandée. Chaque jour garde
//! sa propre course courante pendant le balayage d'une route, car des courses de
//! jours différents peuvent se dépasser.
//!
//! Correspondances à pied : une seule à la fois entre deux véhicules (pas de
//! chaîne A → B → C) ; le constructeur fournit les liens directs nécessaires
//! (transfers.txt et arrêts d'une même gare). Changer de véhicule au même arrêt
//! prend aussi du temps (`SAME_STOP_CHANGE`), jamais avant le premier véhicule.
//!
//! D'un train à un autre, il faut plus de temps ([`min_change`]), au même arrêt comme à
//! pied dans la gare : une grande gare n'est souvent qu'un seul arrêt dans les horaires, et
//! ces minutes valent alors d'un quai à l'autre. Le temps dépend du véhicule quitté et du
//! suivant : les heures sont donc gardées par arrêt et par famille de véhicules ([`Slots`]).

use crate::format::{MAX_DAYS, Mode, Timetable};
use crate::reverse::Limits;
use std::collections::{HashMap, HashSet};

pub const UNREACHED: u32 = u32::MAX;
/// Les courses du lendemain sont prises si elles partent moins de 4 h après
/// l'heure de départ demandée (par exemple à 0 h 15 pour une recherche à 23 h 50).
pub const NEXT_DAY_HORIZON: u32 = 240;
/// Décalages de jour de service essayés : veille, jour même, lendemain.
pub(crate) const OFFSETS: [i8; 3] = [-1, 0, 1];
/// Correspondances au plus, quelle que soit la requête.
pub const MAX_TRANSFERS: usize = 32;

/// Minutes pour passer d'un véhicule à un autre au même arrêt. Les horaires sont
/// arrondis à la minute, et transfers.txt ne dit rien d'un changement sur place.
pub const SAME_STOP_CHANGE: u32 = 2;
/// Au moins, entre deux trains de banlieue (RER, Transilien). Le calculateur d'Île-de-France
/// Mobilités ne descend jamais sous ces 4 min.
pub const SUBURBAN_CHANGE: u32 = 4;
/// Au moins, entre deux trains dont l'un est un TER, un Intercités ou un TGV.
pub const TRAIN_CHANGE: u32 = 5;

/// Famille d'un véhicule, pour le temps de changement.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
#[repr(u8)]
pub enum Family {
    /// Métro, tram, bus, car, câble, bateau.
    Urban = 0,
    /// RER, Transilien.
    Suburban = 1,
    /// TER, Intercités, TGV.
    Train = 2,
}

impl Family {
    const ALL: [Family; 3] = [Family::Urban, Family::Suburban, Family::Train];

    pub fn of(mode: Option<Mode>) -> Self {
        match mode {
            Some(Mode::Rer | Mode::Transilien) => Family::Suburban,
            Some(Mode::Ter | Mode::Intercites | Mode::Tgv) => Family::Train,
            _ => Family::Urban,
        }
    }
}

/// Minutes au moins entre deux trains, même en marchant d'un arrêt à l'autre ; 0 si l'un des
/// deux n'est pas un train.
#[inline]
pub fn min_change(from: Family, to: Family) -> u32 {
    match (from, to) {
        (Family::Urban, _) | (_, Family::Urban) => 0,
        (Family::Suburban, Family::Suburban) => SUBURBAN_CHANGE,
        _ => TRAIN_CHANGE,
    }
}

/// Minutes pour changer de véhicule au même arrêt.
#[inline]
pub(crate) fn same_stop_change(from: Family, to: Family) -> u32 {
    min_change(from, to).max(SAME_STOP_CHANGE)
}

/// Une case par arrêt et par famille de véhicules qui le dessert : presque toujours une seule
/// par arrêt, donc à peine plus de mémoire qu'une case par arrêt.
#[derive(Debug, Clone)]
pub(crate) struct Slots {
    /// Première case de chaque arrêt, et nombre total de cases.
    first: Vec<u32>,
    /// Familles présentes à l'arrêt, un bit chacune ; jamais vide.
    present: Vec<u8>,
}

impl Slots {
    pub(crate) fn new(tt: &Timetable) -> Self {
        let mut present = vec![0u8; tt.n_stops()];
        for r in 0..tt.n_routes() {
            let bit = 1 << Family::of(tt.route_mode(r)) as u8;
            for &s in tt.route_stops(r) {
                present[s as usize] |= bit;
            }
        }
        let mut first = Vec::with_capacity(present.len() + 1);
        let mut n = 0;
        for p in &mut present {
            // Arrêt sans véhicule : on peut encore y passer à pied.
            *p = (*p).max(1);
            first.push(n);
            n += p.count_ones();
        }
        first.push(n);
        Slots { first, present }
    }

    pub(crate) fn len(&self) -> usize {
        self.first[self.first.len() - 1] as usize
    }

    /// Case de l'arrêt `s` pour la famille `f`, qui doit le desservir.
    #[inline]
    pub(crate) fn at(&self, s: usize, f: Family) -> usize {
        let before = self.present[s] & ((1 << f as u8) - 1);
        self.first[s] as usize + before.count_ones() as usize
    }

    /// Cases de l'arrêt `s`, avec leur famille.
    #[inline]
    pub(crate) fn of(&self, s: usize) -> impl Iterator<Item = (usize, Family)> + use<> {
        let mut left = self.present[s];
        let mut slot = self.first[s] as usize;
        std::iter::from_fn(move || {
            let family = *Family::ALL.get(left.trailing_zeros() as usize)?;
            left &= left - 1;
            slot += 1;
            Some((slot - 1, family))
        })
    }
}

/// [`Query::walk_pct`] à l'allure du paquet horaires (4,5 km/h).
pub const NORMAL_WALK: u32 = 100;

/// Minutes d'une correspondance à pied du paquet, à l'allure demandée, arrondies au-dessus.
#[inline]
pub(crate) fn at_pace(minutes: u32, walk_pct: u32) -> u32 {
    minutes.saturating_mul(walk_pct).div_ceil(NORMAL_WALK)
}

/// Ensemble de bits de taille fixe.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct BitSet {
    words: Vec<u64>,
}

impl BitSet {
    pub fn new(n: usize) -> Self {
        BitSet {
            words: vec![0; n.div_ceil(64)],
        }
    }
    #[inline]
    pub fn get(&self, i: usize) -> bool {
        self.words[i / 64] >> (i % 64) & 1 != 0
    }
    #[inline]
    pub fn set(&mut self, i: usize) {
        self.words[i / 64] |= 1 << (i % 64);
    }
    pub fn clear_all(&mut self) {
        self.words.iter_mut().for_each(|w| *w = 0);
    }
    /// Rangs des bits à 1, en ordre croissant.
    pub fn ones(&self) -> impl Iterator<Item = usize> + '_ {
        self.words.iter().enumerate().flat_map(|(i, &word)| {
            std::iter::successors((word != 0).then_some(word), |w| {
                let w = w & (w - 1);
                (w != 0).then_some(w)
            })
            .map(move |w| i * 64 + w.trailing_zeros() as usize)
        })
    }
    pub fn is_empty(&self) -> bool {
        self.words.iter().all(|&w| w == 0)
    }
}

/// Tronçon d'une ligne touché par une perturbation, dans un sens : de la gare `from` vers
/// la gare `to` (indices `station_idx`).
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub struct Section {
    pub line: u32,
    pub from: u32,
    pub to: u32,
    /// `false` : trafic interrompu, aucun véhicule ne parcourt le tronçon. `true` : ligne
    /// déviée, on reste à bord d'un bout à l'autre, mais les arrêts situés entre les deux
    /// gares ne sont pas desservis.
    pub through: bool,
}

/// Effet des tronçons touchés sur une route, position par position.
#[derive(Debug, Clone)]
struct Closed {
    /// Le véhicule ne va pas de cette position à la suivante.
    cut: BitSet,
    /// Ni montée ni descente à cette position.
    skip: BitSet,
}

impl Closed {
    fn none(positions: usize) -> Self {
        Closed {
            cut: BitSet::new(positions),
            skip: BitSet::new(positions),
        }
    }
}

/// Ce qu'il faut éviter pendant une recherche.
#[derive(Debug, Clone)]
pub struct Avoid {
    routes: BitSet,
    stops: BitSet,
    /// Courses supprimées par le réseau : (rang global dans le paquet, jour de service).
    trips: HashSet<(u32, u32)>,
    /// Routes dont un tronçon est interrompu ou dévié.
    closed: HashMap<u32, Closed>,
}

impl Avoid {
    /// Rien à éviter.
    pub fn none(tt: &Timetable) -> Self {
        Avoid {
            routes: BitSet::new(tt.n_routes()),
            stops: BitSet::new(tt.n_stops()),
            trips: HashSet::new(),
            closed: HashMap::new(),
        }
    }

    /// `lines` : indices `line_idx` ; `stations` : indices `station_idx` de `network.sqlite`.
    pub fn new(tt: &Timetable, lines: &[u32], modes: &[Mode], stations: &[u32]) -> Self {
        let mut a = Avoid::none(tt);
        let lines: HashSet<u32> = lines.iter().copied().collect();
        for r in 0..tt.n_routes() {
            let line = tt.route_line[r];
            if lines.contains(&line) || tt.route_mode(r).is_some_and(|m| modes.contains(&m)) {
                a.routes.set(r);
            }
        }
        for (s, station) in tt.stop_station.iter().enumerate() {
            if stations.contains(station) {
                a.stops.set(s);
            }
        }
        a
    }

    pub fn avoid_route(&mut self, r: usize) {
        self.routes.set(r);
    }

    /// Écarte des courses, chacune pour un jour de service : (rang global, jour du paquet).
    pub fn avoid_trips(&mut self, trips: impl IntoIterator<Item = (u32, u32)>) {
        self.trips.extend(trips);
    }

    /// Écarte des tronçons de ligne interrompus ou déviés ; le reste de la ligne reste proposé.
    ///
    /// L'ordre des gares vient des routes de la ligne qui passent par les deux bouts. Il sert
    /// aussi aux routes plus courtes ou qui sautent des gares : un train qui va au-delà du
    /// tronçon sans s'arrêter à ses bouts est coupé aussi. Si aucune route ne relie les deux
    /// bouts, les horaires tiennent déjà compte de l'interruption : rien n'est écarté.
    pub fn avoid_sections(&mut self, tt: &Timetable, sections: &[Section]) {
        if sections.is_empty() {
            return;
        }
        let mut routes: HashMap<u32, Vec<usize>> =
            sections.iter().map(|s| (s.line, Vec::new())).collect();
        for (r, line) in tt.route_line.iter().enumerate() {
            if let Some(of_line) = routes.get_mut(line) {
                of_line.push(r);
            }
        }
        for section in sections {
            let of_line = &routes[&section.line];
            for (rank, bounds) in orders(tt, of_line, section) {
                for &r in of_line {
                    self.close(tt, r, &rank, bounds, section.through);
                }
            }
        }
    }

    fn close(
        &mut self,
        tt: &Timetable,
        r: usize,
        rank: &HashMap<u32, usize>,
        (a, b): (usize, usize),
        through: bool,
    ) {
        let ranks: Vec<Option<usize>> = stations(tt, r).map(|s| rank.get(&s).copied()).collect();
        let hit: Vec<usize> = (0..ranks.len())
            .filter(|&p| {
                let next = ranks.get(p + 1).copied().flatten();
                let Some(here) = ranks[p] else { return false };
                if through {
                    // Seulement dans ce sens : le bus de sens inverse suit un autre trajet.
                    let before = p.checked_sub(1).and_then(|q| ranks[q]);
                    let forward =
                        next.is_some_and(|n| n > here) || before.is_some_and(|q| q < here);
                    forward && a < here && here < b
                } else {
                    next.is_some_and(|n| here < n && here.max(a) < n.min(b))
                }
            })
            .collect();
        if hit.is_empty() {
            return;
        }
        let closed = self
            .closed
            .entry(r as u32)
            .or_insert_with(|| Closed::none(ranks.len()));
        for p in hit {
            if through {
                closed.skip.set(p);
            } else {
                closed.cut.set(p);
            }
        }
    }

    /// Interdit de monter et de descendre là où `closed(ligne, gare)` est vrai ; le véhicule
    /// passe quand même, voyageurs à bord.
    pub fn avoid_boarding(&mut self, tt: &Timetable, closed: impl Fn(u32, u32) -> bool) {
        for r in 0..tt.n_routes() {
            let line = tt.route_line[r];
            let n = tt.route_stops(r).len();
            for (p, s) in stations(tt, r).enumerate() {
                if closed(line, s) {
                    self.closed
                        .entry(r as u32)
                        .or_insert_with(|| Closed::none(n))
                        .skip
                        .set(p);
                }
            }
        }
    }

    /// Tronçons touchés de la route `r`, s'il y en a.
    #[inline]
    pub(crate) fn closed_on(&self, r: usize) -> ClosedRoute<'_> {
        ClosedRoute(if self.closed.is_empty() {
            None
        } else {
            self.closed.get(&(r as u32))
        })
    }

    /// La course `k` de la route `r` circule-t-elle le jour `day`, sans être écartée ?
    #[inline]
    pub(crate) fn trip_runs(&self, tt: &Timetable, r: usize, k: usize, day: u32) -> bool {
        tt.trip_runs(r, k, day)
            && !self
                .trips
                .contains(&(tt.route_trips_idx[r] + k as u32, day))
    }

    pub fn route_avoided(&self, r: usize) -> bool {
        self.routes.get(r)
    }

    pub fn stop_avoided(&self, s: usize) -> bool {
        self.stops.get(s)
    }
}

/// Gares d'une route, dans l'ordre de passage.
fn stations<'t>(tt: &'t Timetable, r: usize) -> impl Iterator<Item = u32> + 't {
    let stop_station = tt.stop_station;
    tt.route_stops(r)
        .iter()
        .map(move |&s| stop_station[s as usize])
}

/// Ordre des gares de la ligne autour du tronçon, d'après chaque route `of_line` qui passe par
/// ses deux bouts : rang de chaque gare, et rangs des deux bouts.
fn orders(
    tt: &Timetable,
    of_line: &[usize],
    section: &Section,
) -> Vec<(HashMap<u32, usize>, (usize, usize))> {
    let mut seen: HashSet<Vec<u32>> = HashSet::new();
    let mut out = Vec::new();
    for &reference in of_line {
        let order: Vec<u32> = stations(tt, reference).collect();
        let Some((a, b)) = span(&order, section.from, section.to) else {
            continue;
        };
        if seen.contains(&order) {
            continue;
        }
        let mut rank: HashMap<u32, usize> = HashMap::new();
        for (i, &s) in order.iter().enumerate() {
            // Ligne en boucle : le passage qui est sur le tronçon l'emporte.
            let e = rank.entry(s).or_insert(i);
            if (a..=b).contains(&i) && !(a..=b).contains(e) {
                *e = i;
            }
        }
        seen.insert(order);
        out.push((rank, (a, b)));
    }
    out
}

/// Un véhicule qui dessert `served`, dans cet ordre, emprunte-t-il ce tronçon interrompu ?
pub fn crosses(tt: &Timetable, section: &Section, served: &[u32]) -> bool {
    let of_line: Vec<usize> = (0..tt.n_routes())
        .filter(|&r| tt.route_line[r] == section.line)
        .collect();
    orders(tt, &of_line, section).iter().any(|(rank, (a, b))| {
        served.windows(2).any(|w| {
            matches!((rank.get(&w[0]), rank.get(&w[1])), (Some(x), Some(y))
                if x < y && x.max(a) < y.min(b))
        })
    })
}

/// Positions de `from` puis de `to` plus loin sur la route, au plus près l'une de l'autre.
fn span(order: &[u32], from: u32, to: u32) -> Option<(usize, usize)> {
    let mut start = None;
    let mut best: Option<(usize, usize)> = None;
    for (i, &s) in order.iter().enumerate() {
        if s == to
            && let Some(a) = start
            && best.is_none_or(|(x, y)| i - a < y - x)
        {
            best = Some((a, i));
        }
        if s == from {
            start = Some(i);
        }
    }
    best
}

/// Tronçons touchés d'une route pendant son balayage (voir [`Avoid::avoid_sections`]).
#[derive(Clone, Copy)]
pub(crate) struct ClosedRoute<'a>(Option<&'a Closed>);

impl ClosedRoute<'_> {
    /// Aucun véhicule ne va de la position `p` à la suivante.
    #[inline]
    pub(crate) fn cut_after(self, p: usize) -> bool {
        self.0.is_some_and(|c| c.cut.get(p))
    }

    /// Arrêt non desservi par cette route.
    #[inline]
    pub(crate) fn skipped(self, p: usize) -> bool {
        self.0.is_some_and(|c| c.skip.get(p))
    }
}

/// Requête d'itinéraire, au départ à une heure donnée.
#[derive(Debug, Clone)]
pub struct Query {
    /// Arrêts de départ possibles et minutes de marche pour les atteindre.
    pub origins: Vec<(u32, u32)>,
    /// Arrêts d'arrivée possibles et minutes de marche ensuite jusqu'à la destination.
    pub targets: Vec<(u32, u32)>,
    /// Jour de service (0 = premier jour du paquet).
    pub day: u32,
    /// Heure de départ, en minutes depuis minuit du jour `day`.
    pub depart: u32,
    /// Nombre maximal de correspondances (0 = trajet direct).
    pub max_transfers: u8,
    /// Durée des correspondances à pied, en % de celle du paquet : 100 ([`NORMAL_WALK`]),
    /// plus pour qui marche lentement. `origins` et `targets` sont déjà à la bonne allure.
    pub walk_pct: u32,
}

/// Heure d'arrivée à respecter, pour « Arriver à ».
#[derive(Debug, Clone, Copy)]
pub struct Bound<'l> {
    /// Les trajets arrivés après cette heure ne sont pas cherchés.
    pub deadline: u32,
    /// Heures limites à chaque arrêt pour cette arrivée (voir [`Limits`]) : même
    /// résultat, calcul plus court.
    pub limits: Option<&'l Limits>,
}

impl Bound<'_> {
    pub const NONE: Bound<'static> = Bound {
        deadline: UNREACHED - 1,
        limits: None,
    };

    pub fn by(deadline: u32) -> Self {
        Bound {
            deadline,
            limits: None,
        }
    }
}

/// Une étape d'un trajet. Les heures sont en minutes depuis minuit du jour de la requête.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum Leg {
    /// Marche depuis le point de départ jusqu'au premier arrêt.
    Access { to: u32, minutes: u32 },
    Ride {
        route: u32,
        /// Indice de la course dans la route.
        trip: u32,
        /// Jour de service de la course par rapport à celui de la requête :
        /// -1 veille (après minuit), 0 jour même, +1 lendemain.
        day_offset: i8,
        from: u32,
        to: u32,
        board_pos: u32,
        alight_pos: u32,
        depart: u32,
        arrive: u32,
    },
    /// Correspondance à pied entre deux arrêts.
    Walk { from: u32, to: u32, minutes: u32 },
    /// Marche depuis le dernier arrêt jusqu'à la destination.
    Egress { from: u32, minutes: u32 },
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Journey {
    pub legs: Vec<Leg>,
    /// Heure de départ du point d'origine (à pied compris).
    pub depart: u32,
    /// Heure d'arrivée à destination (à pied compris).
    pub arrive: u32,
    pub transfers: u32,
}

impl Journey {
    pub fn rides(&self) -> impl Iterator<Item = &Leg> {
        self.legs.iter().filter(|l| matches!(l, Leg::Ride { .. }))
    }
}

#[derive(Debug, Clone, Copy)]
enum RideLabel {
    None,
    Origin {
        walk: u32,
    },
    Ride {
        route: u32,
        trip: u32,
        day_offset: i8,
        board_pos: u32,
        alight_pos: u32,
        /// Tour où l'arrêt de montée avait l'heure utilisée pour monter : la
        /// reconstruction repart exactement de ce label.
        board_round: u8,
    },
}

#[derive(Debug, Clone, Copy)]
struct WalkLabel {
    /// Case ([`Slots`]) du véhicule que l'on quitte, et son arrêt.
    slot: u32,
    from: u32,
    minutes: u32,
}

/// Fin d'un trajet au plus tôt, dans un tour.
#[derive(Debug, Clone, Copy)]
struct End {
    arrive: u32,
    stop: u32,
    /// Case du dernier véhicule (ou de l'origine).
    slot: u32,
    /// Marche jusqu'à `stop` depuis un autre arrêt, avant celle qui mène à destination.
    walk: Option<(u32, u32)>,
    egress: u32,
}

/// État réutilisable entre recherches (évite de réallouer à chaque calcul). Les heures sont
/// rangées par case de [`Slots`] : famille du véhicule quitté pour les arrivées (`ride`,
/// `best_ride`), famille du véhicule à prendre pour les montées (`walk`, `best`).
pub struct Raptor<'a> {
    tt: &'a Timetable<'a>,
    slots: Slots,
    /// Par tour : arrivée par un véhicule (ou origine), et heure où l'on peut monter après
    /// une correspondance à pied.
    ride: Vec<Vec<u32>>,
    walk: Vec<Vec<u32>>,
    ride_label: Vec<Vec<RideLabel>>,
    walk_label: Vec<Vec<WalkLabel>>,
    /// Heure à laquelle on peut monter dans un véhicule, tous tours confondus :
    /// arrivée à pied, ou en véhicule, plus le temps de changer.
    best: Vec<u32>,
    /// Meilleure arrivée par un véhicule (ou l'origine), tous tours confondus.
    /// Distincte de `best`, car une arrivée à pied plus tôt n'empêche pas
    /// une correspondance à pied depuis une arrivée en véhicule plus tardive.
    best_ride: Vec<u32>,
    /// `best` avec au plus `k - 1` véhicules, figée au début du tour `k`.
    prev_best: Vec<u32>,
    /// Tour où `best` a été atteint, et sa copie figée avec `prev_best`.
    best_round: Vec<u8>,
    prev_round: Vec<u8>,
    /// Arrêts dont une case vient de s'améliorer.
    marked: BitSet,
    route_from: Vec<u32>,
    routes_touched: Vec<u32>,
}

impl<'a> Raptor<'a> {
    pub fn new(tt: &'a Timetable<'a>) -> Self {
        let slots = Slots::new(tt);
        let n = slots.len();
        Raptor {
            tt,
            slots,
            ride: Vec::new(),
            walk: Vec::new(),
            ride_label: Vec::new(),
            walk_label: Vec::new(),
            best: vec![UNREACHED; n],
            prev_best: vec![UNREACHED; n],
            best_ride: vec![UNREACHED; n],
            best_round: vec![0; n],
            prev_round: vec![0; n],
            marked: BitSet::new(tt.n_stops()),
            route_from: vec![u32::MAX; tt.n_routes()],
            routes_touched: Vec::new(),
        }
    }

    fn reset(&mut self, rounds: usize) {
        let n = self.slots.len();
        while self.ride.len() < rounds {
            self.ride.push(vec![UNREACHED; n]);
            self.walk.push(vec![UNREACHED; n]);
            self.ride_label.push(vec![RideLabel::None; n]);
            self.walk_label.push(vec![
                WalkLabel {
                    slot: 0,
                    from: 0,
                    minutes: 0
                };
                n
            ]);
        }
        for k in 0..rounds {
            self.ride[k].fill(UNREACHED);
            self.walk[k].fill(UNREACHED);
            self.ride_label[k].fill(RideLabel::None);
        }
        self.best.fill(UNREACHED);
        self.best_ride.fill(UNREACHED);
        self.marked.clear_all();
    }

    /// Au tour `k`, heure où l'on peut monter à l'arrêt `s` dans un véhicule de la famille `to`
    /// en restant sur place, et case du véhicule quitté. Aucun délai avant le premier véhicule.
    #[inline]
    fn on_spot(&self, k: usize, s: usize, to: Family) -> (u32, usize) {
        self.slots
            .of(s)
            .map(|(i, from)| {
                let change = if k == 0 {
                    0
                } else {
                    same_stop_change(from, to)
                };
                (self.ride[k][i].saturating_add(change), i)
            })
            .min()
            .unwrap_or((UNREACHED, 0))
    }

    /// Première course du jour de service `day + offset` qu'on peut prendre à la
    /// position `p` de la route `r` à partir de l'heure `t` (minutes, repère du
    /// jour de la requête). Renvoie la course et son départ dans ce repère.
    #[allow(clippy::too_many_arguments)]
    fn earliest_trip(
        &self,
        r: usize,
        p: usize,
        t: u32,
        day: u32,
        offset: i8,
        depart: u32,
        avoid: &Avoid,
    ) -> Option<(u32, u32)> {
        let tt = self.tt;
        let d = day.checked_add_signed(offset as i32)?;
        if d >= tt.header.num_days.min(MAX_DAYS) {
            return None;
        }
        let shift = offset as i64 * 1440;
        let local = t as i64 - shift; // heure dans le repère du jour de service d
        if local > u16::MAX as i64 {
            return None;
        }
        let local = local.max(0) as u32;
        let n_trips = tt.route_n_trips(r);
        // Les départs à la position p sont croissants avec k (pas de dépassement, vérifié à l'ouverture).
        let (mut lo, mut hi) = (0usize, n_trips);
        while lo < hi {
            let mid = (lo + hi) / 2;
            if (tt.departures[tt.time_index(r, mid, p)] as u32) < local {
                lo = mid + 1;
            } else {
                hi = mid;
            }
        }
        for k in lo..n_trips {
            let dep = tt.departures[tt.time_index(r, k, p)] as i64 + shift;
            if offset > 0 && dep > depart as i64 + NEXT_DAY_HORIZON as i64 {
                return None;
            }
            if avoid.trip_runs(tt, r, k, d) {
                return Some((k as u32, dep as u32));
            }
        }
        None
    }

    /// Marche pour monter à l'arrêt `s` dans un véhicule de la famille `to`, atteint au tour
    /// `round` : depuis le départ (tour 0, à l'heure de départ près) ou depuis l'arrêt où l'on
    /// descend. Ne sert qu'à comparer deux arrêts d'un même tour.
    #[inline]
    fn walk_to(&self, round: u8, s: usize, to: Family) -> u32 {
        let k = round as usize;
        let slot = self.slots.at(s, to);
        let (on_spot, _) = self.on_spot(k, s, to);
        if k == 0 {
            on_spot.min(self.walk[0][slot])
        } else if self.walk[k][slot] < on_spot {
            self.walk_label[k][slot].minutes
        } else {
            0
        }
    }

    /// Calcule les trajets Pareto-optimaux (heure d'arrivée × correspondances).
    /// Le premier trajet est celui qui arrive le plus tôt avec le moins de véhicules.
    pub fn route(&mut self, q: &Query, avoid: &Avoid) -> Vec<Journey> {
        self.route_by(q, avoid, Bound::NONE)
    }

    /// Comme [`Raptor::route`], limité aux trajets arrivés au plus tard à
    /// `bound.deadline` : ce qui arrive après n'est pas exploré, le calcul est donc plus
    /// court. Les trajets rendus sont ceux de `route` qui respectent cette heure.
    pub fn route_by(&mut self, q: &Query, avoid: &Avoid, bound: Bound) -> Vec<Journey> {
        let tt = self.tt;
        // Tour 0 = origine, puis 1 tour par véhicule ; borné pour que le tour tienne dans un u8.
        let rounds = (q.max_transfers as usize).min(MAX_TRANSFERS) + 2;
        self.reset(rounds);

        let mut target_walk: Vec<Option<u32>> = vec![None; tt.n_stops()];
        for &(s, w) in &q.targets {
            if !avoid.stop_avoided(s as usize) {
                let e = &mut target_walk[s as usize];
                *e = Some(e.map_or(w, |x| x.min(w)));
            }
        }
        // Heure d'arrivée à battre strictement.
        let limits = bound.limits;
        let mut best_target = bound.deadline.saturating_add(1);
        // Tour 0 : marche jusqu'aux arrêts de départ.
        for &(s, w) in &q.origins {
            let s = s as usize;
            if avoid.stop_avoided(s) {
                continue;
            }
            let t = q.depart + w;
            if t < self.ride[0][self.slots.first[s] as usize]
                && limits.is_none_or(|l| l.origin_ok(tt, s, t, q.walk_pct))
            {
                for (i, _) in self.slots.of(s) {
                    self.ride[0][i] = t;
                    self.ride_label[0][i] = RideLabel::Origin { walk: w };
                    self.best[i] = t;
                    self.best_round[i] = 0;
                    self.best_ride[i] = t;
                }
                self.marked.set(s);
            }
        }
        let mut results: Vec<(usize, End)> = Vec::new();
        if let Some(end) = self.relax_transfers(0, q.walk_pct, avoid, limits, &target_walk)
            && end.arrive < best_target
        {
            best_target = end.arrive;
            results.push((0, end));
        }

        for k in 1..rounds {
            self.prev_best.copy_from_slice(&self.best);
            self.prev_round.copy_from_slice(&self.best_round);
            // Routes à parcourir, depuis la première position marquée.
            self.routes_touched.clear();
            for s in 0..tt.n_stops() {
                if !self.marked.get(s) {
                    continue;
                }
                for sr in tt.routes_at(s) {
                    let r = sr.route as usize;
                    if avoid.route_avoided(r) {
                        continue;
                    }
                    if self.route_from[r] == u32::MAX {
                        self.routes_touched.push(sr.route);
                        self.route_from[r] = sr.pos;
                    } else {
                        self.route_from[r] = self.route_from[r].min(sr.pos);
                    }
                }
            }
            self.marked.clear_all();
            if self.routes_touched.is_empty() {
                break;
            }

            let touched = std::mem::take(&mut self.routes_touched);
            for &r in &touched {
                let r = r as usize;
                let start = self.route_from[r] as usize;
                self.route_from[r] = u32::MAX;
                let stops = tt.route_stops(r);
                let closed = avoid.closed_on(r);
                let family = Family::of(tt.route_mode(r));
                // Course courante de chaque jour de service (veille, jour même,
                // lendemain) : (course, position de montée, tour du label de montée).
                let mut current: [Option<(u32, u32, u8)>; 3] = [None; 3];
                for (p, &s) in stops.iter().enumerate().skip(start) {
                    let s = s as usize;
                    if avoid.stop_avoided(s) {
                        // Gare évitée : on ne la traverse pas non plus, la course est coupée ici.
                        current = [None; 3];
                        continue;
                    }
                    if p > 0 && closed.cut_after(p - 1) {
                        // Tronçon interrompu : personne n'arrive de la position d'avant.
                        current = [None; 3];
                    }
                    if closed.skipped(p) {
                        continue;
                    }
                    let slot = self.slots.at(s, family);
                    if tt.can_alight(r, p) {
                        let mut best_here: Option<(u32, usize)> = None;
                        for (i, c) in current.iter().enumerate() {
                            if let Some((trip, _, _)) = *c {
                                let arr = (tt.arrivals[tt.time_index(r, trip as usize, p)] as i64
                                    + OFFSETS[i] as i64 * 1440)
                                    .max(0) as u32;
                                if best_here.is_none_or(|(a, _)| arr < a) {
                                    best_here = Some((arr, i));
                                }
                            }
                        }
                        if let Some((arr, i)) = best_here
                            && arr < self.best_ride[slot].min(best_target)
                            && limits.is_none_or(|l| l.alight_ok(slot, arr))
                            && let Some((trip, board, board_round)) = current[i]
                        {
                            self.ride[k][slot] = arr;
                            self.ride_label[k][slot] = RideLabel::Ride {
                                route: r as u32,
                                trip,
                                day_offset: OFFSETS[i],
                                board_pos: board,
                                alight_pos: p as u32,
                                board_round,
                            };
                            self.best_ride[slot] = arr;
                            for (next, to) in self.slots.of(s) {
                                let ready = arr + same_stop_change(family, to);
                                if ready < self.best[next] {
                                    self.best[next] = ready;
                                    self.best_round[next] = k as u8;
                                }
                            }
                            self.marked.set(s);
                        }
                    }
                    // Peut-on monter dans une course plus tôt ici ?
                    let prev = self.prev_best[slot];
                    if prev != UNREACHED && tt.can_board(r, p) {
                        for (i, c) in current.iter_mut().enumerate() {
                            let off = OFFSETS[i];
                            let cur_dep = c.map(|(trip, _, _)| {
                                tt.departures[tt.time_index(r, trip as usize, p)] as i64
                                    + off as i64 * 1440
                            });
                            if cur_dep.is_none_or(|d| prev as i64 <= d)
                                && let Some((trip, dep)) =
                                    self.earliest_trip(r, p, prev, q.day, off, q.depart, avoid)
                                && (cur_dep.is_none_or(|d| (dep as i64) < d)
                                    || c.is_some_and(|(same, board, round)| {
                                        // Même course, prise plus loin sur la ligne avec moins
                                        // de marche : on ne marche pas en arrière vers un bus
                                        // qui va passer devant soi.
                                        same == trip
                                            && round == self.prev_round[slot]
                                            && self.walk_to(round, s, family)
                                                < self.walk_to(
                                                    round,
                                                    stops[board as usize] as usize,
                                                    family,
                                                )
                                    }))
                            {
                                *c = Some((trip, p as u32, self.prev_round[slot]));
                            }
                        }
                    }
                }
            }
            self.routes_touched = touched;

            if let Some(end) = self.relax_transfers(k, q.walk_pct, avoid, limits, &target_walk)
                && end.arrive < best_target
            {
                best_target = end.arrive;
                results.push((k, end));
            }
        }

        results
            .into_iter()
            .filter_map(|(k, end)| self.reconstruct(q, k, end))
            .collect()
    }

    /// Plusieurs départs successifs : relance la recherche juste après le départ
    /// du trajet le plus rapide précédent. Renvoie au plus `n` trajets, chacun
    /// étant le plus rapide (en heure d'arrivée) pour son heure de départ.
    pub fn successive(&mut self, q: &Query, avoid: &Avoid, n: usize) -> Vec<Journey> {
        let first = self.route(q, avoid);
        self.successive_from(q, avoid, n, &first, u32::MAX, Bound::NONE)
    }

    /// Comme [`Raptor::successive`], à partir du résultat déjà calculé `first` de
    /// `route(q, avoid)`, et sans chercher de départ après `last_depart`
    /// ni d'arrivée hors de `bound`.
    pub fn successive_from(
        &mut self,
        q: &Query,
        avoid: &Avoid,
        n: usize,
        first: &[Journey],
        last_depart: u32,
        bound: Bound,
    ) -> Vec<Journey> {
        let fastest = |js: &[Journey]| js.iter().min_by_key(|j| (j.arrive, j.transfers)).cloned();
        let mut out: Vec<Journey> = Vec::new();
        let mut q = q.clone();
        let mut next = fastest(first);
        while out.len() < n {
            let Some(j) = next
                .take()
                .or_else(|| fastest(&self.route_by(&q, avoid, bound)))
            else {
                break;
            };
            if j.depart > last_depart {
                break;
            }
            q.depart = j.depart + 1;
            if out.last().is_some_and(|p: &Journey| p.arrive == j.arrive) {
                continue;
            }
            out.push(j);
        }
        out
    }

    /// Correspondances à pied depuis les arrêts atteints par un véhicule dans ce tour. Renvoie
    /// la fin de trajet au plus tôt : à destination, le temps de changer ne compte pas.
    fn relax_transfers(
        &mut self,
        k: usize,
        walk_pct: u32,
        avoid: &Avoid,
        limits: Option<&Limits>,
        target_walk: &[Option<u32>],
    ) -> Option<End> {
        let tt = self.tt;
        let mut end: Option<End> = None;
        let mut finish = |t: u32, stop: usize, slot: usize, walk: Option<(u32, u32)>| {
            if let Some(egress) = target_walk[stop]
                && end.is_none_or(|e| t + egress < e.arrive)
            {
                end = Some(End {
                    arrive: t + egress,
                    stop: stop as u32,
                    slot: slot as u32,
                    walk,
                    egress,
                });
            }
        };
        let sources: Vec<usize> = self.marked.ones().collect();
        for s in sources {
            for (i, family) in self.slots.of(s) {
                let t0 = self.ride[k][i];
                if t0 == UNREACHED {
                    continue;
                }
                finish(t0, s, i, None);
                for tr in tt.transfers_from(s) {
                    let to = tr.to as usize;
                    if avoid.stop_avoided(to) {
                        continue;
                    }
                    let minutes = at_pace(tr.minutes, walk_pct);
                    finish(t0 + minutes, to, i, Some((s as u32, minutes)));
                    for (next, to_family) in self.slots.of(to) {
                        let change = if k == 0 {
                            0
                        } else {
                            min_change(family, to_family)
                        };
                        let t = t0 + minutes.max(change);
                        if t < self.best[next] && limits.is_none_or(|l| l.walk_ok(next, t)) {
                            self.walk[k][next] = t;
                            self.walk_label[k][next] = WalkLabel {
                                slot: i as u32,
                                from: s as u32,
                                minutes,
                            };
                            self.best[next] = t;
                            self.best_round[next] = k as u8;
                            self.marked.set(to);
                        }
                    }
                }
                if k == 0 {
                    // L'origine est la même dans toutes les cases de l'arrêt.
                    break;
                }
            }
        }
        end
    }

    fn reconstruct(&self, q: &Query, k: usize, end: End) -> Option<Journey> {
        let tt = self.tt;
        let arrive = end.arrive;
        let mut legs = vec![Leg::Egress {
            from: end.stop,
            minutes: end.egress,
        }];
        if let Some((from, minutes)) = end.walk {
            legs.push(Leg::Walk {
                from,
                to: end.stop,
                minutes,
            });
        }
        let mut s = end.walk.map_or(end.stop, |(from, _)| from) as usize;
        let mut slot = end.slot as usize;
        let mut round = k;
        loop {
            match self.ride_label[round][slot] {
                RideLabel::None => return None,
                RideLabel::Origin { walk } => {
                    legs.push(Leg::Access {
                        to: s as u32,
                        minutes: walk,
                    });
                    break;
                }
                RideLabel::Ride {
                    route,
                    trip,
                    day_offset,
                    board_pos,
                    alight_pos,
                    board_round,
                } => {
                    let r = route as usize;
                    let stops = tt.route_stops(r);
                    let shift = day_offset as i32 * 1440;
                    let t = |v: u16| (v as i32 + shift).max(0) as u32;
                    legs.push(Leg::Ride {
                        route,
                        trip,
                        day_offset,
                        from: stops[board_pos as usize],
                        to: stops[alight_pos as usize],
                        board_pos,
                        alight_pos,
                        depart: t(tt.departures[tt.time_index(r, trip as usize, board_pos as usize)]),
                        arrive: t(tt.arrivals[tt.time_index(r, trip as usize, alight_pos as usize)]),
                    });
                    s = stops[board_pos as usize] as usize;
                    // Label exact utilisé pour monter (et jamais le tour courant).
                    round = (board_round as usize).min(round.checked_sub(1)?);
                    let family = Family::of(tt.route_mode(r));
                    let boarding = self.slots.at(s, family);
                    let (on_spot, from) = self.on_spot(round, s, family);
                    slot = from;
                    if self.walk[round][boarding] < on_spot {
                        let w = self.walk_label[round][boarding];
                        legs.push(Leg::Walk {
                            from: w.from,
                            to: s as u32,
                            minutes: w.minutes,
                        });
                        s = w.from as usize;
                        slot = w.slot as usize;
                    }
                }
            }
        }
        legs.reverse();
        let first_ride_dep = legs.iter().find_map(|l| match l {
            Leg::Ride { depart, .. } => Some(*depart),
            _ => None,
        });
        // Départ au plus tard : juste à temps pour le premier véhicule.
        let depart = match first_ride_dep {
            Some(d) => {
                let before: u32 = legs
                    .iter()
                    .take_while(|l| !matches!(l, Leg::Ride { .. }))
                    .map(|l| match l {
                        Leg::Access { minutes, .. } | Leg::Walk { minutes, .. } => *minutes,
                        _ => 0,
                    })
                    .sum();
                d.saturating_sub(before).max(q.depart)
            }
            None => q.depart,
        };
        let n_rides = legs
            .iter()
            .filter(|l| matches!(l, Leg::Ride { .. }))
            .count() as u32;
        Some(Journey {
            legs,
            depart,
            arrive,
            transfers: n_rides.saturating_sub(1),
        })
    }
}

/// Attente (min) à une correspondance, une fois le changement fait, au-delà de laquelle
/// on part plus tard ([`shorten_waits`]).
pub const LONG_WAIT: u32 = 20;
/// Marge (min) gardée à cette correspondance : le train attendu peut être rare.
pub const KEPT_WAIT: u32 = 10;

/// Part plus tard quand une correspondance fait attendre longtemps : la recherche prend
/// le premier véhicule qui passe, même si le suivant n'est que 1 h 25 après (retour du
/// 31/12 : métro 14 à 7 h 55, puis TER à 9 h 22). Mêmes lignes, mêmes arrêts, même arrivée.
/// `avoid` : ce que la recherche évitait ; `day` : jour de la requête.
pub fn shorten_waits(tt: &Timetable, avoid: &Avoid, day: u32, journey: &mut Journey) {
    let family = |r: u32| Family::of(tt.route_mode(r as usize));
    let rides: Vec<usize> = (0..journey.legs.len())
        .filter(|&i| matches!(journey.legs[i], Leg::Ride { .. }))
        .collect();
    let mut first_shift = 0;
    // Depuis la fin : avancer vers un véhicule retardé peut allonger l'attente d'avant.
    for pair in rides.windows(2).rev() {
        let walk = journey.legs[pair[0] + 1..pair[1]]
            .iter()
            .map(|l| match l {
                Leg::Walk { minutes, .. } => Some(*minutes),
                _ => None,
            })
            .sum::<Option<u32>>();
        let on_foot = pair[1] - pair[0] > 1;
        let Leg::Ride {
            route: next,
            depart: leave,
            ..
        } = journey.legs[pair[1]]
        else {
            continue;
        };
        first_shift = 0;
        let Leg::Ride {
            route,
            trip,
            day_offset,
            board_pos,
            alight_pos,
            depart,
            arrive,
            ..
        } = &mut journey.legs[pair[0]]
        else {
            continue;
        };
        let change = if on_foot {
            walk.unwrap_or(0)
                .max(min_change(family(*route), family(next)))
        } else {
            same_stop_change(family(*route), family(next))
        };
        if leave.saturating_sub(*arrive + change) <= LONG_WAIT {
            continue;
        }
        let latest = leave - change - KEPT_WAIT;
        let Some(service) = day.checked_add_signed(*day_offset as i32) else {
            continue;
        };
        let r = *route as usize;
        let at = |v: u16| (v as i64 + *day_offset as i64 * 1440).max(0) as u32;
        // Arrivées croissantes d'une course à la suivante (pas de dépassement).
        let later = (*trip as usize + 1..tt.route_n_trips(r))
            .map(|k| {
                (
                    k,
                    at(tt.arrivals[tt.time_index(r, k, *alight_pos as usize)]),
                )
            })
            .take_while(|&(_, a)| a <= latest)
            .filter(|&(k, _)| avoid.trip_runs(tt, r, k, service))
            .last();
        if let Some((k, a)) = later {
            let d = at(tt.departures[tt.time_index(r, k, *board_pos as usize)]);
            first_shift = d - *depart;
            (*trip, *depart, *arrive) = (k as u32, d, a);
        }
    }
    journey.depart += first_shift;
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::format::{AlignedBytes, StopRoute, TimetableData, Transfer};

    /// Petit réseau construit à la main :
    ///
    /// ```text
    /// route 0 (ligne 0, métro) : A(0) -> B(1) -> C(2)      départs 8h00, 8h10
    /// route 1 (ligne 1, RER)   : B(1) -> D(3)              départs 8h06, 8h20
    /// route 2 (ligne 2, bus)   : A(0) -> D(3)              départ 8h01, arrivée 8h40
    /// correspondance C(2) -> E(4) à pied, 3 min ; route 3 (ligne 0) : E(4) -> D(3)  8h20 -> 8h25
    /// route 4 (ligne 3, nuit, Transilien) : A(0) -> D(3)  24h30 -> 25h00 (jour de service précédent)
    /// ```
    fn network() -> AlignedBytes {
        network_with(486)
    }

    /// `leave` : départ de la première course de la ligne 1, à l'arrêt B.
    fn network_with(leave: u16) -> AlignedBytes {
        let mut d = TimetableData {
            start_day: 0,
            num_days: 3,
            ..Default::default()
        };
        d.stop_station = vec![0, 1, 2, 3, 4];
        type Trips = Vec<Vec<(u16, u16)>>;
        let routes: Vec<(u32, Vec<u32>, Trips)> = vec![
            (
                0,
                vec![0, 1, 2],
                vec![
                    vec![(480, 480), (484, 485), (490, 490)],
                    vec![(490, 490), (494, 495), (500, 500)],
                ],
            ),
            (
                1,
                vec![1, 3],
                vec![
                    vec![(leave, leave), (496, 496)],
                    vec![(500, 500), (510, 510)],
                ],
            ),
            (2, vec![0, 3], vec![vec![(481, 481), (520, 520)]]),
            (0, vec![4, 3], vec![vec![(500, 500), (505, 505)]]),
            (3, vec![0, 3], vec![vec![(1470, 1470), (1500, 1500)]]),
        ];
        d.route_stops_idx.push(0);
        d.route_trips_idx.push(0);
        d.route_times_idx.push(0);
        let mut by_stop = vec![Vec::new(); 5];
        for (r, (line, stops, trips)) in routes.iter().enumerate() {
            d.route_line.push(*line);
            for (p, &s) in stops.iter().enumerate() {
                by_stop[s as usize].push(StopRoute {
                    route: r as u32,
                    pos: p as u32,
                });
            }
            d.route_stops.extend(stops);
            for t in trips {
                d.trip_calendar.push(0);
                for &(a, b) in t {
                    d.arrivals.push(a);
                    d.departures.push(b);
                }
            }
            d.route_stops_idx.push(d.route_stops.len() as u32);
            d.route_trips_idx.push(d.trip_calendar.len() as u32);
            d.route_times_idx.push(d.arrivals.len() as u32);
        }
        d.stop_routes_idx.push(0);
        for v in by_stop {
            d.stop_routes.extend(v);
            d.stop_routes_idx.push(d.stop_routes.len() as u32);
        }
        d.transfers_idx = vec![0, 0, 0, 1, 1, 1];
        d.transfers = vec![Transfer { to: 4, minutes: 3 }];
        d.calendars = vec![0b111];
        d.line_mode = vec![
            Mode::Metro as u32,
            Mode::Rer as u32,
            Mode::Bus as u32,
            Mode::Transilien as u32,
        ];
        AlignedBytes::new(&d.to_bytes())
    }

    fn q(from: u32, to: u32, depart: u32) -> Query {
        Query {
            origins: vec![(from, 0)],
            targets: vec![(to, 0)],
            day: 1,
            depart,
            max_transfers: 3,
            walk_pct: 100,
        }
    }

    /// La ligne 0 arrive en B à 8 h 04 ; la ligne 1 en part vers D à 8 h 06 ou 8 h 05,
    /// puis à 8 h 20.
    #[test]
    fn deux_minutes_pour_changer_au_meme_arret() {
        let arrive = |leave: u16, from: u32, depart: u32| {
            let bytes = network_with(leave);
            let tt = Timetable::from_bytes_checked(bytes.as_bytes()).unwrap();
            let mut avoid = Avoid::none(&tt);
            avoid.avoid_route(2);
            let journeys = Raptor::new(&tt).route(&q(from, 3, depart), &avoid);
            journeys.iter().map(|j| j.arrive).min()
        };
        assert_eq!(arrive(486, 0, 480), Some(496));
        assert_eq!(arrive(485, 0, 480), Some(505), "par E, à pied");
        // Le premier véhicule se prend sans délai.
        assert_eq!(arrive(485, 1, 485), Some(496));
    }

    /// Arrivée en 1 à 8 h 10, puis un départ par minute vers 3, depuis le même arrêt ou depuis
    /// l'arrêt voisin 2 (1 min à pied) : le premier qu'on peut prendre dépend des deux véhicules.
    #[test]
    fn plus_de_temps_entre_deux_trains() {
        let wait = |first: Mode, next: Mode, other_stop: bool| {
            let from = if other_stop { 2 } else { 1 };
            let leave = |t: u16| (vec![(t, t), (t + 10, t + 10)], 1);
            let route = |line, stops, trips| R {
                line,
                stops,
                trips,
                flags: vec![],
            };
            let b = make(
                4,
                &[
                    route(0, vec![0, 1], vec![leave(480)]),
                    route(1, vec![from, 3], (490..500).map(leave).collect()),
                ],
                &[(1, 2, 1)],
                1,
            );
            let mut d = Timetable::from_bytes(b.as_bytes()).unwrap().to_data();
            d.line_mode = vec![first as u32, next as u32];
            let b = AlignedBytes::new(&d.to_bytes());
            let tt = Timetable::from_bytes_checked(b.as_bytes()).unwrap();
            let j = &Raptor::new(&tt).route(&one(0, 3, 0, 480), &Avoid::none(&tt))[0];
            boardings(j)[1].1 - 490
        };
        for other_stop in [false, true] {
            assert_eq!(wait(Mode::Ter, Mode::Ter, other_stop), 5);
            assert_eq!(wait(Mode::Tgv, Mode::Ter, other_stop), 5);
            assert_eq!(wait(Mode::Rer, Mode::Intercites, other_stop), 5);
            assert_eq!(wait(Mode::Ter, Mode::Transilien, other_stop), 5);
            assert_eq!(wait(Mode::Rer, Mode::Transilien, other_stop), 4);
            assert_eq!(wait(Mode::Rer, Mode::Rer, other_stop), 4);
            // Un train et un métro, ou deux métros : 2 min sur place, sinon la marche.
            let usual = if other_stop { 1 } else { 2 };
            assert_eq!(wait(Mode::Ter, Mode::Metro, other_stop), usual);
            assert_eq!(wait(Mode::Metro, Mode::Rer, other_stop), usual);
            assert_eq!(wait(Mode::Metro, Mode::Bus, other_stop), usual);
        }
    }

    /// Une ligne à plusieurs routes : omnibus 0-1-2-3-4, direct 0-4, partiel 1-2, branche 2-5.
    #[test]
    fn troncon_ferme_sur_toutes_les_routes_de_la_ligne() {
        let mut d = TimetableData {
            num_days: 1,
            stop_station: (0..6).collect(),
            calendars: vec![1],
            line_mode: vec![Mode::Rer as u32],
            route_stops_idx: vec![0],
            route_trips_idx: vec![0],
            route_times_idx: vec![0],
            stop_routes_idx: vec![0; 7],
            transfers_idx: vec![0; 7],
            ..Default::default()
        };
        let routes: [&[u32]; 5] = [
            &[0, 1, 2, 3, 4],
            &[0, 4],
            &[1, 2],
            &[2, 5],
            &[4, 3, 2, 1, 0],
        ];
        for (r, stops) in routes.iter().enumerate() {
            d.route_line.push(0);
            d.route_stops.extend(*stops);
            d.trip_calendar.push(0);
            for p in 0..stops.len() as u16 {
                d.arrivals.push(480 + 5 * p);
                d.departures.push(480 + 5 * p);
            }
            d.route_stops_idx.push(d.route_stops.len() as u32);
            d.route_trips_idx.push(r as u32 + 1);
            d.route_times_idx.push(d.arrivals.len() as u32);
        }
        for s in 0..6u32 {
            for (r, stops) in routes.iter().enumerate() {
                if let Some(p) = stops.iter().position(|&x| x == s) {
                    d.stop_routes.push(StopRoute {
                        route: r as u32,
                        pos: p as u32,
                    });
                }
            }
            d.stop_routes_idx[s as usize + 1] = d.stop_routes.len() as u32;
        }
        let b = AlignedBytes::new(&d.to_bytes());
        let tt = Timetable::from_bytes(b.as_bytes()).unwrap();
        let section = |from, to, through| Section {
            line: 0,
            from,
            to,
            through,
        };
        let goes = |s: Section, from: u32, to: u32| {
            let mut avoid = Avoid::none(&tt);
            avoid.avoid_sections(&tt, &[s]);
            let query = Query {
                day: 0,
                ..q(from, to, 470)
            };
            !Raptor::new(&tt).route(&query, &avoid).is_empty()
        };
        // Interrompu de 1 à 3 : ni l'omnibus, ni le partiel, ni le direct qui le traverse.
        let cut = section(1, 3, false);
        assert!(!goes(cut, 0, 2) && !goes(cut, 1, 2) && !goes(cut, 0, 4) && !goes(cut, 1, 3));
        // Avant, après, sur la branche et dans l'autre sens, la ligne roule.
        assert!(goes(cut, 0, 1) && goes(cut, 3, 4) && goes(cut, 2, 5) && goes(cut, 3, 1));
        // Déviation de 1 à 3 : seul l'arrêt 2 n'est plus desservi, dans ce sens.
        let detour = section(1, 3, true);
        assert!(goes(detour, 0, 4) && goes(detour, 1, 3) && goes(detour, 3, 2));
        assert!(!goes(detour, 0, 2));
        // Aucune route ne va de 5 à 0 : rien n'est écarté.
        assert!(goes(section(5, 0, false), 2, 5) && goes(section(5, 0, false), 0, 4));
    }

    #[test]
    fn plus_rapide_et_moins_de_correspondances() {
        let b = network();
        let tt = Timetable::from_bytes(b.as_bytes()).unwrap();
        let mut r = Raptor::new(&tt);
        let res = r.route(&q(0, 3, 479), &Avoid::none(&tt));
        // Direct en bus (arrivée 8h40) puis métro + RER (arrivée 8h16).
        assert_eq!(res.len(), 2);
        assert_eq!((res[0].transfers, res[0].arrive), (0, 520));
        assert_eq!((res[1].transfers, res[1].arrive), (1, 496));
        assert_eq!(res[1].depart, 480);
    }

    #[test]
    fn eviter_une_ligne_ou_un_mode() {
        let b = network();
        let tt = Timetable::from_bytes(b.as_bytes()).unwrap();
        let mut r = Raptor::new(&tt);
        // Sans le RER : métro jusqu'à C, marche vers E, métro jusqu'à D (8h25).
        let res = r.route(&q(0, 3, 479), &Avoid::new(&tt, &[1], &[], &[]));
        let best = res.iter().min_by_key(|j| j.arrive).unwrap();
        assert_eq!(best.arrive, 505);
        assert!(best.legs.iter().any(|l| matches!(
            l,
            Leg::Walk {
                from: 2,
                to: 4,
                minutes: 3
            }
        )));
        // Sans bus, RER ni Transilien (course de nuit) : plus de trajet direct.
        let res = r.route(
            &q(0, 3, 479),
            &Avoid::new(&tt, &[1], &[Mode::Bus, Mode::Transilien], &[]),
        );
        assert_eq!(res.len(), 1);
        assert_eq!(res[0].arrive, 505);
    }

    #[test]
    fn eviter_une_gare() {
        let b = network();
        let tt = Timetable::from_bytes(b.as_bytes()).unwrap();
        let mut r = Raptor::new(&tt);
        // Gare B (station 1) évitée : ni correspondance pour le RER, ni passage
        // par B dans le métro A -> B -> C ; reste le bus direct.
        let res = r.route(&q(0, 3, 479), &Avoid::new(&tt, &[], &[], &[1]));
        assert!(res.iter().all(|j| j.arrive != 496 && j.arrive != 505));
        assert_eq!(res.iter().map(|j| j.arrive).min(), Some(520));
        // Gare C (station 2) évitée : le métro peut aller jusqu'à B et prendre le RER.
        let res = r.route(&q(0, 3, 479), &Avoid::new(&tt, &[], &[], &[2]));
        assert_eq!(res.iter().map(|j| j.arrive).min(), Some(496));
    }

    #[test]
    fn trajet_direct_uniquement() {
        let b = network();
        let tt = Timetable::from_bytes(b.as_bytes()).unwrap();
        let mut r = Raptor::new(&tt);
        let mut query = q(0, 3, 479);
        query.max_transfers = 0;
        let res = r.route(&query, &Avoid::none(&tt));
        assert_eq!(res.len(), 1);
        assert_eq!(res[0].arrive, 520);
    }

    #[test]
    fn course_apres_minuit_du_jour_precedent() {
        let b = network();
        let tt = Timetable::from_bytes(b.as_bytes()).unwrap();
        let mut r = Raptor::new(&tt);
        // À 0h20 le jour 1, la course de nuit du jour 0 part à 0h30 (24h30).
        let res = r.route(&q(0, 3, 20), &Avoid::none(&tt));
        let j = &res[0];
        assert_eq!(j.arrive, 60);
        assert!(matches!(
            j.legs[1],
            Leg::Ride {
                day_offset: -1,
                depart: 30,
                ..
            }
        ));
    }

    #[test]
    fn departs_successifs() {
        let b = network();
        let tt = Timetable::from_bytes(b.as_bytes()).unwrap();
        let mut r = Raptor::new(&tt);
        let res = r.successive(&q(0, 3, 479), &Avoid::none(&tt), 3);
        let arrivals: Vec<u32> = res.iter().map(|j| j.arrive).collect();
        // 8h16 (métro 8h00 + RER 8h06), 8h30 (métro 8h10 + RER 8h20), puis la course de nuit.
        assert_eq!(arrivals, vec![496, 510, 1500]);
    }

    #[test]
    fn rien_apres_le_dernier_depart() {
        let b = network();
        let tt = Timetable::from_bytes(b.as_bytes()).unwrap();
        let mut r = Raptor::new(&tt);
        assert!(r.route(&q(1, 0, 600), &Avoid::none(&tt)).is_empty());
    }

    /// Réseau de test générique : (ligne, arrêts, courses [(arrivée, départ)],
    /// calendrier de chaque course, restrictions par position), correspondances.
    struct R {
        line: u32,
        stops: Vec<u32>,
        trips: Vec<(Vec<(u16, u16)>, u32)>,
        flags: Vec<u8>,
    }

    fn make(n_stops: u32, routes: &[R], transfers: &[(u32, u32, u32)], days: u32) -> AlignedBytes {
        let mut d = TimetableData {
            start_day: 0,
            num_days: days,
            dataset_id: 42,
            ..Default::default()
        };
        d.stop_station = (0..n_stops).collect();
        d.route_stops_idx.push(0);
        d.route_trips_idx.push(0);
        d.route_times_idx.push(0);
        let mut by_stop = vec![Vec::new(); n_stops as usize];
        let mut cals: Vec<u32> = Vec::new();
        for (r, rt) in routes.iter().enumerate() {
            d.route_line.push(rt.line);
            for (p, &s) in rt.stops.iter().enumerate() {
                by_stop[s as usize].push(StopRoute {
                    route: r as u32,
                    pos: p as u32,
                });
            }
            d.route_stops.extend(&rt.stops);
            if rt.flags.is_empty() {
                d.route_stop_flags
                    .extend(std::iter::repeat_n(0, rt.stops.len()));
            } else {
                d.route_stop_flags.extend(&rt.flags);
            }
            for (t, cal) in &rt.trips {
                let c = cals.iter().position(|x| x == cal).unwrap_or_else(|| {
                    cals.push(*cal);
                    cals.len() - 1
                });
                d.trip_calendar.push(c as u32);
                for &(a, b) in t {
                    d.arrivals.push(a);
                    d.departures.push(b);
                }
            }
            d.route_stops_idx.push(d.route_stops.len() as u32);
            d.route_trips_idx.push(d.trip_calendar.len() as u32);
            d.route_times_idx.push(d.arrivals.len() as u32);
        }
        d.calendars = cals;
        d.stop_routes_idx.push(0);
        for v in by_stop {
            d.stop_routes.extend(v);
            d.stop_routes_idx.push(d.stop_routes.len() as u32);
        }
        d.transfers_idx.push(0);
        for s in 0..n_stops {
            for &(a, b, m) in transfers {
                if a == s {
                    d.transfers.push(Transfer { to: b, minutes: m });
                }
            }
            d.transfers_idx.push(d.transfers.len() as u32);
        }
        let lines = routes.iter().map(|r| r.line).max().unwrap_or(0) + 1;
        d.line_mode = vec![Mode::Rer as u32; lines as usize];
        AlignedBytes::new(&d.to_bytes())
    }

    fn one(from: u32, to: u32, day: u32, depart: u32) -> Query {
        Query {
            origins: vec![(from, 0)],
            targets: vec![(to, 0)],
            day,
            depart,
            max_transfers: 4,
            walk_pct: 100,
        }
    }

    /// R02 / C20 : une course de la veille (24 h 10 → 25 h 00) et une course du jour
    /// (0 h 20 → 0 h 30) dans la même route. La première part plus tôt mais arrive
    /// plus tard : il faut garder les deux jours pendant le balayage.
    #[test]
    fn courses_de_deux_jours_qui_se_depassent() {
        let b = make(
            2,
            &[R {
                line: 0,
                stops: vec![0, 1],
                trips: vec![
                    (vec![(20, 20), (30, 30)], 0b10),
                    (vec![(1450, 1450), (1500, 1500)], 0b01),
                ],
                flags: vec![],
            }],
            &[],
            2,
        );
        let tt = Timetable::from_bytes_checked(b.as_bytes()).unwrap();
        let mut r = Raptor::new(&tt);
        let res = r.route(&one(0, 1, 1, 5), &Avoid::none(&tt));
        assert_eq!(res.iter().map(|j| j.arrive).min(), Some(30));
        assert!(matches!(
            res[0].legs[1],
            Leg::Ride {
                day_offset: 0,
                depart: 20,
                arrive: 30,
                ..
            }
        ));
    }

    /// C03 / C20 : à 23 h 50, la course du lendemain à 0 h 15 (1 455 dans le repère
    /// de la requête) est trouvée ; à 8 h, rien du lendemain (horizon de 4 h).
    #[test]
    fn course_du_lendemain_apres_minuit() {
        let b = make(
            2,
            &[R {
                line: 0,
                stops: vec![0, 1],
                trips: vec![(vec![(15, 15), (40, 40)], 0b10)],
                flags: vec![],
            }],
            &[],
            2,
        );
        let tt = Timetable::from_bytes_checked(b.as_bytes()).unwrap();
        let mut r = Raptor::new(&tt);
        let res = r.route(&one(0, 1, 0, 1430), &Avoid::none(&tt));
        assert_eq!(res.len(), 1);
        assert_eq!((res[0].depart, res[0].arrive), (1455, 1480));
        assert!(matches!(res[0].legs[1], Leg::Ride { day_offset: 1, .. }));
        assert!(r.route(&one(0, 1, 0, 480), &Avoid::none(&tt)).is_empty());
        // Dernier jour du paquet : pas de lendemain.
        assert!(r.route(&one(0, 1, 1, 1430), &Avoid::none(&tt)).is_empty());
    }

    /// R05 / C15 : montée interdite en B, descente interdite en C ; les arrêts
    /// restent traversés.
    #[test]
    fn montee_et_descente_interdites() {
        use crate::format::{NO_DROP_OFF, NO_PICKUP};
        let b = make(
            4,
            &[R {
                line: 0,
                stops: vec![0, 1, 2, 3],
                trips: vec![(vec![(480, 480), (485, 485), (490, 490), (495, 495)], 1)],
                flags: vec![0, NO_PICKUP, NO_DROP_OFF, 0],
            }],
            &[],
            1,
        );
        let tt = Timetable::from_bytes_checked(b.as_bytes()).unwrap();
        assert!(!tt.can_board(0, 1) && tt.can_alight(0, 1));
        assert!(tt.can_board(0, 2) && !tt.can_alight(0, 2));
        let mut r = Raptor::new(&tt);
        let none = Avoid::none(&tt);
        assert!(
            r.route(&one(1, 3, 0, 470), &none).is_empty(),
            "montée interdite en B"
        );
        assert!(
            r.route(&one(0, 2, 0, 470), &none).is_empty(),
            "descente interdite en C"
        );
        assert_eq!(r.route(&one(0, 1, 0, 470), &none)[0].arrive, 485);
        let res = r.route(&one(0, 3, 0, 470), &none);
        assert_eq!(res[0].arrive, 495, "B et C sont traversés");
        assert_eq!(r.route(&one(2, 3, 0, 470), &none)[0].arrive, 495);
    }

    /// R07 / C21 : une seule correspondance à pied entre deux véhicules. Avec
    /// A → B (3 min) et B → C (4 min) sans lien A → C, on ne monte pas à C.
    #[test]
    fn pas_de_marche_en_chaine() {
        let b = make(
            5,
            &[
                R {
                    line: 0,
                    stops: vec![4, 0],
                    trips: vec![(vec![(470, 470), (475, 475)], 1)],
                    flags: vec![],
                },
                R {
                    line: 1,
                    stops: vec![2, 3],
                    trips: vec![(vec![(500, 500), (510, 510)], 1)],
                    flags: vec![],
                },
            ],
            &[(0, 1, 3), (1, 2, 4)],
            1,
        );
        let tt = Timetable::from_bytes_checked(b.as_bytes()).unwrap();
        let mut r = Raptor::new(&tt);
        assert!(r.route(&one(4, 3, 0, 460), &Avoid::none(&tt)).is_empty());
    }

    /// R08 : arrêt répété dans une boucle (A, B, A, C) : positions de montée et de
    /// descente exactes et cohérentes avec les arrêts annoncés.
    #[test]
    fn arret_repete_dans_une_boucle() {
        let b = make(
            3,
            &[R {
                line: 0,
                stops: vec![0, 1, 0, 2],
                trips: vec![(vec![(480, 480), (485, 485), (490, 490), (495, 495)], 1)],
                flags: vec![],
            }],
            &[],
            1,
        );
        let tt = Timetable::from_bytes_checked(b.as_bytes()).unwrap();
        let mut r = Raptor::new(&tt);
        for (from, to, depart, arrive) in [(1, 2, 485, 495), (0, 2, 480, 495), (1, 0, 485, 490)] {
            let res = r.route(&one(from, to, 0, 470), &Avoid::none(&tt));
            let Leg::Ride {
                from: f,
                to: t,
                board_pos,
                alight_pos,
                depart: d,
                arrive: a,
                ..
            } = res[0].legs[1]
            else {
                panic!("pas d'étape en véhicule")
            };
            let stops = tt.route_stops(0);
            assert_eq!(
                (stops[board_pos as usize], stops[alight_pos as usize]),
                (f, t)
            );
            assert_eq!((f, t, d, a), (from, to, depart, arrive));
            assert!(alight_pos > board_pos);
        }
    }

    /// Étape en véhicule : (arrêt de montée, départ).
    fn boardings(j: &Journey) -> Vec<(u32, u32)> {
        j.rides()
            .map(|l| match l {
                Leg::Ride { from, depart, .. } => (*from, *depart),
                _ => unreachable!(),
            })
            .collect()
    }

    /// Un bus qui passe à deux arrêts proches se prend à celui qui demande le moins de
    /// marche, et non au premier de la ligne : on ne marche pas en arrière.
    #[test]
    fn pas_de_marche_en_arriere() {
        // Le bus passe en 0 (8h00), en 1 (8h03), puis va en 2 (8h15).
        let bus = |flags| {
            [R {
                line: 0,
                stops: vec![0, 1, 2],
                trips: vec![(vec![(480, 480), (483, 483), (495, 495)], 1)],
                flags,
            }]
        };
        let plan = |flags, walk: [u32; 2]| {
            let b = make(3, &bus(flags), &[], 1);
            let tt = Timetable::from_bytes_checked(b.as_bytes()).unwrap();
            let q = Query {
                origins: vec![(0, walk[0]), (1, walk[1])],
                ..one(0, 2, 0, 465)
            };
            let res = Raptor::new(&tt).route(&q, &Avoid::none(&tt));
            assert_eq!((res.len(), res[0].arrive), (1, 495));
            (boardings(&res[0]), res[0].depart)
        };
        // 12 min de marche vers 0, 2 min vers 1.
        assert_eq!(plan(vec![], [12, 2]), (vec![(1, 483)], 481));
        // L'arrêt suivant est plus loin : on garde le premier.
        assert_eq!(plan(vec![], [2, 12]), (vec![(0, 480)], 478));
        // Montée interdite en 1 : il faut aller en 0.
        let no_pickup = vec![0, crate::format::NO_PICKUP, 0];
        assert_eq!(plan(no_pickup, [12, 2]), (vec![(0, 480)], 468));
    }

    /// Course supprimée par le réseau : on prend la suivante, dans les deux sens de recherche,
    /// et seulement le jour de la suppression.
    #[test]
    fn course_supprimee_ecartee() {
        let b = make(
            2,
            &[R {
                line: 0,
                stops: vec![0, 1],
                trips: vec![
                    (vec![(480, 480), (490, 490)], 3),
                    (vec![(500, 500), (510, 510)], 3),
                ],
                flags: vec![],
            }],
            &[],
            2,
        );
        let tt = Timetable::from_bytes_checked(b.as_bytes()).unwrap();
        let mut avoid = Avoid::none(&tt);
        avoid.avoid_trips([(0, 0), (1, 1)]);
        let arrive = |day| Raptor::new(&tt).route(&one(0, 1, day, 470), &avoid)[0].arrive;
        assert_eq!((arrive(0), arrive(1)), (510, 490));
        let rt = crate::ReverseTransfers::new(&tt);
        let latest = |day| {
            crate::latest_departure(&tt, &rt, &one(0, 1, day, 0), &avoid, 600, 0).map(|l| l.0)
        };
        assert_eq!((latest(0), latest(1)), (Some(500), Some(480)));
    }

    /// Allure de marche : une correspondance de 4 min tient à l'allure normale, en prend 6 à
    /// 3,5 km/h et fait prendre la course suivante, dans les deux sens de recherche.
    #[test]
    fn correspondance_a_l_allure_demandee() {
        let b = make(
            4,
            &[
                R {
                    line: 0,
                    stops: vec![0, 1],
                    trips: vec![
                        (vec![(470, 470), (480, 480)], 1),
                        (vec![(480, 480), (490, 490)], 1),
                    ],
                    flags: vec![],
                },
                R {
                    line: 1,
                    stops: vec![2, 3],
                    trips: vec![
                        (vec![(494, 494), (500, 500)], 1),
                        (vec![(505, 505), (511, 511)], 1),
                    ],
                    flags: vec![],
                },
            ],
            &[(1, 2, 4)],
            1,
        );
        let tt = Timetable::from_bytes_checked(b.as_bytes()).unwrap();
        let rt = crate::ReverseTransfers::new(&tt);
        let avoid = Avoid::none(&tt);
        let at = |walk_pct| Query {
            walk_pct,
            ..one(0, 3, 0, 475)
        };
        for (pct, walk, arrive) in [(82, 4, 500), (100, 4, 500), (129, 6, 511)] {
            let j = &Raptor::new(&tt).route(&at(pct), &avoid)[0];
            assert_eq!(j.arrive, arrive, "{pct} %");
            assert!(
                j.legs
                    .iter()
                    .any(|l| matches!(l, Leg::Walk { minutes, .. } if *minutes == walk))
            );
        }
        // Arriver pour 500 : il faut le premier départ quand on marche lentement.
        let latest = |pct| {
            let q = Query {
                depart: 0,
                ..at(pct)
            };
            crate::latest_departure(&tt, &rt, &q, &avoid, 500, 0).map(|l| l.0)
        };
        assert_eq!((latest(100), latest(129)), (Some(480), Some(470)));
    }

    /// Même règle après un premier véhicule : attendre sur place plutôt que marcher
    /// jusqu'à l'arrêt précédent de la même course.
    #[test]
    fn correspondance_sur_place_plutot_qu_en_arriere() {
        let b = make(
            4,
            &[
                R {
                    line: 0,
                    stops: vec![0, 2],
                    trips: vec![(vec![(480, 480), (490, 490)], 1)],
                    flags: vec![],
                },
                R {
                    line: 1,
                    stops: vec![1, 2, 3],
                    trips: vec![(vec![(500, 500), (503, 503), (520, 520)], 1)],
                    flags: vec![],
                },
            ],
            &[(2, 1, 4)],
            1,
        );
        let tt = Timetable::from_bytes_checked(b.as_bytes()).unwrap();
        let res = Raptor::new(&tt).route(&one(0, 3, 0, 470), &Avoid::none(&tt));
        assert_eq!(res[0].arrive, 520);
        assert_eq!(boardings(&res[0]), vec![(0, 480), (2, 503)]);
    }

    /// C13 : la reconstruction repart du label exact de montée, même quand l'arrêt
    /// a reçu ensuite une arrivée plus tardive en véhicule.
    #[test]
    fn reconstruction_depuis_le_label_de_montee() {
        // Tour 1 : A -> X (8h00-8h05), marche X -> S (2 min) : S à 8h07.
        // Tour 2 : A -> Y (8h00-8h05) puis Y -> S (8h10-8h20) : S à 8h20 en véhicule.
        // S -> T part à 8h10 : la montée utilise S à 8h07 (tour 1, à pied).
        let b = make(
            6,
            &[
                R {
                    line: 0,
                    stops: vec![0, 1],
                    trips: vec![(vec![(480, 480), (485, 485)], 1)],
                    flags: vec![],
                },
                R {
                    line: 1,
                    stops: vec![0, 4],
                    trips: vec![(vec![(480, 480), (485, 485)], 1)],
                    flags: vec![],
                },
                R {
                    line: 2,
                    stops: vec![4, 2],
                    trips: vec![(vec![(490, 490), (500, 500)], 1)],
                    flags: vec![],
                },
                R {
                    line: 3,
                    stops: vec![2, 3],
                    trips: vec![(vec![(490, 490), (510, 510)], 1)],
                    flags: vec![],
                },
            ],
            &[(1, 2, 2)],
            1,
        );
        let tt = Timetable::from_bytes_checked(b.as_bytes()).unwrap();
        let mut r = Raptor::new(&tt);
        let res = r.route(&one(0, 3, 0, 470), &Avoid::none(&tt));
        let j = res.iter().min_by_key(|j| j.arrive).unwrap();
        assert_eq!(j.arrive, 510);
        let mut t = j.depart;
        for l in &j.legs {
            match *l {
                Leg::Ride { depart, arrive, .. } => {
                    assert!(depart >= t);
                    t = arrive;
                }
                Leg::Access { minutes, .. }
                | Leg::Walk { minutes, .. }
                | Leg::Egress { minutes, .. } => t += minutes,
            }
        }
        assert_eq!(t, j.arrive);
    }

    /// Une correspondance qui fait attendre 1 h 25 : partir plus tard, avec 10 min de marge.
    #[test]
    fn longue_attente_partir_plus_tard() {
        let buf = network();
        let tt = Timetable::from_bytes_checked(buf.as_bytes()).unwrap();
        let ride =
            |route: u32, trip: u32, from: u32, to: u32, depart: u32, arrive: u32| Leg::Ride {
                route,
                trip,
                day_offset: 0,
                from,
                to,
                board_pos: 0,
                alight_pos: 1,
                depart,
                arrive,
            };
        let journey = |leave: u32| Journey {
            legs: vec![
                Leg::Access { to: 0, minutes: 3 },
                ride(0, 0, 0, 1, 480, 484),
                ride(1, 0, 1, 3, leave, leave + 10),
                Leg::Egress {
                    from: 3,
                    minutes: 0,
                },
            ],
            depart: 477,
            arrive: leave + 10,
            transfers: 1,
        };
        let none = Avoid::none(&tt);
        let mut j = journey(590);
        shorten_waits(&tt, &none, 0, &mut j);
        assert_eq!(j.legs[1], ride(0, 1, 0, 1, 490, 494));
        assert_eq!((j.depart, j.arrive), (487, 600));
        // Attente courte : rien ne change (20 min après les 2 min pour changer).
        let mut j = journey(506);
        shorten_waits(&tt, &none, 0, &mut j);
        assert_eq!(j, journey(506));
        // La course suivante supprimée : on garde la première.
        let mut avoid = Avoid::none(&tt);
        avoid.avoid_trips([(1, 0)]);
        let mut j = journey(590);
        shorten_waits(&tt, &avoid, 0, &mut j);
        assert_eq!(j, journey(590));
    }
}
