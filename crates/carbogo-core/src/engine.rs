//! Calcul d'itinéraire : relie le réseau (`network.sqlite`) et le paquet
//! horaires (`timetable.bin`, mappé en mémoire) à l'algorithme RAPTOR.

use crate::network::Network;
use crate::{Error, Result, walk_minutes};
use carbogo_raptor::{Avoid, Leg, Mode, Query, Raptor, Timetable};
use memmap2::Mmap;
use std::fs::File;
use std::path::Path;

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
    /// Vitesse de marche en mètres par minute (75 = 4,5 km/h).
    pub walk_speed: f64,
    /// Distance de marche maximale au départ et à l'arrivée.
    pub max_walk_m: f64,
    /// Nombre de départs successifs à proposer en plus du front de Pareto.
    pub departures: u32,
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
            walk_speed: 75.0,
            max_walk_m: 1000.0,
            departures: 3,
        }
    }
}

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
    /// Même déplacement en voiture thermique.
    pub car_g: f64,
    /// Économie arrondie à 10 g, 0 si le trajet n'économise rien.
    pub saved_g: u32,
}

/// Un départ d'une course depuis une gare (prochains départs, composition manuelle).
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Departure {
    pub line: u32,
    /// Motif d'arrêts et rang de la course dans le paquet horaires.
    pub route: u32,
    pub trip: u32,
    /// -1 : course de la veille qui circule après minuit.
    pub day_offset: i8,
    /// Position de la gare de montée dans le motif.
    pub pos: u32,
    pub from_station: u32,
    /// Terminus.
    pub direction: u32,
    /// Minutes depuis minuit du jour de la requête.
    pub depart: u32,
}

/// Arrêt desservi par une course après la montée.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct TripStop {
    pub station: u32,
    pub pos: u32,
    pub arrive: u32,
}

pub struct Engine {
    pub network: Network,
    mmap: Mmap,
    /// Arrêts du paquet horaires de chaque gare.
    station_stops: Vec<Vec<u32>>,
}

impl Engine {
    pub fn open(network_path: &Path, timetable_path: &Path) -> Result<Engine> {
        let network = Network::open(network_path)?;
        let file = File::open(timetable_path)?;
        // SAFETY : le fichier est remplacé de façon atomique (renommage) lors des
        // mises à jour et jamais modifié en place, donc la projection reste valide.
        let mmap = unsafe { Mmap::map(&file)? };
        let tt = Timetable::from_bytes(&mmap)?;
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
        })
    }

    fn timetable(&self) -> Timetable<'_> {
        // Déjà vérifié à l'ouverture.
        Timetable::from_bytes(&self.mmap).expect("paquet horaires vérifié à l'ouverture")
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

    /// Calcule les trajets : le plus rapide, ceux avec moins de correspondances,
    /// puis quelques départs suivants. Triés par heure d'arrivée.
    pub fn plan(&self, from: Place, to: Place, opts: &PlanOptions) -> Result<Vec<JourneyPlan>> {
        let tt = self.timetable();
        let day = self.check_day(opts.epoch_day)?;
        let modes: Vec<Mode> = opts
            .avoid_modes
            .iter()
            .filter_map(|&m| Mode::from_u32(m))
            .collect();
        let avoid = Avoid::new(&tt, &opts.avoid_lines, &modes, &opts.avoid_stations);
        let query = Query {
            origins: self.endpoints(&from, opts),
            targets: self.endpoints(&to, opts),
            day,
            depart: opts.minutes,
            max_transfers: opts.max_transfers,
        };
        if query.origins.is_empty() || query.targets.is_empty() {
            return Ok(Vec::new());
        }
        let mut raptor = Raptor::new(&tt);
        let mut journeys = raptor.route(&query, &avoid);
        if opts.departures > 0 {
            journeys.extend(raptor.successive(&query, &avoid, opts.departures as usize + 1));
        }
        journeys.sort_by_key(|j| (j.arrive, j.transfers, std::cmp::Reverse(j.depart)));
        journeys.dedup_by_key(|j| (j.depart, j.arrive, j.transfers));
        // Retire les trajets dominés (partir plus tôt pour arriver plus tard avec autant de changements).
        let mut kept: Vec<carbogo_raptor::Journey> = Vec::new();
        for j in journeys {
            if !kept
                .iter()
                .any(|k| k.depart >= j.depart && k.arrive <= j.arrive && k.transfers <= j.transfers)
            {
                kept.push(j);
            }
        }
        Ok(kept
            .iter()
            .map(|j| self.describe(&tt, j, &from, &to))
            .collect())
    }

    /// Toutes les possibilités réalistes, dans l'ordre d'affichage « Suggérés » :
    /// calcul de base (avec les départs des 20 minutes suivantes), calcul sans
    /// bus, puis des alternatives en interdisant tour à tour la ligne principale
    /// de chaque trajet trouvé. Doublons retirés ; un trajet plus lent de plus
    /// de 30 min que le plus rapide, sans moins de correspondances, est écarté.
    /// Tri : trajets sans bus d'abord, puis avec bus ; chacun par heure
    /// d'arrivée, puis correspondances, puis marche.
    pub fn suggest(&self, from: Place, to: Place, opts: &PlanOptions) -> Result<Vec<JourneyPlan>> {
        const WINDOW: u32 = 20;
        const MAX_DISTINCT: usize = 10;
        const SLOWER_MAX: u32 = 30;
        /// Marche maximale (m) au départ et à l'arrivée pour les trajets « marche courte ».
        const SHORT_WALK_M: f64 = 400.0;
        let tt = self.timetable();
        let day = self.check_day(opts.epoch_day)?;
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
        };
        if query.origins.is_empty() || query.targets.is_empty() {
            return Ok(Vec::new());
        }
        let mut raptor = Raptor::new(&tt);
        let avoid_with = |lines: &[u32], modes: &[Mode]| {
            let mut l = opts.avoid_lines.clone();
            l.extend_from_slice(lines);
            let mut m = base_modes.clone();
            m.extend_from_slice(modes);
            Avoid::new(&tt, &l, &m, &opts.avoid_stations)
        };
        let lines_of = |j: &carbogo_raptor::Journey| -> Vec<u32> {
            j.rides()
                .filter_map(|l| match l {
                    Leg::Ride { route, .. } => Some(tt.route_line[*route as usize]),
                    _ => None,
                })
                .collect()
        };

        let mut found: Vec<carbogo_raptor::Journey> = Vec::new();
        // 1. Base, tous modes, et départs suivants dans la fenêtre.
        let base = avoid_with(&[], &[]);
        found.extend(raptor.route(&query, &base));
        found.extend(
            raptor
                .successive(&query, &base, 6)
                .into_iter()
                .filter(|j| j.depart <= opts.minutes + WINDOW),
        );
        // 2. Sans bus.
        found.extend(raptor.route(&query, &avoid_with(&[], &[Mode::Bus])));
        // 2 bis. Marche courte au départ et à l'arrivée : une longue marche vers une
        // gare plus lointaine arrive souvent aussi tôt sans correspondance et cache
        // les trajets qui y vont en transport (retour du 18/12 : Porte de Saint-Ouen →
        // Les Grésillons ne proposait que « 17 min à pied puis RER C », jamais
        // « T3b puis RER C » ni « 13, 14 puis RER C »).
        if opts.max_walk_m > SHORT_WALK_M {
            let short = PlanOptions {
                max_walk_m: SHORT_WALK_M,
                ..opts.clone()
            };
            let near = Query {
                origins: self.endpoints(&from, &short),
                targets: self.endpoints(&to, &short),
                ..query.clone()
            };
            if !near.origins.is_empty() && !near.targets.is_empty() {
                found.extend(raptor.route(&near, &base));
                found.extend(raptor.route(&near, &avoid_with(&[], &[Mode::Bus])));
            }
        }
        // 3. Alternatives : interdire la ligne principale de chaque trajet.
        let mut banned: Vec<u32> = Vec::new();
        let mut i = 0;
        while i < found.len()
            && distinct(&found, &lines_of) < MAX_DISTINCT
            && banned.len() < MAX_DISTINCT
        {
            if let Some(main) = main_line(&tt, &found[i])
                && !banned.contains(&main)
            {
                banned.push(main);
                found.extend(raptor.route(&query, &avoid_with(&[main], &[])));
            }
            i += 1;
        }

        // Dédoublonnage : une même suite de lignes garde au plus deux départs.
        found.sort_by_key(|j| (j.arrive, j.transfers, std::cmp::Reverse(j.depart)));
        let mut per_seq: std::collections::HashMap<Vec<u32>, Vec<u32>> = Default::default();
        found.retain(|j| {
            let deps = per_seq.entry(lines_of(j)).or_default();
            if deps.contains(&j.depart) || deps.len() >= 2 {
                return false;
            }
            deps.push(j.depart);
            true
        });
        if let Some(fastest) = found.first().cloned() {
            found.retain(|j| {
                j.arrive <= fastest.arrive + SLOWER_MAX || j.transfers < fastest.transfers
            });
        }
        let has_bus = |j: &carbogo_raptor::Journey| {
            j.rides().any(|l| matches!(l, Leg::Ride { route, .. } if tt.route_mode(*route as usize) == Some(Mode::Bus)))
        };
        found.sort_by_key(|j| (has_bus(j), j.arrive, j.transfers, walk_of(j)));
        Ok(found
            .iter()
            .map(|j| self.describe(&tt, j, &from, &to))
            .collect())
    }

    /// « Sobre » : trajets mixtes, à vélo (vélo personnel garé à la gare) ou à pied
    /// jusqu'à une gare, puis en transport, avec au plus `SOFT_MAX` minutes de vélo
    /// et de marche au départ et à l'arrivée. Les transports sans bus sont cherchés
    /// d'abord (le bus émet le plus par km), puis tous modes. Triés par CO₂ puis
    /// par heure d'arrivée ; une seule proposition par suite de lignes et par mode
    /// d'accès. Vide si le départ n'est pas un point ou une gare connue.
    pub fn suggest_sober(
        &self,
        from: Place,
        to: Place,
        opts: &PlanOptions,
    ) -> Result<Vec<JourneyPlan>> {
        /// Vélo et marche, au total, au départ et à l'arrivée (minutes).
        const SOFT_MAX: u32 = 30;
        /// Vélo à 15 km/h, comme la tuile « Vélo » de l'app.
        const BIKE_M_MIN: f64 = 250.0;
        /// Garer et attacher le vélo à la gare.
        const PARK_MIN: u32 = 2;
        const KEEP: usize = 4;
        let tt = self.timetable();
        let day = self.check_day(opts.epoch_day)?;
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
            };
            for modes in [&no_bus, &base_modes] {
                let avoid = Avoid::new(&tt, &opts.avoid_lines, modes, &opts.avoid_stations);
                for j in raptor.route(&query, &avoid) {
                    let soft: u32 = j
                        .legs
                        .iter()
                        .map(|l| match l {
                            Leg::Access { minutes, .. } | Leg::Egress { minutes, .. } => *minutes,
                            _ => 0,
                        })
                        .sum();
                    if soft > SOFT_MAX || !j.rides().any(|_| true) {
                        continue;
                    }
                    let mut plan = self.describe(&tt, &j, &Place::Point { lat, lon }, &to);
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

    /// « Arriver à » : `opts.minutes` est l'heure d'arrivée voulue. On mesure
    /// d'abord la durée du trajet le plus rapide, puis on cherche les départs
    /// des 40 minutes qui précèdent l'heure de départ nécessaire. Ne restent
    /// que les trajets arrivés à temps ; pour une même suite de lignes, le
    /// départ le plus tardif. Tri : sans bus d'abord, puis départ le plus
    /// tardif, puis correspondances.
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
        // Durée du plus rapide, mesurée sur un départ deux heures plus tôt.
        let probe = self.suggest(from.clone(), to.clone(), &at(deadline.saturating_sub(120)))?;
        let Some(duration) = probe.iter().map(|p| p.arrive - p.depart).min() else {
            return Ok(Vec::new());
        };
        let latest = deadline.saturating_sub(duration);
        let mut found: Vec<JourneyPlan> = probe;
        for back in [0, SPAN / 2] {
            found.extend(self.suggest(
                from.clone(),
                to.clone(),
                &at(latest.saturating_sub(back + SPAN / 2)),
            )?);
        }
        found.retain(|p| p.arrive <= deadline);
        let seq = |p: &JourneyPlan| -> Vec<u32> { p.legs.iter().filter_map(|l| l.line).collect() };
        found.sort_by_key(|p| (std::cmp::Reverse(p.depart), p.arrive, p.transfers));
        let mut seen = std::collections::HashSet::new();
        found.retain(|p| seen.insert(seq(p)));
        let has_bus = |p: &JourneyPlan| {
            p.legs
                .iter()
                .filter_map(|l| l.line)
                .any(|l| self.network.line(l).is_some_and(|x| x.mode == 4))
        };
        found.sort_by_key(|p| (has_bus(p), std::cmp::Reverse(p.depart), p.transfers));
        Ok(found)
    }

    fn check_day(&self, epoch_day: u32) -> Result<u32> {
        let (first, last) = self.service_days();
        if epoch_day < first || epoch_day > last {
            return Err(Error::Invalid(format!(
                "les horaires couvrent les jours {first} à {last} (jours depuis 1970), pas le jour {epoch_day} : mettez à jour les données"
            )));
        }
        Ok(epoch_day - first)
    }

    /// Prochains départs d'une gare entre `minutes` et `minutes + horizon`,
    /// au plus `per_direction` par couple (ligne, terminus), triés par heure.
    /// Sert à « Autour de moi » et à la composition manuelle d'un trajet.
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
        let station_of = |stop: u32| tt.stop_station[stop as usize];
        let mut found: Vec<Departure> = Vec::new();
        let Some(stops) = self.station_stops.get(station as usize) else {
            return Ok(found);
        };
        for &stop in stops {
            for sr in tt.routes_at(stop as usize) {
                let (r, p) = (sr.route as usize, sr.pos as usize);
                let route_stops = tt.route_stops(r);
                if p + 1 >= route_stops.len() {
                    continue; // terminus : on ne monte pas
                }
                let direction = station_of(route_stops[route_stops.len() - 1]);
                for (offset, d) in [(-1i8, day.checked_sub(1)), (0, Some(day))] {
                    let Some(d) = d else { continue };
                    if d >= tt.header.num_days.min(carbogo_raptor::format::MAX_DAYS) {
                        continue;
                    }
                    let shift = if offset < 0 { 1440 } else { 0 };
                    let (from, to) = (minutes + shift, minutes + horizon + shift);
                    let mut taken = 0;
                    for k in 0..tt.route_n_trips(r) {
                        let dep = tt.departures[tt.time_index(r, k, p)] as u32;
                        if dep < from || dep > to || !tt.trip_runs(r, k, d) {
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
                            depart: dep - shift,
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

    /// Arrêts suivants d'une course après la position `pos`, avec l'heure
    /// d'arrivée dans le repère du jour de la requête.
    pub fn trip_stops(&self, dep: &Departure) -> Result<Vec<TripStop>> {
        let tt = self.timetable();
        let r = self.check_trip(&tt, dep.route, dep.trip, dep.pos)?;
        let shift = if dep.day_offset < 0 { 1440 } else { 0 };
        let stops = tt.route_stops(r);
        Ok(((dep.pos as usize + 1)..stops.len())
            .map(|p| TripStop {
                station: tt.stop_station[stops[p] as usize],
                pos: p as u32,
                arrive: (tt.arrivals[tt.time_index(r, dep.trip as usize, p)] as u32)
                    .saturating_sub(shift),
            })
            .collect())
    }

    /// Étape « en véhicule » d'une course, de `dep.pos` jusqu'à `to_pos`.
    pub fn ride_leg(&self, dep: &Departure, to_pos: u32) -> Result<JourneyLeg> {
        let tt = self.timetable();
        let r = self.check_trip(&tt, dep.route, dep.trip, to_pos)?;
        if to_pos <= dep.pos {
            return Err(Error::Invalid("arrêt de descente avant la montée".into()));
        }
        let shift = if dep.day_offset < 0 { 1440 } else { 0 };
        let stops = tt.route_stops(r);
        let station = |p: usize| tt.stop_station[stops[p] as usize];
        let k = dep.trip as usize;
        Ok(JourneyLeg {
            kind: LegKind::Ride,
            line: Some(tt.route_line[r]),
            from_station: Some(station(dep.pos as usize)),
            to_station: Some(station(to_pos as usize)),
            direction: Some(station(stops.len() - 1)),
            depart: (tt.departures[tt.time_index(r, k, dep.pos as usize)] as u32)
                .saturating_sub(shift),
            arrive: (tt.arrivals[tt.time_index(r, k, to_pos as usize)] as u32)
                .saturating_sub(shift),
            stops: to_pos - dep.pos,
            path: (dep.pos as usize..=to_pos as usize)
                .map(|p| self.station_pos(station(p)))
                .collect(),
            stations: (dep.pos as usize..=to_pos as usize).map(station).collect(),
            times: (dep.pos as usize..=to_pos as usize)
                .map(|p| {
                    let v = if p == dep.pos as usize {
                        tt.departures[tt.time_index(r, k, p)]
                    } else {
                        tt.arrivals[tt.time_index(r, k, p)]
                    };
                    (v as u32).saturating_sub(shift)
                })
                .collect(),
        })
    }

    /// Gares voisines joignables à pied depuis une gare, avec la durée de marche.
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
        let legs: Vec<(f64, f64)> =
            plan.legs
                .iter()
                .map(|l| {
                    let m = crate::co2::path_m(&l.path);
                    let g = match (l.kind, l.line.and_then(|i| self.network.line(i))) {
                        (LegKind::Ride, Some(line)) => Mode::from_u32(line.mode)
                            .map_or(0.0, |mode| m / 1000.0 * f.for_mode(mode)),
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

    fn describe(
        &self,
        tt: &Timetable,
        j: &carbogo_raptor::Journey,
        from: &Place,
        to: &Place,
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
                        legs.push(JourneyLeg {
                            kind: LegKind::Walk,
                            line: None,
                            from_station: Some(s),
                            to_station: None,
                            direction: None,
                            depart: t,
                            arrive: t + minutes,
                            stops: 0,
                            path: vec![self.station_pos(s), (lat, lon)],
                            stations: Vec::new(),
                            times: Vec::new(),
                        });
                    }
                    t += minutes;
                }
            }
        }
        JourneyPlan {
            depart: j.depart,
            arrive: j.arrive,
            transfers: j.transfers,
            legs,
        }
    }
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

/// Ligne sur laquelle le trajet passe le plus de temps.
fn main_line(tt: &Timetable, j: &carbogo_raptor::Journey) -> Option<u32> {
    j.rides()
        .filter_map(|l| match l {
            Leg::Ride {
                route,
                depart,
                arrive,
                ..
            } => Some((arrive - depart, tt.route_line[*route as usize])),
            _ => None,
        })
        .max_by_key(|&(d, _)| d)
        .map(|(_, line)| line)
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
