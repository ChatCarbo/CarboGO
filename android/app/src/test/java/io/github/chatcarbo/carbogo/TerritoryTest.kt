package io.github.chatcarbo.carbogo

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** L'heure de l'app est celle du lieu de départ. */
class TerritoryTest {
    private val reunion = GeoPoint(-20.8823, 55.4504)

    @After
    fun paris() = Territory.restore(null)

    @Test
    fun heure_du_territoire() {
        val zones = mapOf(
            GeoPoint(48.8566, 2.3522) to "Europe/Paris",
            GeoPoint(41.9264, 8.7369) to "Europe/Paris",
            reunion to "Indian/Reunion",
            GeoPoint(14.6037, -61.0732) to "America/Martinique",
            GeoPoint(16.2411, -61.5331) to "America/Guadeloupe",
            GeoPoint(4.9372, -52.3260) to "America/Cayenne",
            GeoPoint(-12.7806, 45.2279) to "Indian/Mayotte",
            GeoPoint(-22.2758, 166.4580) to "Pacific/Noumea",
        )
        zones.forEach { (p, z) -> assertEquals(z, Territory.zoneAt(p).id) }
    }

    @Test
    fun suit_le_depart() {
        assertEquals(PARIS, LOCAL_ZONE)
        assertTrue(Territory.follow(reunion))
        assertFalse(Territory.follow(reunion))
        assertEquals("Indian/Reunion", LOCAL_ZONE.id)
        Territory.restore("America/Martinique")
        assertEquals("America/Martinique", LOCAL_ZONE.id)
        // Réglage abîmé ou d'une autre version : Paris.
        Territory.restore("Mars/Olympe")
        assertEquals(PARIS, LOCAL_ZONE)
    }
}
