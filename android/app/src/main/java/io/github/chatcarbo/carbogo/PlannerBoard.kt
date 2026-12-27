package io.github.chatcarbo.carbogo

import io.github.chatcarbo.carbogo.core.CarboException
import io.github.chatcarbo.carbogo.core.DepartureInfo
import io.github.chatcarbo.carbogo.core.LineInfo
import io.github.chatcarbo.carbogo.core.StationInfo
import io.github.chatcarbo.carbogo.ui.badgeText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.LocalTime

/** Une ligne dans une direction, et ses prochains départs (minutes depuis minuit, au-delà de 1440 le lendemain). */
data class BoardRow(val line: UInt, val direction: UInt, val departs: List<Int>)

/** Prochains départs d'une gare choisie dans la recherche. */
data class StationBoard(
    val station: StationInfo,
    /** Minute de la journée à la gare, lors du dernier calcul. */
    val now: Int = 0,
    /** Premier départ dans les deux heures. */
    val soon: List<BoardRow> = emptyList(),
    /** Premier départ plus tard, dans les 24 h. */
    val later: List<BoardRow> = emptyList(),
    /** Réseaux de la gare dont les horaires sont arrêtés. */
    val ended: Map<String, LocalDate> = emptyMap(),
    val day: LocalDate? = null,
    val loading: Boolean = true,
)

/** Départs montrés par ligne et par direction. */
private const val PER_DIRECTION = 3

private const val HORIZON_MIN = 24 * 60

/** Au-delà, un départ est rangé dans « Plus tard ». */
private const val SOON_MIN = 120

private const val REFRESH_MS = 30_000L

/** Trains, métros et trams d'abord ; bus et cars à la fin. */
private fun modeOrder(l: LineInfo?): Int = when (l?.mode) {
    null -> 99
    4u -> 90
    8u -> 91
    else -> l.mode.toInt()
}

/** Départs d'une gare par ligne et direction, dans l'ordre des lignes (« 2 » avant « 10 »), puis par heure. */
internal fun boardRows(departs: List<DepartureInfo>, lines: Map<UInt, LineInfo>): List<BoardRow> =
    departs.groupBy { it.line to it.direction }
        .map { (k, d) -> BoardRow(k.first, k.second, d.map { it.depart.toInt() }.distinct().sorted().take(PER_DIRECTION)) }
        .sortedWith(
            compareBy(
                { modeOrder(lines[it.line]) },
                { lines[it.line]?.shortName?.filter(Char::isDigit)?.toLongOrNull() ?: Long.MAX_VALUE },
                { lines[it.line]?.let(::badgeText) },
                { it.departs.first() },
            ),
        )

/** Horaires d'une gare, calculés sur le téléphone à partir des horaires installés. */
internal class BoardPart(ctx: PlannerContext) : PlannerPart(ctx) {
    private var job: Job? = null

    fun open(station: StationInfo) {
        state.update { it.copy(screen = Screen.BOARD, board = StationBoard(station)) }
        start()
    }

    /** Suit l'heure tant que l'écran est ouvert et l'app au premier plan. */
    fun start() {
        job?.cancel()
        if (state.value.screen != Screen.BOARD) return
        job = scope.launch {
            while (state.value.screen == Screen.BOARD) {
                refresh()
                delay(REFRESH_MS)
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
    }

    private suspend fun refresh() {
        val c = core ?: return
        val s = state.value
        val station = s.board?.station ?: return
        // L'heure de la gare, qui peut être outre-mer alors que le départ de la recherche est à Paris.
        val here = GeoPoint(station.lat, station.lon)
        val zone = Territory.zoneAt(here)
        val day = LocalDate.now(zone)
        val now = LocalTime.now(zone).let { it.hour * 60 + it.minute }
        val board = withContext(Dispatchers.Default) {
            val departs = try {
                c.departures(station.idx, day.toEpochDay().toUInt(), now.toUInt(), HORIZON_MIN.toUInt(), PER_DIRECTION.toUInt())
            } catch (e: CarboException) {
                emptyList()
            }
            val (soon, later) = boardRows(departs, s.lines).partition { it.departs.first() - now <= SOON_MIN }
            val networks = station.lines.mapNotNull { s.lines[it]?.network }.toSet()
            StationBoard(station, now, soon, later.sortedBy { it.departs.first() }, s.ended.filterKeys { it in networks }, day, loading = false)
        }
        // La gare a pu changer, ou les horaires être remplacés, pendant le calcul.
        state.update { if (core === c && it.board?.station == station) it.copy(board = board) else it }
    }
}
