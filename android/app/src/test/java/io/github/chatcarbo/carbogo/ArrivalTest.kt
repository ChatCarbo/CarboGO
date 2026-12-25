package io.github.chatcarbo.carbogo

import io.github.chatcarbo.carbogo.core.LatLon
import io.github.chatcarbo.carbogo.core.LegInfo
import io.github.chatcarbo.carbogo.core.LegType
import io.github.chatcarbo.carbogo.core.PlanInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Retour du 25/12 : le guidage à pied s'arrêtait bien avant l'arrivée. */
class ArrivalTest {
    private val end = GeoPoint(48.8484, 2.3960)

    /** Point à `m` mètres au sud de l'arrivée. */
    private fun at(m: Double) = WalkNavigator.offset(end, 180.0, m)

    private fun leg(kind: LegType, from: GeoPoint, to: GeoPoint, depart: Int, arrive: Int, toStation: UInt? = null) = LegInfo(
        kind = kind,
        line = null,
        fromStation = null,
        toStation = toStation,
        direction = null,
        depart = depart.toUInt(),
        arrive = arrive.toUInt(),
        stops = 0u,
        path = listOf(from, to).map { LatLon(it.lat, it.lon) },
        stations = emptyList(),
        times = emptyList(),
        distanceM = 400u,
        co2G = 0u,
    )

    private fun plan(vararg legs: LegInfo) = PlanInfo(legs.first().depart, legs.last().arrive, 0u, legs.toList(), 0u, 0u, 0u)

    private val walk = plan(leg(LegType.WALK, at(400.0), end, 600, 606))
    private val ride = plan(leg(LegType.RIDE, at(4000.0), end, 600, 610, toStation = 1u))
    private val watch = ArrivalWatch()

    private fun fix(m: Double, seconds: Int, plan: PlanInfo = walk, accuracy: Double = 8.0, lastLeg: Boolean = true) =
        watch.onFix(plan, at(m), accuracy, lastLeg, seconds * 1000L)

    @Test
    fun aPiedLeGuidageContinueJusquA10m() {
        listOf(149.0, 100.0, 60.0, 30.0, 20.0, 12.0).forEachIndexed { i, m -> assertFalse("$m m", fix(m, i * 15)) }
        assertTrue(fix(8.0, 90))
    }

    @Test
    fun aVeloAussi() {
        val bike = plan(leg(LegType.BIKE, at(2000.0), end, 600, 610))
        assertFalse(fix(30.0, 0, bike))
        assertTrue(fix(8.0, 5, bike))
    }

    @Test
    fun trajetFiniEnVehiculeInchange() {
        assertFalse(fix(160.0, 0, ride))
        assertTrue(fix(140.0, 30, ride))
    }

    @Test
    fun unePositionFloueNeSuffitPas() {
        assertFalse(fix(5.0, 0, accuracy = 60.0))
        assertTrue(fix(5.0, 2, accuracy = 25.0))
    }

    @Test
    fun arretDeSecoursApres2minToutPres() {
        // GPS décalé de 25 m ; un feu rouge (90 s) ne suffit pas.
        assertFalse(fix(25.0, 0))
        assertFalse(fix(22.0, 90))
        assertFalse(watch.stayed(119_000))
        // Sans nouvelle position (à l'arrêt, à l'intérieur) : relu par la boucle du guidage.
        assertTrue(watch.stayed(120_000))
    }

    @Test
    fun sEloignerRemetLAttenteAZero() {
        assertFalse(fix(25.0, 0))
        assertFalse(fix(80.0, 60))
        assertFalse(fix(25.0, 130))
        assertFalse(watch.stayed(200_000))
        assertTrue(watch.stayed(250_000))
    }

    @Test
    fun dernierRecoursApres10minDansLesEnvirons() {
        assertFalse(fix(100.0, 0))
        assertFalse(fix(70.0, 599))
        assertTrue(watch.stayed(600_000))
    }

    @Test
    fun dansUneGareLAttenteCompteDes60m() {
        val toStation = plan(leg(LegType.WALK, at(400.0), end, 600, 606, toStation = 1u))
        assertFalse(fix(50.0, 0, toStation))
        assertTrue(watch.stayed(120_000))
    }

    @Test
    fun attendreUnTrainPresDeLArriveeNeComptePas() {
        assertFalse(fix(25.0, 0, lastLeg = false))
        assertFalse(watch.stayed(3_600_000))
    }

    @Test
    fun plusLentQuePrevuLaConsigneNeDitPasArrive() {
        fun guide(p: PlanInfo, now: Int) = Guidance.compute(p, now, null, { "?" }, { "Ligne" }, emptySet())
        val late = guide(walk, 615)
        assertEquals("À pied jusqu'à l'arrivée" to "Arrivée prévue à 10:06", late.title to late.text)
        assertEquals(0, late.leg)
        assertEquals("Arrivée", guide(ride, 615).title)
    }
}
