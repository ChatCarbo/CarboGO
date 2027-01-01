//! Périmètre géographique d'un paquet, d'après les contours des départements
//! (`carbogo_core::zones`).

use crate::classify::sncf_product;
use crate::gtfs::Gtfs;
use std::collections::BTreeMap;

pub use carbogo_core::zones::{Department, departments, in_ile_de_france};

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
                .any(|b| departments().values().any(|d| d.contains(lat + a, lon + b)))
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
    let zones: Vec<&Department> = codes.iter().filter_map(|c| departments().get(c)).collect();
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
