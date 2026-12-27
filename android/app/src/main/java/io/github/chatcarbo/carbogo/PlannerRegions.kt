package io.github.chatcarbo.carbogo

import io.github.chatcarbo.carbogo.core.StopIndex
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Ajout d'une région en cours, en attente ou impossible : bandeau de l'accueil et des résultats. */
data class RegionAdd(
    val names: List<String>,
    val status: Status,
    /** Taille à télécharger (octets), pour [Status.WAITING_WIFI]. */
    val size: Long = 0,
    /** Pourquoi l'ajout a échoué (« hors ligne »), pour [Status.FAILED]. */
    val reason: String? = null,
) {
    enum class Status { BUSY, WAITING_WIFI, FAILED }
}

/** Arrêt d'une région pas encore installée, proposé par la recherche. */
data class RegionStop(val area: String, val name: String, val city: String, val label: String, val network: String, val region: String, val lat: Double, val lon: Double)

/** Lieu demandé sans aucun arrêt autour ; [outside] : il n'y en a pas non plus dans toute la contrée, comme à Nouméa. */
data class NoService(val name: String, val outside: Boolean)

/** Sans arrêt à moins de cette distance, l'app ne couvre pas du tout cet endroit. */
private const val OUTSIDE_M = 50_000.0

/** Un arrêt à moins de cette distance d'un lieu y « mène » : une bonne vingtaine de minutes à pied. */
private const val NEAR_M = 2000.0

/** Après un échec, entre deux essais que le voyageur n'a pas demandés (la position change souvent). */
private const val AUTO_RETRY_MS = 10 * 60_000L

/**
 * Régions ajoutées au premier besoin. Les trains sont toujours installés ; les horaires
 * d'une région, Île-de-France comprise (quelques Mo), arrivent quand un trajet, un favori ou la position
 * y mène, et restent ensuite. La liste des arrêts de toutes les régions, sur le téléphone,
 * dit laquelle : rien n'est demandé en ligne avant le téléchargement lui-même.
 */
internal class RegionsPart(ctx: PlannerContext) : PlannerPart(ctx) {
    private val updater = DataUpdater(app)
    private var index: StopIndex? = null
    private var catalogue: Map<String, PackInfo> = emptyMap()
    private var installed: Set<String> = emptySet()
    private var job: Job? = null
    /** Régions encore à installer, demandées par le voyageur (`true`) ou non. */
    private val asked = LinkedHashMap<String, Boolean>()
    private var lastAutoTry = 0L

    /** À chaque réseau ouvert : régions installées, et liste des arrêts des autres. */
    suspend fun onDataLoaded(packs: List<PackInfo>) {
        installed = packs.filter { it.onDemand }.map { it.id }.toSet()
        val (stops, all) = withContext(Dispatchers.IO) { CarboData.regionIndex(app) to CarboData.regions(app) }
        // L'ancien index peut encore servir à une recherche en cours : le ramasse-miettes le fermera.
        index = stops
        catalogue = all.associateBy { it.id }
        asked.keys -= installed
        state.update { it.copy(regions = names(installed)) }
        // Favoris, position, et régions dont l'ajout avait été interrompu.
        val points = favouritePoints() + listOfNotNull(state.value.location)
        add(near(points) + (prefs.regions - installed).filter { it in catalogue }, byUser = false)
    }

    /** Faut-il chercher les adresses autour de Paris ? Oui tant que rien ne montre un usage ailleurs. */
    val aroundParis: Boolean get() = installed.isEmpty() || CarboData.IDFM in installed

    private fun names(ids: Collection<String>): List<String> =
        ids.mapNotNull { catalogue[it]?.regionName }.distinct().sorted()

    private fun favouritePoints(): List<GeoPoint> =
        (state.value.places.map { it.station } + state.value.trips.flatMap { listOfNotNull(it.from, it.to) })
            .distinct().mapNotNull { station(it) }.map { GeoPoint(it.lat, it.lon) }

    /** Régions pas encore installées qui ont un arrêt près d'un de ces points. */
    private suspend fun near(points: List<GeoPoint>): Set<String> {
        val i = index ?: return emptySet()
        if (points.isEmpty()) return emptySet()
        return withContext(Dispatchers.Default) { points.flatMap { i.near(it.lat, it.lon, NEAR_M) }.toSet() } - installed
    }

    /** Parmi ces lieux, ceux que n'approche aucun arrêt, ni installé ni dans une région à ajouter. */
    suspend fun withoutService(places: List<Pair<String, GeoPoint>>): List<NoService> {
        val i = index ?: return emptyList()
        val c = core ?: return emptyList()
        fun none(p: GeoPoint, radiusM: Double) = c.nearby(p.lat, p.lon, radiusM, 1u).isEmpty() && i.near(p.lat, p.lon, radiusM).isEmpty()
        return withContext(Dispatchers.Default) {
            places.filter { (_, p) -> none(p, NEAR_M) }.map { (name, p) -> NoService(name, outside = none(p, OUTSIDE_M)) }.distinct()
        }
    }

    /** Un favori vient d'être ajouté. */
    fun onFavourites() {
        scope.launch { add(near(favouritePoints()), byUser = true) }
    }

    /** Une nouvelle position : la région autour s'installe en Wi-Fi, ou sur réseau mobile si c'est permis. */
    fun onPosition(p: GeoPoint) {
        scope.launch { add(near(listOf(p)), byUser = false) }
    }

    /** Un trajet demandé. Les horaires déjà là répondent tout de suite ; la recherche reprend après l'ajout. */
    fun onTrip(points: List<GeoPoint>) {
        scope.launch {
            val ids = near(points)
            add(ids, byUser = true)
            // Le message d'un trajet précédent ne concerne pas celui-ci.
            if (ids.isEmpty()) state.update { s -> if (s.regionAdd?.status == RegionAdd.Status.FAILED) s.copy(regionAdd = null) else s }
        }
    }

    /** Bouton du bandeau : réessayer, ou télécharger sans attendre le Wi-Fi. */
    fun retry() = add(asked.keys.toSet(), byUser = true)

    /** Carte d'une région choisie en entier : ses horaires viennent avec, en Wi-Fi sauf si le réseau mobile est permis. */
    fun addChosen(ids: Set<String>) {
        lastAutoTry = 0
        add(ids.filter { it in catalogue }.toSet() - installed, byUser = false)
    }

    /** APK d'essai : toutes les régions, pour mesurer le pire cas. */
    fun addAll() = add(catalogue.keys - installed, byUser = true)

    /** APK d'essai : retour aux trains seuls (les régions des favoris et de la position reviennent). */
    fun clear() {
        prefs.regions = emptySet()
        asked.clear()
        lastAutoTry = 0
        scope.launch { data.installNow() }
    }

    /** Zones d'arrêt d'une sauvegarde : installe d'abord leurs régions. Faux si l'une d'elles manque encore. */
    suspend fun addForAreas(areas: List<String>): Boolean {
        val i = index ?: return true
        val ids = withContext(Dispatchers.Default) { i.packsOf(areas) }.toSet() - installed
        if (ids.isEmpty()) return true
        add(ids, byUser = true)
        while (job?.isActive == true) job?.join()
        return installed.containsAll(ids)
    }

    /** Arrêts des régions pas encore installées dont le nom correspond. */
    fun search(text: String): List<RegionStop> {
        val i = index ?: return emptyList()
        return i.search(text, installed.toList(), 6u).mapNotNull { s ->
            catalogue[s.pack]?.let { RegionStop(s.area, s.name, s.city, s.label, s.network, it.regionName, s.lat, s.lon) }
        }
    }

    private fun add(ids: Set<String>, byUser: Boolean) {
        if (ids.isEmpty()) return
        ids.forEach { asked[it] = byUser || asked[it] == true }
        if (job?.isActive == true) return
        val now = System.currentTimeMillis()
        if (!byUser && now - lastAutoTry < AUTO_RETRY_MS) return
        if (!byUser) lastAutoTry = now
        job = scope.launch {
            // D'autres régions peuvent être demandées pendant l'ajout des premières.
            var done = emptySet<String>()
            while (true) {
                val next = asked.keys.toSet()
                if (next.isEmpty() || next == done) break
                done = next
                install(next, asked.values.any { it })
            }
        }
    }

    private suspend fun install(ids: Set<String>, byUser: Boolean) {
        val names = names(ids)
        state.update { it.copy(regionAdd = RegionAdd(names, RegionAdd.Status.BUSY)) }
        prefs.regions += ids
        val outcome = withContext(Dispatchers.IO) {
            if (CarboData.usable(app, ids, LocalDate.now(LOCAL_ZONE))) DataUpdater.Outcome.Ready
            else updater.fetchRegions(ids, byUser || prefs.dataMobile)
        }
        val next = when (outcome) {
            DataUpdater.Outcome.Ready -> {
                data.installNow()
                lastAutoTry = 0
                // Encore absente : le réseau n'a pas pu être refait.
                if (installed.containsAll(ids)) null else RegionAdd(names, RegionAdd.Status.FAILED, reason = "vérifiez la place libre sur le téléphone")
            }
            is DataUpdater.Outcome.WaitingWifi -> RegionAdd(names, RegionAdd.Status.WAITING_WIFI, size = outcome.size)
            is DataUpdater.Outcome.Failed -> RegionAdd(names, RegionAdd.Status.FAILED, reason = outcome.reason)
            DataUpdater.Outcome.UpToDate -> null
        }
        // Sans demande du voyageur, un échec reste discret : nouvel essai plus tard.
        state.update { it.copy(regionAdd = next?.takeIf { n -> byUser || n.status != RegionAdd.Status.FAILED }) }
    }

    /** Attend un écran où le réseau peut changer : ni détail d'un trajet, ni « Y aller », ni choix sur la carte. */
    suspend fun awaitIdle() {
        state.first { !it.following && it.screen != Screen.DETAIL && it.screen != Screen.PICK }
    }
}
