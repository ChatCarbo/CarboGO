// Temps réel des régions ajoutées par la V2.5, en essai (relay-essai/README.md).
//
// Même forme que FEEDS dans relay/src/flux.js, où ces lignes iront après l'essai. Les adresses,
// clés d'accès comprises, sont celles des fiches publiques de transport.data.gouv.fr.
//
// Vérifié les 25 et 26/12/2026, réseau par réseau : les courses du flux sont dans les horaires
// de l'app, aux mêmes arrêts et à des heures voisines. Non repris :
// - identifiants de course différents : Cars de Corse, Chamonix Bus, RTCA (Carcassonne),
//   Sankéo (Perpignan), Zest (Menton), Rubis (Bourg-en-Bresse), BUSS (Saintes), Cars Région
//   Loire, Tout'enbus (Aubenas), BreizhGo 22, 29 et 56, Sud (Martinique) ;
// - arrêts différents : STAS (Saint-Étienne), Citibus (Narbonne) ;
// - heures douteuses, à revoir : TCVO (Orange, décalées de plusieurs heures), TLP (Tarbes),
//   carSud (Le Tampon) et Agglobus (Cayenne), où plusieurs courses ont plus de 15 min d'écart ;
// - retard toujours à zéro, sans suivi réel visible : Ondéa (Aix-les-Bains) ;
// - flux à jour une fois sur deux, sinon vieux de 20 min : BreizhGo 35, Tilt (Lannion), Ar bus
//   (Landerneau) ;
// - serveur injoignable : Tango (Nîmes), Centre et Nord (Martinique), Distribus (Lamballe) ;
// - format SIRI seulement : La Rochelle, Pau, Niort, Saint-Brieuc et d'autres.

const pan = (name) => `https://proxy.transport.data.gouv.fr/resource/${name}`;

export const NEW_FEEDS = {
  // Pays de la Loire
  naolib: [pan("naolib-nantes-gtfs-rt-trip-update")], // Naolib (Nantes)
  aleop: [pan("aleop-pdl-gtfs-rt-trip-update")], // Aléop (cars des Pays de la Loire)
  irigo: ["https://ara-api.enroute.mobi/irigo/gtfs/trip-updates"], // Irigo (Angers Loire)
  setram: ["https://eur.mecatran.com/utw/ws/gtfsfeed/realtime/lemans?apiKey=73334a124f3a1654141d6979113106450f291d15"], // SETRAM (Le Mans)
  "lila-presqu-ile": [pan("lila-presquile-cap-atlantique-gtfs-rt-trip-update")], // Lila Presqu'île (Guérande)
  illygo: ["https://pysae.com/api/v2/groups/illygo/gtfs-rt"], // Illygo (Le Gesnois Bilurien)
  choletbus: ["https://app.mecatran.com/utw/ws/gtfsfeed/realtime/choletbus?apiKey=0b0f0b6035007b7f1243311973401c294e6a0143"], // Choletbus
  brevibus: ["https://pysae.com/api/v2/groups/brevibus/gtfs-rt"], // Brévibus (Sud Estuaire)
  reso: ["https://gtfs-rt.infra-hubup.fr/reso/realtime"], // Réso (Pays Sabolien)
  // Bretagne
  star: [pan("star-rennes-integration-gtfs-rt-trip-update")], // STAR (Rennes)
  bibus: [pan("bibus-brest-gtfs-rt-trip-update")], // Bibus (Brest)
  izilo: ["https://feed-rdla-lorient.ratpdev.com/GTFS-RT"], // Izilo (Lorient)
  kiceo: [pan("kiceo-vannes-gtfs-rt-trip-update")], // Kicéo (Vannes)
  qub: ["https://feed-qub-quimper.ratpdev.com/GTFS-RT_tripUpdate/gtfs-rt.bin"], // Qub (Quimper)
  mat: [pan("mat-st-malo-gtfs-rt")], // MAT (Saint-Malo)
  glazgo: ["https://api.pysae.com/api/v4/groups/glazgo/gtfs-rt"], // Glazgo (Auray, Quiberon)
  "guingamp-paimpol-mobilite": [pan("axeo-guingamp-gtfs-rt-trip-update")], // Guingamp-Paimpol Mobilité
  surf: [pan("surf-fougeres-gtfs-rt-trip-update")], // SURF (Fougères)
  pondibus: ["https://pysae.com/api/v2/groups/pondibus/gtfs-rt"], // PondiBUS (Pontivy)
  // Nouvelle-Aquitaine
  tbm: ["https://bdx.mecatran.com/utw/ws/gtfsfeed/realtime/bordeaux?apiKey=opendata-bordeaux-metropole-flux-gtfs-rt"], // TBM (Bordeaux)
  "txik-txak": ["https://app.mecatran.com/utw/ws/gtfsfeed/realtime/txiktxak?apiKey=0f64273f070b7d4621002040646e180d374e5373"], // TXIK TXAK (Pays Basque)
  "navette-aeroport": ["https://zenbus.net/gtfs/rt/poll.proto?dataset=bordeaux-navettes-aeroport"], // Navette Aéroport de Bordeaux
  vitalis: ["https://data.grandpoitiers.fr/data-fair/api/v1/datasets/offre-de-transport-du-reseau-vitalis/metadata-attachments/poitiers.pbf"], // Vitalis (Poitiers)
  mobius: [pan("mobius-angouleme")], // Möbius (Angoulême)
  "tempo-bus": ["https://api.pysae.com/api/v4/groups/agen/gtfs-rt"], // Tempo Bus (Agen)
  respire: ["https://zenbus.net/gtfs/rt/poll.proto?dataset=iledere75923021"], // RespiRé (Ile de Ré)
  "sarlat-bus": ["https://zenbus.net/gtfs/rt/poll.proto?dataset=Sarlat"], // Sarlat Bus (Sarlat-la-Canéda)
  // Occitanie
  tisseo: ["https://api.tisseo.fr/opendata/gtfsrt/GtfsRt.pb"], // Tisséo (Toulouse)
  lio: ["https://lio.2cloud.app/api/gtfsrt/2.0/tripupdates/LIO65-6765-2617-7480/bin"], // liO (cars d'Occitanie)
  tam: ["https://gtfsproxy.e-tam.fr/COMMON/TripUpdate.pb"], // TaM (Montpellier)
  beemob: ["https://feed-beemob-beziers.ratpdev.com/GTFS-RT_tripUpdate/gtfs-rt.bin"], // beeMob (Béziers)
  "cap-bus": ["https://zenbus.net/gtfs/rt/poll.proto?dataset=agdecapbus68429531"], // Cap'Bus (Agde)
  "transp-or": [pan("transpor-gtfs-rt-trip-update")], // Transp'Or (Mauguio)
  "navettes-la-mongie": ["https://zenbus.net/gtfs/rt/poll.proto?dataset=bigorre-mongie"], // Navettes Bagnères-de-Bigorre - La Mongie
  "ales-y": ["https://alesy.plateforme-2cloud.com/api/gtfsrt/2.0/tripupdates/ALESY-6574-4401-7572/bin"], // Ales'Y (Alès)
  "sete-agglopole-mobilite": ["https://sete.ceccli.com/gtfs/TripUpdates.pb"], // Sète Agglopôle Mobilité
  uggo: ["https://cagr.2cloud.app/api/gtfsrt/2.0/tripupdates/CAGR-3920-8301-5738/bin"], // UGGO (Bagnols-sur-Cèze)
  ole: ["https://ole.plateforme-2cloud.com/api/gtfsrt/2.0/tripupdates/OLE-2187-9024-3517/bin"], // Olé (Lunel)
  alliance: ["https://zenbus.net/gtfs/rt/poll.proto?dataset=auch-alliance"], // Alliance (Auch)
  tum: ["https://zenbus.net/gtfs/rt/poll.proto?dataset=MAX"], // TUM (Mende)
  lisatis: ["https://zenbus.net/gtfs/rt/poll.proto?dataset=lavaur"], // LISATIS (Lavaur)
  "figeac-le-bus": ["https://zenbus.net/gtfs/rt/poll.proto?dataset=figeac"], // Figeac - Le Bus
  // Auvergne-Rhône-Alpes
  "cars-region-isere": ["https://api.oura3.cityway.fr/dataflow/horaire-tr/download?provider=ISERE&dataFormat=GTFS-RT&dataProfil=OPENDATA"], // Cars Région Isère
  transaltitude: ["https://api.oura3.cityway.fr/dataflow/horaire-tr/download?provider=TRANSALTITUDE&dataFormat=GTFS-RT&dataProfil=OPENDATA"], // Transaltitude (Isère)
  t2c: [pan("t2c-clermont-gtfs-rt-trip-update")], // T2C (Clermont-Ferrand)
  "tac-mobilite": [pan("tac-annemasse-gtfs-rt-trip-update")], // TAC Mobilité (Annemasse)
  "l-va": [pan("lva-vienne-gtfs-rt")], // L'va (Vienne)
  "eva-d": ["https://evad.nuamouv.com/tempsreel/api/gtfs-rt/trip_update"], // EVA'D (Pays d'Evian Vallée d'Abondance)
  "navettes-saisonnieres-tignes": ["https://zenbus.net/gtfs/rt/poll.proto?dataset=tignes"], // Navettes saisonnières Tignes
  "navettes-saisonnieres-val-d-isere": ["https://zenbus.net/gtfs/rt/poll.proto?dataset=valdisere"], // Navettes saisonnières Val d'Isère (Val-d'Isère)
  "navettes-hivernales-de-l-alpe-d-huez": ["https://zenbus.net/gtfs/rt/poll.proto?dataset=alpe-huez"], // Navettes hivernales de l'Alpe d'Huez
  "navettes-saisonnieres-valmobus": ["https://zenbus.net/gtfs/rt/poll.proto?dataset=valmorel"], // Navettes saisonnières Valmobus (Les Avanchers-Valmorel)
  citea: [pan("citea-valence-gtfs-rt-trip-update")], // Citéa (Valence, Romans)
  ruban: ["https://app.pysae.com/api/v2/groups/keolis-9cc4/gtfs-rt"], // Ruban (Bourgoin-Jallieu)
  mobivie: [pan("mobivie-vichy-gtfs-rt-trip-update")], // Mobivie (Vichy)
  montelibus: [pan("montelibus-montelimar-gtfs-rt-trip-update")], // Montelibus (Montélimar)
  "rlv-mobilites": [pan("riom-rlv-mobilites-gtfs-rt-trip-update")], // RLV Mobilités (Riom)
  aleo: ["https://api.pysae.com/api/v4/groups/moulins/gtfs-rt"], // Aléo (Moulins)
  maelis: [pan("maelis-montlucon-gtfs-rt-trip-update")], // Maelis (Montluçon)
  "j-ybus": [pan("jybus-rumilly-gtfs-rt-trip-update")], // J'ybus (Rumilly)
  colibri: ["https://api.oura3.cityway.fr/dataflow/realtime/stop-monitoring?Provider=COLIBRI&DataFormat=GTFS-RT"], // Colibri (Miribel)
  // Provence-Alpes-Côte d'Azur
  zou: ["https://proxy-data.zou.maregionsud.fr/GTFS-RT/GTFS-RT_trips_ZOU_proximite.pb"], // ZOU ! Proximité
  "zou-express-et-marseille-nice": ["https://proxy-data.zou.maregionsud.fr/GTFS-RT/GTFS-RT_trips_ZOU_express.pb"], // ZOU ! Express et Marseille - Nice
  "lignes-d-azur": ["https://ara-api.enroute.mobi/rla/gtfs/trip-updates"], // Lignes d'Azur (Nice)
  "reseau-mistral": ["https://feed-rdtpm-toulon.ratpdev.com/TripUpdate/GTFS-RT"], // Réseau Mistral (Toulon)
  orizo: ["https://api.maas-fr.cityway.fr/dataflow/horaire-tc-tr/download?provider=ORIZO&dataFormat=gtfs-rt"], // Orizo (Avignon)
  palmbus: [pan("palmbus-cannes-gtfs-rt-trip-update")], // Palmbus (Cannes)
  "pays-des-ecrins": ["https://app.pysae.com/api/v2/groups/pays-des-ecrins/gtfs-rt"], // Bus du Pays des Écrins
  "le-bus": ["https://api.pysae.com/api/v4/groups/agglobus-cavem/gtfs-rt"], // Le Bus (Fréjus, Saint-Raphaël)
  tedbus: ["https://pysae.com/api/v2/groups/draguignan/gtfs-rt"], // TEDbus (Draguignan)
  "c-mon-bus": ["https://app.pysae.com/api/v2/groups/cavaillon/gtfs-rt"], // C'mon bus (Cavaillon)
  "l-agglo-en-bus": ["https://gtfs-rt.infra-hubup.fr/cagtd/realtime"], // L'Agglo en Bus (Gap)
  "le-taco": ["https://api.pysae.com/api/v4/groups/transdev-var-taco/gtfs-rt"], // Le TACO (Coeur du Var)
  // Corse
  "a-citadina": ["https://pysae.com/api/v2/groups/porto-vecchio/gtfs-rt"], // A Citadina (Porto-Vecchio)
  // La Réunion
  "reu-80934": ["https://pysae.com/api/v2/groups/car-jaune/gtfs-rt"], // Car Jaune
  "reu-80676": [pan("alterneo-civis-gtfs-rt-trip-update")], // Alternéo (Saint-Pierre)
};
