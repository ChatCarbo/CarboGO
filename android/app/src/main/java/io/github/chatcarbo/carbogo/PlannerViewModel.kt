package io.github.chatcarbo.carbogo

import android.net.NetworkCapabilities
import android.net.Network
import android.net.ConnectivityManager
import android.annotation.SuppressLint
import android.app.Application
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.chatcarbo.carbogo.core.CarboException
import io.github.chatcarbo.carbogo.core.CarboGo
import io.github.chatcarbo.carbogo.core.DepartureInfo
import io.github.chatcarbo.carbogo.core.InternalException
import io.github.chatcarbo.carbogo.core.LatLon
import io.github.chatcarbo.carbogo.core.LegInfo
import io.github.chatcarbo.carbogo.core.LegType
import io.github.chatcarbo.carbogo.core.LineInfo
import io.github.chatcarbo.carbogo.core.NearbyStation
import io.github.chatcarbo.carbogo.core.PlaceArg
import io.github.chatcarbo.carbogo.core.Co2FactorsInfo
import io.github.chatcarbo.carbogo.core.PlanInfo
import io.github.chatcarbo.carbogo.core.PlanRequest
import io.github.chatcarbo.carbogo.core.StationInfo
import io.github.chatcarbo.carbogo.ui.LOCATION_PERMISSIONS
import io.github.chatcarbo.carbogo.ui.hexColor
import io.github.chatcarbo.carbogo.ui.lineLabel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.roundToInt

enum class Field { FROM, TO }

/** Minutes de marche d'un trajet. */
fun walkMinutes(plan: PlanInfo): Int =
    plan.legs.filter { it.kind != LegType.RIDE && it.kind != LegType.BIKE }.sumOf { (it.arrive - it.depart).toInt() }

fun usesBus(plan: PlanInfo, lines: Map<UInt, LineInfo>): Boolean =
    plan.legs.any { leg -> leg.kind == LegType.RIDE && leg.line?.let { lines[it]?.mode } == 4u }

/** Durée porte à porte d'un trajet (min). */
fun bikeMinutes(plan: PlanInfo): Int =
    plan.legs.filter { it.kind == LegType.BIKE }.sumOf { (it.arrive - it.depart).toInt() }

fun duration(plan: PlanInfo): Int = plan.arrive.toInt() - plan.depart.toInt()

/** Fenêtre de « Rapide » : départs dans les 20 min qui suivent l'heure demandée (arrivées dans les 20 min avant, en « Arriver à »). */
const val RAPID_WINDOW_MIN = 20

private fun inWindow(plan: PlanInfo, at: Int?, arriveBy: Boolean): Boolean =
    at == null || if (arriveBy) plan.arrive.toInt() >= at - RAPID_WINDOW_MIN else plan.depart.toInt() <= at + RAPID_WINDOW_MIN

/**
 * Le plus rapide : le temps de trajet le plus court parmi les trajets de la
 * fenêtre (voir [RAPID_WINDOW_MIN]), à égalité l'arrivée la plus tôt (le départ
 * le plus tardif en « Arriver à »). Sans trajet dans la fenêtre : l'arrivée la plus tôt.
 */
fun fastestIndex(plans: List<PlanInfo>, arriveBy: Boolean, at: Int? = null): Int? {
    val time = compareBy<IndexedValue<PlanInfo>> { if (arriveBy) -it.value.depart.toInt() else it.value.arrive.toInt() }
    val soon = plans.withIndex().filter { inWindow(it.value, at, arriveBy) }
    return soon.minWithOrNull(compareBy<IndexedValue<PlanInfo>> { duration(it.value) }.then(time).thenBy { it.value.transfers })?.index
        ?: plans.withIndex().minWithOrNull(time.thenBy { it.value.transfers })?.index
}

/** Écart (min) d'un trajet sur un autre : arrivée plus tardive, ou départ plus tôt en « Arriver à ». */
fun lateness(plan: PlanInfo, ref: PlanInfo, arriveBy: Boolean): Int =
    if (arriveBy) ref.depart.toInt() - plan.depart.toInt() else plan.arrive.toInt() - ref.arrive.toInt()

/**
 * Ordre d'une liste de trajets :
 * - Rapide : le temps de trajet le plus court parmi les départs des 20 min qui
 *   suivent l'heure demandée, puis les autres par heure ;
 * - Confort : le moins de correspondances, puis le moins de marche ;
 * - Écolo : le moins de CO₂, puis l'heure.
 * Les trajets qui empruntent une ligne interrompue passent toujours à la fin.
 * La répartition entre onglets est faite par [resultTabs].
 */
fun sortPlans(
    plans: List<PlanInfo>,
    mode: SortMode,
    arriveBy: Boolean = false,
    at: Int? = null,
    blocked: (PlanInfo) -> Boolean = { false },
): List<IndexedValue<PlanInfo>> {
    val indexed = plans.withIndex().toList()
    val time = compareBy<IndexedValue<PlanInfo>> { if (arriveBy) -it.value.depart.toInt() else it.value.arrive.toInt() }
    val sorted = when (mode) {
        SortMode.RAPIDE -> {
            val (soon, later) = indexed.partition { inWindow(it.value, at, arriveBy) }
            soon.sortedWith(compareBy<IndexedValue<PlanInfo>> { duration(it.value) }.then(time).thenBy { it.value.transfers }) +
                later.sortedWith(time.thenBy { it.value.transfers })
        }
        SortMode.CONFORT -> indexed.sortedWith(
            compareBy<IndexedValue<PlanInfo>>({ it.value.transfers }, { walkMinutes(it.value) }).then(time),
        )
        SortMode.ECOLO -> indexed.sortedWith(compareBy<IndexedValue<PlanInfo>> { it.value.co2G }.then(time))
    }
    return sorted.sortedBy { blocked(it.value) }
}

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
)

enum class Screen { HOME, SEARCH, PICK, RESULTS, DETAIL, SETTINGS, PREFS, CO2, PETS, ACHIEVEMENTS, TRAFFIC }

/** Départ ou arrivée : la position du téléphone ou une gare. */
sealed interface Endpoint {
    data object Here : Endpoint
    data class At(val station: StationInfo) : Endpoint
    data class Place(val address: Address) : Endpoint
}

data class GeoPoint(val lat: Double, val lon: Double)

/** Une ligne de « Autour de vous » : prochain départ d'une ligne dans une direction. */
data class NearbyDeparture(
    val station: StationInfo,
    val distanceM: Double,
    val line: UInt,
    val direction: UInt,
    val depart: Int,
)

/** « Autour de vous » : arrêts à moins de cette distance, tous regardés (200 est le plafond du cœur). */
private const val NEARBY_M = 800.0
private const val NEARBY_STATIONS = 200u

/** Lignes gardées pour « Autour de vous », les plus proches. */
private const val NEARBY_MAX = 12

/** Parmi elles, places données à la gare la plus proche quand des bus ont tout pris. */
private const val NEARBY_RAIL = 4

/**
 * Prochains départs des [stations], données de la plus proche à la plus lointaine : une ligne et une direction une seule
 * fois, à l'arrêt le plus proche. Un arrêt sans départ ne prend la place de personne : à Épernon, six arrêts de car
 * vides pendant les vacances cachaient la gare (vu dans la V2 le 28/12). La liste pleine sans aucune ligne [rail], la gare ou
 * la station la plus proche qui a des départs remplace les lignes les plus lointaines.
 */
internal fun nearbyRows(
    stations: List<NearbyStation>,
    rail: (UInt) -> Boolean,
    departures: (UInt) -> List<DepartureInfo>,
): List<NearbyDeparture> {
    val seen = HashSet<Pair<UInt, UInt>>()
    fun rows(n: NearbyStation) = departures(n.station.idx).groupBy { it.line to it.direction }.values.map { same ->
        val d = same.first()
        NearbyDeparture(n.station, n.distanceM, d.line, d.direction, d.depart.toInt())
    }
    val near = stations.asSequence().flatMap(::rows).filter { seen.add(it.line to it.direction) }.take(NEARBY_MAX).toList()
    val station = if (near.size < NEARBY_MAX || near.any { rail(it.line) }) emptyList() else {
        stations.asSequence().filter { n -> n.station.lines.any(rail) }
            .map { n -> rows(n).filter { rail(it.line) }.take(NEARBY_RAIL) }
            .firstOrNull { it.isNotEmpty() }.orEmpty()
    }
    return (near.take(NEARBY_MAX - station.size) + station).sortedBy { it.depart }
}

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

/** Début du service (4 h) et nombre de jours suivants essayés quand une recherche ne donne rien. */
private const val SERVICE_START = 240
const val NEXT_TRIP_DAYS = 3

data class PlannerState(
    val loading: Boolean = true,
    /** Horaires déjà vérifiés : l'accueil et la recherche s'affichent sans attendre leur ouverture. */
    val opensFast: Boolean = false,
    val error: String? = null,
    val noData: Boolean = false,
    val dataVersion: String? = null,
    /** Zones tarifaires connues dans le paquet ; sinon, aucun badge Navigo (C32). */
    val navigoKnown: Boolean = true,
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
    /** Résultat de la dernière vérification (« À jour », « En attente du Wi-Fi »…). */
    val dataNote: String? = null,
    /** Nouveau paquet téléchargé, installé au prochain retour à l'accueil. */
    val dataPending: Boolean = false,
    val dataMobile: Boolean = true,
    /** Carte hors ligne : option activée, style local (null = carte en ligne), version, état. */
    val offlineMap: Boolean = false,
    val offlineStyle: String? = null,
    /** Style lu : on sait quelle carte afficher. */
    val mapChosen: Boolean = false,
    val offlineVersion: String? = null,
    val offlineBusy: Boolean = false,
    /** Avancement du téléchargement (0 à 100) ; null hors téléchargement. */
    val offlineProgress: Int? = null,
    val offlineNote: String? = null,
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
    // Recherche
    val from: Endpoint? = null,
    val to: Endpoint? = null,
    val fromText: String = "",
    val toText: String = "",
    val editing: Field? = null,
    val suggestions: List<StationInfo> = emptyList(),
    val addresses: List<Address> = emptyList(),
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
    val avoidLines: Set<UInt> = emptySet(),
    val avoidStations: Set<UInt> = emptySet(),
    val places: List<FavPlace> = emptyList(),
    val trips: List<FavTrip> = emptyList(),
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
    /** Réglage de la langue (voir [Lang]). */
    val lang: LangChoice = LangChoice.AUTO,
    /** g de CO₂e par litre de prout de vache (paquet de données). */
    val fartLitre: Double = FART_LITRE_G,
    /** Panneau des résultats agrandi (carte masquée), retour INS-09 du 18/12. */
    val resultsExpanded: Boolean = false,
    val achievementNotif: Boolean = false,
    val today: DayTotals? = null,
    val achievements: List<AchievementState> = emptyList(),
    /** Chemins piétons dans les rues (IGN), par marche : clé = [walkKey] du tracé d'origine. */
    val streetPaths: Map<String, List<GeoPoint>> = emptyMap(),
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
    /** Suivi : un nouveau chemin ou un nouveau trajet est en cours de calcul depuis la position. */
    val rerouting: Boolean = false,
    /** Les mêmes, pour l'info trafic : « Gabriel Péri (Métro 13) : non desservie jusqu'au 20/12 à 4 h 30 ». */
    val closedNotes: List<String> = emptyList(),
    /** Trajets de contournement ajoutés à la liste : index du trajet -> « Évite RER B (interrompu) ». */
    val detours: Map<Int, String> = emptyMap(),
) {
    val avoidCount: Int get() = avoidModes.size + (avoidLines + tempAvoidLines).size + (avoidStations + tempAvoidStations).size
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

val PARIS: ZoneId = ZoneId.of("Europe/Paris")

/** Ce que l'accueil tire du moteur et du compteur de CO₂, lu hors du fil principal pour ne pas retarder l'affichage. */
private class Loaded(c: CarboGo, val manifest: DataManifest?, ledger: Co2Ledger) {
    val lines = c.lines().associateBy { it.idx }
    val version = c.dataVersion()
    val factors = c.co2Factors()
    val navigoKnown = c.navigoKnown()
    val crowdPeriod = c.crowdPeriod()

    // « Mois au vert » se valide au début du mois suivant, même sans nouveau trajet.
    val co2 = LocalDate.now(PARIS).let { today ->
        ledger.unlockNew(today)
        ledger.stats(today)
    }
}

class PlannerViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = Prefs(app).also { it.migrateDefaults() }
    private val ledger = Co2Ledger(app)
    private val walkRouter = WalkRouter(app.cacheDir)
    private val velib = VelibClient(app)
    private val rt = RealtimeClient(app)
    private var liveJob: Job? = null
    private var foreground = false
    private var lastTouch = 0L
    private var streetJob: Job? = null
    private var co2Factors: Co2FactorsInfo? = null
    private val _state = MutableStateFlow(
        PlannerState(
            avoidModes = prefs.avoidModes,
            avoidLines = prefs.avoidLines,
            avoidStations = prefs.avoidStations,
            places = prefs.places,
            trips = prefs.trips,
            sort = sortModeOf(prefs.sort) ?: SortMode.RAPIDE,
            cowUnit = prefs.cowUnit,
            lang = prefs.lang,
            achievementNotif = prefs.achievementNotif,
            opensFast = CarboData.opensFast(app),
        ),
    )
    val state: StateFlow<PlannerState> = _state

    private var core: CarboGo? = null
    private var searchJob: Job? = null
    private var planJob: Job? = null
    private var avoidJob: Job? = null
    private var stationCache = HashMap<UInt, StationInfo>()

    private val dataUpdater = DataUpdater(app)
    private var dataJob: Job? = null
    private val offlineMap = OfflineMap(app)
    private var mapJob: Job? = null

    init {
        Lang.apply(app)
        CarboData.watchCrashes(app)
        watchNetwork()
        viewModelScope.launch {
            // Tout de suite et à part : sinon les horaires attendraient la première image.
            val opening = launch { load(null) }
            val style = withContext(Dispatchers.IO) { if (prefs.offlineMap) offlineMap.style() else null }
            _state.update {
                it.copy(
                    offlineMap = prefs.offlineMap,
                    offlineStyle = style,
                    offlineVersion = if (style != null) offlineMap.version() else null,
                    mapChosen = true,
                    realtime = rt.available,
                )
            }
            opening.join()
            checkData(force = false)
            checkOfflineMap(force = false)
        }
        // « Arrêter » dans la notification de guidage.
        viewModelScope.launch {
            var seen = GuideNotes.stopRequests.value
            GuideNotes.stopRequests.collect { n ->
                if (n != seen) {
                    seen = n
                    stopFollowing()
                }
            }
        }
    }

    /**
     * Ouvre le paquet horaires (le plus récent : installé, embarqué ou téléchargé).
     * [previous] : moteur en service, lors de l'installation des horaires de la semaine.
     */
    private suspend fun load(previous: CarboGo?) {
        try {
            val c = withContext(Dispatchers.IO) { CarboData.open(getApplication(), previous) }
            core = c
            stationCache = HashMap()
            if (c == null) {
                _state.update { it.copy(loading = false, noData = true) }
                return
            }
            val d = withContext(Dispatchers.IO) { Loaded(c, CarboData.installed(getApplication()), ledger) }
            co2Factors = d.factors
            _state.update {
                it.copy(
                    loading = false,
                    noData = false,
                    lines = d.lines,
                    dataVersion = d.version,
                    navigoKnown = d.navigoKnown,
                    crowdPeriod = d.crowdPeriod,
                    dataStart = d.manifest?.serviceStart,
                    dataLast = d.manifest?.lastDay,
                    dataCheckedAt = prefs.dataCheckedAt,
                    dataMobile = prefs.dataMobile,
                    dataPending = false,
                    // Les numéros de gares et de lignes ont pu changer avec le paquet.
                    avoidLines = prefs.avoidLines,
                    avoidStations = prefs.avoidStations,
                    places = prefs.places,
                    trips = prefs.trips,
                    co2 = d.co2,
                    fartLitre = d.factors.fartLitre.takeIf { h -> h > 0 } ?: FART_LITRE_G,
                )
            }
            _state.value.location?.let { refreshNearby(it) }
            if (previous == null) onOpened()
            _state.update { it.copy(realtime = rt.available, relayConfigured = rt.relayConfigured, personalKey = rt.hasPersonalKey) }
            val cached = withContext(Dispatchers.IO) { rt.cachedTraffic() }
            applyTraffic(cached)
            startLive()
        } catch (e: Exception) {
            _state.update { it.copy(loading = false, error = tr(e.message ?: e.toString(), "Could not open the timetables.")) }
        }
    }

    /**
     * Horaires de la semaine : au plus une vérification par 20 h (ou sur demande).
     * Téléchargement sur tout réseau ; si le voyageur a coupé le réseau mobile, en Wi-Fi seulement,
     * sauf appui sur « Vérifier maintenant » ou horaires qui expirent dans moins de 3 jours.
     */
    fun checkData(force: Boolean) {
        if (dataJob?.isActive == true || core == null || _state.value.dataInstalling) return
        val now = System.currentTimeMillis()
        // Ce qui attendait le Wi-Fi part dès qu'il est là, ou que le réseau mobile est permis.
        val canResume = prefs.dataWaiting && (prefs.dataMobile || !dataUpdater.metered())
        if (!force && !canResume && now - prefs.dataCheckedAt < 20 * 3_600_000L) {
            viewModelScope.launch { if (withContext(Dispatchers.IO) { CarboData.hasUpdate(getApplication()) }) onDataReady() }
            return
        }
        dataJob = viewModelScope.launch {
            _state.update { it.copy(dataBusy = true, dataProgress = null, dataNote = if (force) null else it.dataNote) }
            val last = _state.value.dataLast
            val expiring = last == null || !last.isAfter(LocalDate.now(PARIS).plusDays(2))
            val outcome = withContext(Dispatchers.IO) { dataUpdater.check(force || prefs.dataMobile || expiring, ::onDataProgress) }
            if (outcome !is DataUpdater.Outcome.Failed) prefs.dataCheckedAt = System.currentTimeMillis()
            prefs.dataWaiting = outcome is DataUpdater.Outcome.WaitingWifi
            val note = when (outcome) {
                DataUpdater.Outcome.UpToDate -> tr("Horaires à jour", "Timetables up to date")
                is DataUpdater.Outcome.Ready -> tr("Nouveaux horaires téléchargés", "New timetables downloaded")
                is DataUpdater.Outcome.WaitingWifi ->
                    tr("Nouveaux horaires disponibles (${outcome.manifest.downloadSize / 1_000_000} Mo) : téléchargement au prochain Wi-Fi", "New timetables available (${outcome.manifest.downloadSize / 1_000_000} MB): download on next Wi-Fi")
                is DataUpdater.Outcome.Failed -> tr("Vérification impossible : ${outcome.reason}", "Check failed: ${outcome.reason}")
            }
            _state.update { it.copy(dataBusy = false, dataProgress = null, dataNote = note, dataCheckedAt = prefs.dataCheckedAt) }
            if (outcome is DataUpdater.Outcome.Ready) onDataReady()
        }
    }

    private fun onDataProgress(pct: Int) = _state.update { it.copy(dataProgress = pct) }

    /**
     * Premier lancement d'une version sans paquet horaires (F-Droid) : télécharge celui
     * de la semaine puis ouvre le cœur. L'appui sur le bouton vaut accord sur réseau mobile.
     */
    fun downloadFirstData() {
        if (dataJob?.isActive == true || core != null) return
        dataJob = viewModelScope.launch {
            _state.update { it.copy(dataBusy = true, dataProgress = null, dataNote = null) }
            val outcome = withContext(Dispatchers.IO) { dataUpdater.check(allowMetered = true, ::onDataProgress) }
            if (outcome is DataUpdater.Outcome.Ready) {
                prefs.dataCheckedAt = System.currentTimeMillis()
                _state.update { it.copy(dataProgress = null, dataInstalling = true) }
                load(null)
                _state.update { it.copy(dataBusy = false, dataInstalling = false, dataNote = if (core == null) tr("Horaires illisibles : réessayez", "Unreadable timetables: please try again") else null) }
            } else {
                val why = (outcome as? DataUpdater.Outcome.Failed)?.reason ?: tr("aucun paquet pour cette version", "no package for this version")
                _state.update { it.copy(dataBusy = false, dataProgress = null, dataNote = tr("Téléchargement impossible : $why", "Download failed: $why")) }
            }
        }
    }

    /** Fichiers relus depuis le lancement : une autre recherche sans résultat n'y changerait rien. */
    private var reread = false

    /**
     * Une recherche échoue ou ne trouve rien : les horaires sont peut-être abîmés sur le téléphone.
     * Ils sont relus en entier, une fois par lancement, et reconstruits au besoin ; la recherche
     * affichée est alors relancée.
     */
    fun checkIntact() {
        viewModelScope.launch {
            if (reread) return@launch
            reread = true
            if (!withContext(Dispatchers.IO) { CarboData.forgetIfDamaged(getApplication()) }) return@launch
            _state.update { it.copy(error = tr("Horaires abîmés sur le téléphone : reconstruction en cours…", "Timetables damaged on the phone: rebuilding…")) }
            prefs.dataCheckedAt = 0
            if (withContext(Dispatchers.IO) { CarboData.canReinstall(getApplication()) }) {
                try {
                    installNow()
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    // L'ancien moteur ne répond plus : on repart de zéro.
                    load(null)
                }
                _state.update { it.copy(error = null) }
                when (_state.value.screen) {
                    Screen.RESULTS, Screen.DETAIL -> plan()
                    Screen.SEARCH -> refreshSuggestions()
                    else -> {}
                }
            } else {
                _state.update { it.copy(error = tr("Horaires abîmés sur le téléphone : ils seront téléchargés de nouveau, puis installés au retour à l'accueil.", "Timetables damaged on the phone: they will be downloaded again, then installed when you return to the home screen.")) }
            }
            // L'APK contient peut-être des horaires plus anciens que ceux de la semaine.
            checkData(force = false)
        }
    }

    /** Installe tout de suite si rien n'est en cours, sinon au prochain retour à l'accueil. */
    private fun onDataReady() {
        val s = _state.value
        val idle = (s.screen == Screen.HOME || s.screen == Screen.PREFS) && !s.following
        if (idle) applyDataUpdate() else _state.update { it.copy(dataPending = true) }
    }

    fun applyDataUpdate() {
        _state.update { it.copy(dataInstalling = true) }
        viewModelScope.launch {
            try {
                installNow()
            } finally {
                _state.update { it.copy(dataInstalling = false) }
            }
        }
    }

    private suspend fun installNow() {
        val previous = core ?: return
        liveJob?.cancel()
        liveJob = null
        // Départ et arrivée gardés à travers le changement de numéros des gares.
        val areas = { e: Endpoint? -> (e as? Endpoint.At)?.let { previous.stationAreas(it.station.idx) } }
        val fromAreas = areas(_state.value.from)
        val toAreas = areas(_state.value.to)
        load(previous)
        val c = core ?: return
        val remap = { e: Endpoint?, a: List<String>? ->
            if (a == null) e else c.stationsForAreas(a).firstOrNull()?.let { station(it) }?.let { Endpoint.At(it) }
        }
        _state.update {
            val from = remap(it.from, fromAreas)
            val to = remap(it.to, toAreas)
            it.copy(
                from = from, to = to,
                fromText = if (from == null) "" else it.fromText,
                toText = if (to == null) "" else it.toText,
                fromStations = emptySet(), toStations = emptySet(),
                tempAvoidLines = emptySet(), tempAvoidStations = emptySet(),
                plans = emptyList(), nextTrip = null, searchingNext = false, soberPlans = emptyList(), tiles = null, live = emptyMap(), liveError = null, detours = emptyMap(),
                dataNote = tr("Nouveaux horaires installés", "New timetables installed"),
            )
        }
        _state.value.location?.let { refreshNearby(it) }
    }

    /** Active la carte hors ligne (téléchargement immédiat) ou la supprime du téléphone. */
    fun setOfflineMap(on: Boolean) {
        prefs.offlineMap = on
        if (on) {
            _state.update { it.copy(offlineMap = true) }
            checkOfflineMap(force = true)
        } else {
            mapJob?.cancel()
            viewModelScope.launch {
                withContext(Dispatchers.IO) { offlineMap.remove { prefs.offlineMap } }
                if (!prefs.offlineMap) _state.update { it.copy(offlineMap = false, offlineStyle = null, offlineVersion = null, offlineBusy = false, offlineProgress = null, offlineNote = tr("Carte hors ligne supprimée du téléphone", "Offline map deleted from the phone")) }
            }
        }
    }

    /**
     * Met la carte hors ligne à jour : à la demande ([force], tout réseau), sinon une
     * fois tous les 7 jours, en Wi-Fi seulement : une centaine de Mo, trop pour un forfait mobile.
     */
    fun checkOfflineMap(force: Boolean) {
        if (!prefs.offlineMap || mapJob?.isActive == true) return
        if (!force && System.currentTimeMillis() - prefs.offlineMapCheckedAt < 7 * 24 * 3_600_000L) return
        mapJob = viewModelScope.launch {
            _state.update { it.copy(offlineBusy = true, offlineNote = if (force) tr("Téléchargement de la carte…", "Downloading the map…") else it.offlineNote) }
            val outcome = withContext(Dispatchers.IO) {
                offlineMap.update(force, { prefs.offlineMap }) { pct -> _state.update { it.copy(offlineProgress = pct) } }
            }
            if (outcome !is OfflineMap.Outcome.Failed) prefs.offlineMapCheckedAt = System.currentTimeMillis()
            // Option désactivée pendant le téléchargement : on ne garde rien.
            if (!prefs.offlineMap) withContext(Dispatchers.IO) { offlineMap.remove { prefs.offlineMap } }
            val style = withContext(Dispatchers.IO) { if (prefs.offlineMap) offlineMap.style() else null }
            val note = when (outcome) {
                OfflineMap.Outcome.UpToDate -> tr("Carte hors ligne à jour", "Offline map up to date")
                is OfflineMap.Outcome.Installed -> tr("Carte hors ligne installée (${outcome.bytes / 1_000_000} Mo)", "Offline map installed (${outcome.bytes / 1_000_000} MB)")
                OfflineMap.Outcome.WaitingWifi -> tr("Nouvelle carte disponible : téléchargement au prochain Wi-Fi", "New map available: download on next Wi-Fi")
                is OfflineMap.Outcome.Failed -> tr("Carte hors ligne : ${outcome.reason}", "Offline map: ${outcome.reason}")
            }
            _state.update {
                it.copy(
                    offlineBusy = false,
                    offlineProgress = null,
                    offlineNote = note,
                    offlineStyle = style,
                    offlineVersion = if (style != null) offlineMap.version() else null,
                )
            }
        }
    }

    fun setDataMobile(on: Boolean) {
        prefs.dataMobile = on
        _state.update { it.copy(dataMobile = on) }
        if (on) checkData(force = false)
    }

    fun station(idx: UInt?): StationInfo? {
        idx ?: return null
        return stationCache[idx] ?: core?.station(idx)?.also { stationCache[idx] = it }
    }

    // ---------------------------------------------------------------- navigation

    fun open(screen: Screen) = _state.update { it.copy(screen = screen) }

    /** Retour arrière ; renvoie false si l'on est déjà à l'accueil. */
    fun back(): Boolean {
        val s = _state.value
        val target = when (s.screen) {
            Screen.HOME -> return false
            Screen.SEARCH -> Screen.HOME
            Screen.RESULTS -> Screen.SEARCH
            Screen.DETAIL -> {
                stopFollowing()
                Screen.RESULTS
            }
            Screen.CO2 -> Screen.HOME
            Screen.PETS, Screen.ACHIEVEMENTS -> Screen.CO2
            Screen.TRAFFIC -> if (s.plans.isNotEmpty()) Screen.RESULTS else Screen.HOME
            Screen.PREFS -> if (s.plans.isNotEmpty()) Screen.RESULTS else Screen.HOME
            Screen.PICK -> Screen.SEARCH
            Screen.SETTINGS -> if (s.plans.isNotEmpty()) Screen.RESULTS else Screen.HOME
        }
        _state.update {
            it.copy(screen = target, editing = null, suggestions = emptyList(), addresses = emptyList(), pickField = null)
        }
        if (target == Screen.HOME && s.dataPending) onDataReady()
        if (target == Screen.RESULTS && movedSince) plan()
        return true
    }

    fun startSearch(field: Field = Field.TO) {
        _state.update {
            val from = it.from ?: if (it.location != null) Endpoint.Here else null
            it.copy(
                screen = Screen.SEARCH,
                error = null,
                from = from,
                fromText = if (from == Endpoint.Here) HERE_LABEL else it.fromText,
                editing = field,
                suggestions = emptyList(),
            )
        }
        renewLocation()
    }

    /** Revenir à la recherche sans rien effacer (départ et destination gardés). */
    fun reopenSearch() {
        _state.update { it.copy(screen = Screen.SEARCH, editing = null, suggestions = emptyList(), addresses = emptyList()) }
        renewLocation()
    }

    // ---------------------------------------------------------------- position

    fun onLocationPermission(granted: Boolean) {
        _state.update { it.copy(hasLocationPermission = granted, recenter = it.recenter + 1) }
        if (granted) refreshLocation()
    }

    /** Localisation autorisée ? Relit la réponse d'Android : elle a pu être donnée dans les réglages du téléphone. */
    fun locationAllowed(): Boolean {
        if (_state.value.hasLocationPermission) return true
        val granted = LOCATION_PERMISSIONS.any {
            ContextCompat.checkSelfPermission(getApplication(), it) == PackageManager.PERMISSION_GRANTED
        }
        if (granted) onLocationPermission(true)
        return granted
    }

    /** Recherche en cours, et ce qui l'arrêtera. */
    private var locatingListener: LocationListener? = null
    private var locatingTimeout: Job? = null

    /** Dernière position reçue ici, avec son heure et sa précision. */
    private var lastLocated: Location? = null

    /** Nouvelle recherche de trajet : la position est relue, sauf si elle l'est déjà ou si le guidage la suit. */
    private fun renewLocation() {
        if (locatingListener == null && !_state.value.following) refreshLocation()
    }

    @SuppressLint("MissingPermission")
    fun refreshLocation() {
        if (!_state.value.hasLocationPermission) return
        val lm = getApplication<Application>().getSystemService(LocationManager::class.java) ?: return
        stopLocating()
        val enabled = lm.allProviders.filter { runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) }
        // 1. Tout de suite : la dernière position connue (tous fournisseurs, y compris passif).
        enabled.mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
            .maxByOrNull { it.time }
            ?.let { if (_state.value.location == null || System.currentTimeMillis() - it.time < 10 * 60_000) onLocation(it) }
        // 2. Puis une position fraîche : on interroge en parallèle réseau et GPS, la première réponse gagne,
        //    les suivantes affinent si elles sont plus précises. Android abandonne une demande unique au
        //    bout de 30 s, trop court pour le GPS d'un téléphone sans localisation par le réseau
        //    (OnePlus One sans services Google, 24/12) : on écoute donc jusqu'à la réponse.
        val active = enabled.filter { it == LocationManager.NETWORK_PROVIDER || it == LocationManager.GPS_PROVIDER || it == "fused" }
        if (active.isEmpty()) {
            _state.update { it.copy(locating = false, locationIssue = LocationIssue.OFF) }
            return
        }
        val gpsOnly = active == listOf(LocationManager.GPS_PROVIDER)
        _state.update { it.copy(locating = true, locationIssue = if (gpsOnly) LocationIssue.GPS_ONLY else null) }
        var best: Location? = null
        val l = FixListener { loc ->
            // Le guidage a sa propre écoute, plus exigeante.
            if (_state.value.following) return@FixListener stopLocating()
            if (best.let { it == null || loc.accuracy <= it.accuracy }) {
                // Encore quelques secondes pour affiner, puis le GPS se repose.
                if (best == null) stopAfter(REFINE_MS)
                best = loc
                _state.update { it.copy(locating = false, locationIssue = null) }
                onLocation(loc)
            }
            if (loc.hasAccuracy() && loc.accuracy <= GOOD_M) stopLocating()
        }
        locatingListener = l
        stopAfter(SEARCH_MS)
        active.forEach { runCatching { lm.requestLocationUpdates(it, 1_000L, 0f, l, Looper.getMainLooper()) } }
    }

    private fun stopAfter(ms: Long) {
        locatingTimeout?.cancel()
        locatingTimeout = viewModelScope.launch {
            delay(ms)
            stopLocating()
            _state.update { it.copy(locationIssue = LocationIssue.NOT_FOUND.takeIf { _ -> it.location == null }) }
        }
    }

    private fun stopLocating() {
        locatingTimeout?.cancel()
        locatingListener?.let { getApplication<Application>().getSystemService(LocationManager::class.java)?.removeUpdates(it) }
        locatingListener = null
        _state.update { it.copy(locating = false) }
    }

    private fun onLocation(loc: Location) {
        // Le réseau répond avant le GPS, parfois à 1 km près : il ne déplace pas une position précise et récente.
        val known = _state.value.location
        val vague = lastLocated?.let { loc.time - it.time < PRECISE_MS && it.accuracy < loc.accuracy && it.distanceTo(loc) < loc.accuracy } == true
        if (!vague) lastLocated = loc
        val p = if (vague && known != null) known else GeoPoint(loc.latitude, loc.longitude)
        _state.update {
            // « Ma position » par défaut, sauf si le départ est en cours de saisie ou vient d'être effacé.
            val untouched = it.from == null && it.fromText.isEmpty() && it.editing != Field.FROM
            it.copy(
                location = p,
                from = if (untouched) Endpoint.Here else it.from,
                fromText = if (untouched) HERE_LABEL else it.fromText,
            )
        }
        refreshNearby(p)
        if (!vague) onMoved(p, loc.accuracy)
    }

    private fun refreshNearby(p: GeoPoint) {
        val c = core ?: return
        viewModelScope.launch {
            val rows = withContext(Dispatchers.Default) {
                val day = today()
                val now = nowMinutes()
                val lines = _state.value.lines
                val rail = { l: UInt -> lines[l]?.let { it.mode != 4u } == true }
                nearbyRows(c.nearby(p.lat, p.lon, NEARBY_M, NEARBY_STATIONS), rail) { station ->
                    try {
                        c.departures(station, day, now.toUInt(), 90u, 1u)
                    } catch (e: CarboException) {
                        emptyList()
                    }
                }
            }
            _state.update { it.copy(nearby = rows) }
        }
    }

    // ---------------------------------------------------------------- recherche

    fun edit(field: Field, typed: String) {
        // Écrire dans « Ma position » la remplace, au lieu de chercher « Ma positionLille ».
        val here = _state.value.let { if (field == Field.FROM) it.from else it.to } == Endpoint.Here
        val text = if (here) typedOver(HERE_LABEL, typed) else typed
        _state.update {
            if (field == Field.FROM) it.copy(fromText = text, from = null, fromStations = emptySet(), editing = field)
            else it.copy(toText = text, to = null, toStations = emptySet(), editing = field)
        }
        afterOpen = null
        val c = core ?: return
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            val hits = withContext(Dispatchers.IO) {
                findStations(c, text, 8u)
            }
            _state.update { it.copy(suggestions = hits, addresses = if (text.trim().length < 4) emptyList() else it.addresses) }
            // Adresses : seulement après une courte pause de frappe, pour limiter les requêtes.
            if (text.trim().length >= 4) {
                kotlinx.coroutines.delay(400)
                val found = withContext(Dispatchers.IO) { Geocoder.search(text) }
                _state.update { it.copy(addresses = found) }
            }
        }
    }

    fun chooseAddress(a: Address) = set(_state.value.editing ?: Field.TO, Endpoint.Place(a))

    fun focus(field: Field) = _state.update { it.copy(editing = field, suggestions = emptyList()) }

    fun chooseHere(field: Field) = set(field, Endpoint.Here)

    fun choose(s: StationInfo) = set(_state.value.editing ?: Field.TO, Endpoint.At(s))

    private fun set(field: Field, e: Endpoint) {
        _state.update { it.copy(tempAvoidLines = emptySet(), tempAvoidStations = emptySet()) }
        val label = when (e) {
            Endpoint.Here -> HERE_LABEL
            is Endpoint.At -> e.station.label
            is Endpoint.Place -> e.address.label
        }
        _state.update {
            val next = if (field == Field.FROM) it.copy(from = e, fromText = label, fromStations = emptySet()) else it.copy(to = e, toText = label, toStations = emptySet())
            next.copy(
                editing = when {
                    field == Field.FROM && next.to == null -> Field.TO
                    field == Field.TO && next.from == null -> Field.FROM
                    else -> null
                },
                suggestions = emptyList(),
                addresses = emptyList(),
            )
        }
        // Pas de calcul automatique : on peut encore corriger l'autre champ,
        // puis « Voir les itinéraires ».
    }

    /** « Tout effacer » : départ, arrivée, stations choisies, heure et évitements ponctuels. */
    fun clearAll() {
        _state.update {
            it.copy(
                from = null, to = null, fromText = "", toText = "",
                fromStations = emptySet(), toStations = emptySet(),
                tempAvoidLines = emptySet(), tempAvoidStations = emptySet(),
                minutes = null, arriveBy = false, dayOffset = 0,
                plans = emptyList(), nextTrip = null, searchingNext = false, soberPlans = emptyList(), tiles = null, error = null,
                suggestions = emptyList(), addresses = emptyList(),
                editing = Field.FROM,
            )
        }
    }

    /** Gares dont le nom correspond ; aucune si la base est illisible, ce qui est alors vérifié. */
    private fun findStations(c: CarboGo, text: String, limit: UInt): List<StationInfo> = try {
        c.search(text, limit)
    } catch (e: Exception) {
        checkIntact()
        emptyList()
    }

    /** Geste fait avant l'ouverture des horaires : refait dès qu'ils sont là, sauf si l'on tape autre chose. */
    private var afterOpen: (() -> Unit)? = null

    private fun whenOpen(action: () -> Unit) {
        if (core != null) action() else afterOpen = action
    }

    /** Horaires ouverts : reprend le geste ou la frappe qui les attendait. */
    private fun onOpened() {
        val action = afterOpen
        afterOpen = null
        if (action != null) return action()
        refreshSuggestions()
    }

    private fun refreshSuggestions() {
        val s = _state.value
        val text = if (s.editing == Field.FROM) s.fromText else s.toText
        val chosen = if (s.editing == Field.FROM) s.from else s.to
        if (s.editing != null && chosen == null && text.isNotBlank()) edit(s.editing, text)
    }

    /** Lieu favori touché à l'accueil. */
    fun goTo(p: FavPlace) = whenOpen { station(p.station)?.let(::goTo) }

    /** Aller vers une gare depuis la position actuelle (ou le départ déjà choisi). */
    fun goTo(s: StationInfo) {
        _state.update {
            val from = it.from ?: if (it.location != null) Endpoint.Here else null
            it.copy(from = from, fromText = if (from == Endpoint.Here) HERE_LABEL else it.fromText, to = Endpoint.At(s), toText = s.label)
        }
        if (_state.value.from == null) startSearch(Field.FROM) else plan()
    }

    fun openTrip(t: FavTrip) {
        val to = station(t.to) ?: return
        val from = t.from?.let { station(it) }
        _state.update {
            it.copy(
                from = from?.let { s -> Endpoint.At(s) } ?: Endpoint.Here,
                fromText = from?.label ?: HERE_LABEL,
                to = Endpoint.At(to),
                toText = to.label,
            )
        }
        plan()
    }

    fun swap() {
        _state.update {
            it.copy(from = it.to, to = it.from, fromText = it.toText, toText = it.fromText, fromStations = it.toStations, toStations = it.fromStations)
        }
        if (_state.value.screen == Screen.RESULTS) plan()
    }

    /** Décale l'heure ; après 23:59 on passe au lendemain (et inversement), dans la limite des horaires. */
    fun shiftTime(deltaMinutes: Int) {
        _state.update {
            val base = (it.minutes ?: nowMinutes()) + it.dayOffset * 1440 + deltaMinutes
            val total = base.coerceIn(0, MAX_DAYS_AHEAD * 1440 + 1439)
            it.copy(minutes = total % 1440, dayOffset = total / 1440)
        }
        plan()
    }

    /** Jour choisi dans le calendrier (0 = aujourd'hui). */
    fun setDay(offset: Int) {
        _state.update { it.copy(dayOffset = offset.coerceIn(0, MAX_DAYS_AHEAD), minutes = it.minutes ?: nowMinutes()) }
        plan()
    }

    /** Texte à partager pour le trajet affiché. */
    fun shareText(): String? {
        val s = _state.value
        val p = s.selectedPlan ?: return null
        fun t(m: UInt) = io.github.chatcarbo.carbogo.ui.formatTime(m)
        val date = LocalDate.now(PARIS).plusDays(s.dayOffset.toLong())
        val head = "${endpointLabel(s.from, p.legs.firstOrNull()?.fromStation)} → ${endpointLabel(s.to, p.legs.lastOrNull()?.toStation)}"
        val day = if (s.dayOffset == 0) tr("aujourd'hui", "today") else tr("le ", "") + shortDate(date)
        val lines = mutableListOf(tr("$head, $day : départ ${t(p.depart)}, arrivée ${t(p.arrive)} (${(p.arrive - p.depart).toInt()} min)", "$head, $day: leave ${t(p.depart)}, arrive ${t(p.arrive)} (${(p.arrive - p.depart).toInt()} min)"))
        p.legs.forEach { leg ->
            when (leg.kind) {
                LegType.RIDE -> {
                    val l = leg.line?.let { s.lines[it] }?.let { io.github.chatcarbo.carbogo.ui.lineLabel(it) } ?: "?"
                    val dir = station(leg.direction)?.name?.let { tr(" direction $it", " towards $it") } ?: ""
                    lines += tr("• ${t(leg.depart)} $l$dir, de ${station(leg.fromStation)?.label ?: "?"} à ${station(leg.toStation)?.label ?: "?"}", "• ${t(leg.depart)} $l$dir, from ${station(leg.fromStation)?.label ?: "?"} to ${station(leg.toStation)?.label ?: "?"}")
                }
                LegType.WALK -> lines += tr("• ${t(leg.depart)} à pied ${(leg.arrive - leg.depart).toInt()} min", "• ${t(leg.depart)} walk ${(leg.arrive - leg.depart).toInt()} min") + (station(leg.toStation)?.label?.let { tr(" jusqu'à $it", " to $it") } ?: "")
                LegType.TRANSFER -> {}
                LegType.BIKE -> lines += tr("• ${t(leg.depart)} à vélo ${(leg.arrive - leg.depart).toInt()} min", "• ${t(leg.depart)} cycle ${(leg.arrive - leg.depart).toInt()} min")
            }
        }
        if (p.savedCo2G > 0u) lines += tr("CO₂ évité par rapport à la voiture : ${formatCo2(p.savedCo2G.toInt())}", "CO₂ saved compared with driving: ${formatCo2(p.savedCo2G.toInt())}")
        lines += tr("Calculé avec CarboGO, hors ligne et sans pistage.", "Planned with CarboGO, offline and without tracking.")
        return lines.joinToString("\n")
    }

    fun resetTime() {
        _state.update { it.copy(minutes = null, arriveBy = false, dayOffset = 0) }
        plan()
    }

    /** « Partir à » ou « Arriver à » ; en « Arriver à », l'heure par défaut est dans une heure. */
    fun setArriveBy(arriveBy: Boolean) {
        val s = _state.value
        if (s.arriveBy == arriveBy) return
        val minutes = if (arriveBy) s.minutes ?: ((nowMinutes() + 60 + 4) / 5 * 5).coerceAtMost(1439) else s.minutes
        _state.update { it.copy(arriveBy = arriveBy, minutes = minutes) }
        plan()
    }

    /** Heure choisie dans le sélecteur (minutes depuis minuit). */
    /** Jour et heure choisis ensemble (puce « Aujourd'hui · Maintenant »). */
    fun setWhen(dayOffset: Int, minutes: Int) {
        _state.update { it.copy(dayOffset = dayOffset.coerceIn(0, MAX_DAYS_AHEAD), minutes = minutes.coerceIn(0, 1439)) }
        plan()
    }

    fun setTime(minutes: Int) {
        _state.update { it.copy(minutes = minutes.coerceIn(0, 1439)) }
        plan()
    }

    /** Affiche le premier trajet possible, proposé quand l'heure demandée n'en donne aucun. */
    fun showNextTrip() {
        val next = _state.value.nextTrip ?: return
        _state.update { it.copy(arriveBy = false) }
        setWhen(next.dayOffset, next.depart)
    }

    fun select(i: Int) {
        _state.update { it.copy(selected = i, screen = Screen.DETAIL) }
        loadStreetPaths()
        touch()
        refreshLive()
    }

    private fun place(e: Endpoint, chosen: Set<UInt>): PlaceArg? {
        val closed = closedNow()
        val open = chosen - closed
        if (open.isNotEmpty()) {
            val p = endpointPoint(e) ?: return null
            return PlaceArg.Stations(p.lat, p.lon, open.toList())
        }
        return when (e) {
            Endpoint.Here -> _state.value.location?.let { PlaceArg.Point(it.lat, it.lon) }
            // Gare fermée (TRJ-03) : départ ou arrivée à pied depuis la gare, vers les gares ouvertes autour.
            is Endpoint.At -> if (e.station.idx in closed || chosen.isNotEmpty()) PlaceArg.Point(e.station.lat, e.station.lon) else PlaceArg.Station(e.station.idx)
            is Endpoint.Place -> PlaceArg.Point(e.address.lat, e.address.lon)
        }
    }

    private fun request(from: PlaceArg, to: PlaceArg, minutes: Int, s: PlannerState, dayOffset: Int = _state.value.dayOffset) = PlanRequest(
        from = from,
        to = to,
        epochDay = today() + dayOffset.toUInt(),
        minutes = minutes.toUInt(),
        avoidModes = s.avoidModes.toList(),
        avoidLines = (s.avoidLines + s.tempAvoidLines + cuts(minutes, dayOffset).filter { it.section == null }.map { it.line }).toList(),
        closedSections = cuts(minutes, dayOffset).mapNotNull { it.section },
        avoidStations = (s.avoidStations + s.tempAvoidStations + closedNow(dayOffset)).toList(),
    )

    /** Gares fermées, prises en compte pour un départ aujourd'hui seulement (l'info trafic décrit le moment présent). */
    private fun closedNow(dayOffset: Int = _state.value.dayOffset): Set<UInt> =
        if (dayOffset == 0) _state.value.closedStations else emptySet()

    /** Interruptions en cours à l'heure demandée, un autre jour compris : PRIM donne leurs périodes. */
    private fun cuts(minutes: Int, dayOffset: Int = _state.value.dayOffset): List<Interruption> {
        val all = _state.value.interruptions
        if (all.isEmpty()) return all
        val at = LocalDate.now(PARIS).plusDays(dayOffset.toLong()).atStartOfDay().plusMinutes(minutes.toLong()).format(Traffic.STAMP)
        return all.filter { it.disruption.activeAt(at) }
    }

    /** Interruptions prises en compte par la dernière recherche. */
    private var knownCuts: List<Interruption> = emptyList()

    /** Une interruption apprise ou terminée depuis la recherche change la liste : elle est recalculée. */
    private fun avoidCuts() {
        val s = _state.value
        if (s.screen != Screen.RESULTS) return
        val now = cuts(s.minutes ?: nowMinutes())
        if (now == knownCuts) return
        val changed = (now - knownCuts.toSet() + (knownCuts - now.toSet())).map { it.line }.toSet()
        val used = (s.plans + s.soberPlans).flatMap { p -> p.legs.mapNotNull { it.line } } + s.avoidedCuts.map { it.line }
        // Une recherche en cours peut encore ignorer l'interruption : elle repart.
        if (s.searching || s.plans.isEmpty() || used.any { it in changed }) plan(renew = false) else knownCuts = now
    }

    /**
     * Dit pourquoi le trajet habituel manque : la même recherche sans tenir compte des
     * interruptions montre celles que la liste évite.
     */
    private suspend fun noteCuts(c: CarboGo, from: PlaceArg, to: PlaceArg, minutes: Int, s: PlannerState, plans: List<PlanInfo>) {
        val cuts = knownCuts.filter { it.cut }
        if (cuts.isEmpty()) return
        val noted = withContext(Dispatchers.Default) {
            val req = request(from, to, minutes, s).copy(avoidLines = (s.avoidLines + s.tempAvoidLines).toList(), closedSections = emptyList())
            val usual = runCatching { if (s.arriveBy) c.suggestArriveBy(req) else c.suggest(req) }.getOrNull().orEmpty()
            // Les premiers seulement : un détour par une autre ligne interrompue n'explique rien.
            usual.take(5).flatMap { it.legs }.mapNotNull { leg -> Interruptions.onLeg(leg, cuts, c::crosses) }
                .distinctBy { it.line }
                .mapNotNull { i -> _state.value.lines[i.line]?.let { AvoidedCut(i.line, cutLabel(io.github.chatcarbo.carbogo.ui.lineLabel(it), i), i.disruption) } }
        }
        _state.update { st -> if (st.plans !== plans) st else st.copy(avoidedCuts = noted) }
    }

    private fun cutLabel(line: String, i: Interruption): String {
        val s = i.section ?: return tr("$line interrompu", "$line suspended")
        return tr("$line interrompu entre ${station(s.fromStation)?.name ?: "?"} et ${station(s.toStation)?.name ?: "?"}", "$line suspended between ${station(s.fromStation)?.name ?: "?"} and ${station(s.toStation)?.name ?: "?"}")
    }

    /** « Ma position » telle que la dernière recherche l'a utilisée ; null si elle part et arrive ailleurs. */
    private var plannedHere: GeoPoint? = null

    /** La position a changé pendant qu'un autre écran cachait les résultats : ils sont refaits en y revenant. */
    var movedSince = false
        private set

    /** Position relue depuis la recherche : si elle a vraiment changé, les trajets sont refaits d'ici. */
    fun onMoved(p: GeoPoint, accuracyM: Float) {
        val d = distanceM(plannedHere ?: return, p)
        if (d < MOVED_M || d < accuracyM) return
        if (_state.value.screen != Screen.RESULTS) {
            movedSince = true
            return
        }
        // Les anciens trajets disparaissent : on n'en ouvre pas un qui part d'ailleurs.
        _state.update { it.copy(plans = emptyList(), soberPlans = emptyList(), tiles = null) }
        plan(renew = false)
    }

    /** Calcule les trajets ; [renew] à false quand l'app refait seule une recherche. */
    fun plan(renew: Boolean = true) {
        val c = core ?: return whenOpen { plan() }
        // « Ma position » est relue à chaque recherche : la dernière connue sert tout de suite, [onMoved] corrige.
        plannedHere = null
        movedSince = false
        if (renew && _state.value.let { it.from == Endpoint.Here || it.to == Endpoint.Here }) renewLocation()
        val s = _state.value
        val from = s.from?.let { place(it, s.fromStations) }
        val to = s.to?.let { place(it, s.toStations) }
        if (from == null || to == null) {
            if (s.from == Endpoint.Here || s.to == Endpoint.Here) {
                // Un favori touché depuis l'accueil : la recherche s'ouvre pour montrer pourquoi, et choisir une gare.
                _state.update {
                    it.copy(
                        error = tr("Position inconnue : activez la localisation ou choisissez une gare.", "Location unknown: turn on location or choose a station."),
                        screen = if (it.screen == Screen.HOME) Screen.SEARCH else it.screen,
                        editing = null, suggestions = emptyList(), addresses = emptyList(),
                    )
                }
            }
            return
        }
        plannedHere = s.location.takeIf { s.from == Endpoint.Here || s.to == Endpoint.Here }
        knownCuts = cuts(s.minutes ?: nowMinutes())
        _state.update { it.copy(searching = true, avoidedCuts = emptyList(), nextTrip = null, searchingNext = false, error = null, screen = Screen.RESULTS, editing = null, streetPaths = emptyMap(), streetSteps = emptyMap()) }
        // Une seule recherche à la fois (C43) : la précédente est annulée, et son
        // résultat, s'il arrive après coup, n'écrase pas celui de la nouvelle
        // (withContext lève CancellationException au retour d'un travail annulé).
        planJob?.cancel()
        planJob = viewModelScope.launch {
            try {
                val minutes = s.minutes ?: nowMinutes()
                val tiles = tiles(from, to, minutes, s.arriveBy)
                _state.update { it.copy(tiles = tiles) }
                refreshVelib()
                val plans = withContext(Dispatchers.Default) {
                    if (s.arriveBy) c.suggestArriveBy(request(from, to, minutes, s)) else c.suggest(request(from, to, minutes, s))
                }
                _state.update { it.copy(plans = plans, soberPlans = emptyList(), selected = 0, searching = false, searchingNext = plans.isEmpty(), detours = emptyMap(), live = emptyMap(), liveError = null) }
                if (plans.isEmpty()) {
                    val next = nextTrip(c, from, to, s)
                    _state.update { it.copy(nextTrip = next, searchingNext = false) }
                    if (next == null) checkIntact()
                }
                touch()
                addSober(c, from, to, minutes, s, plans)
                addDetours(c, from, to, minutes, s, plans)
                noteCuts(c, from, to, minutes, s, _state.value.plans)
                refreshLive()
            } catch (e: Exception) {
                // InternalException : le cœur s'est arrêté net, sur des horaires abîmés par exemple.
                if (e !is CarboException && e !is InternalException) throw e
                val msg = if (e is CarboException) e.message.orEmpty() else tr("La recherche a échoué.", "The search failed.")
                val expired = "horaires couvrent" in msg
                val text = if (expired) {
                    val today = LocalDate.now(PARIS)
                    dataEndText(s.dataStart, s.dataLast, today.plusDays(s.dayOffset.toLong()), today)
                        ?: tr("Horaires non disponibles pour cette date.", "Timetables not available for this date.")
                } else {
                    // Les erreurs du cœur Rust sont en français.
                    tr(msg, "The search failed.")
                }
                _state.update { it.copy(plans = emptyList(), soberPlans = emptyList(), searching = false, searchingNext = false, error = text) }
                if (!expired) checkIntact()
            }
        }
    }

    /**
     * Premier trajet après une recherche sans résultat. Le soir, les derniers trains vers une ville
     * lointaine sont partis : on reprend au début du service des jours suivants. En « Arriver à »,
     * on commence par le jour demandé, où un trajet peut exister mais arriver plus tard.
     */
    private suspend fun nextTrip(c: CarboGo, from: PlaceArg, to: PlaceArg, s: PlannerState): NextTrip? {
        val firstDay = if (s.arriveBy) s.dayOffset else s.dayOffset + 1
        for (day in firstDay..minOf(s.dayOffset + NEXT_TRIP_DAYS, MAX_DAYS_AHEAD)) {
            val start = if (day == 0) maxOf(SERVICE_START, nowMinutes()) else SERVICE_START
            val found = withContext(Dispatchers.Default) {
                // Au-delà des horaires embarqués, le cœur lève une erreur : rien à proposer.
                try { c.suggest(request(from, to, start, s, day)) } catch (e: CarboException) { null }
            } ?: return null
            val first = found.minByOrNull { it.arrive } ?: continue
            // Même arrivée en partant le plus tard possible, plutôt que d'attendre en route dès 4 h.
            val p = if (first.arrive >= 1440u) first else withContext(Dispatchers.Default) {
                try { c.suggestArriveBy(request(from, to, first.arrive.toInt(), s, day)) } catch (e: CarboException) { emptyList() }
            }.filter { it.depart >= first.depart }.maxByOrNull { it.depart } ?: first
            val depart = p.depart.toInt()
            val arrive = p.arrive.toInt()
            return NextTrip(day + depart / 1440, depart % 1440, day + arrive / 1440, arrive % 1440)
        }
        return null
    }

    /**
     * Sobre : vélo ou marche jusqu'à une gare (au plus 30 min en tout), puis transports.
     * Calculé après la liste principale pour ne pas la retarder ; pas en « Arriver à ».
     */
    private suspend fun addSober(c: CarboGo, from: PlaceArg, to: PlaceArg, minutes: Int, s: PlannerState, plans: List<PlanInfo>) {
        if (s.arriveBy) return
        val found = runCatching {
            withContext(Dispatchers.Default) { c.suggestSober(request(from, to, minutes, s)) }
        }.getOrNull().orEmpty()
        _state.update { st -> if (st.plans !== plans) st else st.copy(soberPlans = found) }
    }

    fun selectSober(k: Int) = select(SOBER_SELECTED - k)

    /** Trajet entièrement à pied, estimé à vol d'oiseau × 1,3 à 4,5 km/h, jusqu'à 1 h 30. */
    private fun walkPlan(from: PlaceArg, to: PlaceArg, at: Int, arriveBy: Boolean): PlanInfo? {
        val a = coords(from) ?: return null
        val b = coords(to) ?: return null
        val d = distanceM(a, b)
        val walk = kotlin.math.ceil(d * 1.3 / 75.0).toInt().coerceAtLeast(1)
        val minutes = if (arriveBy) (at - walk).coerceAtLeast(0) else at
        val leg = LegInfo(
            kind = LegType.WALK,
            line = null,
            fromStation = (from as? PlaceArg.Station)?.idx,
            toStation = (to as? PlaceArg.Station)?.idx,
            direction = null,
            depart = minutes.toUInt(),
            arrive = (minutes + walk).toUInt(),
            stops = 0u,
            path = listOf(LatLon(a.lat, a.lon), LatLon(b.lat, b.lon)),
            stations = emptyList(),
            times = emptyList(),
            distanceM = (d * 1.3).toUInt(),
            co2G = 0u,
        )
        val car = carG(d)
        return PlanInfo(leg.depart, leg.arrive, 0u, listOf(leg), 0u, car.toUInt(), savedG(car, 0.0).toUInt())
    }

    private fun coords(p: PlaceArg): GeoPoint? = when (p) {
        is PlaceArg.Point -> GeoPoint(p.lat, p.lon)
        is PlaceArg.Stations -> GeoPoint(p.lat, p.lon)
        is PlaceArg.Station -> station(p.idx)?.let { GeoPoint(it.lat, it.lon) }
    }

    /** À pied (4,5 km/h), Vélo (12 km/h) et Vélib, montrés dans l'onglet Écolo. Pas de taxi ni de trottinette (choix du projet). */
    private fun tiles(from: PlaceArg, to: PlaceArg, minutes: Int, arriveBy: Boolean = false): Tiles? {
        val a = coords(from) ?: return null
        val b = coords(to) ?: return null
        val car = carG(distanceM(a, b))
        val bike = BikePlanner.ownBike(
            a, b, minutes, arriveBy, co2Factors?.bike ?: 0.17, car, ::savedG,
            (from as? PlaceArg.Station)?.idx, (to as? PlaceArg.Station)?.idx,
        )
        return Tiles(walkPlan(from, to, minutes, arriveBy), bike, savedG(car, 0.0), bike.savedCo2G.toInt())
    }

    private var velibJob: Job? = null

    /**
     * Tuile Vélib : liste des stations (cache d'un jour) et disponibilités en
     * direct (au plus toutes les 60 s), lues sur le flux GBFS public.
     */
    fun refreshVelib() {
        val s = _state.value
        val from = s.from?.let { place(it, s.fromStations) } ?: return
        val to = s.to?.let { place(it, s.toStations) } ?: return
        val a = coords(from) ?: return
        val b = coords(to) ?: return
        val minutes = s.minutes ?: nowMinutes()
        val arriveBy = s.arriveBy
        velibJob?.cancel()
        velibJob = viewModelScope.launch {
            val (stations, status) = withContext(Dispatchers.IO) { velib.stations().let { it to if (it.isEmpty()) emptyMap() else velib.status() } }
            val car = carG(distanceM(a, b))
            val trip = BikePlanner.velib(
                a, b, minutes, arriveBy, stations, status,
                co2Factors?.bike ?: 0.17, co2Factors?.ebike ?: 11.0, car, ::savedG,
                (from as? PlaceArg.Station)?.idx, (to as? PlaceArg.Station)?.idx,
            )
            _state.update { st ->
                val t = st.tiles ?: return@update st
                // Trajet Vélib ouvert : on garde les mêmes stations tant qu'elles restent possibles.
                st.copy(tiles = t.copy(velib = trip, velibChecked = true))
            }
        }
    }

    fun selectBike() {
        _state.update { it.copy(selected = BIKE_SELECTED, screen = Screen.DETAIL) }
        loadStreetPaths()
    }

    fun selectVelib() {
        if (_state.value.tiles?.velib == null) return
        _state.update { it.copy(selected = VELIB_SELECTED, screen = Screen.DETAIL) }
        loadStreetPaths()
    }

    /** Voiture moyenne : vol d'oiseau × 1,3 × facteur voiture (g). */
    private fun carG(crowM: Double): Double {
        val f = co2Factors
        return crowM / 1000.0 * (f?.carDetour ?: 1.3) * (f?.car ?: 160.0)
    }

    private fun savedG(car: Double, trip: Double): Int = savedCo2G(car, trip)

    fun selectWalk() {
        _state.update { it.copy(selected = WALK_SELECTED, screen = Screen.DETAIL) }
        loadStreetPaths()
    }

    // ---------------------------------------------------------------- chemins piétons (IGN)

    /**
     * Cherche le chemin réel dans les rues de chaque marche du trajet choisi
     * (plus de 60 m) ; sans réseau, la ligne droite reste affichée.
     */
    private fun loadStreetPaths() {
        val plan = _state.value.selectedPlan ?: return
        val todo = plan.legs.filter { leg ->
            (leg.kind == LegType.WALK || leg.kind == LegType.BIKE) && leg.path.size >= 2 && leg.distanceM >= 60u &&
                walkKey(leg)?.let { it !in _state.value.streetPaths } == true
        }
        if (todo.isEmpty()) return
        streetJob?.cancel()
        streetJob = viewModelScope.launch {
            for (leg in todo) {
                val key = walkKey(leg) ?: continue
                val a = leg.path.first()
                val b = leg.path.last()
                // Suivi, marche qui part d'ici (trajet recalculé) : de préférence devant soi.
                val here = _state.value.location?.takeIf { _state.value.following && distanceM(it, GeoPoint(a.lat, a.lon)) < 30 }
                val heading = here?.let { walkHeading() }
                val street = withContext(Dispatchers.IO) { forwardRoute(GeoPoint(a.lat, a.lon), GeoPoint(b.lat, b.lon), heading) } ?: continue
                _state.update { it.copy(streetPaths = it.streetPaths + (key to street.points), streetSteps = it.streetSteps + (key to street.steps)) }
            }
        }
    }

    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    /** Réseau retrouvé pendant qu'un trajet est ouvert : les chemins restés en ligne droite sont redemandés. */
    private fun watchNetwork() {
        val cm = getApplication<Application>().getSystemService(ConnectivityManager::class.java) ?: return
        val callback = object : ConnectivityManager.NetworkCallback() {
            private var online = false

            override fun onCapabilitiesChanged(network: Network, c: NetworkCapabilities) {
                val now = c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                if (now && !online) viewModelScope.launch { if (_state.value.screen == Screen.DETAIL) loadStreetPaths() }
                online = now
            }

            override fun onLost(network: Network) {
                online = false
            }
        }
        // Sans surveillance possible (trop d'abonnements), l'app marche comme avant.
        if (runCatching { cm.registerDefaultNetworkCallback(callback) }.isSuccess) networkCallback = callback
    }

    private var lastWalkReroute = 0L
    private var offWalkFixes = 0

    /**
     * Écart confirmé pendant une marche ou à vélo (voir [walkOffVerdict]) : vrai
     * recalcul depuis la position. Trajet en transports avec un train ou un bus
     * plus loin : tout le trajet est recalculé (autre gare ou autre arrêt possible).
     * Trajet à pied, à vélo, en Vélib, ou dernière marche : nouveau chemin vers le
     * même point d'arrivée, en partant devant soi.
     */
    private fun recalcFromHere(plan: PlanInfo, legIndex: Int, here: GeoPoint) {
        val s = _state.value
        val transit = s.selected in s.plans.indices
        val rideAfter = plan.legs.drop(legIndex + 1).any { it.kind == LegType.RIDE }
        if (transit && rideAfter) reroute() else rerouteWalk(plan.legs[legIndex], here)
    }

    /**
     * Chemin à pied (ou à vélo) depuis `from` : de préférence celui qui part devant
     * soi, par un point à 40 m dans le sens de marche, s'il ne rallonge pas trop
     * ([WalkNavigator.preferForward]) ; jamais de demi-tour imposé sans raison.
     */
    private fun forwardRoute(from: GeoPoint, to: GeoPoint, heading: Float?): StreetPath? {
        val direct = walkRouter.route(from, to)
        heading ?: return direct
        val ahead = WalkNavigator.offset(from, heading.toDouble(), WalkNavigator.AHEAD_M)
        val forward = walkRouter.route(from, to, via = ahead) ?: return direct
        direct ?: return forward
        fun len(p: StreetPath) = p.distanceM.takeIf { it.isFinite() } ?: WalkNavigator.length(p.points)
        return if (WalkNavigator.preferForward(len(direct), len(forward))) forward else direct
    }

    /** Nouveau chemin depuis la position, même point d'arrivée. */
    private fun rerouteWalk(leg: LegInfo, here: GeoPoint) {
        val key = walkKey(leg) ?: return
        val end = leg.path.last()
        val heading = walkHeading()
        _state.update { it.copy(rerouting = true) }
        viewModelScope.launch {
            try {
                val street = withContext(Dispatchers.IO) { forwardRoute(here, GeoPoint(end.lat, end.lon), heading) }
                // Sans réponse : ligne droite depuis la position actuelle.
                val points = street?.points ?: listOf(here, GeoPoint(end.lat, end.lon))
                _state.update {
                    it.copy(
                        streetPaths = it.streetPaths + (key to points),
                        streetSteps = it.streetSteps + (key to street?.steps.orEmpty()),
                        followNote = if (street != null) tr("Chemin recalculé depuis votre position.", "Route recalculated from your location.") else tr("Chemin indisponible : direction en ligne droite.", "Route unavailable: straight-line direction."),
                    )
                }
            } finally {
                _state.update { it.copy(rerouting = false) }
                updateNav()
            }
        }
    }

    /** Trajet qui emprunte une ligne interrompue. */
    fun isBlocked(plan: PlanInfo): Boolean = plan.legs.any { leg -> leg.line?.let { _state.value.lineAlerts[it] } == Severity.BLOCKING }

    /** Onglets Rapide et Confort de la recherche en cours. */
    fun tabs(s: PlannerState = _state.value): ResultTabs =
        resultTabs(s.plans, s.arriveBy, s.minutes ?: nowMinutes()) { p -> p.legs.any { leg -> leg.line?.let { s.lineAlerts[it] } == Severity.BLOCKING } }

    /**
     * Prochains passages de la ligne d'une étape, de sa gare de montée à sa gare
     * de descente, comme dans Citymapper : à partir de 10 min avant le départ
     * prévu (jamais dans le passé), sur 2 h, au plus 8.
     */
    suspend fun nextRides(leg: LegInfo): List<io.github.chatcarbo.carbogo.core.NextRideInfo> {
        val c = core ?: return emptyList()
        val line = leg.line ?: return emptyList()
        val from = leg.fromStation ?: return emptyList()
        val to = leg.toStation ?: return emptyList()
        val s = _state.value
        val floor = if (s.dayOffset == 0) nowMinutes() else 0
        val start = (leg.depart.toInt() - 10).coerceAtLeast(floor).coerceAtMost(leg.depart.toInt())
        return withContext(Dispatchers.Default) {
            runCatching { c.nextRides(from, to, line, today() + s.dayOffset.toUInt(), start.toUInt(), 8u) }.getOrDefault(emptyList())
        }
    }

    /** Ordre de la liste choisi par l'utilisateur ; retenu pour les recherches suivantes. */
    fun chooseSort(mode: SortMode) {
        prefs.sort = mode.name
        _state.update { it.copy(sort = mode) }
    }

    // ---------------------------------------------------------------- favoris

    fun isFavorite(station: UInt) = _state.value.places.any { it.station == station }

    fun addPlace(label: String, station: UInt) {
        val places = _state.value.places.filter { it.station != station && placeLabel(it.label) != placeLabel(label) } + FavPlace(label, station)
        prefs.places = places
        _state.update { it.copy(places = places) }
    }

    fun removePlace(p: FavPlace) {
        val places = _state.value.places - p
        prefs.places = places
        _state.update { it.copy(places = places) }
    }

    fun currentTrip(): FavTrip? {
        val s = _state.value
        val to = (s.to as? Endpoint.At)?.station?.idx ?: return null
        // Un favori ne garde que des gares : une adresse de départ y deviendrait « Ma position ».
        if (s.from is Endpoint.Place) return null
        return FavTrip((s.from as? Endpoint.At)?.station?.idx, to)
    }

    fun toggleCurrentTrip() {
        val t = currentTrip() ?: return
        val trips = _state.value.trips.let { if (t in it) it - t else it + t }
        prefs.trips = trips
        _state.update { it.copy(trips = trips) }
    }

    fun removeTrip(t: FavTrip) {
        val trips = _state.value.trips - t
        prefs.trips = trips
        _state.update { it.copy(trips = trips) }
    }

    // ---------------------------------------------------------------- à éviter

    fun toggleMode(mode: UInt) {
        val v = _state.value.avoidModes.let { if (mode in it) it - mode else it + mode }
        prefs.avoidModes = v
        _state.update { it.copy(avoidModes = v) }
        replanIfNeeded()
    }

    fun toggleLine(line: UInt) {
        val v = _state.value.avoidLines.let { if (line in it) it - line else it + line }
        prefs.avoidLines = v
        _state.update { it.copy(avoidLines = v) }
        replanIfNeeded()
    }

    fun toggleStation(station: UInt) {
        val v = _state.value.avoidStations.let { if (station in it) it - station else it + station }
        prefs.avoidStations = v
        _state.update { it.copy(avoidStations = v) }
        replanIfNeeded()
    }

    /** Éviter une ligne depuis le détail d'un trajet, puis recalculer. */
    fun avoidLineAndReplan(line: UInt) {
        _state.update { it.copy(tempAvoidLines = it.tempAvoidLines + line) }
        plan()
    }

    /** Éviter une gare pour cette recherche, puis recalculer. */
    fun avoidStationAndReplan(station: UInt) {
        _state.update { it.copy(tempAvoidStations = it.tempAvoidStations + station) }
        plan()
    }

    /** Retirer un évitement rappelé au-dessus des résultats (permanent ou ponctuel). */
    fun dropLineAvoid(line: UInt) {
        if (line in _state.value.avoidLines) toggleLine(line)
        _state.update { it.copy(tempAvoidLines = it.tempAvoidLines - line) }
        plan()
    }

    fun dropStationAvoid(station: UInt) {
        if (station in _state.value.avoidStations) toggleStation(station)
        _state.update { it.copy(tempAvoidStations = it.tempAvoidStations - station) }
        plan()
    }

    /** Rendre permanent un évitement ponctuel. */
    fun keepAvoids() {
        val s = _state.value
        prefs.avoidLines = s.avoidLines + s.tempAvoidLines
        prefs.avoidStations = s.avoidStations + s.tempAvoidStations
        _state.update {
            it.copy(
                avoidLines = it.avoidLines + it.tempAvoidLines,
                avoidStations = it.avoidStations + it.tempAvoidStations,
                tempAvoidLines = emptySet(),
                tempAvoidStations = emptySet(),
            )
        }
    }

    private fun replanIfNeeded() {
        if (_state.value.plans.isNotEmpty() && _state.value.screen != Screen.SETTINGS) plan()
    }

    fun closeSettings() {
        val hadPlans = _state.value.plans.isNotEmpty()
        _state.update { it.copy(avoidQuery = "", avoidCandidates = emptyList()) }
        val s = _state.value
        if (hadPlans) plan() else open(if (s.from != null || s.to != null) Screen.SEARCH else Screen.HOME)
    }

    fun searchAvoid(text: String) {
        _state.update { it.copy(avoidQuery = text) }
        val c = core ?: return
        avoidJob?.cancel()
        avoidJob = viewModelScope.launch {
            val q = text.trim()
            val candidates = withContext<List<AvoidCandidate>>(Dispatchers.Default) {
                if (q.isEmpty()) return@withContext emptyList()
                val lines = _state.value.lines.values
                    .filter { it.shortName.equals(q, true) || (q.length >= 2 && it.shortName.startsWith(q, true)) }
                    .sortedWith(compareBy({ it.mode == 4u }, { !it.shortName.equals(q, true) }, { it.mode }, { it.shortName }))
                    .take(6)
                    .map { AvoidCandidate.Line(it) }
                val stations = findStations(c, q, 6u)
                lines + stations.map { AvoidCandidate.Station(it) }
            }
            _state.update { it.copy(avoidCandidates = candidates) }
        }
    }

    // ---------------------------------------------------------------- suivi du trajet (« Y aller »)

    private var followListener: LocationListener? = null
    /** Le voyageur a été vu près du trajet : on peut alors détecter qu'il s'en écarte. */
    private var onRoute = false
    private var offRouteFixes = 0
    private var lastReroute = 0L
    // Guidage : alertes déjà envoyées, jour de service du trajet suivi, dernière position.
    private val guideFired = HashSet<String>()
    private var guideJob: Job? = null
    private var guideEpoch = 0L
    private val guideVisits = HashMap<String, Visit>()
    private var lastFixAt = 0L
    private var guideShown: Pair<String, String>? = null
    // Véhicule : dernière fois qu'on a roulé à plus de 20 km/h, dernière position pour estimer la vitesse.
    private var fastAt = 0L
    private var prevFix: Location? = null
    /** Réglage actuel du GPS : true = précis (2 s), false = économe (30 s), null = arrêté. */
    private var precise: Boolean? = null
    /** « Ignorer » sur le bandeau : pas de nouveau bandeau avant cette heure. */
    private var offRouteMutedUntil = 0L
    /**
     * Cap de marche mesuré (GPS en mouvement, ou déplacement de plus de 12 m),
     * pour dire « Fais demi-tour » : la boussole donne seulement l'orientation du téléphone.
     */
    private var moveHeading: Float? = null
    private var moveHeadingAt = 0L
    private var headingAnchor: Location? = null

    /** Cap de marche s'il date de moins de 15 s. */
    private fun walkHeading(): Float? = moveHeading?.takeIf { System.currentTimeMillis() - moveHeadingAt < 15_000 }

    /** Début du suivi : l'arrivée n'est constatée que sur une position reçue depuis. */
    private var followStartedAt = 0L
    private val arrival = ArrivalWatch()

    /**
     * Distance (m) entre la position connue et l'arrivée du trajet choisi, à
     * « Y aller », s'il est déjà arrivé : l'app demande d'abord (« Tu es déjà à … »).
     */
    fun alreadyThere(): Int? {
        val s = _state.value
        val here = s.location ?: return null
        val plan = s.guidedPlan ?: return null
        return ArrivalWatch.distanceToEnd(plan, here)?.takeIf { it < ArrivalWatch.radiusM(plan) }?.toInt()
    }

    /** Nom de l'arrivée du trajet choisi, pour « Tu es déjà à 80 m de … ». */
    fun arrivalName(): String {
        val s = _state.value
        val last = s.selectedPlan?.legs?.lastOrNull()
        return last?.toStation?.let { station(it)?.name } ?: s.to?.let { endpointLabel(it, null) } ?: tr("l'arrivée", "your destination")
    }

    /** Dernière position GPS (pas réseau), et dernier cap donné par le GPS. */
    private var lastGpsAt = 0L
    private var gpsHeadingAt = 0L
    private var compass: android.hardware.SensorEventListener? = null
    private var compassAt = 0L

    /**
     * Suit le trajet affiché tant que l'app est ouverte : si le voyageur
     * s'écarte du trajet conseillé, le trajet est recalculé depuis sa
     * position ; à l'arrivée, le CO₂ économisé s'ajoute au compteur.
     */
    @SuppressLint("MissingPermission")
    fun startFollowing() {
        // Sans localisation, GoButton l'explique avant d'arriver ici.
        if (_state.value.selectedPlan == null || !locationAllowed()) return
        val lm = getApplication<Application>().getSystemService(LocationManager::class.java) ?: return
        stopFollowing()
        onRoute = false
        offRouteFixes = 0
        offWalkFixes = 0
        loadStreetPaths()
        fastAt = 0L
        prevFix = null
        offRouteMutedUntil = 0L
        moveHeading = null
        headingAnchor = null
        followListener = FixListener { onFollowFix(it) }
        followStartedAt = System.currentTimeMillis()
        arrival.reset()
        lastGpsAt = 0L
        gpsHeadingAt = 0L
        _state.update { it.copy(following = true, followNote = WAITING_GPS, offRoute = false, arrivedSavedG = null, error = null, guideExpanded = false) }
        startGuide()
        applyGpsMode()
        startCompass()
        _state.value.location?.let { onFollowFix(GeoPoint(it.lat, it.lon)) }
    }

    /** Démarre le guidage : service au premier plan, puis consigne mise à jour toutes les 15 s et à chaque position. */
    private fun startGuide() {
        val app = getApplication<Application>()
        guideFired.clear()
        guideVisits.clear()
        guideShown = null
        guideEpoch = LocalDate.now(PARIS).toEpochDay() + _state.value.dayOffset
        val g = computeGuide()
        GuideService.start(app, g?.title ?: tr("Trajet en cours", "Trip in progress"), g?.text.orEmpty())
        guideJob?.cancel()
        guideJob = viewModelScope.launch {
            var tick = 0
            while (_state.value.following) {
                // Une erreur ponctuelle ne doit pas arrêter le guidage (la boucle s'arrêtait sans bruit).
                try {
                    updateGuide()
                    // À l'arrêt, aucune position n'arrive : l'attente près de l'arrivée est relue ici.
                    val plan = _state.value.guidedPlan
                    if (plan != null && arrival.stayed(System.currentTimeMillis())) {
                        arrived(plan)
                        break
                    }
                    // Quai, voie et retard des prochains départs : au plus chaque minute, au rythme de [LivePace].
                    if (tick % 4 == 0) refreshLive(onlyDue = true)
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                }
                tick++
                kotlinx.coroutines.delay(15_000)
            }
        }
    }

    private fun computeGuide(): GuideState? {
        val s = _state.value
        val plan = s.guidedPlan ?: return null
        val now = ((LocalDate.now(PARIS).toEpochDay() - guideEpoch) * 1440 + nowMinutes()).toInt()
        val pos = s.location?.takeIf { System.currentTimeMillis() - lastFixAt < 60_000 }
        return Guidance.compute(
            plan,
            now,
            pos,
            name = { idx -> station(idx)?.name ?: "?" },
            line = { idx -> idx?.let { s.lines[it] }?.let(::lineLabel) ?: tr("Ligne", "Line") },
            fired = guideFired,
            // Dernier passage connu de chaque étape : gardé après le départ, quand la gare ne
            // l'affiche plus, pour que le retard décale encore « Descends à la prochaine ».
            visit = { leg ->
                val key = "${leg.line}-${leg.depart}"
                liveVisit(leg, s)?.also { guideVisits[key] = it } ?: guideVisits[key]
            },
        )
    }

    /** Passage en direct qui correspond au départ prévu de l'étape (voir [LiveMatch]). */
    private fun liveVisit(leg: LegInfo, s: PlannerState): Visit? {
        val station = leg.fromStation ?: return null
        val lineId = leg.line?.let { s.lines[it] }?.id ?: return null
        val planned = java.time.LocalDate.ofEpochDay(guideEpoch).atStartOfDay(PARIS).toEpochSecond() + leg.depart.toLong() * 60
        return LiveMatch.match(s.live[station]?.visits.orEmpty(), lineId, planned, this.station(leg.direction)?.name, leg.tripId)
    }

    /**
     * Marche guidée : prochaine manœuvre du chemin piéton (étapes IGN), et
     * position posée sur le chemin quand elle en est à moins de 25 m.
     */
    private fun updateNav() {
        val s = _state.value
        val here = s.location
        val g = s.guide
        val plan = s.guidedPlan
        val leg = g?.let { plan?.legs?.getOrNull(it.leg) }
        if (!s.following || here == null || leg == null || (leg.kind != LegType.WALK && leg.kind != LegType.BIKE) || leg.path.size < 2) {
            if (s.nav != null || s.navPoint != null) _state.update { it.copy(nav = null, navPoint = null) }
            return
        }
        val original = s.selectedPlan?.legs?.getOrNull(g.leg)
        val steps = original?.let { walkKey(it) }?.let { s.streetSteps[it] }.orEmpty()
        val path = leg.path.map { GeoPoint(it.lat, it.lon) }
        val velibStop = s.tiles?.velib?.takeIf { s.selected == VELIB_SELECTED }?.let { v ->
            when {
                leg.kind == LegType.BIKE -> tr("station Vélib ${v.to.name}", "Vélib station ${v.to.name}")
                g.leg == 0 && (plan?.legs?.size ?: 0) > 1 -> tr("station Vélib ${v.from.name}", "Vélib station ${v.from.name}")
                else -> null
            }
        }
        val dest = velibStop ?: leg.toStation?.let { station(it)?.name } ?: s.to?.let { endpointLabel(it, null) } ?: tr("l'arrivée", "your destination")
        val pace = (leg.arrive.toDouble() - leg.depart.toDouble()).coerceAtLeast(1.0) / leg.distanceM.toDouble().coerceAtLeast(1.0)
        val nav = WalkNavigator.compute(path, steps, here, dest, pace, rerouting = s.rerouting)
        val fix = WalkNavigator.project(here, path)
        val shown = if (fix.offM < WalkNavigator.SNAP_M) fix.point else here
        _state.update { it.copy(nav = nav, navPoint = shown) }
    }

    fun toggleGuideExpanded() = _state.update { it.copy(guideExpanded = !it.guideExpanded) }

    /** Panneau du trajet pendant le suivi : true agrandi, false réduit, null bascule. */
    fun setGuideExpanded(expanded: Boolean?) = _state.update { it.copy(guideExpanded = expanded ?: !it.guideExpanded) }

    /**
     * Boussole pendant le suivi : donne le cap quand le GPS n'en donne pas
     * (à l'arrêt ou en marchant lentement). Mise à jour au plus 3 fois par seconde.
     */
    private fun startCompass() {
        stopCompass()
        val sm = getApplication<Application>().getSystemService(android.hardware.SensorManager::class.java) ?: return
        val sensor = sm.getDefaultSensor(android.hardware.Sensor.TYPE_ROTATION_VECTOR) ?: return
        val rot = FloatArray(9)
        val ori = FloatArray(3)
        val l = object : android.hardware.SensorEventListener {
            override fun onSensorChanged(e: android.hardware.SensorEvent) {
                val t = System.currentTimeMillis()
                if (t - compassAt < 300 || t - gpsHeadingAt < 5_000) return
                compassAt = t
                android.hardware.SensorManager.getRotationMatrixFromVector(rot, e.values)
                android.hardware.SensorManager.getOrientation(rot, ori)
                val deg = ((Math.toDegrees(ori[0].toDouble()) + 360) % 360).toFloat()
                val old = _state.value.heading
                if (old == null || angleDiff(old, deg) > 8f) _state.update { it.copy(heading = deg) }
            }
            override fun onAccuracyChanged(s: android.hardware.Sensor?, a: Int) {}
        }
        if (sm.registerListener(l, sensor, android.hardware.SensorManager.SENSOR_DELAY_UI)) compass = l
    }

    private fun stopCompass() {
        compass?.let { getApplication<Application>().getSystemService(android.hardware.SensorManager::class.java)?.unregisterListener(it) }
        compass = null
    }

    private fun angleDiff(a: Float, b: Float): Float {
        val d = kotlin.math.abs(a - b) % 360
        return if (d > 180) 360 - d else d
    }

    /**
     * GPS précis (toutes les 2 s) à pied, avant le premier départ et dans les
     * 2 minutes qui précèdent une descente ; économe (toutes les 30 s, sans
     * seuil de distance) le reste du temps passé dans un train, un métro ou un bus.
     * La position ne sert alors qu'à compter les arrêts restants.
     */
    @SuppressLint("MissingPermission")
    private fun applyGpsMode() {
        val listener = followListener ?: return
        val want = !inRideLeg(alightSoon = true)
        if (precise == want) return
        val lm = getApplication<Application>().getSystemService(LocationManager::class.java) ?: return
        lm.removeUpdates(listener)
        precise = want
        val (every, meters) = if (want) 2_000L to 3f else 30_000L to 0f
        listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
            .filter { runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) }
            .forEach { runCatching { lm.requestLocationUpdates(it, every, meters, listener, Looper.getMainLooper()) } }
    }

    /**
     * L'étape en cours est un trajet en véhicule. Avec `alightSoon`, répond
     * false dans les 2 minutes qui précèdent la descente (GPS précis à nouveau).
     */
    private fun inRideLeg(alightSoon: Boolean = false): Boolean {
        val s = _state.value
        val plan = s.guidedPlan ?: return false
        val g = s.guide ?: return false
        val leg = plan.legs.getOrNull(g.leg) ?: return false
        if (leg.kind != LegType.RIDE) return false
        if (!alightSoon) return true
        val now = ((LocalDate.now(PARIS).toEpochDay() - guideEpoch) * 1440 + nowMinutes()).toInt()
        return now >= leg.depart.toInt() && leg.arrive.toInt() - now > 2 && (g.stopsLeft ?: 2) > 1
    }

    /** Dans un véhicule : étape en véhicule, ou plus de 20 km/h dans les 3 dernières minutes (train en retard). */
    private fun inVehicle(): Boolean =
        inRideLeg() || System.currentTimeMillis() - fastAt < 3 * 60_000

    private fun updateGuide() {
        if (!_state.value.following) return
        val g = computeGuide() ?: return
        val app = getApplication<Application>()
        g.alerts.forEach { a ->
            if (guideFired.add(a.key)) GuideNotes.alert(app, a)
        }
        if (guideShown != g.title to g.text) {
            guideShown = g.title to g.text
            GuideNotes.update(app, g.title, g.text)
        }
        _state.update { it.copy(guide = g) }
        applyGpsMode()
        updateNav()
    }

    private fun stopGuide() {
        guideJob?.cancel()
        guideJob = null
        guideShown = null
        GuideService.stop(getApplication())
        if (_state.value.guide != null) _state.update { it.copy(guide = null) }
    }

    fun stopFollowing() {
        followListener?.let { l ->
            getApplication<Application>().getSystemService(LocationManager::class.java)?.removeUpdates(l)
        }
        followListener = null
        precise = null
        stopGuide()
        stopCompass()
        if (_state.value.following || _state.value.nav != null || _state.value.heading != null) {
            _state.update { it.copy(following = false, followNote = null, offRoute = false, nav = null, navPoint = null, heading = null) }
        }
    }

    /** Bandeau « Tu t'es écarté du trajet » : recalcul depuis la position actuelle. */
    fun confirmReroute() {
        _state.update { it.copy(offRoute = false) }
        lastReroute = System.currentTimeMillis()
        reroute()
    }

    /** Bandeau « Tu t'es écarté du trajet » : on garde le trajet, plus de bandeau pendant 5 minutes. */
    fun dismissOffRoute() {
        offRouteMutedUntil = System.currentTimeMillis() + 5 * 60_000
        offRouteFixes = 0
        _state.update { it.copy(offRoute = false) }
    }

    fun dismissArrival() = _state.update { it.copy(arrivedSavedG = null, justUnlocked = emptyList()) }

    private fun onFollowFix(loc: Location) {
        val t = System.currentTimeMillis()
        if (loc.provider == LocationManager.GPS_PROVIDER) {
            lastGpsAt = t
        } else if (t - lastGpsAt < 10_000) {
            // Le GPS a répondu il y a moins de 10 s : la position réseau, moins précise, est ignorée.
            return
        }
        // Cap : celui du GPS quand on avance, sinon la boussole prend le relais.
        if (loc.hasBearing() && loc.hasSpeed() && loc.speed > 0.7f) {
            gpsHeadingAt = t
            moveHeading = loc.bearing
            moveHeadingAt = t
            val old = _state.value.heading
            if (old == null || angleDiff(old, loc.bearing) > 5f) _state.update { it.copy(heading = loc.bearing) }
        }
        lastFixAt = t
        if (_state.value.followNote == WAITING_GPS) _state.update { it.copy(followNote = null) }
        // Vitesse : celle du GPS, sinon estimée entre deux positions assez précises.
        val prev = prevFix
        val speed = when {
            loc.hasSpeed() -> loc.speed.toDouble()
            prev != null && loc.time - prev.time >= 5_000 && loc.accuracy < 100 && prev.accuracy < 100 ->
                loc.distanceTo(prev) / ((loc.time - prev.time) / 1000.0)
            else -> 0.0
        }
        if (speed > FAST_MS) fastAt = lastFixAt
        prevFix = loc
        // Sans cap GPS : sens du déplacement depuis le dernier point d'ancrage (12 m au moins).
        if (!loc.hasAccuracy() || loc.accuracy <= 30) {
            val anchor = headingAnchor
            if (anchor == null || loc.time - anchor.time > 60_000) {
                headingAnchor = loc
            } else if (loc.distanceTo(anchor) >= 12) {
                if (t - gpsHeadingAt > 5_000) {
                    moveHeading = (anchor.bearingTo(loc) + 360) % 360
                    moveHeadingAt = t
                }
                headingAnchor = loc
            }
        }
        _state.update { it.copy(location = GeoPoint(loc.latitude, loc.longitude)) }
        updateGuide()
        // Position trop imprécise : elle sert au guidage, pas à juger un écart ni l'arrivée (100 m).
        // En ville, le GPS d'un piéton annonce souvent 30 à 50 m : à 30 m près seulement, l'écart
        // n'était presque jamais jugé et le chemin était recalculé très tard (retour du 19/12).
        val acc = if (loc.hasAccuracy()) loc.accuracy else 0f
        if (acc > 100) return
        onFollowFix(GeoPoint(loc.latitude, loc.longitude), judge = acc <= 30, accuracy = acc.toDouble())
    }

    private fun onFollowFix(p: GeoPoint, judge: Boolean = true, accuracy: Double = 0.0) {
        val s = _state.value
        val original = s.selectedPlan ?: return
        val plan = s.guidedPlan ?: return
        val points = plan.legs.flatMap { it.path }.map { GeoPoint(it.lat, it.lon) }
        if (points.isEmpty()) return
        // Arrivée, sur une position reçue depuis « Y aller » (pas sur la dernière position
        // connue avant le départ du suivi).
        val lastLeg = s.guide?.leg == plan.legs.lastIndex
        if (lastFixAt >= followStartedAt && arrival.onFix(plan, p, accuracy, lastLeg, System.currentTimeMillis())) {
            arrived(plan)
            return
        }
        val off = distanceToPath(p, points)
        if (off < 300) onRoute = true
        // Dans un train, un métro ou un bus, le tracé relie les gares en ligne
        // droite : la voie s'en écarte facilement. Jamais d'écart ni de recalcul.
        if (inVehicle()) {
            offWalkFixes = 0
            offRouteFixes = 0
            // Rouler compte comme être en route ; l'heure prévue du train seule, non.
            if (System.currentTimeMillis() - fastAt < 3 * 60_000) onRoute = true
            if (_state.value.offRoute) _state.update { it.copy(offRoute = false) }
            return
        }
        // Marche ou vélo en cours du guidage : un seul critère d'écart, celui de la consigne
        // affichée (avant : l'étape la plus proche, souvent le train près d'une gare).
        val nearest = _state.value.guide?.leg?.takeIf { i ->
            val l = plan.legs.getOrNull(i)
            l != null && (l.kind == LegType.WALK || l.kind == LegType.BIKE) && l.path.size >= 2
        }
        // Trajet consulté de loin (autre départ que « Ma position ») : rien à recalculer d'ici avant de l'avoir rejoint.
        val joined = onRoute || s.from == Endpoint.Here
        if (nearest != null && joined && !_state.value.rerouting) {
            val walkOff = distanceToPath(p, plan.legs[nearest].path.map { GeoPoint(it.lat, it.lon) })
            offWalkFixes = when (walkOffVerdict(walkOff, accuracy)) {
                WalkOff.OFF -> offWalkFixes + 1
                WalkOff.ON -> 0
                WalkOff.UNSURE -> offWalkFixes
            }
            val now = System.currentTimeMillis()
            if (shouldRerouteWalk(offWalkFixes, now - lastWalkReroute)) {
                lastWalkReroute = now
                offWalkFixes = 0
                recalcFromHere(original, nearest, p)
            }
        }
        if (!judge) return
        offRouteFixes = if (onRoute && off > 250) offRouteFixes + 1 else 0
        if (off < 150 && _state.value.offRoute) _state.update { it.copy(offRoute = false) }
        // Écart confirmé (3 positions) : on propose de recalculer, sans rien imposer.
        if (offRouteFixes >= 3 && !_state.value.offRoute && System.currentTimeMillis() > offRouteMutedUntil) {
            _state.update { it.copy(offRoute = true) }
            if (guideFired.add("ecart-${System.currentTimeMillis() / 600_000}")) {
                GuideNotes.alert(getApplication(), GuideAlert("ecart", tr("Tu t'es écarté du trajet", "You have left the route"), tr("Ouvre CarboGO pour recalculer depuis ta position.", "Open CarboGO to recalculate from your location.")))
            }
        }
    }

    /** Arrivée : le trajet s'ajoute au compteur, les succès sont vérifiés. */
    private fun arrived(plan: PlanInfo) {
        val s = _state.value
        val app = getApplication<Application>()
        val now = LocalTime.now(PARIS)
        val today = LocalDate.now(PARIS)
        val saved = plan.savedCo2G.toInt()
        val active = plan.legs.none { it.kind == LegType.RIDE }
        val worst = !active && s.plans.size > 1 && plan.co2G >= (s.plans.maxOfOrNull { it.co2G } ?: 0u) &&
            s.plans.any { it.co2G < plan.co2G }
        val record = TripRecord(
            day = today.toEpochDay(),
            minute = now.hour * 60 + now.minute,
            savedG = saved,
            carG = plan.carCo2G.toInt(),
            tripG = plan.co2G.toInt(),
            // Écolo : trajet de l'onglet Écolo, ou trajet à la feuille (le moins de CO₂).
            eco = s.sort == SortMode.ECOLO || s.selected < 0 || s.selected == tabs(s).greenest,
            active = active,
            worst = worst,
            label = "${endpointLabel(s.from, plan.legs.firstOrNull()?.fromStation)} → ${endpointLabel(s.to, plan.legs.lastOrNull()?.toStation)}",
            lines = plan.legs.mapNotNull { leg -> leg.line?.let { s.lines[it]?.shortName } },
        )
        val unlocked = ledger.add(record)
        stopFollowing()
        // Les chemins de ce trajet ne servent plus (ils restent dans le cache local).
        _state.update { it.copy(streetPaths = emptyMap(), streetSteps = emptyMap()) }
        if (prefs.cowUnit && prefs.achievementNotif) unlocked.forEach { Notifier.achievement(app, it) }
        _state.update {
            it.copy(
                arrivedSavedG = saved,
                justUnlocked = unlocked,
                co2 = ledger.stats(today),
                today = ledger.day(today),
                achievements = ledger.achievements(today),
            )
        }
    }

    private fun endpointLabel(e: Endpoint?, station: UInt?): String = when (e) {
        is Endpoint.At -> e.station.label
        is Endpoint.Place -> e.address.label
        else -> station(station)?.label ?: HERE_LABEL
    }

    /** Recalcule depuis la position actuelle, même destination, et suit le meilleur trajet. */
    private fun reroute() {
        val c = core ?: return
        val s = _state.value
        val here = s.location ?: return
        val to = s.to?.let { place(it, s.toStations) } ?: return
        val from = PlaceArg.Point(here.lat, here.lon)
        _state.update { it.copy(rerouting = true) }
        viewModelScope.launch {
            try {
                val minutes = nowMinutes()
                val plans = withContext(Dispatchers.Default) { c.suggest(request(from, to, minutes, s)) }
                if (plans.isEmpty()) return@launch
                val best = sortPlans(plans, SortMode.RAPIDE, at = minutes, blocked = ::isBlocked).first().index
                _state.update {
                    it.copy(
                        from = Endpoint.Here,
                        fromText = HERE_LABEL,
                        fromStations = emptySet(),
                        minutes = null,
                        arriveBy = false,
                        plans = plans,
                        selected = best,
                        tiles = tiles(from, to, minutes),
                        followNote = tr("Nouveau trajet depuis votre position.", "New trip from your location."),
                    )
                }
                // Nouveau trajet : nouvelles alertes, partant d'aujourd'hui.
                guideFired.clear()
                guideEpoch = LocalDate.now(PARIS).toEpochDay()
                updateGuide()
                loadStreetPaths()
            } catch (e: CarboException) {
                _state.update { it.copy(followNote = tr("Recalcul impossible : ${e.message}", "Could not recalculate the trip.")) }
            } finally {
                _state.update { it.copy(rerouting = false) }
                updateNav()
            }
        }
    }

    /** Distance (m) d'un point au tracé, en projection locale équirectangulaire. */
    private fun distanceToPath(p: GeoPoint, path: List<GeoPoint>): Double {
        if (path.size == 1) return distanceM(p, path[0])
        val k = kotlin.math.cos(Math.toRadians(p.lat))
        fun xy(g: GeoPoint) = Pair((g.lon - p.lon) * k * 111_320.0, (g.lat - p.lat) * 110_540.0)
        var best = Double.MAX_VALUE
        for (i in 0 until path.size - 1) {
            val (ax, ay) = xy(path[i])
            val (bx, by) = xy(path[i + 1])
            val dx = bx - ax
            val dy = by - ay
            val len = dx * dx + dy * dy
            val t = if (len == 0.0) 0.0 else ((-ax * dx - ay * dy) / len).coerceIn(0.0, 1.0)
            val cx = ax + t * dx
            val cy = ay + t * dy
            best = minOf(best, kotlin.math.sqrt(cx * cx + cy * cy))
        }
        return best
    }

    // ---------------------------------------------------------------- temps réel et info trafic

    /** Appelé par l'activité : le temps réel et la recherche de position ne tournent qu'au premier plan. */
    fun setForeground(on: Boolean) {
        foreground = on
        if (on) {
            touch()
            startLive()
            checkData(force = false)
            checkOfflineMap(force = false)
            // Au retour (des réglages d'Android, par exemple), la recherche de position reprend si besoin.
            if (_state.value.location == null) refreshLocation()
        } else {
            liveJob?.cancel()
            liveJob = null
            stopLocating()
        }
    }

    private fun touch() {
        lastTouch = System.currentTimeMillis()
    }

    /**
     * Rafraîchissement au premier plan : passages au rythme de [LivePace] sur l'écran
     * des résultats ou du détail, info trafic toutes les 5 min, arrêt après
     * 10 min sans interaction (rien en arrière-plan).
     */
    private fun startLive() {
        if (!foreground || core == null || liveJob?.isActive == true) return
        liveJob = viewModelScope.launch {
            var tick = 0
            while (true) {
                if (System.currentTimeMillis() - lastTouch > 10 * 60_000) break
                // Info trafic toutes les 5 min au plus (10 × 30 s) ; le client garde le cache.
                if (tick % 10 == 0) refreshTraffic()
                val screen = _state.value.screen
                if (tick > 0 && (screen == Screen.RESULTS || screen == Screen.DETAIL)) refreshLive(onlyDue = true)
                avoidCuts()
                // Vélib : disponibilités toutes les minutes, sauf pendant un trajet Vélib suivi (stations figées).
                val st = _state.value
                if (tick > 0 && tick % 2 == 0 && st.tiles != null && (screen == Screen.RESULTS || screen == Screen.DETAIL) &&
                    !(st.following && st.selected == VELIB_SELECTED)
                ) refreshVelib()
                tick++
                kotlinx.coroutines.delay(30_000)
            }
            liveJob = null
        }
    }

    fun refreshTraffic(force: Boolean = false) {
        if (!rt.available) return
        viewModelScope.launch {
            val t = withContext(Dispatchers.IO) { rt.traffic(force) }
            applyTraffic(t)
        }
    }

    internal fun applyTraffic(t: Traffic?) {
        _state.update { it.copy(trafficError = rt.trafficError) }
        t ?: return
        val alerts = HashMap<UInt, Severity>()
        _state.value.lines.values.forEach { l ->
            Closures.lineSeverity(t, l.id)?.let { alerts[l.idx] = it }
        }
        _state.update { it.copy(traffic = t, lineAlerts = alerts) }
        val c = core ?: return
        viewModelScope.launch {
            val lines = _state.value.lines
            val cuts = withContext(Dispatchers.Default) {
                Interruptions.of(t, lines.values.associate { it.id to it.idx }) { line, stop ->
                    stationsHit(c, line, listOfNotNull(stop.area), listOf(stop.name)).firstOrNull()
                }
            }
            _state.update { it.copy(interruptions = cuts) }
            avoidCuts()
            val (closed, notes) = withContext(Dispatchers.Default) {
                val found = LinkedHashMap<UInt, String>()
                Closures.closedStops(t).forEach { cs ->
                    val line = lines.values.firstOrNull { it.id == cs.lineId }
                    stationsHit(c, line?.idx, cs.areas, cs.names).forEach { st ->
                        val until = Closures.untilLabel(cs.until).let { u -> if (u.isEmpty()) "" else tr(" jusqu'au $u", " until $u") }
                        val label = (c.station(st)?.name ?: "?") + (line?.let { " (${lineLabel(it)})" } ?: "") + tr(" : non desservie$until", ": not served$until")
                        if (st !in found) found[st] = label
                    }
                }
                found.keys.toSet() to found.values.toList()
            }
            val before = _state.value
            if (closed == before.closedStations && notes == before.closedNotes) return@launch
            _state.update { it.copy(closedStations = closed, closedNotes = notes) }
            if (closed == before.closedStations) return@launch
            // Info trafic arrivée après la recherche : on recalcule si un trajet affiché passe par une gare fermée.
            if (before.screen == Screen.RESULTS && !before.searching && before.dayOffset == 0 &&
                before.plans.any { Closures.usesClosed(it, closed) }
            ) plan()
        }
    }

    /**
     * Gares visées par une perturbation : par leurs zones d'arrêt quand le paquet
     * les connaît, sinon par le nom que donne PRIM, parmi les gares de la ligne
     * (PRIM vise souvent les quais, que le paquet ne relie pas aux gares).
     */
    private fun stationsHit(c: CarboGo, line: UInt?, areas: List<String>, names: List<String>): Set<UInt> {
        val byArea = if (areas.isEmpty()) emptyList() else c.stationsForAreas(areas)
            .filter { idx -> line == null || c.station(idx)?.lines?.contains(line) == true }
        if (byArea.isNotEmpty()) return byArea.toSet()
        line ?: return emptySet()
        return names.mapNotNull { name ->
            // Large : la recherche donne aussi les arrêts de la ville, et la gare est choisie par sa ligne.
            val hits = runCatching { c.search(name, 200u) }.getOrDefault(emptyList())
            Closures.matchStation(name, line, hits.map { Triple(it.idx, it.name, it.lines) })
        }.toSet()
    }

    /** Étape suivie en direct, et le transport pris juste avant dans le même trajet. */
    private class Followed(val leg: LegInfo, val before: LegInfo?)

    /** Dernière demande réussie de chaque gare (ms), pour espacer les suivantes ([LivePace]). */
    private val asked = HashMap<UInt, Long>()

    /** Étapes dont on veut le temps réel : toutes celles du trajet ouvert ou suivi, ou les premières de la liste. */
    private fun liveLegs(s: PlannerState): List<Followed> {
        if (s.dayOffset != 0) return emptyList()
        if (s.screen == Screen.DETAIL || (s.following && s.screen != Screen.RESULTS)) {
            val rides = s.selectedPlan?.legs.orEmpty().filter { it.kind == LegType.RIDE }
            return rides.mapIndexed { i, leg -> Followed(leg, rides.getOrNull(i - 1)) }
        }
        return s.plans.take(10).mapNotNull { p -> p.legs.firstOrNull { it.kind == LegType.RIDE } }.map { Followed(it, null) }
    }

    /** Est-ce le moment de redemander le départ de cette étape ? */
    private fun due(f: Followed, s: PlannerState, nowMs: Long): Boolean {
        val now = nowMs / 1000
        val midnight = LocalDate.now(PARIS).atStartOfDay(PARIS).toEpochSecond()
        // Trajet cherché avant minuit et lu après : ses heures se comptent depuis la veille.
        val planned = midnight + f.leg.depart.toLong() * 60
        val day = if (planned - now > 12 * 3600) -86_400L else 0L
        val visit = f.leg.line?.let { s.lines[it]?.id }?.let { line ->
            LiveMatch.match(s.live[f.leg.fromStation]?.visits.orEmpty(), line, planned + day, station(f.leg.direction)?.name, f.leg.tripId)
        }
        val delay = visit?.takeIf { !it.cancelled }?.let { (it.expectedS - planned - day).coerceAtLeast(0) } ?: 0
        val before = f.before?.let { midnight + day + it.depart.toLong() * 60..midnight + day + it.arrive.toLong() * 60 }
        return LivePace.due(now, asked[f.leg.fromStation]?.div(1000), planned + day + delay, before)
    }

    /** Passages en direct des étapes affichées ; [onlyDue] : seulement celles dont c'est le moment. */
    fun refreshLive(onlyDue: Boolean = false) {
        val c = core ?: return
        if (!rt.available) return
        val s = _state.value
        val nowMs = System.currentTimeMillis()
        val stations = liveLegs(s).filter { !onlyDue || due(it, s, nowMs) }.mapNotNull { it.leg.fromStation }.distinct()
        if (stations.isEmpty()) return
        stations.forEach { asked[it] = nowMs }
        viewModelScope.launch {
            val (byStation, failure) = withContext(Dispatchers.IO) {
                val areas = stations.associateWith { st -> c.stationAreas(st).mapNotNull { PrimParse.areaNumber(it) } }
                // Au plus 20 zones d'arrêt (deux appels groupés au relais).
                val wanted = areas.values.flatten().distinct().take(20)
                val res = rt.arrivals(wanted)
                areas.mapValues { (_, nums) ->
                    val lives = nums.mapNotNull { res[it] }
                    val visits = lives.flatMap { it.visits }.sortedBy { it.expectedS }
                    StopLive(visits, if (visits.isEmpty()) lives.firstNotNullOfOrNull { it.error } else null)
                } to Outage.of(res.values)
            }
            // En panne : à redemander dès la prochaine fois.
            byStation.forEach { (st, live) -> if (live.error != null) asked -= st }
            _state.update { it.copy(live = it.live + byStation, liveError = failure) }
        }
    }

    /**
     * Contournement : si un trajet proposé emprunte une ligne interrompue, nouveau
     * calcul qui évite les gares touchées (ou toute la ligne), classé comme les autres trajets.
     */
    private suspend fun addDetours(c: CarboGo, from: PlaceArg, to: PlaceArg, minutes: Int, s: PlannerState, plans: List<PlanInfo>) {
        val t = _state.value.traffic ?: return
        val blocked = LinkedHashMap<UInt, List<LineImpact>>()
        plans.take(5).forEach { p ->
            p.legs.mapNotNull { it.line }.forEach { idx ->
                val line = _state.value.lines[idx] ?: return@forEach
                // Seules les interruptions de toute la ligne : les arrêts non desservis sont déjà
                // évités par la recherche (voir [Closures]).
                val impacts = Closures.wholeLineBlocked(t, line.id)
                if (impacts.isNotEmpty()) blocked[idx] = impacts
            }
        }
        if (blocked.isEmpty()) return
        // Le contournement évite toutes les lignes interrompues du réseau, pas seulement
        // celles du trajet : sinon il pouvait passer par une autre ligne interrompue
        // (retour du 17/12 : « Évite bus 137 » proposait le bus 277, lui aussi interrompu).
        val everywhere = LinkedHashMap<UInt, List<LineImpact>>(blocked)
        _state.value.lines.values.forEach { line ->
            if (line.idx in everywhere) return@forEach
            val impacts = Closures.wholeLineBlocked(t, line.id)
            if (impacts.isNotEmpty()) everywhere[line.idx] = impacts
        }
        val avoidLines = HashSet<UInt>()
        val avoidStations = HashSet<UInt>()
        withContext(Dispatchers.Default) {
            everywhere.forEach { (idx, impacts) ->
                if (impacts.any { it.whole }) {
                    avoidLines += idx
                } else {
                    val st = stationsHit(c, idx, impacts.flatMap { it.stops }, impacts.flatMap { it.names })
                    if (st.isEmpty()) avoidLines += idx else avoidStations += st
                }
            }
        }
        val req = request(from, to, minutes, s).let {
            it.copy(avoidLines = (it.avoidLines + avoidLines).distinct(), avoidStations = (it.avoidStations + avoidStations).distinct())
        }
        val found = runCatching {
            withContext(Dispatchers.Default) { if (s.arriveBy) c.suggestArriveBy(req) else c.suggest(req) }
        }.getOrNull().orEmpty()
        val known = plans.map { p -> p.legs.mapNotNull { it.line } }.toSet()
        val fresh = found.filter { p ->
            val used = p.legs.mapNotNull { it.line }
            used !in known && used.none { it in avoidLines }
        }.take(2)
        if (fresh.isEmpty()) return
        val label = tr("Évite ", "Avoids ") + blocked.keys.mapNotNull { _state.value.lines[it] }.joinToString(", ") { lineLabel(it) } + tr(" (interrompu)", " (suspended)")
        _state.update { st ->
            if (st.plans !== plans) return@update st
            val all = st.plans + fresh
            st.copy(plans = all, detours = fresh.indices.associate { plans.size + it to label })
        }
    }

    fun openTraffic() {
        _state.update { it.copy(screen = Screen.TRAFFIC) }
        touch()
        startLive()
        refreshTraffic(force = false)
    }

    /** Clé PRIM personnelle (Réglages) : vide = retour au relais. */
    fun setPersonalKey(key: String?) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { rt.setPersonalKey(key) }
            _state.update { it.copy(realtime = rt.available, personalKey = rt.hasPersonalKey, live = emptyMap(), liveError = null) }
            refreshTraffic(force = true)
            refreshLive()
        }
    }

    // ---------------------------------------------------------------- mon CO₂

    fun openCo2() {
        val today = LocalDate.now(PARIS)
        _state.update { it.copy(screen = Screen.CO2, co2 = ledger.stats(today), today = ledger.day(today), achievements = ledger.achievements(today)) }
    }

    fun setCo2YearView(year: Boolean) = _state.update { it.copy(co2YearView = year) }

    fun resetCo2() {
        ledger.clear()
        val today = LocalDate.now(PARIS)
        _state.update { it.copy(co2 = ledger.stats(today), today = ledger.day(today), achievements = ledger.achievements(today)) }
    }

    /** Écran « Compteur de prout » : bilan du jour, avec l'unité ludique seulement. */
    fun openPets() {
        val today = LocalDate.now(PARIS)
        _state.update { it.copy(screen = Screen.PETS, today = ledger.day(today), achievements = ledger.achievements(today)) }
    }

    fun openAchievements() {
        val today = LocalDate.now(PARIS)
        ledger.unlockNew(today)
        _state.update { it.copy(screen = Screen.ACHIEVEMENTS, achievements = ledger.achievements(today)) }
    }

    /** Ouverture depuis une notification de succès ; sans l'unité ludique, « Mon CO₂ » seulement. */
    fun openFromNotification(target: String?) {
        if (target == Notifier.OPEN_ACHIEVEMENTS) {
            if (prefs.cowUnit) openAchievements() else openCo2()
        }
    }

    // ---------------------------------------------------------------- sauvegarde

    /** Écrit la sauvegarde dans le fichier choisi par l'utilisateur. */
    fun exportData(uri: android.net.Uri) {
        val c = core ?: return
        viewModelScope.launch {
            val note = withContext(Dispatchers.IO) {
                try {
                    val text = Backup.export(c, prefs, ledger)
                    getApplication<Application>().contentResolver.openOutputStream(uri, "wt")?.use { it.write(text.toByteArray()) }
                        ?: throw java.io.IOException(tr("fichier inaccessible", "file not accessible"))
                    tr("Données exportées", "Data exported")
                } catch (e: Exception) {
                    tr("Export impossible : ${e.message ?: e}", "Export failed: ${e.message ?: e}")
                }
            }
            _state.update { it.copy(backupNote = note) }
        }
    }

    /** Fusionne la sauvegarde choisie avec les données du téléphone. */
    fun importData(uri: android.net.Uri) {
        val c = core ?: return
        viewModelScope.launch {
            val today = LocalDate.now(PARIS)
            val note = withContext(Dispatchers.IO) {
                try {
                    val bytes = getApplication<Application>().contentResolver.openInputStream(uri)?.use { input ->
                        val buf = java.io.ByteArrayOutputStream()
                        val chunk = ByteArray(64 * 1024)
                        while (true) {
                            val n = input.read(chunk)
                            if (n < 0) break
                            buf.write(chunk, 0, n)
                            if (buf.size() > Backup.MAX_BYTES) throw IllegalArgumentException(tr("fichier trop gros", "file too large"))
                        }
                        buf.toByteArray()
                    } ?: throw java.io.IOException(tr("fichier inaccessible", "file not accessible"))
                    Backup.import(c, prefs, ledger, String(bytes), today).text()
                } catch (e: Exception) {
                    tr("Import impossible : ${e.message ?: e}", "Import failed: ${e.message ?: e}")
                }
            }
            _state.update {
                it.copy(
                    backupNote = note,
                    places = prefs.places,
                    trips = prefs.trips,
                    avoidModes = prefs.avoidModes,
                    avoidLines = prefs.avoidLines,
                    avoidStations = prefs.avoidStations,
                    sort = sortModeOf(prefs.sort) ?: it.sort,
                    cowUnit = prefs.cowUnit,
                    achievementNotif = prefs.achievementNotif,
                    dataMobile = prefs.dataMobile,
                    co2 = ledger.stats(today),
                    today = ledger.day(today),
                    achievements = ledger.achievements(today),
                )
            }
        }
    }

    // ---------------------------------------------------------------- langue

    fun setLang(choice: LangChoice) {
        prefs.lang = choice
        _state.update { it.copy(lang = choice) }
        if (Lang.apply(getApplication())) languageChanged()
    }

    /**
     * La langue vient de changer. Les écrans se redessinent seuls ; restent les textes déjà écrits
     * dans l'état : « Ma position », les notes, et les lignes interrompues des trajets et du trafic.
     */
    fun languageChanged() {
        _state.update {
            it.copy(
                fromText = if (it.from == Endpoint.Here) HERE_LABEL else it.fromText,
                toText = if (it.to == Endpoint.Here) HERE_LABEL else it.toText,
                dataNote = null, offlineNote = null, backupNote = null, followNote = null, error = null,
            )
        }
        applyTraffic(_state.value.traffic)
        val s = _state.value
        if (s.plans.isNotEmpty() && !s.following) {
            plan()
            // La recherche refaite ne change pas d'écran.
            _state.update { it.copy(screen = s.screen) }
        }
        if (s.following) updateGuide()
    }

    // ---------------------------------------------------------------- réglages CO₂

    fun setCowUnit(on: Boolean) {
        prefs.cowUnit = on
        _state.update { it.copy(cowUnit = on) }
    }

    /** Au premier « Y aller » : proposer d'exclure l'app de l'optimisation de batterie (une seule fois). */
    fun shouldAskBattery(): Boolean {
        // Version Google Play : seulement le bouton des réglages, pas de liste ouverte en plein départ.
        if (BuildConfig.PLAY) return false
        val app = getApplication<Application>()
        if (Battery.ignoring(app) || prefs.batteryAsked) return false
        prefs.batteryAsked = true
        return true
    }

    fun setAchievementNotif(on: Boolean) {
        prefs.achievementNotif = on
        _state.update { it.copy(achievementNotif = on) }
    }

    /** Panneau des résultats : true agrandi, false réduit, null bascule. */
    fun setResultsExpanded(expanded: Boolean?) = _state.update { it.copy(resultsExpanded = expanded ?: !it.resultsExpanded) }

    override fun onCleared() {
        networkCallback?.let { getApplication<Application>().getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(it) }
        stopLocating()
        stopFollowing()
        super.onCleared()
    }

    // ---------------------------------------------------------------- choix sur la carte

    /** Ouvre la carte autour du départ ou de l'arrivée pour y choisir les stations. */
    fun startPick(field: Field) {
        val s = _state.value
        val e = (if (field == Field.FROM) s.from else s.to) ?: run {
            startSearch(field)
            return
        }
        val center = endpointPoint(e) ?: run {
            _state.update { it.copy(error = tr("Position inconnue : activez la localisation ou tapez une adresse.", "Location unknown: turn on location or type an address.")) }
            return
        }
        whenOpen {
            _state.update { it.copy(screen = Screen.PICK, pickField = field, pickCenter = center, editing = null) }
            loadPickNearby(center)
        }
    }

    /** Appui long sur la carte : ce point devient l'arrivée, puis choix des stations. */
    fun pickPoint(p: GeoPoint) {
        val a = Address(tr("Point sur la carte", "Point on the map"), "%.5f, %.5f".format(p.lat, p.lon), p.lat, p.lon)
        _state.update {
            val from = it.from ?: if (it.location != null) Endpoint.Here else null
            it.copy(
                to = Endpoint.Place(a),
                toText = a.label,
                toStations = emptySet(),
                from = from,
                fromText = if (from == Endpoint.Here) HERE_LABEL else it.fromText,
            )
        }
        startPick(Field.TO)
    }

    private fun endpointPoint(e: Endpoint): GeoPoint? = when (e) {
        Endpoint.Here -> _state.value.location
        is Endpoint.At -> GeoPoint(e.station.lat, e.station.lon)
        is Endpoint.Place -> GeoPoint(e.address.lat, e.address.lon)
    }

    private fun loadPickNearby(center: GeoPoint) {
        val c = core ?: return
        viewModelScope.launch {
            val (near, shapes) = withContext(Dispatchers.Default) {
                val near = c.nearby(center.lat, center.lon, 800.0, 30u).map {
                    PickStation(it.station, it.distanceM, kotlin.math.ceil(it.distanceM * 1.3 / 75.0).toInt().coerceAtLeast(1))
                }
                // Tracés des lignes qui desservent les stations proches (au plus 15 lignes).
                val lines = _state.value.lines
                val wanted = near.flatMap { it.station.lines }.distinct().take(15)
                val shapes = wanted.flatMap { l ->
                    val color = lines[l]?.let { hexColor(it.color) } ?: "#777777"
                    try {
                        c.lineShapes(l).map { MapLine(decodePolyline(it), color) }
                    } catch (e: CarboException) {
                        emptyList()
                    }
                }
                near to shapes
            }
            _state.update { it.copy(pickNearby = near, pickShapes = shapes) }
        }
    }

    fun togglePickStation(idx: UInt) {
        _state.update {
            when (it.pickField) {
                Field.FROM -> it.copy(fromStations = it.fromStations.let { v -> if (idx in v) v - idx else v + idx })
                Field.TO -> it.copy(toStations = it.toStations.let { v -> if (idx in v) v - idx else v + idx })
                null -> it
            }
        }
    }

    /** Revenir à « toutes les stations proches » pour ce côté du trajet. */
    fun clearPick() {
        _state.update {
            when (it.pickField) {
                Field.FROM -> it.copy(fromStations = emptySet())
                Field.TO -> it.copy(toStations = emptySet())
                null -> it
            }
        }
    }

    fun confirmPick() {
        val s = _state.value
        _state.update { it.copy(pickField = null, pickNearby = emptyList(), pickShapes = emptyList()) }
        if (s.from != null && s.to != null) plan() else open(Screen.SEARCH)
    }

    private fun today(): UInt = LocalDate.now(PARIS).toEpochDay().toUInt()

    fun nowMinutes(): Int = LocalTime.now(PARIS).let { it.hour * 60 + it.minute }

    fun minutesUntil(depart: Int): Int = depart - nowMinutes()

    companion object {
        val HERE_LABEL: String get() = tr("Ma position", "My location")
        /** Au-delà de 20 km/h (5,6 m/s), on considère que le voyageur est dans un véhicule. */
        private const val FAST_MS = 5.6
        const val WALK_SELECTED = -1

        /** Message du suivi tant qu'aucune position n'est arrivée depuis « Y aller ». */
        val WAITING_GPS: String get() = tr("En attente du GPS…", "Waiting for GPS…")

        const val BIKE_SELECTED = -2
        const val VELIB_SELECTED = -3
        /** Trajets mixtes de Sobre : -100 pour le premier, -101 pour le deuxième… */
        const val SOBER_SELECTED = -100
        /** Le paquet horaires couvre 14 jours : aujourd'hui et les 13 suivants. */
        const val MAX_DAYS_AHEAD = 13

        /**
         * Heure proposée à l'ouverture du sélecteur : l'heure choisie si elle est encore
         * à venir, sinon l'heure du moment (calculée au toucher, pas à l'affichage).
         */
        fun pickerStart(minutes: Int?, dayOffset: Int, now: Int): Int =
            minutes?.takeIf { dayOffset > 0 || it > now } ?: now
    }
}
