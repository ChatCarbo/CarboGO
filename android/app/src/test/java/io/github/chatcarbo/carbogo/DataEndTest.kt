package io.github.chatcarbo.carbogo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** Fin des horaires du téléphone, au passage à 2027 notamment : le dire, plutôt que « aucun trajet ». */
class DataEndTest {
    private val first = LocalDate.of(2026, 12, 21)
    private val last = LocalDate.of(2027, 1, 3)
    private val today = LocalDate.of(2026, 12, 30)

    @Test
    fun jours_couverts() {
        // Le 1er janvier est un jour comme un autre tant que les horaires le couvrent.
        assertNull(dataEndText(first, last, LocalDate.of(2027, 1, 1), today))
        assertNull(dataEndText(first, last, last, today))
        assertNull(dataEndText(null, null, today, today))
    }

    @Test
    fun date_choisie_trop_loin() {
        val t = dataEndText(first, last, last.plusDays(1), today)!!
        assertTrue(t, t.startsWith("Horaires non disponibles après le 3 janvier."))
        assertTrue(t, "choisissez une date plus proche" in t)
    }

    @Test
    fun horaires_expires() {
        val end = LocalDate.of(2026, 12, 31)
        val day = LocalDate.of(2027, 1, 2)
        val t = dataEndText(first, end, day, day)!!
        assertTrue(t, t.startsWith("Horaires non disponibles après le 31 décembre."))
        assertFalse(t, "date plus proche" in t)
        assertTrue("1er janvier" in dataEndText(first, LocalDate.of(2027, 1, 1), day, today)!!)
    }

    @Test
    fun avant_le_premier_jour() {
        assertEquals("Horaires non disponibles avant le 21 décembre.", dataEndText(first, last, first.minusDays(1), first.minusDays(1)))
    }
}
