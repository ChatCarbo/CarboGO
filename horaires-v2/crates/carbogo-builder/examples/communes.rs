//! Refait `src/communes.bin.zst` (voir `src/communes.rs`).
//!
//! ```sh
//! curl -LO https://raw.githubusercontent.com/gregoiredavid/france-geojson/master/communes.geojson
//! curl -L https://registry.npmjs.org/@etalab/decoupage-administratif/-/decoupage-administratif-6.1.0.tgz | tar xz
//! # Outre-mer : ajouter les « features » de regions/<nom>/communes-<nom>.geojson du même dépôt.
//! cargo run --release -p carbogo-builder --example communes -- \
//!   communes.geojson package/data/communes.json crates/carbogo-builder/src/communes.bin.zst
//! ```

use anyhow::{Context, Result};
use carbogo_builder::communes::{Commune, SCALE, encode};
use serde_json::Value;
use std::collections::HashMap;

fn main() -> Result<()> {
    let args: Vec<String> = std::env::args().skip(1).collect();
    let [shapes, names, out] = args.as_slice() else {
        anyhow::bail!("usage : communes <communes.geojson> <communes.json> <sortie>");
    };
    let read = |p: &str| -> Result<Value> {
        Ok(serde_json::from_slice(
            &std::fs::read(p).with_context(|| p.to_string())?,
        )?)
    };
    let list = |v: Value| match v {
        Value::Array(a) => a,
        _ => Vec::new(),
    };
    // Nom actuel ; à défaut celui de la commune déléguée, puis de la commune nouvelle.
    let mut current: HashMap<String, (u8, String)> = HashMap::new();
    for c in list(read(names)?) {
        let name = c["nom"].as_str().unwrap_or_default().to_string();
        let rank = match c["type"].as_str() {
            Some("commune-actuelle") => 0,
            Some("commune-deleguee" | "commune-associee") => 1,
            _ => continue,
        };
        let old = c["anciensCodes"].as_array().cloned().unwrap_or_default();
        let codes = std::iter::once((rank, &c["code"])).chain(old.iter().map(|o| (2, o)));
        for (rank, code) in codes {
            let code = code.as_str().unwrap_or_default().to_string();
            if current.get(&code).is_none_or(|(r, _)| rank < *r) {
                current.insert(code, (rank, name.clone()));
            }
        }
    }
    let mut communes = Vec::new();
    for f in list(read(shapes)?["features"].take()) {
        let code = f["properties"]["code"].as_str().context("code")?;
        // Outre-mer : trois chiffres (« 974 »).
        let department = &code[..if code.starts_with("97") { 3 } else { 2 }];
        if !carbogo_builder::zones::departments().contains_key(department) {
            continue;
        }
        let name = match current.get(code) {
            Some((_, n)) => n.clone(),
            None => f["properties"]["nom"].as_str().context("nom")?.to_string(),
        };
        let g = &f["geometry"];
        let polygons = match g["type"].as_str() {
            Some("Polygon") => vec![g["coordinates"].clone()],
            Some("MultiPolygon") => list(g["coordinates"].clone()),
            _ => continue,
        };
        let mut rings = Vec::new();
        for ring in polygons.into_iter().flat_map(list) {
            let mut r: Vec<(i32, i32)> = list(ring)
                .iter()
                .map(|p| {
                    let step = |i: usize| (p[i].as_f64().unwrap_or(0.0) * SCALE).round() as i32;
                    (step(1), step(0))
                })
                .collect();
            r.dedup();
            if r.len() > 3 {
                rings.push(r);
            }
        }
        communes.push(Commune { name, rings });
    }
    let z = zstd::encode_all(&encode(&communes)[..], 22)?;
    println!("{} communes, {} octets", communes.len(), z.len());
    std::fs::write(out, z)?;
    Ok(())
}
