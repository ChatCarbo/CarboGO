//! Index des arrêts des régions : assez pour savoir quelle région mène à un lieu, sans
//! ses horaires. L'app s'en sert pour installer une région au premier besoin.
//!
//! Un fichier texte par région (`carbogo-builder`), une ligne par gare, champs séparés par
//! des tabulations : zone d'arrêt, latitude, longitude, nombre de lignes, réseau, commune, nom.

use crate::network::{NamedCities, Query, words};
use crate::{Error, Result, distance_m, valid_point};
use std::path::Path;

/// Une gare d'une région, installée ou non.
#[derive(Debug, Clone, PartialEq)]
pub struct RegionStop {
    /// Paquet de la région (« fr-cvl »).
    pub pack: String,
    /// Zone d'arrêt, pour retrouver la gare une fois la région installée.
    pub area: String,
    pub name: String,
    /// Commune ; vide si elle est inconnue.
    pub city: String,
    /// Réseau qui la dessert (« Astuce »).
    pub network: String,
    pub lat: f64,
    pub lon: f64,
}

/// La saisie commence-t-elle par le nom de cet arrêt ou par sa ville, ou l'inverse ? « Nation »
/// désigne mieux la station Nation que « Route Nationale », même si sa région reste à ajouter.
pub fn names_stop(query: &str, name: &str, city: &str) -> bool {
    let q = Query::new(query);
    !q.is_empty()
        && (words(name).join(" ").starts_with(&q.joined) || q.starts_with_city(&words(city)))
}

/// Champs d'une gare : des positions dans les textes communs, pour rester léger
/// (des dizaines de milliers de gares).
struct Entry {
    pack: u16,
    lines: u16,
    network: u16,
    city: u16,
    lat: f32,
    lon: f32,
    /// Début de la ligne dans `text`, puis début et fin de la zone d'arrêt et du nom.
    area: (u32, u32),
    name: (u32, u32),
    folded: (u32, u32),
}

#[derive(Default)]
pub struct StopIndex {
    packs: Vec<String>,
    networks: Vec<String>,
    /// Communes, et leurs mots sans accents.
    cities: Vec<(String, Vec<String>)>,
    text: String,
    /// Noms en mots sans accents (`words`), séparés par une espace.
    folded: String,
    entries: Vec<Entry>,
}

fn part(s: &str, (a, b): (u32, u32)) -> &str {
    &s[a as usize..b as usize]
}

impl StopIndex {
    /// Lit les fichiers `(paquet, chemin)`.
    pub fn open<P: AsRef<Path>>(files: &[(String, P)]) -> Result<Self> {
        let mut index = StopIndex::default();
        for (pack, path) in files {
            index.add(pack, &std::fs::read_to_string(path)?)?;
        }
        index.text.shrink_to_fit();
        index.folded.shrink_to_fit();
        index.entries.shrink_to_fit();
        Ok(index)
    }

    fn add(&mut self, pack: &str, text: &str) -> Result<()> {
        let bad = |n: usize| Error::Invalid(format!("arrêts de {pack}, ligne {} illisible", n + 1));
        let id = u16::try_from(self.packs.len()).map_err(|_| bad(0))?;
        self.packs.push(pack.to_string());
        let mut known: std::collections::HashMap<String, usize> = (self.cities.iter())
            .enumerate()
            .map(|(i, c)| (c.0.clone(), i))
            .collect();
        for (n, line) in text.lines().enumerate() {
            let mut f = line.splitn(7, '\t');
            let mut next = || f.next().ok_or_else(|| bad(n));
            let (area, lat, lon) = (next()?, next()?, next()?);
            let (lines, network, city, name) = (next()?, next()?, next()?, next()?);
            let lat: f64 = lat.parse().map_err(|_| bad(n))?;
            let lon: f64 = lon.parse().map_err(|_| bad(n))?;
            if !valid_point(lat, lon) || area.is_empty() {
                return Err(bad(n));
            }
            let network = match self.networks.iter().position(|n| n == network) {
                Some(i) => i,
                None => {
                    self.networks.push(network.to_string());
                    self.networks.len() - 1
                }
            };
            let city = *known.entry(city.to_string()).or_insert_with(|| {
                self.cities.push((city.to_string(), words(city)));
                self.cities.len() - 1
            });
            let keep = |all: &mut String, s: &str| {
                let start = all.len() as u32;
                all.push_str(s);
                (start, all.len() as u32)
            };
            self.entries.push(Entry {
                pack: id,
                lines: lines.parse().map_err(|_| bad(n))?,
                network: u16::try_from(network).map_err(|_| bad(n))?,
                city: u16::try_from(city).map_err(|_| bad(n))?,
                lat: lat as f32,
                lon: lon as f32,
                area: keep(&mut self.text, area),
                name: keep(&mut self.text, name),
                folded: keep(&mut self.folded, &words(name).join(" ")),
            });
        }
        Ok(())
    }

    pub fn len(&self) -> usize {
        self.entries.len()
    }

    pub fn is_empty(&self) -> bool {
        self.entries.is_empty()
    }

    fn stop(&self, e: &Entry) -> RegionStop {
        RegionStop {
            pack: self.packs[e.pack as usize].clone(),
            area: part(&self.text, e.area).to_string(),
            name: part(&self.text, e.name).to_string(),
            city: self.cities[e.city as usize].0.clone(),
            network: self.networks[e.network as usize].clone(),
            lat: e.lat as f64,
            lon: e.lon as f64,
        }
    }

    /// Régions qui ont un arrêt à moins de `radius_m` d'un point, dans l'ordre des fichiers.
    pub fn near(&self, lat: f64, lon: f64, radius_m: f64) -> Vec<String> {
        if !valid_point(lat, lon) {
            return Vec::new();
        }
        let mut found = vec![false; self.packs.len()];
        // Un degré de latitude fait 111 km partout : écarte presque tout sans trigonométrie.
        let reach = (radius_m / 111_000.0) as f32 + 1e-4;
        for e in &self.entries {
            if !found[e.pack as usize]
                && (e.lat - lat as f32).abs() <= reach
                && distance_m((lat, lon), (e.lat as f64, e.lon as f64)) <= radius_m
            {
                found[e.pack as usize] = true;
            }
        }
        self.pick(&found)
    }

    /// Régions qui possèdent une de ces zones d'arrêt (favoris d'une sauvegarde).
    pub fn packs_of(&self, areas: &[String]) -> Vec<String> {
        let wanted: std::collections::HashSet<&str> = areas.iter().map(String::as_str).collect();
        let mut found = vec![false; self.packs.len()];
        for e in &self.entries {
            if wanted.contains(part(&self.text, e.area)) {
                found[e.pack as usize] = true;
            }
        }
        self.pick(&found)
    }

    fn pick(&self, found: &[bool]) -> Vec<String> {
        let hit = self.packs.iter().zip(found).filter(|(_, f)| **f);
        hit.map(|(p, _)| p.clone()).collect()
    }

    /// Recherche par nom, avec la même tolérance que `Network::search`, hors des paquets de
    /// `skip` (déjà installés : le réseau les trouve lui-même).
    pub fn search(&self, query: &str, skip: &[String], limit: usize) -> Vec<RegionStop> {
        let q = Query::new(query);
        if q.is_empty() {
            return Vec::new();
        }
        let skipped: Vec<bool> = self.packs.iter().map(|p| skip.contains(p)).collect();
        let named: Vec<bool> = (self.cities.iter())
            .map(|c| q.starts_with_city(&c.1))
            .collect();
        let around = NamedCities::new(
            &q,
            self.cities.iter().map(|c| c.1.as_slice()),
            (self.entries.iter()).map(|e| (e.city as usize, (e.lat as f64, e.lon as f64))),
        );
        let mut hits: Vec<_> = self
            .entries
            .iter()
            .filter(|e| !skipped[e.pack as usize])
            .filter_map(|e| {
                let flat = part(&self.folded, e.folded);
                let name = flat.split(' ');
                let city = self.cities[e.city as usize].1.iter().map(String::as_str);
                let own = q.missing_filler(name.clone().chain(city.clone()));
                let at = (e.lat as f64, e.lon as f64);
                let missing = own.or_else(|| around.beside(&q, name.clone(), city, at))?;
                let named = named[e.city as usize];
                let rank = (
                    // Près de la ville demandée, mais dans une autre commune.
                    own.is_none(),
                    flat != q.joined,
                    !named,
                    missing,
                    if named { 0 } else { q.absent(name) },
                    !flat.starts_with(&q.joined),
                    std::cmp::Reverse(e.lines),
                );
                Some((rank, e))
            })
            .collect();
        hits.sort_by_key(|h| h.0);
        hits.iter().take(limit).map(|(_, e)| self.stop(e)).collect()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn index() -> StopIndex {
        let mut i = StopIndex::default();
        i.add(
            "fr-cvl",
            "a:1\t48.4477\t1.4811\t3\tRémi\tChartres\tChartres - Gare\na:2\t48.44\t1.49\t9\tFilibus\tChartres\tHôtel de Ville\n",
        )
        .unwrap();
        i.add(
            "fr-nor",
            "b:1\t49.4431\t1.0993\t2\tAstuce\tRouen\tThéâtre des Arts\n",
        )
        .unwrap();
        i
    }

    #[test]
    fn regions_proches() {
        let i = index();
        assert_eq!(i.len(), 3);
        assert_eq!(i.near(48.45, 1.485, 2000.0), ["fr-cvl"]);
        assert!(i.near(48.8566, 2.3522, 2000.0).is_empty());
        assert!(i.near(f64::NAN, 2.0, 2000.0).is_empty());
        assert_eq!(i.packs_of(&["b:1".into(), "z".into()]), ["fr-nor"]);
        assert_eq!(i.near(48.9, 1.3, 100_000.0), ["fr-cvl", "fr-nor"]);
    }

    #[test]
    fn saisie_qui_nomme_un_arret() {
        assert!(names_stop("nation", "Nation", "Paris"));
        assert!(names_stop("Natio", "Nation", "Paris"));
        assert!(!names_stop("Nation", "Bébing Route Nationale", "Imling"));
        assert!(names_stop("Lille théâtre", "Théâtre des Arts", "Lille"));
        assert!(!names_stop(" ", "Nation", "Paris"));
    }

    #[test]
    fn recherche_tolerante() {
        let i = index();
        let names = |q: &str, skip: &[String]| -> Vec<String> {
            i.search(q, skip, 5).into_iter().map(|s| s.area).collect()
        };
        assert_eq!(names("chartres", &[]), ["a:1", "a:2"]);
        // La ville compte même si le nom ne la dit pas.
        assert_eq!(names("chartres hotel", &[]), ["a:2"]);
        assert_eq!(names("CHARTRES gare", &[]), ["a:1", "a:2"]);
        assert_eq!(names("theatre rouen", &[]), ["b:1"]);
        assert!(names("theatre rouen", &["fr-nor".into()]).is_empty());
        assert_eq!(i.search("hotel ville", &[], 1)[0].network, "Filibus");
        assert!(names(" ", &[]).is_empty());
    }

    #[test]
    fn lieu_de_la_grande_ville_voisine() {
        let mut i = StopIndex::default();
        i.add(
            "fr-naq",
            "a\t44.8259\t-0.5568\t9\tTBM\tBordeaux\tGare Saint-Jean\n\
             b\t44.8304\t-0.7010\t4\tTBM\tMérignac\tAéroport\n\
             c\t44.8310\t-0.6900\t9\tTBM\tMérignac\tRue de l'Aéroport\n\
             d\t44.8442\t-0.6513\t3\tTBM\tMérignac\tPin Galant\n",
        )
        .unwrap();
        i.add(
            "fr-bre",
            "e\t48.0700\t-1.7300\t2\tSTAR\tSaint-Jacques\tAéroport\n",
        )
        .unwrap();
        let names =
            |q: &str| -> Vec<String> { i.search(q, &[], 5).into_iter().map(|s| s.area).collect() };
        for q in [
            "Aéroport de Bordeaux-Mérignac",
            "aeroport bordeaux",
            "Bordeaux aéroport",
            "aéroport de borde",
        ] {
            assert_eq!(names(q), ["b", "c"], "{q}");
        }
        assert_eq!(names("aéroport"), ["b", "e", "c"]);
        // La banlieue ne répond pas au seul nom de la ville, ni un lieu à une ville lointaine.
        assert_eq!(names("gare de bordeaux"), ["a"]);
        assert_eq!(names("bordeaux"), ["a"]);
        assert!(names("aéroport de lyon").is_empty());
    }

    #[test]
    fn fichier_abime_refuse() {
        for bad in [
            "a\t48\t1\t2\tr\tv",
            "a\tx\t1\t2\tr\tv\tn",
            "a\t91\t1\t2\tr\tv\tn",
            "\t48\t1\t2\tr\tv\tn",
        ] {
            assert!(StopIndex::default().add("p", bad).is_err(), "{bad}");
        }
    }
}
