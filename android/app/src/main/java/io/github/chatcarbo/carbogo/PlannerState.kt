package io.github.chatcarbo.carbogo

import io.github.chatcarbo.carbogo.core.CancelledTrip
import io.github.chatcarbo.carbogo.core.LatLon
import io.github.chatcarbo.carbogo.core.LegInfo
import io.github.chatcarbo.carbogo.core.LegType
import io.github.chatcarbo.carbogo.core.LineInfo
import io.github.chatcarbo.carbogo.core.PlanInfo
import io.github.chatcarbo.carbogo.core.StationInfo
import java.time.LocalDate
import java.time.ZoneId

enum class Field { FROM, TO }

/** Vélo et marche, au total, des trajets mixtes de l'onglet Écolo (min). */
const val SOBER_MAX_MIN = 30

/** Tuiles des modes sans transport en commun, estimées hors ligne. */
data class Tiles(
    val walk: PlanInfo?,
    /** Vélo personnel, porte à porte (géré comme la marche). */
    val bike: PlanInfo?,
    /** CO₂ économisé par rapport à la voiture (g). */
    val walkSavedG: Int = 0,
    val bikeSavedG: Int = 0,
    /** Vélib, avec les disponibilités en direct ; null tant qu'il n'est pas calculé ou hors zone. */
    val velib: VelibTrip? = null,
    /** Flux Vélib lu : false = en cours ou sans réseau. */
    val velibChecked: Boolean = false,
    /** Vélos en libre-service de la ville du trajet (Vélib, Vélo'v) ; null ailleurs. */
    val bikeShare: BikeShare? = null,
    /** Pas de trajet avec le type de vélo voulu, alors qu'il y en aurait un avec l'autre. */
    val velibOtherKind: Boolean = false,
)

enum class Screen { HOME, SEARCH, PICK, RESULTS, DETAIL, SETTINGS, PREFS, CO2, PETS, ACHIEVEMENTS, TRAFFIC, BOARD, VISITED }

/** Départ ou arrivée : la position du téléphone ou une gare. */
sealed interface Endpoint {
    data object Here : Endpoint
    data class At(val station: StationInfo) : Endpoint
    data class Place(val address: Address) : Endpoint
}

data class GeoPoint(val lat: Double, val lon: Double)

/** Une ligne de « Autour de toi » : prochain départ d'une ligne dans une direction. */
data class NearbyDeparture(
    val station: StationInfo,
    val distanceM: Double,
    val line: UInt,
    val direction: UInt,
    val depart: Int,
    /** Départ suivant de la même ligne dans la même direction. */
    val then: Int? = null,
)

/** Station proche d'un point, avec la marche estimée. */
data class PickStation(val station: StationInfo, val distanceM: Double, val walkMinutes: Int)

/** Tracé d'une ligne sur la carte. */
data class MapLine(val points: List<GeoPoint>, val color: String)

/** Décode une polyline encodée (précision 1e-5). */
fun decodePolyline(encoded: String): List<GeoPoint> {
    val out = ArrayList<GeoPoint>()
    var i = 0
    var lat = 0
    var lon = 0
    while (i < encoded.length) {
        for (k in 0..1) {
            var result = 0
            var shift = 0
            var b: Int
            do {
                b = encoded[i++].code - 63
                result = result or ((b and 0x1f) shl shift)
                shift += 5
            } while (b >= 0x20 && i < encoded.length)
            val delta = if (result and 1 != 0) (result shr 1).inv() else result shr 1
            if (k == 0) lat += delta else lon += delta
        }
        out.add(GeoPoint(lat / 1e5, lon / 1e5))
    }
    return out
}

/** Résultat de la recherche des réglages : une ligne ou une gare à éviter. */
sealed interface AvoidCandidate {
    data class Line(val line: LineInfo) : AvoidCandidate
    data class Station(val station: StationInfo) : AvoidCandidate
}

/** Premier trajet possible quand la recherche ne donne rien : jours après aujourd'hui, minutes depuis minuit. */
data class NextTrip(val dayOffset: Int, val depart: Int, val arriveDayOffset: Int, val arrive: Int)

data class PlannerState(
    /** Réglage de la langue (voir [Lang]). */
    val lang: LangChoice = LangChoice.AUTO,
    val loading: Boolean = true,
    /** Horaires déjà vérifiés : l'accueil et la recherche s'affichent sans attendre leur ouverture. */
    val opensFast: Boolean = false,
    val error: String? = null,
    val noData: Boolean = false,
    val dataVersion: String? = null,
    /** Période des comptages de validations de l'affluence (« 2025-07-01/2026-03-31 »). */
    val crowdPeriod: String? = null,
    // Horaires de la semaine (paquet publié chaque lundi)
    val dataStart: LocalDate? = null,
    val dataLast: LocalDate? = null,
    val dataCheckedAt: Long = 0L,
    val dataBusy: Boolean = false,
    /** Part des horaires déjà téléchargée (0 à 100) ; null avant et après le téléchargement. */
    val dataProgress: Int? = null,
    /** Les horaires téléchargés s'installent. */
    val dataInstalling: Boolean = false,
    /** Premier lancement : les horaires se mettent à jour avant l'accueil, sauf si le voyageur passe. */
    val firstUpdate: Boolean = false,
    /** Résultat de la dernière vérification (« À jour », « En attente du Wi-Fi »…). */
    val dataNote: String? = null,
    /** Nouveau paquet téléchargé, installé au prochain retour à l'accueil. */
    val dataPending: Boolean = false,
    val dataMobile: Boolean = true,
    /** Temps réel hors Île-de-France, que le voyageur peut couper pour ménager son forfait. */
    val regionalLive: Boolean = true,
    /** Pluie probable signalée sur les trajets, que le voyageur peut couper. */
    val rainOn: Boolean = true,
    /** Allure de marche des recherches. */
    val walkPace: WalkPace = WalkPace.NORMALE,
    /** Éviter les escaliers des gares ([Steps]). */
    val avoidSteps: Boolean = false,
    /** Les horaires installés disent où sont les escaliers. */
    val knowsSteps: Boolean = false,
    /** Quarts d'heure pluvieux (numérotés depuis 1970) par secteur, pour les trajets affichés. */
    val rain: Map<RainCell, Set<Long>> = emptyMap(),
    /** Régions installées, en plus des trains. */
    val regions: List<String> = emptyList(),
    /** Région en cours d'ajout, ou qui n'a pas pu l'être. */
    val regionAdd: RegionAdd? = null,
    /** Sources des horaires installés, pour « À propos ». */
    val attribution: List<String> = emptyList(),
    /** Réseaux installés vérifiés par un vrai trajet, et jour de ce trajet (Report.kt). */
    val verified: Map<String, LocalDate> = emptyMap(),
    /** Réseaux installés comparés au calculateur officiel, et jour de la comparaison. */
    val compared: Map<String, LocalDate> = emptyMap(),
    /** Lignes prises à bord, par identifiant, et jour ou mois de ce trajet. */
    val verifiedLines: Map<String, String> = emptyMap(),
    /** Réseaux installés dont les horaires s'arrêtent, et leur dernier jour ; puis ceux du trajet demandé, et d'autour de toi. */
    val ended: Map<String, LocalDate> = emptyMap(),
    val endedTrip: Map<String, LocalDate> = emptyMap(),
    val endedNearby: Map<String, LocalDate> = emptyMap(),
    /** Carte gardée sur le téléphone autour de la position et des trajets ; null si rien n'est encore installé. */
    val offlineView: OfflineView? = null,
    val offlineOn: Boolean = false,
    /** Régions dont on peut garder la carte entière, et celles qui sont choisies. */
    val mapRegions: List<MapRegion> = emptyList(),
    val mapChosen: Set<String> = emptySet(),
    /** Avancement de chaque région choisie, une fois la carte publiée connue. */
    val mapCover: Map<String, RegionCover> = emptyMap(),
    /** Premier lancement : présenter la carte hors ligne et ce que GitHub en voit, avant tout téléchargement. */
    val offlineAsk: Boolean = false,
    /** Version (AAAAMMJJ) et place occupée, en octets. */
    val offlineVersion: String? = null,
    val offlineBytes: Long = 0,
    /** Avancement du téléchargement (0 à 100) ; null hors téléchargement. */
    val offlineProgress: Int? = null,
    val offlineNote: String? = null,
    /** Le téléphone a un accès à Internet qui répond. */
    val online: Boolean = false,
    /** Résultat du dernier export ou import des données. */
    val backupNote: String? = null,
    val lines: Map<UInt, LineInfo> = emptyMap(),
    val screen: Screen = Screen.HOME,
    // Position
    val hasLocationPermission: Boolean = false,
    val location: GeoPoint? = null,
    val locating: Boolean = false,
    val locationIssue: LocationIssue? = null,
    /** Incrémenté à chaque appui sur « Me localiser » : la carte se recentre tout de suite. */
    val recenter: Int = 0,
    val nearby: List<NearbyDeparture> = emptyList(),
    /** Gare dont les horaires sont ouverts depuis la recherche. */
    val board: StationBoard? = null,
    // Recherche
    val from: Endpoint? = null,
    val to: Endpoint? = null,
    val fromText: String = "",
    val toText: String = "",
    val editing: Field? = null,
    val suggestions: List<StationInfo> = emptyList(),
    val addresses: List<Address> = emptyList(),
    /** Arrêts trouvés dans les régions pas encore installées. */
    val regionStops: List<RegionStop> = emptyList(),
    /** La saisie désigne un arrêt d'une région à ajouter, et aucun du réseau installé : ils passent devant. */
    val regionStopsFirst: Boolean = false,
    /** null = maintenant ; sinon minutes depuis minuit. */
    val minutes: Int? = null,
    /** « Arriver à » : `minutes` est l'heure d'arrivée voulue. */
    val arriveBy: Boolean = false,
    /** Jours après aujourd'hui (0 = aujourd'hui), dans la limite du paquet horaires. */
    val dayOffset: Int = 0,
    val plans: List<PlanInfo> = emptyList(),
    /** Sans aucun trajet à l'heure demandée : le premier trouvé ensuite, ou null. */
    val nextTrip: NextTrip? = null,
    /** Recherche de `nextTrip` en cours. */
    val searchingNext: Boolean = false,
    /** Sobre : vélo ou marche (≤ 30 min) jusqu'à une gare, puis transports ; le moins de CO₂ d'abord. */
    val soberPlans: List<PlanInfo> = emptyList(),
    val selected: Int = 0,
    val sort: SortMode = SortMode.RAPIDE,
    val tiles: Tiles? = null,
    /** Évitements valables pour cette recherche seulement (ajoutés depuis un trajet). */
    val tempAvoidLines: Set<UInt> = emptySet(),
    val tempAvoidStations: Set<UInt> = emptySet(),
    val searching: Boolean = false,
    // Préférences
    val avoidModes: Set<UInt> = emptySet(),
    val bikeKind: BikeKind = BikeKind.ANY,
    val avoidLines: Set<UInt> = emptySet(),
    val avoidStations: Set<UInt> = emptySet(),
    val places: List<FavPlace> = emptyList(),
    val trips: List<FavTrip> = emptyList(),
    /** Rappels de départ à venir, le prochain d'abord. */
    val reminders: List<Reminder> = emptyList(),
    val avoidQuery: String = "",
    val avoidCandidates: List<AvoidCandidate> = emptyList(),
    // Choix des stations sur la carte
    val pickField: Field? = null,
    val pickCenter: GeoPoint? = null,
    val pickNearby: List<PickStation> = emptyList(),
    val pickShapes: List<MapLine> = emptyList(),
    /** Stations choisies pour monter (départ) et descendre (arrivée) ; vide = toutes les proches. */
    val fromStations: Set<UInt> = emptySet(),
    val toStations: Set<UInt> = emptySet(),
    // CO₂ et suivi du trajet (« Y aller »)
    val co2: Co2Stats? = null,
    val co2YearView: Boolean = false,
    /** Gares où l'on est passé, la plus récente d'abord ; lues à l'ouverture de « Mon CO₂ ». */
    val visited: List<VisitedStation> = emptyList(),
    val following: Boolean = false,
    /** Message affiché pendant le suivi (« Trajet recalculé… »). */
    val followNote: String? = null,
    /** À pied, le voyageur semble s'être écarté du trajet : bandeau « recalculer ? ». */
    val offRoute: Boolean = false,
    /** Grammes économisés par le trajet qui vient d'arriver, pour la carte d'arrivée. */
    val arrivedSavedG: Int? = null,
    /** Guidage pendant « Y aller » : étape en cours et consigne. */
    val guide: GuideState? = null,
    /** Succès débloqués par le dernier trajet, pour la bannière. */
    val justUnlocked: List<Achievement> = emptyList(),
    // Pets de vache et succès
    val cowUnit: Boolean = false,
    /** g de CO₂e par litre de prout de vache (paquet de données). */
    val fartLitre: Double = FART_LITRE_G,
    /** Panneau des résultats agrandi (carte masquée), retour INS-09 du 18/12. */
    val resultsExpanded: Boolean = false,
    val achievementNotif: Boolean = false,
    val today: DayTotals? = null,
    val achievements: List<AchievementState> = emptyList(),
    /** Chemins piétons dans les rues (IGN), par marche : clé = [walkKey] du tracé d'origine. */
    val streetPaths: Map<String, List<GeoPoint>> = emptyMap(),
    /** Tracé réel des étapes en véhicule du trajet choisi ([rideKey]), pour la carte seulement. */
    val rideShapes: Map<String, List<LatLon>> = emptyMap(),
    /** Manœuvres de ces chemins (même clé), pour la flèche de navigation. */
    val streetSteps: Map<String, List<WalkStep>> = emptyMap(),
    /** Marche guidée : flèche, distance et rue de la prochaine manœuvre. */
    val nav: WalkNav? = null,
    /** Position affichée pendant le suivi : posée sur le chemin piéton quand elle en est proche. */
    val navPoint: GeoPoint? = null,
    /** Cap du voyageur (degrés, 0 = nord) : direction GPS en marche, boussole à l'arrêt. */
    val heading: Float? = null,
    /** Pendant le suivi, le panneau du bas est réduit sauf si on l'agrandit. */
    val guideExpanded: Boolean = false,
    // Temps réel PRIM (relais CarboGO ou clé personnelle)
    val realtime: Boolean = false,
    val relayConfigured: Boolean = false,
    val personalKey: Boolean = false,
    /** Prochains passages par gare (index de gare). */
    val live: Map<UInt, StopLive> = emptyMap(),
    /** Aucun passage en direct reçu : raison de la panne (voir [Outage]). */
    val liveError: String? = null,
    val traffic: Traffic? = null,
    /** Raison de l'échec de la dernière lecture de l'info trafic. */
    val trafficError: String? = null,
    /** Gravité de la perturbation en cours, par ligne (index de ligne). */
    val lineAlerts: Map<UInt, Severity> = emptyMap(),
    /** Gares fermées d'après l'info trafic (TRJ-03) : ni montée ni descente, on marche jusqu'à une gare ouverte. */
    val closedStations: Set<UInt> = emptySet(),
    /** Lignes et tronçons interrompus ou déviés, en cours ou à venir : écartés des recherches pour ce moment. */
    val interruptions: List<Interruption> = emptyList(),
    /** Celles que les trajets proposés contournent : « RER B interrompu entre Antony et Le Guichet », et le message officiel. */
    val avoidedCuts: List<AvoidedCut> = emptyList(),
    /** Courses que les réseaux annoncent supprimées, évitées par la recherche, et l'heure de lecture (minutes depuis 1970). */
    val cancelled: Set<CancelledTrip> = emptySet(),
    val cancelledAt: UInt = 0u,
    /** La liste a été recalculée parce qu'un départ proposé est supprimé. */
    val cancelledAvoided: Boolean = false,
    /** Suivi : un nouveau chemin ou un nouveau trajet est en cours de calcul depuis la position. */
    val rerouting: Boolean = false,
    /** Les mêmes, pour l'info trafic : « Gabriel Péri (Métro 13) : non desservie jusqu'au 20/12 à 4 h 30 ». */
    val closedNotes: List<String> = emptyList(),
    /** Trajets de contournement ajoutés à la liste : index du trajet -> « Évite RER B (interrompu) ». */
    val detours: Map<Int, String> = emptyMap(),
) {
    /** Ce trajet prend-il un train ou un car à réservation obligatoire ? */
    fun needsBooking(plan: PlanInfo): Boolean = plan.legs.any { l -> l.line?.let { lines[it]?.reservation } == true }

    val avoidCount: Int get() = avoidModes.size + (avoidLines + tempAvoidLines).size + (avoidStations + tempAvoidStations).size + (if (avoidSteps) 1 else 0)
    /** -1 = trajet à pied de la tuile. */
    val selectedPlan: PlanInfo? get() = when (selected) {
        PlannerViewModel.WALK_SELECTED -> tiles?.walk
        PlannerViewModel.BIKE_SELECTED -> tiles?.bike
        PlannerViewModel.VELIB_SELECTED -> tiles?.velib?.plan
        in Int.MIN_VALUE..PlannerViewModel.SOBER_SELECTED -> soberPlans.getOrNull(PlannerViewModel.SOBER_SELECTED - selected)
        else -> plans.getOrNull(selected)
    }
    /** Trajet choisi, marches remplacées par le chemin réel dans les rues quand il est connu. */
    val guidedPlan: PlanInfo? get() = selectedPlan?.let { withStreetPaths(it, streetPaths) }
    /** Le même pour la carte : les véhicules y suivent leur tracé. Le guidage, lui, compte les arrêts de `path`. */
    val mapPlan: PlanInfo? get() = guidedPlan?.let { withRideShapes(it, rideShapes) }
}

/** Clé d'une marche : ses deux extrémités d'origine, arrondies à 1 m environ. */
fun walkKey(leg: LegInfo): String? {
    val a = leg.path.firstOrNull() ?: return null
    val b = leg.path.lastOrNull() ?: return null
    return String.format(java.util.Locale.ROOT, "%.5f,%.5f>%.5f,%.5f", a.lat, a.lon, b.lat, b.lon)
}

fun withStreetPaths(plan: PlanInfo, paths: Map<String, List<GeoPoint>>): PlanInfo {
    if (paths.isEmpty()) return plan
    val legs = plan.legs.map { leg ->
        val street = if (leg.kind == LegType.WALK || leg.kind == LegType.BIKE) walkKey(leg)?.let { paths[it] } else null
        if (street == null) leg else leg.copy(path = street.map { LatLon(it.lat, it.lon) })
    }
    return plan.copy(legs = legs)
}

/** Clé d'une étape en véhicule : sa ligne et ses arrêts. */
fun rideKey(leg: LegInfo): String? = leg.line?.takeIf { leg.kind == LegType.RIDE }?.let { "$it:${leg.stations.joinToString(",")}" }

fun withRideShapes(plan: PlanInfo, shapes: Map<String, List<LatLon>>): PlanInfo {
    if (shapes.isEmpty()) return plan
    return plan.copy(legs = plan.legs.map { leg -> rideKey(leg)?.let { shapes[it] }?.let { leg.copy(path = it) } ?: leg })
}

val PARIS: ZoneId = ZoneId.of("Europe/Paris")
