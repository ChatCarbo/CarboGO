package io.github.chatcarbo.carbogo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Retours terrain du 19/12 : guidage hors trajet, bilan du soir, champs départ/arrivée, Écolo sans position. */
class RetoursTerrain19Test {
    // Rue tout droit vers l'est sur 300 m, avec un virage à droite à 210 m.
    private val lat = 48.93
    private val start = GeoPoint(lat, 2.36)
    private fun east(m: Double) = GeoPoint(lat, 2.36 + m / (111_320.0 * kotlin.math.cos(Math.toRadians(lat))))
    private fun north(p: GeoPoint, m: Double) = GeoPoint(p.lat + m / 110_540.0, p.lon)
    private val path = listOf(start, east(210.0), north(east(210.0), -90.0))
    private val steps = listOf(
        WalkStep(start, "depart", "", "R DE LA CAVEE"),
        WalkStep(east(210.0), "turn", "right", "R SAINT-DENIS"),
        WalkStep(north(east(210.0), -90.0), "arrive", "", ""),
    )
    private val pace = 1.0 / 75.0

    @Test
    fun surLeCheminDansLeBonSensLaConsigneEstLaProchaineManoeuvre() {
        val nav = WalkNavigator.compute(path, steps, east(20.0), "Gare", pace, heading = 90f)!!
        assertEquals("Tourne à droite", nav.action)
        assertEquals("rue Saint-Denis", nav.street)
        assertEquals(190.0, nav.distanceM.toDouble(), 3.0)
        assertFalse(nav.now)
    }

    @Test
    fun horsDuCheminLaConsigneNeResteplusFigee() {
        // 60 m au nord du chemin : plus de « Tourne à droite … 210 m ».
        val here = north(east(20.0), 60.0)
        val nav = WalkNavigator.compute(path, steps, here, "Gare", pace, heading = 0f)!!
        assertEquals("Rejoins le chemin", nav.action)
        assertNotEquals("Tourne à droite", nav.action)
        assertEquals(60.0, nav.distanceM.toDouble(), 3.0)
        // Marche vers le nord : le chemin est derrière.
        assertEquals(180, nav.turn)
    }

    @Test
    fun cheminRecalculeDansLAutreSensDitFaisDemiTour() {
        // Nouveau chemin vers l'est, mais le voyageur marche vers l'ouest.
        val nav = WalkNavigator.compute(path, steps, start, "Gare", pace, heading = 270f)!!
        assertEquals("Fais demi-tour", nav.action)
        assertEquals(180, nav.turn)
        assertTrue(nav.now)
        assertEquals("rue de la Cavee", nav.street)
    }

    @Test
    fun sansCapConnuPasDeDemiTour() {
        val nav = WalkNavigator.compute(path, steps, start, "Gare", pace, heading = null)!!
        assertEquals("Tourne à droite", nav.action)
    }

    @Test
    fun capLegerementDecaleNeDeclenchePasDeDemiTour() {
        val nav = WalkNavigator.compute(path, steps, east(5.0), "Gare", pace, heading = 150f)!!
        assertEquals("Tourne à droite", nav.action)
    }

    @Test
    fun ecartJugeSelonLaPrecisionDuGps() {
        // Avant : écart compté seulement à 40 m et avec une précision de 30 m au mieux.
        assertEquals(WalkOff.OFF, walkOffVerdict(35.0, 25.0))
        assertEquals(WalkOff.OFF, walkOffVerdict(50.0, 45.0))
        // Précision trop faible pour conclure : ni écart, ni retour sur le chemin.
        assertEquals(WalkOff.UNSURE, walkOffVerdict(35.0, 60.0))
        assertEquals(WalkOff.UNSURE, walkOffVerdict(25.0, 10.0))
        assertEquals(WalkOff.ON, walkOffVerdict(10.0, 10.0))
        assertEquals(WalkOff.ON, walkOffVerdict(400.0, 10.0))
    }

    @Test
    fun recalculApresDeuxPositionsEtHuitSecondes() {
        assertFalse(shouldRerouteWalk(1, 60_000))
        assertTrue(shouldRerouteWalk(2, 9_000))
        assertFalse(shouldRerouteWalk(2, 5_000))
    }

    @Test
    fun capsEtAngles() {
        assertEquals(90.0, WalkNavigator.bearing(start, east(100.0)), 0.5)
        assertEquals(-90, WalkNavigator.relative(90.0, 0.0))
        assertEquals(170, WalkNavigator.relative(350.0, 160.0))
        assertEquals(-170, WalkNavigator.relative(10.0, 200.0))
    }

    @Test
    fun bilanDuSoirDecocheParDefaut() {
        assertFalse(PlannerState().evening)
    }

    @Test
    fun champReconnuNeutreOuVide() {
        assertEquals(FieldStatus.Empty, fieldStatus("", null))
        assertEquals(FieldStatus.Unmatched, fieldStatus("gare de lyo", null))
        assertEquals(FieldStatus.Recognized("Gare de Lyon"), fieldStatus("gare de lyo", "Gare de Lyon"))
    }

    @Test
    fun rechercheSeulementAvecDeuxLieuxReconnus() {
        val ok = FieldStatus.Recognized("Châtelet")
        assertTrue(canSearch(ok, FieldStatus.Recognized("Nation")))
        assertFalse(canSearch(ok, FieldStatus.Unmatched))
        assertFalse(canSearch(FieldStatus.Unmatched, ok))
        assertFalse(canSearch(FieldStatus.Empty, ok))
    }

    @Test
    fun ecoloSansPositionAfficheLeMessage() {
        assertTrue(ecoloNeedsStart(fromIsHere = true, hasLocation = false, tilesKnown = true, searching = false))
        assertTrue(ecoloNeedsStart(fromIsHere = false, hasLocation = false, tilesKnown = false, searching = false))
        // Départ choisi (gare ou adresse) : les cartes À pied et À vélo restent.
        assertFalse(ecoloNeedsStart(fromIsHere = false, hasLocation = false, tilesKnown = true, searching = false))
        assertFalse(ecoloNeedsStart(fromIsHere = true, hasLocation = true, tilesKnown = true, searching = false))
        assertFalse(ecoloNeedsStart(fromIsHere = false, hasLocation = true, tilesKnown = false, searching = true))
    }
}
