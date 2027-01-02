//! Construction de tous les paquets de `regions.toml` et du manifeste commun.
//!
//! Chaque paquet est construit l'un après l'autre. Un échec n'arrête pas les autres :
//! le paquet précédent reste au manifeste tant qu'il est valable, et une alerte est
//! écrite dans `alertes.txt`. Le manifeste est écrit une seule fois, à la fin.

use crate::classify::{HIGH_SPEED, SchoolHint, SourceKind, is_on_demand_name, school_hint};
use crate::gtfs::{Gtfs, Route};
use crate::regions::{Feed, Pack, Regions, matches};
use crate::{FileInfo, archive, build, report, validations, zones};
use anyhow::{Context, Result, bail, ensure};
use chrono::{Datelike, Days, NaiveDate, Weekday};
use serde::{Deserialize, Serialize};
use std::collections::BTreeMap;
use std::path::{Path, PathBuf};
use std::time::Instant;

/// Format des fichiers des paquets V2 : modes Intercités et Autocar, réseau et
/// réservation des lignes, numéros de train. L'app V1 ne lit que le
/// format 2 (`DATA_FORMAT`), qui reste celui de `--gtfs`.
pub const PACK_FORMAT: u32 = 3;
/// Version de la structure de `manifest.json`.
pub const SCHEMA_VERSION: u32 = 2;
/// Où l'app trouve le temps réel de chaque réseau hors Île-de-France. Dans le manifeste, pour
/// suivre un réseau qui change d'adresse sans publier une nouvelle version de l'app.
const REALTIME: &str = include_str!("../temps-reel.json");
/// Un paquet repris de la semaine d'avant déclenche une alerte s'il lui reste moins de
/// jours que cela.
const ALERT_DAYS: i64 = 7;
/// Un réseau dont les horaires sont finis garde ses arrêts et ses lignes pendant ce temps : il en
/// publie en général d'autres peu après.
const ENDED_DAYS: i64 = 60;
/// Versions archivées essayées avant d'abandonner un flux.
const MAX_VERSIONS: usize = 3;

pub struct PackOptions {
    pub regions: PathBuf,
    pub out: PathBuf,
    /// Dossier des GTFS téléchargés.
    pub cache: PathBuf,
    pub start: NaiveDate,
    pub days: u32,
    pub zstd_level: i32,
    /// Paquets à construire ; vide = tous. Les autres sont repris du manifeste précédent.
    pub only: Vec<String>,
    /// Manifeste déjà publié.
    pub previous: Option<PathBuf>,
    pub validations: Option<PathBuf>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct Manifest {
    pub version: String,
    pub schema_version: u32,
    pub generated_at: String,
    pub packs: Vec<PackEntry>,
    /// `temps-reel.json` tel quel ; absent des manifestes d'avant le 26/12/2026.
    #[serde(default)]
    pub realtime: serde_json::Value,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct PackEntry {
    pub id: String,
    pub name: String,
    pub required: bool,
    #[serde(default, skip_serializing_if = "Vec::is_empty")]
    pub depends_on: Vec<String>,
    pub format: u32,
    pub version: String,
    pub dataset_id: String,
    /// Premier et dernier jours couverts, compris.
    pub valid_from: NaiveDate,
    pub valid_until: NaiveDate,
    pub files: PackFiles,
    /// Arrêts du paquet `required`. À part des autres : l'app V2 prend pour une région à
    /// ajouter tout paquet qui a `files.stops`, et ne mettrait plus celui-ci à jour.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub stops: Option<FileInfo>,
    /// Taille à télécharger (fichiers compressés).
    pub size_bytes: u64,
    pub attribution: Vec<String>,
    /// Réseaux vérifiés par un vrai trajet, et jour de ce trajet ; les autres sont « au mieux ».
    #[serde(default, skip_serializing_if = "BTreeMap::is_empty")]
    pub verified: BTreeMap<String, NaiveDate>,
    /// Réseaux dont des trajets ont été comparés au calculateur officiel, et jour de la comparaison.
    #[serde(default, skip_serializing_if = "BTreeMap::is_empty")]
    pub compared: BTreeMap<String, NaiveDate>,
    /// Lignes prises à bord : identifiant, et jour ou mois du trajet.
    #[serde(default, skip_serializing_if = "BTreeMap::is_empty")]
    pub verified_lines: BTreeMap<String, String>,
    /// Réseaux dont les horaires publiés s'arrêtent avant la fin du paquet, et leur dernier jour.
    #[serde(default, skip_serializing_if = "BTreeMap::is_empty")]
    pub ended: BTreeMap<String, NaiveDate>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct PackFiles {
    pub network: FileInfo,
    pub timetable: FileInfo,
    /// Liste des arrêts d'une région installée au besoin ; absente du socle, et rangée dans
    /// `PackEntry::stops` pour le paquet `required`.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub stops: Option<FileInfo>,
}

/// Bilan d'un passage.
pub struct Outcome {
    pub manifest: Manifest,
    pub alerts: Vec<String>,
}

pub fn run(opts: &PackOptions) -> Result<Outcome> {
    let regions = Regions::load(&opts.regions)?;
    for id in &opts.only {
        ensure!(
            regions.packs.iter().any(|p| &p.id == id),
            "paquet inconnu : {id}"
        );
    }
    let previous: Option<Manifest> = match &opts.previous {
        None => None,
        Some(p) => {
            let m: Manifest = serde_json::from_slice(
                &std::fs::read(p).with_context(|| format!("lecture de {}", p.display()))?,
            )
            .with_context(|| format!("manifeste précédent {}", p.display()))?;
            ensure!(
                m.schema_version == SCHEMA_VERSION,
                "manifeste précédent de structure {}",
                m.schema_version
            );
            Some(m)
        }
    };
    std::fs::create_dir_all(&opts.out)?;
    let mut alerts = Vec::new();
    let mut report = String::from("# Paquets régionaux CarboGO\n\n");
    let mut details = String::new();
    let mut entries = Vec::new();
    for pack in &regions.packs {
        let old = previous
            .as_ref()
            .and_then(|m| m.packs.iter().find(|e| e.id == pack.id))
            // Un format que la nouvelle app ne lit pas ne sert à rien.
            .filter(|e| e.format == PACK_FORMAT);
        let selected = opts.only.is_empty() || opts.only.contains(&pack.id);
        let result = selected.then(|| {
            eprintln!("== {} ({})", pack.id, pack.name);
            build_pack(pack, opts, old, &mut alerts)
        });
        let line = match result {
            Some(Ok((entry, text))) => {
                let line = format!(
                    "construit, {:.2} Mo, du {} au {}",
                    entry.size_bytes as f64 / 1_048_576.0,
                    entry.valid_from,
                    entry.valid_until
                );
                details.push_str(&text);
                entries.push(entry);
                line
            }
            failed_or_skipped => {
                if let Some(Err(e)) = &failed_or_skipped {
                    alerts.push(format!("{} : construction échouée : {e:#}", pack.id));
                }
                let failed = failed_or_skipped.is_some();
                match fallback(old, opts.start) {
                    Some((entry, left)) => {
                        if left < ALERT_DAYS {
                            alerts.push(format!(
                                "{} : le paquet précédent n'est plus valable que {left} jour(s)",
                                pack.id
                            ));
                        }
                        let line = format!("paquet précédent gardé, {left} jour(s) restants");
                        entries.push(entry);
                        line
                    }
                    None if failed && (pack.required || pack.always) => {
                        write_alerts(&opts.out, &alerts)?;
                        bail!(
                            "{} est indispensable et n'a ni nouvelle version ni version précédente valable : {}",
                            pack.id,
                            alerts.join(" ; ")
                        );
                    }
                    None => {
                        if old.is_some() {
                            alerts.push(format!("{} : expiré, retiré du manifeste", pack.id));
                        }
                        if failed { "échec" } else { "non demandé" }.to_string()
                    }
                }
            }
        };
        report.push_str(&format!("- `{}` : {line}.\n", pack.id));
    }
    for e in &entries {
        for d in &e.depends_on {
            if !entries.iter().any(|x| &x.id == d) {
                alerts.push(format!("{} dépend de {d}, absent du manifeste", e.id));
            }
        }
    }
    let manifest = Manifest {
        version: opts.start.format("%Y.%m.%d").to_string(),
        schema_version: SCHEMA_VERSION,
        generated_at: chrono::Utc::now().to_rfc3339_opts(chrono::SecondsFormat::Secs, true),
        packs: entries,
        realtime: serde_json::from_str(REALTIME).context("temps-reel.json")?,
    };
    if !alerts.is_empty() {
        report.push_str("\n## Alertes\n\n");
        for a in &alerts {
            report.push_str(&format!("- {a}\n"));
        }
    }
    report.push_str(&details);
    std::fs::write(opts.out.join("rapport.md"), report)?;
    write_alerts(&opts.out, &alerts)?;
    // En dernier : il ne désigne que des fichiers déjà écrits.
    std::fs::write(
        opts.out.join("manifest.json"),
        serde_json::to_string_pretty(&manifest)? + "\n",
    )?;
    Ok(Outcome { manifest, alerts })
}

fn write_alerts(out: &Path, alerts: &[String]) -> Result<()> {
    let text: String = alerts
        .iter()
        // Une alerte par ligne, quoi que contienne le message d'erreur.
        .map(|a| a.replace(['\n', '\r'], " ") + "\n")
        .collect();
    Ok(std::fs::write(out.join("alertes.txt"), text)?)
}

/// Paquet précédent encore valable, avec le nombre de jours qui lui restent.
fn fallback(old: Option<&PackEntry>, today: NaiveDate) -> Option<(PackEntry, i64)> {
    let left = (old?.valid_until - today).num_days() + 1;
    (left > 0).then(|| (old.unwrap().clone(), left))
}

/// Types GTFS étendus : autobus scolaire, et transport à la demande.
const SCHOOL_BUS: u32 = 712;
const ON_DEMAND_BUS: u32 = 715;

/// Flux prêt à fusionner, avec la version retenue pour le rapport.
struct Loaded {
    gtfs: Gtfs,
    version: String,
    last_day: NaiveDate,
}

/// Flux lisible, mais dont le dernier jour est passé.
#[derive(Debug)]
struct Expired {
    path: PathBuf,
    version: String,
    last_day: NaiveDate,
}

impl std::fmt::Display for Expired {
    fn fmt(&self, f: &mut std::fmt::Formatter) -> std::fmt::Result {
        write!(f, "flux expiré depuis le {}", self.last_day)
    }
}

impl std::error::Error for Expired {}

/// Le flux, ou, pour un réseau dont les horaires sont finis depuis peu, ses arrêts et ses lignes sans course.
fn load_feed(feed: &Feed, opts: &PackOptions, alerts: &mut Vec<String>) -> Result<Loaded> {
    let e = match load_current(feed, opts, alerts) {
        Ok(l) => return Ok(l),
        Err(e) => e,
    };
    match e.downcast_ref::<Expired>() {
        Some(x)
            if feed.source == SourceKind::Regional
                && (opts.start - x.last_day).num_days() <= ENDED_DAYS =>
        {
            read_feed(feed, &x.path, x.version.clone(), opts, true)
        }
        _ => Err(e),
    }
}

fn load_current(feed: &Feed, opts: &PackOptions, alerts: &mut Vec<String>) -> Result<Loaded> {
    if let Some(f) = &feed.file {
        return read_feed(feed, f, "fichier local".into(), opts, false);
    }
    if !feed.url.is_empty() {
        let p = archive::fetch_url(&feed.url, &opts.cache)?;
        return read_feed(feed, &p, "fichier du producteur".into(), opts, false);
    }
    let versions = match archive::list(&feed.dataset, feed.resource, &opts.cache)? {
        archive::Source::Archive(v) => v,
        archive::Source::Stable(url) => {
            let p = archive::fetch_url(&url, &opts.cache)?;
            return read_feed(feed, &p, "fichier du producteur".into(), opts, false);
        }
    };
    let mut last = None;
    for (i, v) in versions.iter().take(MAX_VERSIONS).enumerate() {
        let r = archive::fetch(v, &opts.cache)
            .and_then(|p| read_feed(feed, &p, v.date.clone(), opts, false));
        match r {
            Ok(l) => {
                if i > 0 {
                    alerts.push(format!(
                        "{} : version du {} reprise de l'archive, la dernière est inutilisable : {:#}",
                        feed.name,
                        v.date,
                        last.unwrap()
                    ));
                }
                return Ok(l);
            }
            Err(e) => {
                eprintln!("  {} du {} : {e:#}", feed.name, v.date);
                // On garde l'erreur de la version la plus récente.
                last = last.or(Some(e));
            }
        }
    }
    Err(last.unwrap_or_else(|| anyhow::anyhow!("aucune version archivée")))
}

/// `ended` : les horaires sont finis, et on n'en garde que les arrêts et les lignes.
fn read_feed(
    feed: &Feed,
    path: &Path,
    version: String,
    opts: &PackOptions,
    ended: bool,
) -> Result<Loaded> {
    let mut g = Gtfs::load_as(path, feed.source)?;
    if feed.france_only {
        zones::keep_france(&mut g, !feed.sea.is_empty());
    }
    for (from, to) in &feed.stop_words {
        for s in &mut g.stops {
            s.name = replace_word(&s.name, from, to);
        }
    }
    if !feed.agencies.is_empty() {
        let keep: Vec<bool> = g
            .routes
            .iter()
            .map(|r| {
                let name = g.agencies.get(&r.agency_id).map_or("", |a| &a.name);
                feed.agencies.iter().any(|p| matches(p, name))
            })
            .collect();
        g.retain_routes(&keep);
        ensure!(!g.routes.is_empty(), "aucune ligne de {:?}", feed.agencies);
    }
    let end = opts.start + Days::new(opts.days as u64);
    let mut last_day = g.last_day().context("aucun calendrier")?;
    if last_day.succ_opt().is_some_and(|d| d < end) {
        last_day = g.last_running_day(last_day, ENDED_DAYS as usize);
    }
    if last_day < opts.start && !ended {
        bail!(Expired {
            path: path.to_path_buf(),
            version,
            last_day
        });
    }
    let listed = |l: &[String], r: &Route| l.iter().any(|p| matches(p, &r.short_name));
    if feed.source == SourceKind::Regional {
        // Horaires finis : l'offre se juge sur leurs derniers jours.
        let first = if ended {
            last_day - Days::new(opts.days as u64 - 1)
        } else {
            opts.start
        };
        let offer = daily_offer(&g, first, opts.days);
        let keep: Vec<bool> = g
            .routes
            .iter()
            .zip(&offer)
            .map(|(r, o)| {
                listed(&feed.not_school, r) || !(listed(&feed.school, r) || is_school(r, o))
            })
            .collect();
        for (r, _) in g.routes.iter().zip(&keep).filter(|(_, k)| !**k) {
            let name = format!("{} {} ({})", feed.network, r.short_name, r.long_name);
            g.diagnostics.school_routes.push(name);
        }
        g.retain_routes(&keep);
    }
    let runs: Vec<bool> = g
        .services
        .iter()
        .map(|s| {
            opts.start
                .iter_days()
                .take_while(|d| *d < end)
                .any(|d| s.runs_on(d))
        })
        .collect();
    ensure!(
        ended || g.trips.iter().any(|t| runs[t.service as usize]),
        "aucune course dans les {} jours à venir",
        opts.days
    );
    for r in &mut g.routes {
        r.reservation = listed(&feed.reservation, r)
            || (feed.source == SourceKind::Regional
                && (r.route_type == ON_DEMAND_BUS
                    || is_on_demand_name(&r.short_name, &r.long_name)));
        r.sea = listed(&feed.sea, r);
        r.network = feed.network.clone();
        if feed.coach && matches!(r.route_type, 3 | 700..=716) {
            r.route_type = 200;
        }
        if feed.bus_only {
            r.route_type = 3;
        }
        if feed.high_speed {
            r.route_type = HIGH_SPEED;
        }
        if let Some(n) = feed.names.get(&r.short_name) {
            r.short_name = n.clone();
        }
    }
    if g.utc && feed.source == SourceKind::Regional && !ended {
        g.utc_to_paris(opts.start, opts.days);
    }
    g.prefix_ids(&feed.prefix);
    if ended {
        g.keep_ended();
    }
    Ok(Loaded {
        gtfs: g,
        version,
        last_day,
    })
}

/// Remplace `from` par `to`, sans tenir compte de la casse (ASCII).
fn replace_word(name: &str, from: &str, to: &str) -> String {
    let (low, from) = (name.to_ascii_lowercase(), from.to_ascii_lowercase());
    let mut out = String::new();
    let mut at = 0;
    for (i, m) in low.match_indices(&from) {
        out += &name[at..i];
        out += to;
        at = i + m.len();
    }
    out + &name[at..]
}

/// Offre d'une ligne sur la fenêtre du paquet.
#[derive(Clone, Default)]
struct Offer {
    /// Courses du jour le plus chargé.
    busiest: u32,
    weekend: bool,
}

fn daily_offer(g: &Gtfs, first: NaiveDate, days: u32) -> Vec<Offer> {
    let mut offer = vec![Offer::default(); g.routes.len()];
    for d in first.iter_days().take(days as usize) {
        let runs: Vec<bool> = g.services.iter().map(|s| s.runs_on(d)).collect();
        let mut count = vec![0u32; g.routes.len()];
        for t in &g.trips {
            count[t.route as usize] += runs[t.service as usize] as u32;
        }
        let weekend = matches!(d.weekday(), Weekday::Sat | Weekday::Sun);
        for (o, n) in offer.iter_mut().zip(count) {
            o.busiest = o.busiest.max(n);
            o.weekend |= weekend && n > 0;
        }
    }
    offer
}

/// Une ligne nommée d'après un établissement n'est un circuit scolaire que si elle roule
/// peu, et jamais le week-end.
const SCHOOL_MAX_TRIPS: u32 = 6;

fn is_school(r: &Route, o: &Offer) -> bool {
    r.route_type == SCHOOL_BUS
        || match school_hint(&r.short_name, &r.long_name) {
            Some(SchoolHint::Circuit) => true,
            Some(SchoolHint::Place) => o.busiest <= SCHOOL_MAX_TRIPS && !o.weekend,
            None => false,
        }
}

fn build_pack(
    pack: &Pack,
    opts: &PackOptions,
    old: Option<&PackEntry>,
    alerts: &mut Vec<String>,
) -> Result<(PackEntry, String)> {
    let t0 = Instant::now();
    let window_end = opts.start + Days::new(opts.days as u64 - 1);
    let mut valid_until = window_end;
    let mut merged: Option<Gtfs> = None;
    let mut feeds = String::from("| Flux | Version | Dernier jour |\n|---|---|---|\n");
    let mut attribution: Vec<String> = Vec::new();
    let mut verified = BTreeMap::new();
    let mut compared = BTreeMap::new();
    let mut verified_lines = BTreeMap::new();
    // Dernier jour des réseaux qui s'arrêtent ; un autre flux peut porter la suite.
    let mut ended: BTreeMap<String, NaiveDate> = BTreeMap::new();
    let mut lasting = Vec::new();
    for feed in &pack.feeds {
        let l = match load_feed(feed, opts, alerts) {
            Ok(l) => l,
            Err(e) if feed.optional => {
                alerts.push(format!(
                    "{} : construit sans {} : {e:#}",
                    pack.id, feed.name
                ));
                continue;
            }
            Err(e) => return Err(e.context(feed.name.clone())),
        };
        feeds.push_str(&format!(
            "| {} | {} | {} |\n",
            feed.name, l.version, l.last_day
        ));
        if l.last_day < window_end {
            alerts.push(format!(
                "{} : {} s'arrête le {}",
                pack.id, feed.name, l.last_day
            ));
            if !feed.optional {
                valid_until = valid_until.min(l.last_day);
            }
            if feed.source == SourceKind::Regional {
                let last = ended.entry(feed.network.clone()).or_insert(l.last_day);
                *last = l.last_day.max(*last);
            }
        } else {
            lasting.push(&feed.network);
        }
        verified.extend(feed.verified.clone());
        compared.extend(feed.compared.clone());
        verified_lines.extend(feed.verified_lines.clone());
        if !attribution.contains(&feed.attribution) {
            attribution.push(feed.attribution.clone());
        }
        match &mut merged {
            None => merged = Some(l.gtfs),
            Some(m) => m.append(l.gtfs).with_context(|| feed.name.clone())?,
        }
    }
    if !lasting.is_empty() && !ended.is_empty() {
        // Le reste de la région continue ; l'app nomme les réseaux arrêtés.
        valid_until = window_end;
    }
    ensure!(
        valid_until >= opts.start,
        "flux expiré depuis le {valid_until}"
    );
    ended.retain(|network, _| !lasting.contains(&network));
    let mut g = merged.context("aucun flux")?;
    zones::exclude_outside(&mut g, &pack.departments, &pack.national);

    let window = build::Window {
        start: opts.start,
        days: opts.days,
    };
    let mut model = build::build(&g, window);
    ensure!(
        !model.timetable.trip_calendar.is_empty(),
        "aucune course retenue"
    );
    let dataset_id = crate::dataset_id(&model);
    // Un producteur peut renuméroter ses lignes : l'app perdrait la mention sans rien dire.
    for id in verified_lines.keys() {
        if !model.lines.iter().any(|l| &l.line_id == id) {
            alerts.push(format!("{} : ligne vérifiée introuvable : {id}", pack.id));
        }
    }
    model.timetable.dataset_id = dataset_id;
    let crowd = match (&opts.validations, pack.validations) {
        (Some(dir), true) => Some(validations::load(dir)?),
        _ => None,
    };

    // Construit et vérifié dans un dossier à part, puis déplacé.
    let tmp = opts
        .out
        .join(format!(".{}-{}", pack.id, std::process::id()));
    if tmp.exists() {
        std::fs::remove_dir_all(&tmp)?;
    }
    std::fs::create_dir_all(&tmp)?;
    let result = finish_pack(
        pack,
        opts,
        old,
        &g,
        &model,
        crowd.as_ref(),
        &attribution,
        dataset_id,
        valid_until,
        &tmp,
    );
    std::fs::remove_dir_all(&tmp)?;
    let mut entry = result?;
    entry.verified = verified;
    entry.compared = compared;
    entry.verified_lines = verified_lines;
    entry.ended = ended;

    let files = [entry.files.network.clone(), entry.files.timetable.clone()];
    let mut text = format!("\n---\n\n# {} : {}\n\n{feeds}\n", pack.id, pack.name);
    // Le rapport d'un paquet s'emboîte sous son titre.
    let body = report::render(&g, &model, window, &files, t0.elapsed())
        + &report::outer(&model)
        + &report::diagnostics(&g, &model)
        + &if pack.validations {
            report::crowd(&model, crowd.as_ref())
        } else {
            String::new()
        };
    text.push_str(body.split_once('\n').map_or("", |(_, rest)| rest));
    Ok((entry, text))
}

/// Ajouté au nombre de lignes d'une gare qui n'a pas que des bus et des autocars.
const RAIL_BONUS: u32 = 1000;

/// Arrêts d'une région, tels que les lit `carbogo_core::StopIndex` : une ligne par gare.
/// Un arrêt francilien n'est cité que par le paquet d'Île-de-France (`idfm`), qui y suffit :
/// un trajet francilien ne doit pas faire installer la région voisine dont un car y a son
/// terminus, ni une gare de Picardie faire installer l'Île-de-France.
fn write_stops(network: &Path, idfm: bool, to: &Path) -> Result<()> {
    let db = rusqlite::Connection::open(network)?;
    let mut q = db.prepare(
        "SELECT stop_id, lat, lon, COUNT(line_idx), name,
                (SELECT network FROM station_lines l JOIN lines USING (line_idx)
                 WHERE l.station_idx = s.station_idx
                 GROUP BY network ORDER BY COUNT(*) DESC, network LIMIT 1),
                city, MAX(mode NOT IN (4, 8))
         FROM stations s JOIN station_lines USING (station_idx) JOIN lines USING (line_idx)
         GROUP BY s.station_idx ORDER BY stop_id",
    )?;
    let mut rows = q.query([])?;
    let mut text = String::new();
    while let Some(r) = rows.next()? {
        let (id, name): (String, String) = (r.get(0)?, r.get(4)?);
        let (lat, lon): (f64, f64) = (r.get(1)?, r.get(2)?);
        if zones::in_ile_de_france(lat, lon) != idfm {
            continue;
        }
        // Ce nombre ne sert qu'à classer les recherches : à nom égal, une gare ferrée ou une
        // station de métro passe devant un arrêt de bus (« Nation » est d'abord à Paris).
        let lines: u32 = r.get::<_, u32>(3)? + if r.get(7)? { RAIL_BONUS } else { 0 };
        let (network, city): (String, String) = (r.get(5)?, r.get(6)?);
        let line = |s: String| s.split_whitespace().collect::<Vec<_>>().join(" ");
        let (network, name) = (line(network), line(name));
        ensure!(!id.contains(['\t', '\n', '\r']), "zone d'arrêt {id:?}");
        text += &format!("{id}\t{lat:.5}\t{lon:.5}\t{lines}\t{network}\t{city}\t{name}\n");
    }
    Ok(std::fs::write(to, text)?)
}

#[allow(clippy::too_many_arguments)]
fn finish_pack(
    pack: &Pack,
    opts: &PackOptions,
    old: Option<&PackEntry>,
    g: &Gtfs,
    model: &build::Model,
    crowd: Option<&validations::CrowdData>,
    attribution: &[String],
    dataset_id: u64,
    valid_until: NaiveDate,
    tmp: &Path,
) -> Result<PackEntry> {
    let version = format!("{}-{}", opts.start.format("%Y%m%d"), opts.days);
    let suffix = pack.suffix();
    let mut meta = crate::base_meta(
        &version,
        opts.start,
        opts.days,
        &attribution.join(" ; "),
        PACK_FORMAT,
        dataset_id,
        model,
    );
    meta.push(("pack_id", pack.id.clone()));
    let names = [
        format!("network-{suffix}.sqlite"),
        format!("timetable-{suffix}.bin"),
    ];
    let [mut network, mut timetable] =
        crate::write_files(tmp, &names, g, model, meta, crowd, opts.zstd_level)?;
    let size_bytes = network.compressed_size + timetable.compressed_size;
    if let Some(o) = old {
        ensure!(
            size_bytes as f64 >= o.size_bytes as f64 * pack.min_size_ratio,
            "paquet suspect : {size_bytes} octets contre {} pour le précédent",
            o.size_bytes
        );
    }
    let mut stops = match pack.on_demand() {
        false => None,
        true => {
            let to = tmp.join(format!("stops-{suffix}.tsv"));
            write_stops(&tmp.join(&names[0]), pack.is_idfm(), &to)?;
            Some(crate::compress(&to, opts.zstd_level)?)
        }
    };
    for f in [&mut network, &mut timetable].into_iter().chain(&mut stops) {
        // Le nom publié porte la version et l'empreinte : un téléphone qui a lu le
        // manifeste précédent trouve encore ses fichiers, jamais d'autres à leur place.
        let published = format!("{}.{version}-{}.zst", f.name, &f.compressed_sha256[..8]);
        std::fs::rename(tmp.join(&f.compressed_name), opts.out.join(&published))?;
        std::fs::rename(tmp.join(&f.name), opts.out.join(&f.name))?;
        f.compressed_name = published;
    }
    let (own, stops) = if pack.required {
        (stops, None)
    } else {
        (None, stops)
    };
    Ok(PackEntry {
        id: pack.id.clone(),
        name: pack.name.clone(),
        required: pack.required,
        depends_on: pack.depends_on.clone(),
        format: PACK_FORMAT,
        version,
        dataset_id: format!("{dataset_id:016x}"),
        valid_from: opts.start,
        valid_until,
        files: PackFiles {
            network,
            timetable,
            stops,
        },
        stops: own,
        size_bytes,
        attribution: attribution.to_vec(),
        verified: BTreeMap::new(),
        compared: BTreeMap::new(),
        verified_lines: BTreeMap::new(),
        ended: BTreeMap::new(),
    })
}
