//! Changements d'un trajet : le temps qu'il faut pour changer, et ce qui part ensuite.
//!
//! Un changement juste n'est un risque que si le véhicule raté fait attendre : un métro de
//! plus ne coûte rien, un TER de plus coûte une heure. L'app décide donc avec les deux, et
//! avec les retards annoncés, que le paquet ne connaît pas.

use crate::engine::{Engine, JourneyPlan, LegKind, NEXT_RIDES_HORIZON, PlanOptions, query_minutes};
use carbogo_raptor::{Family, Mode, SAME_STOP_CHANGE, format::MAX_DAYS, min_change};

/// Avant une étape en véhicule, quand le voyageur descend d'un autre.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Change {
    /// Minutes nécessaires entre la descente et la montée, marche comprise.
    pub needed: u32,
    /// Véhicule suivant vers la même gare, toutes lignes permises : celui qui arrive le plus
    /// tôt. `None` si rien ne part dans les [`NEXT_RIDES_HORIZON`] minutes.
    pub next: Option<NextRide>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct NextRide {
    pub depart: u32,
    pub arrive: u32,
}

impl Engine {
    /// Le changement qui précède chaque étape (`None` : marche, ou premier véhicule).
    pub fn changes(&self, plan: &JourneyPlan, opts: &PlanOptions) -> Vec<Option<Change>> {
        let mut before: Option<usize> = None;
        (0..plan.legs.len())
            .map(|i| {
                if plan.legs[i].kind != LegKind::Ride {
                    return None;
                }
                let prev = before.replace(i)?;
                Some(Change {
                    needed: self.change_needed(plan, prev, i)?,
                    next: self.ride_after(plan, i, opts),
                })
            })
            .collect()
    }

    fn change_needed(&self, plan: &JourneyPlan, prev: usize, next: usize) -> Option<u32> {
        let family = |i: usize| {
            let line = self.network.line(plan.legs[i].line?)?;
            Some(Family::of(Mode::from_u32(line.mode)))
        };
        let least = min_change(family(prev)?, family(next)?);
        let walks = &plan.legs[prev + 1..next];
        let minutes = if walks.is_empty() {
            SAME_STOP_CHANGE
        } else {
            walks.iter().map(|l| l.arrive - l.depart).sum()
        };
        Some(minutes.max(least))
    }

    fn ride_after(&self, plan: &JourneyPlan, i: usize, opts: &PlanOptions) -> Option<NextRide> {
        let leg = &plan.legs[i];
        let (from, to) = (leg.from_station?, leg.to_station?);
        let tt = self.timetable();
        let day = self.check_day(opts.epoch_day).ok()?;
        let days = tt.header.num_days.min(MAX_DAYS);
        let mut best: Option<NextRide> = None;
        for &stop in self.stops_of(from) {
            for sr in tt.routes_at(stop as usize) {
                let (r, p) = (sr.route as usize, sr.pos as usize);
                let line = tt.route_line[r];
                let allowed = !opts.avoid_lines.contains(&line)
                    && (!opts.step_free
                        || (self.network.without_steps(from, line)
                            && self.network.without_steps(to, line)))
                    && (self.network.line(line))
                        .is_some_and(|l| !opts.avoid_modes.contains(&l.mode));
                if !allowed || !tt.can_board(r, p) {
                    continue;
                }
                let stops = tt.route_stops(r);
                let Some(q) = (p + 1..stops.len())
                    .find(|&q| tt.stop_station[stops[q] as usize] == to && tt.can_alight(r, q))
                else {
                    continue;
                };
                for offset in [-1i8, 0, 1] {
                    let Some(d) = day.checked_add_signed(offset as i32).filter(|&d| d < days)
                    else {
                        continue;
                    };
                    // Départs croissants : la première course qui roule ce jour-là suffit.
                    for k in 0..tt.route_n_trips(r) {
                        let at = |v: u16| query_minutes(v as u32, offset);
                        let Some(depart) = at(tt.departures[tt.time_index(r, k, p)]) else {
                            continue;
                        };
                        if depart > leg.depart + NEXT_RIDES_HORIZON {
                            break;
                        }
                        if depart <= leg.depart || !tt.trip_runs(r, k, d) {
                            continue;
                        }
                        if let Some(arrive) = at(tt.arrivals[tt.time_index(r, k, q)])
                            && best.is_none_or(|b| (arrive, b.depart) < (b.arrive, depart))
                        {
                            best = Some(NextRide { depart, arrive });
                        }
                        break;
                    }
                }
            }
        }
        best
    }
}
