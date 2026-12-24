//! Commune de chaque arrêt : l'app l'affiche devant son nom (« Paris · Nation »), car
//! beaucoup d'arrêts portent le même nom d'une ville à l'autre.
//!
//! `communes.bin.zst` contient les contours des communes des départements de
//! `departements.json` : Admin Express (IGN, édition 2018, Licence Ouverte) par
//! france-geojson, arrondis à une vingtaine de mètres, avec les noms actuels de l'INSEE
//! (`@etalab/decoupage-administratif`). Voir `examples/communes.rs` pour le refaire.

use carbogo_core::cities::starts_with_city;
use std::collections::HashMap;
use std::sync::LazyLock;

/// Pas des contours : 1/5000 de degré.
pub const SCALE: f64 = 5000.0;
/// Cases de l'index, en pas : 0,05°, plus grand que la plupart des communes.
const CELL: i32 = 250;
/// Un arrêt au bord d'une commune voisine est à elle si son nom le dit.
const NEIGHBOUR_M: f64 = 150.0;

pub struct Commune {
    pub name: String,
    /// Contours et enclaves, en pas (lat, lon).
    pub rings: Vec<Vec<(i32, i32)>>,
}

struct Index {
    communes: Vec<Commune>,
    cells: HashMap<(i32, i32), Vec<u32>>,
}

static INDEX: LazyLock<Index> = LazyLock::new(|| {
    let raw = zstd::decode_all(&include_bytes!("communes.bin.zst")[..]).expect("communes.bin.zst");
    let communes = decode(&raw).expect("communes.bin.zst");
    let mut cells: HashMap<(i32, i32), Vec<u32>> = HashMap::new();
    for (i, c) in communes.iter().enumerate() {
        let (mut s, mut w, mut n, mut e) = (i32::MAX, i32::MAX, i32::MIN, i32::MIN);
        for &(y, x) in c.rings.iter().flatten() {
            (s, w, n, e) = (s.min(y), w.min(x), n.max(y), e.max(x));
        }
        if s > n {
            continue;
        }
        for y in s.div_euclid(CELL)..=n.div_euclid(CELL) {
            for x in w.div_euclid(CELL)..=e.div_euclid(CELL) {
                cells.entry((y, x)).or_default().push(i as u32);
            }
        }
    }
    Index { communes, cells }
});

impl Commune {
    /// Règle pair-impair sur tous les anneaux : une enclave s'exclut d'elle-même.
    fn contains(&self, lat: f64, lon: f64) -> bool {
        let mut inside = false;
        for ring in &self.rings {
            let Some(&last) = ring.last() else { continue };
            let mut b = (last.0 as f64, last.1 as f64);
            for &(y, x) in ring {
                let a = (y as f64, x as f64);
                if (a.0 > lat) != (b.0 > lat) && lon < (b.1 - a.1) * (lat - a.0) / (b.0 - a.0) + a.1
                {
                    inside = !inside;
                }
                b = a;
            }
        }
        inside
    }
}

fn containing(lat: f64, lon: f64) -> Option<&'static str> {
    let (y, x) = (lat * SCALE, lon * SCALE);
    let cell = (
        (y.floor() as i32).div_euclid(CELL),
        (x.floor() as i32).div_euclid(CELL),
    );
    INDEX
        .cells
        .get(&cell)?
        .iter()
        .map(|&i| &INDEX.communes[i as usize])
        .find(|c| c.contains(y, x))
        .map(|c| c.name.as_str())
}

/// Commune d'un arrêt ; `None` hors des départements couverts ou de France.
pub fn commune_of(stop: &str, lat: f64, lon: f64) -> Option<&'static str> {
    let here = containing(lat, lon);
    if here.is_some_and(|c| starts_with_city(stop, c)) {
        return here;
    }
    // « SAINT-DENIS - Porte de Paris », posé sur le trottoir d'en face.
    let dy = NEIGHBOUR_M / 111_000.0;
    let dx = dy / lat.to_radians().cos();
    for (y, x) in [
        (1.0, 0.0),
        (0.7, 0.7),
        (0.0, 1.0),
        (-0.7, 0.7),
        (-1.0, 0.0),
        (-0.7, -0.7),
        (0.0, -1.0),
        (0.7, -0.7),
    ] {
        let near = containing(lat + y * dy, lon + x * dx);
        if near.is_some_and(|c| starts_with_city(stop, c)) {
            return near;
        }
    }
    here
}

/// Nom (longueur, octets), nombre d'anneaux, puis pour chacun son nombre de points et
/// les écarts successifs. Entiers de longueur variable, écarts en zigzag.
pub fn encode(communes: &[Commune]) -> Vec<u8> {
    fn put(out: &mut Vec<u8>, mut v: u32) {
        while v > 127 {
            out.push((v & 127) as u8 | 128);
            v >>= 7;
        }
        out.push(v as u8);
    }
    let mut out = Vec::new();
    for c in communes {
        put(&mut out, c.name.len() as u32);
        out.extend(c.name.as_bytes());
        put(&mut out, c.rings.len() as u32);
        let mut last = (0, 0);
        for r in &c.rings {
            put(&mut out, r.len() as u32);
            for &p in r {
                for d in [p.0 - last.0, p.1 - last.1] {
                    put(&mut out, ((d << 1) ^ (d >> 31)) as u32);
                }
                last = p;
            }
        }
    }
    out
}

fn decode(mut b: &[u8]) -> Option<Vec<Commune>> {
    fn get(b: &mut &[u8]) -> Option<u32> {
        let (mut v, mut shift) = (0u32, 0);
        loop {
            let (&first, rest) = b.split_first()?;
            *b = rest;
            v |= ((first & 127) as u32).checked_shl(shift)?;
            if first < 128 {
                return Some(v);
            }
            shift += 7;
        }
    }
    let mut out = Vec::new();
    while !b.is_empty() {
        let n = get(&mut b)? as usize;
        let (name, rest) = b.split_at_checked(n)?;
        b = rest;
        let mut rings = Vec::new();
        let mut last = (0i32, 0i32);
        for _ in 0..get(&mut b)? {
            let mut ring = Vec::new();
            for _ in 0..get(&mut b)? {
                let mut step = || get(&mut b).map(|v| (v >> 1) as i32 ^ -((v & 1) as i32));
                last = (last.0 + step()?, last.1 + step()?);
                ring.push(last);
            }
            rings.push(ring);
        }
        out.push(Commune {
            name: String::from_utf8(name.to_vec()).ok()?,
            rings,
        });
    }
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn communes_connues() {
        for (stop, lat, lon, city) in [
            ("Châtelet", 48.8586, 2.3470, "Paris"),
            ("Rue de Lille", 48.8590, 2.3270, "Paris"),
            ("Flandres", 50.6364, 3.0700, "Lille"),
            ("Gare", 48.4477, 1.4811, "Chartres"),
            // L'article fait partie du nom.
            ("Gares", 49.4928, 0.1246, "Le Havre"),
            // Commune nouvelle de 2019, nom actuel.
            ("Agora", 48.6290, 2.4290, "Évry-Courcouronnes"),
        ] {
            assert_eq!(commune_of(stop, lat, lon), Some(city), "{stop}");
        }
        assert_eq!(commune_of("Part-Dieu", 45.7606, 4.8594), Some("Lyon"));
        assert_eq!(commune_of("Vieux-Port", 43.2955, 5.3750), Some("Marseille"));
        // Kehl, en Allemagne.
        assert_eq!(commune_of("Kehl", 48.5767, 7.8063), None);
    }

    #[test]
    fn arret_au_bord_de_la_commune_voisine() {
        // Avenue de la Porte de Montrouge, à moins de 150 m de la limite.
        let (lat, lon) = (48.8226, 2.3258);
        assert_eq!(commune_of("Porte d'Orléans", lat, lon), Some("Paris"));
    }

    #[test]
    fn aller_retour() {
        let c = Commune {
            name: "Étain".into(),
            rings: vec![vec![(245_000, -9_000), (245_100, 12), (0, 5)], vec![(1, 1)]],
        };
        let back = decode(&encode(std::slice::from_ref(&c))).unwrap();
        assert_eq!((&back[0].name, &back[0].rings), (&c.name, &c.rings));
    }
}
