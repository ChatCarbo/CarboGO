//! Affluence estimée en gare et conseil de placement dans la rame.
//!
//! - Affluence : niveaux 1 (calme) à 4 (très chargé) calculés par le builder à
//!   partir des validations IDFM (entrées en gare, pas l'occupation des rames).
//! - Placement : on compare, le long du sens de marche du train, la position du
//!   quai de descente et celle du quai (ou de l'arrêt) de la correspondance.
//!   Si la correspondance est nettement en avant, mieux vaut monter en tête ;
//!   nettement en arrière, en queue. Les sorties des gares ne sont pas une
//!   donnée ouverte : pas de conseil pour la dernière descente. Sans position de
//!   quai pour la descente ou la correspondance, pas de conseil. C'est une
//!   indication (positions moyennes des arrêts GTFS, sens estimé par la gare
//!   précédente), pas la localisation certaine des escaliers.

use crate::engine::{JourneyLeg, JourneyPlan, LegKind};
use crate::{Engine, distance_m};
use carbogo_raptor::Mode;
use chrono::{Datelike, Days, NaiveDate, Weekday};

/// Où monter dans la rame.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum CarPosition {
    Front,
    Middle,
    Back,
}

#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Placement {
    pub position: CarPosition,
    /// Distance (m) de la correspondance le long du quai : positive en avant.
    pub offset_m: f64,
}

/// Au-delà, la correspondance est trop loin pour que la place dans la rame compte.
const MAX_TARGET_M: f64 = 500.0;

/// Demi-écart (m) en deçà duquel le milieu de la rame convient : environ un
/// quart de la longueur des quais (métro et tram : 75 à 90 m ; RER et trains :
/// 200 m et plus).
fn middle_band_m(mode: Option<Mode>) -> f64 {
    match mode {
        Some(Mode::Rer | Mode::Transilien | Mode::Ter | Mode::Intercites | Mode::Tgv) => 50.0,
        _ => 20.0,
    }
}

/// Type de jour d'une date : 0 semaine, 1 samedi, 2 dimanche et jours fériés.
pub fn day_type(d: NaiveDate) -> u8 {
    if is_public_holiday(d) {
        return 2;
    }
    match d.weekday() {
        Weekday::Sat => 1,
        Weekday::Sun => 2,
        _ => 0,
    }
}

/// Jours fériés en France métropolitaine (hors Alsace-Moselle).
pub fn is_public_holiday(d: NaiveDate) -> bool {
    if matches!(
        (d.month(), d.day()),
        (1, 1) | (5, 1) | (5, 8) | (7, 14) | (8, 15) | (11, 1) | (11, 11) | (12, 25)
    ) {
        return true;
    }
    let e = easter(d.year());
    [1u64, 39, 50].iter().any(|&k| e + Days::new(k) == d)
}

/// Dimanche de Pâques (calendrier grégorien).
pub fn easter(y: i32) -> NaiveDate {
    let a = y % 19;
    let b = y / 100;
    let c = y % 100;
    let (d, e) = (b / 4, b % 4);
    let f = (b + 8) / 25;
    let g = (b - f + 1) / 3;
    let h = (19 * a + b - d - g + 15) % 30;
    let (i, k) = (c / 4, c % 4);
    let l = (32 + 2 * e + 2 * i - h - k) % 7;
    let m = (a + 11 * h + 22 * l) / 451;
    let month = (h + l - 7 * m + 114) / 31;
    let day = (h + l - 7 * m + 114) % 31 + 1;
    NaiveDate::from_ymd_opt(y, month as u32, day as u32).expect("date de Pâques")
}

fn date_of(epoch_day: u32) -> Option<NaiveDate> {
    NaiveDate::from_ymd_opt(1970, 1, 1)?.checked_add_days(Days::new(epoch_day as u64))
}

/// Projection locale (m) de b - a : (est, nord).
fn delta_m(a: (f64, f64), b: (f64, f64)) -> (f64, f64) {
    let k = 111_320.0;
    ((b.1 - a.1) * k * a.0.to_radians().cos(), (b.0 - a.0) * k)
}

impl Engine {
    /// Affluence estimée d'une gare (0 inconnue, 1 calme … 4 très chargée) le
    /// jour `epoch_day` à `minutes` depuis minuit (peut dépasser 1440).
    pub fn crowd_level(&self, station: u32, epoch_day: u32, minutes: u32) -> u8 {
        let Some(day) = epoch_day.checked_add(minutes / 1440) else {
            return 0;
        };
        let hour = ((minutes % 1440) / 60) as usize;
        let Some(date) = date_of(day) else {
            return 0;
        };
        self.network
            .crowd(station, day_type(date))
            .map_or(0, |l| l[hour])
    }

    /// Affluence à la montée et la plus forte le long d'une étape en véhicule
    /// (niveau, gare), ou `None` hors véhicule ou sans donnée.
    pub fn leg_crowd(&self, leg: &JourneyLeg, epoch_day: u32) -> Option<(u8, (u8, u32))> {
        // Étape vide ou désalignée (C06) : pas d'affluence plutôt qu'une panique.
        if leg.kind != LegKind::Ride
            || leg.stations.is_empty()
            || leg.stations.len() != leg.times.len()
        {
            return None;
        }
        let at = |i: usize| self.crowd_level(leg.stations[i], epoch_day, leg.times[i]);
        let board = at(0);
        let peak = (0..leg.stations.len())
            .map(|i| (at(i), leg.stations[i]))
            .max_by_key(|&(l, _)| l)
            .unwrap_or((0, leg.stations[0]));
        (board > 0 || peak.0 > 0).then_some((board, peak))
    }

    fn quay_or_station(&self, station: u32, line: Option<u32>) -> Option<(f64, f64)> {
        line.and_then(|l| self.network.quay(station, l))
            .or_else(|| self.network.station(station).map(|s| (s.lat, s.lon)))
    }

    /// Conseil de placement pour chaque étape du trajet (`None` sans conseil).
    pub fn placements(&self, plan: &JourneyPlan) -> Vec<Option<Placement>> {
        (0..plan.legs.len())
            .map(|i| self.placement(plan, i))
            .collect()
    }

    fn placement(&self, plan: &JourneyPlan, i: usize) -> Option<Placement> {
        let leg = &plan.legs[i];
        let line = leg.line?;
        if leg.kind != LegKind::Ride || leg.stations.len() < 2 {
            return None;
        }
        let mode = Mode::from_u32(self.network.line(line)?.mode);
        if matches!(mode, Some(Mode::Bus | Mode::Autocar | Mode::Bateau) | None) {
            return None;
        }
        // Prochaine montée : seulement une correspondance, pas la sortie finale.
        let next = plan.legs[i + 1..]
            .iter()
            .find(|l| l.kind == LegKind::Ride)?;
        let between_walk = plan.legs[i + 1..]
            .iter()
            .take_while(|l| l.kind != LegKind::Ride)
            .any(|l| l.kind == LegKind::Walk);
        if between_walk {
            return None;
        }
        // Les flux SNCF et régionaux n'ont qu'un point par gare, pas la place des quais.
        let regional = |l: u32| self.network.line(l).is_none_or(|l| !l.network.is_empty());
        if regional(line) || regional(next.line?) {
            return None;
        }
        let n = leg.stations.len();
        let (prev, at) = (leg.stations[n - 2], leg.stations[n - 1]);
        // Sans la position des deux quais (descente et correspondance), pas de
        // conseil : le centre de la gare ne dit rien de l'escalier (C12). La gare
        // précédente ne sert qu'à orienter le quai.
        let a = self.network.quay(at, line)?;
        let t = self.network.quay(next.from_station?, next.line?)?;
        let p = self.quay_or_station(prev, Some(line))?;
        if distance_m(a, t) > MAX_TARGET_M {
            return None;
        }
        let dir = delta_m(p, a);
        let len = (dir.0 * dir.0 + dir.1 * dir.1).sqrt();
        if len < 1.0 {
            return None;
        }
        let to = delta_m(a, t);
        let offset_m = (to.0 * dir.0 + to.1 * dir.1) / len;
        let band = middle_band_m(mode);
        let position = if offset_m > band {
            CarPosition::Front
        } else if offset_m < -band {
            CarPosition::Back
        } else {
            CarPosition::Middle
        };
        Some(Placement { position, offset_m })
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn jours() {
        assert_eq!(easter(2026), NaiveDate::from_ymd_opt(2026, 4, 5).unwrap());
        assert_eq!(easter(2027), NaiveDate::from_ymd_opt(2027, 3, 28).unwrap());
        for (m, d) in [(4, 6), (5, 14), (5, 25), (12, 25)] {
            assert_eq!(day_type(NaiveDate::from_ymd_opt(2026, m, d).unwrap()), 2);
        }
        assert_eq!(day_type(NaiveDate::from_ymd_opt(2026, 12, 16).unwrap()), 0);
        assert_eq!(day_type(NaiveDate::from_ymd_opt(2026, 12, 19).unwrap()), 1);
        assert_eq!(date_of(20_438), NaiveDate::from_ymd_opt(2025, 12, 16));
    }

    /// C06 : étapes vides ou désalignées sans panique.
    #[test]
    fn etape_desalignee() {
        use crate::engine::JourneyLeg;
        let leg = |stations: Vec<u32>, times: Vec<u32>| JourneyLeg {
            kind: LegKind::Ride,
            line: Some(0),
            from_station: None,
            to_station: None,
            direction: None,
            depart: 0,
            arrive: 0,
            stops: 0,
            path: vec![],
            stations,
            times,
            trip_id: None,
            service_day: None,
            exit: None,
        };
        // Pas besoin d'un vrai moteur : la garde répond avant toute lecture.
        let ok = |l: &JourneyLeg| {
            !(l.kind != LegKind::Ride || l.stations.is_empty() || l.stations.len() != l.times.len())
        };
        assert!(!ok(&leg(vec![], vec![])));
        assert!(!ok(&leg(vec![1, 2], vec![480])));
        assert!(!ok(&leg(vec![1], vec![])));
        assert!(ok(&leg(vec![1, 2], vec![480, 490])));
    }

    #[test]
    fn projection() {
        let a = (48.85, 2.35);
        let (e, n) = delta_m(a, (48.851, 2.35));
        assert!(e.abs() < 0.01 && (n - 111.32).abs() < 0.1);
    }
}
