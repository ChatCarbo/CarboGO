package io.github.chatcarbo.carbogo

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.chatcarbo.carbogo.ui.CarboGoTheme
import io.github.chatcarbo.carbogo.ui.GoButton
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** « Y aller » sans localisation : une explication, pas un bouton qui ne fait rien (23/12). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class YAllerTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private var permitted by mutableStateOf(false)
    private var departs = 0
    private var demandes = 0

    @Before
    fun bouton() = rule.setContent {
        CarboGoTheme { Column { GoButton(permitted, { permitted }, { demandes++; permitted = true }) { departs++ } } }
    }

    private fun message() = rule.onNodeWithText("Activez la localisation pour suivre le trajet", substring = true)

    @Test
    fun sans_localisation_le_dit_puis_part_une_fois_autorisee() {
        message().assertDoesNotExist()
        rule.onNodeWithText("Y aller").performClick()
        message().assertIsDisplayed()
        assertEquals(0, departs)

        rule.onNodeWithText("Activer la localisation").performClick()
        message().assertDoesNotExist()
        rule.onNodeWithText("Y aller").performClick()
        rule.runOnIdle { assertEquals(listOf(1, 1), listOf(demandes, departs)) }
    }

    @Test
    fun avec_localisation_part_tout_de_suite() {
        permitted = true
        rule.onNodeWithText("Y aller").performClick()
        message().assertDoesNotExist()
        rule.runOnIdle { assertEquals(1, departs) }
    }
}
