package io.github.chatcarbo.carbogo.ui

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontStyle
import io.github.chatcarbo.carbogo.Address
import org.junit.Assert.assertEquals
import org.junit.Test

/** La ville, et elle seule, en italique dans les recherches. */
class CityTextTest {
    private fun italics(t: AnnotatedString) =
        t.spanStyles.filter { it.item.fontStyle == FontStyle.Italic }.map { t.text.substring(it.start, it.end) }

    @Test
    fun `ville devant l'arrêt`() {
        assertEquals(listOf("Paris"), italics(cityLabel("Paris · Rue de Lille", "Paris")))
        // La ville fait partie du nom, ou n'est pas connue.
        assertEquals(emptyList<String>(), italics(cityLabel("Lille Flandres", "Lille")))
        assertEquals(emptyList<String>(), italics(cityLabel("Chartres", "Chartres")))
        assertEquals(emptyList<String>(), italics(cityLabel("Kehl", "")))
    }

    @Test
    fun `ville d'une adresse`() {
        assertEquals(listOf("Paris"), italics(cityContext(Address("Rue de Picpus", "75012 Paris", 48.8, 2.4, city = "Paris"))))
        assertEquals(emptyList<String>(), italics(cityContext(Address("Point sur la carte", "48.8, 2.4", 48.8, 2.4))))
    }

    @Test
    fun `le champ garde son texte`() {
        val shown = cityTransformation("Paris").filter(AnnotatedString("Paris · Nation"))
        assertEquals("Paris · Nation", shown.text.text)
        assertEquals(listOf("Paris"), italics(shown.text))
    }
}
