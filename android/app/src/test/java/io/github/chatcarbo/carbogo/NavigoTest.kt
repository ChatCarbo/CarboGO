package io.github.chatcarbo.carbogo

import io.github.chatcarbo.carbogo.core.LegInfo
import io.github.chatcarbo.carbogo.core.LegType
import io.github.chatcarbo.carbogo.core.LineInfo
import io.github.chatcarbo.carbogo.core.PlanInfo
import io.github.chatcarbo.carbogo.core.StationInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Le forfait s'arrête à la dernière gare d'Île-de-France, pour les trains seulement. */
class NavigoTest {
    private fun line(idx: UInt, mode: UInt, replacement: Boolean = false) = LineInfo(idx, "l$idx", "N", "", mode, 0u, 0u, replacement)

    private val lines = listOf(line(1u, 2u), line(2u, 4u), line(3u, 4u, replacement = true)).associateBy { it.idx }
    private val houdan = StationInfo(1u, "Houdan", 48.79, 1.60, true, emptyList(), "Houdan", "Houdan")
    private val dreux = StationInfo(2u, "Dreux", 48.73, 1.37, false, emptyList(), "Dreux", "Dreux")

    private fun exit(line: UInt, vararg stops: UInt): String? {
        val leg = LegInfo(
            LegType.RIDE, line, stops.first(), stops.last(), null, 480u, 500u, 1u,
            emptyList(), stops.toList(), stops.map { 480u }, 0u, 0u,
        )
        val plan = PlanInfo(480u, 500u, 0u, listOf(leg), 0u, 0u, 0u)
        return Navigo.exitStation(plan, lines) { i -> listOf(houdan, dreux).firstOrNull { it.idx == i } }?.name
    }

    @Test
    fun `un train vers Dreux sort du forfait, un bus d'Ile-de-France non`() {
        assertEquals("Dreux", exit(1u, 1u, 2u))
        assertEquals("Dreux", exit(3u, 1u, 2u))
        assertNull(exit(2u, 1u, 2u))
        assertNull(exit(1u, 1u))
    }
}
