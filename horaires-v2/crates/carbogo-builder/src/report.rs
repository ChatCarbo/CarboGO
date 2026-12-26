//! Rapport de mesures de l'étape 1 (`rapport.md`).

use crate::FileInfo;
use crate::build::{Model, Window};
use crate::gtfs::Gtfs;
use carbogo_raptor::Mode;
use std::fmt::Write;
use std::time::Duration;

fn mo(b: u64) -> String {
    format!("{:.2} Mo", b as f64 / 1_048_576.0)
}

pub fn render(g: &Gtfs, m: &Model, w: Window, files: &[FileInfo], elapsed: Duration) -> String {
    let mut s = String::new();
    let _ = writeln!(s, "# Rapport carbogo-builder\n");
    let _ = writeln!(
        s,
        "Jours de service : {} jours à partir du {}. Durée de construction : {:.1} s.\n",
        w.days,
        w.start,
        elapsed.as_secs_f64()
    );

    let _ = writeln!(s, "## Tailles des paquets\n");
    let _ = writeln!(s, "| Fichier | Taille | Compressé (zstd) |\n|---|---|---|");
    for f in files {
        let _ = writeln!(
            s,
            "| {} | {} | {} |",
            f.name,
            mo(f.size),
            mo(f.compressed_size)
        );
    }

    let _ = writeln!(s, "\n## Contenu du GTFS\n");
    let _ = writeln!(
        s,
        "{} lignes, {} arrêts, {} courses, {} horaires. Courses circulant dans la fenêtre : {}.",
        g.routes.len(),
        g.stops.len(),
        m.stats.trips_total,
        g.stop_times.len(),
        m.stats.trips_in_window
    );
    if !m.stats.ignored_route_types.is_empty() {
        let _ = writeln!(
            s,
            "\nTypes de lignes ignorés (route_type : nombre) : {:?}",
            m.stats.ignored_route_types
        );
    }
    if g.has_frequencies {
        let _ = writeln!(
            s,
            "\n**Attention** : le jeu contient frequencies.txt ; ses {} courses sont écartées (couverture partielle).",
            g.diagnostics.frequency_trips
        );
    }

    let t = &m.timetable;
    let _ = writeln!(s, "\n## Paquet horaires\n");
    let _ = writeln!(s, "| | Nombre |\n|---|---|");
    for (label, n) in [
        ("Arrêts", t.stop_station.len()),
        ("Routes (motifs sans dépassement)", t.route_line.len()),
        ("Courses", t.trip_calendar.len()),
        ("Horaires", t.arrivals.len()),
        ("Correspondances", t.transfers.len()),
        ("Calendriers distincts", t.calendars.len()),
    ] {
        let _ = writeln!(s, "| {label} | {n} |");
    }
    let _ = writeln!(
        s,
        "\nCourses identiques fusionnées : {}. Heures interpolées : {}. Correspondances transfers.txt gardées : {}, ajoutées dans une même gare : {}.",
        m.stats.trips_merged,
        m.stats.interpolated_times,
        m.stats.gtfs_transfers_kept,
        m.stats.station_transfers_added
    );

    let _ = writeln!(s, "\n## Lignes par mode\n");
    let _ = writeln!(s, "| Mode | Lignes |\n|---|---|");
    for mode in Mode::ALL {
        let all = m.lines.iter().filter(|l| l.mode == mode).count();
        let _ = writeln!(s, "| {} | {all} |", mode.label());
    }

    let _ = writeln!(
        s,
        "\n## Lignes ferrées (RER, Transilien, TER, tram-train)\n"
    );
    let _ = writeln!(
        s,
        "| Nom | Nom long | Mode | Exploitant | Identifiant |\n|---|---|---|---|---|"
    );
    let route_type = |l: &crate::build::Line| g.routes[l.gtfs_route as usize].route_type;
    for l in m.lines.iter().filter(|l| {
        matches!(l.mode, Mode::Rer | Mode::Transilien | Mode::Ter) || route_type(l) == 2
    }) {
        let _ = writeln!(
            s,
            "| {} | {} | {} | {} | {} |",
            l.short_name,
            l.long_name,
            l.mode.label(),
            l.agency,
            l.line_id
        );
    }
    let ter = m.lines.iter().filter(|l| l.mode == Mode::Ter).count();
    let _ = writeln!(
        s,
        "\nTER présents dans le GTFS : {}.",
        if ter > 0 {
            format!("oui ({ter} lignes)")
        } else {
            "non, à compléter depuis le GTFS SNCF".into()
        }
    );

    let hors: Vec<_> = m.stations.iter().filter(|st| !st.navigo).collect();
    let _ = writeln!(s, "\n## Gares hors forfait Navigo ({})\n", hors.len());
    for st in &hors {
        let _ = writeln!(s, "- {} ({:.4}, {:.4})", st.name, st.lat, st.lon);
    }

    let _ = writeln!(s, "\n## Gares\n");
    let _ = writeln!(s, "{} gares après regroupement.", m.stations.len());

    let mut repl: Vec<_> = m
        .lines
        .iter()
        .filter(|l| l.replacement)
        .map(|l| l.short_name.as_str())
        .collect();
    repl.sort_unstable();
    let _ = writeln!(
        s,
        "\n## Bus de remplacement ({})\n\n{}",
        repl.len(),
        repl.join(", ")
    );
    s
}

/// Section « Affluence » du rapport : couverture des gares ferrées et exemples.
pub fn crowd(m: &Model, c: Option<&crate::validations::CrowdData>) -> String {
    let mut s = String::new();
    let _ = writeln!(s, "\n## Affluence estimée\n");
    let Some(c) = c else {
        let _ = writeln!(s, "Pas de validations fournies (option --validations).");
        return s;
    };
    let by_station = crate::network::crowd_by_station(m, c);
    let rail: Vec<usize> = m
        .stations
        .iter()
        .enumerate()
        .filter(|(_, st)| {
            st.lines
                .iter()
                .any(|&l| !matches!(m.lines[l as usize].mode, carbogo_raptor::Mode::Bus))
        })
        .map(|(i, _)| i)
        .collect();
    let covered = rail
        .iter()
        .filter(|&&i| by_station.iter().any(|(s, _)| *s as usize == i))
        .count();
    let _ = writeln!(
        s,
        "Comptages du {} au {}. Zones de correspondance lues : {}. Gares ferrées couvertes : {covered} sur {}. Seuils des niveaux 2, 3 et 4 : {:?} entrées par heure. Quais : {}.\n",
        c.first_day.map(|d| d.to_string()).unwrap_or_default(),
        c.last_day.map(|d| d.to_string()).unwrap_or_default(),
        c.stations.len(),
        rail.len(),
        c.thresholds,
        m.quays.len()
    );
    let missing: Vec<&str> = rail
        .iter()
        .filter(|&&i| !by_station.iter().any(|(s, _)| *s as usize == i))
        .take(15)
        .map(|&i| m.stations[i].name.as_str())
        .collect();
    let _ = writeln!(s, "Exemples sans affluence : {}.\n", missing.join(", "));
    for name in [
        "Châtelet",
        "Gare du Nord",
        "La Défense",
        "Saint-Lazare",
        "Nation",
    ] {
        if let Some((_, l)) = by_station.iter().find(|(st, _)| {
            m.stations[*st as usize]
                .name
                .to_lowercase()
                .starts_with(&name.to_lowercase())
        }) {
            let txt: String = l[0].iter().map(|v| char::from(b'0' + v)).collect();
            let _ = writeln!(s, "- {name}, semaine, de 0 h à 23 h : `{txt}`");
        }
    }
    s
}

/// Anomalies du GTFS et choix appliqués (audit C14-C33), pour la relecture humaine.
/// Section propre aux paquets hors Île-de-France : ce qui a été écarté ou marqué.
pub fn outer(m: &Model) -> String {
    let mut s = String::new();
    let _ = writeln!(s, "\n## Tri des courses et des lignes\n");
    let _ = writeln!(
        s,
        "Courses hors du périmètre du paquet : {}.",
        m.stats.trips_outside
    );
    for (product, n) in &m.stats.excluded_products {
        let _ = writeln!(s, "- écartées, produit « {product} » : {n} courses");
    }
    let names = |keep: fn(&crate::build::Line) -> bool| -> (usize, String) {
        let v: Vec<String> = m
            .lines
            .iter()
            .filter(|l| keep(l))
            .map(|l| format!("{} {} ({})", l.network, l.short_name, l.long_name))
            .collect();
        (v.len(), v.join(", "))
    };
    let (n, list) = names(|l| l.reservation);
    let _ = writeln!(s, "\nLignes à réservation obligatoire ({n}) : {list}.");
    let _ = writeln!(
        s,
        "\nCourses avec un numéro de train : {}.",
        m.train_numbers.len()
    );
    s
}

pub fn diagnostics(g: &Gtfs, m: &Model) -> String {
    let d = &g.diagnostics;
    let st = &m.stats;
    let mut s = String::new();
    let _ = writeln!(s, "\n## Contrôles du GTFS\n");
    let _ = writeln!(s, "| Contrôle | Nombre | Traitement |\n|---|---|---|");
    let rows: [(&str, usize, &str); 18] = [
        (
            "Courses aux horaires qui reculent",
            st.trips_rejected_times,
            "écartées",
        ),
        (
            "Courses à horaire illisible ou stop_sequence en double",
            st.trips_rejected_invalid,
            "écartées",
        ),
        (
            "Courses de frequencies.txt",
            st.trips_rejected_frequencies,
            "écartées : pas de départs inventés",
        ),
        (
            "Courses passant par un arrêt sans coordonnées",
            st.trips_rejected_coords,
            "écartées",
        ),
        (
            "Arrêts sans coordonnées valides",
            d.stops_bad_coords.len(),
            "listés ci-dessous",
        ),
        (
            "Arrêts complétés par leur zone d'arrêt",
            d.stops_coords_from_parent,
            "coordonnées du parent",
        ),
        (
            "Lignes de stop_times.txt d'une course inconnue",
            d.stop_times_unknown_trip,
            "ignorées",
        ),
        (
            "Zones sans coordonnées",
            d.stops_coords_from_children,
            "placées au milieu de leurs arrêts",
        ),
        (
            "Passages à un arrêt inconnu (réseaux régionaux)",
            d.stop_times_unknown_stop,
            "course écartée",
        ),
        (
            "Départs avant l'arrivée au même arrêt",
            st.times_dep_before_arr,
            "départ ramené à l'arrivée",
        ),
        (
            "Heures interpolées selon shape_dist_traveled",
            st.interpolated_by_distance,
            "le reste selon le rang",
        ),
        (
            "Positions à montée ou descente interdite",
            st.restricted_positions,
            "respectées par le calcul",
        ),
        (
            "Positions sur réservation (type 2 ou 3)",
            st.on_demand_positions,
            "traitées comme interdites",
        ),
        (
            "Correspondances interdites (type 3)",
            st.transfers_forbidden,
            "jamais recréées",
        ),
        (
            "Règles de correspondance propres à une ligne ou une course",
            d.transfers_route_or_trip_specific,
            "non appliquées",
        ),
        (
            "Règles de correspondance vers un arrêt inconnu",
            d.transfers_unknown_stop,
            "ignorées",
        ),
        (
            "Services sans calendrier",
            d.services_without_calendar.len(),
            "leurs courses ne circulent pas",
        ),
        (
            "Regroupements de gares ambigus (même nom, 400 m)",
            st.ambiguous_merges.len(),
            "première gare candidate",
        ),
    ];
    for (label, n, what) in rows {
        let _ = writeln!(s, "| {label} | {n} | {what} |");
    }
    let list = |s: &mut String, title: &str, v: &[String]| {
        if !v.is_empty() {
            let shown: Vec<&str> = v.iter().take(20).map(String::as_str).collect();
            let _ = writeln!(
                s,
                "\n{title} : {}{}",
                shown.join(", "),
                if v.len() > 20 { "…" } else { "" }
            );
        }
    };
    list(&mut s, "Arrêts sans coordonnées", &d.stops_bad_coords);
    // En entier : c'est le seul endroit où voir qu'une ligne ordinaire est partie à tort.
    if !d.school_routes.is_empty() {
        let (n, all) = (d.school_routes.len(), d.school_routes.join(", "));
        let _ = writeln!(s, "\nCircuits scolaires retirés ({n}) : {all}");
    }
    list(&mut s, "Horaires illisibles", &d.bad_times);
    list(
        &mut s,
        "Services sans calendrier",
        &d.services_without_calendar,
    );
    list(&mut s, "Regroupements ambigus", &st.ambiguous_merges);
    if !m.navigo_zones_known {
        let _ = writeln!(
            s,
            "\n**Forfait Navigo inconnu** : le GTFS ne renseigne aucune zone tarifaire ; l'app n'affiche pas le badge."
        );
    }
    s
}
