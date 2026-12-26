package io.github.chatcarbo.carbogo

/**
 * Quand redemander le temps réel d'un départ : souvent à son approche, presque jamais quand il est
 * loin. Chaque demande compte dans la limite du relais (100 000 par jour) et sur le forfait mobile.
 */
object LivePace {
    /** Départ proche : toutes les 30 s. */
    private const val SOON_S = 10 * 60L
    /** Avant d'arriver à la correspondance, ou dans l'heure qui précède le premier départ : toutes les 2 min. */
    private const val ARRIVING_S = 10 * 60L
    private const val FIRST_RIDE_S = 60 * 60L
    /** Un départ vient de passer : il peut être en retard sans qu'on le sache. */
    private const val JUST_LEFT_S = 2 * 60L
    private const val GONE_S = 10 * 60L
    /** Les minuteries tombent un peu avant ou après l'heure. */
    private const val MARGIN_S = 5L

    /**
     * Faut-il redemander ? [askedS] : dernière demande, [departS] : départ, retard connu compris,
     * [before] : du départ à l'arrivée du transport pris juste avant, null pour le premier du trajet.
     * Heures en secondes depuis 1970.
     */
    fun due(nowS: Long, askedS: Long?, departS: Long, before: LongRange? = null): Boolean {
        askedS ?: return true
        val since = nowS - askedS + MARGIN_S
        val left = departS - nowS
        return when {
            left < -GONE_S -> false
            left < -JUST_LEFT_S -> since >= 120
            left <= SOON_S -> since >= 30
            before == null -> since >= if (left <= FIRST_RIDE_S) 120 else 600
            nowS >= before.last - ARRIVING_S -> since >= 120
            // À bord du transport précédent : une seule fois, à la moitié du parcours.
            else -> ((before.first + before.last) / 2).let { half -> nowS >= half && askedS < half }
        }
    }
}
