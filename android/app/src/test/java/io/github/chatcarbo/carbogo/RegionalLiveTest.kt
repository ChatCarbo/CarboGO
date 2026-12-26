package io.github.chatcarbo.carbogo

import io.github.chatcarbo.carbogo.core.CancelledTrip
import io.github.chatcarbo.carbogo.core.LegInfo
import io.github.chatcarbo.carbogo.core.LegType
import io.github.chatcarbo.carbogo.core.PlanInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** V2.1 : temps réel des trains et des réseaux hors Île-de-France, course par course. */
class RegionalLiveTest {
    private val ligne = "tao:A"
    private val jour = LocalDate.of(2026, 12, 24)
    private val prevu = jour.atTime(8, 40).atZone(PARIS).toEpochSecond()
    private val gare = setOf("tao:Q1", "tao:ZONE")

    private val etape = LegInfo(
        kind = LegType.RIDE, line = 1u, fromStation = 1u, toStation = 2u, direction = 2u,
        depart = 520u, arrive = 540u, stops = 3u, path = emptyList(), stations = emptyList(), times = emptyList(),
        distanceM = 0u, co2G = 0u, tripId = "tao:7", serviceDay = jour.toEpochDay().toUInt(),
    )

    private fun passage(vararg runs: TripRun, planned: Long = prevu): Visit? =
        RegionalLive.visit(etape, ligne, TripLive(runs.toList()), gare, planned)

    private fun course(vararg stops: TripStop, day: String? = "20261224", cancelled: Boolean = false) = TripRun(day, cancelled, stops.toList())
    private fun arret(id: String, timeS: Long? = null, delayS: Long? = null, skipped: Boolean = false) = TripStop("tao:$id", timeS, delayS, skipped)

    @Test
    fun retard_a_l_arret_de_depart() {
        val v = passage(course(arret("Q0", prevu - 300), arret("Q1", prevu + 420, 420)))!!
        assertEquals(7, v.delayMin)
        assertFalse(v.cancelled)
        // Reconnu par l'affichage et le guidage comme le passage de cette étape.
        assertEquals(v, LiveMatch.match(listOf(v), ligne, prevu, "Terminus", "tao:7"))
    }

    @Test
    fun retard_sans_heure() {
        assertEquals(prevu - 60, passage(course(arret("ZONE", delayS = -60), day = null))!!.expectedS)
    }

    @Test
    fun course_ou_arret_supprime() {
        assertTrue(passage(course(cancelled = true))!!.cancelled)
        assertTrue(passage(course(arret("Q1", skipped = true)))!!.cancelled)
        // Un arrêt sauté ailleurs ne supprime pas le nôtre.
        assertFalse(passage(course(arret("Q0", skipped = true), arret("Q1", prevu, 0)))!!.cancelled)
    }

    /** Toulouse et Rennes ne donnent pas le jour : c'est le passage du jour, pas celui du lendemain. */
    @Test
    fun suppression_sans_jour() {
        fun supprimee(nowS: Long) =
            RegionalLive.visit(etape, ligne, TripLive(listOf(course(day = null, cancelled = true))), gare, prevu, nowS)?.cancelled == true
        assertTrue(supprimee(prevu - 3600))
        assertFalse(supprimee(prevu - 20 * 3600))
    }

    @Test
    fun trajet_qui_prend_une_course_supprimee() {
        val trajet = PlanInfo(520u, 540u, 0u, listOf(etape), 0u, 0u, 0u)
        fun pris(id: String, day: UInt?, now: Int = 500) = RegionalLive.usesCancelled(trajet, setOf(CancelledTrip(id, day)), now)
        val day = etape.serviceDay!!
        assertTrue(pris("tao:7", day))
        assertFalse(pris("tao:7", day + 1u))
        assertFalse(pris("tao:8", day))
        assertTrue(pris("tao:7", null))
        assertFalse(pris("tao:7", null, now = 1300))
    }

    @Test
    fun autre_jour_ou_autre_arret_rien() {
        assertNull(passage(course(arret("Q1", prevu + 86400, 0), day = "20261225")))
        assertNull(passage(course(arret("Q1", prevu + 86400, 0), day = null)))
        assertNull(passage(course(arret("Q9", prevu, 0))))
        assertNull(passage())
    }

    @Test
    fun boucle_et_trajet_apres_minuit() {
        val boucle = course(arret("Q1", prevu + 60), arret("Q1", prevu + 3000))
        assertEquals(prevu + 60, passage(boucle)!!.expectedS)
        // L'app compte l'heure prévue depuis le lendemain : le retard reste de 1 min.
        assertEquals(1, passage(boucle, planned = prevu + 86400)!!.delayMin)
    }

    @Test
    fun lignes_d_ile_de_france_par_prim() {
        assertFalse(RegionalLive.isRegional("IDFM:C01742"))
        assertTrue(RegionalLive.isRegional("REMI28:Line:1"))
    }
}
