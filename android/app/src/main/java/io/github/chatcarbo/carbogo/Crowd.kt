package io.github.chatcarbo.carbogo

import io.github.chatcarbo.carbogo.core.LegInfo

/**
 * Affluence estimée et placement dans la rame, calculés par le moteur
 * (carbogo-core, crowd.rs) :
 *
 * - l'affluence vient des validations publiées par Île-de-France Mobilités
 *   (entrées en gare, moyennées par type de jour et par heure) : c'est une
 *   estimation de la foule en gare, pas l'occupation réelle du train ;
 * - le placement compare, dans le sens de marche, le quai de descente et celui
 *   de la correspondance suivante. Les sorties des gares ne sont pas une donnée
 *   ouverte : pas de conseil pour la dernière descente.
 */
object Crowd {
    fun label(level: Int): String? = when (level) {
        1 -> "calme"
        2 -> "normale"
        3 -> "chargée"
        4 -> "très chargée"
        else -> null
    }

    /** « en tête de rame » ; null sans conseil. */
    fun placement(leg: LegInfo): String? = when (leg.placement.toInt()) {
        1 -> "en tête de rame"
        2 -> "au milieu de la rame"
        3 -> "en queue de rame"
        else -> null
    }

    /** Affluence la plus forte d'un trajet (0 si inconnue). */
    fun peak(legs: List<LegInfo>): Int = legs.maxOfOrNull { it.crowdPeak.toInt() } ?: 0
}
