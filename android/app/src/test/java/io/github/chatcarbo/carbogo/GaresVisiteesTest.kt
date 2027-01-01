package io.github.chatcarbo.carbogo

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.chatcarbo.carbogo.ui.CarboGoTheme
import io.github.chatcarbo.carbogo.ui.Co2Screen
import io.github.chatcarbo.carbogo.ui.VisitedScreen
import java.io.File
import java.time.LocalDate
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Collection des gares visitées : une liste cochée, sans succès ni points (demande du 28/12). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "fr-rFR-w400dp-h860dp-xxhdpi")
class GaresVisiteesTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val day = LocalDate.of(2026, 12, 28).toEpochDay()

    private fun gare(id: String, city: String, name: String, day: Long) = VisitedStation(listOf(id), "$city · $name", city, day)

    private fun capture(nom: String) {
        System.getProperty("carbogo.captures")?.let { rule.onRoot().captureRoboImage(File(it, "$nom.png").path) }
    }

    @Test
    fun une_gare_compte_une_fois_a_sa_premiere_date() {
        val log = VisitedLog(app)
        val nation = VisitedStation(listOf("a", "b"), "Paris · Nation", "Paris", day)
        assertEquals(1, log.add(listOf(nation, nation)))
        // Reconnue par une seule de ses zones ; une date plus ancienne (import) l'emporte.
        assertEquals(0, log.add(listOf(nation.copy(areas = listOf("b"), day = day + 3))))
        assertEquals(day, log.all().single().day)
        assertEquals(0, log.add(listOf(nation.copy(areas = listOf("b"), day = day - 3))))
        assertEquals(day - 3, log.all().single().day)
        assertEquals(1, log.add(listOf(gare("c", "Paris", "Bastille", day))))
        assertEquals(listOf("Paris · Bastille", "Paris · Nation"), VisitedLog(app).all().map { it.label })
        val saved = log.exportJson()
        log.clear()
        assertEquals(2, log.merge(saved))
        assertEquals(listOf("Paris · Bastille", "Paris · Nation"), log.all().map { it.label })
    }

    @Test
    fun fichier_abime_ignore() {
        val log = VisitedLog(app)
        assertEquals(0, log.merge(JSONArray("""[1, {}, {"areas":[],"label":"X","day":1}, {"areas":["a"],"label":"X","day":99999999999}]""")))
        app.getSharedPreferences("carbogo_gares", 0).edit().putString("stations", "{").commit()
        assertTrue(log.all().isEmpty())
    }

    @Test
    fun liste_ouverte_depuis_mon_co2_puis_effacee() {
        val log = VisitedLog(app)
        log.add(
            listOf(
                gare("1", "Orléans", "Gare d'Orléans", day - 40), gare("2", "Paris", "Gare d'Austerlitz", day - 40),
                gare("3", "Lille", "Lille Flandres", day - 12).copy(label = "Lille Flandres"), gare("4", "Paris", "Nation", day - 2),
                gare("5", "Puteaux", "La Défense", day - 2), gare("6", "Antony", "Antony", day).copy(label = "Antony"),
            ),
        )
        val vm = PlannerViewModel(app)
        vm.openCo2()
        rule.setContent {
            CarboGoTheme {
                val s by vm.state.collectAsState()
                if (s.screen == Screen.VISITED) VisitedScreen(s, vm) else Co2Screen(s, vm)
            }
        }
        capture("co2-gares")
        rule.onNodeWithText("Gares visitées").performScrollTo().performClick()
        rule.onNodeWithText("6 gares et stations").assertIsDisplayed()
        rule.onNodeWithText("Paris · Nation").assertIsDisplayed()
        capture("gares-visitees")
        rule.onNodeWithText("Effacer la liste").performClick()
        rule.onNodeWithText("Effacer").performClick()
        rule.onNodeWithText("Paris · Nation").assertDoesNotExist()
        capture("gares-visitees-vide")
        assertTrue(log.all().isEmpty())
        vm.back()
        assertEquals(Screen.CO2, vm.state.value.screen)
    }
}
