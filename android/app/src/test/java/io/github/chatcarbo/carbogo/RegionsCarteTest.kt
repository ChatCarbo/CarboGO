package io.github.chatcarbo.carbogo

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import io.github.chatcarbo.carbogo.ui.CarboGoTheme
import io.github.chatcarbo.carbogo.ui.MapRegionPrefs
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Réglages, régions entières : le bouton touché reste sous le doigt et sur sa région (retour du 25/12). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "fr-rFR-w400dp-h1200dp-xhdpi")
class RegionsCarteTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun ajouter_une_region_ne_deplace_pas_la_liste() {
        val regions = MapRegion.load(ApplicationProvider.getApplicationContext())
        var state by mutableStateOf(PlannerState(mapRegions = regions, mapChosen = setOf("cor")))
        rule.setContent {
            CarboGoTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    MapRegionPrefs(
                        state,
                        onAdd = { state = state.copy(mapChosen = state.mapChosen + it, offlineProgress = 0) },
                        onRemove = { state = state.copy(mapChosen = state.mapChosen - it, offlineProgress = null) },
                    )
                }
            }
        }
        // Liste fermée : seulement ce qui est gardé.
        rule.onNodeWithContentDescription("Retirer Corse").assertExists()
        rule.onNodeWithText("Occitanie").assertDoesNotExist()
        rule.onNodeWithText("Garder une région entière…").performClick()

        val places = { regions.map { rule.onNodeWithText(it.name).getUnclippedBoundsInRoot().top } }
        val before = places()
        assertEquals("ordre alphabétique, gardées ou non", before.sorted(), before)
        val button = rule.onNodeWithContentDescription("Ajouter Occitanie").getUnclippedBoundsInRoot().top
        rule.onNodeWithContentDescription("Ajouter Occitanie").performClick()
        assertEquals(setOf("cor", "occ"), state.mapChosen)
        assertEquals(before, places())
        assertEquals(button, rule.onNodeWithContentDescription("Arrêter Occitanie").getUnclippedBoundsInRoot().top)

        rule.onNodeWithContentDescription("Arrêter Occitanie").performClick()
        assertEquals(before, places())
        rule.onNodeWithContentDescription("Ajouter Occitanie").assertExists()
        rule.onNodeWithText("Masquer les autres régions").performClick()
        rule.onNodeWithText("Occitanie").assertDoesNotExist()
        rule.onNodeWithText("Corse").assertExists()
    }
}
