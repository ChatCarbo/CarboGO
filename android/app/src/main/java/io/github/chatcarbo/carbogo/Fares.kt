package io.github.chatcarbo.carbogo

import io.github.chatcarbo.carbogo.core.LegInfo
import io.github.chatcarbo.carbogo.core.LineInfo
import io.github.chatcarbo.carbogo.core.PlanInfo
import io.github.chatcarbo.carbogo.core.StationInfo

/** Un abonnement ou un billet du trajet, et les lignes qu'il concerne. */
data class Fare(val name: String, val lines: List<LineInfo>)

/**
 * Abonnements qui correspondent à un trajet : Navigo en Île-de-France, celui de la région dans
 * ses trains (« Rémi »), celui du réseau dans ses bus, trams et cars (« Naolib », « Cars Rémi »).
 * L'app les nomme sans promettre qu'ils couvrent le trajet : dans les trains, un abonnement
 * régional vaut le plus souvent pour un parcours choisi à l'achat. Seul Navigo est affirmé, car
 * sa règle est simple : toute l'Île-de-France, et rien au-delà de sa dernière gare.
 */
object Fares {
    const val NAVIGO = "Navigo"

    private const val IDF = "Île-de-France"

    /** Seule gare hors d'Île-de-France où Navigo est accepté (tarification francilienne). */
    private const val MALESHERBES = "Malesherbes"

    /** Abonnement des trains de chaque région, sous le nom que leur donnent les sites TER de la SNCF. */
    private val TRAINS = mapOf(
        IDF to NAVIGO,
        "Centre-Val de Loire" to "Rémi",
        "Normandie" to "Nomad",
        "Hauts-de-France" to "TER Hauts-de-France",
        "Grand Est" to "Fluo",
        "Bourgogne-Franche-Comté" to "Mobigo",
        "Auvergne-Rhône-Alpes" to "TER illico",
        "Provence-Alpes-Côte d'Azur" to "ZOU !",
        "Occitanie" to "liO",
        "Nouvelle-Aquitaine" to "TER Nouvelle-Aquitaine",
        "Pays de la Loire" to "Aléop",
        "Bretagne" to "BreizhGo",
    )

    /** Réseaux de cars qui portent le nom de l'abonnement des trains, mais ont le leur. */
    private val COACHES = setOf("Rémi", "Nomad", "Fluo", "Mobigo", "Aléop", "BreizhGo", "liO", "ZOU !")

    /** Abonnements et billets du trajet, dans l'ordre où ils servent ; vide à pied ou à vélo. */
    fun of(plan: PlanInfo, lines: Map<UInt, LineInfo>, station: (UInt?) -> StationInfo?): List<Fare> =
        plan.legs
            .mapNotNull { leg -> leg.line?.let(lines::get)?.let { name(leg, it, station) to it } }
            .groupBy({ it.first }, { it.second })
            .map { (name, used) -> Fare(name, used.distinctBy { it.idx }) }

    private fun name(leg: LegInfo, l: LineInfo, station: (UInt?) -> StationInfo?): String = when {
        l.reservation -> tr("billet ${l.network}", "${l.network} ticket").trim()
        // Exclu des forfaits Navigo par leurs conditions générales.
        l.shortName.equals("ORLYVAL", ignoreCase = true) -> tr("billet Orlyval", "Orlyval ticket")
        isTrain(l) -> train(leg, l, station)
        l.network.isBlank() -> NAVIGO
        l.network in COACHES && l.mode != BOAT -> tr("Cars ${l.network}", "${l.network} coaches")
        else -> l.network
    }

    /** RER, Transilien, leurs bus de remplacement, TER et ses cars, Intercités : les seuls qui passent d'une région à l'autre. */
    private fun isTrain(l: LineInfo) = l.mode in 1u..2u || l.mode in 6u..7u || l.network == "TER" || l.replacement

    private fun train(leg: LegInfo, l: LineInfo, station: (UInt?) -> StationInfo?): String {
        val stops = leg.stations.ifEmpty { listOfNotNull(leg.fromStation, leg.toStation) }.mapNotNull(station)
        val regions = stops.map { if (it.name == MALESHERBES) IDF else it.region }.filter { it.isNotEmpty() }.distinct()
        // De Paris à Chartres, l'abonnement Rémi existe jusqu'à Paris : Navigo seul ne suffit pas.
        val beyond = (regions - IDF).ifEmpty { regions }
        // Tous les abonnements régionaux ne sont pas acceptés dans les Intercités.
        if (l.mode == INTERCITES && beyond != listOf(IDF)) return tr("billet Intercités", "Intercités ticket")
        return beyond.mapNotNull(TRAINS::get).joinToString(tr(" ou ", " or ")).ifEmpty { tr("billet TER", "TER ticket") }
    }

    private const val INTERCITES: UInt = 7u
    private const val BOAT: UInt = 10u
}
