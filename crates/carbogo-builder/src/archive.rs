//! Téléchargement des GTFS depuis l'archive de transport.data.gouv.fr.
//!
//! L'archive garde les versions précédentes de chaque flux : si la dernière est
//! illisible, on revient à celle d'avant. Les transferts passent par `curl`, présent
//! sur les machines de GitHub Actions, avec ses reprises et ses délais.

use anyhow::{Context, Result, bail, ensure};
use serde_json::Value;
use std::path::{Path, PathBuf};
use std::process::Command;

const API: &str = "https://transport.data.gouv.fr/api/datasets/";
/// Seul hôte d'où l'on accepte un fichier, quoi que réponde l'API.
const ARCHIVE: &str =
    "https://transport-data-gouv-fr-resource-history-prod.cellar-c2.services.clever-cloud.com/";

/// Début de l'adresse stable d'un fichier sur data.gouv.fr, seule admise en secours.
const STABLE: &str = "https://www.data.gouv.fr/api/1/datasets/r/";

/// Une version archivée d'un flux.
#[derive(Debug, Clone, PartialEq)]
pub struct Version {
    pub url: String,
    /// Date de dépôt dans l'archive (ISO 8601).
    pub date: String,
}

/// Versions archivées d'une ressource GTFS, de la plus récente à la plus ancienne.
pub fn versions(dataset: &Value, resource: u64) -> Vec<Version> {
    let mut v: Vec<Version> = dataset["history"]
        .as_array()
        .into_iter()
        .flatten()
        .filter(|h| h["resource_id"].as_u64() == Some(resource) && h["payload"]["format"] == "GTFS")
        .filter_map(|h| {
            Some(Version {
                url: h["payload"]["permanent_url"].as_str()?.to_string(),
                date: h["inserted_at"].as_str()?.to_string(),
            })
        })
        .filter(|v| v.url.starts_with(ARCHIVE))
        .collect();
    v.sort_by(|a, b| b.date.cmp(&a.date));
    v
}

/// Adresse stable d'une ressource GTFS toujours présente dans le jeu de données.
///
/// L'API ne montre que les derniers dépôts du jeu, toutes ressources confondues : un GTFS
/// qui ne change pas en sort quand un autre fichier du jeu est redéposé chaque jour.
pub fn stable_url(dataset: &Value, resource: u64) -> Option<String> {
    dataset["resources"]
        .as_array()?
        .iter()
        .find(|r| r["id"].as_u64() == Some(resource) && r["format"] == "GTFS")?["url"]
        .as_str()
        .filter(|u| u.starts_with(STABLE))
        .map(str::to_string)
}

/// Où prendre un flux.
pub enum Source {
    Archive(Vec<Version>),
    /// Plus rien dans l'archive, mais le producteur publie toujours le fichier.
    Stable(String),
}

fn curl(url: &str, out: &Path) -> Result<()> {
    let status = Command::new("curl")
        .args(["-fsSL", "--proto", "=https", "--proto-redir", "=https"])
        // Certains serveurs coupent une partie des connexions : on reprend dans tous les cas.
        .args([
            "--retry",
            "6",
            "--retry-all-errors",
            "--connect-timeout",
            "30",
        ])
        // Un transfert qui se traîne à moins de 1 ko/s pendant une minute est coupé.
        .args(["--speed-limit", "1000", "--speed-time", "60"])
        .arg("-o")
        .arg(out)
        .arg("--")
        .arg(url)
        .status()
        .context("lancement de curl")?;
    ensure!(status.success(), "téléchargement de {url} : {status}");
    Ok(())
}

/// Demande à l'API les versions archivées d'un flux, à défaut son adresse stable.
pub fn list(dataset: &str, resource: u64, cache: &Path) -> Result<Source> {
    ensure!(
        dataset.bytes().all(|b| b.is_ascii_alphanumeric()),
        "identifiant de jeu de données invalide : {dataset}"
    );
    std::fs::create_dir_all(cache)?;
    let path = cache.join(format!("{dataset}.json"));
    curl(&format!("{API}{dataset}"), &path)?;
    let d: Value = serde_json::from_slice(&std::fs::read(&path)?)
        .with_context(|| format!("réponse illisible pour le jeu {dataset}"))?;
    let v = versions(&d, resource);
    if v.is_empty() {
        if let Some(url) = stable_url(&d, resource) {
            return Ok(Source::Stable(url));
        }
        bail!(
            "ressource {resource} absente de l'archive du jeu {dataset} : le producteur l'a sans doute remplacée, mettre regions.toml à jour"
        );
    }
    Ok(Source::Archive(v))
}

/// Télécharge une version, ou la reprend du cache.
pub fn fetch(v: &Version, cache: &Path) -> Result<PathBuf> {
    let name = v.url.rsplit('/').next().unwrap_or_default();
    ensure!(
        // Certains producteurs nomment leur zip « .gtfs ».
        (name.ends_with(".zip") || name.ends_with(".gtfs"))
            && name
                .bytes()
                .all(|b| b.is_ascii_alphanumeric() || b == b'.' || b == b'-'),
        "nom de fichier inattendu : {}",
        v.url
    );
    let path = cache.join(name);
    if !path.exists() {
        // Écrit à côté puis renommé : un transfert coupé ne reste pas dans le cache.
        let part = cache.join(format!("{name}.part"));
        curl(&v.url, &part)?;
        std::fs::rename(&part, &path)?;
    }
    Ok(path)
}

/// Télécharge un GTFS chez son producteur. Toujours à neuf : l'adresse ne change pas
/// d'une version à l'autre.
pub fn fetch_url(url: &str, cache: &Path) -> Result<PathBuf> {
    std::fs::create_dir_all(cache)?;
    let name: String = url
        .trim_start_matches("https://")
        .chars()
        .map(|c| if c.is_ascii_alphanumeric() { c } else { '-' })
        .collect();
    let path = cache.join(format!("{name}.zip"));
    let part = cache.join(format!("{name}.part"));
    curl(url, &part)?;
    std::fs::rename(&part, &path)?;
    Ok(path)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn versions_triees_et_filtrees() {
        let h = |id: u64, format: &str, date: &str, url: &str| {
            serde_json::json!({"resource_id": id, "inserted_at": date,
                "payload": {"format": format, "permanent_url": url}})
        };
        let u = |n: &str| format!("{ARCHIVE}7/{n}.zip");
        let d = serde_json::json!({"history": [
            h(7, "GTFS", "2026-12-01T00:00:00Z", &u("a")),
            h(7, "GTFS", "2026-12-20T00:00:00Z", &u("b")),
            h(8, "GTFS", "2026-12-21T00:00:00Z", &u("c")),
            h(7, "NeTEx", "2026-12-21T00:00:00Z", &u("d")),
            h(7, "GTFS", "2026-12-22T00:00:00Z", "https://ailleurs.example/e.zip"),
        ]});
        let urls: Vec<String> = versions(&d, 7).into_iter().map(|v| v.url).collect();
        assert_eq!(urls, [u("b"), u("a")]);
        assert!(versions(&serde_json::json!({}), 7).is_empty());
    }

    #[test]
    fn adresse_stable_si_le_gtfs_est_toujours_publie() {
        let r = |id: u64, format: &str, url: &str| serde_json::json!({"id": id, "format": format, "url": url});
        let d = serde_json::json!({"resources": [
            r(1, "NeTEx", &format!("{STABLE}a")),
            r(2, "GTFS", &format!("{STABLE}b")),
            r(3, "GTFS", "https://ailleurs.example/c.zip"),
        ]});
        assert_eq!(stable_url(&d, 2), Some(format!("{STABLE}b")));
        assert_eq!(stable_url(&d, 1), None);
        assert_eq!(stable_url(&d, 3), None);
        // Ressource remplacée par le producteur : il faut toujours corriger regions.toml.
        assert_eq!(stable_url(&d, 4), None);
    }
}
