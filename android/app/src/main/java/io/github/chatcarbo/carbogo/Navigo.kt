package io.github.chatcarbo.carbogo

import io.github.chatcarbo.carbogo.core.LineInfo
import io.github.chatcarbo.carbogo.core.PlanInfo
import io.github.chatcarbo.carbogo.core.StationInfo

/**
 * Forfait Navigo : sans reprendre la grille tarifaire d'IDFM, un trajet est
 * couvert si toutes les gares où il passe en véhicule (montée, gares
 * desservies, descente) sont dans le forfait (champ `navigo` du paquet).
 * Seuls les trains en sortent : les bus d'Île-de-France Mobilités l'acceptent partout,
 * même devant une gare hors forfait (Dreux, Vernon).
 */
object Navigo {
    /** Le trajet prend-il au moins un transport (sinon, pas de badge) ? */
    fun usesTransit(plan: PlanInfo): Boolean = plan.legs.any { it.line != null }

    /** Première gare hors forfait dans l'ordre du trajet, ou null si le trajet est couvert. */
    fun exitStation(plan: PlanInfo, lines: Map<UInt, LineInfo>, station: (UInt?) -> StationInfo?): StationInfo? {
        for (leg in plan.legs) {
            val line = leg.line?.let(lines::get) ?: continue
            // RER, Transilien, TER, et le bus qui remplace l'un d'eux.
            if (line.mode != 1u && line.mode != 2u && line.mode != 6u && !line.replacement) continue
            val stops = leg.stations.ifEmpty { listOfNotNull(leg.fromStation, leg.toStation) }
            for (idx in stops) {
                val st = station(idx) ?: continue
                if (!st.navigo) return st
            }
        }
        return null
    }
}
