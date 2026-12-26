package io.github.chatcarbo.carbogo

import io.github.chatcarbo.carbogo.core.CancelledTrip
import io.github.chatcarbo.carbogo.core.LegInfo
import io.github.chatcarbo.carbogo.core.PlanInfo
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
 * chaque course avec l'identifiant de leurs horaires : le rapprochement est donc exact
 * (lecture : [RegionalFeeds]).
 */
object RegionalLive {
    /** Au-delà, l'heure annoncée est celle d'un autre jour de service. */
    private const val SAME_RUN_S = 6 * 3600L
    private const val DAY_S = 86_400L
    private const val NEAREST_S = DAY_S / 2

    /** Les lignes d'Île-de-France passent par PRIM ; toutes les autres par les courses. */
    fun isRegional(lineId: String): Boolean = !lineId.startsWith("IDFM:")

    /** Ce trajet prend-il une course de [cancelled] ? [nowMinutes] : minutes depuis minuit du jour du trajet. */
    fun usesCancelled(plan: PlanInfo, cancelled: Set<CancelledTrip>, nowMinutes: Int): Boolean = cancelled.isNotEmpty() && plan.legs.any { leg ->
        val id = leg.tripId ?: return@any false
        CancelledTrip(id, leg.serviceDay) in cancelled ||
            CancelledTrip(id, null) in cancelled && abs(leg.depart.toInt() - nowMinutes) < NEAREST_S / 60
    }

    /**
     * Passage en direct au départ de l'étape, ou null si la course n'est pas suivie à cet arrêt.
     * [stops] : identifiants d'arrêt de la gare de départ ; [plannedS] : départ prévu ; [nowS] : maintenant.
     */
    fun visit(
        leg: LegInfo, lineId: String, live: TripLive, stops: Set<String>, plannedS: Long, nowS: Long = System.currentTimeMillis() / 1000,
    ): Visit? {
        val day = leg.serviceDay?.let { LocalDate.ofEpochDay(it.toLong()).format(DateTimeFormatter.BASIC_ISO_DATE) }
        fun seen(expectedS: Long, aimedS: Long, cancelled: Boolean) =
            Visit(lineId, "", aimedS, expectedS, if (cancelled) "cancelled" else null, null, journey = leg.tripId)
        val found = live.runs.filter { it.day == null || day == null || it.day == day }.flatMap { run ->
            // Sans jour (Toulouse, Rennes), la suppression vise le passage le plus proche, pas celui du lendemain.
            if (run.cancelled) return@flatMap if (run.day != null || abs(plannedS - nowS) < NEAREST_S) listOf(seen(plannedS, plannedS, true)) else emptyList()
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
