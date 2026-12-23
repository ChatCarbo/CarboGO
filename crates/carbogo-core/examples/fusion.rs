//! Fusionne des paquets régionaux comme le fait l'app.
//!
//! ```text
//! cargo run --release -p carbogo-core --example fusion -- SORTIE NETWORK TIMETABLE [NETWORK TIMETABLE…]
//! ```
use carbogo_core::merge::{PackFiles, merge};
use std::path::{Path, PathBuf};

fn main() {
    let a: Vec<PathBuf> = std::env::args().skip(1).map(PathBuf::from).collect();
    let packs: Vec<PackFiles> = a[1..]
        .chunks_exact(2)
        .map(|c| PackFiles {
            network: c[0].clone(),
            timetable: c[1].clone(),
        })
        .collect();
    let out: &Path = &a[0];
    std::fs::create_dir_all(out).expect("dossier de sortie");
    let t = std::time::Instant::now();
    let stats = merge(
        &packs,
        &out.join("network.sqlite"),
        &out.join("timetable.bin"),
    )
    .expect("fusion des paquets");
    println!("{stats:?} en {:.1} s", t.elapsed().as_secs_f64());
}
