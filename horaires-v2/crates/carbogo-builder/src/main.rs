//! `carbogo-builder` : GTFS IDFM -> paquets de données CarboGo.
//!
//! ```text
//! carbogo-builder --gtfs IDFM-gtfs.zip --out out/ [--start 2026-12-14] [--days 14]
//! ```
//!
//! Produit dans `out/` : `network.sqlite`, `timetable.bin` (tous les modes,
//! tous les bus), leurs versions compressées `.zst`, `manifest.json`
//! et `rapport.md` (mesures de l'étape 1).
//!
//! ```text
//! carbogo-builder packs --out out/ [--only fr-trains,fr-cvl] [--previous manifest.json]
//! ```
//!
//! Construit les paquets régionaux de la V2 décrits par `regions.toml`, avec un
//! manifeste commun, `rapport.md` et `alertes.txt` (vide si tout va bien).

use anyhow::{Context, Result};
use chrono::NaiveDate;
use clap::{Parser, Subcommand};
use std::path::PathBuf;

#[derive(Parser)]
#[command(
    version,
    about = "Compile un GTFS (IDFM) en paquets de données CarboGo",
    args_conflicts_with_subcommands = true,
    subcommand_negates_reqs = true
)]
struct Args {
    #[command(subcommand)]
    command: Option<Cmd>,
    /// Archive GTFS (.zip) ou dossier décompressé
    #[arg(long, required = true)]
    gtfs: Option<PathBuf>,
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

#[derive(Subcommand)]
enum Cmd {
    /// Construit les paquets régionaux de la V2 et leur manifeste
    Packs {
        /// Description des paquets et de leurs flux
        #[arg(long, default_value = "crates/carbogo-builder/regions.toml")]
        regions: PathBuf,
        /// Dossier de sortie
        #[arg(long, default_value = "out")]
        out: PathBuf,
        /// Dossier des GTFS téléchargés
        #[arg(long, default_value = "gtfs-cache")]
        cache: PathBuf,
        /// Premier jour de service (AAAA-MM-JJ), aujourd'hui par défaut
        #[arg(long)]
        start: Option<NaiveDate>,
        /// Nombre de jours de service conservés (1 à 32)
        #[arg(long, default_value_t = 14, value_parser = clap::value_parser!(u32).range(1..=32))]
        days: u32,
        /// Niveau de compression zstd des paquets publiés
        #[arg(long, default_value_t = 19)]
        zstd_level: i32,
        /// Paquets à construire, séparés par des virgules (tous par défaut)
        #[arg(long, value_delimiter = ',')]
        only: Vec<String>,
        /// Manifeste déjà publié : ses paquets remplacent ceux qui échouent
        #[arg(long)]
        previous: Option<PathBuf>,
        /// Dossier des CSV de validations IDFM, pour l'affluence estimée
        #[arg(long)]
        validations: Option<PathBuf>,
    },
}

fn today() -> NaiveDate {
    chrono::Local::now().date_naive()
}

fn main() -> Result<()> {
    let a = Args::parse();
    if let Some(Cmd::Packs {
        regions,
        out,
        cache,
        start,
        days,
        zstd_level,
        only,
        previous,
        validations,
    }) = a.command
    {
        let r = carbogo_builder::packs::run(&carbogo_builder::packs::PackOptions {
            regions,
            out,
            cache,
            start: start.unwrap_or_else(today),
            days,
            zstd_level,
            only,
            previous,
            validations,
        })?;
        for a in &r.alerts {
            eprintln!("ALERTE : {a}");
        }
        eprintln!("{} paquet(s) au manifeste", r.manifest.packs.len());
        return Ok(());
    }
    carbogo_builder::run(&carbogo_builder::Options {
        gtfs: a.gtfs.context("--gtfs manquant")?,
        out: a.out,
        start: a.start.unwrap_or_else(today),
        days: a.days,
        zstd_level: a.zstd_level,
        validations: a.validations,
    })?;
    Ok(())
}
