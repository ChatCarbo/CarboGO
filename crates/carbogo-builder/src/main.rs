//! `carbogo-builder` : GTFS IDFM -> paquets de données CarboGo.
//!
//! ```text
//! carbogo-builder --gtfs IDFM-gtfs.zip --out out/ [--start 2026-12-14] [--days 14]
//! ```
//!
//! Produit dans `out/` : `network.sqlite`, `timetable.bin` (tous les modes,
//! tous les bus), leurs versions compressées `.zst`, `manifest.json`
//! et `rapport.md` (mesures de l'étape 1).

use anyhow::Result;
use chrono::NaiveDate;
use clap::Parser;
use std::path::PathBuf;

#[derive(Parser)]
#[command(
    version,
    about = "Compile un GTFS (IDFM) en paquets de données CarboGo"
)]
struct Args {
    /// Archive GTFS (.zip) ou dossier décompressé
    #[arg(long)]
    gtfs: PathBuf,
    /// Dossier de sortie
    #[arg(long, default_value = "out")]
    out: PathBuf,
    /// Premier jour de service (AAAA-MM-JJ), aujourd'hui par défaut
    #[arg(long)]
    start: Option<NaiveDate>,
    /// Nombre de jours de service conservés (1 à 32)
    #[arg(long, default_value_t = 14, value_parser = clap::value_parser!(u32).range(1..=32))]
    days: u32,
    /// Niveau de compression zstd des paquets publiés
    #[arg(long, default_value_t = 19)]
    zstd_level: i32,
    /// Dossier des CSV de validations IDFM, pour l'affluence estimée
    #[arg(long)]
    validations: Option<PathBuf>,
}

fn main() -> Result<()> {
    let a = Args::parse();
    carbogo_builder::run(&carbogo_builder::Options {
        gtfs: a.gtfs,
        out: a.out,
        start: a.start.unwrap_or_else(|| chrono::Local::now().date_naive()),
        days: a.days,
        zstd_level: a.zstd_level,
        validations: a.validations,
    })?;
    Ok(())
}
