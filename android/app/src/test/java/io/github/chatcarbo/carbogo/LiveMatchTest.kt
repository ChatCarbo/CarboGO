package io.github.chatcarbo.carbogo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** C39 : rapprochement prudent des passages temps réel. */
class LiveMatchTest {
    private val line = "IDFM:C01742"
    private val t = 1_766_000_000L

    private fun v(aimed: Long?, dest: String, expected: Long = aimed ?: t, status: String? = null, l: String = line) =
        Visit(l, dest, aimed, expected, status, null)

    @Test
    fun unSeulPassageCompatible() {
        val ok = v(t + 30, "Marne-la-Vallée Chessy", t + 150)
        assertEquals(ok, LiveMatch.match(listOf(ok), line, t, "Marne-la-Vallée Chessy"))
        // Autre ligne ou trop loin de l'heure prévue : rien.
        assertNull(LiveMatch.match(listOf(v(t, "Chessy", l = "IDFM:C01743")), line, t, "Marne-la-Vallée Chessy"))
        assertNull(LiveMatch.match(listOf(v(t + 91, "Chessy")), line, t, "Marne-la-Vallée Chessy"))
    }

    @Test
    fun trainDeSensInverseEcarte() {
        val inverse = v(t, "Saint-Germain-en-Laye", t + 600)
        assertNull(LiveMatch.match(listOf(inverse), line, t, "Boissy-Saint-Léger"))
        val bon = v(t + 60, "Boissy-Saint-Leger")
        assertEquals(bon, LiveMatch.match(listOf(inverse, bon), line, t, "Boissy-Saint-Léger"))
    }

    @Test
    fun deuxTrainsProchesMemeDestination() {
        val a = v(t, "Chessy")
        val b = v(t + 60, "Chessy")
        // Le plus proche de l'heure prévue, s'il est seul à cet écart.
        assertEquals(a, LiveMatch.match(listOf(b, a), line, t, "Marne-la-Vallée Chessy"))
        // Deux passages à égale distance : ambigu, aucun retard attribué.
        assertNull(LiveMatch.match(listOf(v(t - 30, "Chessy"), v(t + 30, "Chessy")), line, t, "Marne-la-Vallée Chessy"))
        // Un même passage reçu deux fois : un seul.
        assertEquals(a, LiveMatch.match(listOf(a, a.copy()), line, t, "Chessy"))
    }

    @Test
    fun passageSansHeurePrevueOuSupprime() {
        assertNull(LiveMatch.match(listOf(v(null, "Chessy", t)), line, t, "Chessy"))
        val supprime = v(t, "Chessy", status = "cancelled")
        assertEquals(true, LiveMatch.match(listOf(supprime), line, t, "Chessy")?.cancelled)
    }

    @Test
    fun referenceDeCourseExacte() {
        // La référence exacte l'emporte, même loin de l'heure prévue (retard affiché).
        val a = v(t, "Chessy").copy(journey = "A")
        val b = v(t + 600, "Chessy", t + 900).copy(journey = "B")
        assertEquals(b, LiveMatch.match(listOf(a, b), line, t, "Chessy", "B"))
        // Référence absente des passages : règles prudentes.
        assertEquals(a, LiveMatch.match(listOf(a, b), line, t, "Chessy", "Z"))
        // Deux passages avec la même référence : pas de certitude, règles prudentes.
        val b2 = v(t + 30, "Chessy").copy(journey = "B")
        assertEquals(a, LiveMatch.match(listOf(a, b, b2), line, t, "Chessy", "B"))
    }

    @Test
    fun destinationInconnue() {
        val x = v(t, "")
        assertEquals(x, LiveMatch.match(listOf(x), line, t, "Chessy"))
        assertEquals(x, LiveMatch.match(listOf(x), line, t, null))
        assertEquals(true, LiveMatch.sameDirection("Paris Gare de Lyon", "Gare de Lyon"))
        assertEquals(false, LiveMatch.sameDirection("Gare du Nord", "Gare de Lyon"))
    }
}
