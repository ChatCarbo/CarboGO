package io.github.chatcarbo.carbogo

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import io.github.chatcarbo.carbogo.core.LineInfo
import io.github.chatcarbo.carbogo.ui.AlertedLines
import io.github.chatcarbo.carbogo.ui.CarboGoTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Ligne « Trafic » de l'accueil : « +8 » reste entier quand la place manque. Vraies largeurs de texte. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "fr-rFR-w400dp-h860dp-xhdpi")
class LignesPerturbeesTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `le nombre d'autres lignes perturbées tient sur une rangée`() {
        val lines = (1..6).map { line(it.toUInt(), "RER $it") }
        rule.setContent {
            CarboGoTheme { AlertedLines(lines, 14, Modifier.width(190.dp)) }
        }
        val counters = (0..6).filter { n -> runCatching { rule.onNodeWithText("+${14 - n}").assertExists() }.isSuccess }
        assertEquals("un seul compteur", 1, counters.size)
        assertTrue("des pastilles laissent la place", counters.first() in 1..5)
        val box = rule.onNodeWithText("+${14 - counters.first()}").getUnclippedBoundsInRoot()
        assertTrue("dans la largeur : $box", box.right <= 190.dp)
        assertTrue("sur une ligne : $box", box.bottom - box.top < 28.dp)
    }

    private fun line(idx: UInt, name: String) = LineInfo(
        idx = idx, id = "L$idx", shortName = name, longName = "", mode = 2u, color = 0u, textColor = 0xFFFFFFu, replacement = false,
    )
}
