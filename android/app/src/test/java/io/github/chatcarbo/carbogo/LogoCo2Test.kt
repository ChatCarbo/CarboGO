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
import io.github.chatcarbo.carbogo.ui.AchievementsScreen
import io.github.chatcarbo.carbogo.ui.CarboGoTheme
import io.github.chatcarbo.carbogo.ui.Co2Screen
import java.io.File
import java.time.LocalDate
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** La vache ne se montre qu'avec l'unité ludique ; sinon, le nuage « CO₂ » (retour du 25/12). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w400dp-h860dp-xxhdpi")
class LogoCo2Test {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private var cowUnit by mutableStateOf(false)
    private val done = AchievementState(Achievement.PETITE_VACHE, LocalDate.of(2026, 12, 24), 1f, "1 sur 1")

    private fun compte(vaches: Int, nuages: Int) {
        rule.onAllNodesWithContentDescription("vache qui pète").assertCountEquals(vaches)
        rule.onAllNodesWithContentDescription("CO₂").assertCountEquals(nuages)
    }

    /** Image de l'écran, avec -Pcarbogo.captures seulement. */
    private fun capture(nom: String) {
        System.getProperty("carbogo.captures")?.let { rule.onRoot().captureRoboImage(File(it, "$nom.png").path) }
    }

    private fun etat() = PlannerState(cowUnit = cowUnit, achievements = listOf(done))

    @Test
    fun ecran_mon_co2() {
        val vm = PlannerViewModel(ApplicationProvider.getApplicationContext<Application>())
        rule.setContent { CarboGoTheme { Co2Screen(etat(), vm) } }
        compte(vaches = 0, nuages = 1)
        rule.onAllNodesWithText("Compteur de prout").assertCountEquals(0)
        capture("co2-nuage")
        cowUnit = true
        compte(vaches = 1, nuages = 0)
        rule.onAllNodesWithText("Compteur de prout").assertCountEquals(1)
        capture("co2-vache")
    }

    @Test
    fun succes_obtenu() {
        val vm = PlannerViewModel(ApplicationProvider.getApplicationContext<Application>())
        rule.setContent { CarboGoTheme { AchievementsScreen(etat(), vm) } }
        compte(vaches = 0, nuages = 1)
        capture("succes-nuage")
        cowUnit = true
        compte(vaches = 1, nuages = 0)
        capture("succes-vache")
    }
}
