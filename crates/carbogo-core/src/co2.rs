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
    /// Voiture moyenne, par passager : la référence (Base Carbone, 26/12/2026).
    pub car: f64,
    pub metro: f64,
    /// RER, Transilien et TER.
    pub rail: f64,
    /// Tramway, tram-train et câble.
    pub tram: f64,
    pub bus: f64,
    /// TER, avec la part de lignes non électrifiées : bien plus que le RER.
    pub ter: f64,
    pub intercites: f64,
    pub tgv: f64,
    /// Autocar interurbain thermique.
    pub coach: f64,
    /// Navette fluviale (Base Carbone, facteur 28259, donnée de 2009).
    pub boat: f64,
    /// Bateau en mer : navette entre îles de Mayotte (Base Carbone, facteur 28250).
    pub ferry: f64,
    /// Vélo personnel et Vélib mécanique (fabrication seule).
    pub bike: f64,
    /// Vélib électrique.
    pub ebike: f64,
    /// Unité ludique « litre de prout de vache », en g de CO₂e : un litre de
    /// méthane pèse 0,668 g à 20 °C et 1 atm, et le PRG100 du méthane non
    /// fossile vaut 27,0 (GIEC AR6), soit 0,668 × 27 ≈ 18 g.
    pub fart_litre: f64,
}

impl Default for Co2Factors {
    /// ADEME, Base Empreinte, via Impact CO₂ (valeurs relevées le 14/12/2026).
    fn default() -> Self {
        Co2Factors {
            car: 160.0,
            metro: 4.44,
            rail: 9.78,
            tram: 4.28,
            bus: 122.0,
            ter: 27.69,
            intercites: 8.98,
            tgv: 2.93,
            coach: 37.56,
            boat: 64.3,
            ferry: 310.0,
            bike: 0.17,
            ebike: 11.0,
            fart_litre: 18.0,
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
                "ter" => &mut self.ter,
                "intercites" => &mut self.intercites,
                "tgv" => &mut self.tgv,
                "coach" => &mut self.coach,
                "boat" => &mut self.boat,
                "ferry" => &mut self.ferry,
                "bike" => &mut self.bike,
                "ebike" => &mut self.ebike,
                "fart_litre" => &mut self.fart_litre,
                _ => continue,
            };
            // Un facteur négatif ou non fini est ignoré ; le litre de prout sert de
            // diviseur dans l'app : il doit être strictement positif (C11).
            let ok = v.is_finite() && (*v > 0.0 || (*v == 0.0 && k != "fart_litre"));
            if ok {
                *slot = *v;
            }
        }
        self
    }

    pub fn for_mode(&self, mode: Mode) -> f64 {
        match mode {
            Mode::Metro => self.metro,
            Mode::Rer | Mode::Transilien => self.rail,
            Mode::Ter => self.ter,
            Mode::Intercites => self.intercites,
            Mode::Autocar => self.coach,
            Mode::Tgv => self.tgv,
            Mode::Tram | Mode::Cable => self.tram,
            Mode::Bus => self.bus,
            Mode::Bateau => self.boat,
        }
    }

    /// Émissions de la voiture pour une distance à vol d'oiseau (grammes).
    pub fn car_g(&self, crow_m: f64) -> f64 {
        crow_m / 1000.0 * CAR_DETOUR * self.car
    }
}

/// Grammes économisés : voiture arrondie à 10 g moins trajet arrondi à 10 g ;
/// 0 si le trajet n'économise rien ou si un bilan n'est pas un nombre fini.
/// Arrondir chaque bilan avant la différence (CO2-04, retour du 18/12) donne la
/// même économie à la marche, au vélo et au Vélib mécanique, dont les quelques
/// dixièmes de gramme ne font plus basculer l'arrondi. C'est l'écart avec un
/// scénario voiture, pas une émission évitée mesurée.
pub fn saved_g(car_g: f64, trip_g: f64) -> u32 {
    if !car_g.is_finite() || !trip_g.is_finite() {
        return 0;
    }
    let r = |g: f64| (g.max(0.0) / 10.0).round() * 10.0;
    let s = r(car_g) - r(trip_g);
    if s <= 0.0 {
        0
    } else {
        s.min(u32::MAX as f64) as u32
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
        // 10 km à vol d'oiseau en RER : 2,08 kg en voiture contre ~0,13 kg en RER.
        let f = Co2Factors::default();
        let car = f.car_g(10_000.0);
        assert!((car - 2080.0).abs() < 1.0);
        let rer = 13.0 * f.for_mode(Mode::Rer);
        assert_eq!(saved_g(car, rer), 1950);
        assert_eq!(saved_g(100.0, 200.0), 0);
    }

    /// CO2-04 : marche (0 g), vélo (0,6 g) et Vélib mécanique donnent la même
    /// économie, même quand la voiture tombe sur la limite d'arrondi (505 g).
    #[test]
    fn marche_et_velo_meme_economie() {
        for car in [505.0, 504.9, 495.0, 1234.5] {
            assert_eq!(saved_g(car, 0.0), saved_g(car, 0.6), "voiture {car} g");
            assert_eq!(saved_g(car, 0.0), saved_g(car, 4.9), "voiture {car} g");
        }
        // Le Vélib électrique (11 g/km) émet vraiment : 3 km, 33 g, 30 g de moins.
        assert_eq!(saved_g(505.0, 0.0) - saved_g(505.0, 33.0), 30);
    }

    #[test]
    fn facteurs_du_paquet() {
        let f = Co2Factors::default().with(&[("bus".into(), 95.0), ("inconnu".into(), 1.0)]);
        assert_eq!(f.bus, 95.0);
        assert_eq!(f.for_mode(Mode::Bus), 95.0);
        assert_eq!(f.for_mode(Mode::Cable), f.tram);
    }

    /// C11 : facteurs invalides ignorés, litre de prout strictement positif.
    #[test]
    fn facteurs_invalides() {
        let d = Co2Factors::default();
        let f = d.with(&[
            ("fart_litre".into(), 0.0),
            ("car".into(), f64::NAN),
            ("bus".into(), -3.0),
            ("bike".into(), 0.0),
        ]);
        assert_eq!(
            (f.fart_litre, f.car, f.bus, f.bike),
            (d.fart_litre, d.car, d.bus, 0.0)
        );
        assert_eq!(saved_g(f64::NAN, 1.0), 0);
        assert_eq!(saved_g(f64::INFINITY, 1.0), 0);
    }
}
