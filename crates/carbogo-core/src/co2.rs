//! CO₂ économisé par rapport à la voiture (méthode de la spec, facteurs ADEME).
//!
//! Les facteurs, en grammes de CO₂e par voyageur et par km, viennent de la
//! table `co2_factors` du paquet réseau ; un paquet plus ancien qui ne l'a
//! pas prend les valeurs par défaut ci-dessous.

use carbogo_raptor::format::Mode;

/// Détour routier moyen appliqué à la distance à vol d'oiseau pour la voiture.
pub const CAR_DETOUR: f64 = 1.3;

#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Co2Factors {
    /// Voiture thermique, la référence.
    pub car: f64,
    pub metro: f64,
    /// RER, Transilien et TER.
    pub rail: f64,
    /// Tramway, tram-train et câble.
    pub tram: f64,
    pub bus: f64,
    /// Vélo personnel et Vélib mécanique (fabrication seule).
    pub bike: f64,
    /// Vélib électrique.
    pub ebike: f64,
    /// Unité ludique « heure de pets de vache », en g de CO₂e : 320 à 330 g de
    /// CH₄ par jour pour une vache laitière au pâturage, 5 à 10 % par les pets
    /// (Teagasc), PRG100 27,0 (GIEC AR6) ; milieu de fourchette 0,66 kg/j ÷ 24.
    pub cow_hour: f64,
}

impl Default for Co2Factors {
    /// ADEME, Base Empreinte, via Impact CO₂ (valeurs relevées le 14/12/2026).
    fn default() -> Self {
        Co2Factors {
            car: 142.0,
            metro: 4.44,
            rail: 9.78,
            tram: 4.28,
            bus: 122.0,
            bike: 0.17,
            ebike: 11.0,
            cow_hour: 27.0,
        }
    }
}

impl Co2Factors {
    /// Applique les lignes `(clé, g/km)` de la table `co2_factors` ; une clé
    /// inconnue est ignorée.
    pub fn with(mut self, rows: &[(String, f64)]) -> Self {
        for (k, v) in rows {
            let slot = match k.as_str() {
                "car" => &mut self.car,
                "metro" => &mut self.metro,
                "rail" => &mut self.rail,
                "tram" => &mut self.tram,
                "bus" => &mut self.bus,
                "bike" => &mut self.bike,
                "ebike" => &mut self.ebike,
                "cow_hour" => &mut self.cow_hour,
                _ => continue,
            };
            if v.is_finite() && *v >= 0.0 {
                *slot = *v;
            }
        }
        self
    }

    pub fn for_mode(&self, mode: Mode) -> f64 {
        match mode {
            Mode::Metro => self.metro,
            Mode::Rer | Mode::Transilien | Mode::Ter => self.rail,
            Mode::Tram | Mode::Cable => self.tram,
            Mode::Bus => self.bus,
        }
    }

    /// Émissions de la voiture pour une distance à vol d'oiseau (grammes).
    pub fn car_g(&self, crow_m: f64) -> f64 {
        crow_m / 1000.0 * CAR_DETOUR * self.car
    }
}

/// Grammes économisés, arrondis à 10 g ; 0 si le trajet n'économise rien.
pub fn saved_g(car_g: f64, trip_g: f64) -> u32 {
    let s = car_g - trip_g;
    if s <= 0.0 {
        0
    } else {
        ((s / 10.0).round() * 10.0) as u32
    }
}

/// Longueur d'un tracé (lat, lon) en mètres.
pub fn path_m(path: &[(f64, f64)]) -> f64 {
    path.windows(2).map(|w| crate::distance_m(w[0], w[1])).sum()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn exemple_de_la_spec() {
        // 10 km à vol d'oiseau en RER : 1,85 kg en voiture contre ~0,13 kg en RER.
        let f = Co2Factors::default();
        let car = f.car_g(10_000.0);
        assert!((car - 1846.0).abs() < 1.0);
        let rer = 13.0 * f.for_mode(Mode::Rer);
        assert_eq!(saved_g(car, rer), 1720);
        assert_eq!(saved_g(100.0, 200.0), 0);
    }

    #[test]
    fn facteurs_du_paquet() {
        let f = Co2Factors::default().with(&[("bus".into(), 95.0), ("inconnu".into(), 1.0)]);
        assert_eq!(f.bus, 95.0);
        assert_eq!(f.for_mode(Mode::Bus), 95.0);
        assert_eq!(f.for_mode(Mode::Cable), f.tram);
    }
}
