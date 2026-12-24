// Temps réel hors Île-de-France (V2.1) : flux GTFS-RT publiés sur transport.data.gouv.fr.
//
// Clé : préfixe des identifiants de course dans les paquets de l'app (« prefix » dans
// crates/carbogo-builder/regions.toml ; un test vérifie qu'ils existent tous). Les adresses
// sont celles des fiches publiques, y compris leurs clés d'accès, que les producteurs publient.
//
// Réseaux qui ont un temps réel non repris ici, vérifié le 24/12/2026 :
// - identifiants de course différents de ceux des horaires, donc aucun rapprochement sûr :
//   Artis (Arras), Léo (Auxerre), Marinéo (Boulogne-sur-Mer), Semo (Louviers),
//   Transvilles (Valenciennes) ;
// - format SIRI seulement : Filibus (Chartres), DK'Bus (Dunkerque), Ginko (Besançon),
//   Évolity (Montbéliard), CTS (Strasbourg, avec une clé à demander) ;
// - serveur injoignable : TCAT (Troyes).

const pan = (name) => `https://proxy.transport.data.gouv.fr/resource/${name}`;
const oise = (provider) => `https://api.oisemob.cityway.fr/dataflow/horaire-tc-tr/download?provider=${provider}&dataFormat=gtfs-rt`;
const rouen = (provider) => `https://api.mrn.cityway.fr/dataflow/horaire-tc-tr/download?provider=${provider}&dataFormat=gtfs-rt`;
/** Agrégat normand (Atoumod) : le même fichier pour tous ses réseaux. */
const NORMANDIE = pan("atoumod-gtfs-rt-trip-update");
const SNCF = pan("sncf-gtfs-rt-trip-updates");
const REMI = "https://api.okina.fr/gateway/cvl/gtfsrt/trip-updates?useoriginalId=true";

export const FEEDS = {
  // Centre-Val de Loire
  tao: ["https://ara-api.enroute.mobi/tao/gtfs/trip-updates"], // TAO (Orléans)
  tours: ["https://data.filbleu.fr/ws-tr/gtfs-rt/opendata/trip-updates"], // Fil Bleu (Tours)
  bourges: [pan("agglobus-bourges-gtfs-rt-trip-update")], // AggloBus (Bourges)
  blois: ["https://app.mecatran.com/utw/ws/gtfsfeed/realtime/blois?apiKey=7a0d1031460836674e76041e7a78011813347f04"], // Azalys (Blois)
  vendome: ["https://pysae.com/api/v2/groups/vendome/gtfs-rt"], // Move (Vendôme)
  vierzon: [pan("le-vib-vierzon-gtfs-rt-trip-update")], // Le Vib' (Vierzon)
  chinon: ["https://cvlmobilite.plateforme-2cloud.com/api/gtfsrt/2.0/tripupdates/CVLMOBILITE-4423-7657-4931/bin"], // CVL Mobilité (Chinon)
  "nogent-le-rotrou": ["https://api.pysae.com/api/v4/groups/nosbus/gtfs-rt"], // Nosbus (Nogent-le-Rotrou)
  // Hauts-de-France
  corolis: [oise("COROLIS_URB")], // Corolis (Beauvais)
  "corolis-inter": [oise("COROLIS_INT")], // Corolis interurbain
  axo: [oise("AXO")], // AXO (Creil)
  tic: [oise("TIC_URB")], // TIC (Compiègne)
  "tic-inter": [oise("TIC_INT")], // TIC interurbain
  lille: [pan("ilevia-lille-gtfs-rt")], // Ilévia (Lille)
  amiens: [pan("ametis-amiens-gtfs-rt-trip-update")], // Ametis (Amiens)
  "lens-bethune": ["https://ara-api.enroute.mobi/tadao_production/gtfs"], // Tadao (Lens, Béthune)
  calais: ["https://zenbus.net/gtfs/rt/poll.proto?dataset=sitac-calais-rt&src=true"], // SITAC (Calais)
  "saint-omer": [pan("mouveo-saint-omer-gtfs-rt-trip-update")], // Mouvéo (Saint-Omer)
  hazebrouck: ["https://gtfs-rt.infra-hubup.fr/hopbus/realtime"], // Hop'Bus (Hazebrouck)
  "crepy-en-valois": [oise("CYPRE")], // Mobi (Crépy-en-Valois)
  noyon: [oise("LIBBUS")], // Lib'Bus (Noyon)
  clermont: [oise("LEBUS")], // Le Bus (Clermont)
  chantilly: [oise("CCAC")], // Aire'Mob (Chantilly)
  "pont-sainte-maxence": [oise("TOHM")], // TOHM (Pont-Sainte-Maxence)
  chambly: [oise("PASSTHELLE")], // PassThelle Bus (Chambly)
  meru: [oise("SABLONS")], // Sablons Bus (Méru)
  "estrees-saint-denis": [oise("HOPLA")], // Hoplà (Estrées-Saint-Denis)
  liancourt: [oise("LELIBELLULE")], // Libellule (Liancourt)
  // Normandie
  rouen: [rouen("TCAR"), rouen("TNI"), rouen("TAE")], // Astuce (Rouen)
  "le-havre": ["https://opendata.transports-lia.fr/gtfs-rt/TripUpdate.pb"], // LiA (Le Havre)
  cherbourg: ["https://app.pysae.com/api/v2/groups/transdev-cotentin/gtfs-rt"], // Cap Cotentin (Cherbourg)
  dieppe: [pan("deepmob-dieppe-gtfs-rt-trip-update")], // DeepMob (Dieppe)
  lisieux: [pan("astrobus-lisieux-gtfs-rt-trip-update")], // Astrobus (Lisieux)
  bolbec: ["https://app.pysae.com/api/v4/groups/caux-seine-agglo/gtfs-rt"], // Rezo'Bus (Bolbec)
  granville: [pan("neva-granville-gtfs-rt-trip-update")], // Néva (Granville)
  fecamp: [pan("ficibus-fecamp-gtfs-rt-trip-update")], // Ficibus (Fécamp)
  flers: ["https://flers-agglo.plateforme-2cloud.com/api/gtfsrt/2.0/tripupdates/FLERS-5197-3181-6523/bin?network=104"], // Némus (Flers)
  honfleur: [pan("hobus-honfleur-gtfs-rt-trip-update")], // Hobus (Honfleur)
  yvetot: [pan("vikibus-yvetot-gtfs-rt-trip-update")], // Vikibus (Yvetot)
  barentin: [NORMANDIE], // MOCA (Barentin)
  bernay: ["https://zenbus.net/gtfs/rt/poll.proto?src=true&dataset=bernay"], // I'Bus (Bernay)
  caen: [NORMANDIE], // Twisto (Caen)
  alencon: [NORMANDIE], // Altobus (Alençon)
  bayeux: [NORMANDIE], // Bybus (Bayeux)
  "bagnoles-de-l-orne": [NORMANDIE], // Bagnoles (Bagnoles-de-l'Orne)
  "saint-lo": [NORMANDIE], // SLAM (Saint-Lô)
  // Bourgogne-Franche-Comté
  dijon: [pan("divia-dijon-gtfs-rt-trip-update")], // Divia (Dijon)
  dole: [pan("tgd-dole-gtfs-rt-trip-update")], // Grandole Mobilités (Dole)
  beaune: [pan("beaune-cote-et-bus-gtfs-rt-trip-update")], // Côte&Bus (Beaune)
  vesoul: [pan("moova-vesoul-gtfs-rt-trip-update")], // Moova (Vesoul)
  "cosne-cours-sur-loire": ["https://api.pysae.com/api/v4/groups/coeur-de-loire/gtfs-rt"], // Papillon (Cosne-Cours-sur-Loire)
  // Grand Est
  reims: [pan("fluo-citura-reims-gtfs-rt")], // Grand Reims Mobilités
  mouveo: [pan("fluo-mouveo-eprenay-gtfs-rt-trip-update")], // Mouvéo (Épernay)
  sitac: [pan("fluo-sitac-chalons-gtfs-rt-trip-update")], // SITAC (Châlons)
  nancy: [pan("fluo-stan-nancy-gtfs-rt-trip-update")], // Stan (Nancy)
  "nancy-peripherie": [pan("fluo-sub-nancy-gtfs-rt-trip-update")], // SUB (Nancy, périphérie)
  metz: [pan("lemet-metz-gtfs-rt-trip-update")], // Le Met' (Metz)
  mulhouse: [pan("solea-mulhouse-gtfs-rt")], // Soléa (Mulhouse)
  thionville: [pan("fluo-temob-thionville-gtfs-rt")], // TeMo'b (Thionville)
  "charleville-mezieres": [pan("fluo-tac-ardenne-gtfs-rt")], // TAC (Charleville-Mézières)
  epinal: [pan("fluo-imagine-epinal-gtfs-rt-trip-update")], // Imagine (Épinal)
  "saint-louis": [pan("fluo-distribus-stlouis-gtfs-rt-trip-update")], // Distribus (Saint-Louis)
  forbach: [pan("fluo-forbus-forbach-gtfs-rt-trip-update")], // Forbus (Forbach)
  longwy: [pan("tgl-longwy-gtfs-rt-trip-update")], // TGL (Longwy)
  "saint-die-des-vosges": [pan("fluo-sylvia-stdie-des-vosges-gtfs-rt-trip-update")], // Sylvia (Saint-Dié-des-Vosges)
  "saint-avold": [pan("fluo-transavold-saint-avold-gtfs-rt")], // Transavold (Saint-Avold)
  verdun: [pan("fluo-rezo-verdun-gtfs-rt-trip-update")], // Rézo (Verdun)
  "bar-le-duc": [pan("fluo-tub-bar-le-duc-gtfs-rt")], // TUB (Bar-le-Duc)
  selestat: [pan("fluo-tis-selestat-gtfs-rt-trip-update")], // Elsa (Sélestat)
  obernai: [pan("fluo-passo-obernai-gtfs-rt-trip-update")], // Pass'O (Obernai)
  toul: [pan("fluo-colibri-terres-touloises-gtfs-rt-trip-update")], // Colibri (Toul)
  "pont-a-mousson": [pan("fluo-lebus-pontamousson-gtfs-rt")], // Le Bus (Pont-à-Mousson)
  "dombasle-sur-meurthe": [pan("fluo-sel-et-vermois-gtfs-rt-trip-update")], // Navette Sel et Vermois (Dombasle-sur-Meurthe)
  luneville: ["https://pysae.com/api/v2/groups/luneo/gtfs-rt"], // Lunéo (Lunéville)
  "maizieres-les-metz": [pan("fluo-rivconnect-rives-de-moselle-gtfs-rt")], // Riv'Connect (Maizières-lès-Metz)
};

/** Paquets sans préfixe : le réseau se reconnaît au début de l'identifiant. */
const UNPREFIXED = [
  [/^REMI_?\d+:/, [REMI]], // cars Rémi
  [/^ATOUMOD004:/, [pan("transurbain-evreux-gtfs-rt-trip-update")]], // Transurbain (Évreux)
  [/^ATOUMOD007:/, [NORMANDIE]], // SN'go! (Vernon) : son propre flux est vide
];

/**
 * Numéro d'un train SNCF : « OCESN876550F1187_F:TER:…:20270531 » -> « 876550 ». L'identifiant
 * entier change à chaque nouvelle version des horaires, alors que ceux de l'app ont quelques
 * jours ; le numéro, lui, est unique pour un jour donné dans le flux.
 */
export function trainNumber(id) {
  return /^OCE[A-Z]+(\d+)/.exec(id)?.[1] ?? null;
}

/** Où chercher une course de l'app : { urls, prefix, id (dans le flux), train? }, ou null sans temps réel. */
export function locate(trip) {
  const train = trainNumber(trip);
  if (train) return { urls: [SNCF], prefix: "", id: trip, train };
  for (const [re, urls] of UNPREFIXED) if (re.test(trip)) return { urls, prefix: "", id: trip };
  const colon = trip.indexOf(":");
  const key = trip.slice(0, colon);
  if (colon < 1 || !Object.hasOwn(FEEDS, key)) return null;
  return { urls: FEEDS[key], prefix: `${key}:`, id: trip.slice(colon + 1) };
}
