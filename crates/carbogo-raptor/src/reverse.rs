//! Recherche inversée : à partir d'une heure d'arrivée voulue, heure limite à
//! laquelle il faut être à chaque arrêt, et départ le plus tardif possible.
//!
//! Même calcul par tours que [`crate::raptor`], en remontant le temps : le tour
//! `k` ajoute un véhicule avant ceux déjà pris, chaque route est parcourue de sa
//! fin vers son début, et on y prend la dernière course qui arrive à temps au
//! lieu de la première qui part. Une seule passe donne ainsi l'heure de départ.
//!
//! Les heures limites servent ensuite à la recherche normale : un arrêt atteint
//! après son heure limite ne mène à rien, il n'est pas exploré.

use crate::format::{MAX_DAYS, Timetable, Transfer};
use crate::raptor::{Avoid, BitSet, MAX_TRANSFERS, OFFSETS, Query, SAME_STOP_CHANGE, at_pace};

/// Aucune heure ne convient à cet arrêt.
const NEVER: i32 = -1;

/// Heures limites à chaque arrêt pour arriver à temps. Valables pour toute
/// recherche à la même allure, qui évite au moins autant, vers les mêmes arrivées (ou une partie),
/// et qui part au plus tôt `keep` minutes avant le départ trouvé.
#[derive(Debug, Clone)]
pub struct Limits {
    /// Heure limite pour monter à l'arrêt (ou finir le trajet à pied).
    board: Vec<i32>,
    /// Heure limite pour y descendre d'un véhicule : changer sur place ou à pied
    /// est encore possible.
    alight: Vec<i32>,
}

impl Limits {
    /// Arriver ici à pied à l'heure `t` permet-il encore d'arriver à temps ?
    #[inline]
    pub(crate) fn walk_ok(&self, s: usize, t: u32) -> bool {
        i64::from(t) <= i64::from(self.board[s])
    }

    /// Partir d'ici à l'heure `t`, au début du trajet, permet-il d'arriver à temps ?
    #[inline]
    pub(crate) fn origin_ok(&self, s: usize, t: u32) -> bool {
        self.walk_ok(s, t) || self.alight_ok(s, t)
    }

    /// Descendre ici d'un véhicule à l'heure `t` permet-il encore d'arriver à temps ?
    #[inline]
    pub(crate) fn alight_ok(&self, s: usize, t: u32) -> bool {
        i64::from(t) <= i64::from(self.alight[s])
    }
}

/// Correspondances à pied rangées par arrêt d'arrivée (le paquet horaires les
/// range par arrêt de départ).
#[derive(Debug, Clone)]
pub struct ReverseTransfers {
    idx: Vec<u32>,
    /// `to` désigne ici l'arrêt d'où l'on vient.
    from: Vec<Transfer>,
}

impl ReverseTransfers {
    pub fn new(tt: &Timetable) -> Self {
        let n = tt.n_stops();
        let mut idx = vec![0u32; n + 1];
        for t in tt.transfers {
            idx[t.to as usize + 1] += 1;
        }
        for s in 0..n {
            idx[s + 1] += idx[s];
        }
        let mut next = idx.clone();
        let mut from = vec![Transfer { to: 0, minutes: 0 }; tt.transfers.len()];
        for s in 0..n {
            for t in tt.transfers_from(s) {
                let i = &mut next[t.to as usize];
                from[*i as usize] = Transfer {
                    to: s as u32,
                    minutes: t.minutes,
                };
                *i += 1;
            }
        }
        ReverseTransfers { idx, from }
    }

    fn to_stop(&self, s: usize) -> &[Transfer] {
        &self.from[self.idx[s] as usize..self.idx[s + 1] as usize]
    }
}

/// Départ le plus tardif, pas avant `q.depart`, qui arrive au plus tard à
/// `deadline`, et heures limites à chaque arrêt. `None` si aucun trajet n'arrive
/// à temps.
///
/// Seul écart avec la recherche normale : la limite des courses du lendemain
/// ([`crate::raptor::NEXT_DAY_HORIZON`]) dépend de l'heure de départ, encore
/// inconnue ici, et n'est pas appliquée. Le départ rendu n'est donc jamais trop
/// tôt ; la recherche normale à cette heure le confirme.
pub fn latest_departure(
    tt: &Timetable,
    transfers: &ReverseTransfers,
    q: &Query,
    avoid: &Avoid,
    deadline: u32,
    keep: u32,
) -> Option<(u32, Limits)> {
    let n = tt.n_stops();
    let earliest = q.depart as i32;
    let minutes = |m: u32| i32::try_from(m).unwrap_or(i32::MAX);
    let mut limits = Limits {
        board: vec![NEVER; n],
        alight: vec![NEVER; n],
    };
    // `alight` telle qu'au début du tour : un tour n'ajoute qu'un véhicule.
    let mut previous = vec![NEVER; n];
    // Arrêts dont `board`, puis `alight`, vient de s'améliorer.
    let mut boarded = BitSet::new(n);
    let mut improved = BitSet::new(n);
    let mut route_to = vec![u32::MAX; tt.n_routes()];
    let mut routes: Vec<u32> = Vec::new();
    let mut best = NEVER;

    for &(s, w) in &q.targets {
        let t = minutes(deadline).saturating_sub(minutes(w));
        let s = s as usize;
        if !avoid.stop_avoided(s) && t >= earliest && t > limits.board[s] {
            limits.board[s] = t;
            boarded.set(s);
        }
    }

    for round in 0..=(q.max_transfers as usize).min(MAX_TRANSFERS) + 1 {
        if round > 0 {
            routes.clear();
            for s in improved.ones() {
                previous[s] = limits.alight[s];
                for sr in tt.routes_at(s) {
                    let r = sr.route as usize;
                    if avoid.route_avoided(r) {
                        continue;
                    }
                    if route_to[r] == u32::MAX {
                        routes.push(sr.route);
                        route_to[r] = sr.pos;
                    } else {
                        route_to[r] = route_to[r].max(sr.pos);
                    }
                }
            }
            improved.clear_all();
            if routes.is_empty() {
                break;
            }
            let floor = earliest.max(best.saturating_sub(minutes(keep)));
            for &r in &routes {
                let r = r as usize;
                let last = std::mem::replace(&mut route_to[r], u32::MAX) as usize;
                // Course courante de chaque jour de service (veille, jour même, lendemain).
                let mut current: [Option<usize>; 3] = [None; 3];
                let closed = avoid.closed_on(r);
                for (p, &s) in tt.route_stops(r)[..=last].iter().enumerate().rev() {
                    let s = s as usize;
                    if avoid.stop_avoided(s) {
                        current = [None; 3];
                        continue;
                    }
                    if closed.cut_after(p) {
                        current = [None; 3];
                    }
                    if closed.skipped(p) {
                        continue;
                    }
                    if tt.can_board(r, p) {
                        for (i, trip) in current.iter().enumerate() {
                            let Some(trip) = *trip else { continue };
                            let dep = i32::from(tt.departures[tt.time_index(r, trip, p)])
                                + i32::from(OFFSETS[i]) * 1440;
                            if dep >= floor && dep > limits.board[s] {
                                limits.board[s] = dep;
                                boarded.set(s);
                            }
                        }
                    }
                    let by = previous[s];
                    if by >= floor && tt.can_alight(r, p) {
                        for (i, trip) in current.iter_mut().enumerate() {
                            if let Some(k) =
                                last_trip(tt, r, p, by, q.day, OFFSETS[i], *trip, floor, avoid)
                            {
                                *trip = Some(k);
                            }
                        }
                    }
                }
            }
        }
        // Au tour 0, `board` est l'arrivée à destination ; ensuite, un véhicule à prendre.
        let change = if round == 0 {
            0
        } else {
            minutes(SAME_STOP_CHANGE)
        };
        for s in boarded.ones() {
            let t = limits.board[s];
            if t - change > limits.alight[s] {
                limits.alight[s] = t - change;
                improved.set(s);
            }
            for tr in transfers.to_stop(s) {
                let from = tr.to as usize;
                let t = t.saturating_sub(minutes(at_pace(tr.minutes, q.walk_pct)));
                if t >= earliest && t > limits.alight[from] && !avoid.stop_avoided(from) {
                    limits.alight[from] = t;
                    improved.set(from);
                }
            }
        }
        boarded.clear_all();
        for &(s, w) in &q.origins {
            let s = s as usize;
            let t = limits.board[s]
                .max(limits.alight[s])
                .saturating_sub(minutes(w));
            if t >= earliest && !avoid.stop_avoided(s) {
                best = best.max(t);
            }
        }
    }
    (best != NEVER).then_some((best as u32, limits))
}

/// Dernière course du jour de service `day + offset` arrivée à la position `p` de
/// la route `r` au plus tard à `by`, si elle est plus tardive que `current` et
/// n'arrive pas avant `floor`.
#[allow(clippy::too_many_arguments)]
fn last_trip(
    tt: &Timetable,
    r: usize,
    p: usize,
    by: i32,
    day: u32,
    offset: i8,
    current: Option<usize>,
    floor: i32,
    avoid: &Avoid,
) -> Option<usize> {
    let d = day.checked_add_signed(offset.into())?;
    if d >= tt.header.num_days.min(MAX_DAYS) {
        return None;
    }
    let shift = i32::from(offset) * 1440;
    let arrival = |k: usize| i32::from(tt.arrivals[tt.time_index(r, k, p)]) + shift;
    // Les arrivées à la position p sont croissantes avec k (vérifié à l'ouverture).
    let first = current.map_or(0, |k| k + 1);
    let (mut lo, mut hi) = (first, tt.route_n_trips(r));
    while lo < hi {
        let mid = (lo + hi) / 2;
        if arrival(mid) <= by {
            lo = mid + 1;
        } else {
            hi = mid;
        }
    }
    (first..lo)
        .rev()
        .take_while(|&k| arrival(k) >= floor)
        .find(|&k| avoid.trip_runs(tt, r, k, d))
}
