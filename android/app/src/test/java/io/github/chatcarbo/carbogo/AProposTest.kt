package io.github.chatcarbo.carbogo

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.chatcarbo.carbogo.ui.AboutTab
import io.github.chatcarbo.carbogo.ui.CarboGoTheme
import io.github.chatcarbo.carbogo.ui.Licence
import io.github.chatcarbo.carbogo.ui.Meadow
import io.github.chatcarbo.carbogo.ui.aboutSources
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Sources et licences de l'onglet « À propos », repliées par thème (demande de ChatCarbo du 25/12). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "fr-rFR-w400dp-h1300dp-xhdpi")
class AProposTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val state = PlannerState(
        dataVersion = "20261221-14",
        crowdPeriod = "2026-01-01/2026-06-30",
        attribution = listOf(
            "Île-de-France Mobilités, Licence Mobilités",
            "SNCF, ODbL",
            "Chinon, Vienne et Loire (CVL Mobilité), Licence Ouverte 2.0",
            "Région Centre-Val de Loire (JVMalin), ODbL",
            "SYTRAL Mobilités (TCL), Licence Mobilités",
        ),
    )

    private fun items(s: PlannerState = state) = aboutSources(s).flatMap { it.items }.associateBy { it.title }

    private fun capture(name: String) {
        System.getProperty("carbogo.captures")?.let { rule.onRoot().captureRoboImage(File(it, "$name.png").path) }
    }

    @Test
    fun `la Licence Mobilites garde le lien vers la base et vers son texte`() {
        val timetables = items().getValue("Horaires d'Île-de-France")
        val live = items().getValue("Temps réel et info trafic")
        assertEquals("https://transport.data.gouv.fr/datasets/reseau-urbain-et-interurbain-dile-de-france-mobilites", timetables.link?.second)
        assertEquals("https://prim.iledefrance-mobilites.fr", live.link?.second)
        for (i in listOf(timetables, live)) assertEquals(listOf(Licence.MOBILITES), i.licences)
    }

    @Test
    fun `chaque reseau des regions garde sa licence`() {
        val regions = items().getValue("Réseaux des régions")
        assertEquals(listOf(Licence.MOBILITES, Licence.ODBL, Licence.OUVERTE), regions.licences)
        assertEquals("Chinon, Vienne et Loire (CVL Mobilité)" to "Licence Ouverte 2.0", regions.networks.first().let { it.name to it.licence })
        assertEquals(3, regions.networks.size)
        assertEquals(listOf(Licence.ODBL), items().getValue("Trains").licences)
        // Seule l'Île-de-France installée : ni trains ni régions à citer.
        val alone = items(PlannerState(attribution = state.attribution.take(1)))
        assertEquals(setOf(false), setOf("Trains" in alone, "Réseaux des régions" in alone))
    }

    @Test
    fun `les themes sont fermes puis s'ouvrent au toucher`() {
        rule.setContent {
            CarboGoTheme {
                Column(
                    Modifier.background(Meadow).verticalScroll(rememberScrollState()).padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) { AboutTab(state) }
            }
        }
        rule.onNodeWithText("Affluence estimée").assertDoesNotExist()
        capture("a-propos-ferme")
        rule.onNodeWithText("Horaires et temps réel").performScrollTo().performClick()
        rule.onNodeWithText("Affluence estimée").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Région Centre-Val de Loire (JVMalin)").assertDoesNotExist()
        rule.onNodeWithText("Voir les 3 réseaux").performScrollTo().performClick()
        rule.onNodeWithText("Région Centre-Val de Loire (JVMalin)").performScrollTo().assertIsDisplayed()
        capture("a-propos-ouvert")
        rule.onNodeWithText("Horaires et temps réel").performScrollTo().performClick()
        rule.onNodeWithText("Affluence estimée").assertDoesNotExist()
    }
}
