//! Affluence estimée en gare à partir des validations publiées par
//! Île-de-France Mobilités (réseau ferré) :
//!
//! - « Nombre de validations par jour » : `jour ; … ; id_zdc ; … ; nb_vald` ;
//! - « Profils horaires par jour type » : `… ; id_zdc (ou ida) ; … ; cat_jour ;
//!   trnc_horr_60 ; pourcentage_validations`.
//!
//! Pour chaque gare et chaque type de jour (semaine, samedi, dimanche et fêtes),
//! on estime les entrées validées de chaque heure : moyenne journalière × part de
//! l'heure dans le profil. Ces volumes sont ensuite rangés en niveaux 1 à 4 : le
//! plus bas d'un niveau absolu (seuils aux 50e, 80e et 95e centiles de toutes
//! les heures de semaine de toutes les gares) et d'un niveau relatif à l'heure
//! de pointe de la gare (`levels_of`). Ce sont des entrées en gare, pas
//! l'occupation des rames.

use anyhow::{Context, Result};
use chrono::{Datelike, NaiveDate, Weekday};
use std::collections::HashMap;
use std::path::Path;

/// Type de jour : 0 semaine, 1 samedi, 2 dimanche et jours fériés.
pub const DAY_TYPES: usize = 3;

/// Niveaux d'affluence d'une gare, par type de jour et par heure (0 = inconnu).
#[derive(Debug, Clone, PartialEq)]
pub struct Crowd {
    /// Numéro de zone de correspondance IDFM (« 71264 » pour Châtelet).
    pub zdc: String,
    pub levels: [[u8; 24]; DAY_TYPES],
    /// Entrées estimées, par type de jour et par heure.
    pub entries: [[u32; 24]; DAY_TYPES],
}

#[derive(Debug, Default, Clone)]
pub struct CrowdData {
    pub stations: Vec<Crowd>,
    /// Seuils (entrées par heure) des niveaux 2, 3 et 4.
    pub thresholds: [u32; 3],
    /// Premier et dernier jour des comptages lus.
    pub first_day: Option<NaiveDate>,
    pub last_day: Option<NaiveDate>,
}

/// Lit tous les fichiers CSV d'un dossier : ceux dont l'en-tête contient
/// `nb_vald` sont des comptages journaliers, ceux qui contiennent
/// `pourcentage_validations` des profils horaires.
pub fn load(dir: &Path) -> Result<CrowdData> {
    let mut counts: Vec<String> = Vec::new();
    let mut profiles: Vec<String> = Vec::new();
    let mut paths: Vec<_> = std::fs::read_dir(dir)
        .with_context(|| format!("lecture de {}", dir.display()))?
        .filter_map(|e| e.ok().map(|e| e.path()))
        .filter(|p| p.extension().is_some_and(|e| e.eq_ignore_ascii_case("csv")))
        .collect();
    paths.sort();
    for p in paths {
        let text = std::fs::read_to_string(&p).with_context(|| format!("{}", p.display()))?;
        let head = text.lines().next().unwrap_or("").to_lowercase();
        if head.contains("nb_vald") {
            counts.push(text);
        } else if head.contains("pourcentage_validations") {
            profiles.push(text);
        }
    }
    Ok(compute(&counts, &profiles))
}

/// Calcule l'affluence à partir du texte des fichiers (séparateur `;`).
pub fn compute(counts: &[String], profiles: &[String]) -> CrowdData {
    // 1. Entrées par gare et par jour, puis moyenne par type de jour.
    let mut per_day: HashMap<(String, NaiveDate), f64> = HashMap::new();
    let mut first_day = None;
    let mut last_day = None;
    for text in counts {
        let Some(mut rows) = Rows::new(text) else {
            continue;
        };
        let (Some(jour), Some(zdc), Some(nb)) = (
            rows.col(&["jour"]),
            rows.col(&["id_zdc", "ida"]),
            rows.col(&["nb_vald"]),
        ) else {
            continue;
        };
        while let Some(r) = rows.next() {
            let (Some(d), Some(z), Some(n)) = (
                r.get(jour)
                    .and_then(|s| NaiveDate::parse_from_str(s.trim(), "%Y-%m-%d").ok()),
                r.get(zdc).and_then(|s| zdc_number(s)),
                r.get(nb).and_then(|s| s.trim().parse::<f64>().ok()),
            ) else {
                continue;
            };
            first_day = Some(first_day.map_or(d, |f: NaiveDate| f.min(d)));
            last_day = Some(last_day.map_or(d, |l: NaiveDate| l.max(d)));
            *per_day.entry((z, d)).or_default() += n;
        }
    }
    let mut sums: HashMap<String, [(f64, u32); DAY_TYPES]> = HashMap::new();
    for ((z, d), n) in per_day {
        let e = &mut sums.entry(z).or_default()[day_type(d)];
        e.0 += n;
        e.1 += 1;
    }

    // 2. Profils horaires (en %), moyenne des fichiers et des exploitants d'une même gare.
    let mut prof: HashMap<String, [[(f64, u32); 24]; DAY_TYPES]> = HashMap::new();
    for text in profiles {
        let Some(mut rows) = Rows::new(text) else {
            continue;
        };
        let (Some(zdc), Some(cat), Some(tr), Some(pc)) = (
            rows.col(&["id_zdc", "ida"]),
            rows.col(&["cat_jour"]),
            rows.col(&["trnc_horr_60"]),
            rows.col(&["pourcentage_validations"]),
        ) else {
            continue;
        };
        while let Some(r) = rows.next() {
            let (Some(z), Some(t), Some(h), Some(p)) = (
                r.get(zdc).and_then(|s| zdc_number(s)),
                r.get(cat).and_then(|s| profile_day_type(s.trim())),
                r.get(tr).and_then(|s| hour_of(s.trim())),
                r.get(pc).and_then(|s| s.trim().parse::<f64>().ok()),
            ) else {
                continue;
            };
            let e = &mut prof.entry(z).or_insert([[(0.0, 0); 24]; DAY_TYPES])[t][h];
            e.0 += p;
            e.1 += 1;
        }
    }

    // 3. Entrées estimées par heure.
    let mut stations: Vec<Crowd> = Vec::new();
    for (z, s) in &sums {
        let Some(p) = prof.get(z) else {
            continue;
        };
        let mut entries = [[0u32; 24]; DAY_TYPES];
        for t in 0..DAY_TYPES {
            let (sum, n) = s[t];
            if n == 0 {
                continue;
            }
            let mean = sum / n as f64;
            let shares: Vec<f64> = p[t]
                .iter()
                .map(|&(v, k)| if k == 0 { 0.0 } else { v / k as f64 })
                .collect();
            let total: f64 = shares.iter().sum();
            if total <= 0.0 {
                continue;
            }
            for h in 0..24 {
                entries[t][h] = (mean * shares[h] / total).round() as u32;
            }
        }
        stations.push(Crowd {
            zdc: z.clone(),
            levels: [[0; 24]; DAY_TYPES],
            entries,
        });
    }
    stations.sort_by(|a, b| a.zdc.cmp(&b.zdc));

    // 4. Seuils sur les heures de semaine de 6 h à 22 h de toutes les gares.
    let mut week: Vec<u32> = stations
        .iter()
        .flat_map(|c| c.entries[0][6..22].iter().copied())
        .filter(|&v| v > 0)
        .collect();
    week.sort_unstable();
    let pct = |q: f64| -> u32 {
        if week.is_empty() {
            return u32::MAX;
        }
        week[((week.len() - 1) as f64 * q).round() as usize]
    };
    let thresholds = [pct(0.50), pct(0.80), pct(0.95)];
    for c in &mut stations {
        c.levels = levels_of(&c.entries, thresholds);
    }
    CrowdData {
        stations,
        thresholds,
        first_day,
        last_day,
    }
}

/// Niveaux d'une gare : le plus bas de deux échelles, pour qu'une grande gare
/// ne soit pas « très chargée » du matin au soir ni une petite gare à son heure
/// de pointe :
/// - absolue, par rapport à toutes les gares (`level`) ;
/// - relative, par rapport à l'heure la plus chargée de la gare en semaine
///   (moins de 30 %, 60 %, 85 % de ce pic : niveaux 1, 2, 3 ; au-delà, 4).
pub fn levels_of(entries: &[[u32; 24]; DAY_TYPES], t: [u32; 3]) -> [[u8; 24]; DAY_TYPES] {
    let week_peak = entries[0].iter().copied().max().unwrap_or(0);
    let mut out = [[0u8; 24]; DAY_TYPES];
    for d in 0..DAY_TYPES {
        let peak = if week_peak > 0 {
            week_peak
        } else {
            entries[d].iter().copied().max().unwrap_or(0)
        };
        for h in 0..24 {
            let v = entries[d][h];
            let abs = level(v, t);
            if abs == 0 || peak == 0 {
                continue;
            }
            let r = v as f64 / peak as f64;
            let rel = if r < 0.30 {
                1
            } else if r < 0.60 {
                2
            } else if r < 0.85 {
                3
            } else {
                4
            };
            out[d][h] = abs.min(rel);
        }
    }
    out
}

/// Niveau absolu 1 (calme) à 4 (très chargé) ; 0 si aucune entrée estimée.
pub fn level(entries: u32, t: [u32; 3]) -> u8 {
    if entries == 0 {
        0
    } else if entries < t[0] {
        1
    } else if entries < t[1] {
        2
    } else if entries < t[2] {
        3
    } else {
        4
    }
}

/// Type de jour d'une date (jours fériés français comptés comme des dimanches).
pub fn day_type(d: NaiveDate) -> usize {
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
    let (m, day) = (d.month(), d.day());
    if matches!(
        (m, day),
        (1, 1) | (5, 1) | (5, 8) | (7, 14) | (8, 15) | (11, 1) | (11, 11) | (12, 25)
    ) {
        return true;
    }
    let easter = easter(d.year());
    [1, 39, 50]
        .iter()
        .any(|&k| easter + chrono::Days::new(k) == d)
}

/// Dimanche de Pâques (algorithme grégorien anonyme, dit de Meeus).
pub fn easter(y: i32) -> NaiveDate {
    let a = y % 19;
    let b = y / 100;
    let c = y % 100;
    let d = b / 4;
    let e = b % 4;
    let f = (b + 8) / 25;
    let g = (b - f + 1) / 3;
    let h = (19 * a + b - d - g + 15) % 30;
    let i = c / 4;
    let k = c % 4;
    let l = (32 + 2 * e + 2 * i - h - k) % 7;
    let m = (a + 11 * h + 22 * l) / 451;
    let month = (h + l - 7 * m + 114) / 31;
    let day = (h + l - 7 * m + 114) % 31 + 1;
    NaiveDate::from_ymd_opt(y, month as u32, day as u32).unwrap()
}

/// Profils retenus : jours ouvrés et samedis hors vacances scolaires, dimanches et fêtes.
fn profile_day_type(cat: &str) -> Option<usize> {
    match cat {
        "JOHV" => Some(0),
        "SAHV" => Some(1),
        "DIJFP" => Some(2),
        _ => None,
    }
}

/// « 7H-8H » → 7.
fn hour_of(s: &str) -> Option<usize> {
    let h: usize = s.split(['H', 'h']).next()?.trim().parse().ok()?;
    (h < 24).then_some(h)
}

/// « 71264 », « 71264.0 » → « 71264 » (comparé au dernier segment des zones d'arrêt GTFS).
fn zdc_number(s: &str) -> Option<String> {
    let s = s.trim();
    let n = s.strip_suffix(".0").unwrap_or(s);
    (!n.is_empty()).then(|| n.to_string())
}

/// Lecture simple d'un CSV à `;` (sans guillemets dans ces fichiers).
struct Rows<'a> {
    header: Vec<String>,
    lines: std::str::Lines<'a>,
    buf: Vec<&'a str>,
}

impl<'a> Rows<'a> {
    fn new(text: &'a str) -> Option<Self> {
        let mut lines = text.lines();
        let head = lines.next()?.trim_start_matches('\u{feff}');
        let sep = if head.contains(';') { ';' } else { ',' };
        if sep != ';' {
            return None;
        }
        Some(Rows {
            header: head
                .split(';')
                .map(|h| h.trim().trim_matches('"').to_lowercase())
                .collect(),
            lines,
            buf: Vec::new(),
        })
    }

    fn col(&self, names: &[&str]) -> Option<usize> {
        names
            .iter()
            .find_map(|n| self.header.iter().position(|h| h == n))
    }

    fn next(&mut self) -> Option<&[&'a str]> {
        loop {
            let line = self.lines.next()?;
            if line.trim().is_empty() {
                continue;
            }
            self.buf.clear();
            self.buf
                .extend(line.split(';').map(|f| f.trim_matches('"')));
            return Some(&self.buf);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn paques_et_feries() {
        assert_eq!(easter(2026), NaiveDate::from_ymd_opt(2026, 4, 5).unwrap());
        assert_eq!(easter(2027), NaiveDate::from_ymd_opt(2027, 3, 28).unwrap());
        // Lundi de Pâques, Ascension et lundi de Pentecôte 2026.
        for (m, d) in [(4, 6), (5, 14), (5, 25), (12, 25)] {
            assert_eq!(day_type(NaiveDate::from_ymd_opt(2026, m, d).unwrap()), 2);
        }
        assert_eq!(day_type(NaiveDate::from_ymd_opt(2026, 12, 16).unwrap()), 0);
        assert_eq!(day_type(NaiveDate::from_ymd_opt(2026, 12, 19).unwrap()), 1);
    }

    #[test]
    fn entrees_par_heure() {
        // Deux mercredis à 1 000 et 3 000 entrées (deux titres le second jour) : moyenne 2 000.
        let counts = "\u{feff}jour;code_stif_trns;id_zdc;libelle_arret;categorie_titre;nb_vald\n\
            2026-12-09;100;71264;CHATELET;Navigo;1000\n\
            2026-12-16;100;71264;CHATELET;Navigo;2000\n\
            2026-12-16;800;71264;CHATELET;Imagine R;1000\n\
            2026-12-16;100;70000;AUTRE;Navigo;100\n";
        // Profil : 25 % à 8 h, 75 % à 18 h (ici donné en deux exploitants à moyenner).
        let prof = "code_stif_trns;ida;libelle_arret;cat_jour;trnc_horr_60;pourcentage_validations\n\
            100;71264.0;CHATELET;JOHV;8H-9H;20\n\
            810;71264.0;CHATELET;JOHV;8H-9H;30\n\
            100;71264.0;CHATELET;JOHV;18H-19H;75\n\
            100;71264.0;CHATELET;JOVS;18H-19H;99\n\
            100;70000.0;AUTRE;JOHV;12H-13H;100\n";
        let c = compute(&[counts.to_string()], &[prof.to_string()]);
        assert_eq!(c.stations.len(), 2);
        let ch = c.stations.iter().find(|s| s.zdc == "71264").unwrap();
        assert_eq!(ch.entries[0][8], 500);
        assert_eq!(ch.entries[0][18], 1500);
        assert_eq!(ch.entries[0][12], 0);
        assert_eq!(ch.entries[1], [0; 24]);
        assert_eq!(ch.levels[0][12], 0);
        assert!(ch.levels[0][18] >= ch.levels[0][8]);
        assert_eq!(c.first_day, NaiveDate::from_ymd_opt(2026, 12, 9));
    }

    #[test]
    fn grande_gare_et_petite_gare() {
        let t = [100, 500, 2000];
        let mut big = [[0u32; 24]; DAY_TYPES];
        big[0][8] = 10_000; // pointe
        big[0][14] = 4_000; // 40 % de la pointe : normale, malgré le volume
        big[1][15] = 9_000; // samedi, comparé à la pointe de semaine
        let l = levels_of(&big, t);
        assert_eq!((l[0][8], l[0][14], l[1][15]), (4, 2, 4));
        let mut small = [[0u32; 24]; DAY_TYPES];
        small[0][8] = 300; // pointe d'une petite gare : normale au plus
        let l = levels_of(&small, t);
        assert_eq!(l[0][8], 2);
    }

    #[test]
    fn niveaux() {
        let t = [10, 20, 30];
        assert_eq!(
            [0, 5, 10, 25, 30, 99].map(|v| level(v, t)),
            [0, 1, 2, 3, 4, 4]
        );
        assert_eq!(hour_of("0H-1H"), Some(0));
        assert_eq!(hour_of("23H-24H"), Some(23));
        assert_eq!(hour_of("ND"), None);
        assert_eq!(zdc_number("71264.0").as_deref(), Some("71264"));
    }
}
