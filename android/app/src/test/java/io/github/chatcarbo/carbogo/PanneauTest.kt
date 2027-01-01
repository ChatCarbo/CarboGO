package io.github.chatcarbo.carbogo

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import io.github.chatcarbo.carbogo.ui.CarboGoTheme
import io.github.chatcarbo.carbogo.ui.Sheet
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Panneau du bas pendant « Y aller » : le glissé doit marcher depuis tout le haut
 * du panneau, pas seulement depuis la poignée (retour du 23/12).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "fr-rFR-w400dp-h860dp-xhdpi")
class PanneauTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val sizes = ArrayList<Boolean?>()

    @Before
    fun panneau() = rule.setContent {
        CarboGoTheme {
            Box(Modifier.fillMaxSize()) {
                Sheet(0.3f, onResize = { sizes += it }, header = { Column(Modifier.testTag("haut").fillMaxWidth().height(40.dp)) { Text("24 min") } }) {
                    LazyColumn(Modifier.testTag("liste").weight(1f)) {
                        items(40) { Text("Étape $it", Modifier.height(40.dp)) }
                    }
                }
            }
        }
    }

    private fun glisse(tag: String, dy: Float) = rule.onNodeWithTag(tag).performTouchInput { swipe(center, center.copy(y = center.y + dy)) }

    @Test
    fun glisse_depuis_la_duree() {
        glisse("haut", -200f)
        glisse("haut", 200f)
        rule.runOnIdle { assertEquals(listOf<Boolean?>(true, false), sizes) }
    }

    @Test
    fun poignee_glissee_ou_touchee() {
        val poignee = rule.onNodeWithContentDescription("Agrandir ou réduire le panneau")
        poignee.performTouchInput { swipe(center, center.copy(y = center.y - 200f)) }
        poignee.performTouchInput { click() }
        rule.runOnIdle { assertEquals(listOf(true, null), sizes) }
    }

    @Test
    fun la_liste_defile_sans_changer_la_taille() {
        glisse("liste", -200f)
        rule.runOnIdle { assertEquals(emptyList<Boolean?>(), sizes) }
    }
}
