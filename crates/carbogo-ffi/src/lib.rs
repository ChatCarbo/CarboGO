//! Façade UniFFI du cœur CarboGo, appelée depuis Kotlin.
//!
//! Les liaisons Kotlin sont générées par `uniffi-bindgen` à partir de la
//! bibliothèque compilée (voir README, section Android).

use carbogo_core::{CarPosition, Departure, Engine, JourneyLeg, LegKind, Place, PlanOptions};
use std::path::Path;
use std::sync::Arc;

uniffi::setup_scaffolding!();

#[derive(Debug, thiserror::Error, uniffi::Error)]
#[uniffi(flat_error)]
pub enum CarboError {
    #[error("{message}")]
    Failure { message: String },
}

impl From<carbogo_core::Error> for CarboError {
    fn from(e: carbogo_core::Error) -> Self {
        CarboError::Failure {
            message: e.to_string(),
        }
    }
}

#[derive(uniffi::Record)]
pub struct LineInfo {
    pub idx: u32,
    pub id: String,
    pub short_name: String,
    pub long_name: String,
    /// 0 métro, 1 RER, 2 Transilien, 3 tram, 4 bus, 5 câble, 6 TER, 7 Intercités,
    /// 8 autocar, 9 TGV
    pub mode: u32,
    /// 0xRRGGBB
    pub color: u32,
    pub text_color: u32,
    pub replacement: bool,
    /// Réseau hors Île-de-France (« Rémi », « TER ») ; vide pour IDFM.
    #[uniffi(default = "")]
    pub network: String,
    /// Réservation obligatoire (TGV, certains Intercités).
    #[uniffi(default = false)]
    pub reservation: bool,
}

#[derive(uniffi::Record)]
pub struct StationInfo {
    pub idx: u32,
    pub name: String,
    pub lat: f64,
    pub lon: f64,
    /// false = hors forfait Navigo
    pub navigo: bool,
    pub lines: Vec<u32>,
    /// Commune ; vide si elle est inconnue.
    pub city: String,
    /// Nom à afficher là où on choisit ou reconnaît un arrêt : « Paris · Nation ».
    pub label: String,
    /// Région de métropole (« Centre-Val de Loire »), qui dit quel abonnement régional vaut
    /// dans ses trains ; vide à l'étranger, en Corse et outre-mer.
    #[uniffi(default = "")]
    pub region: String,
}

#[derive(uniffi::Record)]
pub struct NearbyStation {
    pub station: StationInfo,
    pub distance_m: f64,
}

#[derive(uniffi::Record)]
pub struct ServiceDays {
    /// Jours depuis le 1er janvier 1970.
    pub first: u32,
    pub last: u32,
}

#[derive(uniffi::Enum)]
pub enum PlaceArg {
    Station {
        idx: u32,
    },
    Point {
        lat: f64,
        lon: f64,
    },
    /// Point et gares choisies sur la carte pour y monter ou en descendre.
    Stations {
        lat: f64,
        lon: f64,
        stations: Vec<u32>,
    },
}

#[derive(uniffi::Record)]
pub struct CancelledTrip {
    /// Identifiant GTFS, comme dans `LegInfo`.
    pub trip_id: String,
    /// Jour de service (depuis 1970) ; vide si le réseau ne le donne pas.
    pub service_day: Option<u32>,
}

/// Tronçon d'une ligne interrompu ou dévié, de la gare `from_station` vers `to_station`.
#[derive(uniffi::Record)]
pub struct ClosedSection {
    pub line: u32,
    pub from_station: u32,
    pub to_station: u32,
    /// Ligne déviée : on traverse le tronçon à bord, sans desservir ses arrêts. Sinon, trafic
    /// interrompu : aucun véhicule n'y passe.
    pub through: bool,
}

#[derive(uniffi::Record)]
pub struct PlanRequest {
    pub from: PlaceArg,
    pub to: PlaceArg,
    /// Jour du départ, en jours depuis le 1er janvier 1970 (heure de Paris).
    pub epoch_day: u32,
    /// Heure de départ, en minutes depuis minuit.
    pub minutes: u32,
    #[uniffi(default = 4)]
    pub max_transfers: u8,
    #[uniffi(default = [])]
    pub avoid_lines: Vec<u32>,
    #[uniffi(default = [])]
    pub avoid_modes: Vec<u32>,
    #[uniffi(default = [])]
    pub avoid_stations: Vec<u32>,
    /// Seulement les gares annoncées sans escalier de la rue au quai.
    #[uniffi(default = false)]
    pub step_free: bool,
    #[uniffi(default = [])]
    pub closed_sections: Vec<ClosedSection>,
    /// Courses annoncées supprimées par les réseaux, et le moment de cette lecture (minutes
    /// locales depuis le 1er janvier 1970).
    #[uniffi(default = [])]
    pub cancelled: Vec<CancelledTrip>,
    #[uniffi(default = 0)]
    pub cancelled_at: u32,
    #[uniffi(default = 75.0)]
    pub walk_speed: f64,
    #[uniffi(default = 1000.0)]
    pub max_walk_m: f64,
    #[uniffi(default = 3)]
    pub departures: u32,
}

#[derive(uniffi::Enum)]
pub enum LegType {
    Ride,
    Walk,
    Transfer,
    /// Vélo (personnel ou Vélib) : construit par l'app, ou par le moteur pour
    /// le vélo jusqu'à la gare des trajets mixtes de « Sobre ».
    Bike,
}

#[derive(uniffi::Record)]
pub struct LatLon {
    pub lat: f64,
    pub lon: f64,
}

#[derive(uniffi::Record)]
pub struct LegInfo {
    pub kind: LegType,
    pub line: Option<u32>,
    pub from_station: Option<u32>,
    pub to_station: Option<u32>,
    pub direction: Option<u32>,
    /// Minutes depuis minuit du jour de la requête (peut dépasser 1440).
    pub depart: u32,
    pub arrive: u32,
    pub stops: u32,
    pub path: Vec<LatLon>,
    /// En véhicule : gares desservies de la montée à la descente et heure de
    /// passage à chacune (minutes depuis minuit du jour de la requête), pour le
    /// guidage (« Descends à la prochaine »). Vides pour la marche.
    pub stations: Vec<u32>,
    pub times: Vec<u32>,
    /// Distance parcourue (m) et CO₂ émis (g) sur l'étape ; 0 hors d'un trajet complet.
    pub distance_m: u32,
    pub co2_g: u32,
    /// Affluence estimée en gare (validations IDFM) : 0 inconnue, 1 calme,
    /// 2 normale, 3 chargée, 4 très chargée. À la montée, puis la plus forte
    /// des gares desservies par l'étape (et laquelle).
    #[uniffi(default = 0)]
    pub crowd_board: u8,
    #[uniffi(default = 0)]
    pub crowd_peak: u8,
    #[uniffi(default = None)]
    pub crowd_peak_station: Option<u32>,
    /// Où monter pour la correspondance suivante : 0 sans conseil, 1 en tête,
    /// 2 au milieu, 3 en queue ; et l'écart estimé le long du quai (m).
    #[uniffi(default = 0)]
    pub placement: u8,
    #[uniffi(default = 0)]
    pub placement_m: i32,
    /// En véhicule : `trip_id` GTFS de la course et jour de service (jours depuis
    /// 1970), quand le paquet les garde sans ambiguïté (C16), pour reconnaître la
    /// course dans le temps réel.
    #[uniffi(default = None)]
    pub trip_id: Option<String>,
    #[uniffi(default = None)]
    pub service_day: Option<u32>,
    /// Dernière marche : sortie à prendre en descendant. `path` part de cette sortie.
    #[uniffi(default = None)]
    pub exit: Option<ExitInfo>,
    /// En véhicule, en descendant d'un autre : le temps qu'il faut pour changer.
    #[uniffi(default = None)]
    pub change: Option<ChangeInfo>,
}

/// Changement avant une étape en véhicule (voir `carbogo_core::Change`).
#[derive(uniffi::Record)]
pub struct ChangeInfo {
    /// Minutes nécessaires, marche comprise.
    pub needed: u32,
    /// Véhicule suivant vers la même gare ; `None` si rien ne part dans les deux heures.
    #[uniffi(default = None)]
    pub next_depart: Option<u32>,
    #[uniffi(default = None)]
    pub next_arrive: Option<u32>,
}

/// Sortie d'une gare : numéro affiché et nom, l'un des deux pouvant être vide.
#[derive(uniffi::Record)]
pub struct ExitInfo {
    pub code: String,
    pub name: String,
}

#[derive(uniffi::Record)]
pub struct PlanInfo {
    pub depart: u32,
    pub arrive: u32,
    pub transfers: u32,
    pub legs: Vec<LegInfo>,
    /// CO₂ du trajet, de la voiture pour le même déplacement, et économie
    /// arrondie à 10 g (0 si rien n'est économisé).
    pub co2_g: u32,
    pub car_co2_g: u32,
    pub saved_co2_g: u32,
}

/// Facteurs d'émission du paquet, en g CO₂e par voyageur-km.
#[derive(uniffi::Record)]
pub struct Co2FactorsInfo {
    pub car: f64,
    pub metro: f64,
    pub rail: f64,
    pub tram: f64,
    pub bus: f64,
    pub bike: f64,
    pub ebike: f64,
    pub car_detour: f64,
    /// g de CO₂e par « litre de prout de vache ».
    pub fart_litre: f64,
}

/// Départ d'une course depuis une gare. Les champs `route`, `trip`,
/// `day_offset` et `pos` identifient la course : on les renvoie tels quels à
/// `trip_stops` et `ride_leg`.
#[derive(uniffi::Record, Clone, Copy)]
pub struct DepartureInfo {
    pub line: u32,
    pub route: u32,
    pub trip: u32,
    pub day_offset: i8,
    pub pos: u32,
    pub from_station: u32,
    pub direction: u32,
    pub depart: u32,
    /// Génération du paquet horaires d'où vient la course (C10, C36) : un
    /// départ d'une autre génération est refusé par `trip_stops` et `ride_leg`.
    #[uniffi(default = 0)]
    pub dataset_id: u64,
}

#[derive(uniffi::Record)]
pub struct TripStopInfo {
    pub station: u32,
    pub pos: u32,
    pub arrive: u32,
}

/// Prochain passage d'une ligne entre deux gares (voir `CarboGo::next_rides`).
#[derive(uniffi::Record)]
pub struct NextRideInfo {
    /// Minutes depuis minuit du jour de la requête.
    pub depart: u32,
    pub arrive: u32,
    /// Terminus de la course.
    pub direction: u32,
}

#[derive(uniffi::Record)]
pub struct WalkOption {
    pub station: u32,
    pub minutes: u32,
}

/// Plafond local de taille décompressée, indépendant du manifeste (C34) :
/// les paquets actuels font quelques dizaines de Mo.
pub const MAX_DECOMPRESSED: u64 = 1 << 30;

/// Fichier temporaire unique, dans le dossier de `dst` (même système de
/// fichiers, donc renommage atomique), effacé s'il n'a pas été installé.
struct TempFile(std::path::PathBuf);

impl TempFile {
    fn beside(dst: &Path) -> TempFile {
        use std::sync::atomic::{AtomicU64, Ordering};
        static N: AtomicU64 = AtomicU64::new(0);
        let nanos = std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .map_or(0, |d| d.as_nanos());
        let name = format!(
            "{}.{}-{}-{nanos}.tmp",
            dst.file_name()
                .map_or("paquet".into(), |n| n.to_string_lossy()),
            std::process::id(),
            N.fetch_add(1, Ordering::Relaxed)
        );
        TempFile(dst.with_file_name(name))
    }
}

impl Drop for TempFile {
    fn drop(&mut self) {
        let _ = std::fs::remove_file(&self.0);
    }
}

fn to_hex(bytes: &[u8]) -> String {
    bytes.iter().map(|b| format!("{b:02x}")).collect()
}

/// Décompresse `src` vers `dst` de façon atomique (C34) : flux borné (au plus
/// `limit` octets, un octet de plus est refusé), fichier temporaire unique
/// effacé sur toute erreur, `sync_all` puis renommage. Si `expected` est donné,
/// la taille et le SHA-256 du contenu décompressé doivent correspondre avant
/// le renommage : `dst` n'est jamais remplacé par un fichier non vérifié.
fn decompress(
    src: &str,
    dst: &str,
    limit: u64,
    expected: Option<(u64, &str)>,
) -> Result<(), CarboError> {
    use sha2::Digest;
    use std::io::{Read, Write};
    let fail = |e: String| CarboError::Failure {
        message: format!("décompression de {src} : {e}"),
    };
    let io = |e: std::io::Error| fail(e.to_string());
    let tmp = TempFile::beside(Path::new(dst));
    let mut hasher = sha2::Sha256::new();
    let mut total: u64 = 0;
    {
        let input = std::io::BufReader::new(std::fs::File::open(src).map_err(io)?);
        let mut reader = zstd::stream::read::Decoder::new(input)
            .map_err(io)?
            .take(limit.saturating_add(1));
        let mut out = std::io::BufWriter::new(
            std::fs::OpenOptions::new()
                .write(true)
                .create_new(true)
                .open(&tmp.0)
                .map_err(io)?,
        );
        let mut buf = vec![0u8; 1 << 16];
        loop {
            let n = reader.read(&mut buf).map_err(io)?;
            if n == 0 {
                break;
            }
            total += n as u64;
            if total > limit {
                return Err(fail(format!("plus de {limit} octets")));
            }
            hasher.update(&buf[..n]);
            out.write_all(&buf[..n]).map_err(io)?;
        }
        out.flush().map_err(io)?;
        out.get_ref().sync_all().map_err(io)?;
    }
    if let Some((size, sha)) = expected {
        if total != size {
            return Err(fail(format!("{total} octets au lieu de {size}")));
        }
        let got = to_hex(&hasher.finalize());
        if !got.eq_ignore_ascii_case(sha) {
            return Err(fail("empreinte SHA-256 différente du manifeste".into()));
        }
    }
    std::fs::rename(&tmp.0, dst).map_err(io)?;
    Ok(())
}

/// Décompresse un paquet `.zst` vers `dst`, de façon atomique, avec le plafond
/// local `MAX_DECOMPRESSED` (voir `decompress_zstd_checked`).
/// La saisie désigne-t-elle cet arrêt, par le début de son nom ou par sa ville ?
#[uniffi::export]
pub fn names_stop(query: String, name: String, city: String) -> bool {
    carbogo_core::names_stop(&query, &name, &city)
}

#[uniffi::export]
pub fn decompress_zstd(src: String, dst: String) -> Result<(), CarboError> {
    decompress(&src, &dst, MAX_DECOMPRESSED, None)
}

/// Fichiers décompressés d'un paquet régional.
#[derive(uniffi::Record)]
pub struct PackPaths {
    pub network: String,
    pub timetable: String,
}

/// Fusionne des paquets (l'Île-de-France d'abord) en un seul réseau, à ouvrir avec
/// `CarboGo::open`. Les sorties ne sont remplacées que si tout a réussi.
#[uniffi::export]
pub fn merge_packs(
    packs: Vec<PackPaths>,
    network: String,
    timetable: String,
) -> Result<(), CarboError> {
    let packs: Vec<_> = packs
        .into_iter()
        .map(|p| carbogo_core::merge::PackFiles {
            network: p.network.into(),
            timetable: p.timetable.into(),
        })
        .collect();
    carbogo_core::merge::merge(&packs, Path::new(&network), Path::new(&timetable))?;
    Ok(())
}

/// Comme `decompress_zstd`, en vérifiant la taille et le SHA-256 du contenu
/// décompressé annoncés par le manifeste avant de remplacer `dst` (C34).
#[uniffi::export]
pub fn decompress_zstd_checked(
    src: String,
    dst: String,
    expected_size: u64,
    sha256: String,
) -> Result<(), CarboError> {
    if expected_size > MAX_DECOMPRESSED {
        return Err(CarboError::Failure {
            message: format!("taille annoncée trop grande : {expected_size} octets"),
        });
    }
    decompress(&src, &dst, expected_size, Some((expected_size, &sha256)))
}

/// Fichier d'arrêts d'une région (`stops-*.tsv` du builder), décompressé.
#[derive(uniffi::Record)]
pub struct StopFile {
    pub pack: String,
    pub path: String,
}

/// Arrêt d'une région pas encore installée.
#[derive(uniffi::Record)]
pub struct RegionStopInfo {
    pub pack: String,
    pub area: String,
    pub name: String,
    pub city: String,
    /// « Rouen · Théâtre des Arts ».
    pub label: String,
    pub network: String,
    pub lat: f64,
    pub lon: f64,
}

/// Arrêts des régions, pour savoir laquelle installer.
#[derive(uniffi::Object)]
pub struct StopIndex {
    index: carbogo_core::StopIndex,
}

#[uniffi::export]
impl StopIndex {
    #[uniffi::constructor]
    pub fn open(files: Vec<StopFile>) -> Result<Arc<Self>, CarboError> {
        let files: Vec<_> = files.into_iter().map(|f| (f.pack, f.path)).collect();
        let index = carbogo_core::StopIndex::open(&files)?;
        Ok(Arc::new(StopIndex { index }))
    }

    /// Régions qui ont un arrêt à moins de `radius_m` d'un point.
    pub fn near(&self, lat: f64, lon: f64, radius_m: f64) -> Vec<String> {
        self.index.near(lat, lon, radius_m)
    }

    /// Régions qui possèdent une de ces zones d'arrêt.
    pub fn packs_of(&self, areas: Vec<String>) -> Vec<String> {
        self.index.packs_of(&areas)
    }

    /// Recherche par nom hors des paquets de `skip`.
    pub fn search(&self, query: String, skip: Vec<String>, limit: u32) -> Vec<RegionStopInfo> {
        let hits = self.index.search(&query, &skip, limit as usize);
        hits.into_iter()
            .map(|s| RegionStopInfo {
                pack: s.pack,
                area: s.area,
                label: carbogo_core::cities::label(&s.name, &s.city),
                name: s.name,
                city: s.city,
                network: s.network,
                lat: s.lat,
                lon: s.lon,
            })
            .collect()
    }
}

#[derive(uniffi::Object)]
pub struct CarboGo {
    engine: Engine,
}

fn station_info(s: &carbogo_core::Station) -> StationInfo {
    StationInfo {
        idx: s.idx,
        name: s.name.clone(),
        lat: s.lat,
        lon: s.lon,
        navigo: s.navigo,
        lines: s.lines.clone(),
        city: s.city.clone(),
        label: carbogo_core::cities::label(&s.name, &s.city),
        region: carbogo_core::zones::region_at(s.lat, s.lon).to_string(),
    }
}

fn departure(d: &DepartureInfo) -> Departure {
    Departure {
        line: d.line,
        route: d.route,
        trip: d.trip,
        day_offset: d.day_offset,
        pos: d.pos,
        from_station: d.from_station,
        direction: d.direction,
        depart: d.depart,
        dataset_id: d.dataset_id,
    }
}

fn leg_info(l: JourneyLeg) -> LegInfo {
    LegInfo {
        kind: match l.kind {
            LegKind::Ride => LegType::Ride,
            LegKind::Walk => LegType::Walk,
            LegKind::Transfer => LegType::Transfer,
            LegKind::Bike => LegType::Bike,
        },
        line: l.line,
        from_station: l.from_station,
        to_station: l.to_station,
        direction: l.direction,
        depart: l.depart,
        arrive: l.arrive,
        stops: l.stops,
        path: l
            .path
            .into_iter()
            .map(|(lat, lon)| LatLon { lat, lon })
            .collect(),
        stations: l.stations,
        times: l.times,
        distance_m: 0,
        co2_g: 0,
        crowd_board: 0,
        crowd_peak: 0,
        crowd_peak_station: None,
        placement: 0,
        placement_m: 0,
        trip_id: l.trip_id,
        service_day: l.service_day,
        exit: l.exit.map(|e| ExitInfo {
            code: e.code,
            name: e.name,
        }),
        change: None,
    }
}

fn core_section(s: ClosedSection) -> carbogo_core::Section {
    carbogo_core::Section {
        line: s.line,
        from: s.from_station,
        to: s.to_station,
        through: s.through,
    }
}

fn split(request: PlanRequest) -> (Place, Place, PlanOptions) {
    let opts = PlanOptions {
        epoch_day: request.epoch_day,
        minutes: request.minutes,
        max_transfers: request.max_transfers,
        avoid_lines: request.avoid_lines,
        avoid_modes: request.avoid_modes,
        avoid_stations: request.avoid_stations,
        step_free: request.step_free,
        closed_sections: request
            .closed_sections
            .into_iter()
            .map(core_section)
            .collect(),
        cancelled: request
            .cancelled
            .into_iter()
            .map(|c| carbogo_core::CancelledTrip {
                trip_id: c.trip_id,
                service_day: c.service_day,
            })
            .collect(),
        cancelled_at: request.cancelled_at,
        walk_speed: request.walk_speed,
        max_walk_m: request.max_walk_m,
        departures: request.departures,
    };
    (place(request.from), place(request.to), opts)
}

/// Conversion prudente d'une valeur flottante (m, g) vers u32 : arrondie, 0 si
/// elle n'est pas finie ou négative, bornée à `u32::MAX` (C38).
fn to_u32(x: f64) -> u32 {
    if x.is_finite() && x > 0.0 {
        x.round().min(u32::MAX as f64) as u32
    } else {
        0
    }
}

fn to_i32(x: f64) -> i32 {
    if x.is_finite() {
        x.round().clamp(i32::MIN as f64, i32::MAX as f64) as i32
    } else {
        0
    }
}

fn plan_infos(
    engine: &Engine,
    opts: &PlanOptions,
    plans: Vec<carbogo_core::JourneyPlan>,
) -> Result<Vec<PlanInfo>, CarboError> {
    plans
        .into_iter()
        .map(|p| {
            let co2 = engine.co2(&p);
            let places = engine.placements(&p);
            let crowds: Vec<_> = p
                .legs
                .iter()
                .map(|l| engine.leg_crowd(l, opts.epoch_day))
                .collect();
            let changes = engine.changes(&p, opts);
            // Les enrichissements doivent couvrir chaque étape : un `zip` tronquerait
            // le trajet sans le dire (C38).
            let n = p.legs.len();
            if [co2.legs.len(), places.len(), crowds.len(), changes.len()] != [n; 4] {
                return Err(CarboError::Failure {
                    message: format!(
                        "trajet incohérent : {n} étapes, {} CO₂, {} placements, {} affluences, {} changements",
                        co2.legs.len(),
                        places.len(),
                        crowds.len(),
                        changes.len()
                    ),
                });
            }
            Ok(PlanInfo {
                depart: p.depart,
                arrive: p.arrive,
                transfers: p.transfers,
                legs: p
                    .legs
                    .into_iter()
                    .zip(&co2.legs)
                    .zip(places.iter().zip(&crowds).zip(&changes))
                    .map(|((l, &(m, g)), ((place, crowd), change))| LegInfo {
                        distance_m: to_u32(m),
                        co2_g: to_u32(g),
                        crowd_board: crowd.map_or(0, |c| c.0),
                        crowd_peak: crowd.map_or(0, |c| c.1.0),
                        crowd_peak_station: crowd.map(|c| c.1.1),
                        placement: place.map_or(0, |p| match p.position {
                            CarPosition::Front => 1,
                            CarPosition::Middle => 2,
                            CarPosition::Back => 3,
                        }),
                        placement_m: place.map_or(0, |p| to_i32(p.offset_m)),
                        change: change.map(|c| ChangeInfo {
                            needed: c.needed,
                            next_depart: c.next.map(|n| n.depart),
                            next_arrive: c.next.map(|n| n.arrive),
                        }),
                        ..leg_info(l)
                    })
                    .collect(),
                co2_g: to_u32(co2.trip_g),
                car_co2_g: to_u32(co2.car_g),
                saved_co2_g: co2.saved_g,
            })
        })
        .collect()
}

fn place(p: PlaceArg) -> Place {
    match p {
        PlaceArg::Station { idx } => Place::Station(idx),
        PlaceArg::Point { lat, lon } => Place::Point { lat, lon },
        PlaceArg::Stations { lat, lon, stations } => Place::Stations { lat, lon, stations },
    }
}

/// Relit tout le contenu des deux fichiers ; erreur s'ils sont abîmés.
#[uniffi::export]
pub fn check_files(network_path: String, timetable_path: String) -> Result<(), CarboError> {
    Ok(Engine::check_files(
        Path::new(&network_path),
        Path::new(&timetable_path),
    )?)
}

#[uniffi::export]
impl CarboGo {
    /// Ouvre `network.sqlite` et `timetable.bin` (déjà décompressés).
    #[uniffi::constructor]
    pub fn open(network_path: String, timetable_path: String) -> Result<Arc<Self>, CarboError> {
        let engine = Engine::open(Path::new(&network_path), Path::new(&timetable_path))?;
        Ok(Arc::new(CarboGo { engine }))
    }

    /// Rouvre plus vite des fichiers que `open` a déjà acceptés et qui n'ont pas changé depuis.
    #[uniffi::constructor]
    pub fn open_verified(
        network_path: String,
        timetable_path: String,
    ) -> Result<Arc<Self>, CarboError> {
        let engine = Engine::open_verified(Path::new(&network_path), Path::new(&timetable_path))?;
        Ok(Arc::new(CarboGo { engine }))
    }

    pub fn data_version(&self) -> Option<String> {
        self.engine.network.meta("version")
    }

    /// Génération du paquet (identifiant commun aux deux fichiers ; 0 pour un
    /// paquet de format 1).
    pub fn dataset_id(&self) -> u64 {
        self.engine.dataset_id()
    }

    /// Les zones tarifaires des gares sont-elles connues (C32) ? Sinon le champ
    /// `navigo` des gares ne permet pas de conclure et l'app n'affiche pas de
    /// badge « hors forfait » ni de certitude « couvert ».
    pub fn navigo_known(&self) -> bool {
        self.engine.network.meta("navigo_zones").as_deref() != Some("absentes")
    }

    /// Les horaires disent-ils où il y a des escaliers ? Pas avant ceux de la V2.5.
    pub fn knows_steps(&self) -> bool {
        self.engine.network.knows_steps()
    }

    pub fn service_days(&self) -> ServiceDays {
        let (first, last) = self.engine.service_days();
        ServiceDays { first, last }
    }

    pub fn lines(&self) -> Vec<LineInfo> {
        self.engine
            .network
            .lines()
            .iter()
            .map(|l| LineInfo {
                idx: l.idx,
                id: l.id.clone(),
                short_name: l.short_name.clone(),
                long_name: l.long_name.clone(),
                mode: l.mode,
                color: l.color,
                text_color: l.text_color,
                replacement: l.replacement,
                network: l.network.clone(),
                reservation: l.reservation,
            })
            .collect()
    }

    pub fn station(&self, idx: u32) -> Option<StationInfo> {
        self.engine.network.station(idx).map(station_info)
    }

    /// Zones d'arrêt IDFM d'une gare (« IDFM:71264 »), pour le temps réel PRIM.
    pub fn station_areas(&self, idx: u32) -> Vec<String> {
        self.engine.network.station_areas(idx).to_vec()
    }

    /// Zones et quais d'une gare, tels que les cite le temps réel hors Île-de-France.
    pub fn live_stops(&self, idx: u32) -> Vec<String> {
        self.engine.network.live_stops(idx)
    }

    /// Gares qui regroupent ces zones d'arrêt IDFM (info trafic), sans doublon.
    pub fn stations_for_areas(&self, ids: Vec<String>) -> Vec<u32> {
        let mut out: Vec<u32> = ids
            .iter()
            .filter_map(|id| self.engine.network.station_for_area(id))
            .collect();
        out.sort_unstable();
        out.dedup();
        out
    }

    /// Une étape de la ligne `section.line`, qui dessert ces gares, emprunte-t-elle ce tronçon ?
    pub fn crosses(&self, section: ClosedSection, stations: Vec<u32>) -> bool {
        self.engine.crosses(&core_section(section), &stations)
    }

    /// Gares desservies par au moins une ligne d'un des modes donnés (carte).
    pub fn stations_with_modes(&self, modes: Vec<u32>) -> Vec<StationInfo> {
        let net = &self.engine.network;
        net.stations()
            .iter()
            .filter(|s| {
                s.lines
                    .iter()
                    .any(|&l| net.line(l).is_some_and(|l| modes.contains(&l.mode)))
            })
            .map(station_info)
            .collect()
    }

    pub fn search(&self, query: String, limit: u32) -> Result<Vec<StationInfo>, CarboError> {
        Ok(self
            .engine
            .network
            .search(&query, limit)?
            .iter()
            .map(station_info)
            .collect())
    }

    /// Gares dans un rayon (au plus 50 km et 200 gares) ; coordonnées ou rayon
    /// invalides : aucune gare (C35).
    pub fn nearby(&self, lat: f64, lon: f64, radius_m: f64, limit: u32) -> Vec<NearbyStation> {
        const MAX_NEARBY: u32 = 200;
        let net = &self.engine.network;
        net.nearby(lat, lon, radius_m, limit.min(MAX_NEARBY) as usize)
            .into_iter()
            .filter_map(|(i, d)| {
                net.station(i).map(|s| NearbyStation {
                    station: station_info(s),
                    distance_m: d,
                })
            })
            .collect()
    }

    /// Tracés encodés (polyline Google, précision 1e-5) d'une ligne.
    pub fn line_shapes(&self, line: u32) -> Result<Vec<String>, CarboError> {
        Ok(self.engine.network.line_shapes(line)?)
    }

    /// Tracé d'une étape en véhicule pour la carte : `line` et `stations` de l'étape.
    pub fn ride_shape(&self, line: u32, stations: Vec<u32>) -> Result<Vec<LatLon>, CarboError> {
        let path = self.engine.ride_shape(line, &stations)?;
        Ok(path
            .into_iter()
            .map(|(lat, lon)| LatLon { lat, lon })
            .collect())
    }

    /// Facteurs CO₂ du paquet, pour les tuiles À pied, Vélo et Vélib.
    pub fn co2_factors(&self) -> Co2FactorsInfo {
        let f = self.engine.network.co2();
        Co2FactorsInfo {
            car: f.car,
            metro: f.metro,
            rail: f.rail,
            tram: f.tram,
            bus: f.bus,
            bike: f.bike,
            ebike: f.ebike,
            car_detour: carbogo_core::co2::CAR_DETOUR,
            fart_litre: f.fart_litre,
        }
    }

    pub fn plan(&self, request: PlanRequest) -> Result<Vec<PlanInfo>, CarboError> {
        let (from, to, opts) = split(request);
        plan_infos(&self.engine, &opts, self.engine.plan(from, to, &opts)?)
    }

    /// Liste « Suggérés » : toutes les possibilités, sans bus d'abord, chacune
    /// par heure d'arrivée (voir `Engine::suggest`).
    pub fn suggest(&self, request: PlanRequest) -> Result<Vec<PlanInfo>, CarboError> {
        let (from, to, opts) = split(request);
        plan_infos(&self.engine, &opts, self.engine.suggest(from, to, &opts)?)
    }

    /// « Sobre » : vélo ou marche (au plus 30 min) jusqu'à une gare, puis
    /// transport ; le moins de CO₂ d'abord (voir `Engine::suggest_sober`).
    pub fn suggest_sober(&self, request: PlanRequest) -> Result<Vec<PlanInfo>, CarboError> {
        let (from, to, opts) = split(request);
        plan_infos(
            &self.engine,
            &opts,
            self.engine.suggest_sober(from, to, &opts)?,
        )
    }

    /// « Arriver à » : `request.minutes` est l'heure d'arrivée voulue ; les
    /// trajets arrivent à temps, le départ le plus tardif d'abord (voir
    /// `Engine::suggest_arrive_by`).
    pub fn suggest_arrive_by(&self, request: PlanRequest) -> Result<Vec<PlanInfo>, CarboError> {
        let (from, to, opts) = split(request);
        plan_infos(
            &self.engine,
            &opts,
            self.engine.suggest_arrive_by(from, to, &opts)?,
        )
    }

    /// Prochains départs d'une gare dans les `horizon` minutes suivantes.
    pub fn departures(
        &self,
        station: u32,
        epoch_day: u32,
        minutes: u32,
        horizon: u32,
        per_direction: u32,
    ) -> Result<Vec<DepartureInfo>, CarboError> {
        Ok(self
            .engine
            .departures(station, epoch_day, minutes, horizon, per_direction as usize)?
            .into_iter()
            .map(|d| DepartureInfo {
                line: d.line,
                route: d.route,
                trip: d.trip,
                day_offset: d.day_offset,
                pos: d.pos,
                from_station: d.from_station,
                direction: d.direction,
                depart: d.depart,
                dataset_id: d.dataset_id,
            })
            .collect())
    }

    /// Arrêts suivants de la course d'un départ.
    pub fn trip_stops(&self, dep: DepartureInfo) -> Result<Vec<TripStopInfo>, CarboError> {
        Ok(self
            .engine
            .trip_stops(&departure(&dep))?
            .into_iter()
            .map(|s| TripStopInfo {
                station: s.station,
                pos: s.pos,
                arrive: s.arrive,
            })
            .collect())
    }

    /// Étape en véhicule, de la gare du départ jusqu'à la position `to_pos`.
    pub fn ride_leg(&self, dep: DepartureInfo, to_pos: u32) -> Result<LegInfo, CarboError> {
        Ok(leg_info(self.engine.ride_leg(&departure(&dep), to_pos)?))
    }

    /// Affluence estimée d'une gare (0 inconnue, 1 calme … 4 très chargée) le jour
    /// `epoch_day` à `minutes` depuis minuit. Gare ou heure invalide : 0 (inconnue).
    pub fn crowd_level(&self, station: u32, epoch_day: u32, minutes: u32) -> u8 {
        self.engine.crowd_level(station, epoch_day, minutes)
    }

    /// Période des comptages de validations utilisés pour l'affluence
    /// (« 2025-07-01/2026-03-31 »), absente si le paquet n'en a pas.
    pub fn crowd_period(&self) -> Option<String> {
        self.engine.network.meta("crowd_period")
    }

    /// Prochains passages de `line` de `from` vers `to`, avec l'heure d'arrivée,
    /// au plus `count` dans les 2 heures après `minutes`.
    pub fn next_rides(
        &self,
        from: u32,
        to: u32,
        line: u32,
        epoch_day: u32,
        minutes: u32,
        count: u32,
    ) -> Result<Vec<NextRideInfo>, CarboError> {
        Ok(self
            .engine
            .next_rides(from, to, line, epoch_day, minutes, count.min(50) as usize)?
            .into_iter()
            .map(|(d, arrive)| NextRideInfo {
                depart: d.depart,
                arrive,
                direction: d.direction,
            })
            .collect())
    }

    /// Étape à pied entre deux gares (durée de la correspondance du paquet horaires).
    pub fn walks_from(&self, station: u32) -> Vec<WalkOption> {
        self.engine
            .walks_from(station)
            .into_iter()
            .map(|(station, minutes)| WalkOption { station, minutes })
            .collect()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn decompression() {
        let dir = tempfile::tempdir().unwrap();
        let src = dir.path().join("a.zst");
        let dst = dir.path().join("a");
        std::fs::write(&src, zstd::encode_all(&b"bonjour CarboGo"[..], 3).unwrap()).unwrap();
        decompress_zstd(src.display().to_string(), dst.display().to_string()).unwrap();
        assert_eq!(std::fs::read(&dst).unwrap(), b"bonjour CarboGo");
        assert!(
            decompress_zstd(
                dst.display().to_string(),
                dir.path().join("b").display().to_string()
            )
            .is_err()
        );
    }

    fn sha(b: &[u8]) -> String {
        use sha2::Digest;
        to_hex(&sha2::Sha256::digest(b))
    }

    fn leftovers(dir: &Path) -> Vec<String> {
        std::fs::read_dir(dir)
            .unwrap()
            .map(|e| e.unwrap().file_name().to_string_lossy().into_owned())
            .filter(|n| n.ends_with(".tmp"))
            .collect()
    }

    /// C34 : flux invalide, taille dépassée, empreinte incorrecte : erreur, aucun
    /// temporaire restant, ancien fichier intact ; deux appels simultanés sur la
    /// même cible n'entrent pas en collision.
    #[test]
    fn decompression_verifiee() {
        let dir = tempfile::tempdir().unwrap();
        let p = |n: &str| dir.path().join(n).display().to_string();
        let data = vec![7u8; 100_000];
        std::fs::write(p("a.zst"), zstd::encode_all(&data[..], 3).unwrap()).unwrap();
        std::fs::write(p("a"), b"ancien").unwrap();
        let bad = [
            (data.len() as u64 - 1, sha(&data)),
            (data.len() as u64 + 1, sha(&data)),
            (data.len() as u64, sha(b"autre")),
            (MAX_DECOMPRESSED + 1, sha(&data)),
        ];
        for (size, h) in bad {
            assert!(decompress_zstd_checked(p("a.zst"), p("a"), size, h).is_err());
            assert_eq!(std::fs::read(p("a")).unwrap(), b"ancien");
            assert!(leftovers(dir.path()).is_empty());
        }
        // Flux corrompu.
        let mut z = zstd::encode_all(&data[..], 3).unwrap();
        let mid = z.len() / 2;
        z.truncate(mid);
        std::fs::write(p("c.zst"), &z).unwrap();
        assert!(decompress_zstd(p("c.zst"), p("a")).is_err());
        assert_eq!(std::fs::read(p("a")).unwrap(), b"ancien");
        assert!(leftovers(dir.path()).is_empty());
        // Plafond local, indépendant du manifeste.
        assert!(decompress(&p("a.zst"), &p("a"), 1000, None).is_err());
        assert!(leftovers(dir.path()).is_empty());
        // Correct.
        decompress_zstd_checked(
            p("a.zst"),
            p("a"),
            data.len() as u64,
            sha(&data).to_uppercase(),
        )
        .unwrap();
        assert_eq!(std::fs::read(p("a")).unwrap(), data);
        // Concurrence : temporaires distincts, résultat complet.
        std::thread::scope(|s| {
            for _ in 0..4 {
                s.spawn(|| {
                    decompress_zstd_checked(p("a.zst"), p("b"), data.len() as u64, sha(&data))
                        .unwrap()
                });
            }
        });
        assert_eq!(std::fs::read(p("b")).unwrap(), data);
        assert!(leftovers(dir.path()).is_empty());
    }

    /// C38 : conversions flottantes bornées.
    #[test]
    fn conversions_bornees() {
        assert_eq!(to_u32(f64::NAN), 0);
        assert_eq!(to_u32(-3.0), 0);
        assert_eq!(to_u32(f64::INFINITY), 0);
        assert_eq!(to_u32(1e20), u32::MAX);
        assert_eq!(to_u32(2.5), 3);
        assert_eq!(to_i32(-80.4), -80);
        assert_eq!(to_i32(f64::NAN), 0);
        assert_eq!(to_i32(-1e20), i32::MIN);
    }

    /// C10 / C36 / C38 : la façade transmet la génération des départs et la
    /// redemande ; les trajets convertis ont une valeur par étape.
    #[test]
    fn facade_bout_en_bout() {
        let dir = tempfile::tempdir().unwrap();
        let fixtures = concat!(
            env!("CARGO_MANIFEST_DIR"),
            "/../carbogo-builder/tests/fixtures"
        );
        carbogo_builder::run(&carbogo_builder::Options {
            gtfs: format!("{fixtures}/mini").into(),
            out: dir.path().to_path_buf(),
            start: chrono::NaiveDate::from_ymd_opt(2026, 12, 14).unwrap(),
            days: 3,
            zstd_level: 1,
            validations: None,
        })
        .unwrap();
        let p = |n: &str| dir.path().join(n).display().to_string();
        let c = CarboGo::open(p("network.sqlite"), p("timetable.bin")).unwrap();
        assert_ne!(c.dataset_id(), 0);
        assert!(c.navigo_known());
        let chat = c.search("Châtelet".into(), 1).unwrap()[0].idx;
        let nation = c.search("Nation".into(), 1).unwrap()[0].idx;
        let day = c.service_days().first;
        let deps = c.departures(chat, day, 7 * 60 + 59, 60, 2).unwrap();
        assert!(deps.iter().all(|d| d.dataset_id == c.dataset_id()));
        let d = &deps[0];
        let same = |dataset_id| DepartureInfo { dataset_id, ..*d };
        assert!(c.trip_stops(same(d.dataset_id)).is_ok());
        assert!(c.trip_stops(same(d.dataset_id ^ 1)).is_err());
        assert!(c.departures(u32::MAX, day, 480, 60, 2).is_err());
        assert!(c.nearby(f64::NAN, 2.3, 800.0, 6).is_empty());
        assert_eq!(c.crowd_level(u32::MAX, u32::MAX, u32::MAX), 0);
        let plans = c
            .plan(PlanRequest {
                from: PlaceArg::Station { idx: chat },
                to: PlaceArg::Station { idx: nation },
                epoch_day: day,
                minutes: 7 * 60 + 59,
                max_transfers: 4,
                avoid_lines: vec![],
                avoid_modes: vec![],
                avoid_stations: vec![],
                step_free: false,
                closed_sections: vec![],
                cancelled: vec![],
                cancelled_at: 0,
                walk_speed: 75.0,
                max_walk_m: 1000.0,
                departures: 3,
            })
            .unwrap();
        assert!(!plans.is_empty());
        // C16 : identité GTFS des courses transmise à l'app.
        assert!(plans.iter().any(|p| {
            p.legs
                .iter()
                .any(|l| l.trip_id.is_some() && l.service_day == Some(day))
        }));
        assert!(
            plans.iter().all(|p| !p.legs.is_empty()
                && p.legs.iter().all(|l| l.distance_m > 0 || l.line.is_none()))
        );
    }
}
