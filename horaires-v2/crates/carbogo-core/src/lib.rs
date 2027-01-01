//! Cœur de CarboGo, indépendant de l'interface : réseau (SQLite), recherche
//! de gares, gares à proximité et calcul d'itinéraire hors ligne.
//!
//! L'app Android l'utilise à travers `carbogo-ffi` (UniFFI).

mod change;
pub mod cities;
pub mod co2;
pub mod crowd;
mod engine;
pub mod merge;
mod network;
pub mod shape;
mod stops;
pub mod zones;

pub use change::{Change, NextRide};
pub use co2::Co2Factors;
pub use crowd::{CarPosition, Placement};
pub use engine::{
    CancelledTrip, Departure, Engine, JourneyLeg, JourneyPlan, LegKind, Place, PlanCo2,
    PlanOptions, Section, TripStop, query_minutes, valid_point,
};
pub use network::{Exit, Line, Network, Station, area_number};
pub use stops::{RegionStop, StopIndex, names_stop};

#[derive(Debug, thiserror::Error)]
pub enum Error {
    #[error("base réseau : {0}")]
    Sqlite(#[from] rusqlite::Error),
    #[error("fichier : {0}")]
    Io(#[from] std::io::Error),
    #[error("paquet horaires : {0}")]
    Format(#[from] carbogo_raptor::format::FormatError),
    #[error("{0}")]
    Invalid(String),
}

pub type Result<T> = std::result::Result<T, Error>;

/// Distance à vol d'oiseau en mètres.
pub fn distance_m(a: (f64, f64), b: (f64, f64)) -> f64 {
    let r = 6_371_000.0;
    let (la1, la2) = (a.0.to_radians(), b.0.to_radians());
    let dla = la2 - la1;
    let dlo = (b.1 - a.1).to_radians();
    let h = (dla / 2.0).sin().powi(2) + la1.cos() * la2.cos() * (dlo / 2.0).sin().powi(2);
    // Borne : les arrondis peuvent pousser h hors de [0, 1] pour deux points antipodaux.
    2.0 * r * h.clamp(0.0, 1.0).sqrt().asin()
}

/// Minutes de marche estimées : distance × 1,3 à `speed_m_per_min` (75 m/min =
/// 4,5 km/h). Une distance nulle compte une minute (traverser la gare). Une
/// vitesse ou une distance invalide (non finie, vitesse nulle ou négative) donne
/// `u32::MAX` : jamais atteignable, plutôt qu'une durée fausse ; les entrées de
/// l'app sont refusées avant (`PlanOptions::validate`).
pub fn walk_minutes(dist_m: f64, speed_m_per_min: f64) -> u32 {
    if !(dist_m.is_finite()
        && dist_m >= 0.0
        && speed_m_per_min.is_finite()
        && speed_m_per_min > 0.0)
    {
        return u32::MAX;
    }
    let m = (dist_m * 1.3 / speed_m_per_min).ceil();
    if m >= u32::MAX as f64 {
        u32::MAX
    } else {
        (m as u32).max(1)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// C09 : vitesses et distances invalides, distance nulle, points extrêmes.
    #[test]
    fn marche_et_distances() {
        assert_eq!(walk_minutes(750.0, 75.0), 13);
        assert_eq!(walk_minutes(0.0, 75.0), 1);
        for (d, v) in [
            (100.0, 0.0),
            (100.0, -1.0),
            (100.0, f64::NAN),
            (f64::INFINITY, 75.0),
            (-5.0, 75.0),
        ] {
            assert_eq!(walk_minutes(d, v), u32::MAX, "{d} {v}");
        }
        assert_eq!(distance_m((48.8, 2.3), (48.8, 2.3)), 0.0);
        let antipode = distance_m((0.0, 0.0), (0.0, 180.0));
        assert!((antipode - std::f64::consts::PI * 6_371_000.0).abs() < 1.0);
        assert!(distance_m((90.0, 0.0), (-90.0, 0.0)).is_finite());
    }
}
