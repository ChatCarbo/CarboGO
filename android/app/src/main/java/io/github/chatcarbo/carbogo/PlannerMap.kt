package io.github.chatcarbo.carbogo

import android.app.Application
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import io.github.chatcarbo.carbogo.core.LegType
import io.github.chatcarbo.carbogo.core.PlanInfo
import io.github.chatcarbo.carbogo.core.StationInfo
import kotlinx.coroutines.CoroutineScope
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

/** Carte hors ligne : suit la position, le trajet ouvert et les favoris, et garde la carte autour. */
internal class MapPart(
    private val app: Application,
    private val scope: CoroutineScope,
    private val prefs: Prefs,
    private val state: MutableStateFlow<PlannerState>,
    private val station: (UInt?) -> StationInfo?,
) {
    private val store = OfflineMap(app)
    private val lock = Mutex()

    /** Changé pour refaire le point sans que rien n'ait bougé : retour au premier plan, autre réseau. */
    private val tick = MutableStateFlow(0)
    private var callback: ConnectivityManager.NetworkCallback? = null

    @OptIn(FlowPreview::class)
    suspend fun start() {
        state.update { it.copy(offlineOn = prefs.offlineMap, offlineAsk = !prefs.offlineMapChosen) }
        if (prefs.offlineMap) show()
        // Refusée : rien ne reste. Pas encore choisie : on ne touche à rien.
        if (!prefs.offlineMap && prefs.offlineMapChosen) withContext(Dispatchers.IO) { store.remove() }
        watchNetwork()
        combine(state, tick) { s, n -> watched(s) to n }
            .distinctUntilChanged()
            // Le temps qu'une position se précise ou qu'on ait fini de comparer les trajets.
            .debounce(2_000)
            .conflate()
            .collect { (w, _) -> if (w.ready && w.on) sync(need(w)) }
    }

    /** Refait le point (retour au premier plan, Wi-Fi retrouvé). */
    fun check() = tick.update { it + 1 }

    /** Fenêtre fermée sans choisir : rien n'est téléchargé, la question reviendra au prochain lancement. */
    fun postponeChoice() = state.update { it.copy(offlineAsk = false) }

    fun setOfflineMap(on: Boolean) {
        prefs.offlineMap = on
        state.update { it.copy(offlineOn = on, offlineAsk = false, offlineNote = null) }
        // Un téléchargement en cours voit le réglage changer et s'arrête ; la suppression attend sa fin.
        if (!on) scope.launch {
            lock.withLock {
                if (prefs.offlineMap) return@withLock
                withContext(Dispatchers.IO) { store.remove() }
                state.update { it.copy(offlineView = null, offlineVersion = null, offlineBytes = 0, offlineNote = if (it.offlineView == null) null else "Carte supprimée du téléphone") }
            }
        }
    }

    /** Ce qui, dans l'état, change la carte à garder. */
    private data class Watched(
        val on: Boolean,
        val ready: Boolean,
        /** Carré de la position (6 km) : bouger dedans ne change rien. */
        val square: List<MapCell>,
        val here: GeoPoint?,
        val plan: PlanInfo?,
        val places: List<FavPlace>,
        val trips: List<FavTrip>,
    ) {
        // La position exacte sert au calcul, pas à la comparaison.
        override fun equals(other: Any?) = other is Watched && on == other.on && ready == other.ready && square == other.square &&
            plan == other.plan && places == other.places && trips == other.trips

        override fun hashCode() = square.hashCode() * 31 + places.hashCode()
    }

    private fun watched(s: PlannerState) = Watched(
        on = s.offlineOn,
        ready = !s.loading,
        square = s.location?.let { MapNeed(here = it).cells() }.orEmpty(),
        here = s.location,
        plan = s.guidedPlan.takeIf { s.screen == Screen.DETAIL || s.following },
        places = s.places,
        trips = s.trips,
    )

    private fun need(w: Watched): MapNeed {
        val at = { idx: UInt? -> station(idx)?.let { GeoPoint(it.lat, it.lon) } }
        return MapNeed(
            here = w.here,
            legs = w.plan?.legs.orEmpty().map { l -> l.path.map { GeoPoint(it.lat, it.lon) } to (l.kind != LegType.RIDE) },
            places = w.places.mapNotNull { at(it.station) },
            // « Ma position » vers un lieu : seule l'arrivée est fixe.
            trips = w.trips.mapNotNull { t -> at(t.to)?.let { to -> (at(t.from) ?: to) to to } },
        )
    }

    private suspend fun sync(need: MapNeed) = lock.withLock {
        // Sans réseau, rien à dire ni à faire : le retour du réseau relance le point.
        if (!prefs.offlineMap || !state.value.online) return@withLock
        val outcome = withContext(Dispatchers.IO) {
            store.sync(need.cells(), prefs.dataMobile, { prefs.offlineMap }) { pct -> state.update { it.copy(offlineProgress = pct) } }
        }
        if (!prefs.offlineMap) {
            state.update { it.copy(offlineProgress = null) }
            return@withLock
        }
        val note = when (outcome) {
            OfflineMap.Outcome.UpToDate, OfflineMap.Outcome.Installed -> null
            OfflineMap.Outcome.WaitingWifi -> "La suite se télécharge au prochain Wi-Fi."
            is OfflineMap.Outcome.Failed -> "Échec : ${outcome.reason}. Nouvel essai à la prochaine ouverture."
        }
        state.update { it.copy(offlineProgress = null, offlineNote = note) }
        // Un échec peut avoir gardé une partie des morceaux.
        if (outcome != OfflineMap.Outcome.UpToDate && outcome != OfflineMap.Outcome.WaitingWifi) show()
    }

    private suspend fun show() {
        val (view, summary) = withContext(Dispatchers.IO) { store.view() to store.summary() }
        state.update { it.copy(offlineView = view, offlineVersion = summary?.first, offlineBytes = summary?.second ?: 0) }
    }

    private fun watchNetwork() {
        val cm = app.getSystemService(ConnectivityManager::class.java) ?: return
        cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            /** Réseau qui répond, et sans compteur. */
            private var last: Pair<Boolean, Boolean>? = null

            override fun onCapabilitiesChanged(network: Network, c: NetworkCapabilities) {
                val now = c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) to c.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
                if (now == last) return
                last = now
                state.update { it.copy(online = now.first) }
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
