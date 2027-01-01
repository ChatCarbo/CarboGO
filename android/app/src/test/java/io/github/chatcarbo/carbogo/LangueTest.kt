package io.github.chatcarbo.carbogo

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import io.github.chatcarbo.carbogo.ui.AboutTab
import io.github.chatcarbo.carbogo.ui.CarboGoTheme
import io.github.chatcarbo.carbogo.ui.formatDistance
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

/** Choix de la langue (demande de ChatCarbo du 31/12) : anglais ou français, sinon celle du téléphone. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "fr-rFR")
class LangueTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val app: Application = ApplicationProvider.getApplicationContext()

    private fun use(choice: LangChoice): Boolean {
        Prefs(app).lang = choice
        return Lang.apply(app)
    }

    @After
    fun `retour au francais`() {
        use(LangChoice.FR)
    }

    @Test
    fun `un telephone francais garde le francais, le choix anglais l'emporte`() {
        assertFalse(use(LangChoice.AUTO))
        assertEquals("À pied", tr("À pied", "On foot"))
        assertTrue(use(LangChoice.EN))
        assertEquals("On foot", tr("À pied", "On foot"))
        assertTrue(use(LangChoice.FR))
    }

    @Test
    @Config(qualifiers = "de-rDE")
    fun `un telephone ni francais ni anglais passe en anglais, le choix francais l'emporte`() {
        use(LangChoice.AUTO)
        assertTrue(Lang.en)
        use(LangChoice.FR)
        assertFalse(Lang.en)
    }

    @Test
    fun `les fenetres d'Android suivent la langue choisie`() {
        use(LangChoice.EN)
        assertEquals("en", Lang.wrap(app).resources.configuration.locales[0].language)
        use(LangChoice.AUTO)
        assertEquals("fr", Lang.wrap(app).resources.configuration.locales[0].language)
    }

    @Test
    fun `nombres, dates et pluriels en anglais`() {
        use(LangChoice.EN)
        assertEquals("1.7 kg", formatCo2(1700))
        assertEquals("2 L of cow fart", formatPets(36, 18.0))
        assertEquals("1.5 km", formatDistance(1500.0))
        assertEquals("5 Jan", shortDate(LocalDate.of(2027, 1, 5)))
        assertEquals("20 Dec, 4:30", Closures.untilLabel("20261220T043000"))
        assertEquals("1 km of driving avoided", Co2Equivalent.CAR_KM.text(160))
        assertEquals("Fast", SortMode.RAPIDE.label)
        assertEquals("Home", placeLabel("Maison"))
        use(LangChoice.FR)
        assertEquals("1,7 kg", formatCo2(1700))
        assertEquals("2 L de prout", formatPets(36, 18.0))
        assertEquals("1,5 km", formatDistance(1500.0))
        assertEquals("20/12 à 4 h 30", Closures.untilLabel("20261220T043000"))
        assertEquals("Maison", placeLabel("Home"))
    }

    @Test
    fun `l'ecran ouvert change de langue aussitot`() {
        rule.setContent { CarboGoTheme { Column(Modifier.verticalScroll(rememberScrollState())) { AboutTab(PlannerState()) } } }
        rule.onNodeWithText("Horaires et temps réel").assertExists()
        rule.runOnIdle { use(LangChoice.EN) }
        rule.waitForIdle()
        rule.onNodeWithText("Timetables and real time").assertExists()
        rule.onNodeWithText("Horaires et temps réel").assertDoesNotExist()
    }

    @Test
    fun `Ma position deja ecrite dans la recherche suit la langue`() {
        val vm = PlannerViewModel(app)
        vm.chooseHere(Field.FROM)
        vm.setLang(LangChoice.EN)
        assertEquals("My location", vm.state.value.fromText)
    }
}
