package io.github.chatcarbo.carbogo

import io.github.chatcarbo.carbogo.core.LegInfo
import io.github.chatcarbo.carbogo.core.LegType
import io.github.chatcarbo.carbogo.core.PlanInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZonedDateTime

/** TRJ-03 (19/12) : Gabriel Péri fermée, l'app proposait d'y prendre la 13. */
class ClosuresTest {
    private val now = ZonedDateTime.of(2026, 12, 19, 12, 0, 0, 0, PARIS)
    private val always = listOf("20261201T000000" to "20261231T235959")
    private fun d(id: String, sev: Severity, title: String, msg: String = "") = Disruption(id, sev, null, title, msg, always)

    private val m13 = "IDFM:C01383"
    private val gabrielPeri = "71514"

    private fun traffic(vararg pairs: Pair<Disruption, LineImpact>) = Traffic(
        0L,
        pairs.associate { it.first.id to it.first },
        mapOf(m13 to pairs.map { it.second }),
    )

    @Test
    fun gareFermeeReconnue() {
        assertTrue(Closures.isClosure(d("a", Severity.BLOCKING, "Métro 13 : station Gabriel Péri fermée")))
        assertTrue(Closures.isClosure(d("b", Severity.DISTURBED, "Travaux", "Fermeture de la station Gabriel Péri jusqu'à fin décembre.")))
        assertTrue(Closures.isClosure(d("c", Severity.BLOCKING, "Gabriel Péri", "Les trains ne sont pas desservis à Gabriel Péri.")))
        assertTrue(Closures.isClosure(d("e", Severity.BLOCKING, "Gabriel Péri", "La station n'est pas desservie.")))
    }

    @Test
    fun equipementsEtInterruptionsNeSontPasDesFermetures() {
        assertFalse(Closures.isClosure(d("a", Severity.INFO, "Ascenseur", "L'ascenseur de la station Gabriel Péri est fermé.")))
        assertFalse(Closures.isClosure(d("b", Severity.INFO, "Sortie", "La sortie 2 de la station Gabriel Péri est fermée.")))
        assertFalse(Closures.isClosure(d("c", Severity.BLOCKING, "Métro 13 : trafic interrompu", "Trafic interrompu entre Les Courtilles et La Fourche.")))
    }

    @Test
    fun zonesFermeesSeulementPourLesGaresVisees() {
        val closed = d("f", Severity.BLOCKING, "Station Gabriel Péri fermée")
        val cut = d("i", Severity.BLOCKING, "Trafic interrompu entre Asnières et La Fourche")
        val t = traffic(closed to LineImpact("f", false, listOf(gabrielPeri)), cut to LineImpact("i", false, listOf("71000", "71001")))
        // 20/12 : un arrêt visé par une perturbation bloquante n'est pas desservi, quel que soit le texte.
        assertEquals(setOf(gabrielPeri, "71000", "71001"), Closures.closedAreas(t, now))
        // Une simple perturbation sur un arrêt, sans fermeture annoncée, ne ferme rien.
        val slow = traffic(d("s", Severity.DISTURBED, "Trafic ralenti à Gabriel Péri") to LineImpact("s", false, listOf(gabrielPeri)))
        assertTrue(Closures.closedAreas(slow, now).isEmpty())
    }

    @Test
    fun fermetureTermineeIgnoree() {
        val old = Disruption("o", Severity.BLOCKING, null, "Station Gabriel Péri fermée", "", listOf("20261101T000000" to "20261102T000000"))
        assertTrue(Closures.closedAreas(traffic(old to LineImpact("o", false, listOf(gabrielPeri))), now).isEmpty())
    }

    @Test
    fun uneGareFermeeNInterromptPasToutLaLigne() {
        val t = traffic(d("f", Severity.BLOCKING, "Station Gabriel Péri fermée") to LineImpact("f", false, listOf(gabrielPeri)))
        assertEquals(Severity.DISTURBED, Closures.lineSeverity(t, m13, now))
        // Interruption de toute la ligne : inchangée (classement de Rapide non modifié).
        val whole = traffic(d("w", Severity.BLOCKING, "Trafic interrompu") to LineImpact("w", true, emptyList()))
        assertEquals(Severity.BLOCKING, Closures.lineSeverity(whole, m13, now))
    }

    /** 20/12 : « le trafic de la 13 n'est pas interrompu, juste des stations pas desservies ». */
    @Test
    fun desArretsNonDesservisNInterrompentPasLaLigne() {
        val quays = traffic(d("q", Severity.BLOCKING, "Métro 13 : arrêts non desservis") to LineImpact("q", false, emptyList(), listOf("Gabriel Péri")))
        assertEquals(Severity.DISTURBED, Closures.lineSeverity(quays, m13, now))
        assertTrue(Closures.wholeLineBlocked(quays, m13, now).isEmpty())
        val whole = traffic(d("w", Severity.BLOCKING, "Trafic interrompu") to LineImpact("w", true, emptyList()))
        assertEquals(1, Closures.wholeLineBlocked(whole, m13, now).size)
        // Bloquante sans arrêt précis : toute la ligne.
        val bare = traffic(d("b", Severity.BLOCKING, "Trafic interrompu") to LineImpact("b", false, emptyList()))
        assertEquals(Severity.BLOCKING, Closures.lineSeverity(bare, m13, now))
        assertEquals(1, Closures.wholeLineBlocked(bare, m13, now).size)
    }

    /** 20/12 : le sélecteur s'ouvre sur l'heure du moment, sauf heure choisie encore à venir. */
    @Test
    fun selecteurSurLHeureDuMoment() {
        assertEquals(16 * 60 + 41, PlannerViewModel.pickerStart(null, 0, 16 * 60 + 41))
        assertEquals(16 * 60 + 41, PlannerViewModel.pickerStart(16 * 60 + 26, 0, 16 * 60 + 41))
        assertEquals(18 * 60, PlannerViewModel.pickerStart(18 * 60, 0, 16 * 60 + 41))
        assertEquals(8 * 60, PlannerViewModel.pickerStart(8 * 60, 1, 16 * 60 + 41))
    }

    private fun ride(from: UInt, to: UInt) = LegInfo(
        kind = LegType.RIDE, line = 1u, fromStation = from, toStation = to, direction = null,
        depart = 600u, arrive = 613u, stops = 0u, path = emptyList(), stations = emptyList(), times = emptyList(),
        distanceM = 0u, co2G = 0u,
    )

    @Test
    fun trajetParUneGareFermee() {
        val plan = PlanInfo(600u, 613u, 0u, listOf(ride(5u, 9u)), 0u, 0u, 0u)
        assertTrue(Closures.usesClosed(plan, setOf(5u)))
        assertTrue(Closures.usesClosed(plan, setOf(9u)))
        assertFalse(Closures.usesClosed(plan, setOf(7u)))
        assertFalse(Closures.usesClosed(plan, emptySet()))
    }
}
