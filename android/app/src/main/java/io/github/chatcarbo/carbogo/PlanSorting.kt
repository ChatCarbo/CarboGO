package io.github.chatcarbo.carbogo

import io.github.chatcarbo.carbogo.core.LegType
import io.github.chatcarbo.carbogo.core.LineInfo
import io.github.chatcarbo.carbogo.core.PlanInfo

/** Minutes de marche d'un trajet. */
fun walkMinutes(plan: PlanInfo): Int =
    plan.legs.filter { it.kind != LegType.RIDE && it.kind != LegType.BIKE }.sumOf { (it.arrive - it.depart).toInt() }

fun usesBus(plan: PlanInfo, lines: Map<UInt, LineInfo>): Boolean =
    plan.legs.any { leg -> leg.kind == LegType.RIDE && leg.line?.let { lines[it]?.mode } == 4u }

/** Durée porte à porte d'un trajet (min). */
fun bikeMinutes(plan: PlanInfo): Int =
    plan.legs.filter { it.kind == LegType.BIKE }.sumOf { (it.arrive - it.depart).toInt() }

/** Attente (min) à partir de laquelle le détail la montre : en dessous, elle se lit dans les heures. */
private const val WAIT_SHOWN_MIN = 10

/** Attente après l'étape [i], avant le véhicule suivant ; `null` si elle est courte. */
fun waitAfter(plan: PlanInfo, i: Int): Int? {
    val leg = plan.legs[i]
    val next = plan.legs.getOrNull(i + 1)?.takeIf { it.kind == LegType.RIDE } ?: return null
    return (next.depart.toInt() - leg.arrive.toInt()).takeIf { it >= WAIT_SHOWN_MIN }
}

fun duration(plan: PlanInfo): Int = plan.arrive.toInt() - plan.depart.toInt()

/** Fenêtre de « Rapide » : départs dans les 20 min qui suivent l'heure demandée (arrivées dans les 20 min avant, en « Arriver à »). */
const val RAPID_WINDOW_MIN = 20

private fun inWindow(plan: PlanInfo, at: Int?, arriveBy: Boolean): Boolean =
    at == null || if (arriveBy) plan.arrive.toInt() >= at - RAPID_WINDOW_MIN else plan.depart.toInt() <= at + RAPID_WINDOW_MIN

/** Le trajet [a] ne part pas avant [b], n'arrive pas après, et dure moins longtemps. */
private fun shorterInside(a: PlanInfo, b: PlanInfo): Boolean =
    a.depart >= b.depart && a.arrive <= b.arrive && duration(a) < duration(b)

/** Écart (min) d'un trajet sur un autre : arrivée plus tardive, ou départ plus tôt en « Arriver à ». */
fun lateness(plan: PlanInfo, ref: PlanInfo, arriveBy: Boolean): Int =
    if (arriveBy) ref.depart.toInt() - plan.depart.toInt() else plan.arrive.toInt() - ref.arrive.toInt()

/**
 * Ordre d'une liste de trajets :
 * - Rapide : le temps de trajet le plus court parmi les départs des 20 min qui
 *   suivent l'heure demandée, puis les autres par heure. Un départ de ces 20 min
 *   perd sa place si un autre trajet part après lui et arrive avant (retour du
 *   31/12 : Paris → Lyon, TER de 6 h 47 devant le TGV de 1 h 56, parti plus tard) ;
 * - Confort : le moins de correspondances, puis le moins de marche ;
 * - Écolo : le moins de CO₂, puis l'heure.
 * Les trajets qui empruntent une ligne interrompue passent toujours à la fin.
 * La répartition entre onglets est faite par [resultTabs].
 */
fun sortPlans(
    plans: List<PlanInfo>,
    mode: SortMode,
    arriveBy: Boolean = false,
    at: Int? = null,
    blocked: (PlanInfo) -> Boolean = { false },
): List<IndexedValue<PlanInfo>> {
    val indexed = plans.withIndex().toList()
    val time = compareBy<IndexedValue<PlanInfo>> { if (arriveBy) -it.value.depart.toInt() else it.value.arrive.toInt() }
    val sorted = when (mode) {
        SortMode.RAPIDE -> {
            val (soon, later) = indexed.partition { p ->
                inWindow(p.value, at, arriveBy) &&
                    indexed.none { !inWindow(it.value, at, arriveBy) && !blocked(it.value) && shorterInside(it.value, p.value) }
            }
            soon.sortedWith(compareBy<IndexedValue<PlanInfo>> { duration(it.value) }.then(time).thenBy { it.value.transfers }) +
                later.sortedWith(time.thenBy { it.value.transfers })
        }
        SortMode.CONFORT -> indexed.sortedWith(
            compareBy<IndexedValue<PlanInfo>>({ it.value.transfers }, { walkMinutes(it.value) }).then(time),
        )
        SortMode.ECOLO -> indexed.sortedWith(compareBy<IndexedValue<PlanInfo>> { it.value.co2G }.then(time))
    }
    return sorted.sortedBy { blocked(it.value) }
}
