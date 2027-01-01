//! Calcul d'itinéraire : relie le réseau (`network.sqlite`) et le paquet
//! horaires (`timetable.bin`, mappé en mémoire) à l'algorithme RAPTOR.

use crate::network::{Exit, Network};
use crate::{Error, Result, walk_minutes};
pub use carbogo_raptor::Section;
use carbogo_raptor::{
    Avoid, Bound, Leg, Limits, Mode, NORMAL_WALK, Query, Raptor, ReverseTransfers, Timetable,
};
use memmap2::Mmap;
use std::fs::File;
use std::path::Path;
use std::sync::atomic::{AtomicUsize, Ordering};

/// Point de départ ou d'arrivée.
#[derive(Debug, Clone, PartialEq)]
pub enum Place {
    Station(u32),
    /// Toutes les gares à moins de `max_walk_m` à pied.
    Point {
        lat: f64,
        lon: f64,
    },
    /// Un point (adresse, position) et les gares choisies sur la carte pour y
    /// monter ou en descendre, avec la marche depuis ce point.
    Stations {
        lat: f64,
        lon: f64,
        stations: Vec<u32>,
    },
}

impl Place {
    /// Point de départ à pied, sauf pour une gare seule.
    pub fn point(&self) -> Option<(f64, f64)> {
        match *self {
            Place::Station(_) => None,
            Place::Point { lat, lon } | Place::Stations { lat, lon, .. } => Some((lat, lon)),
        }
    }
}

#[derive(Debug, Clone, PartialEq)]
pub struct PlanOptions {
    /// Jour du départ, en jours depuis le 1er janvier 1970 (heure de Paris).
    pub epoch_day: u32,
    /// Heure de départ, en minutes depuis minuit.
    pub minutes: u32,
    pub max_transfers: u8,
    pub avoid_lines: Vec<u32>,
    /// Modes à éviter (0 métro, 1 RER, 2 Transilien, 3 tram, 4 bus, 5 câble, 6 TER).
    pub avoid_modes: Vec<u32>,
    pub avoid_stations: Vec<u32>,
    /// Ne monter, descendre et changer que là où l'accès est annoncé sans escalier
    /// ([`Network::without_steps`]).
    pub step_free: bool,
    /// Tronçons de ligne interrompus ou déviés, d'après l'info trafic.
    pub closed_sections: Vec<Section>,
    /// Courses que les réseaux annoncent supprimées : jamais proposées.
    pub cancelled: Vec<CancelledTrip>,
    /// Moment où ces suppressions ont été lues, en minutes locales depuis le 1er janvier
    /// 1970 : une suppression sans date vise le passage le plus proche.
    pub cancelled_at: u32,
    /// Vitesse de marche en mètres par minute (75 = 4,5 km/h), correspondances comprises.
    pub walk_speed: f64,
    /// Distance de marche maximale au départ et à l'arrivée.
    pub max_walk_m: f64,
    /// Nombre de départs successifs à proposer en plus du front de Pareto.
    pub departures: u32,
}

/// Allure normale (4,5 km/h), à laquelle le builder calcule les correspondances des paquets.
const WALK_M_MIN: f64 = 75.0;

/// Bornes des paramètres d'une recherche (C35) : au-delà, l'entrée est refusée
/// plutôt que de donner un résultat vide ou un calcul démesuré.
pub const MAX_WALK_M: f64 = 50_000.0;
pub const MAX_SPEED_M_MIN: f64 = 2_000.0;
pub const MAX_QUERY_MINUTES: u32 = 2 * 1440;
pub const MAX_TRANSFERS: u8 = 10;
pub const MAX_DEPARTURES: u32 = 20;
pub const MAX_HORIZON: u32 = 1440;
pub const MAX_PER_DIRECTION: usize = 50;
/// Prochains passages d'une ligne : les 2 heures qui suivent (voir `Engine::next_rides`).
pub const NEXT_RIDES_HORIZON: u32 = 120;

/// Coordonnées utilisables : finies et dans les bornes du globe.
pub fn valid_point(lat: f64, lon: f64) -> bool {
    lat.is_finite()
        && lon.is_finite()
        && (-90.0..=90.0).contains(&lat)
        && (-180.0..=180.0).contains(&lon)
}

impl PlanOptions {
    /// Durée des correspondances à pied, en % de celle du paquet ([`Query::walk_pct`]).
    fn walk_pct(&self) -> u32 {
        let pct = f64::from(NORMAL_WALK) * WALK_M_MIN / self.walk_speed;
        pct.round().clamp(1.0, 10_000.0) as u32
    }

    /// Vérifie les paramètres (vitesse, rayon, heures, bornes) ; voir `MAX_*`.
    pub fn validate(&self) -> Result<()> {
        let bad = |m: &str| Err(Error::Invalid(format!("paramètre invalide : {m}")));
        if !(self.walk_speed.is_finite()
            && self.walk_speed > 0.0
            && self.walk_speed <= MAX_SPEED_M_MIN)
        {
            return bad("vitesse de marche");
        }
        if !(self.max_walk_m.is_finite() && (0.0..=MAX_WALK_M).contains(&self.max_walk_m)) {
            return bad("distance de marche");
        }
        if self.minutes > MAX_QUERY_MINUTES {
            return bad("heure");
        }
        if self.max_transfers > MAX_TRANSFERS {
            return bad("nombre de correspondances");
        }
        if self.departures > MAX_DEPARTURES {
            return bad("nombre de départs");
        }
        Ok(())
    }
}

impl Default for PlanOptions {
    fn default() -> Self {
        PlanOptions {
            epoch_day: 0,
            minutes: 0,
            max_transfers: 4,
            avoid_lines: Vec::new(),
            avoid_modes: Vec::new(),
            avoid_stations: Vec::new(),
            step_free: false,
            closed_sections: Vec::new(),
            cancelled: Vec::new(),
            cancelled_at: 0,
            walk_speed: WALK_M_MIN,
            max_walk_m: 1000.0,
            departures: 3,
        }
    }
}

/// Course annoncée supprimée par son réseau.
#[derive(Debug, Clone, PartialEq, Eq, Hash)]
pub struct CancelledTrip {
    /// `trip_id` GTFS, comme dans [`JourneyLeg::trip_id`].
    pub trip_id: String,
    /// Jour de service (depuis 1970) ; certains réseaux ne le donnent pas.
    pub service_day: Option<u32>,
}

/// Suppressions déjà cherchées dans le paquet : la demande et les courses trouvées.
type Cancelled = (Vec<CancelledTrip>, u32, Vec<(u32, u32)>);

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum LegKind {
    /// Trajet en véhicule.
    Ride,
    /// Marche (départ, arrivée ou correspondance entre deux gares).
    Walk,
    /// Changement de quai dans une même gare.
    Transfer,
    /// Vélo personnel jusqu'à la première gare (« Sobre », voir `Engine::suggest_sober`).
    Bike,
}

#[derive(Debug, Clone, PartialEq)]
pub struct JourneyLeg {
    pub kind: LegKind,
    pub line: Option<u32>,
    /// Gare de départ de l'étape (`None` pour la marche depuis un point GPS).
    pub from_station: Option<u32>,
    pub to_station: Option<u32>,
    /// Terminus de la course, pour afficher la direction.
    pub direction: Option<u32>,
    /// Minutes depuis minuit du jour de la requête (peut dépasser 1440).
    pub depart: u32,
    pub arrive: u32,
    /// Nombre d'arrêts parcourus.
    pub stops: u32,
    /// Coordonnées (lat, lon) des gares traversées, pour la carte.
    pub path: Vec<(f64, f64)>,
    /// En véhicule : gares desservies de la montée à la descente (comme `path`)
    /// et heure de passage à chacune (départ à la montée, arrivée ensuite),
    /// pour le guidage. Vides pour la marche.
    pub stations: Vec<u32>,
    pub times: Vec<u32>,
    /// En véhicule : `trip_id` GTFS de la course et son jour de service (jours
    /// depuis 1970), quand le paquet les garde et qu'une seule course GTFS
    /// correspond (C16). Sert à reconnaître la course dans le temps réel.
    pub trip_id: Option<String>,
    pub service_day: Option<u32>,
    /// Dernière marche : sortie à prendre dans la gare où l'on descend. Le chemin part d'elle.
    pub exit: Option<Exit>,
}

#[derive(Debug, Clone, PartialEq)]
pub struct JourneyPlan {
    pub depart: u32,
    pub arrive: u32,
    pub transfers: u32,
    pub legs: Vec<JourneyLeg>,
}

/// Bilan CO₂ d'un trajet (grammes de CO₂e), voir `crate::co2`.
#[derive(Debug, Clone, PartialEq)]
pub struct PlanCo2 {
    /// Pour chaque étape : distance parcourue (m) et émissions (g).
    pub legs: Vec<(f64, f64)>,
    pub trip_g: f64,
    /// Même déplacement en voiture.
    pub car_g: f64,
    /// Économie arrondie à 10 g, 0 si le trajet n'économise rien.
    pub saved_g: u32,
}

/// Un départ d'une course depuis une gare (prochains départs, composition manuelle).
/// `route`, `trip`, `day_offset`, `pos` désignent la course dans le paquet horaires
/// de la génération `dataset_id` : un départ d'une autre génération est refusé.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Departure {
    pub line: u32,
    /// Motif d'arrêts et rang de la course dans le paquet horaires.
    pub route: u32,
    pub trip: u32,
    /// Jour de service de la course par rapport à celui de la requête :
    /// -1 veille (après minuit), 0 jour même, +1 lendemain.
    pub day_offset: i8,
    /// Position de la gare de montée dans le motif.
    pub pos: u32,
    pub from_station: u32,
    /// Terminus.
    pub direction: u32,
    /// Minutes depuis minuit du jour de la requête.
    pub depart: u32,
    /// Génération du paquet horaires (0 : paquet de format 1, sans identifiant).
    pub dataset_id: u64,
}

/// Heure du repère d'un jour de service vers celui de la requête (C03) :
/// `raw` + `day_offset` × 1 440, `None` si négative ou hors u32.
pub fn query_minutes(raw: u32, day_offset: i8) -> Option<u32> {
    u32::try_from(i64::from(raw) + i64::from(day_offset) * 1440).ok()
}

/// Arrêt desservi par une course après la montée.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct TripStop {
    pub station: u32,
    pub pos: u32,
    pub arrive: u32,
}

/// Passes RAPTOR menées de front, au plus : au-delà, un téléphone chauffe sans
/// aller plus vite (peu de cœurs rapides).
const MAX_WORKERS: usize = 4;

fn workers() -> usize {
    std::thread::available_parallelism().map_or(1, |n| n.get().min(MAX_WORKERS))
}

/// Lance `f` sur chaque tâche, sur plusieurs fils, et rend les résultats dans
/// l'ordre des tâches : le résultat ne dépend pas du nombre de cœurs.
fn run_passes<J: Sync, T: Send>(
    tt: &Timetable,
    jobs: &[J],
    f: impl Fn(&mut Raptor, &J) -> T + Sync,
) -> Vec<T> {
    let threads = workers().min(jobs.len());
    if threads <= 1 {
        let mut raptor = Raptor::new(tt);
        return jobs.iter().map(|j| f(&mut raptor, j)).collect();
    }
    let next = AtomicUsize::new(0);
    let work = || {
        let mut raptor = Raptor::new(tt);
        let mut done = Vec::new();
        loop {
            let i = next.fetch_add(1, Ordering::Relaxed);
            let Some(job) = jobs.get(i) else {
                return done;
            };
            done.push((i, f(&mut raptor, job)));
        }
    };
    let mut all: Vec<(usize, T)> = std::thread::scope(|s| {
        let handles: Vec<_> = (1..threads).map(|_| s.spawn(work)).collect();
        let mut all = work();
        for h in handles {
            all.extend(h.join().expect("passe RAPTOR"));
        }
        all
    });
    all.sort_by_key(|(i, _)| *i);
    all.into_iter().map(|(_, t)| t).collect()
}

pub struct Engine {
    pub network: Network,
    mmap: Mmap,
    /// Arrêts du paquet horaires de chaque gare.
    station_stops: Vec<Vec<u32>>,
    /// Correspondances inversées, construites au premier « Arriver à ».
    reverse_transfers: std::sync::OnceLock<ReverseTransfers>,
    /// Dernières suppressions demandées : une recherche en a besoin à chaque passe.
    cancelled: std::sync::Mutex<Option<Cancelled>>,
}

/// Départ le plus tardif trouvé par [`Engine::latest_journeys`].
struct Latest {
    depart: u32,
    journeys: Vec<carbogo_raptor::Journey>,
    limits: Option<Limits>,
}

impl Engine {
    /// Ouvre un paquet en vérifiant tout son contenu.
    pub fn open(network_path: &Path, timetable_path: &Path) -> Result<Engine> {
        Self::open_with(network_path, timetable_path, true)
    }

    /// Ouvre un paquet que [`Engine::open`] a déjà accepté, sans relire tous les horaires :
    /// à chaque lancement, cette relecture prendrait l'essentiel du temps d'ouverture. Les
    /// tailles, la génération et le contenu de la base réseau (sauf les courses GTFS) restent
    /// contrôlés.
    pub fn open_verified(network_path: &Path, timetable_path: &Path) -> Result<Engine> {
        Self::open_with(network_path, timetable_path, false)
    }

    /// Relit tout, pages de la base réseau comprises : pour savoir si une recherche qui échoue
    /// vient de fichiers abîmés sur le téléphone.
    pub fn check_files(network_path: &Path, timetable_path: &Path) -> Result<()> {
        Self::open(network_path, timetable_path)?
            .network
            .quick_check()
    }

    fn open_with(network_path: &Path, timetable_path: &Path, full: bool) -> Result<Engine> {
        let network = Network::open_with(network_path, full)?;
        let file = File::open(timetable_path)?;
        // SAFETY : le fichier est remplacé de façon atomique (renommage) lors des
        // mises à jour et jamais modifié en place, donc la projection reste valide.
        let mmap = unsafe { Mmap::map(&file)? };
        // Vérification complète une fois par génération (C17) ; les requêtes
        // relisent ensuite l'en-tête et les tailles en temps constant.
        let tt = if full {
            Timetable::from_bytes_checked(&mmap)?
        } else {
            Timetable::from_bytes(&mmap)?
        };
        // Les deux fichiers doivent venir de la même génération (C05).
        let meta_id = network.meta("dataset_id");
        if tt.header.version >= 2 || meta_id.is_some() {
            let expected = format!("{:016x}", tt.dataset_id());
            if meta_id.as_deref() != Some(expected.as_str()) {
                return Err(Error::Invalid(
                    "paquet horaires et base réseau de générations différentes".into(),
                ));
            }
        }
        if network
            .max_trip()?
            .is_some_and(|t| t as usize >= tt.trip_calendar.len())
        {
            return Err(Error::Invalid(
                "paquet horaires et base réseau incompatibles (courses)".into(),
            ));
        }
        if tt.header.n_lines as usize != network.lines().len() {
            return Err(Error::Invalid(
                "paquet horaires et base réseau incompatibles (lignes)".into(),
            ));
        }
        let mut station_stops = vec![Vec::new(); network.stations().len()];
        for (stop, &st) in tt.stop_station.iter().enumerate() {
            match station_stops.get_mut(st as usize) {
                Some(v) => v.push(stop as u32),
                None => {
                    return Err(Error::Invalid(
                        "paquet horaires et base réseau incompatibles".into(),
                    ));
                }
            }
        }
        Ok(Engine {
            network,
            mmap,
            station_stops,
            reverse_transfers: Default::default(),
            cancelled: Default::default(),
        })
    }

    pub(crate) fn timetable(&self) -> Timetable<'_> {
        // Déjà vérifié à l'ouverture.
        Timetable::from_bytes(&self.mmap).expect("paquet horaires vérifié à l'ouverture")
    }

    /// Identifiant de génération du paquet (0 pour un paquet de format 1).
    pub fn dataset_id(&self) -> u64 {
        self.timetable().dataset_id()
    }

    /// Vérifie qu'un lieu désigne des gares connues et des coordonnées valides.
    fn check_place(&self, place: &Place) -> Result<()> {
        let n = self.network.stations().len() as u32;
        let ok = match place {
            Place::Station(s) => *s < n,
            Place::Point { lat, lon } => valid_point(*lat, *lon),
            Place::Stations { lat, lon, stations } => {
                valid_point(*lat, *lon) && stations.iter().all(|&s| s < n)
            }
        };
        if ok {
            Ok(())
        } else {
            Err(Error::Invalid(
                "lieu invalide (gare inconnue ou coordonnées)".into(),
            ))
        }
    }

    fn check_request(&self, from: &Place, to: &Place, opts: &PlanOptions) -> Result<u32> {
        opts.validate()?;
        self.check_place(from)?;
        self.check_place(to)?;
        self.check_day(opts.epoch_day)
    }

    /// Premier et dernier jour couverts par les horaires (jours depuis 1970).
    pub fn service_days(&self) -> (u32, u32) {
        let h = self.timetable().header;
        (h.start_day, h.start_day + h.num_days - 1)
    }

    fn endpoints(&self, place: &Place, opts: &PlanOptions) -> Vec<(u32, u32)> {
        let stops_of = |s: u32, w: u32| {
            self.station_stops
                .get(s as usize)
                .into_iter()
                .flatten()
                .map(move |&x| (x, w))
        };
        match place {
            Place::Station(s) => stops_of(*s, 0).collect(),
            Place::Point { lat, lon } => self
                .network
                .nearby(*lat, *lon, opts.max_walk_m, 40)
                .into_iter()
                .flat_map(|(s, d)| stops_of(s, walk_minutes(d, opts.walk_speed)))
                .collect(),
            Place::Stations { lat, lon, stations } => stations
                .iter()
                .filter_map(|&s| self.network.station(s).map(|st| (s, st)))
                .flat_map(|(s, st)| {
                    let d = crate::distance_m((*lat, *lon), (st.lat, st.lon));
                    stops_of(s, walk_minutes(d, opts.walk_speed))
                })
                .collect(),
        }
    }

    /// Une étape à bord de `section.line`, qui dessert ces gares, emprunte-t-elle le tronçon interrompu ?
    pub fn crosses(&self, section: &Section, stations: &[u32]) -> bool {
        carbogo_raptor::crosses(&self.timetable(), section, stations)
    }

    /// Les lignes à éviter, avec toutes celles des modes à éviter. Le mode vient du réseau :
    /// `timetable.bin` note un bateau comme un bus ([`Mode::in_timetable`]).
    fn avoided_lines(&self, lines: &[u32], modes: &[Mode]) -> Vec<u32> {
        let of_modes = self.network.lines().iter().enumerate();
        of_modes
            .filter(|(_, l)| Mode::from_u32(l.mode).is_some_and(|m| modes.contains(&m)))
            .map(|(i, _)| i as u32)
            .chain(lines.iter().copied())
            .collect()
    }

    /// Ce que la recherche évite : lignes, modes, gares et courses supprimées.
    fn avoid(
        &self,
        tt: &Timetable,
        opts: &PlanOptions,
        lines: &[u32],
        modes: &[Mode],
    ) -> Result<Avoid> {
        let lines = self.avoided_lines(lines, modes);
        let mut a = Avoid::new(tt, &lines, &[], &opts.avoid_stations);
        a.avoid_trips(self.cancelled_trips(tt, opts)?);
        a.avoid_sections(tt, &opts.closed_sections);
        self.avoid_steps(tt, opts, &mut a);
        Ok(a)
    }

    /// « Sans escaliers » : les gares à escaliers sont traversées à bord, sans y monter ni descendre.
    fn avoid_steps(&self, tt: &Timetable, opts: &PlanOptions, a: &mut Avoid) {
        if opts.step_free {
            a.avoid_boarding(tt, |line, station| {
                !self.network.without_steps(station, line)
            });
        }
    }

    /// Courses du paquet supprimées : (rang global, jour du paquet). Une course du paquet
    /// peut réunir plusieurs courses GTFS identiques : elle n'est écartée que si toutes
    /// le sont ce jour-là.
    fn cancelled_trips(&self, tt: &Timetable, opts: &PlanOptions) -> Result<Vec<(u32, u32)>> {
        /// Une même course revient chaque jour : à moins de 12 h, c'est le passage le plus proche.
        const NEAREST: i64 = 12 * 60;
        if opts.cancelled.is_empty() {
            return Ok(Vec::new());
        }
        let mut last = self.cancelled.lock().unwrap_or_else(|e| e.into_inner());
        if let Some((asked, at, trips)) = last.as_ref()
            && *asked == opts.cancelled
            && *at == opts.cancelled_at
        {
            return Ok(trips.clone());
        }
        let mut wanted: std::collections::HashMap<&str, Vec<Option<u32>>> = Default::default();
        for c in &opts.cancelled {
            wanted.entry(&c.trip_id).or_default().push(c.service_day);
        }
        let near = |trip: u32, day: u32| {
            let r = tt.route_trips_idx.partition_point(|&t| t <= trip) - 1;
            let k = (trip - tt.route_trips_idx[r]) as usize;
            let depart = tt.departures[tt.time_index(r, k, 0)] as i64;
            let at = (tt.header.start_day + day) as i64 * 1440 + depart;
            (at - opts.cancelled_at as i64).abs() < NEAREST
        };
        let trips = self.network.trips_all(|id, trip, day| {
            wanted.get(id).is_some_and(|days| {
                days.iter().any(|d| match d {
                    Some(d) => *d == tt.header.start_day + day,
                    None => near(trip, day),
                })
            })
        })?;
        *last = Some((opts.cancelled.clone(), opts.cancelled_at, trips.clone()));
        Ok(trips)
    }

    /// Calcule les trajets : le plus rapide, ceux avec moins de correspondances,
    /// puis quelques départs suivants. Triés par heure d'arrivée.
    pub fn plan(&self, from: Place, to: Place, opts: &PlanOptions) -> Result<Vec<JourneyPlan>> {
        self.plan_with(&from, &to, opts, false)
    }

    /// `shorten` : partir plus tard plutôt qu'attendre longtemps en route, comme `suggest`.
    fn plan_with(
        &self,
        from: &Place,
        to: &Place,
        opts: &PlanOptions,
        shorten: bool,
    ) -> Result<Vec<JourneyPlan>> {
        let tt = self.timetable();
        let day = self.check_request(from, to, opts)?;
        let modes: Vec<Mode> = opts
            .avoid_modes
            .iter()
            .filter_map(|&m| Mode::from_u32(m))
            .collect();
        let avoid = self.avoid(&tt, opts, &opts.avoid_lines, &modes)?;
        let query = Query {
            origins: self.endpoints(from, opts),
            targets: self.endpoints(to, opts),
            day,
            depart: opts.minutes,
            max_transfers: opts.max_transfers,
            walk_pct: opts.walk_pct(),
        };
        if query.origins.is_empty() || query.targets.is_empty() {
            return Ok(Vec::new());
        }
        let mut raptor = Raptor::new(&tt);
        let mut journeys = raptor.route(&query, &avoid);
        if opts.departures > 0 {
            journeys.extend(raptor.successive(&query, &avoid, opts.departures as usize + 1));
        }
        if shorten {
            for j in &mut journeys {
                carbogo_raptor::shorten_waits(&tt, &avoid, day, j);
            }
        }
        let kept = prune(journeys);
        Ok(kept
            .iter()
            .map(|j| self.describe(&tt, day, j, from, to, opts))
            .collect())
    }

    /// Toutes les possibilités réalistes, dans l'ordre d'affichage « Suggérés » :
    /// calcul de base (avec les départs des 20 minutes suivantes), calcul sans
    /// bus, puis des alternatives en interdisant tour à tour la ligne principale
    /// de chaque trajet trouvé. Doublons retirés ; un trajet plus lent de plus
    /// 10 à 30 min (selon la durée du trajet) que le plus rapide, sans moins de
    /// correspondances, est écarté, ainsi qu'un trajet battu sur tous les plans
    /// (voir `drop_dominated`).
    /// Tri : trajets sans bus d'abord, puis avec bus ; chacun par heure
    /// d'arrivée, puis correspondances, puis marche.
    pub fn suggest(&self, from: Place, to: Place, opts: &PlanOptions) -> Result<Vec<JourneyPlan>> {
        let mut plans = self.suggest_by(from.clone(), to.clone(), opts, Bound::NONE)?;
        let next = self.other_trains(&from, &to, opts, &plans, false)?;
        if !next.is_empty() {
            plans.extend(next);
            plans.sort_by_key(|p| (self.has_bus(p), p.arrive));
            plans = self.drop_dominated(plans);
        }
        Ok(plans)
    }

    /// Le train d'après, ou celui d'avant si `earlier` (« Arriver à »), des trajets en RER,
    /// Transilien, TER ou Intercités sans métro (demande du 31/12) : avec deux trains par heure,
    /// `suggest` n'en voyait souvent qu'un, l'autre partant après sa fenêtre de 20 min. Une
    /// recherche par ensemble de modes, limitée à ces modes : le train suivant est souvent
    /// d'une autre ligne (Paris - Chartres, puis Paris - Chartres - Le Mans). Rien si `plans`
    /// l'a déjà, ou s'il part à une heure ou plus du premier.
    fn other_trains(
        &self,
        from: &Place,
        to: &Place,
        opts: &PlanOptions,
        plans: &[JourneyPlan],
        earlier: bool,
    ) -> Result<Vec<JourneyPlan>> {
        const HOUR: u32 = 60;
        const MAX_SETS: usize = 3;
        // Du plus proche au plus loin de l'heure demandée : le premier de chaque ensemble sert de repère.
        let mut firsts: Vec<(Vec<u32>, &JourneyPlan)> = Vec::new();
        let mut ordered: Vec<&JourneyPlan> = plans.iter().collect();
        ordered.sort_by_key(|p| {
            let time = if earlier {
                u32::MAX - p.depart
            } else {
                p.arrive
            };
            (time, p.transfers)
        });
        for p in ordered {
            let modes = self.modes_of(p);
            if trains_without_metro(&modes) && !firsts.iter().any(|(m, _)| *m == modes) {
                firsts.push((modes, p));
            }
        }
        firsts.truncate(MAX_SETS);
        let mut out: Vec<JourneyPlan> = Vec::new();
        for (modes, first) in firsts {
            // Une correspondance de plus est admise, mais un train aussi simple passe avant.
            let is_other = |p: &JourneyPlan| {
                p.transfers <= first.transfers + 1
                    && if earlier {
                        p.arrive < first.arrive
                            && p.depart < first.depart
                            && p.depart + HOUR > first.depart
                    } else {
                        p.arrive > first.arrive
                            && p.depart > first.depart
                            && p.depart < first.depart + HOUR
                    }
            };
            if plans
                .iter()
                .chain(&out)
                .any(|p| is_other(p) && trains_without_metro(&self.modes_of(p)))
            {
                continue;
            }
            let mut only = opts.clone();
            only.departures = 0;
            only.avoid_modes.extend(
                (0..)
                    .map_while(Mode::from_u32)
                    .map(|m| m as u32)
                    .filter(|m| !modes.contains(m)),
            );
            let found = if earlier {
                let Some(deadline) = first.arrive.checked_sub(1) else {
                    continue;
                };
                let day = self.check_day(opts.epoch_day)?;
                let latest = self.latest_journeys(from, to, &only, 0, deadline, 0)?;
                prune(latest.map(|l| l.journeys).unwrap_or_default())
                    .iter()
                    .map(|j| self.describe(&self.timetable(), day, j, from, to, opts))
                    .collect()
            } else {
                only.minutes = first.depart + 1;
                if only.minutes > MAX_QUERY_MINUTES {
                    continue;
                }
                self.plan_with(from, to, &only, true)?
            };
            out.extend(
                found
                    .into_iter()
                    .filter(|p| is_other(p) && trains_without_metro(&self.modes_of(p)))
                    .min_by_key(|p| (p.transfers > first.transfers, p.arrive, p.transfers)),
            );
        }
        Ok(out)
    }

    /// Modes des véhicules d'un trajet, sans doublon et triés.
    fn modes_of(&self, p: &JourneyPlan) -> Vec<u32> {
        let mut modes: Vec<u32> = p
            .legs
            .iter()
            .filter_map(|l| self.network.line(l.line?))
            .map(|l| l.mode)
            .collect();
        modes.sort_unstable();
        modes.dedup();
        modes
    }

    /// Comme [`Engine::suggest`], limité aux trajets qui respectent `bound`.
    fn suggest_by(
        &self,
        from: Place,
        to: Place,
        opts: &PlanOptions,
        bound: Bound,
    ) -> Result<Vec<JourneyPlan>> {
        const WINDOW: u32 = 20;
        const MAX_DISTINCT: usize = 10;
        const SLOWER_MAX: u32 = 30;
        const SLOWER_MIN: u32 = 10;
        /// Un trajet avec moins de correspondances peut arriver plus tard : le temps du
        /// trajet le plus rapide une fois encore, plus cette marge (minutes).
        const SIMPLER_MAX: u32 = 60;
        /// Marche maximale (m) au départ et à l'arrivée pour les trajets « marche courte ».
        const SHORT_WALK_M: f64 = 400.0;
        let tt = self.timetable();
        let day = self.check_request(&from, &to, opts)?;
        let base_modes: Vec<Mode> = opts
            .avoid_modes
            .iter()
            .filter_map(|&m| Mode::from_u32(m))
            .collect();
        let query = Query {
            origins: self.endpoints(&from, opts),
            targets: self.endpoints(&to, opts),
            day,
            depart: opts.minutes,
            max_transfers: opts.max_transfers,
            walk_pct: opts.walk_pct(),
        };
        if query.origins.is_empty() || query.targets.is_empty() {
            return Ok(Vec::new());
        }
        let cancelled = self.cancelled_trips(&tt, opts)?;
        let avoid_with = |lines: &[u32], modes: &[Mode]| {
            let mut l = opts.avoid_lines.clone();
            l.extend_from_slice(lines);
            let mut m = base_modes.clone();
            m.extend_from_slice(modes);
            let l = self.avoided_lines(&l, &m);
            let mut a = Avoid::new(&tt, &l, &[], &opts.avoid_stations);
            a.avoid_trips(cancelled.iter().copied());
            a.avoid_sections(&tt, &opts.closed_sections);
            self.avoid_steps(&tt, opts, &mut a);
            a
        };
        let lines_of = |j: &carbogo_raptor::Journey| -> Vec<u32> {
            j.rides()
                .filter_map(|l| match l {
                    Leg::Ride { route, .. } => Some(tt.route_line[*route as usize]),
                    _ => None,
                })
                .collect()
        };

        // Passes indépendantes, menées de front ; leurs trajets sont ajoutés dans cet ordre.
        // 1. Base, tous modes, et départs suivants dans la fenêtre.
        let base = avoid_with(&[], &[]);
        // 2. Sans bus.
        let no_bus = avoid_with(&[], &[Mode::Bus]);
        let mut passes = vec![(&query, &base, true), (&query, &no_bus, false)];
        // 2 bis. Marche courte au départ et à l'arrivée : une longue marche vers une
        // gare plus lointaine arrive souvent aussi tôt sans correspondance et cache
        // les trajets qui y vont en transport (retour du 18/12 : Porte de Saint-Ouen →
        // Les Grésillons ne proposait que « 17 min à pied puis RER C », jamais
        // « T3b puis RER C » ni « 13, 14 puis RER C »).
        let near = (opts.max_walk_m > SHORT_WALK_M).then(|| {
            let short = PlanOptions {
                max_walk_m: SHORT_WALK_M,
                ..opts.clone()
            };
            Query {
                origins: self.endpoints(&from, &short),
                targets: self.endpoints(&to, &short),
                ..query.clone()
            }
        });
        if let Some(near) = &near
            && !near.origins.is_empty()
            && !near.targets.is_empty()
        {
            passes.push((near, &base, false));
            passes.push((near, &no_bus, false));
        }
        let mut found: Vec<carbogo_raptor::Journey> =
            run_passes(&tt, &passes, |raptor, &(q, avoid, following)| {
                let mut journeys = raptor.route_by(q, avoid, bound);
                if following {
                    let last = opts.minutes + WINDOW;
                    let next = raptor.successive_from(q, avoid, 6, &journeys, last, bound);
                    journeys.extend(next);
                }
                journeys
            })
            .into_iter()
            .flatten()
            .collect();
        // 3. Alternatives : interdire la ligne principale de chaque trajet. Les lignes
        // principales des trajets suivants, déjà connues, sont calculées d'avance de
        // front ; elles sont prises dans le même ordre que l'une après l'autre.
        // Pour « Arriver à », les trajets arrivés trop tard ne sont pas là pour donner
        // d'autres lignes à interdire : la deuxième ligne de chaque trajet l'est aussi.
        let ranks = if bound.limits.is_some() { 2 } else { 1 };
        let mut ahead: std::collections::HashMap<u32, Vec<carbogo_raptor::Journey>> =
            Default::default();
        let mut banned: Vec<u32> = Vec::new();
        let (mut i, mut rank) = (0, 0);
        while distinct(&found, &lines_of) < MAX_DISTINCT && banned.len() < MAX_DISTINCT {
            if i == found.len() {
                (i, rank) = (0, rank + 1);
                if rank == ranks || found.is_empty() {
                    break;
                }
            }
            if let Some(main) = main_line(&tt, &found[i], rank)
                && !banned.contains(&main)
            {
                if !ahead.contains_key(&main) {
                    let batch = workers().min(MAX_DISTINCT - banned.len());
                    let mut lines = vec![main];
                    for m in found[i + 1..]
                        .iter()
                        .filter_map(|j| main_line(&tt, j, rank))
                    {
                        if lines.len() >= batch {
                            break;
                        }
                        if !banned.contains(&m) && !lines.contains(&m) && !ahead.contains_key(&m) {
                            lines.push(m);
                        }
                    }
                    let journeys = run_passes(&tt, &lines, |raptor, &line| {
                        raptor.route_by(&query, &avoid_with(&[line], &[]), bound)
                    });
                    ahead.extend(lines.into_iter().zip(journeys));
                }
                banned.push(main);
                found.extend(ahead.remove(&main).unwrap_or_default());
            }
            i += 1;
        }

        // Partir plus tard plutôt qu'attendre longtemps en route.
        for j in &mut found {
            carbogo_raptor::shorten_waits(&tt, &base, day, j);
        }

        // Dédoublonnage : une même signature commerciale (ligne, gare de montée,
        // gare de descente de chaque étape) garde au plus deux départs ; deux
        // branches ou gares de montée différentes d'une même ligne restent (C04).
        // Tout à pied, un seul départ : partir une minute plus tard n'est pas un autre trajet.
        found.sort_by_key(|j| (j.arrive, j.transfers, std::cmp::Reverse(j.depart)));
        let mut per_seq: std::collections::HashMap<Vec<(u32, u32, u32)>, Vec<u32>> =
            Default::default();
        found.retain(|j| {
            let signature = commercial_signature(&tt, j);
            let most = if signature.is_empty() { 1 } else { 2 };
            let deps = per_seq.entry(signature).or_default();
            if deps.contains(&j.depart) || deps.len() >= most {
                return false;
            }
            deps.push(j.depart);
            true
        });
        if let Some(fastest) = found.first().cloned() {
            // Retard admis proportionnel au trajet (retour du 18/12 : pour un trajet de
            // 2 min en RER C, « 177 puis 166 » arrivant 27 min plus tard n'a pas d'intérêt) :
            // le temps jusqu'à l'arrivée la plus tôt, entre SLOWER_MIN et SLOWER_MAX.
            let wait = fastest.arrive.saturating_sub(opts.minutes);
            let slack = wait.clamp(SLOWER_MIN, SLOWER_MAX);
            // Sans cette limite, un bus de nuit direct était proposé le matin (retour du 28/12 :
            // Montparnasse → Gare de Lyon à 8 h 40, N02 à 23 h 55).
            let simpler = fastest.arrive + wait + SIMPLER_MAX;
            let on_time: std::collections::HashSet<Vec<u32>> = found
                .iter()
                .filter(|j| j.arrive <= fastest.arrive + slack)
                .map(lines_of)
                .collect();
            // Les départs suivants d'une suite de lignes déjà retenue restent (« Aussi à »).
            found.retain(|j| {
                j.arrive <= fastest.arrive + slack
                    || (j.transfers < fastest.transfers && j.arrive <= simpler)
                    || on_time.contains(&lines_of(j))
            });
        }
        found.sort_by_key(|j| (j.arrive, j.transfers, walk_of(j)));
        let mut plans: Vec<JourneyPlan> = found
            .iter()
            .map(|j| self.describe(&tt, day, j, &from, &to, opts))
            .collect();
        // Tri après `describe`, qui avance l'arrivée d'un trajet tout à pied.
        plans.sort_by_key(|p| (self.has_bus(p), p.arrive));
        Ok(self.drop_dominated(plans))
    }

    /// Retire les trajets qu'un autre bat sur tous les plans à la fois (retour du
    /// 18/12 : « RER C puis T1 » proposé alors que « RER C puis marche » part à la
    /// même heure, arrive plus tôt, sans correspondance ni plus de marche) : un
    /// trajet est écarté s'il en existe un autre qui part au plus tôt à la même
    /// heure, arrive au plus tard à la même heure, avec au plus autant de
    /// correspondances, de marche et de CO₂ (au gramme près), et mieux sur au moins
    /// un point. À égalité parfaite, les deux restent (ROUT-16).
    pub fn drop_dominated(&self, plans: Vec<JourneyPlan>) -> Vec<JourneyPlan> {
        let score: Vec<(i64, u32, u32, u32, i64)> = plans
            .iter()
            .map(|p| {
                let walk = p
                    .legs
                    .iter()
                    .filter(|l| l.kind != LegKind::Ride && l.kind != LegKind::Bike)
                    .map(|l| l.arrive.saturating_sub(l.depart))
                    .sum();
                (
                    -i64::from(p.depart),
                    p.arrive,
                    p.transfers,
                    walk,
                    self.co2(p).trip_g.round() as i64,
                )
            })
            .collect();
        let beats = |a: &(i64, u32, u32, u32, i64), b: &(i64, u32, u32, u32, i64)| {
            a.0 <= b.0 && a.1 <= b.1 && a.2 <= b.2 && a.3 <= b.3 && a.4 <= b.4 && a != b
        };
        plans
            .into_iter()
            .enumerate()
            .filter(|(i, _)| !score.iter().any(|a| beats(a, &score[*i])))
            .map(|(_, p)| p)
            .collect()
    }

    /// « Sobre » : trajets mixtes, à vélo (vélo personnel garé à la gare) ou à pied
    /// jusqu'à une gare, puis en transport, avec au plus `SOFT_MAX` minutes de vélo
    /// et de marche en tout : au départ (stationnement du vélo compris), à l'arrivée
    /// et aux correspondances à pied entre deux gares (C08). Un changement de quai
    /// dans une même gare ne compte pas. Les transports sans bus sont cherchés
    /// d'abord (le bus émet le plus par km), puis tous modes. Triés par CO₂ puis
    /// par heure d'arrivée ; une seule proposition par suite de lignes et par mode
    /// d'accès. Vide si le départ n'est pas un point ou une gare connue.
    pub fn suggest_sober(
        &self,
        from: Place,
        to: Place,
        opts: &PlanOptions,
    ) -> Result<Vec<JourneyPlan>> {
        /// Vélo et marche, au total, au départ, à l'arrivée et entre deux gares (minutes).
        const SOFT_MAX: u32 = 30;
        /// Vélo à 12 km/h, comme le vélo de l'app (retour du 18/12 : 15 km/h
        /// donnait 15 min là où Citymapper en compte 22).
        const BIKE_M_MIN: f64 = 200.0;
        /// Garer et attacher le vélo à la gare.
        const PARK_MIN: u32 = 2;
        const KEEP: usize = 4;
        let tt = self.timetable();
        let day = self.check_request(&from, &to, opts)?;
        let Some((lat, lon)) = from.point().or_else(|| match from {
            Place::Station(s) => self.network.station(s).map(|st| (st.lat, st.lon)),
            _ => None,
        }) else {
            return Ok(Vec::new());
        };
        let targets = self.endpoints(&to, opts);
        if targets.is_empty() {
            return Ok(Vec::new());
        }
        let base_modes: Vec<Mode> = opts
            .avoid_modes
            .iter()
            .filter_map(|&m| Mode::from_u32(m))
            .collect();
        let no_bus = {
            let mut m = base_modes.clone();
            m.push(Mode::Bus);
            m
        };
        let mut raptor = Raptor::new(&tt);
        let mut out: Vec<(bool, JourneyPlan)> = Vec::new();
        for bike in [true, false] {
            let speed = if bike { BIKE_M_MIN } else { opts.walk_speed };
            let access = PlanOptions {
                walk_speed: speed,
                ..opts.clone()
            };
            let extra = if bike { PARK_MIN } else { 0 };
            let radius = (SOFT_MAX - extra) as f64 * speed / 1.3;
            let origins: Vec<(u32, u32)> = self
                .network
                .nearby(lat, lon, radius, 400)
                .into_iter()
                .map(|(s, d)| (s, walk_minutes(d, speed) + extra))
                .filter(|&(_, m)| m <= SOFT_MAX)
                .flat_map(|(s, m)| {
                    self.station_stops
                        .get(s as usize)
                        .into_iter()
                        .flatten()
                        .map(move |&x| (x, m))
                })
                .collect();
            if origins.is_empty() {
                continue;
            }
            let query = Query {
                origins,
                targets: targets.clone(),
                day,
                depart: opts.minutes,
                max_transfers: opts.max_transfers,
                walk_pct: opts.walk_pct(),
            };
            for modes in [&no_bus, &base_modes] {
                let avoid = self.avoid(&tt, opts, &opts.avoid_lines, modes)?;
                for mut j in raptor.route(&query, &avoid) {
                    carbogo_raptor::shorten_waits(&tt, &avoid, day, &mut j);
                    let soft: u32 = j
                        .legs
                        .iter()
                        .map(|l| match l {
                            Leg::Access { minutes, .. } | Leg::Egress { minutes, .. } => *minutes,
                            Leg::Walk { from, to, minutes }
                                if tt.stop_station[*from as usize]
                                    != tt.stop_station[*to as usize] =>
                            {
                                *minutes
                            }
                            _ => 0,
                        })
                        .sum();
                    if soft > SOFT_MAX || !j.rides().any(|_| true) {
                        continue;
                    }
                    let mut plan =
                        self.describe(&tt, day, &j, &Place::Point { lat, lon }, &to, &access);
                    if bike {
                        // Le premier trajet à pied devient le vélo ; sans lui (gare au point de
                        // départ), ce n'est pas un trajet mixte.
                        match plan.legs.first_mut() {
                            Some(l) if l.kind == LegKind::Walk && l.from_station.is_none() => {
                                l.kind = LegKind::Bike
                            }
                            _ => continue,
                        }
                    }
                    out.push((bike, plan));
                }
            }
        }
        // Le moins de CO₂ d'abord, puis l'arrivée ; une proposition par suite de lignes et par accès.
        let mut scored: Vec<(f64, bool, JourneyPlan)> = out
            .into_iter()
            .map(|(b, p)| (self.co2(&p).trip_g, b, p))
            .collect();
        // Au gramme près : les 0,17 g/km du vélo ne départagent pas deux trajets.
        scored.sort_by(|a, b| {
            a.0.round()
                .total_cmp(&b.0.round())
                .then(a.2.arrive.cmp(&b.2.arrive))
                .then(a.2.transfers.cmp(&b.2.transfers))
        });
        let mut seen = std::collections::HashSet::new();
        Ok(scored
            .into_iter()
            .filter(|(_, b, p)| {
                seen.insert((*b, p.legs.iter().filter_map(|l| l.line).collect::<Vec<_>>()))
            })
            .take(KEEP)
            .map(|(_, _, p)| p)
            .collect())
    }

    /// Départ le plus tardif qui arrive au plus tard à `deadline` (C02), pour les
    /// options données (correspondances, évitements, marche). `None` s'il n'existe
    /// aucun trajet partant après `earliest` et arrivé à temps.
    pub fn latest_departure(
        &self,
        from: &Place,
        to: &Place,
        opts: &PlanOptions,
        earliest: u32,
        deadline: u32,
    ) -> Result<Option<u32>> {
        let found = self.latest_journeys(from, to, opts, earliest, deadline, 0)?;
        Ok(found.map(|l| l.depart))
    }

    /// Comme [`Engine::latest_departure`], avec les trajets de ce départ. Une
    /// recherche inversée depuis l'heure voulue donne l'heure de départ, puis une
    /// recherche normale à cette heure donne les trajets. Les heures limites
    /// rendues valent pour les recherches parties jusqu'à `keep` minutes plus tôt.
    fn latest_journeys(
        &self,
        from: &Place,
        to: &Place,
        opts: &PlanOptions,
        earliest: u32,
        deadline: u32,
        keep: u32,
    ) -> Result<Option<Latest>> {
        let tt = self.timetable();
        let day = self.check_request(from, to, opts)?;
        let modes: Vec<Mode> = opts
            .avoid_modes
            .iter()
            .filter_map(|&m| Mode::from_u32(m))
            .collect();
        let avoid = self.avoid(&tt, opts, &opts.avoid_lines, &modes)?;
        let mut query = Query {
            origins: self.endpoints(from, opts),
            targets: self.endpoints(to, opts),
            day,
            depart: earliest,
            max_transfers: opts.max_transfers,
            walk_pct: opts.walk_pct(),
        };
        if query.origins.is_empty() || query.targets.is_empty() {
            return Ok(None);
        }
        let transfers = self
            .reverse_transfers
            .get_or_init(|| ReverseTransfers::new(&tt));
        let Some((depart, limits)) =
            carbogo_raptor::latest_departure(&tt, transfers, &query, &avoid, deadline, keep)
        else {
            return Ok(None);
        };
        let mut raptor = Raptor::new(&tt);
        query.depart = depart;
        let bound = Bound {
            deadline,
            limits: Some(&limits),
        };
        let journeys = raptor.route_by(&query, &avoid, bound);
        if !journeys.is_empty() {
            return Ok(Some(Latest {
                depart,
                journeys,
                limits: Some(limits),
            }));
        }
        // Rare : le trajet trouvé prend une course du lendemain partie trop
        // longtemps après `depart` pour la recherche normale (NEXT_DAY_HORIZON).
        // Le départ est alors cherché plus tôt, par essais successifs : fenêtres de
        // 15, 30, 60… min, puis dichotomie.
        let mut at = |t: u32| {
            query.depart = t;
            raptor.route_by(&query, &avoid, Bound::by(deadline))
        };
        let mut window = 15u32;
        let mut hi = depart;
        let (mut lo, mut journeys) = loop {
            let t = depart.saturating_sub(window).max(earliest);
            let journeys = at(t);
            if !journeys.is_empty() {
                break (t, journeys);
            }
            if t == earliest {
                return Ok(None);
            }
            hi = t;
            window = window.saturating_mul(2);
        };
        // `lo` convient, `hi` ne convient pas.
        while hi - lo > 1 {
            let mid = lo + (hi - lo) / 2;
            let found = at(mid);
            if found.is_empty() {
                hi = mid;
            } else {
                (lo, journeys) = (mid, found);
            }
        }
        Ok(Some(Latest {
            depart: lo,
            journeys,
            limits: None,
        }))
    }

    /// « Arriver à » : `opts.minutes` est l'heure d'arrivée voulue. Le départ le
    /// plus tardif possible est trouvé exactement (`latest_journeys`, depuis
    /// minuit du jour demandé) ; on y ajoute les propositions « Suggérés » des
    /// 40 minutes qui précèdent, pour la diversité. Ne restent que les trajets
    /// arrivés à temps ; pour une même signature commerciale, le départ le plus
    /// tardif. Tri : sans bus d'abord, puis départ le plus tardif, puis
    /// correspondances. Limite : un départ la veille (avant minuit) n'est pas
    /// représentable dans le repère du jour demandé.
    pub fn suggest_arrive_by(
        &self,
        from: Place,
        to: Place,
        opts: &PlanOptions,
    ) -> Result<Vec<JourneyPlan>> {
        const SPAN: u32 = 40;
        let deadline = opts.minutes;
        let at = |m: u32| PlanOptions {
            minutes: m,
            ..opts.clone()
        };
        self.check_request(&from, &to, opts)?;
        // Variante sans bus : souvent proposée en premier, avec son propre départ au plus tard.
        let mut no_bus = opts.clone();
        if !no_bus.avoid_modes.contains(&(Mode::Bus as u32)) {
            no_bus.avoid_modes.push(Mode::Bus as u32);
        }
        // Les deux recherches sont indépendantes : elles sont menées de front.
        let latest_of = |o: &PlanOptions| self.latest_journeys(&from, &to, o, 0, deadline, SPAN);
        let (latest, latest_no_bus) = std::thread::scope(|s| {
            let without = s.spawn(|| latest_of(&no_bus));
            (latest_of(opts), without.join().expect("recherche sans bus"))
        });
        let Some(latest) = latest? else {
            return Ok(Vec::new());
        };
        let day = self.check_day(opts.epoch_day)?;
        let tt = self.timetable();
        let mut found: Vec<JourneyPlan> = Vec::new();
        for journeys in [Some(latest.journeys), latest_no_bus?.map(|l| l.journeys)] {
            found.extend(
                prune(journeys.unwrap_or_default())
                    .iter()
                    .map(|j| self.describe(&tt, day, j, &from, &to, opts)),
            );
        }
        let bound = Bound {
            deadline,
            limits: latest.limits.as_ref(),
        };
        for back in [0, SPAN / 2] {
            found.extend(self.suggest_by(
                from.clone(),
                to.clone(),
                &at(latest.depart.saturating_sub(back + SPAN / 2)),
                bound,
            )?);
        }
        found.retain(|p| p.arrive <= deadline);
        // Marche directe, plus courte que celle de la recherche : partir juste à temps.
        for p in &mut found {
            if let [leg] = p.legs.as_mut_slice()
                && leg.kind == LegKind::Walk
            {
                let later = deadline - p.arrive;
                leg.depart += later;
                leg.arrive += later;
                p.depart += later;
                p.arrive += later;
            }
        }
        found.sort_by_key(|p| (std::cmp::Reverse(p.depart), p.arrive, p.transfers));
        let mut seen = std::collections::HashSet::new();
        found.retain(|p| seen.insert(plan_signature(p)));
        found.extend(self.other_trains(&from, &to, opts, &found, true)?);
        found.sort_by_key(|p| (self.has_bus(p), std::cmp::Reverse(p.depart), p.transfers));
        Ok(found)
    }

    /// Arrêts du paquet horaires qui forment une gare.
    pub(crate) fn stops_of(&self, station: u32) -> &[u32] {
        (self.station_stops.get(station as usize)).map_or(&[], Vec::as_slice)
    }

    pub(crate) fn check_day(&self, epoch_day: u32) -> Result<u32> {
        let (first, last) = self.service_days();
        if epoch_day < first || epoch_day > last {
            return Err(Error::Invalid(format!(
                "les horaires couvrent les jours {first} à {last} (jours depuis 1970), pas le jour {epoch_day} : mets à jour les données"
            )));
        }
        Ok(epoch_day - first)
    }

    /// Prochains départs d'une gare entre `minutes` et `minutes + horizon`,
    /// au plus `per_direction` par couple (ligne, terminus), triés par heure.
    /// Courses de la veille (après minuit), du jour et du lendemain, toutes dans
    /// le repère du jour demandé (C03). Seules les positions où la montée est
    /// permise comptent. Sert à « Autour de moi » et à la composition manuelle.
    pub fn departures(
        &self,
        station: u32,
        epoch_day: u32,
        minutes: u32,
        horizon: u32,
        per_direction: usize,
    ) -> Result<Vec<Departure>> {
        let tt = self.timetable();
        let day = self.check_day(epoch_day)?;
        if minutes > MAX_QUERY_MINUTES || horizon > MAX_HORIZON || per_direction > MAX_PER_DIRECTION
        {
            return Err(Error::Invalid("paramètre invalide : départs".into()));
        }
        let Some(stops) = self.station_stops.get(station as usize) else {
            return Err(Error::Invalid("gare inconnue".into()));
        };
        let station_of = |stop: u32| tt.stop_station[stop as usize];
        let dataset_id = tt.dataset_id();
        let (from, to) = (minutes, minutes + horizon);
        let mut found: Vec<Departure> = Vec::new();
        for &stop in stops {
            for sr in tt.routes_at(stop as usize) {
                let (r, p) = (sr.route as usize, sr.pos as usize);
                let route_stops = tt.route_stops(r);
                if p + 1 >= route_stops.len() || !tt.can_board(r, p) {
                    continue; // terminus ou montée interdite
                }
                let direction = station_of(route_stops[route_stops.len() - 1]);
                for offset in [-1i8, 0, 1] {
                    let Some(d) = day.checked_add_signed(offset as i32) else {
                        continue;
                    };
                    if d >= tt.header.num_days.min(carbogo_raptor::format::MAX_DAYS) {
                        continue;
                    }
                    let mut taken = 0;
                    // Départs croissants avec k : les `per_direction` premiers suffisent.
                    for k in 0..tt.route_n_trips(r) {
                        let raw = tt.departures[tt.time_index(r, k, p)] as u32;
                        let Some(dep) = query_minutes(raw, offset) else {
                            continue;
                        };
                        if dep > to {
                            break;
                        }
                        if dep < from || !tt.trip_runs(r, k, d) {
                            continue;
                        }
                        found.push(Departure {
                            line: tt.route_line[r],
                            route: r as u32,
                            trip: k as u32,
                            day_offset: offset,
                            pos: p as u32,
                            from_station: station,
                            direction,
                            depart: dep,
                            dataset_id,
                        });
                        taken += 1;
                        if taken >= per_direction {
                            break;
                        }
                    }
                }
            }
        }
        found.sort_by_key(|d| (d.depart, d.line, d.direction));
        let mut per: std::collections::HashMap<(u32, u32), usize> = Default::default();
        found.retain(|d| {
            let n = per.entry((d.line, d.direction)).or_default();
            *n += 1;
            *n <= per_direction
        });
        Ok(found)
    }

    /// Prochains passages d'une ligne entre deux gares, comme dans Citymapper :
    /// les courses de `line` qui partent de `from` entre `minutes` et
    /// `minutes + NEXT_RIDES_HORIZON` et desservent ensuite `to`, avec l'heure d'arrivée à
    /// `to`. Toutes directions confondues (branches comprises), triées par
    /// départ, au plus `count`.
    pub fn next_rides(
        &self,
        from: u32,
        to: u32,
        line: u32,
        epoch_day: u32,
        minutes: u32,
        count: usize,
    ) -> Result<Vec<(Departure, u32)>> {
        let mut out: Vec<(Departure, u32)> = Vec::new();
        for dep in self.departures(
            from,
            epoch_day,
            minutes,
            NEXT_RIDES_HORIZON,
            MAX_PER_DIRECTION,
        )? {
            if dep.line != line {
                continue;
            }
            if let Some(stop) = self.trip_stops(&dep)?.into_iter().find(|s| s.station == to) {
                out.push((dep, stop.arrive));
            }
        }
        out.sort_by_key(|(d, a)| (d.depart, *a));
        out.dedup_by_key(|(d, a)| (d.depart, *a));
        out.truncate(count);
        Ok(out)
    }

    /// Vérifie qu'un départ vient de ce paquet et qu'il est cohérent (C10, C36) :
    /// même génération, course et position existantes, ligne et gare de montée
    /// conformes au paquet, montée permise.
    fn check_departure(&self, tt: &Timetable, dep: &Departure) -> Result<usize> {
        if dep.dataset_id != tt.dataset_id() {
            return Err(Error::Invalid(
                "course d'un autre paquet horaires : relance la recherche".into(),
            ));
        }
        let r = self.check_trip(tt, dep.route, dep.trip, dep.pos)?;
        let stops = tt.route_stops(r);
        if tt.route_line[r] != dep.line
            || tt.stop_station[stops[dep.pos as usize] as usize] != dep.from_station
            || !(-1..=1).contains(&dep.day_offset)
            || !tt.can_board(r, dep.pos as usize)
        {
            return Err(Error::Invalid(
                "départ incohérent avec le paquet horaires".into(),
            ));
        }
        Ok(r)
    }

    fn check_trip(&self, tt: &Timetable, route: u32, trip: u32, pos: u32) -> Result<usize> {
        let r = route as usize;
        if r >= tt.n_routes()
            || trip as usize >= tt.route_n_trips(r)
            || pos as usize >= tt.route_stops(r).len()
        {
            return Err(Error::Invalid("course inconnue".into()));
        }
        Ok(r)
    }

    /// Arrêts suivants d'une course après la position `pos` où l'on peut
    /// descendre, avec l'heure d'arrivée dans le repère du jour de la requête.
    pub fn trip_stops(&self, dep: &Departure) -> Result<Vec<TripStop>> {
        let tt = self.timetable();
        let r = self.check_departure(&tt, dep)?;
        let stops = tt.route_stops(r);
        ((dep.pos as usize + 1)..stops.len())
            .filter(|&p| tt.can_alight(r, p))
            .map(|p| {
                let raw = tt.arrivals[tt.time_index(r, dep.trip as usize, p)] as u32;
                Ok(TripStop {
                    station: tt.stop_station[stops[p] as usize],
                    pos: p as u32,
                    arrive: query_minutes(raw, dep.day_offset).ok_or_else(|| {
                        Error::Invalid("heure hors du repère de la requête".into())
                    })?,
                })
            })
            .collect()
    }

    /// Étape « en véhicule » d'une course, de `dep.pos` jusqu'à `to_pos`.
    pub fn ride_leg(&self, dep: &Departure, to_pos: u32) -> Result<JourneyLeg> {
        let tt = self.timetable();
        let r = self.check_departure(&tt, dep)?;
        self.check_trip(&tt, dep.route, dep.trip, to_pos)?;
        if to_pos <= dep.pos {
            return Err(Error::Invalid("arrêt de descente avant la montée".into()));
        }
        if !tt.can_alight(r, to_pos as usize) {
            return Err(Error::Invalid("descente interdite à cet arrêt".into()));
        }
        let stops = tt.route_stops(r);
        let station = |p: usize| tt.stop_station[stops[p] as usize];
        let k = dep.trip as usize;
        let at = |raw: u16| {
            query_minutes(raw as u32, dep.day_offset)
                .ok_or_else(|| Error::Invalid("heure hors du repère de la requête".into()))
        };
        let times = (dep.pos as usize..=to_pos as usize)
            .map(|p| {
                let i = tt.time_index(r, k, p);
                at(if p == dep.pos as usize {
                    tt.departures[i]
                } else {
                    tt.arrivals[i]
                })
            })
            .collect::<Result<Vec<u32>>>()?;
        Ok(JourneyLeg {
            kind: LegKind::Ride,
            line: Some(tt.route_line[r]),
            from_station: Some(station(dep.pos as usize)),
            to_station: Some(station(to_pos as usize)),
            direction: Some(station(stops.len() - 1)),
            depart: times[0],
            arrive: *times.last().unwrap(),
            stops: to_pos - dep.pos,
            path: (dep.pos as usize..=to_pos as usize)
                .map(|p| self.station_pos(station(p)))
                .collect(),
            stations: (dep.pos as usize..=to_pos as usize).map(station).collect(),
            times,
            // Le départ ne porte pas la date de la requête : pas d'identité GTFS ici.
            trip_id: None,
            service_day: None,
            exit: None,
        })
    }

    /// Tracé d'une étape en véhicule pour la carte, le long des tracés de sa ligne, par les
    /// gares desservies (`JourneyLeg::stations`).
    pub fn ride_shape(&self, line: u32, stations: &[u32]) -> Result<Vec<(f64, f64)>> {
        let shapes: Vec<_> = (self.network.line_shapes(line)?.iter())
            .map(|s| crate::shape::decode(s))
            .collect();
        let stops: Vec<_> = stations
            .iter()
            .filter(|&&s| self.network.station(s).is_some())
            .map(|&s| self.station_pos(s))
            .collect();
        Ok(crate::shape::along(&shapes, &stops))
    }

    /// Gares voisines joignables à pied depuis une gare, avec la durée de marche à 4,5 km/h.
    pub fn walks_from(&self, station: u32) -> Vec<(u32, u32)> {
        let tt = self.timetable();
        let mut best: std::collections::BTreeMap<u32, u32> = Default::default();
        for &stop in self
            .station_stops
            .get(station as usize)
            .into_iter()
            .flatten()
        {
            for t in tt.transfers_from(stop as usize) {
                let s = tt.stop_station[t.to as usize];
                if s != station {
                    let e = best.entry(s).or_insert(t.minutes);
                    *e = (*e).min(t.minutes);
                }
            }
        }
        let mut v: Vec<(u32, u32)> = best.into_iter().collect();
        v.sort_by_key(|&(s, m)| (m, s));
        v
    }

    fn station_pos(&self, s: u32) -> (f64, f64) {
        let st = &self.network.stations()[s as usize];
        (st.lat, st.lon)
    }

    /// CO₂ du trajet et de la voiture : distance le long des gares traversées
    /// × facteur du mode ; la marche compte pour 0. Voiture : vol d'oiseau
    /// entre le départ et l'arrivée × 1,3.
    pub fn co2(&self, plan: &JourneyPlan) -> PlanCo2 {
        let f = self.network.co2();
        let legs: Vec<(f64, f64)> = plan
            .legs
            .iter()
            .map(|l| {
                let m = crate::co2::path_m(&l.path);
                let g = match (l.kind, l.line.and_then(|i| self.network.line(i))) {
                    (LegKind::Ride, Some(line)) => m / 1000.0 * self.network.line_g_per_km(line),
                    (LegKind::Bike, _) => m / 1000.0 * f.bike,
                    _ => 0.0,
                };
                (m, g)
            })
            .collect();
        let trip_g = legs.iter().map(|l| l.1).sum();
        let first = plan.legs.first().and_then(|l| l.path.first());
        let last = plan.legs.last().and_then(|l| l.path.last());
        let car_g = match (first, last) {
            (Some(&a), Some(&b)) => f.car_g(crate::distance_m(a, b)),
            _ => 0.0,
        };
        PlanCo2 {
            legs,
            trip_g,
            car_g,
            saved_g: crate::co2::saved_g(car_g, trip_g),
        }
    }

    fn has_bus(&self, p: &JourneyPlan) -> bool {
        p.legs
            .iter()
            .filter_map(|l| l.line)
            .any(|l| self.network.line(l).is_some_and(|x| x.mode == 4))
    }

    /// Marche directe d'un bout à l'autre, à la place d'un trajet sans véhicule. La
    /// recherche ne relie que des arrêts : pour une adresse proche, elle passe par l'un
    /// d'eux et met deux marches bout à bout (retour du 25/12 : détour par la gare).
    /// `None` si le trajet n'a qu'une étape ou dure moins que la marche directe
    /// (correspondance entre deux gares).
    fn direct_walk(
        &self,
        j: &carbogo_raptor::Journey,
        legs: &[JourneyLeg],
        from: &Place,
        to: &Place,
        speed: f64,
    ) -> Option<JourneyPlan> {
        if legs.len() < 2 || j.rides().next().is_some() {
            return None;
        }
        let end = |p: &Place| match *p {
            Place::Station(s) => (Some(s), self.station_pos(s)),
            Place::Point { lat, lon } | Place::Stations { lat, lon, .. } => (None, (lat, lon)),
        };
        let ((from_station, a), (to_station, b)) = (end(from), end(to));
        let arrive = j
            .depart
            .saturating_add(walk_minutes(crate::distance_m(a, b), speed));
        (arrive <= j.arrive).then(|| JourneyPlan {
            depart: j.depart,
            arrive,
            transfers: 0,
            legs: vec![JourneyLeg {
                kind: LegKind::Walk,
                line: None,
                from_station,
                to_station,
                direction: None,
                depart: j.depart,
                arrive,
                stops: 0,
                path: vec![a, b],
                stations: Vec::new(),
                times: Vec::new(),
                trip_id: None,
                service_day: None,
                exit: None,
            }],
        })
    }

    fn describe(
        &self,
        tt: &Timetable,
        day: u32,
        j: &carbogo_raptor::Journey,
        from: &Place,
        to: &Place,
        opts: &PlanOptions,
    ) -> JourneyPlan {
        let station = |stop: u32| tt.stop_station[stop as usize];
        let mut legs = Vec::new();
        let mut t = j.depart;
        for leg in &j.legs {
            match *leg {
                Leg::Access { to: stop, minutes } => {
                    if minutes > 0
                        && let Some((lat, lon)) = from.point()
                    {
                        let s = station(stop);
                        legs.push(JourneyLeg {
                            kind: LegKind::Walk,
                            line: None,
                            from_station: None,
                            to_station: Some(s),
                            direction: None,
                            depart: t,
                            arrive: t + minutes,
                            stops: 0,
                            path: vec![(lat, lon), self.station_pos(s)],
                            stations: Vec::new(),
                            times: Vec::new(),
                            trip_id: None,
                            service_day: None,
                            exit: None,
                        });
                    }
                    t += minutes;
                }
                Leg::Ride {
                    route,
                    trip,
                    day_offset,
                    from: a,
                    to: b,
                    board_pos,
                    alight_pos,
                    depart,
                    arrive,
                } => {
                    let stops = tt.route_stops(route as usize);
                    let path = stops[board_pos as usize..=alight_pos as usize]
                        .iter()
                        .map(|&s| self.station_pos(station(s)))
                        .collect();
                    let shift = day_offset as i32 * 1440;
                    let times = (board_pos..=alight_pos)
                        .map(|p| {
                            let i = tt.time_index(route as usize, trip as usize, p as usize);
                            let v = if p == board_pos {
                                tt.departures[i]
                            } else {
                                tt.arrivals[i]
                            };
                            (v as i32 + shift).max(0) as u32
                        })
                        .collect();
                    let served = stops[board_pos as usize..=alight_pos as usize]
                        .iter()
                        .map(|&s| station(s))
                        .collect();
                    // Jour de service de la course : celui de la requête décalé (C16).
                    let service = day.checked_add_signed(day_offset as i32);
                    let global = tt.route_trips_idx[route as usize] + trip;
                    let trip_id = service.and_then(|d| self.network.trip_id(global, d));
                    legs.push(JourneyLeg {
                        kind: LegKind::Ride,
                        line: Some(tt.route_line[route as usize]),
                        from_station: Some(station(a)),
                        to_station: Some(station(b)),
                        direction: stops.last().map(|&s| station(s)),
                        depart,
                        arrive,
                        stops: alight_pos - board_pos,
                        path,
                        stations: served,
                        times,
                        trip_id,
                        service_day: service.map(|d| tt.header.start_day + d),
                        exit: None,
                    });
                    t = arrive;
                }
                Leg::Walk {
                    from: a,
                    to: b,
                    minutes,
                } => {
                    let (sa, sb) = (station(a), station(b));
                    legs.push(JourneyLeg {
                        kind: if sa == sb {
                            LegKind::Transfer
                        } else {
                            LegKind::Walk
                        },
                        line: None,
                        from_station: Some(sa),
                        to_station: Some(sb),
                        direction: None,
                        depart: t,
                        arrive: t + minutes,
                        stops: 0,
                        path: vec![self.station_pos(sa), self.station_pos(sb)],
                        stations: Vec::new(),
                        times: Vec::new(),
                        trip_id: None,
                        service_day: None,
                        exit: None,
                    });
                    t += minutes;
                }
                Leg::Egress {
                    from: stop,
                    minutes,
                } => {
                    if minutes > 0
                        && let Some((lat, lon)) = to.point()
                    {
                        let s = station(stop);
                        let line = legs.last().and_then(|l: &JourneyLeg| l.line);
                        // Rien ne dit quelle sortie a l'ascenseur : on n'en conseille aucune.
                        let exit = line
                            .filter(|_| !opts.step_free)
                            .and_then(|line| self.network.exit_towards(s, line, (lat, lon)));
                        let start =
                            (exit.as_ref()).map_or_else(|| self.station_pos(s), |e| (e.lat, e.lon));
                        legs.push(JourneyLeg {
                            kind: LegKind::Walk,
                            line: None,
                            from_station: Some(s),
                            to_station: None,
                            direction: None,
                            depart: t,
                            arrive: t + minutes,
                            stops: 0,
                            path: vec![start, (lat, lon)],
                            stations: Vec::new(),
                            times: Vec::new(),
                            trip_id: None,
                            service_day: None,
                            exit,
                        });
                    }
                    t += minutes;
                }
            }
        }
        if let Some(plan) = self.direct_walk(j, &legs, from, to, opts.walk_speed) {
            return plan;
        }
        JourneyPlan {
            depart: j.depart,
            arrive: j.arrive,
            transfers: j.transfers,
            legs,
        }
    }
}

/// Trajet en train de banlieue ou régional, sans métro ni train à réservation.
fn trains_without_metro(modes: &[u32]) -> bool {
    let has = |m: Mode| modes.contains(&(m as u32));
    [Mode::Rer, Mode::Transilien, Mode::Ter, Mode::Intercites]
        .into_iter()
        .any(has)
        && !has(Mode::Metro)
        && !has(Mode::Tgv)
}

/// Nombre de suites de lignes différentes parmi les trajets trouvés.
fn distinct(
    found: &[carbogo_raptor::Journey],
    lines_of: &dyn Fn(&carbogo_raptor::Journey) -> Vec<u32>,
) -> usize {
    found
        .iter()
        .map(lines_of)
        .collect::<std::collections::HashSet<_>>()
        .len()
}

/// Ligne sur laquelle le trajet passe le plus de temps (`rank` 0), puis les
/// suivantes par durée décroissante. À durée égale, la dernière prise d'abord.
fn main_line(tt: &Timetable, j: &carbogo_raptor::Journey, rank: usize) -> Option<u32> {
    let mut rides: Vec<(u32, u32)> = j
        .rides()
        .filter_map(|l| match l {
            Leg::Ride {
                route,
                depart,
                arrive,
                ..
            } => Some((arrive - depart, tt.route_line[*route as usize])),
            _ => None,
        })
        .collect();
    rides.reverse();
    rides.sort_by_key(|&(d, _)| std::cmp::Reverse(d));
    rides.get(rank).map(|&(_, line)| line)
}

/// Minutes de marche d'un trajet (début, correspondances, fin).
fn walk_of(j: &carbogo_raptor::Journey) -> u32 {
    j.legs
        .iter()
        .map(|l| match l {
            Leg::Access { minutes, .. }
            | Leg::Walk { minutes, .. }
            | Leg::Egress { minutes, .. } => *minutes,
            Leg::Ride { .. } => 0,
        })
        .sum()
}

/// Trie les trajets par arrivée, retire les doublons exacts (mêmes courses,
/// mêmes positions, même accès) puis les trajets strictement dominés. Deux
/// trajets aux mêmes heures par des lignes différentes restent (C04).
fn prune(mut journeys: Vec<carbogo_raptor::Journey>) -> Vec<carbogo_raptor::Journey> {
    journeys.sort_by_key(|j| (j.arrive, j.transfers, std::cmp::Reverse(j.depart)));
    // Doublons : même trajet exact (mêmes courses, mêmes positions, même accès).
    // Deux trajets aux mêmes heures par des lignes différentes restent (C04).
    let mut seen = std::collections::HashSet::new();
    journeys.retain(|j| seen.insert(exact_signature(j)));
    // Retire les trajets dominés : partir plus tôt pour arriver plus tard avec
    // autant de changements, avec au moins une inégalité stricte.
    let mut kept: Vec<carbogo_raptor::Journey> = Vec::new();
    for j in journeys {
        if !kept.iter().any(|k| {
            k.depart >= j.depart
                && k.arrive <= j.arrive
                && k.transfers <= j.transfers
                && (k.depart > j.depart || k.arrive < j.arrive || k.transfers < j.transfers)
        }) {
            kept.push(j);
        }
    }
    kept
}

/// Identité exacte d'un trajet : chaque étape (course, jour, positions, accès,
/// marche), pour ne retirer que de vrais doublons.
fn exact_signature(j: &carbogo_raptor::Journey) -> Vec<(u8, u32, u32, i8, u32, u32)> {
    j.legs
        .iter()
        .map(|l| match *l {
            Leg::Access { to, minutes } => (0, to, minutes, 0, 0, 0),
            Leg::Ride {
                route,
                trip,
                day_offset,
                board_pos,
                alight_pos,
                ..
            } => (1, route, trip, day_offset, board_pos, alight_pos),
            Leg::Walk { from, to, minutes } => (2, from, to, 0, minutes, 0),
            Leg::Egress { from, minutes } => (3, from, minutes, 0, 0, 0),
        })
        .collect()
}

/// Signature commerciale : (ligne, gare de montée, gare de descente) de chaque
/// étape en véhicule ; deux départs de la même signature sont des « départs
/// suivants » d'un même trajet.
fn commercial_signature(tt: &Timetable, j: &carbogo_raptor::Journey) -> Vec<(u32, u32, u32)> {
    j.rides()
        .filter_map(|l| match *l {
            Leg::Ride {
                route, from, to, ..
            } => Some((
                tt.route_line[route as usize],
                tt.stop_station[from as usize],
                tt.stop_station[to as usize],
            )),
            _ => None,
        })
        .collect()
}

/// Signature commerciale d'un trajet décrit (voir `commercial_signature`).
fn plan_signature(p: &JourneyPlan) -> Vec<(u32, u32, u32)> {
    p.legs
        .iter()
        .filter(|l| l.kind == LegKind::Ride)
        .map(|l| {
            (
                l.line.unwrap_or(u32::MAX),
                l.from_station.unwrap_or(u32::MAX),
                l.to_station.unwrap_or(u32::MAX),
            )
        })
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;
    use carbogo_raptor::Journey;

    fn ride(route: u32) -> Journey {
        Journey {
            legs: vec![Leg::Ride {
                route,
                trip: 0,
                day_offset: 0,
                from: route * 2,
                to: route * 2 + 1,
                board_pos: 0,
                alight_pos: 1,
                depart: 480,
                arrive: 490,
            }],
            depart: 480,
            arrive: 490,
            transfers: 0,
        }
    }

    /// Vitesse de l'app → durée des correspondances du paquet, calculées à 4,5 km/h.
    #[test]
    fn allure_des_correspondances() {
        let pct = |km_h: f64| {
            PlanOptions {
                walk_speed: km_h * 1000.0 / 60.0,
                ..Default::default()
            }
            .walk_pct()
        };
        assert_eq!((pct(3.5), pct(4.5), pct(5.5)), (129, 100, 82));
        assert_eq!(
            (pct(0.001), PlanOptions::default().walk_pct()),
            (10_000, 100)
        );
    }

    /// C04 : deux trajets aux mêmes heures par des courses différentes restent ;
    /// un doublon exact et un trajet strictement dominé sont retirés.
    #[test]
    fn memes_heures_lignes_differentes() {
        let mut late = ride(2);
        late.depart = 470;
        if let Leg::Ride { depart, .. } = &mut late.legs[0] {
            *depart = 470;
        }
        let kept = prune(vec![ride(0), ride(1), ride(0), late]);
        let routes: Vec<u32> = kept
            .iter()
            .map(|j| match j.legs[0] {
                Leg::Ride { route, .. } => route,
                _ => unreachable!(),
            })
            .collect();
        assert_eq!(routes, [0, 1]);
    }
}
