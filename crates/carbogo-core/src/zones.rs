//! Contours simplifiés des départements, et région d'un point.
//!
//! `departements.json` vient d'Admin Express (IGN, édition 2018, Licence Ouverte) par
//! france-geojson, simplifié à environ 400 m : bien assez pour décider si un train
//! dessert une région. Il contient les 96 départements de métropole et les cinq
//! d'outre-mer.

use serde::Deserialize;
use std::collections::BTreeMap;
use std::sync::LazyLock;

#[derive(Debug, Deserialize)]
pub struct Department {
    pub nom: String,
    /// Anneaux extérieurs, en (lat, lon).
    contours: Vec<Vec<(f64, f64)>>,
}

static DEPARTMENTS: LazyLock<BTreeMap<String, Department>> = LazyLock::new(|| {
    serde_json::from_str(include_str!("../../carbogo-builder/src/departements.json"))
        .expect("departements.json")
});

pub fn departments() -> &'static BTreeMap<String, Department> {
    &DEPARTMENTS
}

impl Department {
    pub fn contains(&self, lat: f64, lon: f64) -> bool {
        self.contours.iter().any(|r| in_ring(r, lat, lon))
    }
}

const ILE_DE_FRANCE: [&str; 8] = ["75", "77", "78", "91", "92", "93", "94", "95"];

/// Le point est-il en Île-de-France ?
pub fn in_ile_de_france(lat: f64, lon: f64) -> bool {
    ILE_DE_FRANCE
        .iter()
        .any(|d| DEPARTMENTS[*d].contains(lat, lon))
}

/// Région de métropole d'un point (« Centre-Val de Loire ») ; vide en mer, à l'étranger,
/// en Corse et outre-mer, où aucun train régional n'est à classer.
pub fn region_at(lat: f64, lon: f64) -> &'static str {
    DEPARTMENTS
        .iter()
        .find(|(_, d)| d.contains(lat, lon))
        .map_or("", |(code, _)| region_of(code))
}

fn region_of(department: &str) -> &'static str {
    match department {
        d if ILE_DE_FRANCE.contains(&d) => "Île-de-France",
        "18" | "28" | "36" | "37" | "41" | "45" => "Centre-Val de Loire",
        "14" | "27" | "50" | "61" | "76" => "Normandie",
        "02" | "59" | "60" | "62" | "80" => "Hauts-de-France",
        "08" | "10" | "51" | "52" | "54" | "55" | "57" | "67" | "68" | "88" => "Grand Est",
        "21" | "25" | "39" | "58" | "70" | "71" | "89" | "90" => "Bourgogne-Franche-Comté",
        "01" | "03" | "07" | "15" | "26" | "38" | "42" | "43" | "63" | "69" | "73" | "74" => {
            "Auvergne-Rhône-Alpes"
        }
        "04" | "05" | "06" | "13" | "83" | "84" => "Provence-Alpes-Côte d'Azur",
        "09" | "11" | "12" | "30" | "31" | "32" | "34" | "46" | "48" | "65" | "66" | "81"
        | "82" => "Occitanie",
        "16" | "17" | "19" | "23" | "24" | "33" | "40" | "47" | "64" | "79" | "86" | "87" => {
            "Nouvelle-Aquitaine"
        }
        "44" | "49" | "53" | "72" | "85" => "Pays de la Loire",
        "22" | "29" | "35" | "56" => "Bretagne",
        _ => "",
    }
}

/// Règle pair-impair : combien de côtés croise la demi-droite partant vers l'est ?
fn in_ring(ring: &[(f64, f64)], lat: f64, lon: f64) -> bool {
    let mut inside = false;
    let mut b = ring[ring.len() - 1];
    for &a in ring {
        if (a.0 > lat) != (b.0 > lat) && lon < (b.1 - a.1) * (lat - a.0) / (b.0 - a.0) + a.1 {
            inside = !inside;
        }
        b = a;
    }
    inside
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn villes() {
        for (code, lat, lon, region) in [
            ("28", 48.4477, 1.4811, "Centre-Val de Loire"), // Chartres
            ("75", 48.8412, 2.3206, "Île-de-France"),       // Montparnasse
            ("45", 47.9078, 1.9044, "Centre-Val de Loire"), // Orléans
            ("89", 48.1953, 3.2690, "Bourgogne-Franche-Comté"), // Sens
            ("60", 49.4263, 2.0881, "Hauts-de-France"),     // Beauvais
            ("67", 48.5850, 7.7345, "Grand Est"),           // Strasbourg
            ("69", 45.7606, 4.8594, "Auvergne-Rhône-Alpes"), // Lyon
            ("44", 47.2173, -1.5420, "Pays de la Loire"),   // Nantes
            ("2A", 41.9192, 8.7386, ""),                    // Ajaccio
        ] {
            let found: Vec<&String> = departments()
                .iter()
                .filter(|(_, d)| d.contains(lat, lon))
                .map(|(c, _)| c)
                .collect();
            assert_eq!(found, [code]);
            assert_eq!(region_at(lat, lon), region);
        }
        assert!(in_ile_de_france(48.6430, 1.8280)); // Rambouillet
        assert!(!in_ile_de_france(48.4477, 1.4811));
        // Kehl et Genève sont hors de France.
        for (lat, lon) in [(48.5767, 7.8150), (46.2044, 6.1432)] {
            assert!(!departments().values().any(|d| d.contains(lat, lon)));
            assert_eq!(region_at(lat, lon), "");
        }
    }

    #[test]
    fn toute_la_metropole_a_une_region() {
        for code in departments().keys() {
            let elsewhere = code.starts_with("97")
                || code.starts_with('2') && code.len() == 2 && code.ends_with(['A', 'B']);
            assert_eq!(region_of(code).is_empty(), elsewhere, "{code}");
        }
    }

    /// Gares de part et d'autre de la limite de l'Île-de-France : le forfait Navigo s'y arrête.
    #[test]
    fn limite_de_l_ile_de_france() {
        for (name, lat, lon, inside) in [
            ("Montargis", 48.0069, 2.7433, false),
            ("Dreux", 48.7331, 1.3697, false),
            ("Orry-la-Ville", 49.1384, 2.4915, false),
            ("Vernon", 49.0917, 1.4777, false),
            ("Creil", 49.2642, 2.4694, false),
            ("Rambouillet", 48.6432, 1.8322, true),
            ("Houdan", 48.7893, 1.5985, true),
            ("Montereau", 48.3791, 2.9426, true),
        ] {
            assert_eq!(region_at(lat, lon) == "Île-de-France", inside, "{name}");
        }
    }
}
