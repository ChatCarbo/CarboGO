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
        1 -> tr("calme", "quiet")
        2 -> tr("normale", "normal")
        3 -> tr("chargée", "busy")
        4 -> tr("très chargée", "very busy")
        else -> null
    }

    /** « en tête de rame » ; null sans conseil. */
    fun placement(leg: LegInfo): String? = when (leg.placement.toInt()) {
        1 -> tr("en tête de rame", "at the front of the train")
        2 -> tr("au milieu de la rame", "in the middle of the train")
        3 -> tr("en queue de rame", "at the rear of the train")
        else -> null
    }

    /** Affluence la plus forte d'un trajet (0 si inconnue). */
    fun peak(legs: List<LegInfo>): Int = legs.maxOfOrNull { it.crowdPeak.toInt() } ?: 0
}
