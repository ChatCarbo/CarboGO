//! Classement des lignes GTFS en modes CarboGo, appartenance au paquet de base
//! et repérage des gares hors forfait Navigo.

use crate::gtfs::Route;
use carbogo_raptor::Mode;

const RER: [&str; 5] = ["A", "B", "C", "D", "E"];
const TRANSILIEN: [&str; 9] = ["H", "J", "K", "L", "N", "P", "R", "U", "V"];

/// D'où vient un flux : chaque source a ses règles de classement.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default, serde::Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum SourceKind {
    /// Île-de-France Mobilités.
    #[default]
    Idfm,
    /// GTFS national SNCF : le produit (TER, Intercités, TGV…) est dans le `stop_id`.
    Sncf,
    /// Réseau régional ou urbain : cars, bus et trams.
    Regional,
}

/// Produit commercial SNCF d'un arrêt : « StopPoint:OCETrain TER-87394007 » donne
/// « Train TER ».
pub fn sncf_product(stop_id: &str) -> Option<&str> {
    let (product, _uic) = stop_id.strip_prefix("StopPoint:OCE")?.rsplit_once('-')?;
    Some(product)
}

/// Mode d'un produit SNCF, ou `None` s'il n'entre pas dans les paquets : trains à
/// réservation autres que les TGV (ICE, Lyria, trains de nuit, et « Train », nom des
/// OUIGO classiques) et cars à réservation.
/// Un produit inconnu est écarté, et le rapport le liste.
pub fn sncf_mode(product: &str) -> Option<Mode> {
    match product {
        // Nantes - Châteaubriant, Mulhouse - Thann et Sarreguemines - Sarrebruck.
        "Train TER" | "Navette" | "TramTrain" => Some(Mode::Ter),
        "INTERCITES" => Some(Mode::Intercites),
        "Car TER" => Some(Mode::Autocar),
        // L'app ne les propose que si le voyageur le demande.
        "TGV INOUI" | "OUIGO" => Some(Mode::Tgv),
        _ => None,
    }
}

/// Ce que le nom d'une ligne dit d'un circuit scolaire.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum SchoolHint {
    /// « Navettes scolaires », « Renfort… » : c'en est un.
    Circuit,
    /// Un établissement donne son nom à un arrêt. Beaucoup de lignes ordinaires ont un
    /// lycée pour terminus (le tram A de Tours) : seule l'offre peut trancher.
    Place,
}

pub fn school_hint(short_name: &str, long_name: &str) -> Option<SchoolHint> {
    const PLACES: [&str; 7] = [
        "college", "colleges", "lycee", "lycees", "ecole", "ecoles", "cfa",
    ];
    // Regroupements d'écoles de village, et abréviations de « scolaire ».
    const CIRCUITS: [&str; 5] = ["renfort", "renforts", "rpi", "sirp", "sco"];
    // « Groupe scolaire », « cité scolaire », « pôle d'échanges scolaires » : des lieux.
    const PLACE_PREFIXES: [&str; 5] = ["groupe", "groupes", "cite", "echange", "echanges"];
    let mut hint = None;
    for name in [short_name, long_name] {
        let name = name.to_lowercase().replace(['é', 'è', 'ê'], "e");
        let mut before = "";
        for w in name.split(|c: char| !c.is_alphanumeric()) {
            match w {
                "scolaire" | "scolaires" if !PLACE_PREFIXES.contains(&before) => {
                    return Some(SchoolHint::Circuit);
                }
                w if CIRCUITS.contains(&w) => return Some(SchoolHint::Circuit),
                "scolaire" | "scolaires" => hint = Some(SchoolHint::Place),
                w if PLACES.contains(&w) => hint = Some(SchoolHint::Place),
                _ => {}
            }
            before = w;
        }
    }
    hint
}

/// Le nom d'une ligne régionale dit-il qu'elle ne roule que sur demande ?
pub fn is_on_demand_name(short_name: &str, long_name: &str) -> bool {
    [short_name, long_name].iter().any(|n| {
        n.split(|c: char| !c.is_alphanumeric()).any(|w| w == "TAD")
            || n.to_lowercase().contains("à la demande")
    })
}

/// Type GTFS étendu d'un train à grande vitesse, donné par `Feed::high_speed`.
pub const HIGH_SPEED: u32 = 101;

/// Mode d'une course, selon la source de sa ligne. Chez SNCF, il dépend de la course
/// et pas de la ligne : une même ligne TER mêle des trains et des cars.
pub fn trip_mode(route: &Route, agency_name: &str, first_stop_id: &str) -> Option<Mode> {
    match route.source {
        SourceKind::Idfm => mode_of(route, agency_name),
        SourceKind::Sncf => sncf_product(first_stop_id).and_then(sncf_mode),
        // Le bus d'un réseau de cars reste un bus ici : `regions.toml` dit lesquels
        // sont des autocars, en changeant le type de la ligne (200).
        SourceKind::Regional => match route.route_type {
            200..=209 => Some(Mode::Autocar),
            HIGH_SPEED => Some(Mode::Tgv),
            2 | 100..=117 => Some(Mode::Ter),
            _ => mode_of(route, agency_name),
        },
    }
}

/// Mode CarboGo d'une ligne GTFS, ou `None` si le type n'est pas pris en charge.
pub fn mode_of(route: &Route, agency_name: &str) -> Option<Mode> {
    let sn = route.short_name.trim();
    let sn_up = sn.to_uppercase();
    let rer_name = sn_up.strip_prefix("RER ").unwrap_or(&sn_up);
    match route.route_type {
        // Types étendus (100-1700) ramenés aux types de base.
        100..=117 => rail(rer_name, &sn_up, agency_name),
        400..=405 => Some(Mode::Metro),
        700..=716 | 200..=209 | 800 => Some(Mode::Bus),
        900..=906 => Some(Mode::Tram),
        1300..=1307 | 1400 => Some(Mode::Cable),
        0 => Some(Mode::Tram),
        1 => Some(Mode::Metro),
        2 => rail(rer_name, &sn_up, agency_name),
        3 | 11 => Some(Mode::Bus),
        4 | 1000 | 1200 => Some(Mode::Bateau),
        5..=7 => Some(Mode::Cable),
        _ => None,
    }
}

fn rail(rer_name: &str, sn_up: &str, agency_name: &str) -> Option<Mode> {
    if RER.contains(&rer_name) {
        Some(Mode::Rer)
    } else if TRANSILIEN.contains(&rer_name) {
        Some(Mode::Transilien)
    } else if sn_up.starts_with('T')
        && sn_up[1..].chars().all(|c| c.is_ascii_digit())
        && sn_up.len() > 1
    {
        // Tram-trains (T4, T11, T12, T13) parfois typés « Rail ».
        Some(Mode::Tram)
    } else if sn_up.contains("TER") || agency_name.to_uppercase().contains("TER") {
        Some(Mode::Ter)
    } else {
        // Autre route ferrée : on la garde comme Transilien et le rapport la liste.
        Some(Mode::Transilien)
    }
}

/// Nom d'une ligne de RER ou de Transilien (sert à repérer les bus de remplacement),
/// préfixé ou non (« A », « RER A », « Ligne P »).
pub fn is_rail_name(short_name: &str) -> bool {
    let n = short_name.trim().to_uppercase();
    let n = n
        .strip_prefix("RER ")
        .or_else(|| n.strip_prefix("LIGNE "))
        .unwrap_or(&n)
        .trim();
    RER.contains(&n) || TRANSILIEN.contains(&n)
}

/// Gares hors forfait Navigo que le GTFS dote pourtant d'une zone tarifaire,
/// ou que le RER dessert (ce qui les ferait passer pour franciliennes) :
/// branche Château-Thierry de la ligne P, au-delà de Nanteuil-Saâcy (Aisne),
/// et Creil (Oise), terminus du RER D et de la ligne H, hors forfait.
const FORCED_OUT_OF_NAVIGO: [&str; 4] = [
    "Château-Thierry",
    "Nogent-l'Artaud - Charly",
    "Chézy-sur-Marne",
    "Creil",
];

pub fn is_forced_out_of_navigo(station_name: &str) -> bool {
    let key = |s: &str| -> String {
        s.chars()
            .filter(|c| c.is_alphanumeric())
            .flat_map(char::to_lowercase)
            .map(|c| match c {
                'é' | 'è' | 'ê' => 'e',
                'â' | 'à' => 'a',
                c => c,
            })
            .collect()
    };
    let k = key(station_name);
    FORCED_OUT_OF_NAVIGO.iter().any(|n| key(n) == k)
}

/// Une zone tarifaire Navigo (1 à 5) est-elle renseignée ?
pub fn is_navigo_zone(zone_id: &str) -> bool {
    matches!(zone_id.trim(), "1" | "2" | "3" | "4" | "5")
}

#[cfg(test)]
mod tests {
    use super::*;

    fn route(sn: &str, ty: u32) -> Route {
        Route {
            id: String::new(),
            agency_id: String::new(),
            short_name: sn.into(),
            long_name: String::new(),
            route_type: ty,
            color: 0,
            text_color: 0,
            sort_order: None,
            ..Default::default()
        }
    }

    #[test]
    fn modes() {
        assert_eq!(mode_of(&route("1", 1), ""), Some(Mode::Metro));
        assert_eq!(mode_of(&route("B", 2), ""), Some(Mode::Rer));
        assert_eq!(mode_of(&route("RER B", 2), ""), Some(Mode::Rer));
        assert_eq!(mode_of(&route("P", 2), ""), Some(Mode::Transilien));
        assert_eq!(mode_of(&route("T4", 2), ""), Some(Mode::Tram));
        assert_eq!(mode_of(&route("T3a", 0), ""), Some(Mode::Tram));
        assert_eq!(mode_of(&route("TER", 2), ""), Some(Mode::Ter));
        assert_eq!(mode_of(&route("38", 3), ""), Some(Mode::Bus));
        assert_eq!(mode_of(&route("C1", 6), ""), Some(Mode::Cable));
        assert_eq!(mode_of(&route("N1", 4), ""), Some(Mode::Bateau));
    }

    #[test]
    fn produits_sncf() {
        let mode = |id| {
            trip_mode(
                &Route {
                    source: SourceKind::Sncf,
                    ..route("K80", 2)
                },
                "SNCF VOYAGEURS",
                id,
            )
        };
        assert_eq!(mode("StopPoint:OCETrain TER-87394007"), Some(Mode::Ter));
        // Un car TER d'une ligne typée « Rail » est un autocar.
        assert_eq!(mode("StopPoint:OCECar TER-87394007"), Some(Mode::Autocar));
        assert_eq!(
            mode("StopPoint:OCEINTERCITES-87547000"),
            Some(Mode::Intercites)
        );
        for id in [
            "StopPoint:OCETGV INOUI-87391003",
            "StopPoint:OCEOUIGO-87391003",
        ] {
            assert_eq!(mode(id), Some(Mode::Tgv), "{id}");
        }
        for out in [
            "StopPoint:OCEINTERCITES de nuit-87547000",
            "StopPoint:OCELyria-87686006",
            "StopPoint:OCETrain-87547000",
            "StopPoint:OCENouveau produit-87547000",
            "StopArea:OCE87547000",
        ] {
            assert_eq!(mode(out), None, "{out}");
        }
    }

    #[test]
    fn autocars_et_trams_regionaux() {
        let mode = |ty| {
            trip_mode(
                &Route {
                    source: SourceKind::Regional,
                    ..route("A", ty)
                },
                "",
                "",
            )
        };
        // Une ligne « A » de tram (Orléans) ou de bus (Chartres) n'est pas un RER.
        assert_eq!(mode(0), Some(Mode::Tram));
        assert_eq!(mode(3), Some(Mode::Bus));
        assert_eq!(mode(200), Some(Mode::Autocar));
    }

    #[test]
    fn circuits_scolaires() {
        let hint = |long| school_hint("7", long);
        for circuit in [
            "Renfort BARJOUVILLE Hotbrou - Collège J. Moulin",
            "Navettes scolaires",
            "LIGNE SCOLAIRE S07",
        ] {
            assert_eq!(hint(circuit), Some(SchoolHint::Circuit), "{circuit}");
        }
        for place in [
            "Vaucanson - Lycée J. Monnet",
            "Gare - Cité Scolaire",
            "Tomblaine Groupe Scolaire <> Art-sur-Meurthe",
        ] {
            assert_eq!(hint(place), Some(SchoolHint::Place), "{place}");
        }
        assert_eq!(hint("Dreux - Chartres"), None);
        assert_eq!(hint("Navette Coralys - MONTARGIS Office du Tourisme"), None);
        assert_eq!(school_hint("A scolaire", ""), Some(SchoolHint::Circuit));
        assert_eq!(hint("RPI Arandon-Passins"), Some(SchoolHint::Circuit));
        assert_eq!(hint("Guérande - Collèges"), Some(SchoolHint::Place));
    }

    #[test]
    fn lignes_a_la_demande() {
        assert!(is_on_demand_name("TAD 45-30", "Beaune la Rolande"));
        assert!(is_on_demand_name("N19", "NAVETTE LONGEVILLE (TAD)"));
        assert!(is_on_demand_name("SAD2", "Service à la Demande Hôpital"));
        assert!(!is_on_demand_name("7", "Stade - Gare"));
    }

    #[test]
    fn hors_navigo_force() {
        assert!(is_forced_out_of_navigo("Château-Thierry"));
        assert!(is_forced_out_of_navigo("Chateau Thierry"));
        assert!(is_forced_out_of_navigo("Nogent-l’Artaud - Charly"));
        assert!(!is_forced_out_of_navigo("Nanteuil - Saâcy"));
        assert!(is_forced_out_of_navigo("Creil"));
        assert!(!is_forced_out_of_navigo("Orry-la-Ville - Coye"));
    }

    #[test]
    fn bus_de_remplacement() {
        assert!(is_rail_name("A"));
        assert!(is_rail_name("p"));
        assert!(!is_rail_name("38"));
        assert!(!is_rail_name("N01"));
        // C31 : bus de remplacement nommé avec le préfixe.
        assert!(is_rail_name("RER B"));
        assert!(is_rail_name("Ligne N"));
        assert!(!is_rail_name("RER"));
    }
}
