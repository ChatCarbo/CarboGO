package io.github.chatcarbo.carbogo

import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import io.github.chatcarbo.carbogo.core.LegType
import io.github.chatcarbo.carbogo.core.PlanInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Carte hors ligne : suit la position, le trajet ouvert et les favoris, et garde la carte
 * autour ; garde aussi en entier les régions choisies.
 */
internal class MapPart(ctx: PlannerContext) : PlannerPart(ctx) {
    private val store = OfflineMap(app)
    private val lock = Mutex()

    /** Changé pour refaire le point sans que rien n'ait bougé : retour au premier plan, autre réseau. */
    private val tick = MutableStateFlow(0)
    private var callback: ConnectivityManager.NetworkCallback? = null

    @OptIn(FlowPreview::class)
    suspend fun start() {
        val regions = withContext(Dispatchers.IO) { MapRegion.load(app) }
        state.update { it.copy(offlineOn = prefs.offlineMap, offlineAsk = !prefs.offlineMapChosen, mapRegions = regions, mapChosen = prefs.mapRegions) }
        if (choice.active) show()
        // Refusée : rien ne reste. Pas encore choisie : on ne touche à rien.
        if (!choice.active && prefs.offlineMapChosen) withContext(Dispatchers.IO) { store.remove() }
        watchNetwork()
        combine(state, tick) { s, n -> watched(s) to n }
            .distinctUntilChanged()
            // Le temps qu'une position se précise ou qu'on ait fini de comparer les trajets.
            .debounce(2_000)
            .conflate()
            .collect { (w, _) -> if (w.ready && w.choice.active) sync(w) }
    }

    /** Refait le point (retour au premier plan, Wi-Fi retrouvé). */
    fun check() = tick.update { it + 1 }

    /** Fenêtre fermée sans choisir : rien n'est téléchargé, la question reviendra au prochain lancement. */
    fun postponeChoice() = state.update { it.copy(offlineAsk = false) }

    /** Premier lancement : la carte autour de soi, et des régions entières avec leurs horaires. */
    fun choose(auto: Boolean, regions: Set<String>) {
        set(Choice(auto, regions))
        addTimetables(regions)
    }

    fun setOfflineMap(on: Boolean) = set(choice.copy(auto = on))

    fun addRegion(id: String) {
        set(choice.let { it.copy(regions = it.regions + id) })
        addTimetables(setOf(id))
    }

    /** Retire la carte d'une région, ou arrête son téléchargement. Ses horaires restent : des trajets peuvent s'en servir. */
    fun removeRegion(id: String) = set(choice.let { it.copy(regions = it.regions - id) })

    private fun addTimetables(ids: Set<String>) =
        regions.addChosen(state.value.mapRegions.filter { it.id in ids }.flatMap { it.packs }.toSet())

    /** Ce que l'utilisateur garde : la carte autour de lui, et des régions entières. */
    private data class Choice(val auto: Boolean, val regions: Set<String>) {
        val active: Boolean get() = auto || regions.isNotEmpty()
    }

    private val choice: Choice get() = Choice(prefs.offlineMap, prefs.mapRegions)

    private fun set(new: Choice) {
        val old = choice
        prefs.offlineMap = new.auto
        prefs.mapRegions = new.regions
        state.update { it.copy(offlineOn = new.auto, mapChosen = new.regions, offlineAsk = false, offlineNote = null) }
        if (new.auto >= old.auto && new.regions.containsAll(old.regions)) return
        // Un téléchargement en cours voit le choix changer et s'arrête ; la suppression attend sa fin.
        scope.launch {
            lock.withLock {
                if (choice != new) return@withLock
                if (new.active) {
                    withContext(Dispatchers.IO) { store.prune(need(watched(state.value)).cells().toSet()) }
                    show()
                } else {
                    withContext(Dispatchers.IO) { store.remove() }
                    state.update {
                        it.copy(
                            offlineView = null, offlineVersion = null, offlineBytes = 0, mapCover = emptyMap(),
                            offlineNote = if (it.offlineView == null) null else tr("Carte supprimée du téléphone", "Map deleted from the phone"),
                        )
                    }
                }
            }
        }
    }

    /** Ce qui, dans l'état, change la carte à garder. */
    private data class Watched(
        val choice: Choice,
        val ready: Boolean,
        /** Carré de la position (6 km) : bouger dedans ne change rien. */
        val square: List<MapCell>,
        val here: GeoPoint?,
        val plan: PlanInfo?,
        val places: List<FavPlace>,
        val trips: List<FavTrip>,
    ) {
        // La position exacte sert au calcul, pas à la comparaison.
        override fun equals(other: Any?) = other is Watched && choice == other.choice && ready == other.ready && square == other.square &&
            plan == other.plan && places == other.places && trips == other.trips

        override fun hashCode() = square.hashCode() * 31 + places.hashCode()
    }

    private fun watched(s: PlannerState) = Watched(
        choice = Choice(s.offlineOn, s.mapChosen),
        ready = !s.loading,
        square = s.location?.let { MapNeed(here = it).cells() }.orEmpty(),
        here = s.location,
        plan = s.mapPlan.takeIf { s.screen == Screen.DETAIL || s.following },
        places = s.places,
        trips = s.trips,
    )

    private fun need(w: Watched): MapNeed {
        val whole = state.value.mapRegions.filter { it.id in w.choice.regions }
        if (!w.choice.auto) return MapNeed(regions = whole)
        val at = { idx: UInt? -> station(idx)?.let { GeoPoint(it.lat, it.lon) } }
        return MapNeed(
            here = w.here,
            legs = w.plan?.legs.orEmpty().map { l -> l.path.map { GeoPoint(it.lat, it.lon) } to (l.kind != LegType.RIDE) },
            places = w.places.mapNotNull { at(it.station) },
            // « Ma position » vers un lieu : seule l'arrivée est fixe.
            trips = w.trips.mapNotNull { t -> at(t.to)?.let { to -> (at(t.from) ?: to) to to } },
            regions = whole,
        )
    }

    private suspend fun sync(w: Watched) = lock.withLock {
        // Sans réseau, rien à dire ni à faire : le retour du réseau relance le point.
        if (choice != w.choice || !state.value.online) return@withLock
        val need = need(w)
        // Une région entière pèse trop pour un forfait mobile, même quand il est permis pour le reste.
        val wifiOnly = need.regions.isNotEmpty() && prefs.dataMobile && store.metered()
        val outcome = withContext(Dispatchers.IO) {
            store.sync(
                (if (wifiOnly) need.copy(regions = emptyList()) else need).cells(),
                prefs.dataMobile,
                need.regions.flatMap { it.cells }.toSet(),
                { choice == w.choice },
            ) { pct -> state.update { it.copy(offlineProgress = pct) } }
        }
        if (choice != w.choice) {
            state.update { it.copy(offlineProgress = null) }
            // Le choix qui a interrompu ce téléchargement refait le point ; ce qui est arrivé se voit déjà.
            if (choice.active) show()
            return@withLock
        }
        val note = when (outcome) {
            OfflineMap.Outcome.UpToDate, OfflineMap.Outcome.Installed ->
                if (wifiOnly) tr("Les régions entières se téléchargent au prochain Wi-Fi.", "Whole regions download on next Wi-Fi.") else null
            OfflineMap.Outcome.WaitingWifi -> tr("La suite se télécharge au prochain Wi-Fi.", "The rest downloads on next Wi-Fi.")
            is OfflineMap.Outcome.Failed -> tr("Échec : ${outcome.reason}. Nouvel essai à la prochaine ouverture.", "Failed: ${outcome.reason}. It will try again next time you open the app.")
        }
        state.update { it.copy(offlineProgress = null, offlineNote = note) }
        // Un échec peut avoir gardé une partie des morceaux.
        val news = outcome != OfflineMap.Outcome.UpToDate && outcome != OfflineMap.Outcome.WaitingWifi
        if (news || state.value.mapCover.keys != w.choice.regions) show()
    }

    private suspend fun show() {
        val whole = state.value.mapRegions.filter { it.id in choice.regions }
        val (view, summary, cover) = withContext(Dispatchers.IO) { Triple(store.view(), store.summary(), store.cover(whole)) }
        state.update { it.copy(mapCover = cover, offlineView = view, offlineVersion = summary?.first, offlineBytes = summary?.second ?: 0) }
    }

    private fun watchNetwork() {
        val cm = app.getSystemService(ConnectivityManager::class.java) ?: return
        cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            /** Réseau qui répond, et sans compteur. */
            private var last: Pair<Boolean, Boolean>? = null

            override fun onCapabilitiesChanged(network: Network, c: NetworkCapabilities) {
                val back = last?.first != true
                val now = c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) to c.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
                if (now == last) return
                last = now
                state.update { it.copy(online = now.first) }
                // Réseau retrouvé, trajet ouvert : les marches restées en ligne droite sont redemandées.
                if (back && now.first) scope.launch { if (state.value.screen == Screen.DETAIL) follow.loadStreetPaths() }
                check()
            }

            override fun onLost(network: Network) {
                last = null
                state.update { it.copy(online = false) }
            }
        }.also { callback = it })
    }

    fun stop() {
        callback?.let { app.getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(it) }
        callback = null
    }
}
