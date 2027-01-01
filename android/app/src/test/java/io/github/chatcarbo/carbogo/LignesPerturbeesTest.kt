package io.github.chatcarbo.carbogo

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.chatcarbo.carbogo.core.LineInfo
import io.github.chatcarbo.carbogo.ui.AlertRows
import io.github.chatcarbo.carbogo.ui.AlertedLines
import io.github.chatcarbo.carbogo.ui.CarboGoTheme
import io.github.chatcarbo.carbogo.ui.LineBadge
import io.github.chatcarbo.carbogo.ui.LocalLineAlerts
import io.github.chatcarbo.carbogo.ui.badgeText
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

    /** Retour de testeur (1er janvier) : le point rouge a un nom, et chaque ligne est dans la bonne rangée. */
    @Test
    fun `les lignes interrompues et perturbées ont chacune leur rangée nommée`() {
        val metro = line(1u, "8").copy(mode = 0u, color = 0xCEADD2u, textColor = 0u)
        val rerA = line(2u, "A").copy(mode = 1u, color = 0xE2231Au)
        val rerB = line(3u, "B").copy(mode = 1u, color = 0x5291CEu)
        val alerts = mapOf(metro to Severity.DISTURBED, rerA to Severity.DISTURBED, rerB to Severity.BLOCKING)
        rule.setContent {
            CarboGoTheme {
                androidx.compose.foundation.layout.Column(Modifier.background(Color.White).padding(12.dp).width(300.dp)) {
                    AlertRows(alerts)
                    androidx.compose.foundation.layout.Spacer(Modifier.height(20.dp))
                    // Ailleurs, la pastille « i » reste à côté du nom de la ligne.
                    CompositionLocalProvider(LocalLineAlerts provides alerts.mapKeys { it.key.idx }) {
                        androidx.compose.foundation.layout.Row { listOf(metro, rerA, rerB).forEach { LineBadge(it) } }
                    }
                }
            }
        }
        System.getProperty("carbogo.captures")?.let { rule.onRoot().captureRoboImage("$it/pastilles.png") }
        val cut = rule.onNodeWithText("Interrompu").getUnclippedBoundsInRoot()
        val late = rule.onNodeWithText("Perturbé").getUnclippedBoundsInRoot()
        assertTrue("interruptions d'abord", cut.bottom <= late.top)
        val dots = rule.onAllNodes(hasContentDescription("Perturbé") or hasContentDescription("Interrompu"))
        dots.assertCountEquals(3)
        val names = rule.onAllNodesWithText(badgeText(metro))
        names.assertCountEquals(2)
        listOf(metro, rerA, rerB).forEachIndexed { i, l ->
            val name = rule.onAllNodesWithText(badgeText(l))[1].getUnclippedBoundsInRoot()
            val dot = dots[i].getUnclippedBoundsInRoot()
            assertTrue("pastille à droite du nom ${l.shortName} : $name $dot", dot.left >= name.right)
        }
    }

    private fun line(idx: UInt, name: String) = LineInfo(
        idx = idx, id = "L$idx", shortName = name, longName = "", mode = 2u, color = 0u, textColor = 0xFFFFFFu, replacement = false,
    )
}
