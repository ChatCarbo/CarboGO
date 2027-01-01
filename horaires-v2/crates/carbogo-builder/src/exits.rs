//! Sorties des gares vers la rue : numéro, nom lisible, et lignes d'où l'on y accède.

use crate::build::{Line, distance_m};
use crate::gtfs::Gtfs;
use carbogo_raptor::Mode;
use std::collections::{BTreeMap, HashMap};

#[derive(Debug, Clone, PartialEq)]
pub struct Exit {
    pub station: u32,
    /// Rang dans la gare, dans l'ordre des numéros.
    pub rank: u32,
    pub code: String,
    pub name: String,
    pub lat: f64,
    pub lon: f64,
    /// (ligne, longueur du chemin depuis ses quais, en mètres).
    pub lines: Vec<(u32, u32)>,
}

/// Le GTFS décrit parfois une même sortie une fois par niveau de la gare.
const SAME_EXIT_M: f64 = 60.0;

/// Détour moyen d'un couloir par rapport au vol d'oiseau : celui des longueurs d'IDFM.
const DETOUR: f64 = 1.2;

pub fn exits_of<'a>(
    g: &Gtfs,
    trips: impl Iterator<Item = (u32, &'a [u32])>,
    station_of: impl Fn(u32) -> Option<u32>,
    lines: &[Line],
) -> Vec<Exit> {
    if g.entrances.is_empty() {
        return Vec::new();
    }
    // Lignes ferrées de chaque quai relié à une sortie.
    let mut quay_lines: HashMap<u32, Vec<u32>> = (g.entrances.iter())
        .flat_map(|e| e.from_quays.iter().map(|q| (q.0, Vec::new())))
        .collect();
    for (line, stops) in trips {
        if matches!(lines[line as usize].mode, Mode::Bus | Mode::Autocar) {
            continue;
        }
        for s in stops {
            if let Some(v) = quay_lines.get_mut(s)
                && !v.contains(&line)
            {
                v.push(line);
            }
        }
    }
    struct Found<'a> {
        code: &'a str,
        name: String,
        at: (f64, f64),
        /// Longueurs depuis chaque quai de la ligne.
        lines: BTreeMap<u32, Vec<f64>>,
    }
    let mut by_station: BTreeMap<u32, Vec<Found>> = BTreeMap::new();
    for e in &g.entrances {
        let stop = &g.stops[e.stop as usize];
        let Some(station) = station_of(e.stop) else {
            continue;
        };
        let at = (stop.lat, stop.lon);
        // « 0 » n'est pas un numéro affiché.
        let code = if e.code == "0" { "" } else { e.code.as_str() };
        let name = exit_name(&stop.name);
        let mut lines: BTreeMap<u32, Vec<f64>> = BTreeMap::new();
        for &(quay, metres) in &e.from_quays {
            let q = &g.stops[quay as usize];
            let m = metres
                .or_else(|| {
                    q.has_coords()
                        .then(|| DETOUR * distance_m(at, (q.lat, q.lon)))
                })
                .unwrap_or(0.0);
            for &l in &quay_lines[&quay] {
                lines.entry(l).or_default().push(m);
            }
        }
        if lines.is_empty() {
            continue;
        }
        let known = by_station.entry(station).or_default();
        let same = known
            .iter_mut()
            .find(|f| f.code == code && f.name == name && distance_m(f.at, at) < SAME_EXIT_M);
        match same {
            Some(f) => {
                for (l, m) in lines {
                    f.lines.entry(l).or_default().extend(m);
                }
            }
            None => known.push(Found {
                code,
                name,
                at,
                lines,
            }),
        }
    }
    let mut out = Vec::new();
    for (station, mut found) in by_station {
        found.sort_by_key(|f| {
            (
                f.code.parse::<u32>().unwrap_or(u32::MAX),
                f.code,
                f.name.clone(),
            )
        });
        for (rank, f) in found.into_iter().enumerate() {
            let mean = |v: Vec<f64>| (v.iter().sum::<f64>() / v.len() as f64).round() as u32;
            out.push(Exit {
                station,
                rank: rank as u32,
                code: f.code.to_string(),
                name: f.name,
                lat: f.at.0,
                lon: f.at.1,
                lines: f.lines.into_iter().map(|(l, m)| (l, mean(m))).collect(),
            });
        }
    }
    out
}

/// Nom lisible d'une sortie : abréviations développées (« bd Voltaire » devient « boulevard
/// Voltaire »), et rien pour les noms qui n'apprennent rien (« Entrée / Sortie »).
pub fn exit_name(raw: &str) -> String {
    const STREETS: [(&str, &str); 14] = [
        ("r.", "rue"),
        ("av.", "avenue"),
        ("pl.", "place"),
        ("bd.", "boulevard"),
        ("sq.", "square"),
        ("all.", "allée"),
        ("imp.", "impasse"),
        ("pass.", "passage"),
        ("pas.", "passage"),
        ("fbg", "Faubourg"),
        ("pl", "place"),
        ("bd", "boulevard"),
        ("rte", "route"),
        ("imp", "impasse"),
    ];
    const FULL: [&str; 11] = [
        "rue",
        "avenue",
        "place",
        "boulevard",
        "square",
        "allée",
        "impasse",
        "passage",
        "route",
        "chemin",
        "quai",
    ];
    let mut out: Vec<String> = Vec::new();
    for word in raw.split_whitespace() {
        let (open, word) = match word.strip_prefix('(') {
            Some(w) => ("(", w),
            None => ("", word),
        };
        let low = word.to_lowercase();
        let full = STREETS.iter().find_map(|&(short, long)| {
            let rest = low.strip_prefix(short)?;
            // « pl.des Fêtes » : point sans espace ; sans point, le mot entier seulement.
            (rest.is_empty() || short.ends_with('.')).then(|| {
                let tail: String = word.chars().skip(short.chars().count()).collect();
                if tail.is_empty() {
                    long.to_string()
                } else {
                    format!("{long} {tail}")
                }
            })
        });
        let word = match full {
            Some(w) => w,
            None if FULL.contains(&low.as_str()) => low,
            None => word.to_string(),
        };
        out.push(format!("{open}{word}"));
    }
    let name = out.join(" ");
    let name = name
        .strip_prefix("Sortie ")
        .or_else(|| {
            name.strip_prefix("Accès voie ")
                .and(name.strip_prefix("Accès "))
        })
        .unwrap_or(&name);
    match name {
        "Entrée / Sortie" | "Entrée" | "Sortie" => String::new(),
        n => n.to_string(),
    }
}

#[cfg(test)]
mod tests {
    use super::exit_name;

    #[test]
    fn noms_de_sorties() {
        for (raw, name) in [
            ("bd Voltaire", "boulevard Voltaire"),
            ("pl.des Fêtes", "place des Fêtes"),
            ("av.de Taillebourg", "avenue de Taillebourg"),
            ("r. du Fbg Saint-Denis", "rue du Faubourg Saint-Denis"),
            ("Rue de Rivoli", "rue de Rivoli"),
            (
                "r. Jean Saunier (av. de la Gare)",
                "rue Jean Saunier (avenue de la Gare)",
            ),
            (
                "pl de la République-Dominicaine",
                "place de la République-Dominicaine",
            ),
            ("Accès voie 2", "voie 2"),
            ("Accès de nuit", "Accès de nuit"),
            ("Sortie Petit Bois", "Petit Bois"),
            ("Parvis - Esplanade", "Parvis - Esplanade"),
            ("Entrée / Sortie", ""),
            ("Sortie", ""),
        ] {
            assert_eq!(exit_name(raw), name, "{raw}");
        }
    }
}
