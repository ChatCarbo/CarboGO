package io.github.chatcarbo.carbogo

import io.github.chatcarbo.carbogo.core.LegType
import io.github.chatcarbo.carbogo.core.PlanInfo
import java.text.Normalizer
import java.time.ZonedDateTime

/**
 * Arrêt non desservi d'une ligne, lu dans l'info trafic : numéros IDFM visés
 * (zones d'arrêt ou quais), noms donnés par PRIM, fin de la perturbation
 * (« 20261220T043000 »).
 */
data class ClosedStop(
    val lineId: String,
    val disruptionId: String,
    val areas: List<String>,
    val names: List<String>,
    val until: String,
)

/**
 * Gares non desservies d'après l'info trafic PRIM (TRJ-03, 19/12 : « Métro 13 :
 * Arrêt non desservi », l'arrêt n'est pas desservi à Gabriel Péri).
 *
 * PRIM vise ces gares par leurs quais (« stop_point:IDFM:22234 », avec le nom
 * « Gabriel Péri »). Le paquet ne relie aux gares que leurs zones d'arrêt : la
 * gare est alors retrouvée par son nom parmi les gares de la ligne (voir
 * [matchStation]).
 *
 * Un arrêt non desservi, c'est une perturbation en cours qui vise des arrêts
 * (pas toute la ligne) et qui est bloquante, ou dont le texte dit que l'arrêt
 * est fermé, non desservi ou supprimé. Une sortie ou un ascenseur fermé ne
 * comptent pas.
 *
 * Une perturbation qui ne vise que des arrêts ne rend jamais la ligne
 * « interrompue » (ChatCarbo, 19/12 : « le trafic de la 13 n'est pas
 * interrompu, il y a juste des stations pas desservies ») : seuls les trajets
 * qui montent ou descendent à ces arrêts sont concernés, et la recherche les
 * évite. Une ligne n'est interrompue que si PRIM vise la ligne entière ; un tronçon
 * interrompu la laisse « perturbée » et il est écarté des trajets (voir [Interruptions]).
 */
object Closures {
    private val EQUIPMENT = Regex("ascenseur|escalator|escalier|sortie|guichet|toilettes|parking|couloir", RegexOption.IGNORE_CASE)
    private val EXPLICIT = listOf(
        Regex("fermeture (temporaire |totale |complète )?(de la |des |du |de l'|d')?(station|gare|arrêt|pôle)", RegexOption.IGNORE_CASE),
        Regex("\\bne (sera|seront|est|sont) (pas|plus) desservie?s?", RegexOption.IGNORE_CASE),
        Regex("\\bn['’](est|était|sera) (pas|plus) desservie?s?", RegexOption.IGNORE_CASE),
        Regex("ne (marquent|marque|marqueront) (pas|plus) l['’]arrêt", RegexOption.IGNORE_CASE),
        Regex("ne s['’]arrête(nt|ront)? (pas|plus)", RegexOption.IGNORE_CASE),
        Regex("arrêts? non desservie?s?", RegexOption.IGNORE_CASE),
    )
    private val STATION_CLOSED = Regex(
        "(station|gare|arrêt)s?\\b[^.\\n]{0,60}\\b(fermée?s?|non desservie?s?|pas desservie?s?|plus desservie?s?|supprimée?s?)(?!\\p{L})",
        RegexOption.IGNORE_CASE,
    )

    /** Le texte de la perturbation annonce un arrêt fermé, non desservi ou supprimé. */
    fun isClosure(d: Disruption): Boolean {
        val text = d.title + "\n" + d.message
        if (EXPLICIT.any { it.containsMatchIn(text) }) return true
        // « La station X est fermée » : pas si c'est un équipement de la station qui l'est.
        return STATION_CLOSED.containsMatchIn(text) && !EQUIPMENT.containsMatchIn(text)
    }

    /** Arrêts non desservis en ce moment, ligne par ligne. */
    fun closedStops(t: Traffic, now: ZonedDateTime = ZonedDateTime.now(LOCAL_ZONE)): List<ClosedStop> {
        val stamp = now.format(Traffic.STAMP)
        return t.lines.keys.sorted().flatMap { line ->
            t.active(line, now, includeInfo = true)
                .filter { (d, impact) -> stopLevel(impact) && (d.severity == Severity.BLOCKING || isClosure(d)) }
                .map { (d, impact) ->
                    val until = d.periods.filter { (b, e) -> b <= stamp && stamp <= e }.maxOfOrNull { it.second } ?: ""
                    ClosedStop(line, d.id, impact.stops, impact.names, until)
                }
        }
    }

    /** Zones d'arrêt ou quais (numéros IDFM) fermés en ce moment, toutes lignes confondues. */
    fun closedAreas(t: Traffic, now: ZonedDateTime = ZonedDateTime.now(LOCAL_ZONE)): Set<String> =
        closedStops(t, now).flatMap { it.areas }.toSet()

    /** La perturbation vise des arrêts, pas toute la ligne. */
    fun stopLevel(impact: LineImpact): Boolean = !impact.whole && (impact.stops.isNotEmpty() || impact.names.isNotEmpty())

    /** Gravité à afficher pour une ligne : des arrêts non desservis ne l'interrompent pas (au plus « perturbée »). */
    fun lineSeverity(t: Traffic, lineId: String, now: ZonedDateTime = ZonedDateTime.now(LOCAL_ZONE)): Severity? =
        t.active(lineId, now).maxOfOrNull { (d, impact) ->
            if (d.severity == Severity.BLOCKING && !blocksLine(d, impact, lineId)) Severity.DISTURBED else d.severity
        }

    /** Perturbations bloquantes de toute la ligne : la seule vraie interruption. */
    fun wholeLineBlocked(t: Traffic, lineId: String, now: ZonedDateTime = ZonedDateTime.now(LOCAL_ZONE)): List<LineImpact> =
        t.active(lineId, now).filter { (d, impact) -> blocksLine(d, impact, lineId) }.map { it.second }

    fun blocksLine(d: Disruption, impact: LineImpact, lineId: String): Boolean =
        d.severity == Severity.BLOCKING && !stopLevel(impact) &&
            (Interruptions.effect(d, impact, lineId) == Effect.LINE || Interruptions.partlyCut(d))

    /** Le trajet monte ou descend à une gare fermée. */
    fun usesClosed(plan: PlanInfo, closed: Set<UInt>): Boolean =
        closed.isNotEmpty() && plan.legs.any { it.kind == LegType.RIDE && (it.fromStation in closed || it.toStation in closed) }

    /** Nom comparable : sans accents, tirets ni casse (« Gabriel-Péri » = « gabriel peri »). */
    fun normalize(name: String): String =
        Normalizer.normalize(name, Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .lowercase()
            .replace(Regex("[^a-z0-9]+"), " ")
            .trim()

    /**
     * Gare désignée par `name` parmi des candidates (idx, nom, lignes) : même nom
     * normalisé et desservie par la ligne visée. Sinon, un nom qui contient
     * l'autre (« Asnières-Gennevilliers - Gabriel Péri »), toujours sur la ligne.
     */
    fun matchStation(name: String, line: UInt, candidates: List<Triple<UInt, String, List<UInt>>>): UInt? {
        val n = normalize(name)
        if (n.isEmpty()) return null
        val onLine = candidates.filter { line in it.third }
        onLine.firstOrNull { normalize(it.second) == n }?.let { return it.first }
        return onLine.firstOrNull { c -> normalize(c.second).let { it.contains(n) || n.contains(it) } }?.first
    }

    /** « 20261220T043000 » -> « 20/12 à 4 h 30 » ; vide sans fin connue. */
    fun untilLabel(stamp: String): String {
        if (!Regex("\\d{8}T\\d{6}").matches(stamp) || stamp.startsWith("9999")) return ""
        val h = stamp.substring(9, 11).toInt()
        val m = stamp.substring(11, 13)
        val day = stamp.substring(6, 8)
        val month = stamp.substring(4, 6)
        return tr("$day/$month à $h h $m", "${day.toInt()} ${monthShort(month.toInt())}, $h:$m")
    }
}
