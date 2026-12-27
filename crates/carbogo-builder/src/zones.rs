//! Périmètre géographique d'un paquet : contours simplifiés des départements.
//!
//! `departements.json` vient d'Admin Express (IGN, édition 2018, Licence Ouverte) par
//! france-geojson, simplifié à environ 400 m : bien assez pour décider si un train
//! dessert une région. Il contient les 96 départements de métropole et les cinq
//! d'outre-mer.

use crate::classify::sncf_product;
use crate::gtfs::Gtfs;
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
    serde_json::from_str(include_str!("departements.json")).expect("departements.json")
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

/// Marge autour des contours simplifiés, en degrés (environ 1 km) : un port est au bord.
const COAST: f64 = 0.01;

/// Retire d'un flux de plusieurs pays les arrêts hors de France, et les courses qui n'y ont
/// plus deux arrêts. Le tracé d'une course raccourcie l'est aussi. `coast` : des ports, à prendre
/// avec une marge ; ailleurs, elle ferait entrer Kehl ou l'aéroport de Genève.
pub fn keep_france(g: &mut Gtfs, coast: bool) {
    let margin: &[f64] = if coast { &[-COAST, 0.0, COAST] } else { &[0.0] };
    let near = |lat: f64, lon: f64| {
        margin.iter().any(|a| {
            margin
                .iter()
                .any(|b| DEPARTMENTS.values().any(|d| d.contains(lat + a, lon + b)))
        })
    };
    let inside: Vec<bool> = g
        .stops
        .iter()
        .map(|s| s.has_coords() && near(s.lat, s.lon))
        .collect();
    let mut kept: Vec<Vec<(u32, u32)>> = vec![Vec::new(); g.trips.len()];
    let mut cut = vec![false; g.trips.len()];
    g.stop_times.retain(|st| {
        let ok = inside[st.stop as usize];
        if ok {
            kept[st.trip as usize].push((st.seq, st.stop));
        } else {
            cut[st.trip as usize] = true;
        }
        ok
    });
    let mut shapes: BTreeMap<(u32, u32, u32), u32> = BTreeMap::new();
    for (i, stops) in kept.iter().enumerate() {
        let (Some(a), Some(b)) = (stops.iter().min(), stops.iter().max()) else {
            g.invalid_trip[i] = true;
            continue;
        };
        if stops.len() < 2 {
            g.invalid_trip[i] = true;
        } else if let (true, Some(shape)) = (cut[i], g.trips[i].shape) {
            let new = *shapes.entry((shape, a.1, b.1)).or_insert_with(|| {
                let points = &g.shapes[shape as usize];
                let nearest = |stop: u32| {
                    let s = &g.stops[stop as usize];
                    let d = |p: &(f64, f64)| (p.0 - s.lat).powi(2) + (p.1 - s.lon).powi(2);
                    (0..points.len())
                        .min_by(|&x, &y| d(&points[x]).total_cmp(&d(&points[y])))
                        .unwrap_or(0)
                };
                let (x, y) = (nearest(a.1), nearest(b.1));
                let part = points.get(x.min(y)..=x.max(y)).unwrap_or_default().to_vec();
                g.shapes.push(part);
                g.shapes.len() as u32 - 1
            });
            g.trips[i].shape = Some(new);
        }
    }
}

/// Marque hors périmètre les courses qui ont moins de deux arrêts dans les
/// départements donnés, sauf celles des produits SNCF `national`. Les courses gardées le
/// sont en entier.
pub fn exclude_outside(g: &mut Gtfs, codes: &[String], national: &[String]) {
    if codes.is_empty() {
        return;
    }
    let zones: Vec<&Department> = codes.iter().filter_map(|c| DEPARTMENTS.get(c)).collect();
    let inside: Vec<bool> = g
        .stops
        .iter()
        .map(|s| s.has_coords() && zones.iter().any(|z| z.contains(s.lat, s.lon)))
        .collect();
    let everywhere: Vec<bool> = g
        .stops
        .iter()
        .map(|s| sncf_product(&s.id).is_some_and(|p| national.iter().any(|n| n == p)))
        .collect();
    let mut count = vec![0u32; g.trips.len()];
    for st in &g.stop_times {
        let stop = st.stop as usize;
        count[st.trip as usize] += (inside[stop] || everywhere[stop]) as u32;
    }
    g.outside_trip = count.iter().map(|&n| n < 2).collect();
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn villes() {
        for (code, lat, lon) in [
            ("28", 48.4477, 1.4811),  // Chartres
            ("75", 48.8412, 2.3206),  // Montparnasse
            ("45", 47.9078, 1.9044),  // Orléans
            ("89", 48.1953, 3.2690),  // Sens
            ("60", 49.4263, 2.0881),  // Beauvais
            ("67", 48.5850, 7.7345),  // Strasbourg
            ("69", 45.7606, 4.8594),  // Lyon
            ("44", 47.2173, -1.5420), // Nantes
            ("2A", 41.9192, 8.7386),  // Ajaccio
        ] {
            let found: Vec<&String> = departments()
                .iter()
                .filter(|(_, d)| d.contains(lat, lon))
                .map(|(c, _)| c)
                .collect();
            assert_eq!(found, [code]);
        }
        assert!(in_ile_de_france(48.6430, 1.8280)); // Rambouillet
        assert!(!in_ile_de_france(48.4477, 1.4811));
        // Kehl et Genève sont hors de France.
        for (lat, lon) in [(48.5767, 7.8150), (46.2044, 6.1432)] {
            assert!(!departments().values().any(|d| d.contains(lat, lon)));
        }
    }
}
