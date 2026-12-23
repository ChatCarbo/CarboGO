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

fun duration(plan: PlanInfo): Int = plan.arrive.toInt() - plan.depart.toInt()

/** Fenêtre de « Rapide » : départs dans les 20 min qui suivent l'heure demandée (arrivées dans les 20 min avant, en « Arriver à »). */
const val RAPID_WINDOW_MIN = 20

private fun inWindow(plan: PlanInfo, at: Int?, arriveBy: Boolean): Boolean =
    at == null || if (arriveBy) plan.arrive.toInt() >= at - RAPID_WINDOW_MIN else plan.depart.toInt() <= at + RAPID_WINDOW_MIN

/**
 * Le plus rapide : le temps de trajet le plus court parmi les trajets de la
 * fenêtre (voir [RAPID_WINDOW_MIN]), à égalité l'arrivée la plus tôt (le départ
 * le plus tardif en « Arriver à »). Sans trajet dans la fenêtre : l'arrivée la plus tôt.
 */
fun fastestIndex(plans: List<PlanInfo>, arriveBy: Boolean, at: Int? = null): Int? {
    val time = compareBy<IndexedValue<PlanInfo>> { if (arriveBy) -it.value.depart.toInt() else it.value.arrive.toInt() }
    val soon = plans.withIndex().filter { inWindow(it.value, at, arriveBy) }
    return soon.minWithOrNull(compareBy<IndexedValue<PlanInfo>> { duration(it.value) }.then(time).thenBy { it.value.transfers })?.index
        ?: plans.withIndex().minWithOrNull(time.thenBy { it.value.transfers })?.index
}

/** Écart (min) d'un trajet sur un autre : arrivée plus tardive, ou départ plus tôt en « Arriver à ». */
fun lateness(plan: PlanInfo, ref: PlanInfo, arriveBy: Boolean): Int =
    if (arriveBy) ref.depart.toInt() - plan.depart.toInt() else plan.arrive.toInt() - ref.arrive.toInt()

/**
 * Ordre d'une liste de trajets :
 * - Rapide : le temps de trajet le plus court parmi les départs des 20 min qui
 *   suivent l'heure demandée, puis les autres par heure ;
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
            val (soon, later) = indexed.partition { inWindow(it.value, at, arriveBy) }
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
