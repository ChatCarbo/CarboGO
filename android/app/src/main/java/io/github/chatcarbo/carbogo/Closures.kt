package io.github.chatcarbo.carbogo

import io.github.chatcarbo.carbogo.core.LegType
import io.github.chatcarbo.carbogo.core.PlanInfo
import java.time.ZonedDateTime

/**
 * Gares fermées d'après l'info trafic PRIM (TRJ-03, 19/12 : Gabriel Péri
 * fermée, l'app proposait d'y monter au lieu de marcher jusqu'aux Agnettes).
 *
 * Une fermeture, c'est une perturbation en cours qui vise des zones d'arrêt
 * (pas toute la ligne) et dont le texte dit que la gare est fermée ou non
 * desservie. Une interruption entre deux gares, une sortie ou un ascenseur
 * fermé ne comptent pas : ces trajets restent classés comme avant.
 */
object Closures {
    private val EQUIPMENT = Regex("ascenseur|escalator|escalier|sortie|guichet|toilettes|parking|couloir", RegexOption.IGNORE_CASE)
    private val STATION_CLOSED = listOf(
        Regex("fermeture (temporaire |totale |complète )?(de la |des |du |de l'|d')?(station|gare|arrêt|pôle)", RegexOption.IGNORE_CASE),
        Regex("(station|gare|arrêt)s?\\b[^.\\n]{0,60}\\b(fermée?s?|non desservie?s?|pas desservie?s?|plus desservie?s?)(?!\\p{L})", RegexOption.IGNORE_CASE),
        Regex("\\bne (sera|seront|est|sont) (pas|plus) desservie?s?", RegexOption.IGNORE_CASE),
        Regex("\\bn'(est|était) (pas|plus) desservie?s?", RegexOption.IGNORE_CASE),
    )

    /** Le texte de la perturbation annonce une gare fermée ou non desservie. */
    fun isClosure(d: Disruption): Boolean {
        val text = d.title + "\n" + d.message
        val explicit = STATION_CLOSED[0].containsMatchIn(text) || STATION_CLOSED.drop(2).any { it.containsMatchIn(text) }
        if (explicit) return true
        // « La station X est fermée » : pas si c'est un équipement de la station qui l'est.
        return STATION_CLOSED[1].containsMatchIn(text) && !EQUIPMENT.containsMatchIn(text)
    }

    /** Zones d'arrêt (numéros IDFM) fermées en ce moment, toutes lignes confondues. */
    fun closedAreas(t: Traffic, now: ZonedDateTime = ZonedDateTime.now(PARIS)): Set<String> =
        t.lines.keys.flatMap { line ->
            t.active(line, now, includeInfo = true)
                .filter { (d, impact) -> !impact.whole && impact.stops.isNotEmpty() && isClosure(d) }
                .flatMap { it.second.stops }
        }.toSet()

    /** Gravité à afficher pour une ligne : une gare fermée n'interrompt pas toute la ligne. */
    fun lineSeverity(t: Traffic, lineId: String, now: ZonedDateTime = ZonedDateTime.now(PARIS)): Severity? =
        t.active(lineId, now).maxOfOrNull { (d, impact) ->
            if (!impact.whole && impact.stops.isNotEmpty() && isClosure(d) && d.severity == Severity.BLOCKING) Severity.DISTURBED else d.severity
        }

    /** Le trajet monte ou descend à une gare fermée. */
    fun usesClosed(plan: PlanInfo, closed: Set<UInt>): Boolean =
        closed.isNotEmpty() && plan.legs.any { it.kind == LegType.RIDE && (it.fromStation in closed || it.toStation in closed) }
}
