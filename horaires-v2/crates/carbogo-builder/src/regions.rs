//! Lecture de `regions.toml` : les paquets à construire et leurs flux.

use crate::classify::SourceKind;
use anyhow::{Context, Result, ensure};
use chrono::NaiveDate;
use serde::Deserialize;
use std::collections::{BTreeMap, HashSet};
use std::path::{Path, PathBuf};

#[derive(Debug, Clone, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct Regions {
    #[serde(rename = "pack")]
    pub packs: Vec<Pack>,
}

#[derive(Debug, Clone, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct Pack {
    /// Identifiant stable, « fr-cvl ». La partie après « fr- » nomme les fichiers.
    pub id: String,
    pub name: String,
    /// Sans ce paquet, rien n'est publié. C'est aussi le socle de l'app V2, qui l'installe
    /// toujours ; depuis la V2.5, l'app ne regarde plus ce champ.
    #[serde(default)]
    pub required: bool,
    /// Socle de l'app : toujours sur le téléphone. Les autres paquets, Île-de-France
    /// comprise, sont des régions installées au premier besoin grâce à leur liste d'arrêts.
    #[serde(default)]
    pub always: bool,
    #[serde(default)]
    pub depends_on: Vec<String>,
    /// Ne garder que les courses qui ont au moins deux arrêts dans ces départements.
    #[serde(default)]
    pub departments: Vec<String>,
    /// Produits SNCF gardés dans toute la France, sans regarder les départements.
    #[serde(default)]
    pub national: Vec<String>,
    /// Ajouter l'affluence tirée des validations (Île-de-France).
    #[serde(default)]
    pub validations: bool,
    /// Taille minimale par rapport au paquet précédent : en dessous, le nouveau est
    /// refusé (flux tronqué). Plus basse pour les cars, dont l'offre fond aux vacances.
    #[serde(default = "half")]
    pub min_size_ratio: f64,
    #[serde(rename = "feed")]
    pub feeds: Vec<Feed>,
}

fn half() -> f64 {
    0.5
}

#[derive(Debug, Clone, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct Feed {
    /// Nom du flux dans le rapport et les alertes.
    pub name: String,
    /// Nom du réseau affiché aux voyageurs ; vide pour l'Île-de-France.
    #[serde(default)]
    pub network: String,
    pub source: SourceKind,
    /// Jeu de données et ressource sur transport.data.gouv.fr.
    #[serde(default)]
    pub dataset: String,
    #[serde(default)]
    pub resource: u64,
    /// Fichier local (relatif à `regions.toml`), à la place de l'archive : tests.
    pub file: Option<PathBuf>,
    /// Adresse du GTFS chez son producteur, quand il n'est pas sur transport.data.gouv.fr.
    /// Sans archive : pas de version de secours si le fichier est inutilisable.
    #[serde(default)]
    pub url: String,
    /// Préfixe des identifiants, quand ceux du flux ne sont pas uniques (« 1 »).
    #[serde(default)]
    pub prefix: String,
    /// Exploitants à garder (« * » et « ? » permis) ; vide = tous. Pour prendre dans un
    /// agrégat régional les seuls réseaux qui n'ont pas leur propre flux.
    #[serde(default)]
    pub agencies: Vec<String>,
    /// Les bus de ce flux sont des autocars interurbains.
    #[serde(default)]
    pub coach: bool,
    /// Réseau de bus seulement : une ligne déclarée tram par erreur redevient un bus.
    #[serde(default)]
    pub bus_only: bool,
    /// Flux secondaire : s'il manque, le paquet est construit sans lui, avec une alerte.
    #[serde(default)]
    pub optional: bool,
    /// Numéros des circuits scolaires que leur nom ne trahit pas (« * » et « ? » permis).
    /// Tous les circuits scolaires sont retirés du paquet.
    #[serde(default)]
    pub school: Vec<String>,
    /// Numéros des lignes ordinaires au nom trompeur (terminus à un lycée).
    #[serde(default)]
    pub not_school: Vec<String>,
    /// Numéros des lignes à réservation obligatoire.
    #[serde(default)]
    pub reservation: Vec<String>,
    /// Flux de plusieurs pays : on ne garde que les arrêts de France (métropole).
    #[serde(default)]
    pub france_only: bool,
    /// Trains à grande vitesse d'une autre compagnie que la SNCF.
    #[serde(default)]
    pub high_speed: bool,
    /// Nom affiché à la place du numéro du flux : `{ "Corse DSP" = "Corsica Linea" }`.
    #[serde(default)]
    pub names: BTreeMap<String, String>,
    /// Mots à remplacer dans les noms d'arrêt, dans l'ordre et sans tenir compte de la casse :
    /// `[["Bus Station", "gare routière"]]`.
    #[serde(default)]
    pub stop_words: Vec<(String, String)>,
    /// Numéros des bateaux qui traversent la mer, un bassin ou un estuaire : leur CO₂ est celui
    /// d'une navette entre îles, pas d'une navette fluviale. « * » les prend tous.
    #[serde(default)]
    pub sea: Vec<String>,
    /// Mention légale : producteur et licence.
    pub attribution: String,
    /// Réseaux vérifiés par un vrai trajet, et jour de ce trajet : `{ "TER" = "2026-12-20" }`.
    /// Les noms sont ceux de [`Feed::line_networks`]. Tout autre réseau est « au mieux ».
    #[serde(default)]
    pub verified: BTreeMap<String, NaiveDate>,
    /// Réseaux comparés au calculateur officiel, et jour de la comparaison ; mêmes noms.
    #[serde(default)]
    pub compared: BTreeMap<String, NaiveDate>,
    /// Lignes prises à bord, quand le réseau entier ne l'a pas été : identifiant de la ligne dans
    /// le paquet, et jour ou mois du trajet (« 2026-12-20 » ou « 2026-12 »).
    #[serde(default)]
    pub verified_lines: BTreeMap<String, String>,
}

/// « 2026-12-20 », ou « 2026-12 » si le jour n'est pas connu.
fn day_or_month(s: &str) -> bool {
    let day = match s.len() {
        7 => format!("{s}-01"),
        _ => s.to_owned(),
    };
    day.len() == 10 && NaiveDate::parse_from_str(&day, "%Y-%m-%d").is_ok()
}

/// Nom donné à l'Île-de-France, dont les lignes n'ont pas de réseau (Report.kt, IDFM_NETWORK).
const IDFM_NETWORK: &str = "Île-de-France";

impl Feed {
    /// Réseaux que peuvent porter les lignes de ce flux (build.rs les tire du mode à la SNCF).
    fn line_networks(&self) -> Vec<&str> {
        match self.source {
            SourceKind::Idfm => vec![IDFM_NETWORK],
            SourceKind::Sncf => vec![&self.network, "Intercités", "TGV INOUI", "OUIGO"],
            SourceKind::Regional => vec![&self.network],
        }
    }
}

impl Pack {
    /// Région que l'app n'installe qu'au premier besoin.
    pub fn on_demand(&self) -> bool {
        !self.always
    }

    /// Le paquet d'Île-de-France, qui fait foi pour les arrêts franciliens.
    pub fn is_idfm(&self) -> bool {
        self.feeds.iter().any(|f| f.source == SourceKind::Idfm)
    }

    /// Suffixe des fichiers : « fr-cvl » donne « network-cvl.sqlite ».
    pub fn suffix(&self) -> &str {
        self.id.strip_prefix("fr-").unwrap_or(&self.id)
    }
}

impl Regions {
    pub fn load(path: &Path) -> Result<Regions> {
        let text = std::fs::read_to_string(path)
            .with_context(|| format!("lecture de {}", path.display()))?;
        let mut r = Regions::parse(&text).with_context(|| path.display().to_string())?;
        let base = path.parent().unwrap_or(Path::new("."));
        for f in r.packs.iter_mut().flat_map(|p| &mut p.feeds) {
            f.file = f.file.take().map(|p| base.join(p));
        }
        Ok(r)
    }

    pub fn parse(text: &str) -> Result<Regions> {
        let r: Regions = toml::from_str(text)?;
        let mut ids = HashSet::new();
        for p in &r.packs {
            // L'identifiant entre dans des noms de fichiers et d'assets.
            ensure!(
                !p.suffix().is_empty()
                    && p.id
                        .bytes()
                        .all(|b| b.is_ascii_lowercase() || b.is_ascii_digit() || b == b'-'),
                "identifiant de paquet invalide : {:?}",
                p.id
            );
            ensure!(ids.insert(p.id.as_str()), "paquet en double : {}", p.id);
            ensure!(
                p.feeds.iter().any(|f| !f.optional),
                "{} : au moins un flux doit être obligatoire",
                p.id
            );
            ensure!(
                (0.0..=1.0).contains(&p.min_size_ratio),
                "{} : min_size_ratio entre 0 et 1",
                p.id
            );
            for d in &p.departments {
                ensure!(
                    crate::zones::departments().contains_key(d),
                    "{} : département sans contour : {d}",
                    p.id
                );
            }
            for f in &p.feeds {
                ensure!(
                    f.file.is_some()
                        || f.url.starts_with("https://")
                        || (f.url.is_empty() && !f.dataset.is_empty() && f.resource > 0),
                    "{} / {} : il faut dataset et resource, ou une url en https",
                    p.id,
                    f.name
                );
            }
        }
        // L'app ne connaît que le nom du réseau d'une ligne : vérifier « TUL » à Laon ne doit
        // pas marquer aussi « TUL » à Laval.
        let feeds = || r.packs.iter().flat_map(|p| &p.feeds);
        for f in feeds() {
            for (line, date) in &f.verified_lines {
                ensure!(
                    !line.is_empty() && day_or_month(date),
                    "{} : ligne vérifiée {line:?}, date illisible : {date:?}",
                    f.name
                );
            }
            for name in f.verified.keys().chain(f.compared.keys()) {
                ensure!(
                    !name.is_empty() && f.line_networks().contains(&name.as_str()),
                    "{} : réseau vérifié ou comparé inconnu : {name:?}",
                    f.name
                );
                let same = feeds().filter(|o| o.line_networks().contains(&name.as_str()));
                ensure!(
                    same.count() == 1,
                    "{} : plusieurs flux s'appellent {name:?}, donnez à celui-ci un nom de réseau à lui",
                    f.name
                );
            }
        }
        for p in &r.packs {
            for d in &p.depends_on {
                ensure!(ids.contains(d.as_str()), "{} dépend de {d}, inconnu", p.id);
            }
        }
        Ok(r)
    }
}

/// Correspondance simple : « ? » pour un caractère, « * » pour une suite quelconque.
pub fn matches(pattern: &str, s: &str) -> bool {
    fn go(p: &[char], s: &[char]) -> bool {
        match p.split_first() {
            None => s.is_empty(),
            Some(('*', rest)) => (0..=s.len()).any(|i| go(rest, &s[i..])),
            Some((c, rest)) => s
                .split_first()
                .is_some_and(|(x, tail)| (*c == '?' || c == x) && go(rest, tail)),
        }
    }
    go(
        &pattern.chars().collect::<Vec<_>>(),
        &s.chars().collect::<Vec<_>>(),
    )
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Le fichier du dépôt se lit et ses paquets sont là.
    #[test]
    fn regions_du_depot() {
        let r = Regions::parse(include_str!("../regions.toml")).unwrap();
        let ids: Vec<&str> = r.packs.iter().map(|p| p.id.as_str()).collect();
        for id in [
            "fr-idfm",
            "fr-trains",
            "fr-cvl",
            "fr-hdf",
            "fr-nor",
            "fr-bfc",
            "fr-ges",
            "fr-pdl",
            "fr-bre",
            "fr-naq",
            "fr-occ",
            "fr-ara",
            "fr-lyon",
            "fr-paca",
            "fr-cor",
            "fr-reu",
            "fr-mtq",
            "fr-glp",
            "fr-guf",
            "fr-myt",
            "fr-ncl",
        ] {
            assert!(ids.contains(&id), "{id}");
        }
        assert!(r.packs.iter().any(|p| p.required));
        // L'app V2.5 a un seul socle, les trains (CarboData.BASE).
        let base: Vec<&str> = (r.packs.iter().filter(|p| p.always))
            .map(|p| p.id.as_str())
            .collect();
        assert_eq!(base, ["fr-trains"]);
    }

    #[test]
    fn regions_invalides() {
        let feed = "[[pack.feed]]\nname='x'\nsource='regional'\nfile='x.zip'\nattribution='x'\n";
        let ok = format!("[[pack]]\nid='fr-x'\nname='X'\n{feed}");
        Regions::parse(&ok).unwrap();
        Regions::parse(&ok.replace("file='x.zip'", "url='https://x.example/a'")).unwrap();
        for bad in [
            ok.replace("file='x.zip'", "url='http://x.example/a'"),
            ok.replace("fr-x", "../x"),
            ok.replace("name='X'", "name='X'\ndepends_on=['fr-y']"),
            ok.replace("name='X'", "name='X'\ndepartments=['99']"),
            ok.replace("file='x.zip'\n", ""),
            ok.replace("file=", "optional=true\nfile="),
            ok.replace("file=", "fichier=1\nfile="),
            format!("{ok}{ok}"),
        ] {
            assert!(Regions::parse(&bad).is_err(), "accepté :\n{bad}");
        }
    }

    #[test]
    fn reseaux_verifies() {
        let feed = |network: &str, verified: &str| {
            format!(
                "[[pack.feed]]\nname='x'\nnetwork='{network}'\nsource='regional'\nfile='x.zip'\nattribution='x'\n{verified}\n"
            )
        };
        let packs = |a: &str, b: &str| {
            Regions::parse(&format!(
                "[[pack]]\nid='fr-a'\nname='A'\n{a}[[pack]]\nid='fr-b'\nname='B'\n{b}"
            ))
        };
        let tul = "verified={'TUL'='2026-12-20'}";
        let r = packs(&feed("TUL", tul), &feed("TBM", "")).unwrap();
        assert_eq!(
            r.packs[0].feeds[0].verified["TUL"].to_string(),
            "2026-12-20"
        );
        assert!(r.packs[1].feeds[0].verified.is_empty());
        // Un réseau comparé n'est pas vérifié pour autant, et suit les mêmes règles.
        let compared = "compared={'TUL'='2026-12-26'}";
        let r = packs(&feed("TUL", compared), &feed("TBM", "")).unwrap();
        let f = &r.packs[0].feeds[0];
        assert_eq!(f.compared["TUL"].to_string(), "2026-12-26");
        assert!(f.verified.is_empty());
        assert!(packs(&feed("TUL", compared), &feed("TUL", "")).is_err());
        assert!(packs(&feed("TBM", compared), &feed("X", "")).is_err());
        // Lignes prises à bord : jour ou mois.
        for (date, ok) in [
            ("2026-12-20", true),
            ("2026-12", true),
            ("2026-13", false),
            ("2026", false),
            ("décembre", false),
        ] {
            let lines = format!("verified_lines={{'IDFM:C01727'='{date}'}}");
            assert_eq!(
                packs(&feed("TUL", &lines), &feed("X", "")).is_ok(),
                ok,
                "{date}"
            );
        }
        // Même nom ailleurs, réseau d'un autre flux, date illisible.
        assert!(packs(&feed("TUL", tul), &feed("TUL", "")).is_err());
        assert!(packs(&feed("TBM", tul), &feed("X", "")).is_err());
        assert!(packs(&feed("TUL", "verified={'TUL'='oui'}"), &feed("X", "")).is_err());
    }

    #[test]
    fn motifs() {
        assert!(matches("3??", "312"));
        assert!(!matches("3??", "3"));
        assert!(matches("D*", "D"));
        assert!(matches("D*", "D12"));
        assert!(!matches("D*", "1D"));
    }
}
