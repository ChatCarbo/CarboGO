package io.github.chatcarbo.carbogo

import io.github.chatcarbo.carbogo.core.DepartureInfo
import io.github.chatcarbo.carbogo.core.NearbyStation
import io.github.chatcarbo.carbogo.core.StationInfo
import org.junit.Assert.assertEquals
import org.junit.Test

/** « Autour de toi » : des arrêts sans départ ne cachent pas la gare (retour de ChatCarbo à Épernon, le 28/12). */
class AutourDeToiTest {
    private fun stop(idx: Int, name: String, distance: Double, vararg lines: Int) =
        NearbyStation(StationInfo(idx.toUInt(), name, 48.6, 1.68, false, lines.map { it.toUInt() }, "", name), distance)

    /** Ici, les trains ont un numéro de ligne à partir de 900. */
    private val rail = { l: UInt -> l >= 900u }

    private fun dep(station: UInt, line: Int, direction: Int, at: Int) =
        DepartureInfo(line.toUInt(), 0u, 0u, 0, 0u, station, direction.toUInt(), at.toUInt(), 0uL)

    @Test
    fun `la gare reste visible derrière des arrêts de car vides`() {
        val stops = (1..8).map { stop(it, "Car $it", it * 50.0) } + stop(9, "Épernon", 448.0)
        val rows = nearbyRows(stops, rail) { s ->
            if (s == 9u) listOf(dep(s, 1, 100, 605), dep(s, 1, 100, 657), dep(s, 2, 101, 670)) else emptyList()
        }
        assertEquals(listOf("Épernon" to 605, "Épernon" to 670), rows.map { it.station.name to it.depart })
        assertEquals(657, rows[0].then)
    }

    @Test
    fun `une ligne une seule fois, à l'arrêt le plus proche`() {
        val rows = nearbyRows(listOf(stop(1, "Près", 50.0), stop(2, "Loin", 300.0)), rail) { s -> listOf(dep(s, 1, 100, 600 - s.toInt())) }
        assertEquals(listOf("Près"), rows.map { it.station.name })
    }

    @Test
    fun `la liste pleine, les arrêts suivants ne sont pas lus`() {
        val read = mutableListOf<UInt>()
        val rows = nearbyRows((1..100).map { stop(it, "Arrêt $it", it * 5.0) }, rail) { s ->
            read += s
            listOf(dep(s, s.toInt(), 100, 700 - s.toInt()))
        }
        assertEquals((1..12).toList(), rows.map { it.line.toInt() }.sorted())
        assertEquals(12, read.size)
    }

    @Test
    fun `beaucoup de bus plus proches, la gare garde sa place`() {
        val stops = (1..20).map { stop(it, "Bus $it", it * 10.0, it) } +
            stop(30, "Gare fermée", 300.0, 900) + stop(31, "Gare", 400.0, 901) + stop(32, "Gare loin", 700.0, 902)
        val rows = nearbyRows(stops, rail) { s ->
            when (s) {
                30u -> emptyList()
                31u -> (1..6).map { dep(s, 901, it, 600 + it) } + dep(s, 50, 1, 600)
                32u -> listOf(dep(s, 902, 1, 600))
                else -> listOf(dep(s, s.toInt(), 100, 650))
            }
        }
        assertEquals(12, rows.size)
        assertEquals(listOf(601, 602, 603, 604), rows.filter { it.station.name == "Gare" }.map { it.depart })
        assertEquals((1..8).toList(), rows.map { it.line.toInt() }.filter { it < 900 })
    }

    @Test
    fun `une gare déjà dans la liste ne change rien`() {
        val stops = listOf(stop(1, "Gare", 50.0, 901)) + (2..20).map { stop(it, "Bus $it", it * 40.0, it) }
        val rows = nearbyRows(stops, rail) { s -> listOf(dep(s, if (s == 1u) 901 else s.toInt(), 100, 600)) }
        assertEquals((2..12).toList() + 901, rows.map { it.line.toInt() }.sorted())
    }
}
