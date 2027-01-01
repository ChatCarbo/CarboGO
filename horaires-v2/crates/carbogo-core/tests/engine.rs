//! Bout en bout : mini GTFS -> paquets -> recherche et itinéraires.

use carbogo_core::{
    CarPosition, Engine, JourneyLeg, JourneyPlan, LegKind, Place, PlanOptions, Section,
};
use chrono::NaiveDate;

const MINI: &str = concat!(
    env!("CARGO_MANIFEST_DIR"),
    "/../carbogo-builder/tests/fixtures/mini"
);

fn engine() -> (tempfile::TempDir, Engine) {
    engine_of(MINI.as_ref())
}

fn engine_of(gtfs: &std::path::Path) -> (tempfile::TempDir, Engine) {
    let dir = tempfile::tempdir().unwrap();
    let start = NaiveDate::from_ymd_opt(2026, 12, 14).unwrap();
    carbogo_builder::run(&carbogo_builder::Options {
        gtfs: gtfs.into(),
        out: dir.path().to_path_buf(),
        start,
        days: 14,
        zstd_level: 1,
        validations: Some(
            concat!(
                env!("CARGO_MANIFEST_DIR"),
                "/../carbogo-builder/tests/fixtures/validations"
            )
            .into(),
        ),
    })
    .unwrap();
    let e = Engine::open(
        &dir.path().join("network.sqlite"),
        &dir.path().join("timetable.bin"),
    )
    .unwrap();
    (dir, e)
}

fn epoch(y: i32, m: u32, d: u32) -> u32 {
    (NaiveDate::from_ymd_opt(y, m, d).unwrap() - NaiveDate::from_ymd_opt(1970, 1, 1).unwrap())
        .num_days() as u32
}

fn station(e: &Engine, name: &str) -> u32 {
    e.network.search(name, 1).unwrap()[0].idx
}

#[test]
fn recherche_et_proximite() {
    let (_d, e) = engine();
    let hits = e.network.search("chat", 5).unwrap();
    assert_eq!(hits[0].name, "Châtelet", "{hits:?}");
    assert!(
        e.network
            .search("thierry", 5)
            .unwrap()
            .iter()
            .any(|s| s.name == "Château-Thierry" && !s.navigo)
    );
    assert!(e.network.search("   ", 5).unwrap().is_empty());
    let near = e.network.nearby(48.8586, 2.3472, 300.0, 5);
    assert_eq!(e.network.station(near[0].0).unwrap().name, "Châtelet");
    assert!(!e.network.line_shapes(0).unwrap().is_empty());
    assert_eq!(e.service_days(), (epoch(2026, 12, 14), epoch(2026, 12, 27)));
}

#[test]
fn itineraire_entre_deux_gares() {
    let (_d, e) = engine();
    let opts = PlanOptions {
        epoch_day: epoch(2026, 12, 14),
        minutes: 7 * 60 + 59,
        ..Default::default()
    };
    let plans = e
        .plan(
            Place::Station(station(&e, "Châtelet")),
            Place::Station(station(&e, "Nation")),
            &opts,
        )
        .unwrap();
    // Le RER rapide (8h02 -> 8h07) arrive le premier.
    let best = &plans[0];
    assert_eq!(
        (best.depart, best.arrive, best.transfers),
        (8 * 60 + 2, 8 * 60 + 7, 0)
    );
    let ride = &best.legs[0];
    assert_eq!(ride.kind, LegKind::Ride);
    let line = e.network.line(ride.line.unwrap()).unwrap();
    assert_eq!(line.short_name, "A");
    assert_eq!(
        e.network.station(ride.direction.unwrap()).unwrap().name,
        "Nation"
    );
    assert_eq!(ride.path.len(), 3);
    // Guidage : gares desservies et heures de passage, de la montée à la descente.
    assert_eq!(ride.stations.len(), 3);
    assert_eq!(ride.times.len(), 3);
    assert_eq!(ride.stations.first(), ride.from_station.as_ref());
    assert_eq!(ride.stations.last(), ride.to_station.as_ref());
    assert_eq!(*ride.times.first().unwrap(), ride.depart);
    assert_eq!(*ride.times.last().unwrap(), ride.arrive);
    assert!(ride.times.windows(2).all(|w| w[0] <= w[1]));
    // Le métro est proposé ensuite.
    assert!(
        plans
            .iter()
            .any(|p| e.network.line(p.legs[0].line.unwrap()).unwrap().short_name == "1")
    );
}

#[test]
fn eviter_le_rer() {
    let (_d, e) = engine();
    let opts = PlanOptions {
        epoch_day: epoch(2026, 12, 14),
        minutes: 7 * 60 + 59,
        avoid_modes: vec![1],
        ..Default::default()
    };
    let plans = e
        .plan(
            Place::Station(station(&e, "Châtelet")),
            Place::Station(station(&e, "Nation")),
            &opts,
        )
        .unwrap();
    assert!(!plans.is_empty());
    for p in &plans {
        for l in p.legs.iter().filter(|l| l.kind == LegKind::Ride) {
            assert_ne!(e.network.line(l.line.unwrap()).unwrap().mode, 1);
        }
    }
    assert_eq!(plans[0].arrive, 8 * 60 + 9);
}

/// Un bateau est noté comme un bus dans `timetable.bin` : éviter les bus ne doit pas
/// l'écarter, éviter les bateaux si.
#[test]
fn prendre_ou_eviter_le_bateau() {
    let (_d, e) = engine();
    let boats = |avoid_modes: Vec<u32>| {
        let opts = PlanOptions {
            epoch_day: epoch(2026, 12, 14),
            minutes: 10 * 60 + 50,
            avoid_modes,
            ..Default::default()
        };
        let (from, to) = (station(&e, "Quai"), station(&e, "Gare de Lyon"));
        let place = Place::Station;
        let mut plans = e.plan(place(from), place(to), &opts).unwrap();
        plans.extend(e.suggest(place(from), place(to), &opts).unwrap());
        plans.retain(|p| {
            p.legs.iter().any(|l| {
                l.line
                    .is_some_and(|i| e.network.line(i).unwrap().mode == 10)
            })
        });
        plans
    };
    let plans = boats(vec![]);
    assert!(!plans.is_empty());
    let c = e.co2(&plans[0]);
    let (m, g) = c.legs[plans[0].legs.iter().position(|l| l.line.is_some()).unwrap()];
    assert!((g - m / 1000.0 * 64.3).abs() < 0.01, "{g} g pour {m} m");
    assert!(!boats(vec![4]).is_empty(), "éviter les bus garde le bateau");
    assert!(boats(vec![10]).is_empty(), "éviter les bateaux l'écarte");
}

#[test]
fn depart_d_un_point_gps() {
    let (_d, e) = engine();
    let opts = PlanOptions {
        epoch_day: epoch(2026, 12, 14),
        minutes: 7 * 60 + 50,
        ..Default::default()
    };
    // À ~200 m de Châtelet.
    let plans = e
        .plan(
            Place::Point {
                lat: 48.8602,
                lon: 2.3450,
            },
            Place::Station(station(&e, "Nation")),
            &opts,
        )
        .unwrap();
    let best = &plans[0];
    assert_eq!(best.legs[0].kind, LegKind::Walk);
    assert!(best.legs[0].arrive > best.legs[0].depart);
    assert_eq!(best.legs[1].kind, LegKind::Ride);
}

#[test]
fn horaires_expires() {
    let (_d, e) = engine();
    let opts = PlanOptions {
        epoch_day: epoch(2027, 3, 1),
        minutes: 480,
        ..Default::default()
    };
    let err = e
        .plan(Place::Station(0), Place::Station(1), &opts)
        .unwrap_err();
    assert!(err.to_string().contains("mets à jour"));
}

#[test]
fn prochains_departs_et_composition_manuelle() {
    let (_d, e) = engine();
    let day = epoch(2026, 12, 14);
    let chatelet = station(&e, "Châtelet");
    let nation = station(&e, "Nation");
    let deps = e.departures(chatelet, day, 7 * 60 + 59, 60, 2).unwrap();
    assert!(!deps.is_empty());
    assert!(deps.windows(2).all(|w| w[0].depart <= w[1].depart));
    assert!(
        deps.iter()
            .all(|d| d.depart >= 7 * 60 + 59 && d.from_station == chatelet)
    );
    // Pas plus de 2 départs par ligne et direction.
    for d in &deps {
        let n = deps
            .iter()
            .filter(|x| (x.line, x.direction) == (d.line, d.direction))
            .count();
        assert!(n <= 2);
    }
    // Deux RER A vers Nation : l'omnibus de 8h00 et le direct de 8h02.
    let rers: Vec<_> = deps
        .iter()
        .filter(|d| e.network.line(d.line).unwrap().short_name == "A" && d.direction == nation)
        .collect();
    assert_eq!(
        rers.iter().map(|d| d.depart).collect::<Vec<_>>(),
        [8 * 60, 8 * 60 + 2]
    );
    let rer = rers[1];
    let stops = e.trip_stops(rer).unwrap();
    let last = stops.iter().find(|s| s.station == nation).unwrap();
    assert_eq!(last.arrive, 8 * 60 + 7);
    let leg = e.ride_leg(rer, last.pos).unwrap();
    assert_eq!(leg.kind, LegKind::Ride);
    assert_eq!((leg.depart, leg.arrive), (8 * 60 + 2, 8 * 60 + 7));
    assert_eq!(leg.from_station, Some(chatelet));
    assert_eq!(leg.to_station, Some(nation));
    assert_eq!(leg.path.len(), leg.stops as usize + 1);
    assert!(e.ride_leg(rer, rer.pos).is_err());
    // Jour hors des horaires : erreur claire.
    assert!(
        e.departures(chatelet, epoch(2027, 3, 1), 480, 60, 2)
            .is_err()
    );
}

#[test]
fn marche_vers_les_gares_voisines() {
    let (_d, e) = engine();
    let chatelet = station(&e, "Châtelet");
    let walks = e.walks_from(chatelet);
    assert!(walks.iter().all(|&(s, m)| s != chatelet && m > 0));
}

#[test]
fn suggestions_toutes_possibilites_bus_a_la_fin() {
    let (_d, e) = engine();
    let chatelet = station(&e, "Châtelet");
    let nation = station(&e, "Nation");
    let opts = PlanOptions {
        epoch_day: epoch(2026, 12, 14),
        minutes: 7 * 60 + 59,
        ..Default::default()
    };
    let plans = e
        .suggest(Place::Station(chatelet), Place::Station(nation), &opts)
        .unwrap();
    let short = |p: &carbogo_core::JourneyPlan| -> Vec<String> {
        p.legs
            .iter()
            .filter_map(|l| l.line)
            .map(|l| e.network.line(l).unwrap().short_name.clone())
            .collect()
    };
    // Le RER A rapide d'abord, et le métro 1 aussi proposé.
    assert_eq!(short(&plans[0]), ["A"]);
    assert_eq!(plans[0].arrive, 8 * 60 + 7);
    assert!(plans.iter().any(|p| short(p) == ["1"]));
    // Pas de doublon exact.
    for (i, a) in plans.iter().enumerate() {
        for b in &plans[i + 1..] {
            assert!(!(a.depart == b.depart && a.arrive == b.arrive && short(a) == short(b)));
        }
    }
}

/// 27/12 : RER B interrompu entre Antony et Le Guichet, l'app proposait encore d'y passer.
#[test]
fn troncon_interrompu_jamais_propose() {
    let (_d, e) = engine();
    let chatelet = station(&e, "Châtelet");
    let nation = station(&e, "Nation");
    let gdl = station(&e, "Gare de Lyon");
    let line = |name: &str| {
        e.network
            .lines()
            .iter()
            .find(|l| l.short_name == name && l.mode != 4)
            .unwrap()
            .idx
    };
    let (m1, rer_a) = (line("1"), line("A"));
    let cut = |line, through| Section {
        line,
        from: gdl,
        to: nation,
        through,
    };
    let rides = |from, to, closed_sections: Vec<Section>| -> Vec<u32> {
        let opts = PlanOptions {
            epoch_day: epoch(2026, 12, 14),
            minutes: 7 * 60 + 59,
            closed_sections,
            ..Default::default()
        };
        let plans = e
            .suggest(Place::Station(from), Place::Station(to), &opts)
            .unwrap();
        plans
            .iter()
            .flat_map(|p| p.legs.iter().filter_map(|l| l.line))
            .collect()
    };
    assert!(rides(chatelet, nation, vec![]).contains(&rer_a));
    // Le tronçon du RER A est interrompu : le métro 1 reste, pas le RER A.
    let left = rides(chatelet, nation, vec![cut(rer_a, false)]);
    assert!(left.contains(&m1) && !left.contains(&rer_a), "{left:?}");
    // Le reste du RER A roule toujours.
    assert!(rides(chatelet, gdl, vec![cut(rer_a, false)]).contains(&rer_a));
    // Les deux lignes interrompues : plus aucun véhicule vers Nation avant le soir.
    let none = rides(chatelet, nation, vec![cut(rer_a, false), cut(m1, false)]);
    assert!(!none.contains(&rer_a) && !none.contains(&m1), "{none:?}");
    // Ligne déviée entre Châtelet et Nation : on traverse, sans desservir Gare de Lyon.
    let detour = Section {
        line: rer_a,
        from: chatelet,
        to: nation,
        through: true,
    };
    assert!(rides(chatelet, nation, vec![detour]).contains(&rer_a));
    assert!(!rides(chatelet, gdl, vec![detour]).contains(&rer_a));
}

#[test]
fn gare_evitee_non_traversee() {
    let (_d, e) = engine();
    let chatelet = station(&e, "Châtelet");
    let nation = station(&e, "Nation");
    let gdl = station(&e, "Gare de Lyon");
    // À 7h59, le métro 1 et le RER A passent tous deux par Gare de Lyon.
    let opts = PlanOptions {
        epoch_day: epoch(2026, 12, 14),
        minutes: 7 * 60 + 59,
        avoid_stations: vec![gdl],
        ..Default::default()
    };
    let plans = e
        .suggest(Place::Station(chatelet), Place::Station(nation), &opts)
        .unwrap();
    let gdl_pos = {
        let s = e.network.station(gdl).unwrap();
        (s.lat, s.lon)
    };
    for p in &plans {
        for l in &p.legs {
            assert!(
                !l.path.contains(&gdl_pos),
                "trajet par Gare de Lyon : {p:?}"
            );
        }
    }
    // Le soir, le bus de remplacement direct (sans Gare de Lyon) reste proposé.
    let soir = PlanOptions {
        minutes: 21 * 60 + 50,
        ..opts
    };
    let plans = e
        .suggest(Place::Station(chatelet), Place::Station(nation), &soir)
        .unwrap();
    assert!(!plans.is_empty());
    assert!(plans.iter().all(|p| {
        p.legs
            .iter()
            .all(|l| l.line.is_none_or(|x| e.network.line(x).unwrap().mode == 4))
    }));
}

#[test]
fn depart_depuis_les_gares_choisies_sur_la_carte() {
    let (_d, e) = engine();
    let chatelet = station(&e, "Châtelet");
    let gdl = station(&e, "Gare de Lyon");
    let nation = station(&e, "Nation");
    let opts = PlanOptions {
        epoch_day: epoch(2026, 12, 14),
        minutes: 7 * 60,
        ..Default::default()
    };
    // Adresse près de Châtelet, mais l'utilisateur ne veut monter qu'à Gare de Lyon.
    let from = Place::Stations {
        lat: 48.8602,
        lon: 2.3450,
        stations: vec![gdl],
    };
    let plans = e.suggest(from, Place::Station(nation), &opts).unwrap();
    assert!(!plans.is_empty());
    for p in &plans {
        assert_eq!(p.legs[0].kind, LegKind::Walk);
        assert_eq!(p.legs[0].to_station, Some(gdl));
        let first_ride = p.legs.iter().find(|l| l.kind == LegKind::Ride).unwrap();
        assert_eq!(first_ride.from_station, Some(gdl));
        assert_ne!(first_ride.from_station, Some(chatelet));
    }
}

#[test]
fn co2_economise_par_rapport_a_la_voiture() {
    let (_d, e) = engine();
    let chatelet = station(&e, "Châtelet");
    let nation = station(&e, "Nation");
    let opts = PlanOptions {
        epoch_day: epoch(2026, 12, 14),
        minutes: 7 * 60 + 59,
        ..Default::default()
    };
    let plans = e
        .suggest(Place::Station(chatelet), Place::Station(nation), &opts)
        .unwrap();
    assert!(!plans.is_empty());
    let f = *e.network.co2();
    for p in &plans {
        let c = e.co2(p);
        assert_eq!(c.legs.len(), p.legs.len());
        // La voiture fait Châtelet → Nation × 1,3 à 160 g/km.
        let (a, b) = (
            e.network.station(chatelet).unwrap(),
            e.network.station(nation).unwrap(),
        );
        let crow = carbogo_core::distance_m((a.lat, a.lon), (b.lat, b.lon));
        assert!((c.car_g - crow / 1000.0 * 1.3 * f.car).abs() < 1.0);
        // Métro et RER émettent bien moins que la voiture.
        let has_bus = p
            .legs
            .iter()
            .any(|l| l.line.and_then(|i| e.network.line(i)).map(|l| l.mode) == Some(4));
        if !has_bus {
            assert!(c.saved_g > 0, "{p:?} {c:?}");
            assert!(c.trip_g < c.car_g / 5.0);
        }
        for (l, &(m, g)) in p.legs.iter().zip(&c.legs) {
            if l.kind != carbogo_core::LegKind::Ride {
                assert_eq!(g, 0.0);
            } else {
                assert!(m > 0.0 && g > 0.0);
            }
        }
    }
}

#[test]
fn arriver_a_l_heure_voulue() {
    let (_d, e) = engine();
    let chatelet = station(&e, "Châtelet");
    let nation = station(&e, "Nation");
    let deadline = 8 * 60 + 30;
    let opts = PlanOptions {
        epoch_day: epoch(2026, 12, 14),
        minutes: deadline,
        ..Default::default()
    };
    let plans = e
        .suggest_arrive_by(Place::Station(chatelet), Place::Station(nation), &opts)
        .unwrap();
    assert!(!plans.is_empty());
    assert!(plans.iter().all(|p| p.arrive <= deadline), "{plans:?}");
    // Le premier part le plus tard possible parmi les trajets sans bus.
    let latest = plans
        .iter()
        .filter(|p| {
            p.legs
                .iter()
                .filter_map(|l| l.line)
                .all(|l| e.network.line(l).unwrap().mode != 4)
        })
        .map(|p| p.depart)
        .max()
        .unwrap();
    assert_eq!(plans[0].depart, latest);
    // Partir à l'heure trouvée donne bien une arrivée avant l'heure voulue.
    let forward = e
        .suggest(
            Place::Station(chatelet),
            Place::Station(nation),
            &PlanOptions {
                minutes: plans[0].depart,
                ..opts
            },
        )
        .unwrap();
    assert!(forward.iter().any(|p| p.arrive <= deadline));
}

#[test]
fn recherche_de_gares_tolerante() {
    let (_d, e) = engine();
    let first = |q: &str| {
        e.network
            .search(q, 5)
            .unwrap()
            .first()
            .map(|s| s.name.clone())
            .unwrap_or_default()
    };
    assert_eq!(first("chatelet"), "Châtelet");
    assert_eq!(first("CHÂTELET"), "Châtelet");
    assert_eq!(first("gare de lyon"), "Gare de Lyon");
    assert_eq!(first("lyon gare"), "Gare de Lyon");
    assert_eq!(first("paris gare du nord"), "Gare du Nord");
    assert_eq!(first("paris nation"), "Nation");
    assert_eq!(first("chateau thierry"), "Château-Thierry");
    assert_eq!(first("gare de l'est"), "Gare de l'Est");
    assert_eq!(first("porte d orleans"), "Porte d'Orléans");
    // À égalité, les gares du forfait Navigo d'abord.
    assert_eq!(first("chateau"), "Versailles Château");
    // La ville compte comme le nom, et ses gares ferrées passent d'abord.
    let paris = e.network.search("paris", 20).unwrap();
    assert!(paris.iter().all(|s| s.city == "Paris"), "{paris:?}");
    assert!(paris.iter().any(|s| s.name == "Nation"));
    assert_eq!(first("vélizy-villacoublay"), "Vélizy 2");
    assert_eq!(first("versailles chateau"), "Versailles Château");
    assert!(e.network.search("zzz", 5).unwrap().is_empty());
    // Un lieu connu par la grande ville voisine, et non par sa commune.
    assert_eq!(first("vélizy 2 de versailles"), "Vélizy 2");
}

#[test]
fn zones_d_arret_pour_le_temps_reel() {
    let (_d, e) = engine();
    let chat = station(&e, "Châtelet");
    let areas = e.network.station_areas(chat);
    assert!(areas.contains(&"A_CHAT_M".to_string()), "{areas:?}");
    assert!(areas.contains(&"A_CHAT_R".to_string()), "{areas:?}");
    assert_eq!(carbogo_core::area_number("IDFM:71264"), Some("71264"));
    assert_eq!(
        carbogo_core::area_number("STIF:StopArea:SP:71264:"),
        Some("71264")
    );
    assert_eq!(
        carbogo_core::area_number("stop_area:IDFM:monomodalStopPlace:47900"),
        Some("47900")
    );
    assert_eq!(carbogo_core::area_number("A_CHAT_M"), None);
}

#[test]
fn affluence_estimee() {
    let (_d, e) = engine();
    let gdl = station(&e, "Gare de Lyon");
    let mercredi = epoch(2026, 12, 16);
    // 8 h et 18 h : heures les plus chargées du jeu d'essai ; midi : inconnu.
    assert_eq!(e.crowd_level(gdl, mercredi, 8 * 60 + 30), 4);
    assert_eq!(e.crowd_level(gdl, mercredi, 18 * 60), 4);
    assert_eq!(e.crowd_level(gdl, mercredi, 12 * 60), 0);
    // Le 25 décembre est un jour férié : profil du dimanche, absent ici.
    assert_eq!(e.crowd_level(gdl, epoch(2026, 12, 25), 8 * 60), 0);
    // Après minuit : 24 h 30 = 0 h 30 le lendemain.
    assert_eq!(e.crowd_level(gdl, epoch(2026, 12, 15), 24 * 60 + 8 * 60), 4);
}

#[test]
fn placement_pour_la_correspondance() {
    let (_d, e) = engine();
    let chat = station(&e, "Châtelet");
    let gdl = station(&e, "Gare de Lyon");
    let nation = station(&e, "Nation");
    let line = |name: &str| {
        e.network
            .lines()
            .iter()
            .find(|l| l.short_name == name)
            .unwrap()
            .idx
    };
    let (m1, ra) = (line("1"), line("A"));
    let ride = |l: u32, s: Vec<u32>| JourneyLeg {
        kind: LegKind::Ride,
        line: Some(l),
        from_station: s.first().copied(),
        to_station: s.last().copied(),
        direction: None,
        depart: 480,
        arrive: 490,
        stops: s.len() as u32 - 1,
        path: Vec::new(),
        times: vec![480; s.len()],
        stations: s,
        trip_id: None,
        service_day: None,
        exit: None,
    };
    let transfer = JourneyLeg {
        kind: LegKind::Transfer,
        line: None,
        from_station: Some(gdl),
        to_station: Some(gdl),
        direction: None,
        depart: 490,
        arrive: 493,
        stops: 0,
        path: Vec::new(),
        stations: Vec::new(),
        times: Vec::new(),
        trip_id: None,
        service_day: None,
        exit: None,
    };
    let plan = JourneyPlan {
        depart: 480,
        arrive: 500,
        transfers: 1,
        legs: vec![
            ride(m1, vec![chat, gdl]),
            transfer,
            ride(ra, vec![gdl, nation]),
        ],
    };
    let p = e.placements(&plan);
    // Venant de Châtelet (au nord-ouest), le quai du RER A est ~80 m en arrière.
    let first = p[0].expect("conseil à Gare de Lyon");
    assert_eq!(first.position, CarPosition::Back, "{first:?}");
    assert!(
        first.offset_m < -50.0 && first.offset_m > -120.0,
        "{first:?}"
    );
    // Pas de conseil pour la marche ni pour la dernière descente.
    assert_eq!(p[1], None);
    assert_eq!(p[2], None);
    // Affluence le long de l'étape : forte à Gare de Lyon à 8 h.
    let (_, peak) = e.leg_crowd(&plan.legs[0], epoch(2026, 12, 16)).unwrap();
    assert_eq!(peak, (4, gdl));
}

#[test]
fn sobre_velo_ou_marche_puis_transports() {
    let (_d, e) = engine();
    let opts = PlanOptions {
        epoch_day: epoch(2026, 12, 14),
        minutes: 7 * 60 + 45,
        ..Default::default()
    };
    // À ~1,2 km de Châtelet : à pied ou à vélo jusqu'à une gare, puis métro ou RER.
    let plans = e
        .suggest_sober(
            Place::Point {
                lat: 48.8650,
                lon: 2.3340,
            },
            Place::Station(station(&e, "Nation")),
            &opts,
        )
        .unwrap();
    assert!(!plans.is_empty());
    assert!(plans.iter().any(|p| p.legs[0].kind == LegKind::Bike));
    let mut last = 0.0;
    for p in &plans {
        assert!(matches!(p.legs[0].kind, LegKind::Bike | LegKind::Walk));
        assert!(p.legs.iter().any(|l| l.kind == LegKind::Ride));
        let soft: u32 = p
            .legs
            .iter()
            .filter(|l| l.from_station.is_none() || l.to_station.is_none())
            .filter(|l| l.kind != LegKind::Ride)
            .map(|l| l.arrive - l.depart)
            .sum();
        assert!(soft <= 31, "{p:?}");
        let g = e.co2(p).trip_g.round();
        assert!(g >= last, "tri par CO₂");
        last = g;
    }
}

/// Prochains passages d'une ligne (retour du 18/12, comme Citymapper) : les
/// courses suivantes du métro 1 de Châtelet à Nation, avec l'heure d'arrivée.
#[test]
fn prochains_passages_d_une_ligne() {
    let (_d, e) = engine();
    let chatelet = station(&e, "Châtelet");
    let nation = station(&e, "Nation");
    let m1 = e
        .network
        .lines()
        .iter()
        .find(|l| l.short_name == "1")
        .unwrap()
        .idx;
    let rides = e
        .next_rides(chatelet, nation, m1, epoch(2026, 12, 14), 7 * 60 + 55, 5)
        .unwrap();
    let times: Vec<(u32, u32)> = rides.iter().map(|(d, a)| (d.depart, *a)).collect();
    assert_eq!(times, [(8 * 60, 8 * 60 + 9), (8 * 60 + 5, 8 * 60 + 15)]);
    assert!(rides.iter().all(|(d, _)| d.line == m1));
    // Au plus `count`, et rien après l'horizon.
    let one = e
        .next_rides(chatelet, nation, m1, epoch(2026, 12, 14), 7 * 60 + 55, 1)
        .unwrap();
    assert_eq!(one.len(), 1);
    let none = e
        .next_rides(chatelet, nation, m1, epoch(2026, 12, 14), 8 * 60 + 6, 5)
        .unwrap();
    assert!(none.is_empty());
}

/// TRJ-02 (retour du 18/12) : un trajet battu sur tous les plans par un autre
/// n'est plus proposé (« RER C puis T1 » à côté de « RER C puis marche », qui
/// part à la même heure et arrive plus tôt sans correspondance).
#[test]
fn trajets_domines_ecartes() {
    let (_d, e) = engine();
    let chatelet = station(&e, "Châtelet");
    let nation = station(&e, "Nation");
    let line = |name: &str| {
        e.network
            .lines()
            .iter()
            .find(|l| l.short_name == name && l.mode != 4)
            .unwrap()
            .idx
    };
    let pos = |s: u32| {
        let st = e.network.station(s).unwrap();
        (st.lat, st.lon)
    };
    let ride = |l: u32, depart: u32, arrive: u32| JourneyLeg {
        kind: LegKind::Ride,
        line: Some(l),
        from_station: Some(chatelet),
        to_station: Some(nation),
        direction: Some(nation),
        depart,
        arrive,
        stops: 2,
        path: vec![pos(chatelet), pos(nation)],
        stations: vec![chatelet, nation],
        times: vec![depart, arrive],
        trip_id: None,
        service_day: None,
        exit: None,
    };
    let plan = |legs: Vec<JourneyLeg>, transfers: u32| JourneyPlan {
        depart: legs[0].depart,
        arrive: legs.last().unwrap().arrive,
        transfers,
        legs,
    };
    let fast = plan(vec![ride(line("A"), 482, 487)], 0);
    // Part plus tôt, arrive plus tard, même ligne : battu.
    let slow = plan(vec![ride(line("A"), 480, 500)], 0);
    // Métro : arrive plus tard mais émet moins que le RER, il reste.
    let metro = plan(vec![ride(line("1"), 480, 489)], 0);
    // Même départ et même arrivée que le rapide, une correspondance de plus : battu.
    let mut twice = ride(line("A"), 484, 487);
    twice.path = vec![pos(nation), pos(nation)];
    let detour = plan(vec![ride(line("A"), 482, 484), twice], 1);
    // Copie exacte d'un autre : rien ne le bat strictement, il reste (ROUT-16).
    let kept = e.drop_dominated(vec![
        fast.clone(),
        slow,
        metro.clone(),
        detour,
        fast.clone(),
    ]);
    assert_eq!(kept, vec![fast.clone(), metro, fast]);
}

/// Retour du 25/12 : une adresse à quelques minutes à pied était proposée « par la gare »,
/// deux marches bout à bout, faute de véhicule plus rapide.
#[test]
fn adresse_proche_a_pied_sans_detour_par_une_gare() {
    let (_d, e) = engine();
    // Au sud de Châtelet, l'arrivée entre le départ et la gare.
    let from = (48.8530, 2.3470);
    let to = (48.8565, 2.3470);
    let point = |(lat, lon): (f64, f64)| Place::Point { lat, lon };
    let opts = PlanOptions {
        epoch_day: epoch(2026, 12, 14),
        minutes: 20 * 60,
        ..Default::default()
    };
    let direct = carbogo_core::walk_minutes(carbogo_core::distance_m(from, to), opts.walk_speed);
    let on_foot = |plans: &[JourneyPlan]| -> JourneyPlan {
        let mut found = plans
            .iter()
            .filter(|p| p.legs.iter().all(|l| l.kind != LegKind::Ride));
        let plan = found.next().expect("trajet à pied").clone();
        // Marcher une minute plus tard n'est pas un autre trajet (« Aussi à 20:01 »).
        assert!(found.next().is_none(), "{plans:?}");
        assert_eq!(plan.legs.len(), 1, "{plan:?}");
        assert_eq!(plan.legs[0].kind, LegKind::Walk);
        assert_eq!(plan.legs[0].path, [from, to]);
        assert_eq!(plan.arrive - plan.depart, direct);
        assert_eq!(
            (plan.legs[0].depart, plan.legs[0].arrive),
            (plan.depart, plan.arrive)
        );
        plan
    };
    let plans = e.suggest(point(from), point(to), &opts).unwrap();
    assert_eq!(on_foot(&plans).depart, opts.minutes);
    // « Arriver à » : partir juste à temps.
    let plans = e.suggest_arrive_by(point(from), point(to), &opts).unwrap();
    assert_eq!(on_foot(&plans).arrive, opts.minutes);
    // Une gare choisie sur la carte n'impose pas le détour non plus.
    let chosen = Place::Stations {
        lat: to.0,
        lon: to.1,
        stations: vec![station(&e, "Châtelet")],
    };
    on_foot(&e.suggest(point(from), chosen, &opts).unwrap());
}

#[test]
fn sortie_a_prendre_en_arrivant() {
    let (dir, e) = engine();
    let gdl = station(&e, "Gare de Lyon");
    let metro = e.network.lines().iter().find(|l| l.id == "M1").unwrap().idx;
    let rer = e
        .network
        .lines()
        .iter()
        .find(|l| l.id == "RERA")
        .unwrap()
        .idx;
    let last = |to: Place| {
        let opts = PlanOptions {
            epoch_day: epoch(2026, 12, 14),
            minutes: 7 * 60 + 55,
            max_walk_m: 600.0,
            ..Default::default()
        };
        let plans = e
            .plan(Place::Station(station(&e, "Châtelet")), to, &opts)
            .unwrap();
        plans[0].legs.last().unwrap().clone()
    };
    // Près du boulevard Diderot : sortie 1, et le chemin part d'elle.
    let leg = last(Place::Stations {
        lat: 48.8455,
        lon: 2.3718,
        stations: vec![gdl],
    });
    assert_eq!(leg.kind, LegKind::Walk);
    let exit = leg.exit.unwrap();
    assert_eq!(
        (exit.code.as_str(), exit.name.as_str()),
        ("1", "boulevard Diderot")
    );
    assert_eq!(leg.path, [(exit.lat, exit.lon), (48.8455, 2.3718)]);
    // Arrivée dans une gare : on n'en sort pas.
    assert_eq!(last(Place::Station(gdl)).exit, None);

    let code = |line: u32, lat: f64, lon: f64| {
        (e.network.exit_towards(gdl, line, (lat, lon))).map(|x| x.code)
    };
    assert_eq!(code(metro, 48.8434, 2.3770).as_deref(), Some("2"));
    assert_eq!(code(rer, 48.8434, 2.3770).as_deref(), Some("2"));
    // La sortie 3 n'est qu'une entrée : jamais conseillée, même juste devant.
    assert_ne!(code(metro, 48.8424, 2.3724).as_deref(), Some("3"));
    // La meilleure n'a ni numéro ni nom : rien à dire. Le RER n'y accède pas.
    assert_eq!(code(metro, 48.8466, 2.3768), None);
    assert!(code(rer, 48.8466, 2.3768).is_some());
    // Une gare sans sorties connues.
    let nation = station(&e, "Nation");
    assert_eq!(e.network.exit_towards(nation, metro, (48.85, 2.39)), None);

    let reopen = |change: &str| {
        let net = dir.path().join("network.sqlite");
        let copy = dir.path().join("autre.sqlite");
        std::fs::copy(&net, &copy).unwrap();
        let db = rusqlite::Connection::open(&copy).unwrap();
        db.execute_batch(change).unwrap();
        drop(db);
        Engine::open(&copy, &dir.path().join("timetable.bin")).unwrap()
    };
    let at = (48.8455, 2.3718);
    // Ligne absente des sorties : celles du train voisin, jamais celles du métro.
    let forget = format!("DELETE FROM exit_lines WHERE line_idx = {rer};");
    let other = reopen(&forget);
    assert_eq!(other.network.exit_towards(gdl, rer, at), None);
    let other = reopen(&format!(
        "{forget} UPDATE lines SET mode = 6 WHERE line_idx = {metro};"
    ));
    let found = other.network.exit_towards(gdl, rer, at);
    assert_eq!(found.unwrap().code, "1");
    // Paquet plus ancien, sans les tables.
    let old = reopen("DROP TABLE station_exits; DROP TABLE exit_lines;");
    assert_eq!(old.network.exit_towards(gdl, metro, at), None);
}

/// Le temps nécessaire pour changer, et le premier véhicule qui arrive ensuite.
#[test]
fn changement_et_vehicule_suivant() {
    let (_d, e) = engine();
    let [chat, gdl, nation] = ["Châtelet", "Gare de Lyon", "Nation"].map(|n| station(&e, n));
    let line = |name: &str, mode: u32| {
        let mut lines = e.network.lines().iter();
        lines
            .find(|l| l.short_name == name && l.mode == mode)
            .unwrap()
            .idx
    };
    let (metro, rer) = (line("1", 0), line("A", 1));
    let leg = |kind, line, from, to, depart, arrive| JourneyLeg {
        kind,
        line,
        from_station: Some(from),
        to_station: Some(to),
        direction: None,
        depart,
        arrive,
        stops: 0,
        path: Vec::new(),
        stations: Vec::new(),
        times: Vec::new(),
        trip_id: None,
        service_day: None,
        exit: None,
    };
    let plan = |first: u32, walk: Option<u32>, depart: u32| {
        let mut legs = vec![leg(LegKind::Ride, Some(first), chat, gdl, 480, 482)];
        legs.extend(walk.map(|m| leg(LegKind::Transfer, None, gdl, gdl, 482, 482 + m)));
        legs.push(leg(
            LegKind::Ride,
            Some(rer),
            gdl,
            nation,
            depart,
            depart + 3,
        ));
        JourneyPlan {
            depart: 480,
            arrive: depart + 3,
            transfers: 1,
            legs,
        }
    };
    let mut opts = PlanOptions {
        epoch_day: epoch(2026, 12, 14),
        ..Default::default()
    };
    let change = |p: &JourneyPlan, o: &PlanOptions| {
        let c = e.changes(p, o);
        assert_eq!(c.len(), p.legs.len());
        assert!(c[..c.len() - 1].iter().all(Option::is_none), "{c:?}");
        let c = c.last().unwrap().unwrap();
        (c.needed, c.next.map(|n| (n.depart, n.arrive)))
    };
    // Le métro de 8 h 10 arrive avant le RER omnibus de 8 h 06.
    let missed = plan(metro, None, 484);
    assert_eq!(change(&missed, &opts), (2, Some((490, 495))));
    assert_eq!(change(&plan(metro, Some(3), 485), &opts).0, 3);
    // D'un RER à l'autre, 4 min au moins, même si la marche en demande moins.
    assert_eq!(change(&plan(rer, Some(3), 484), &opts).0, 4);
    // Le métro évité ne compte pas.
    opts.avoid_modes = vec![0];
    assert_eq!(change(&missed, &opts).1, Some((486, 500)));
    opts.avoid_modes.clear();
    // Plus rien ensuite.
    assert_eq!(change(&plan(metro, None, 491), &opts).1, None);
}

/// « Sans escaliers » : on ne prend pas le métro là où il y en a, on peut y passer à bord, et une
/// gare dont l'accès est inconnu ne compte pas.
#[test]
fn sans_escaliers() {
    let (dir, e) = engine();
    let line = |id: &str| e.network.lines().iter().find(|l| l.id == id).unwrap().idx;
    let (metro, rer) = (line("M1"), line("RERA"));
    let (chatelet, gdl, nation) = (
        station(&e, "Châtelet"),
        station(&e, "Gare de Lyon"),
        station(&e, "Nation"),
    );
    let lines = |e: &Engine, from: u32, to: Place, step_free: bool| -> Vec<u32> {
        let opts = PlanOptions {
            epoch_day: epoch(2026, 12, 14),
            minutes: 7 * 60 + 59,
            max_walk_m: 600.0,
            step_free,
            ..Default::default()
        };
        let mut out = Vec::new();
        for p in e.suggest(Place::Station(from), to, &opts).unwrap() {
            assert!(!step_free || p.legs.iter().all(|l| l.exit.is_none()));
            out.extend(p.legs.iter().filter_map(|l| l.line));
        }
        out
    };
    assert!(e.network.knows_steps());
    let nation_at = Place::Station(nation);
    assert!(lines(&e, chatelet, nation_at.clone(), false).contains(&metro));
    let free = lines(&e, chatelet, nation_at.clone(), true);
    assert!(free.contains(&rer) && !free.contains(&metro), "{free:?}");
    assert!(lines(&e, gdl, nation_at.clone(), true).contains(&metro));

    let reopen = |change: &str| {
        let copy = dir.path().join("autre.sqlite");
        std::fs::copy(dir.path().join("network.sqlite"), &copy).unwrap();
        let db = rusqlite::Connection::open(&copy).unwrap();
        db.execute_batch(change).unwrap();
        drop(db);
        Engine::open(&copy, &dir.path().join("timetable.bin")).unwrap()
    };
    // Gare de Lyon a des escaliers : le RER A la traverse, mais on n'y descend plus.
    let stairs = reopen(&format!(
        "UPDATE step_free SET ok = 0 WHERE station_idx = {gdl};"
    ));
    assert!(lines(&stairs, chatelet, nation_at.clone(), true).contains(&rer));
    assert!(!lines(&stairs, chatelet, Place::Station(gdl), true).contains(&rer));
    // Horaires d'avant la V2.5 : rien n'est connu, aucun métro ni train n'est proposé.
    let old = reopen("DROP TABLE step_free;");
    assert!(!old.network.knows_steps());
    let rides = lines(&old, chatelet, nation_at.clone(), true);
    assert!(
        !rides.contains(&metro) && !rides.contains(&rer),
        "{rides:?}"
    );
    assert!(lines(&old, chatelet, nation_at, false).contains(&metro));
}

/// Deux trains par heure et pas de métro : les deux sont proposés, même quand le second part
/// après la fenêtre de 20 min (demande du 31/12). Un train une heure plus tard n'est pas ajouté.
#[test]
fn deux_trains_par_heure() {
    use std::io::Write;
    let gtfs = tempfile::tempdir().unwrap();
    for f in std::fs::read_dir(MINI).unwrap() {
        let f = f.unwrap();
        std::fs::copy(f.path(), gtfs.path().join(f.file_name())).unwrap();
    }
    let add = |file: &str, rows: &str| {
        let path = gtfs.path().join(file);
        let mut f = std::fs::OpenOptions::new().append(true).open(path).unwrap();
        f.write_all(rows.as_bytes()).unwrap();
    };
    add(
        "trips.txt",
        "TRP,SEM,p_2\nTRP,SEM,p_3\nTRP,SEM,a_1\nTRP,SEM,a_2\nTRP,SEM,a_3\n",
    );
    add("stops.txt", "AMONT,Amont,48.9000,2.6000,5,0,,,\n");
    add(
        "stop_times.txt",
        "p_2,08:11:00,08:11:00,MEAUX,1\np_2,09:10:00,09:10:00,CHTH,2\n\
         p_3,09:11:00,09:11:00,MEAUX,1\np_3,10:10:00,10:10:00,CHTH,2\n\
         a_1,07:30:00,07:30:00,AMONT,1\na_1,07:35:00,07:35:00,MEAUX,2\n\
         a_2,07:38:00,07:38:00,AMONT,1\na_2,07:43:00,07:43:00,MEAUX,2\n\
         a_3,07:51:00,07:51:00,AMONT,1\na_3,07:56:00,07:56:00,MEAUX,2\n",
    );
    let (_d, e) = engine_of(gtfs.path());
    let (meaux, chth) = (station(&e, "Meaux"), station(&e, "Château-Thierry"));
    let at = |minutes: u32, avoid_modes: Vec<u32>| PlanOptions {
        epoch_day: epoch(2026, 12, 14),
        minutes,
        avoid_modes,
        ..Default::default()
    };
    let departs = |plans: Vec<JourneyPlan>| plans.iter().map(|p| p.depart).collect::<Vec<_>>();
    let (from, to) = (Place::Station(meaux), Place::Station(chth));
    let leave = |m, avoid| departs(e.suggest(from.clone(), to.clone(), &at(m, avoid)).unwrap());
    assert_eq!(leave(7 * 60 + 35, vec![]), [7 * 60 + 41, 8 * 60 + 11]);
    // Le train de 9 h 11 part une heure juste après celui de 8 h 11.
    assert_eq!(leave(8 * 60, vec![]), [8 * 60 + 11]);
    // Les modes évités le restent.
    assert!(leave(7 * 60 + 35, vec![2]).is_empty());
    // « Arriver à » : le plus tardif, puis celui d'avant.
    let arrive = |m| {
        departs(
            e.suggest_arrive_by(from.clone(), to.clone(), &at(m, vec![]))
                .unwrap(),
        )
    };
    assert_eq!(arrive(9 * 60 + 15), [8 * 60 + 11, 7 * 60 + 41]);
    // Avec un changement, le train suivant non plus ne fait pas attendre : 7 h 51 et pas 7 h 38.
    let amont = Place::Station(station(&e, "Amont"));
    let plans = e
        .suggest(amont, to.clone(), &at(7 * 60 + 15, vec![]))
        .unwrap();
    assert_eq!(departs(plans), [7 * 60 + 30, 7 * 60 + 51]);
}
