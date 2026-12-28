//! Refait `src/traces.bin.zst` (voir `src/traces.rs`) à partir d'un extrait d'OpenStreetMap :
//!
//! ```sh
//! osmium tags-filter -o voies.osm.pbf france-latest.osm.pbf \
//!   w/railway=rail,narrow_gauge,light_rail w/route=ferry
//! osmium export -f geojsonseq -x print_record_separator=false --geometry-types=linestring \
//!   -o voies.geojsonseq voies.osm.pbf
//! cargo run --release -p carbogo-builder --example traces -- \
//!   voies.geojsonseq crates/carbogo-builder/src/traces.bin.zst
//! ```

use anyhow::{Context, Result};
use carbogo_builder::network::simplify;
use carbogo_builder::traces::{BRANCH, DIESEL, FERRY, HIGH_SPEED, SCALE, Track, assemble, encode};
use serde_json::Value;
use std::io::{BufRead, BufReader};

/// Nature d'une voie ; `None` : aucun train de voyageurs n'y passe.
fn flags(p: &Value) -> Option<u8> {
    let is = |key: &str, values: &[&str]| p[key].as_str().is_some_and(|v| values.contains(&v));
    if is("route", &["ferry"]) {
        return Some(FERRY);
    }
    if is("service", &["yard", "siding", "spur"])
        || is("usage", &["industrial", "military", "tourism"])
    {
        return None;
    }
    let mut f = 0;
    if is("highspeed", &["yes"]) {
        f |= HIGH_SPEED;
    }
    if is("electrified", &["no"]) {
        f |= DIESEL;
    }
    if is("usage", &["branch"]) {
        f |= BRANCH;
    }
    Some(f)
}

fn main() -> Result<()> {
    let args: Vec<String> = std::env::args().skip(1).collect();
    let [input, out] = args.as_slice() else {
        anyhow::bail!("usage : traces <voies.geojsonseq> <sortie>");
    };
    let file = std::fs::File::open(input).with_context(|| input.to_string())?;
    let mut ways = Vec::new();
    for line in BufReader::new(file).lines() {
        let line = line?;
        if line.trim().is_empty() {
            continue;
        }
        let v: Value = serde_json::from_str(&line)?;
        let Some(flags) = flags(&v["properties"]) else {
            continue;
        };
        let mut points: Vec<(i32, i32)> = v["geometry"]["coordinates"]
            .as_array()
            .context("coordonnées")?
            .iter()
            .filter_map(|c| Some((c[1].as_f64()?, c[0].as_f64()?)))
            .map(|(lat, lon)| ((lat * SCALE).round() as i32, (lon * SCALE).round() as i32))
            .collect();
        points.dedup();
        if points.len() >= 2 {
            ways.push(Track { flags, points });
        }
    }
    let mut tracks = assemble(&ways);
    for t in &mut tracks {
        let pts: Vec<(f64, f64)> = t.points.iter().map(|p| (p.0 as f64, p.1 as f64)).collect();
        // Sept mètres environ.
        t.points = simplify(&pts, 7.0)
            .into_iter()
            .map(|p| (p.0 as i32, p.1 as i32))
            .collect();
    }
    let raw = encode(&tracks);
    let packed = zstd::encode_all(&raw[..], 22)?;
    std::fs::write(out, &packed)?;
    println!(
        "{} voies lues, {} tronçons, {} points, {} Ko",
        ways.len(),
        tracks.len(),
        tracks.iter().map(|t| t.points.len()).sum::<usize>(),
        packed.len() / 1024
    );
    Ok(())
}
