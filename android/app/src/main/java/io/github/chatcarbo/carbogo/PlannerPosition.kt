package io.github.chatcarbo.carbogo

import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import androidx.core.content.ContextCompat
import io.github.chatcarbo.carbogo.PlannerViewModel.Companion.HERE_LABEL
import io.github.chatcarbo.carbogo.core.CarboException
import io.github.chatcarbo.carbogo.core.DepartureInfo
import io.github.chatcarbo.carbogo.core.NearbyStation
import io.github.chatcarbo.carbogo.ui.LOCATION_PERMISSIONS
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Pourquoi la position manque, à dire sur l'accueil. */
enum class LocationIssue {
    /** Localisation coupée dans les réglages d'Android. */
    OFF,

    /** Pas de localisation par le réseau : le GPS seul met jusqu'à quelques minutes. */
    GPS_ONLY,

    NOT_FOUND,
}

/** Recherche d'une position : assez pour un premier calage du GPS sans aide du réseau. */
private const val SEARCH_MS = 3 * 60_000L

/** Après une première réponse, le temps d'en avoir une plus précise. */
private const val REFINE_MS = 20_000L

/** Assez précis pour ne plus chercher. */
private const val GOOD_M = 20f

/** Une position reste meilleure qu'une plus vague arrivée dans ce délai et qui ne la contredit pas. */
private const val PRECISE_MS = 2 * 60_000L

/** « Autour de toi » : arrêts à moins de cette distance, tous regardés (200 est le plafond du cœur). */
private const val NEARBY_M = 800.0
private const val NEARBY_STATIONS = 200u

/** Lignes gardées pour « Autour de toi », les plus proches. */
private const val NEARBY_MAX = 12

/** Parmi elles, places données à la gare la plus proche quand des bus ont tout pris. */
private const val NEARBY_RAIL = 4

/**
 * Prochains départs des [stations], données de la plus proche à la plus lointaine : une ligne et une direction une seule
 * fois, à l'arrêt le plus proche. Un arrêt sans départ ne prend la place de personne : à Épernon, six arrêts de car
 * vides pendant les vacances cachaient la gare (retour du 28/12). La liste pleine sans aucune ligne [rail], la gare ou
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
        NearbyDeparture(n.station, n.distanceM, d.line, d.direction, d.depart.toInt(), same.getOrNull(1)?.depart?.toInt())
    }
    val near = stations.asSequence().flatMap(::rows).filter { seen.add(it.line to it.direction) }.take(NEARBY_MAX).toList()
    val station = if (near.size < NEARBY_MAX || near.any { rail(it.line) }) emptyList() else {
        stations.asSequence().filter { n -> n.station.lines.any(rail) }
            .map { n -> rows(n).filter { rail(it.line) }.take(NEARBY_RAIL) }
            .firstOrNull { it.isNotEmpty() }.orEmpty()
    }
    return (near.take(NEARBY_MAX - station.size) + station).sortedBy { it.depart }
}

/**
 * Écoute des positions. Avant Android 11, les autres méthodes n'ont pas de corps par défaut :
 * une simple lambda planterait quand Android les appelle (GPS coupé ou perdu).
 */
internal class FixListener(private val onFix: (Location) -> Unit) : LocationListener {
    override fun onLocationChanged(location: Location) = onFix(location)

    override fun onProviderEnabled(provider: String) = Unit

    override fun onProviderDisabled(provider: String) = Unit

    @Deprecated("Appelée par Android 9 et moins")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
}

/** Position du téléphone et départs autour. */
internal class PositionPart(ctx: PlannerContext) : PlannerPart(ctx) {
    fun onLocationPermission(granted: Boolean) {
        state.update { it.copy(hasLocationPermission = granted, recenter = it.recenter + 1, error = if (granted) null else it.error) }
        if (granted) refreshLocation()
    }

    /** Localisation autorisée ? Relit la réponse d'Android : elle a pu être donnée dans les réglages du téléphone. */
    fun locationAllowed(): Boolean {
        if (state.value.hasLocationPermission) return true
        val granted = LOCATION_PERMISSIONS.any {
            ContextCompat.checkSelfPermission(app, it) == PackageManager.PERMISSION_GRANTED
        }
        if (granted) onLocationPermission(true)
        return granted
    }

    /** Recherche en cours, et ce qui l'arrêtera. */
    private var listener: LocationListener? = null
    private var timeout: Job? = null

    /** Dernière position reçue ici, avec son heure et sa précision. */
    private var lastFix: Location? = null

    /** Nouvelle recherche de trajet : la position est relue, sauf si elle l'est déjà ou si le guidage la suit. */
    fun renew() {
        if (listener == null && !state.value.following) refreshLocation()
    }

    @SuppressLint("MissingPermission")
    fun refreshLocation() {
        if (!state.value.hasLocationPermission) return
        val lm = app.getSystemService(LocationManager::class.java) ?: return
        stopSearch()
        val enabled = lm.allProviders.filter { runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) }
        // 1. Tout de suite : la dernière position connue (tous fournisseurs, y compris passif).
        enabled.mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
            .maxByOrNull { it.time }
            ?.let { if (state.value.location == null || System.currentTimeMillis() - it.time < 10 * 60_000) onLocation(it) }
        // 2. Puis une position fraîche : on interroge en parallèle réseau et GPS, la première réponse gagne,
        //    les suivantes affinent si elles sont plus précises. Android abandonne une demande unique au
        //    bout de 30 s, trop court pour le GPS d'un téléphone sans localisation par le réseau
        //    (OnePlus One sans services Google, 24/12) : on écoute donc jusqu'à la réponse.
        val active = enabled.filter { it == LocationManager.NETWORK_PROVIDER || it == LocationManager.GPS_PROVIDER || it == "fused" }
        if (active.isEmpty()) {
            state.update { it.copy(locating = false, locationIssue = LocationIssue.OFF) }
            return
        }
        val gpsOnly = active == listOf(LocationManager.GPS_PROVIDER)
        state.update { it.copy(locating = true, locationIssue = if (gpsOnly) LocationIssue.GPS_ONLY else null) }
        var best: Location? = null
        val l = FixListener { loc ->
            // Le guidage a sa propre écoute, plus exigeante.
            if (state.value.following) return@FixListener stopSearch()
            if (best.let { it == null || loc.accuracy <= it.accuracy }) {
                // Encore quelques secondes pour affiner, puis le GPS se repose.
                if (best == null) stopAfter(REFINE_MS)
                best = loc
                state.update { it.copy(locating = false, locationIssue = null) }
                onLocation(loc)
            }
            if (loc.hasAccuracy() && loc.accuracy <= GOOD_M) stopSearch()
        }
        listener = l
        stopAfter(SEARCH_MS)
        active.forEach { runCatching { lm.requestLocationUpdates(it, 1_000L, 0f, l, Looper.getMainLooper()) } }
    }

    private fun stopAfter(ms: Long) {
        timeout?.cancel()
        timeout = scope.launch {
            delay(ms)
            stopSearch()
            state.update { it.copy(locationIssue = LocationIssue.NOT_FOUND.takeIf { _ -> it.location == null }) }
        }
    }

    private fun stopSearch() {
        timeout?.cancel()
        listener?.let { app.getSystemService(LocationManager::class.java)?.removeUpdates(it) }
        listener = null
        state.update { it.copy(locating = false) }
    }

    /** Rien en arrière-plan ; au retour (des réglages d'Android, par exemple), la recherche reprend si besoin. */
    fun setForeground(on: Boolean) {
        if (!on) stopSearch() else if (state.value.location == null) refreshLocation()
    }

    private fun onLocation(loc: Location) {
        // Le réseau répond avant le GPS, parfois à 1 km près : il ne déplace pas une position précise et récente.
        val known = state.value.location
        val vague = lastFix?.let { loc.time - it.time < PRECISE_MS && it.accuracy < loc.accuracy && it.distanceTo(loc) < loc.accuracy } == true
        if (!vague) lastFix = loc
        val p = if (vague && known != null) known else GeoPoint(loc.latitude, loc.longitude)
        state.update {
            // « Ma position » par défaut, sauf si le départ est en cours de saisie ou vient d'être effacé.
            val untouched = it.from == null && it.fromText.isEmpty() && it.editing != Field.FROM
            it.copy(
                location = p,
                from = if (untouched) Endpoint.Here else it.from,
                fromText = if (untouched) HERE_LABEL else it.fromText,
            )
        }
        if (state.value.from.let { it == null || it == Endpoint.Here }) departFrom(p)
        refreshNearby(p)
        regions.onPosition(p)
        if (!vague) search.onMoved(p, loc.accuracy)
    }

    fun refreshNearby(p: GeoPoint) {
        val c = core ?: return
        scope.launch {
            val rows = withContext(Dispatchers.Default) {
                val day = today()
                val now = nowMinutes()
                val lines = state.value.lines
                val rail = { l: UInt -> lines[l]?.let { it.mode !in VisitedLog.NOT_STATIONS } == true }
                nearbyRows(c.nearby(p.lat, p.lon, NEARBY_M, NEARBY_STATIONS), rail) { station ->
                    try {
                        c.departures(station, day, now.toUInt(), 90u, 2u)
                    } catch (e: CarboException) {
                        emptyList()
                    }
                }
            }
            val ended = withContext(Dispatchers.Default) { endedNear(c, listOf(p), state.value.ended, state.value.lines) }
            state.update { it.copy(nearby = rows, endedNearby = ended) }
        }
    }
}
