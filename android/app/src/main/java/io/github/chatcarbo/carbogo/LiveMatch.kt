package io.github.chatcarbo.carbogo

import java.text.Normalizer
import kotlin.math.abs

/**
 * Rapprochement d'un départ prévu (étape d'un trajet) et des passages temps réel
 * d'une zone d'arrêt (C39). Le paquet horaires ne garde pas les identifiants de
 * course GTFS et PRIM ne les donne pas sous la même forme : on ne peut pas
 * rapprocher une course exactement. On s'en tient donc à des règles prudentes,
 * et sans certitude, aucun passage n'est attribué (ni retard ni suppression) :
 * - si l'étape porte le `trip_id` GTFS de sa course (C16) et qu'un seul passage
 *   de la ligne porte exactement cette référence, c'est lui ; l'égalité des
 *   identifiants GTFS et SIRI n'est pas garantie par IDFM, d'où les règles
 *   suivantes sinon ;
 * - même ligne et heure prévue à 90 s près ;
 * - destination compatible avec le terminus de l'étape quand les deux sont connus
 *   (un train en sens inverse à la même heure n'est pas « le nôtre ») ;
 * - s'il reste plusieurs passages, le plus proche de l'heure prévue, seulement
 *   s'il est seul à cet écart.
 */
object LiveMatch {
    const val TOLERANCE_S = 90L

    /** Mots trop courants dans les noms de gares pour distinguer deux terminus. */
    private val COMMON = setOf(
        "gare", "paris", "saint", "sainte", "porte", "place", "pont", "les", "des", "aux", "sur", "sous",
        "rer", "ville", "centre", "station",
    )

    /** Mots significatifs d'un nom de gare : minuscules, sans accents, 3 lettres et plus. */
    fun words(name: String): Set<String> =
        Normalizer.normalize(name.lowercase(), Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .replace("œ", "oe").replace("æ", "ae")
            .split(Regex("[^a-z0-9]+"))
            .filter { it.length >= 3 && it !in COMMON }
            .toSet()

    /**
     * La destination annoncée est-elle compatible avec le terminus prévu ? Inconnue
     * d'un côté ou de l'autre : on ne peut pas conclure, donc compatible.
     */
    fun sameDirection(visitDestination: String, terminus: String?): Boolean {
        val a = words(visitDestination)
        val b = terminus?.let(::words).orEmpty()
        if (a.isEmpty() || b.isEmpty()) return true
        return a.any { it in b }
    }

    /** Passage correspondant au départ prévu à [plannedS] (secondes depuis 1970), ou null. */
    fun match(visits: List<Visit>, lineId: String, plannedS: Long, terminus: String?, tripId: String? = null): Visit? {
        if (tripId != null) {
            val exact = visits.filter { it.line == lineId && it.journey == tripId }.distinct()
            if (exact.size == 1) return exact[0]
        }
        val near = visits.filter { v ->
            v.line == lineId && v.aimedS != null && abs(v.aimedS - plannedS) <= TOLERANCE_S &&
                sameDirection(v.destination, terminus)
        }.distinct() // un même passage reçu deux fois reste un seul passage
        if (near.size <= 1) return near.firstOrNull()
        val best = near.minOf { abs(it.aimedS!! - plannedS) }
        return near.filter { abs(it.aimedS!! - plannedS) == best }.singleOrNull()
    }
}
