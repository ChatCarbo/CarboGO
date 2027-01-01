//! Cœur de calcul d'itinéraires de CarboGo : format du paquet horaires et
//! algorithme RAPTOR avec évitements. Cette crate ne fait aucune entrée/sortie.

pub mod format;
pub mod raptor;
pub mod reverse;
#[doc(hidden)]
pub mod synth;

pub use format::{Mode, Timetable, TimetableData};
pub use raptor::{
    Avoid, Bound, Family, Journey, Leg, NORMAL_WALK, Query, Raptor, SAME_STOP_CHANGE, Section,
    crosses, min_change, shorten_waits,
};
pub use reverse::{Limits, ReverseTransfers, latest_departure};
