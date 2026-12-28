//! Format binaire du paquet horaires (`timetable-*.bin`).
//!
//! Le fichier est conçu pour être mappé en mémoire puis lu sans copie : toutes
//! les sections sont des tableaux de `u32` ou `u16` en petit-boutiste, alignés
//! sur 4 octets, dans un ordre fixe. Leurs longueurs se déduisent de l'en-tête.
//!
//! Organisation (une « route » au sens RAPTOR est un motif d'arrêts : toutes les
//! courses d'une même ligne qui desservent exactement la même suite d'arrêts et
//! ne se dépassent pas) :
//!
//! | Section            | Type                 | Longueur              |
//! |--------------------|----------------------|-----------------------|
//! | stop_station       | u32                  | n_stops               |
//! | stop_routes_idx    | u32                  | n_stops + 1           |
//! | stop_routes        | [`StopRoute`]        | n_stop_routes         |
//! | transfers_idx      | u32                  | n_stops + 1           |
//! | transfers          | [`Transfer`]         | n_transfers           |
//! | route_stops_idx    | u32                  | n_routes + 1          |
//! | route_stops        | u32                  | n_route_stops         |
//! | route_trips_idx    | u32                  | n_routes + 1          |
//! | route_line         | u32                  | n_routes              |
//! | route_times_idx    | u32                  | n_routes + 1          |
//! | trip_calendar      | u32                  | n_trips               |
//! | calendars          | u32 (bits = jours)   | n_calendars           |
//! | line_mode          | u32                  | n_lines               |
//! | arrivals           | u16 (minutes)        | n_times (+ bourrage)  |
//! | departures         | u16 (minutes)        | n_times (+ bourrage)  |
//! | route_stop_flags   | u8 (version 2)       | n_route_stops (+ b.)  |
//!
//! `route_stop_flags` (format 2) : restrictions GTFS par route et position,
//! bit 0 = montée interdite (`pickup_type` ≠ 0), bit 1 = descente interdite
//! (`drop_off_type` ≠ 0). Le constructeur sépare en routes distinctes les
//! courses dont les restrictions diffèrent : elles valent donc pour toutes les
//! courses de la route. Un paquet de format 1 n'a pas cette section (tout est
//! permis) ni d'identifiant de génération (`dataset_id` nul).
//!
//! Les horaires de la course `k` (0 = première de la route) à la position `p`
//! de la route `r` sont à `route_times_idx[r] + k * nb_arrêts(r) + p`.
//! Les heures sont en minutes depuis minuit du jour de service et peuvent
//! dépasser 1440 (courses après minuit, comme dans le GTFS). Le constructeur
//! arrondit les arrivées à la minute supérieure et les départs à la minute
//! inférieure : une correspondance possible en minutes l'est aussi à la seconde
//! près. À un même arrêt, le départ peut donc précéder l'arrivée d'une minute.

use bytemuck::{Pod, Zeroable};

pub const MAGIC: [u8; 4] = *b"CGTT";
pub const VERSION: u32 = 2;
/// Plus ancienne version encore lue (paquets déjà installés sur les téléphones).
pub const MIN_VERSION: u32 = 1;
/// Montée interdite à cette position de la route.
pub const NO_PICKUP: u8 = 1;
/// Descente interdite à cette position de la route.
pub const NO_DROP_OFF: u8 = 2;
/// Durée maximale d'une correspondance à pied (minutes), contrôlée à l'ouverture.
pub const MAX_TRANSFER_MIN: u32 = 24 * 60;
/// Nombre maximal de jours de service représentables (bits d'un `u32`).
pub const MAX_DAYS: u32 = 32;

/// Modes de transport, identiques à la colonne `lines.mode` de `network.sqlite`.
#[repr(u32)]
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, PartialOrd, Ord)]
pub enum Mode {
    Metro = 0,
    Rer = 1,
    Transilien = 2,
    Tram = 3,
    Bus = 4,
    Cable = 5,
    Ter = 6,
    /// Intercités de jour (paquet `fr-trains`, V2).
    Intercites = 7,
    /// Autocar interurbain, y compris les cars TER (paquets régionaux, V2).
    Autocar = 8,
    /// TGV INOUI et OUIGO, à réservation obligatoire (paquet `fr-trains`, V2).
    Tgv = 9,
    /// Bateau : navette fluviale, traversée d'un port (V2). Le builder l'écrit dans
    /// `network.sqlite` seulement, voir [`Mode::in_timetable`].
    Bateau = 10,
}

impl Mode {
    pub const ALL: [Mode; 11] = [
        Mode::Metro,
        Mode::Rer,
        Mode::Transilien,
        Mode::Tram,
        Mode::Bus,
        Mode::Cable,
        Mode::Ter,
        Mode::Intercites,
        Mode::Autocar,
        Mode::Tgv,
        Mode::Bateau,
    ];

    pub fn from_u32(v: u32) -> Option<Mode> {
        Mode::ALL.get(v as usize).copied()
    }

    pub fn label(self) -> &'static str {
        match self {
            Mode::Metro => "Métro",
            Mode::Rer => "RER",
            Mode::Transilien => "Transilien",
            Mode::Tram => "Tramway",
            Mode::Bus => "Bus",
            Mode::Cable => "Câble",
            Mode::Ter => "TER",
            Mode::Intercites => "Intercités",
            Mode::Autocar => "Autocar",
            Mode::Tgv => "TGV",
            Mode::Bateau => "Bateau",
        }
    }

    /// Mode écrit dans `timetable.bin`. L'app 2.0.0-beta.1 refuse un fichier qui a un mode
    /// qu'elle ne connaît pas : un bateau y est noté comme un bus. Le vrai mode est dans
    /// `network.sqlite`, et c'est lui que le moteur suit.
    pub fn in_timetable(self) -> Mode {
        match self {
            Mode::Bateau => Mode::Bus,
            m => m,
        }
    }
}

#[repr(C)]
#[derive(Debug, Clone, Copy, PartialEq, Eq, Pod, Zeroable)]
pub struct Header {
    pub magic: [u8; 4],
    pub version: u32,
    /// Premier jour de service, en jours depuis le 1er janvier 1970.
    pub start_day: u32,
    pub num_days: u32,
    pub n_stops: u32,
    pub n_routes: u32,
    pub n_trips: u32,
    pub n_times: u32,
    pub n_route_stops: u32,
    pub n_stop_routes: u32,
    pub n_transfers: u32,
    pub n_calendars: u32,
    pub n_lines: u32,
    /// Identifiant de génération (format 2), commun au paquet horaires, à la base
    /// réseau (`meta.dataset_id`) et au manifeste : deux fichiers de générations
    /// différentes sont refusés ensemble. Mots de poids faible puis fort ; 0 en format 1.
    pub dataset_id: [u32; 2],
    pub reserved: u32,
}

impl Header {
    pub fn dataset_id(&self) -> u64 {
        self.dataset_id[0] as u64 | (self.dataset_id[1] as u64) << 32
    }
}

/// Une route qui dessert un arrêt, et la position de l'arrêt dans cette route.
#[repr(C)]
#[derive(Debug, Clone, Copy, PartialEq, Eq, Pod, Zeroable)]
pub struct StopRoute {
    pub route: u32,
    pub pos: u32,
}

/// Correspondance à pied vers un autre arrêt.
#[repr(C)]
#[derive(Debug, Clone, Copy, PartialEq, Eq, Pod, Zeroable)]
pub struct Transfer {
    pub to: u32,
    pub minutes: u32,
}

#[derive(Debug, thiserror::Error)]
pub enum FormatError {
    #[error("fichier trop court ou tronqué")]
    Truncated,
    #[error("ce n'est pas un paquet horaires CarboGo")]
    BadMagic,
    #[error("version de format {0} non prise en charge (attendu {MIN_VERSION} à {VERSION})")]
    BadVersion(u32),
    #[error("données mal alignées en mémoire")]
    Misaligned,
    #[error("index incohérent : {0}")]
    Inconsistent(&'static str),
}

/// Vue sans copie sur un paquet horaires.
#[derive(Debug, Clone, Copy)]
pub struct Timetable<'a> {
    pub header: Header,
    pub stop_station: &'a [u32],
    pub stop_routes_idx: &'a [u32],
    pub stop_routes: &'a [StopRoute],
    pub transfers_idx: &'a [u32],
    pub transfers: &'a [Transfer],
    pub route_stops_idx: &'a [u32],
    pub route_stops: &'a [u32],
    pub route_trips_idx: &'a [u32],
    pub route_line: &'a [u32],
    pub route_times_idx: &'a [u32],
    pub trip_calendar: &'a [u32],
    pub calendars: &'a [u32],
    pub line_mode: &'a [u32],
    pub arrivals: &'a [u16],
    pub departures: &'a [u16],
    /// Vide en format 1 (aucune restriction).
    pub route_stop_flags: &'a [u8],
}

struct Cursor<'a> {
    buf: &'a [u8],
    pos: usize,
}

impl<'a> Cursor<'a> {
    /// `n` éléments de type `T`, puis bourrage jusqu'au multiple de 4. Toutes les
    /// tailles viennent de l'en-tête : calculs vérifiés, y compris sur 32 bits.
    fn take<T: Pod>(&mut self, n: usize) -> Result<&'a [T], FormatError> {
        let bytes = n
            .checked_mul(size_of::<T>())
            .ok_or(FormatError::Truncated)?;
        let padded = bytes.checked_add(3).ok_or(FormatError::Truncated)? & !3;
        let end = self.pos.checked_add(padded).ok_or(FormatError::Truncated)?;
        if end > self.buf.len() {
            return Err(FormatError::Truncated);
        }
        let slice = &self.buf[self.pos..self.pos + bytes];
        self.pos = end;
        bytemuck::try_cast_slice(slice).map_err(|_| FormatError::Misaligned)
    }
}

impl<'a> Timetable<'a> {
    /// Lit un paquet horaires. `buf` doit être aligné sur 4 octets, ce qui est
    /// toujours le cas d'un fichier mappé en mémoire.
    pub fn from_bytes(buf: &'a [u8]) -> Result<Self, FormatError> {
        let hsize = size_of::<Header>();
        if buf.len() < hsize {
            return Err(FormatError::Truncated);
        }
        let header: Header = bytemuck::pod_read_unaligned(&buf[..hsize]);
        if header.magic != MAGIC {
            return Err(FormatError::BadMagic);
        }
        if !(MIN_VERSION..=VERSION).contains(&header.version) {
            return Err(FormatError::BadVersion(header.version));
        }
        let h = header;
        let (s, r) = (h.n_stops as usize, h.n_routes as usize);
        let plus_one = |n: usize| n.checked_add(1).ok_or(FormatError::Truncated);
        let (s1, r1) = (plus_one(s)?, plus_one(r)?);
        let mut c = Cursor { buf, pos: hsize };
        let mut tt = Timetable {
            header,
            stop_station: c.take(s)?,
            stop_routes_idx: c.take(s1)?,
            stop_routes: c.take(h.n_stop_routes as usize)?,
            transfers_idx: c.take(s1)?,
            transfers: c.take(h.n_transfers as usize)?,
            route_stops_idx: c.take(r1)?,
            route_stops: c.take(h.n_route_stops as usize)?,
            route_trips_idx: c.take(r1)?,
            route_line: c.take(r)?,
            route_times_idx: c.take(r1)?,
            trip_calendar: c.take(h.n_trips as usize)?,
            calendars: c.take(h.n_calendars as usize)?,
            line_mode: c.take(h.n_lines as usize)?,
            arrivals: c.take(h.n_times as usize)?,
            departures: c.take(h.n_times as usize)?,
            route_stop_flags: &[],
        };
        if h.version >= 2 {
            tt.route_stop_flags = c.take(h.n_route_stops as usize)?;
        }
        tt.validate()?;
        Ok(tt)
    }

    /// Lecture avec la vérification complète (`validate_indices`), à faire une
    /// fois par génération, à l'ouverture du moteur ou avant publication.
    pub fn from_bytes_checked(buf: &'a [u8]) -> Result<Self, FormatError> {
        let tt = Self::from_bytes(buf)?;
        tt.validate_indices()?;
        Ok(tt)
    }

    fn validate(&self) -> Result<(), FormatError> {
        use FormatError::Inconsistent as E;
        let last = |v: &[u32]| v.last().copied().unwrap_or(0) as usize;
        if last(self.stop_routes_idx) != self.stop_routes.len() {
            return Err(E("stop_routes_idx"));
        }
        if last(self.transfers_idx) != self.transfers.len() {
            return Err(E("transfers_idx"));
        }
        if last(self.route_stops_idx) != self.route_stops.len() {
            return Err(E("route_stops_idx"));
        }
        if last(self.route_trips_idx) != self.trip_calendar.len() {
            return Err(E("route_trips_idx"));
        }
        if last(self.route_times_idx) != self.arrivals.len() {
            return Err(E("route_times_idx"));
        }
        Ok(())
    }

    /// Vérification complète (parcourt tout le fichier, une fois par génération) :
    /// tableaux d'index (premier 0, croissants, dernier = taille), références
    /// croisées, calendriers, modes, horaires croissants le long des courses et
    /// sans dépassement entre courses d'une route. Après elle, aucun accesseur ne
    /// peut paniquer ni lire hors du fichier, et RAPTOR peut chercher les courses
    /// par dichotomie. La lecture simple (`from_bytes`) ne fait que les contrôles
    /// de taille, en temps constant.
    pub fn validate_indices(&self) -> Result<(), FormatError> {
        use FormatError::Inconsistent as E;
        let h = &self.header;
        if h.num_days == 0 || h.num_days > MAX_DAYS {
            return Err(E("nombre de jours hors de 1..=32"));
        }
        if h.start_day.checked_add(h.num_days).is_none() {
            return Err(E("premier jour hors bornes"));
        }
        for (v, len, name) in [
            (
                self.stop_routes_idx,
                self.stop_routes.len(),
                "stop_routes_idx",
            ),
            (self.transfers_idx, self.transfers.len(), "transfers_idx"),
            (
                self.route_stops_idx,
                self.route_stops.len(),
                "route_stops_idx",
            ),
            (
                self.route_trips_idx,
                self.trip_calendar.len(),
                "route_trips_idx",
            ),
            (self.route_times_idx, self.arrivals.len(), "route_times_idx"),
        ] {
            if !valid_offsets(v, len) {
                return Err(E(name));
            }
        }
        let n_stops = h.n_stops;
        if self.route_stops.iter().any(|&s| s >= n_stops) {
            return Err(E("route_stops hors bornes"));
        }
        if self
            .transfers
            .iter()
            .any(|t| t.to >= n_stops || t.minutes > MAX_TRANSFER_MIN)
        {
            return Err(E("transfers hors bornes"));
        }
        if self.route_line.iter().any(|&l| l >= h.n_lines) {
            return Err(E("route_line hors bornes"));
        }
        if self.line_mode.iter().any(|&m| Mode::from_u32(m).is_none()) {
            return Err(E("mode inconnu"));
        }
        if self.trip_calendar.iter().any(|&c| c >= h.n_calendars) {
            return Err(E("trip_calendar hors bornes"));
        }
        if h.num_days < 32 && self.calendars.iter().any(|&c| c >> h.num_days != 0) {
            return Err(E("calendrier au-delà des jours couverts"));
        }
        if !self.route_stop_flags.is_empty()
            && self.route_stop_flags.len() != self.route_stops.len()
        {
            return Err(E("route_stop_flags"));
        }
        // Chaque (route, position) une fois et une seule dans l'index par arrêt.
        if self.stop_routes.len() != self.route_stops.len() {
            return Err(E("stop_routes incomplet"));
        }
        let mut seen = vec![false; self.route_stops.len()];
        for stop in 0..self.n_stops() {
            for sr in self.routes_at(stop) {
                let r = sr.route as usize;
                if r >= self.n_routes() {
                    return Err(E("stop_routes : route hors bornes"));
                }
                let stops = self.route_stops(r);
                if sr.pos as usize >= stops.len() || stops[sr.pos as usize] as usize != stop {
                    return Err(E("stop_routes incohérent avec route_stops"));
                }
                let g = self.route_stops_idx[r] as usize + sr.pos as usize;
                if std::mem::replace(&mut seen[g], true) {
                    return Err(E("stop_routes en double"));
                }
            }
        }
        for r in 0..self.n_routes() {
            let n_st = (self.route_stops_idx[r + 1] - self.route_stops_idx[r]) as usize;
            let n_tr = (self.route_trips_idx[r + 1] - self.route_trips_idx[r]) as usize;
            let n_ti = (self.route_times_idx[r + 1] - self.route_times_idx[r]) as usize;
            if n_st < 2 || n_st.checked_mul(n_tr) != Some(n_ti) {
                return Err(E("taille des horaires d'une route"));
            }
            let base = self.route_times_idx[r] as usize;
            let (arr, dep) = (
                &self.arrivals[base..base + n_ti],
                &self.departures[base..base + n_ti],
            );
            for k in 0..n_tr {
                let (a, d) = (
                    &arr[k * n_st..(k + 1) * n_st],
                    &dep[k * n_st..(k + 1) * n_st],
                );
                for p in 0..n_st {
                    // Départ arrondi vers le bas, arrivée vers le haut : une minute d'écart au plus.
                    if (d[p] as u32) + 1 < a[p] as u32 || (p + 1 < n_st && a[p + 1] < d[p]) {
                        return Err(E("horaires décroissants le long d'une course"));
                    }
                }
                if k > 0 {
                    let prev = (k - 1) * n_st;
                    if (0..n_st).any(|p| dep[prev + p] > d[p] || arr[prev + p] > a[p]) {
                        return Err(E("courses qui se dépassent dans une route"));
                    }
                }
            }
        }
        Ok(())
    }

    pub fn n_stops(&self) -> usize {
        self.header.n_stops as usize
    }

    pub fn n_routes(&self) -> usize {
        self.header.n_routes as usize
    }

    pub fn route_stops(&self, r: usize) -> &'a [u32] {
        &self.route_stops[self.route_stops_idx[r] as usize..self.route_stops_idx[r + 1] as usize]
    }

    pub fn route_n_trips(&self, r: usize) -> usize {
        (self.route_trips_idx[r + 1] - self.route_trips_idx[r]) as usize
    }

    pub fn routes_at(&self, stop: usize) -> &'a [StopRoute] {
        &self.stop_routes
            [self.stop_routes_idx[stop] as usize..self.stop_routes_idx[stop + 1] as usize]
    }

    pub fn transfers_from(&self, stop: usize) -> &'a [Transfer] {
        &self.transfers[self.transfers_idx[stop] as usize..self.transfers_idx[stop + 1] as usize]
    }

    /// Indice global (dans `arrivals`/`departures`) de la course `k` de la route `r` à la position `p`.
    #[inline]
    pub fn time_index(&self, r: usize, k: usize, p: usize) -> usize {
        let n = (self.route_stops_idx[r + 1] - self.route_stops_idx[r]) as usize;
        self.route_times_idx[r] as usize + k * n + p
    }

    /// La course `k` de la route `r` circule-t-elle le jour de service `day` (0 = `start_day`) ?
    #[inline]
    pub fn trip_runs(&self, r: usize, k: usize, day: u32) -> bool {
        let t = self.route_trips_idx[r] as usize + k;
        day < MAX_DAYS && self.calendars[self.trip_calendar[t] as usize] & (1 << day) != 0
    }

    pub fn route_mode(&self, r: usize) -> Option<Mode> {
        Mode::from_u32(self.line_mode[self.route_line[r] as usize])
    }

    #[inline]
    fn stop_flags(&self, r: usize, p: usize) -> u8 {
        if self.route_stop_flags.is_empty() {
            0
        } else {
            self.route_stop_flags[self.route_stops_idx[r] as usize + p]
        }
    }

    /// Peut-on monter à la position `p` de la route `r` (`pickup_type` GTFS) ?
    #[inline]
    pub fn can_board(&self, r: usize, p: usize) -> bool {
        self.stop_flags(r, p) & NO_PICKUP == 0
    }

    /// Peut-on descendre à la position `p` de la route `r` (`drop_off_type` GTFS) ?
    #[inline]
    pub fn can_alight(&self, r: usize, p: usize) -> bool {
        self.stop_flags(r, p) & NO_DROP_OFF == 0
    }

    pub fn dataset_id(&self) -> u64 {
        self.header.dataset_id()
    }

    /// Copie modifiable du paquet.
    pub fn to_data(&self) -> TimetableData {
        TimetableData {
            start_day: self.header.start_day,
            num_days: self.header.num_days,
            stop_station: self.stop_station.to_vec(),
            stop_routes_idx: self.stop_routes_idx.to_vec(),
            stop_routes: self.stop_routes.to_vec(),
            transfers_idx: self.transfers_idx.to_vec(),
            transfers: self.transfers.to_vec(),
            route_stops_idx: self.route_stops_idx.to_vec(),
            route_stops: self.route_stops.to_vec(),
            route_trips_idx: self.route_trips_idx.to_vec(),
            route_line: self.route_line.to_vec(),
            route_times_idx: self.route_times_idx.to_vec(),
            trip_calendar: self.trip_calendar.to_vec(),
            calendars: self.calendars.to_vec(),
            line_mode: self.line_mode.to_vec(),
            arrivals: self.arrivals.to_vec(),
            departures: self.departures.to_vec(),
            route_stop_flags: self.route_stop_flags.to_vec(),
            dataset_id: self.dataset_id(),
        }
    }
}

/// Tableau d'index CSR valide : premier 0, croissant, dernier = taille du tableau indexé.
fn valid_offsets(offsets: &[u32], expected_len: usize) -> bool {
    offsets.first() == Some(&0)
        && offsets.windows(2).all(|w| w[0] <= w[1])
        && offsets.last().is_some_and(|&v| v as usize == expected_len)
}

/// Contenu d'un paquet horaires en mémoire, prêt à être sérialisé.
#[derive(Debug, Default, Clone, PartialEq, Eq)]
pub struct TimetableData {
    pub start_day: u32,
    pub num_days: u32,
    pub stop_station: Vec<u32>,
    pub stop_routes_idx: Vec<u32>,
    pub stop_routes: Vec<StopRoute>,
    pub transfers_idx: Vec<u32>,
    pub transfers: Vec<Transfer>,
    pub route_stops_idx: Vec<u32>,
    pub route_stops: Vec<u32>,
    pub route_trips_idx: Vec<u32>,
    pub route_line: Vec<u32>,
    pub route_times_idx: Vec<u32>,
    pub trip_calendar: Vec<u32>,
    pub calendars: Vec<u32>,
    pub line_mode: Vec<u32>,
    pub arrivals: Vec<u16>,
    pub departures: Vec<u16>,
    /// Restrictions par route et position (`NO_PICKUP`, `NO_DROP_OFF`) ; vide = aucune.
    pub route_stop_flags: Vec<u8>,
    pub dataset_id: u64,
}

impl TimetableData {
    pub fn to_bytes(&self) -> Vec<u8> {
        let mut out = Vec::new();
        self.write_to(&mut out).expect("écriture en mémoire");
        out
    }

    /// Écrit le paquet au fil de l'eau : un téléphone n'a pas à en tenir deux copies.
    pub fn write_to(&self, out: &mut impl std::io::Write) -> std::io::Result<()> {
        let header = Header {
            magic: MAGIC,
            version: VERSION,
            start_day: self.start_day,
            num_days: self.num_days,
            n_stops: self.stop_station.len() as u32,
            n_routes: self.route_line.len() as u32,
            n_trips: self.trip_calendar.len() as u32,
            n_times: self.arrivals.len() as u32,
            n_route_stops: self.route_stops.len() as u32,
            n_stop_routes: self.stop_routes.len() as u32,
            n_transfers: self.transfers.len() as u32,
            n_calendars: self.calendars.len() as u32,
            n_lines: self.line_mode.len() as u32,
            dataset_id: [self.dataset_id as u32, (self.dataset_id >> 32) as u32],
            reserved: 0,
        };
        out.write_all(bytemuck::bytes_of(&header))?;
        fn put<T: Pod>(out: &mut impl std::io::Write, v: &[T]) -> std::io::Result<()> {
            let bytes: &[u8] = bytemuck::cast_slice(v);
            out.write_all(bytes)?;
            out.write_all(&[0u8; 3][..bytes.len().next_multiple_of(4) - bytes.len()])
        }
        put(out, &self.stop_station)?;
        put(out, &self.stop_routes_idx)?;
        put(out, &self.stop_routes)?;
        put(out, &self.transfers_idx)?;
        put(out, &self.transfers)?;
        put(out, &self.route_stops_idx)?;
        put(out, &self.route_stops)?;
        put(out, &self.route_trips_idx)?;
        put(out, &self.route_line)?;
        put(out, &self.route_times_idx)?;
        put(out, &self.trip_calendar)?;
        put(out, &self.calendars)?;
        put(out, &self.line_mode)?;
        put(out, &self.arrivals)?;
        put(out, &self.departures)?;
        if self.route_stop_flags.is_empty() {
            put(out, &vec![0u8; self.route_stops.len()])?;
        } else {
            put(out, &self.route_stop_flags)?;
        }
        Ok(())
    }
}

/// Tampon d'octets aligné sur 4, pour relire un paquet depuis un `Vec` (tests, PC).
pub struct AlignedBytes(Vec<u32>, usize);

impl AlignedBytes {
    pub fn new(bytes: &[u8]) -> Self {
        let mut words = vec![0u32; bytes.len().div_ceil(4)];
        bytemuck::cast_slice_mut::<u32, u8>(&mut words)[..bytes.len()].copy_from_slice(bytes);
        AlignedBytes(words, bytes.len())
    }

    pub fn as_bytes(&self) -> &[u8] {
        &bytemuck::cast_slice(&self.0)[..self.1]
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn sample() -> TimetableData {
        // 3 arrêts, 1 route A->B->C avec 2 courses, 1 correspondance B->A.
        TimetableData {
            start_day: 20_000,
            num_days: 14,
            stop_station: vec![0, 1, 2],
            stop_routes_idx: vec![0, 1, 2, 3],
            stop_routes: vec![
                StopRoute { route: 0, pos: 0 },
                StopRoute { route: 0, pos: 1 },
                StopRoute { route: 0, pos: 2 },
            ],
            transfers_idx: vec![0, 0, 1, 1],
            transfers: vec![Transfer { to: 0, minutes: 3 }],
            route_stops_idx: vec![0, 3],
            route_stops: vec![0, 1, 2],
            route_trips_idx: vec![0, 2],
            route_line: vec![0],
            route_times_idx: vec![0, 6],
            trip_calendar: vec![0, 0],
            calendars: vec![0b11],
            line_mode: vec![Mode::Metro as u32],
            arrivals: vec![480, 483, 487, 490, 493, 497],
            departures: vec![480, 484, 487, 490, 494, 497],
            route_stop_flags: Vec::new(),
            dataset_id: 0x0123_4567_89ab_cdef,
        }
    }

    #[test]
    fn aller_retour() {
        let data = sample();
        let bytes = AlignedBytes::new(&data.to_bytes());
        let tt = Timetable::from_bytes(bytes.as_bytes()).unwrap();
        assert_eq!(tt.n_stops(), 3);
        assert_eq!(tt.route_stops(0), &[0, 1, 2]);
        assert_eq!(tt.departures[tt.time_index(0, 1, 1)], 494);
        assert!(tt.trip_runs(0, 0, 1));
        assert!(!tt.trip_runs(0, 0, 2));
        assert_eq!(tt.transfers_from(1), &[Transfer { to: 0, minutes: 3 }]);
        assert_eq!(tt.route_mode(0), Some(Mode::Metro));
    }

    #[test]
    fn refuse_un_fichier_tronque() {
        let bytes = sample().to_bytes();
        let short = AlignedBytes::new(&bytes[..bytes.len() - 8]);
        assert!(matches!(
            Timetable::from_bytes(short.as_bytes()),
            Err(FormatError::Truncated)
        ));
    }

    #[test]
    fn refuse_un_mauvais_magique() {
        let mut bytes = sample().to_bytes();
        bytes[0] = b'X';
        let b = AlignedBytes::new(&bytes);
        assert!(matches!(
            Timetable::from_bytes(b.as_bytes()),
            Err(FormatError::BadMagic)
        ));
    }

    fn checked(d: &TimetableData) -> Result<(), FormatError> {
        let b = AlignedBytes::new(&d.to_bytes());
        Timetable::from_bytes_checked(b.as_bytes()).map(|_| ())
    }

    /// D01 / C17 : chaque incohérence est refusée par la vérification complète.
    #[test]
    fn verification_complete() {
        assert!(checked(&sample()).is_ok());
        type Mutation = Box<dyn Fn(&mut TimetableData)>;
        let cases: Vec<(&str, Mutation)> = vec![
            (
                "offsets décroissants",
                Box::new(|d| d.stop_routes_idx = vec![0, 2, 1, 3]),
            ),
            (
                "premier offset non nul",
                Box::new(|d| d.transfers_idx = vec![1, 1, 1, 1]),
            ),
            (
                "StopRoute hors borne",
                Box::new(|d| d.stop_routes[0].pos = 7),
            ),
            (
                "StopRoute incohérent",
                Box::new(|d| d.stop_routes.swap(0, 1)),
            ),
            (
                "StopRoute route inconnue",
                Box::new(|d| d.stop_routes[0].route = 9),
            ),
            ("calendrier inconnu", Box::new(|d| d.trip_calendar[1] = 5)),
            (
                "calendrier hors fenêtre",
                Box::new(|d| d.calendars[0] = 1 << 20),
            ),
            ("0 jour", Box::new(|d| d.num_days = 0)),
            ("33 jours", Box::new(|d| d.num_days = 33)),
            ("horaires décroissants", Box::new(|d| d.arrivals[2] = 470)),
            (
                "courses qui se dépassent",
                Box::new(|d| d.departures[3] = 470),
            ),
            (
                "correspondance hors borne",
                Box::new(|d| d.transfers[0].to = 3),
            ),
            (
                "correspondance trop longue",
                Box::new(|d| d.transfers[0].minutes = 100_000),
            ),
            ("mode inconnu", Box::new(|d| d.line_mode[0] = 99)),
            ("ligne inconnue", Box::new(|d| d.route_line[0] = 1)),
            ("arrêt inconnu", Box::new(|d| d.route_stops[2] = 3)),
        ];
        for (name, f) in cases {
            let mut d = sample();
            f(&mut d);
            assert!(checked(&d).is_err(), "{name} accepté");
        }
    }

    /// C18 : tailles extrêmes dans l'en-tête : erreur, jamais de dépassement.
    #[test]
    fn tailles_extremes() {
        let bytes = sample().to_bytes();
        for field in 4..13 {
            for v in [u32::MAX, u32::MAX - 1, 1 << 31, 1 << 30] {
                let mut b = bytes.clone();
                b[field * 4..field * 4 + 4].copy_from_slice(&v.to_le_bytes());
                let a = AlignedBytes::new(&b);
                assert!(
                    Timetable::from_bytes_checked(a.as_bytes()).is_err(),
                    "champ {field} = {v}"
                );
            }
        }
    }

    /// Ancien format 1 (sans restrictions ni identifiant) toujours lu.
    #[test]
    fn lit_le_format_1() {
        let d = sample();
        let mut b = d.to_bytes();
        b[4..8].copy_from_slice(&1u32.to_le_bytes());
        b[52..60].fill(0);
        let flags = d.route_stops.len().next_multiple_of(4);
        b.truncate(b.len() - flags);
        let a = AlignedBytes::new(&b);
        let tt = Timetable::from_bytes_checked(a.as_bytes()).unwrap();
        assert_eq!(tt.header.version, 1);
        assert!(tt.route_stop_flags.is_empty() && tt.can_board(0, 1) && tt.can_alight(0, 1));
        assert_eq!(tt.dataset_id(), 0);
        let a = AlignedBytes::new(&d.to_bytes());
        assert_eq!(
            Timetable::from_bytes(a.as_bytes()).unwrap().dataset_id(),
            0x0123_4567_89ab_cdef
        );
    }

    /// Mutations aléatoires d'un paquet valide : lecture vérifiée sans panique, et
    /// un paquet accepté se parcourt sans panique.
    #[test]
    fn mutations_sans_panique() {
        let base = sample().to_bytes();
        let mut rng = crate::synth::Rng::new(5);
        for _ in 0..20_000 {
            let mut b = base.clone();
            for _ in 0..rng.range(1, 4) {
                let i = rng.range(0, b.len() as u32) as usize;
                b[i] = rng.next_u64() as u8;
            }
            let cut = if rng.range(0, 10) == 0 {
                rng.range(0, b.len() as u32) as usize
            } else {
                b.len()
            };
            let a = AlignedBytes::new(&b[..cut]);
            if let Ok(tt) = Timetable::from_bytes_checked(a.as_bytes()) {
                let mut r = crate::Raptor::new(&tt);
                for s in 0..tt.n_stops() as u32 {
                    let q = crate::Query {
                        origins: vec![(s, 0)],
                        targets: vec![((s + 1) % tt.n_stops() as u32, 1)],
                        day: rng.range(0, tt.header.num_days),
                        depart: rng.range(0, 1500),
                        max_transfers: 3,
                        walk_pct: 100,
                    };
                    let _ = r.route(&q, &crate::Avoid::none(&tt));
                }
            }
        }
    }
}
