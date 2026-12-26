//! Réseaux synthétiques pseudo-aléatoires, pour les tests croisés et les mesures.

use crate::format::{Mode, StopRoute, TimetableData, Transfer};

/// Générateur xorshift64*, déterministe et sans dépendance.
pub struct Rng(u64);

impl Rng {
    pub fn new(seed: u64) -> Self {
        Rng(seed.wrapping_mul(0x9E37_79B9_7F4A_7C15) | 1)
    }
    pub fn next_u64(&mut self) -> u64 {
        self.0 ^= self.0 >> 12;
        self.0 ^= self.0 << 25;
        self.0 ^= self.0 >> 27;
        self.0.wrapping_mul(0x2545_F491_4F6C_DD1D)
    }
    /// Entier dans `lo..hi`.
    pub fn range(&mut self, lo: u32, hi: u32) -> u32 {
        lo + (self.next_u64() % (hi - lo) as u64) as u32
    }
}

pub struct Params {
    pub stops: u32,
    pub routes: u32,
    pub stops_per_route: (u32, u32),
    pub trips_per_route: (u32, u32),
    pub transfers_per_stop: u32,
    pub days: u32,
}

/// Masque des `days` premiers jours (32 jours : tous les bits).
pub fn all_days(days: u32) -> u32 {
    if days >= 32 {
        u32::MAX
    } else {
        (1u32 << days) - 1
    }
}

/// Paramètres sensés : sinon le générateur produirait un paquet invalide.
pub fn check(p: &Params) -> Result<(), &'static str> {
    if p.days == 0 || p.days > crate::format::MAX_DAYS {
        return Err("days doit être dans 1..=32");
    }
    if p.routes > 0 && p.stops < 2 {
        return Err("il faut au moins 2 arrêts");
    }
    if p.stops_per_route.0 < 2 || p.stops_per_route.0 > p.stops_per_route.1 {
        return Err("stops_per_route : 2 <= min <= max");
    }
    if p.trips_per_route.0 > p.trips_per_route.1 {
        return Err("trips_per_route : min <= max");
    }
    // Pire cas : départ 1 500 min, 30 min d'intervalle, 6 min par arrêt.
    let worst = 1500u64 + p.trips_per_route.1 as u64 * 30 + p.stops_per_route.1 as u64 * 7;
    if worst > u16::MAX as u64 {
        return Err("horaires au-delà de u16");
    }
    Ok(())
}

/// Réseau aléatoire valide : courses sans dépassement, horaires croissants.
/// Quelques routes circulent la nuit (départs après 24 h), certaines positions
/// interdisent la montée ou la descente, et les correspondances sont dirigées.
pub fn network(p: &Params, seed: u64) -> TimetableData {
    check(p).expect("paramètres du réseau synthétique");
    let mut rng = Rng::new(seed);
    let n = p.stops as usize;
    let mut d = TimetableData {
        start_day: 0,
        num_days: p.days,
        ..Default::default()
    };
    d.stop_station = (0..p.stops).collect();
    d.calendars = vec![
        all_days(p.days),
        0x5555_5555 & all_days(p.days),
        0b1,
        1 << (p.days - 1),
    ];
    d.line_mode = (0..p.routes)
        .map(|i| Mode::ALL[(i % 7) as usize] as u32)
        .collect();
    d.route_stops_idx.push(0);
    d.route_trips_idx.push(0);
    d.route_times_idx.push(0);
    let mut by_stop: Vec<Vec<StopRoute>> = vec![Vec::new(); n];
    for r in 0..p.routes {
        let len = rng
            .range(p.stops_per_route.0, p.stops_per_route.1 + 1)
            .min(p.stops);
        let mut stops: Vec<u32> = Vec::with_capacity(len as usize);
        while stops.len() < len as usize {
            let s = rng.range(0, p.stops);
            if !stops.contains(&s) {
                stops.push(s);
            }
        }
        let hops: Vec<u16> = (1..len).map(|_| rng.range(1, 6) as u16).collect();
        let dwell: Vec<u16> = (0..len).map(|_| rng.range(0, 2) as u16).collect();
        let n_trips = rng.range(p.trips_per_route.0, p.trips_per_route.1 + 1);
        // Une route sur huit circule la nuit, à cheval sur minuit.
        let night = rng.range(0, 8) == 0;
        let mut start = if night {
            rng.range(1300, 1500)
        } else {
            rng.range(300, 600)
        } as u16;
        let headway = rng.range(3, 30) as u16;
        if night && start >= 1440 + 5 {
            // Course rapide du petit matin, qu'une course de la veille partie
            // plus tôt (dans le repère du jour) peut dépasser : cas R02.
            let mut t = start - 1440 + rng.range(0, 5) as u16;
            for i in 0..len as usize {
                if i > 0 {
                    t += 1;
                }
                d.arrivals.push(t);
                d.departures.push(t);
            }
            d.trip_calendar.push(rng.range(0, 4));
        }
        for _ in 0..n_trips {
            let mut t = start;
            for i in 0..len as usize {
                if i > 0 {
                    t += hops[i - 1];
                }
                d.arrivals.push(t);
                t += dwell[i];
                d.departures.push(t);
            }
            d.trip_calendar.push(rng.range(0, 4));
            start += headway;
        }
        // Restrictions : une position sur dix interdit la montée ou la descente.
        for _ in 0..len {
            d.route_stop_flags.push(match rng.range(0, 20) {
                0 => crate::format::NO_PICKUP,
                1 => crate::format::NO_DROP_OFF,
                _ => 0,
            });
        }
        for (pos, &s) in stops.iter().enumerate() {
            by_stop[s as usize].push(StopRoute {
                route: r,
                pos: pos as u32,
            });
        }
        d.route_line.push(r);
        d.route_stops.extend(&stops);
        d.route_stops_idx.push(d.route_stops.len() as u32);
        d.route_trips_idx.push(d.trip_calendar.len() as u32);
        d.route_times_idx.push(d.arrivals.len() as u32);
    }
    d.stop_routes_idx.push(0);
    for v in by_stop {
        d.stop_routes.extend(v);
        d.stop_routes_idx.push(d.stop_routes.len() as u32);
    }
    d.transfers_idx.push(0);
    for s in 0..p.stops {
        let mut v: Vec<Transfer> = Vec::new();
        for _ in 0..p.transfers_per_stop {
            let to = rng.range(0, p.stops);
            if to != s && !v.iter().any(|t| t.to == to) {
                v.push(Transfer {
                    to,
                    minutes: rng.range(1, 8),
                });
            }
        }
        v.sort_by_key(|t| t.to);
        d.transfers.extend(v);
        d.transfers_idx.push(d.transfers.len() as u32);
    }
    d
}
