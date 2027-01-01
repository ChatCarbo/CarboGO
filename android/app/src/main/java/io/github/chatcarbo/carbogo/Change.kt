package io.github.chatcarbo.carbogo

import io.github.chatcarbo.carbogo.core.LegInfo
import io.github.chatcarbo.carbogo.core.LegType
import io.github.chatcarbo.carbogo.ui.formatTime

/** Changement qui peut faire attendre longtemps s'il est raté, avant l'étape [leg]. */
data class TightChange(
    val leg: Int,
    /** Minutes entre la descente et le départ suivant, retards annoncés compris ; négatif s'il est déjà parti. */
    val minutes: Int,
    val risk: Risk,
    /** Ce qu'il reste ensuite : « Suivant à 9:12 » ; vide si on ne le sait pas. */
    val then: String,
) {
    enum class Risk(private val fr: String, private val en: String) {
        /** Faisable, sans marge. */
        TIGHT("Correspondance serrée", "Tight connection"),

        /** Un retard annoncé ne laisse plus le temps nécessaire. */
        RISKY("Correspondance risquée", "Risky connection"),

        /** D'après les retards annoncés, le suivant part avant qu'on arrive. */
        LOST("Correspondance sans doute ratée", "Connection probably missed");

        val title: String get() = tr(fr, en)
    }

    /** « 5 min pour changer. Suivant à 9:12 ». */
    val detail: String
        get() = listOfNotNull(tr("$minutes min pour changer", "$minutes min to change").takeIf { risk != Risk.LOST }, then.takeIf { it.isNotEmpty() }).joinToString(". ")
}

/**
 * Correspondances serrées. Prévenir à chaque changement juste ne servirait à rien : dans le métro,
 * ils le sont presque tous, et le suivant passe 3 min après. On ne prévient donc que si la marge
 * est petite et si rater le véhicule coûte cher (le moteur donne les deux, voir `change.rs`).
 */
object Changes {
    /** Marge, en plus du temps nécessaire, jusqu'à laquelle un changement est serré. */
    const val SPARE_MIN = 2

    /**
     * Retard à l'arrivée, si on le rate, à partir duquel on prévient. Avec ces seuils, sur des trajets
     * tirés au hasard le 31/12 : 8 % en Île-de-France, 15 % en train ; dès 15 min, 19 % en Île-de-France.
     */
    const val LOSS_MIN = 20

    /** Le même quand un retard annoncé menace le changement : le rater devient probable. */
    const val LOSS_LATE_MIN = 10

    /** [delay] : retard annoncé au départ d'une étape, en minutes, 0 s'il n'est pas connu. */
    fun of(legs: List<LegInfo>, delay: (LegInfo) -> Int = { 0 }): List<TightChange> {
        var before: LegInfo? = null
        return legs.mapIndexedNotNull { i, leg ->
            if (leg.kind != LegType.RIDE) return@mapIndexedNotNull null
            val prev = before
            before = leg
            val change = leg.change
            if (prev == null || change == null) null else tight(i, leg, change.needed.toInt(), prev.arrive.toInt() + delay(prev).coerceAtLeast(0), delay(leg))
        }
    }

    private fun tight(i: Int, leg: LegInfo, needed: Int, off: Int, late: Int): TightChange? {
        val minutes = leg.depart.toInt() + late - off
        if (minutes - needed > SPARE_MIN) return null
        val risk = when {
            minutes <= 0 -> TightChange.Risk.LOST
            minutes < needed -> TightChange.Risk.RISKY
            else -> TightChange.Risk.TIGHT
        }
        val loss = leg.change?.nextArrive?.let { it.toInt() - leg.arrive.toInt() - late }
        if (loss != null && loss < if (risk == TightChange.Risk.TIGHT) LOSS_MIN else LOSS_LATE_MIN) return null
        val next = leg.change?.nextDepart
        val then = when {
            next == null -> tr("Rien d'autre dans les 2 h", "Nothing else within 2 h")
            // Trop en retard pour celui-là aussi : on ne sait pas lequel sera le bon.
            next.toInt() < off + needed -> ""
            else -> tr("Suivant à ${formatTime(next)}", "Next at ${formatTime(next)}")
        }
        return TightChange(i, minutes, risk, then)
    }
}
