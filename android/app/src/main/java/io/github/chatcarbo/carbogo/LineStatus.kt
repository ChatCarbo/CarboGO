package io.github.chatcarbo.carbogo

import io.github.chatcarbo.carbogo.core.ClosedSection
import io.github.chatcarbo.carbogo.core.LineInfo
import java.time.ZonedDateTime

/** Ce qui arrive à une ligne, du plus grave au moins grave. */
enum class StatusKind { CUT, SECTION_CUT, STOPS, WORKS, DISTURBED, INFO }

/**
 * Un message officiel, avec ce qu'il change pour la ligne et la fin de la période en cours
 * (« 02/01 à 3 h 00 »). [section] : tronçon coupé, quand PRIM le donne.
 */
data class StatusItem(val disruption: Disruption, val kind: StatusKind, val title: String, val until: String, val section: ClosedSection? = null)

/** Une ligne de l'écran « État du trafic » : la ligne, et tous ses messages, le plus grave d'abord. */
data class LineStatus(val line: LineInfo, val items: List<StatusItem>) {
    val kind: StatusKind get() = items.first().kind
    val cut: Boolean get() = kind == StatusKind.CUT || kind == StatusKind.SECTION_CUT
}

/** Une entrée par ligne touchée, dans l'ordre du réseau : métro, RER, Transilien, TER, tram, câble, bus. */
fun lineStatuses(
    t: Traffic,
    lines: Collection<LineInfo>,
    interruptions: List<Interruption> = emptyList(),
    now: ZonedDateTime = ZonedDateTime.now(LOCAL_ZONE),
): List<LineStatus> {
    val stamp = now.format(Traffic.STAMP)
    val sections = interruptions.filter { it.cut && it.section != null }.asReversed().associate { (it.line to it.disruption.id) to it.section }
    return lines.mapNotNull { l ->
        val items = t.active(l.id, now, includeInfo = true).map { (d, impact) ->
            val section = sections[l.idx to d.id]
            val kind = when {
                section != null -> StatusKind.SECTION_CUT
                Closures.blocksLine(d, impact, l.id) -> if (Interruptions.partlyCut(d)) StatusKind.SECTION_CUT else StatusKind.CUT
                Closures.stopLevel(impact) && (d.severity == Severity.BLOCKING || Closures.isClosure(d)) -> StatusKind.STOPS
                d.severity == Severity.INFO -> StatusKind.INFO
                d.cause.equals("TRAVAUX", ignoreCase = true) -> StatusKind.WORKS
                else -> StatusKind.DISTURBED
            }
            val end = d.periods.filter { (b, e) -> b <= stamp && stamp <= e }.maxOf { it.second }
            StatusItem(d, kind, shortTitle(d.title, l), Closures.untilLabel(end), section)
        }
        // PRIM répète parfois le même message sous deux numéros (tram T9, 27/12).
        items.sortedBy { it.kind }.distinctBy { it.title.lowercase().replace(Regex("\\s+"), " ") to it.disruption.message }
            .takeIf { it.isNotEmpty() }?.let { LineStatus(l, it) }
    }.sortedWith(compareBy({ MODE_ORDER.indexOf(it.line.mode.toInt()).let { i -> if (i < 0) MODE_ORDER.size else i } }, { lineNumber(it.line) }, { it.line.shortName }))
}

private val MODE_ORDER = listOf(0, 1, 2, 6, 3, 5, 4)

/** T9 avant T10, 2 avant 10 ; les lignes à lettre après les numéros. */
private fun lineNumber(l: LineInfo): Int = Regex("\\d+").find(l.shortName)?.value?.toIntOrNull() ?: Int.MAX_VALUE

/** « Métro 8 : Travaux de rénovation » → « Travaux de rénovation » : la pastille dit déjà la ligne. */
internal fun shortTitle(title: String, l: LineInfo): String {
    val name = Regex("^\\s*(?:m[ée]tro|rer|tram(?:way)?|ligne|bus|train|transilien)\\s+${Regex.escape(l.shortName)}\\s*[:\\-–]\\s*", RegexOption.IGNORE_CASE)
    val short = title.replace(name, "").replace(Regex("\\s+"), " ").trim().trimEnd('.')
    return short.ifEmpty { title.trim() }.replaceFirstChar(Char::uppercase)
}
