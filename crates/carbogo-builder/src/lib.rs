//! Bibliothèque de `carbogo-builder` : GTFS -> paquets de données CarboGo.

pub mod archive;
pub mod build;
pub mod classify;
pub mod communes;
pub mod exits;
pub mod gtfs;
pub mod network;
pub mod packs;
pub mod regions;
pub mod report;
pub mod traces;
pub mod validations;
pub mod zones;

use anyhow::{Context, Result};
use chrono::NaiveDate;
use sha2::{Digest, Sha256};
use std::path::{Path, PathBuf};
use std::time::Instant;

/// Format des paquets. À augmenter à chaque changement de la base réseau ou du
/// paquet horaires que les versions déjà installées de l'app ne savent pas lire :
/// les paquets sont publiés par format (release `donnees-v<format>`), et l'app
/// n'accepte que le sien (`CarboData.FORMAT`).
///
/// Format 2 (audit C13-C43) : paquet horaires version 2 (restrictions de montée et
/// de descente, identifiant de génération), heures arrondies prudemment,
/// `meta.dataset_id` et `meta.navigo_zones` dans la base réseau.
pub const DATA_FORMAT: u32 = 2;

/// Options de construction.
pub struct Options {
    pub gtfs: PathBuf,
    pub out: PathBuf,
    pub start: NaiveDate,
    pub days: u32,
    pub zstd_level: i32,
    /// Dossier des CSV de validations IDFM (affluence) ; sans lui, pas d'affluence.
    pub validations: Option<PathBuf>,
}

/// Construit tous les paquets dans `opts.out` et renvoie le modèle produit.
pub fn run(opts: &Options) -> Result<build::Model> {
    let t0 = Instant::now();
    let start = opts.start;
    let window = build::Window {
        start,
        days: opts.days,
    };

    eprintln!("Lecture du GTFS {}…", opts.gtfs.display());
    let g = gtfs::Gtfs::load(&opts.gtfs)?;
    eprintln!(
        "  {} lignes, {} arrêts, {} courses, {} horaires ({:.1} s)",
        g.routes.len(),
        g.stops.len(),
        g.trips.len(),
        g.stop_times.len(),
        t0.elapsed().as_secs_f64()
    );

    eprintln!(
        "Construction des paquets du {start} sur {} jours…",
        opts.days
    );
    let mut model = build::build(&g, window);
    let dataset_id = dataset_id(&model);
    model.timetable.dataset_id = dataset_id;

    // Tout est écrit dans un dossier temporaire, vérifié, puis déplacé dans
    // `opts.out` (manifeste en dernier) : un échec ne laisse pas de paquet mêlé.
    std::fs::create_dir_all(&opts.out)?;
    let final_out = opts.out.clone();
    let tmp_out = opts
        .out
        .join(format!(".construction-{}", std::process::id()));
    if tmp_out.exists() {
        std::fs::remove_dir_all(&tmp_out)?;
    }
    std::fs::create_dir_all(&tmp_out)?;
    let result = write_all(opts, &g, &model, window, dataset_id, &tmp_out, t0);
    if result.is_err() {
        let _ = std::fs::remove_dir_all(&tmp_out);
    }
    result?;
    for name in [
        "network.sqlite",
        "timetable.bin",
        "network.sqlite.zst",
        "timetable.bin.zst",
        "rapport.md",
        "manifest.json",
    ] {
        std::fs::rename(tmp_out.join(name), final_out.join(name))?;
    }
    std::fs::remove_dir_all(&tmp_out)?;
    eprintln!(
        "Terminé en {:.1} s. Rapport : {}",
        t0.elapsed().as_secs_f64(),
        final_out.join("rapport.md").display()
    );
    Ok(model)
}

/// Identifiant de génération : empreinte du paquet horaires et des
/// identifiants de gares et de lignes, commune aux deux fichiers et au manifeste.
pub fn dataset_id(m: &build::Model) -> u64 {
    let mut tt = m.timetable.clone();
    tt.dataset_id = 0;
    let mut h = Sha256::new();
    h.update(tt.to_bytes());
    for s in &m.stations {
        h.update(s.stop_id.as_bytes());
        h.update([0]);
        h.update(s.city.as_bytes());
        h.update([0]);
    }
    for l in &m.lines {
        h.update(l.line_id.as_bytes());
        h.update([0]);
    }
    for (trip, sources) in m.trip_sources.iter().enumerate() {
        for (id, days) in sources {
            h.update((trip as u32).to_le_bytes());
            h.update(days.to_le_bytes());
            h.update(id.as_bytes());
            h.update([0]);
        }
    }
    let d = h.finalize();
    let id = u64::from_le_bytes(d[..8].try_into().unwrap());
    id.max(1)
}

#[allow(clippy::too_many_arguments)]
fn write_all(
    opts: &Options,
    g: &gtfs::Gtfs,
    model: &build::Model,
    window: build::Window,
    dataset_id: u64,
    out: &Path,
    t0: Instant,
) -> Result<()> {
    let start = window.start;
    let generated = chrono::Utc::now().to_rfc3339_opts(chrono::SecondsFormat::Secs, true);
    let version = format!("{}-{}", start.format("%Y%m%d"), opts.days);
    let meta = base_meta(
        &version,
        start,
        opts.days,
        "Île-de-France Mobilités, GTFS, Licence Mobilités",
        DATA_FORMAT,
        dataset_id,
        model,
    );

    let crowd = match &opts.validations {
        Some(dir) => {
            let c = validations::load(dir)?;
            eprintln!(
                "  Affluence : {} zones de correspondance, du {:?} au {:?}, seuils {:?} entrées/h",
                c.stations.len(),
                c.first_day,
                c.last_day,
                c.thresholds
            );
            Some(c)
        }
        None => None,
    };
    let names = ["network.sqlite", "timetable.bin"].map(String::from);
    let files = write_files(out, &names, g, model, meta, crowd.as_ref(), opts.zstd_level)?;
    let manifest = serde_json::json!({
        "format": DATA_FORMAT,
        "dataset_id": format!("{dataset_id:016x}"),
        "version": version,
        "generated_at": generated,
        "service_start": start.to_string(),
        "service_days": opts.days,
        "attribution": "Contient des informations du GTFS d'Île-de-France Mobilités (https://transport.data.gouv.fr/datasets/reseau-urbain-et-interurbain-dile-de-france-mobilites), mises à disposition aux conditions de la Licence Mobilités (https://data.grandlyon.com/portail/fr/assets/licences/Licence_mobilit%C3%A9s_V_02_2021.pdf)",
        "files": files,
    });
    std::fs::write(
        out.join("manifest.json"),
        serde_json::to_string_pretty(&manifest)? + "\n",
    )?;

    let mut rapport = report::render(g, model, window, &files, t0.elapsed());
    rapport.push_str(&report::diagnostics(g, model));
    rapport.push_str(&report::crowd(model, crowd.as_ref()));
    std::fs::write(out.join("rapport.md"), &rapport)?;
    Ok(())
}

/// Table `meta` commune à tous les paquets.
pub(crate) fn base_meta(
    version: &str,
    start: NaiveDate,
    days: u32,
    source: &str,
    format: u32,
    dataset_id: u64,
    model: &build::Model,
) -> Vec<(&'static str, String)> {
    vec![
        ("version", version.to_string()),
        (
            "generated_at",
            chrono::Utc::now().to_rfc3339_opts(chrono::SecondsFormat::Secs, true),
        ),
        ("service_start", start.to_string()),
        ("service_days", days.to_string()),
        ("source", source.to_string()),
        ("format", format.to_string()),
        ("dataset_id", format!("{dataset_id:016x}")),
        (
            "navigo_zones",
            if model.navigo_zones_known {
                "renseignées"
            } else {
                "absentes"
            }
            .to_string(),
        ),
    ]
}

/// Écrit la base réseau et le paquet horaires dans `out`, les relit pour les
/// vérifier, puis les compresse. `names` : base réseau, paquet horaires.
pub(crate) fn write_files(
    out: &Path,
    names: &[String; 2],
    g: &gtfs::Gtfs,
    model: &build::Model,
    mut meta: Vec<(&'static str, String)>,
    crowd: Option<&validations::CrowdData>,
    zstd_level: i32,
) -> Result<[FileInfo; 2]> {
    if let Some(c) = crowd {
        meta.push((
            "crowd_source",
            "Île-de-France Mobilités, validations sur le réseau ferré".to_string(),
        ));
        if let (Some(a), Some(b)) = (c.first_day, c.last_day) {
            meta.push(("crowd_period", format!("{a}/{b}")));
        }
    }
    let net = out.join(&names[0]);
    network::write(&net, g, model, &meta, crowd)?;
    let tt = out.join(&names[1]);
    std::fs::write(&tt, model.timetable.to_bytes())?;

    // Vérifie que le paquet se relit (vérification complète) et que la base réseau
    // est intègre et cohérente avec lui avant toute publication.
    let bytes = carbogo_raptor::format::AlignedBytes::new(&std::fs::read(&tt)?);
    let timetable = carbogo_raptor::Timetable::from_bytes_checked(bytes.as_bytes())
        .with_context(|| format!("relecture de {}", tt.display()))?;
    network::check(&net, &timetable)
        .with_context(|| format!("vérification de {}", net.display()))?;
    Ok([compress(&net, zstd_level)?, compress(&tt, zstd_level)?])
}

#[derive(Debug, serde::Serialize, serde::Deserialize, Clone)]
pub struct FileInfo {
    pub name: String,
    pub size: u64,
    pub compressed_name: String,
    pub compressed_size: u64,
    /// Empreinte du fichier décompressé, vérifiée par l'app après décompression.
    pub sha256: String,
    pub compressed_sha256: String,
}

fn compress(path: &Path, level: i32) -> Result<FileInfo> {
    let data = std::fs::read(path)?;
    let z = zstd::encode_all(&data[..], level)?;
    let zpath = PathBuf::from(format!("{}.zst", path.display()));
    std::fs::write(&zpath, &z)?;
    let name = path.file_name().unwrap().to_string_lossy().to_string();
    Ok(FileInfo {
        compressed_name: format!("{name}.zst"),
        name,
        size: data.len() as u64,
        compressed_size: z.len() as u64,
        sha256: hex::encode(Sha256::digest(&data)),
        compressed_sha256: hex::encode(Sha256::digest(&z)),
    })
}
