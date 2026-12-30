package io.github.chatcarbo.carbogo

import io.github.chatcarbo.carbogo.ui.timeLeft
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** « Y aller » qui passe minuit affichait « dans 24 h 03 » au lieu de 3 min (29/12). */
class ApresMinuitTest {
    private val day = LocalDateTime.of(2026, 12, 28, 0, 0)
    private val epochDay = day.toLocalDate().toEpochDay()

    /** Ce que « Y aller » affiche pour un trajet du 28/12 qui arrive à 0 h 08 (1448). */
    private fun left(now: LocalDateTime) = timeLeft(1448, minutesSince(epochDay, now))

    @Test
    fun `le temps restant continue apres minuit`() {
        assertEquals("dans 18 min", left(day.withHour(23).withMinute(50)))
        assertEquals("dans 8 min", left(day.plusDays(1)))
        assertEquals("dans 3 min", left(day.plusDays(1).withMinute(5)))
        assertNull(left(day.plusDays(1).withMinute(8)))
    }

    @Test
    fun `un trajet du lendemain, la veille puis le jour meme`() {
        assertEquals(-60, minutesSince(epochDay, day.minusHours(1)))
        assertEquals(485, minutesSince(epochDay, day.withHour(8).withMinute(5)))
        assertNull("plus de 24 h", timeLeft(1448, -60))
    }
}
