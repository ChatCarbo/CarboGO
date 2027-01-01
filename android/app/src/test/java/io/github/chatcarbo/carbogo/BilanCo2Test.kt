package io.github.chatcarbo.carbogo

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.chatcarbo.carbogo.ui.CarboGoTheme
import io.github.chatcarbo.carbogo.ui.Co2Screen
import io.github.chatcarbo.carbogo.ui.chartTop
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** « Mon CO₂ » : sans l'unité ludique, seulement le total et le graphe (retours du 25/12). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "fr-rFR-w400dp-h860dp-xxhdpi")
class BilanCo2Test {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private var state by mutableStateOf(PlannerState())

    private fun textes(texte: String, n: Int) = rule.onAllNodesWithText(texte).assertCountEquals(n)

    private fun images(description: String, n: Int) = rule.onAllNodesWithContentDescription(description).assertCountEquals(n)

    /** Image de l'écran, avec -Pcarbogo.captures seulement. */
    private fun capture(nom: String) {
        System.getProperty("carbogo.captures")?.let { rule.onRoot().captureRoboImage(File(it, "$nom.png").path) }
    }

    @Test
    fun defis_et_vache_avec_l_unite_ludique_seulement() {
        val mois = listOf(3100, 4200, 5600, 4000, 6300, 7400, 5200, 2100, 6800, 9600, 7900, 8400).mapIndexed { i, g -> MonthTotal(2026, i + 1, g) }
        val stats = Co2Stats(1200, 8400, 90600, mois, listOf(2025 to 20000, 2026 to 70600), mois[9], 3, listOf(mois[9], mois[11], mois[10]))
        val vm = PlannerViewModel(app)
        state = PlannerState(co2 = stats)
        rule.setContent { CarboGoTheme { Co2Screen(state, vm) } }
        textes("Succès", 0)
        textes("Compteur de prout", 0)
        textes("Classement des mois", 0)
        images("vache qui pète", 0)
        images("CO₂", 1)
        capture("co2-mois")
        state = state.copy(co2YearView = true)
        capture("co2-annee")
        state = state.copy(co2YearView = false, cowUnit = true)
        textes("Succès", 1)
        textes("Compteur de prout", 1)
        images("CO₂", 0)
        capture("co2-ludique")
    }

    @Test
    fun succes_ouvert_par_une_vieille_notification() {
        val vm = PlannerViewModel(app)
        vm.openFromNotification(Notifier.OPEN_ACHIEVEMENTS)
        assertEquals(Screen.CO2, vm.state.value.screen)
        vm.setCowUnit(true)
        vm.openFromNotification(Notifier.OPEN_ACHIEVEMENTS)
        assertEquals(Screen.ACHIEVEMENTS, vm.state.value.screen)
    }

    @Test
    fun echelle_du_graphe() {
        assertEquals(listOf(10, 200, 1000, 10_000, 20_000), listOf(0, 130, 1000, 9600, 10_001).map(::chartTop))
    }
}
