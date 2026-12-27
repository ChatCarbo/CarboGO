package io.github.chatcarbo.carbogo

import io.github.chatcarbo.carbogo.core.ClosedSection
import io.github.chatcarbo.carbogo.core.LegInfo

/** Ce qu'une perturbation change pour les trajets d'une ligne. */
enum class Effect {
    /** Trafic interrompu sur toute la ligne. */
    LINE,

    /** Trafic interrompu entre deux gares ; la ligne roule ailleurs. */
    SECTION,

    /** Ligne déviée entre deux arrêts : elle passe, sans desservir ceux du milieu. */
    DETOUR,

    /** Des arrêts ou un retard : rien à couper (voir aussi [Closures.closedStops]). */
    NONE,
}

/**
 * Interruption reportée sur le réseau de l'app : une ligne entière, ou un de ses tronçons dans
 * un sens. Elle n'est évitée que pour un départ pendant ses [Disruption.periods].
 */
data class Interruption(val disruption: Disruption, val line: UInt, val section: ClosedSection?) {
    val cut: Boolean get() = section?.through != true
}

/** Interruption que les trajets proposés évitent, dite au voyageur. */
data class AvoidedCut(val line: UInt, val label: String, val disruption: Disruption)

/**
 * Lignes et tronçons interrompus d'après l'info trafic (27/12 : RER B interrompu entre Antony et
 * Le Guichet, l'app proposait encore ce trajet).
 *
 * La gravité de PRIM ne suffit pas. Le RER B, interrompu sur un tronçon et perturbé ailleurs, est
 * « PERTURBEE » ; un bus dévié qui saute deux arrêts est « BLOQUANTE ». Le texte dit s'il s'agit
 * d'une interruption, et `impactedSections` donne le tronçon.
 */
object Interruptions {
    private val CUT = Regex("(?i)\\b(trafic|circulation|service|ligne|métro|rer|tram|tramway|bus)\\b([^.\\n]{0,80}?)\\binterrompue?s?\\b")
    private val NOT_CUT = Regex("(?i)\\b(pas|plus|était|étaient|été)\\b")
    private val CUT_BETWEEN = Regex("(?i)\\binterrompue?s?\\b[^.\\n]{0,60}?\\bentre\\b\\s*:?([^.\\n]*(?:\\n\\s*-[^\\n]*)*)")
    private val WHOLE_LINE = Regex("(?i)\\b(toute la ligne|ensemble de la ligne)\\b")
    private val OVER = Regex("(?i)\\b(reprend|reprennent|a repris|est rétabli)\\b")
    private val IN_TIMETABLE = Regex("(?i)\\b(tiennent|tient) compte\\b")
    private val DEVIATED = Regex("(?i)\\bdévi|\\breporté|non desservi")

    /** Mots trop courants dans les noms de gares pour les reconnaître. */
    private val COMMON = setOf("gare", "porte", "mairie", "place", "pont", "saint", "sainte", "paris", "ville", "centre", "les", "des", "sur", "sous")

    fun effect(d: Disruption, impact: LineImpact, lineId: String): Effect {
        val sections = d.sections.any { it.lineId == lineId }
        return when {
            d.severity == Severity.INFO -> Effect.NONE
            sections && d.severity == Severity.BLOCKING -> if (saysCut(d)) Effect.SECTION else Effect.DETOUR
            // « Perturbée » : le tronçon donné peut être celui qui roule mal, à côté de celui qui est
            // coupé (tram T9, 27/12). Il doit être celui du texte. Et des travaux prévus sont déjà
            // dans les horaires, avec des périodes parfois plus larges que la coupure (ligne J).
            sections -> if (OVER.containsMatchIn(d.message) || IN_TIMETABLE.containsMatchIn(d.message)) Effect.NONE
            else if (cutSections(d, lineId).isNotEmpty()) Effect.SECTION else Effect.NONE
            d.severity != Severity.BLOCKING || Closures.stopLevel(impact) || partlyCut(d) -> Effect.NONE
            saysCut(d) || !(impact.alsoStops || Closures.isClosure(d) || DEVIATED.containsMatchIn(text(d))) -> Effect.LINE
            else -> Effect.NONE
        }
    }

    /** Interrompue sur un tronçon que PRIM ne donne pas : on ne sait pas l'éviter, le trajet passe à la fin. */
    fun partlyCut(d: Disruption): Boolean {
        val text = text(d)
        // « Interrompu entre 11 h 10 et 13 h » : une durée, pas un tronçon.
        val between = CUT_BETWEEN.findAll(text).any { it.groupValues[1].trim().firstOrNull()?.isDigit() == false }
        return d.sections.isEmpty() && between && !WHOLE_LINE.containsMatchIn(text)
    }

    /** Tronçons à écarter pour cette ligne. */
    fun cutSections(d: Disruption, lineId: String): List<PrimSection> {
        val mine = d.sections.filter { it.lineId == lineId }
        if (d.severity == Severity.BLOCKING) return mine
        val between = CUT_BETWEEN.findAll(d.message).joinToString(" ") { Closures.normalize(it.groupValues[1]) }.split(" ").toSet()
        return mine.filter { names(it.from.name, between) && names(it.to.name, between) }
    }

    private fun names(station: String, words: Set<String>): Boolean {
        val all = Closures.normalize(station).split(" ").filter { it.length >= 3 }
        val own = all.filter { it !in COMMON }
        return if (own.isEmpty()) all.isNotEmpty() && words.containsAll(all) else own.any { it in words }
    }

    private fun text(d: Disruption) = d.title + "\n" + d.message

    private fun saysCut(d: Disruption): Boolean =
        CUT.findAll(text(d)).any { !NOT_CUT.containsMatchIn(it.groupValues[2]) }

    /** Toutes les interruptions connues, en cours ou à venir ; [station] retrouve une gare de la ligne. */
    fun of(t: Traffic, lines: Map<String, UInt>, station: (UInt, PrimStop) -> UInt?): List<Interruption> =
        t.lines.flatMap { (id, impacts) ->
            val line = lines[id] ?: return@flatMap emptyList()
            impacts.flatMap inner@{ impact ->
                val d = t.disruptions[impact.disruptionId] ?: return@inner emptyList()
                when (val effect = effect(d, impact, id)) {
                    Effect.NONE -> emptyList()
                    Effect.LINE -> listOf(Interruption(d, line, null))
                    else -> cutSections(d, id).mapNotNull { s ->
                        val from = station(line, s.from) ?: return@mapNotNull null
                        val to = station(line, s.to) ?: return@mapNotNull null
                        if (from == to) null else Interruption(d, line, ClosedSection(line, from, to, effect == Effect.DETOUR))
                    }
                }
            }
        }

    /** Celles que l'étape emprunte ; [crosses] : le moteur connaît l'ordre des gares de la ligne. */
    fun onLeg(leg: LegInfo, all: List<Interruption>, crosses: (ClosedSection, List<UInt>) -> Boolean): Interruption? =
        all.firstOrNull { i -> i.cut && i.line == leg.line && (i.section == null || crosses(i.section, leg.stations)) }
}
