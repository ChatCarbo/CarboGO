package io.github.chatcarbo.carbogo

import org.junit.Assert.assertEquals
import org.junit.Test

/** Calculs du suivi (« Y aller ») qui ne demandent ni téléphone ni horaires. */
class SuiviGeometrieTest {
    @Test
    fun `écart entre deux caps par le plus court chemin`() {
        assertEquals(20f, angleDiff(350f, 10f), 0.01f)
        assertEquals(20f, angleDiff(10f, 350f), 0.01f)
        assertEquals(180f, angleDiff(0f, 180f), 0.01f)
        assertEquals(0f, angleDiff(90f, 90f), 0.01f)
    }

    @Test
    fun `distance au tracé, au milieu et après le bout`() {
        // Un tracé plein est, à la latitude de Paris : 0,01° de longitude fait environ 733 m.
        val path = listOf(GeoPoint(48.85, 2.34), GeoPoint(48.85, 2.35))
        assertEquals(0.0, distanceToPath(GeoPoint(48.85, 2.345), path), 0.5)
        assertEquals(110.5, distanceToPath(GeoPoint(48.851, 2.345), path), 1.0)
        assertEquals(732.0, distanceToPath(GeoPoint(48.85, 2.36), path), 3.0)
        assertEquals(110.5, distanceToPath(GeoPoint(48.851, 2.34), path.take(1)), 1.0)
    }
}
