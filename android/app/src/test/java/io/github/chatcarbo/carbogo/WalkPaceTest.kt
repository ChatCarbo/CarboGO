package io.github.chatcarbo.carbogo

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.chatcarbo.carbogo.ui.CarboGoTheme
import io.github.chatcarbo.carbogo.ui.PrefsScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Allure de marche réglable (28/12). L'effet sur les trajets est vérifié dans [PlannerTest]. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "fr-rFR-w400dp-h860dp-xhdpi")
class WalkPaceTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `minutes a pied selon l'allure`() {
        // 750 m à vol d'oiseau, 975 m de rues.
        assertEquals(listOf(17, 13, 11), WalkPace.entries.map { it.minutes(750.0) })
        assertNull(WalkPace.of("AUTRE"))
    }

    @Test
    fun `l'allure se choisit dans les reglages et reste`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = PlannerViewModel(app)
        rule.setContent { CarboGoTheme { PrefsScreen(vm.state.collectAsState().value, vm) } }
        rule.onNodeWithText("Normale, 4,5 km/h").assertIsDisplayed()
        rule.onNodeWithText("Marche").performClick()
        rule.onNodeWithText("Lente").performClick()
        rule.onNodeWithText("Lente, 3,5 km/h").assertIsDisplayed()
        System.getProperty("carbogo.captures")?.let { rule.onRoot().captureRoboImage(File(it, "19-reglages-marche.png").path) }
        assertEquals(WalkPace.LENTE, PlannerViewModel(app).state.value.walkPace)
    }
}
