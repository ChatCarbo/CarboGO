package io.github.chatcarbo.carbogo

import io.github.chatcarbo.carbogo.core.LegType
import io.github.chatcarbo.carbogo.core.PlanInfo

/**
 * Fin du guidage. Un trajet qui finit à pied ou à vélo s'arrête à 10 m de l'arrivée (choix de
 * ChatCarbo du 25/12 : à 150 m, le guidage finissait bien trop tôt). En ville le GPS se trompe
 * souvent de plus de 10 m : rester assez longtemps tout près de l'arrivée la valide aussi.
 * Un trajet qui finit en véhicule garde 150 m : le tracé vise le centre de la gare, pas le quai.
 */
class ArrivalWatch {
    private var nearSince: Long? = null
    private var aroundSince: Long? = null
    private var nearM = NEAR_M

    fun reset() {
        nearSince = null
        aroundSince = null
    }

    /**
     * Nouvelle position, précise à `accuracyM` près. `lastLeg` : le guidage en est à la dernière étape ;
     * avant, attendre un train près de l'arrivée ne compte pas.
     */
    fun onFix(plan: PlanInfo, p: GeoPoint, accuracyM: Double, lastLeg: Boolean, now: Long): Boolean {
        val d = distanceToEnd(plan, p) ?: return false
        if (d < radiusM(plan) && (!endsOnFoot(plan) || accuracyM <= PRECISE_M)) return true
        if (!lastLeg || !endsOnFoot(plan)) {
            reset()
            return false
        }
        // Une gare est grande : son centre est souvent à plus de 30 m de l'entrée.
        nearM = if (plan.legs.last().toStation != null) Guidance.AT_STATION_M else NEAR_M
        nearSince = if (d < nearM) nearSince ?: now else null
        aroundSince = if (d < AROUND_M) aroundSince ?: now else null
        return stayed(now)
    }

    /** Resté assez longtemps près de l'arrivée. À relire sans nouvelle position : à l'arrêt, ou à l'intérieur, le GPS n'en envoie plus. */
    fun stayed(now: Long): Boolean =
        nearSince?.let { now - it >= NEAR_MS } == true || aroundSince?.let { now - it >= AROUND_MS } == true

    companion object {
        /** Rayon d'arrivée (m) à pied ou à vélo. */
        const val FOOT_M = 10.0

        /** Rayon d'arrivée (m) d'un trajet qui finit en véhicule. */
        const val RIDE_M = 150.0

        /** Au-delà, une position à moins de 10 m peut en être bien plus loin : elle ne suffit pas. */
        const val PRECISE_M = 30.0

        /** Arrêt de secours : 2 min à moins de 30 m, plus long qu'un feu rouge. */
        const val NEAR_M = 30.0
        const val NEAR_MS = 2 * 60_000L

        /** Dernier recours, pour que le guidage ne dure pas sans fin : 10 min à moins de 150 m. */
        const val AROUND_M = 150.0
        const val AROUND_MS = 10 * 60_000L

        fun endsOnFoot(plan: PlanInfo): Boolean =
            plan.legs.lastOrNull()?.kind.let { it == LegType.WALK || it == LegType.BIKE }

        fun radiusM(plan: PlanInfo): Double = if (endsOnFoot(plan)) FOOT_M else RIDE_M

        /** Distance (m) à la fin du tracé. */
        fun distanceToEnd(plan: PlanInfo, p: GeoPoint): Double? =
            plan.legs.lastOrNull { it.path.isNotEmpty() }?.path?.last()?.let { distanceM(p, GeoPoint(it.lat, it.lon)) }
    }
}
