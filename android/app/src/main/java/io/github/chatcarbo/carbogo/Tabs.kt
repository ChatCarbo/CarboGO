package io.github.chatcarbo.carbogo

import io.github.chatcarbo.carbogo.core.LegType
import io.github.chatcarbo.carbogo.core.LineInfo
import io.github.chatcarbo.carbogo.core.PlanInfo

/**
 * Onglets des résultats (retour de ChatCarbo du 18/12) :
 * - Rapide : le temps de trajet le plus court d'abord ;
 * - Confort : seulement les trajets avec moins de correspondances ou nettement
 *   moins de marche que le plus rapide ; l'onglet disparaît s'il n'y en a aucun ;
 * - Écolo (l'ancien « Sobre ») : à pied, à vélo, en Vélib, et vélo ou marche
 *   jusqu'aux transports.
 * L'ancien onglet « Écolo » des transports en commun est remplacé par une
 * feuille sur le trajet qui émet le moins de CO₂, là où il apparaît.
 */
enum class SortMode(private val fr: String, private val en: String) {
    RAPIDE("Rapide", "Fast"),
    CONFORT("Confort", "Comfort"),
    ECOLO("Écolo", "Green"),
    ;

    val label: String get() = tr(fr, en)
}

/** Onglet enregistré : l'ancien « Sobre » devient « Écolo ». */
fun sortModeOf(name: String?): SortMode? = when (name) {
    null -> null
    "SOBRE" -> SortMode.ECOLO
    else -> SortMode.entries.firstOrNull { it.name == name }
}

/** Suite de lignes d'un trajet : une carte par suite, les autres départs dessous. */
fun lineSeq(plan: PlanInfo): List<UInt> = plan.legs.mapNotNull { it.line }

/** Confort : au moins 3 min de marche en moins que le plus rapide, à correspondances égales. */
const val COMFORT_WALK_GAIN = 3

/**
 * Répartition de la liste « Suggérés » entre Rapide et Confort, sans doublon :
 * chaque suite de lignes n'apparaît que dans un onglet.
 */
data class ResultTabs(
    /** Cartes de Rapide : chaque groupe est une suite de lignes, ses départs par ordre de Rapide. */
    val rapide: List<List<IndexedValue<PlanInfo>>>,
    /** Cartes de Confort, le plus confortable d'abord ; vide = pas d'onglet Confort. */
    val confort: List<List<IndexedValue<PlanInfo>>>,
    /** Trajet de référence (le plus rapide hors lignes interrompues), pour les comparaisons. */
    val top: IndexedValue<PlanInfo>?,
    /** Trajet en transport qui émet le moins de CO₂ : il porte la feuille. */
    val greenest: Int?,
)

fun resultTabs(
    plans: List<PlanInfo>,
    arriveBy: Boolean = false,
    at: Int? = null,
    blocked: (PlanInfo) -> Boolean = { false },
): ResultTabs {
    val ordered = sortPlans(plans, SortMode.RAPIDE, arriveBy, at, blocked)
    // groupBy garde l'ordre de première apparition : le premier groupe contient le plus rapide.
    val groups = ordered.groupBy { lineSeq(it.value) }.values.toList()
    val top = ordered.firstOrNull { !blocked(it.value) } ?: ordered.firstOrNull()
    val ref = top?.value
    fun comfier(p: PlanInfo): Boolean = ref != null && !blocked(p) && (
        p.transfers < ref.transfers ||
            (p.transfers == ref.transfers && walkMinutes(p) + COMFORT_WALK_GAIN <= walkMinutes(ref))
        )
    val (confort, rapide) = groups.partition { g -> g.none { it.index == top?.index } && comfier(g.first().value) }
    val time = compareBy<List<IndexedValue<PlanInfo>>> { g ->
        if (arriveBy) -g.first().value.depart.toInt() else g.first().value.arrive.toInt()
    }
    val candidates = plans.withIndex().filter { !blocked(it.value) }
    val greenest = candidates.minByOrNull { it.value.co2G }
        ?.takeIf { g -> candidates.size > 1 && candidates.any { it.value.co2G > g.value.co2G } }
        // À égalité de CO₂, la feuille va au premier dans l'ordre de Rapide.
        ?.let { g -> ordered.first { !blocked(it.value) && it.value.co2G == g.value.co2G }.index }
    return ResultTabs(
        rapide = rapide,
        confort = confort.sortedWith(
            compareBy<List<IndexedValue<PlanInfo>>>({ it.first().value.transfers }, { walkMinutes(it.first().value) }).then(time),
        ),
        top = top,
        greenest = greenest,
    )
}

/**
 * Trajets mixtes de l'onglet Écolo qui ne répètent pas un trajet déjà proposé
 * en Rapide ou Confort : un trajet à pied puis en transport sur la même suite
 * de lignes y est déjà.
 */
fun soberExtras(sober: List<PlanInfo>, plans: List<PlanInfo>): List<IndexedValue<PlanInfo>> {
    val known = plans.map(::lineSeq).toSet()
    return sober.withIndex().filter { (_, p) -> p.legs.any { it.kind == LegType.BIKE } || lineSeq(p) !in known }
}

/** Marche, vélo ou Vélib affichés dans Écolo jusqu'à 1 h 30. */
const val SOFT_MAX_MIN = 90

/**
 * Onglet Écolo : les cartes À pied et À vélo ont besoin d'un point de départ.
 * Départ « Ma position » sans position connue (localisation coupée ou refusée),
 * ou trajets à pied et à vélo impossibles à calculer : on affiche à leur place
 * « Active la localisation ou choisis un point de départ… » (retour du 19/12).
 */
fun ecoloNeedsStart(fromIsHere: Boolean, hasLocation: Boolean, tilesKnown: Boolean, searching: Boolean): Boolean =
    (fromIsHere && !hasLocation) || (!tilesKnown && !searching)

/** Départs suivants d'une même suite de lignes montrés dans la liste. */
private const val LATER_ROWS = 3

/** Écart (min) à partir duquel le train d'après remonte sous le premier : en dessous, il y a des trains tout le temps. */
private const val RARE_TRAIN_MIN = 10

/** Trajet en RER, Transilien, TER ou Intercités, sans métro ni train à réservation. */
fun trainWithoutMetro(plan: PlanInfo, lines: Map<UInt, LineInfo>): Boolean {
    val modes = plan.legs.mapNotNull { leg -> leg.line?.let { lines[it]?.mode } }
    return modes.any { it in 1u..2u || it in 6u..7u } && modes.none { it == 0u || it == MODE_TGV }
}

/**
 * Lignes d'un onglet, une par trajet : d'abord le meilleur départ de chaque suite de lignes, dans
 * l'ordre de l'onglet, puis leurs autres départs par heure. Sans métro, le train suivant de l'heure
 * est placé juste sous le premier ([train], demande du 31/12). Les trajets interrompus restent à la fin.
 */
fun tripRows(
    groups: List<List<IndexedValue<PlanInfo>>>,
    arriveBy: Boolean = false,
    blocked: (PlanInfo) -> Boolean = { false },
    train: (PlanInfo) -> Boolean = { false },
): List<IndexedValue<PlanInfo>> {
    // « Arriver à » : les départs les plus tardifs, les plus proches de l'heure voulue, d'abord.
    val byTime = compareBy<IndexedValue<PlanInfo>> { if (arriveBy) -it.value.depart.toInt() else it.value.depart.toInt() }
    val later = groups.flatMap { it.drop(1).sortedWith(byTime).take(LATER_ROWS) }.sortedWith(byTime)
    val rows = (groups.map { it.first() } + later).sortedBy { blocked(it.value) }
    val first = rows.firstOrNull { !blocked(it.value) && train(it.value) } ?: return rows
    fun gap(p: PlanInfo) = (p.depart.toInt() - first.value.depart.toInt()) * if (arriveBy) -1 else 1
    val trains = rows.filter { it !== first && !blocked(it.value) && train(it.value) && gap(it.value) > 0 }
    val next = trains.minByOrNull { gap(it.value) }?.takeIf { gap(it.value) in RARE_TRAIN_MIN until 60 } ?: return rows
    val rest = rows - next
    val at = rest.indexOf(first) + 1
    return rest.take(at) + next + rest.drop(at)
}
