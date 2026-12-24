package io.github.chatcarbo.carbogo

import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Looper
import androidx.core.content.ContextCompat
import io.github.chatcarbo.carbogo.PlannerViewModel.Companion.HERE_LABEL
import io.github.chatcarbo.carbogo.core.CarboException
import io.github.chatcarbo.carbogo.ui.LOCATION_PERMISSIONS
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Position du téléphone et départs autour. */
internal class PositionPart(ctx: PlannerContext) : PlannerPart(ctx) {
    fun onLocationPermission(granted: Boolean) {
        state.update { it.copy(hasLocationPermission = granted, recenter = it.recenter + 1) }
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

    @SuppressLint("MissingPermission")
    fun refreshLocation() {
        if (!state.value.hasLocationPermission) return
        val lm = app.getSystemService(LocationManager::class.java) ?: return
        val enabled = lm.allProviders.filter { runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) }
        // 1. Tout de suite : la dernière position connue (tous fournisseurs, y compris passif).
        enabled.mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
            .maxByOrNull { it.time }
            ?.let { if (state.value.location == null || System.currentTimeMillis() - it.time < 10 * 60_000) onLocation(it) }
        // 2. Puis une position fraîche : on interroge en parallèle réseau et GPS, la première réponse gagne,
        //    les suivantes affinent si elles sont plus précises.
        val active = enabled.filter { it == LocationManager.NETWORK_PROVIDER || it == LocationManager.GPS_PROVIDER || it == "fused" }
        if (active.isEmpty()) return
        state.update { it.copy(locating = true) }
        var best: Location? = null
        val accept = { loc: Location? ->
            state.update { it.copy(locating = false) }
            if (loc != null && (best == null || loc.accuracy <= best!!.accuracy)) {
                best = loc
                onLocation(loc)
            }
        }
        val executor = ContextCompat.getMainExecutor(app)
        for (provider in active) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                runCatching { lm.getCurrentLocation(provider, null, executor) { accept(it) } }
            } else {
                @Suppress("DEPRECATION")
                runCatching { lm.requestSingleUpdate(provider, LocationListener { accept(it) }, Looper.getMainLooper()) }
            }
        }
    }

    private fun onLocation(loc: Location) {
        val p = GeoPoint(loc.latitude, loc.longitude)
        state.update {
            // « Ma position » par défaut, sauf si le départ est en cours de saisie ou vient d'être effacé.
            val untouched = it.from == null && it.fromText.isEmpty() && it.editing != Field.FROM
            it.copy(
                location = p,
                from = if (untouched) Endpoint.Here else it.from,
                fromText = if (untouched) HERE_LABEL else it.fromText,
            )
        }
        refreshNearby(p)
        regions.onPosition(p)
    }

    fun refreshNearby(p: GeoPoint) {
        val c = core ?: return
        scope.launch {
            val rows = withContext(Dispatchers.Default) {
                val day = today()
                val now = nowMinutes()
                val seen = HashSet<Pair<UInt, UInt>>()
                c.nearby(p.lat, p.lon, 800.0, 6u).flatMap { n ->
                    val deps = try {
                        c.departures(n.station.idx, day, now.toUInt(), 90u, 1u)
                    } catch (e: CarboException) {
                        emptyList()
                    }
                    deps.map { d -> NearbyDeparture(n.station, n.distanceM, d.line, d.direction, d.depart.toInt()) }
                }
                    .sortedBy { it.distanceM }
                    .filter { seen.add(it.line to it.direction) }
                    .take(12)
                    .sortedBy { it.depart }
            }
            state.update { it.copy(nearby = rows) }
        }
    }
}
