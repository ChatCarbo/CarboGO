package io.github.chatcarbo.carbogo

import io.github.chatcarbo.carbogo.core.LegInfo
import org.json.JSONObject
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.roundToLong

/** Un arrêt d'une course suivie en direct : heure estimée (s depuis 1970) ou retard (s). */
data class TripStop(val stop: String, val timeS: Long?, val delayS: Long?, val skipped: Boolean)

/** Une course telle que le réseau la donne, pour un jour de service (« 20261224 », parfois absent). */
data class TripRun(val day: String?, val cancelled: Boolean, val stops: List<TripStop>)

/** Résultat pour une course : [none] = ce réseau n'a pas de temps réel ; [error] = son flux est en panne. */
data class TripLive(val runs: List<TripRun> = emptyList(), val none: Boolean = false, val error: String? = null)

/**
 * Temps réel hors Île-de-France (V2.1). Contrairement à PRIM, les réseaux publient l'état de
 * chaque course avec l'identifiant de leurs horaires : le relais (relay/src/trips.js) renvoie
 * donc les courses demandées, et le rapprochement est exact.
 */
object RegionalLive {
    /** Au-delà, l'heure annoncée est celle d'un autre jour de service. */
    private const val SAME_RUN_S = 6 * 3600L
    private const val DAY_S = 86_400L

    /** Les lignes d'Île-de-France passent par PRIM ; toutes les autres par les courses. */
    fun isRegional(lineId: String): Boolean = !lineId.startsWith("IDFM:")

    /** Réponse du relais à `/trips`. */
    fun parse(json: JSONObject, ids: Collection<String>): Map<String, TripLive> {
        val trips = json.optJSONObject("trips")
        return ids.associateWith { id ->
            val o = trips?.optJSONObject(id) ?: return@associateWith TripLive(error = Outage.UNREADABLE)
            when {
                o.optBoolean("none") -> TripLive(none = true)
                o.has("error") -> TripLive(error = o.optString("error"))
                else -> TripLive(runs(o))
            }
        }
    }

    private fun runs(o: JSONObject): List<TripRun> {
        val runs = o.optJSONArray("runs") ?: return emptyList()
        return (0 until runs.length()).mapNotNull { i ->
            val r = runs.optJSONObject(i) ?: return@mapNotNull null
            val u = r.optJSONArray("u")
            val stops = (0 until (u?.length() ?: 0)).mapNotNull { k ->
                val s = u?.optJSONArray(k) ?: return@mapNotNull null
                TripStop(
                    stop = s.optString(0),
                    timeS = if (s.isNull(1)) null else s.optLong(1),
                    delayS = if (s.isNull(2)) null else s.optLong(2),
                    skipped = s.optInt(3) == 1,
                )
            }
            TripRun(r.optString("d").ifEmpty { null }, r.optInt("x") == 1, stops)
        }
    }

    /**
     * Passage en direct au départ de l'étape, ou null si la course n'est pas suivie à cet arrêt.
     * [stops] : identifiants d'arrêt de la gare de départ ; [plannedS] : départ prévu.
     */
    fun visit(leg: LegInfo, lineId: String, live: TripLive, stops: Set<String>, plannedS: Long): Visit? {
        val day = leg.serviceDay?.let { LocalDate.ofEpochDay(it.toLong()).format(DateTimeFormatter.BASIC_ISO_DATE) }
        fun seen(expectedS: Long, aimedS: Long, cancelled: Boolean) =
            Visit(lineId, "", aimedS, expectedS, if (cancelled) "cancelled" else null, null, journey = leg.tripId)
        val found = live.runs.filter { it.day == null || day == null || it.day == day }.flatMap { run ->
            // Sans jour ni heure, une suppression pourrait être celle du lendemain.
            if (run.cancelled) return@flatMap if (run.day != null) listOf(seen(plannedS, plannedS, true)) else emptyList()
            run.stops.filter { it.stop in stops }.mapNotNull { s ->
                // Trajet affiché après minuit : l'heure prévue est comptée depuis le mauvais jour.
                val shift = if (run.day != null && s.timeS != null) ((s.timeS - plannedS) / DAY_S.toDouble()).roundToLong() * DAY_S else 0L
                val aimed = plannedS + shift
                val expected = s.timeS ?: s.delayS?.let { aimed + it }
                when {
                    expected != null && abs(expected - aimed) > SAME_RUN_S -> null
                    s.skipped -> seen(aimed, aimed, true)
                    expected != null -> seen(expected, aimed, false)
                    else -> null
                }
            }
        }
        // Une boucle passe deux fois au même arrêt : le passage le plus proche de l'heure prévue.
        return found.minByOrNull { abs(it.expectedS - it.aimedS!!) }
    }
}
