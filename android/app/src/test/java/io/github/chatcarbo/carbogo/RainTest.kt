package io.github.chatcarbo.carbogo

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.chatcarbo.carbogo.core.LatLon
import io.github.chatcarbo.carbogo.core.LegInfo
import io.github.chatcarbo.carbogo.core.LegType
import io.github.chatcarbo.carbogo.core.LineInfo
import io.github.chatcarbo.carbogo.core.PlanInfo
import io.github.chatcarbo.carbogo.ui.CarboGoTheme
import io.github.chatcarbo.carbogo.ui.DetailHeader
import io.github.chatcarbo.carbogo.ui.DetailSheet
import io.github.chatcarbo.carbogo.ui.PrefsScreen
import io.github.chatcarbo.carbogo.ui.ResultsSheet
import io.github.chatcarbo.carbogo.ui.rainNotice
import io.github.chatcarbo.carbogo.ui.tripNotices
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.time.ZoneOffset

/** Pluie probable sur les parties dehors d'un trajet (Open-Meteo). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w400dp-h860dp-xhdpi")
class RainTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val day = LocalDate.of(2026, 12, 27)
    private val paris = RainCell(489, 24)
    private val metro = LineInfo(1u, "l1", "6", "6", 0u, 0x83DC73u, 0u, false, "", false)

    private fun leg(kind: LegType, depart: Int, arrive: Int, line: UInt? = null) = LegInfo(
        kind, line, 10u, 11u, null, depart.toUInt(), arrive.toUInt(), 3u,
        listOf(LatLon(48.86, 2.35), LatLon(48.861, 2.351)), emptyList(), emptyList(), 0u, 0u,
    )

    private fun plan(vararg legs: LegInfo) = PlanInfo(legs.first().depart, legs.last().arrive, 0u, legs.toList(), 40u, 1000u, 960u)

    /** À pied 8:36 → 8:41, métro, puis à pied 9:02 → 9:06. */
    private val trip = plan(leg(LegType.WALK, 516, 521), leg(LegType.RIDE, 521, 542, 1u), leg(LegType.WALK, 542, 546))

    /** Quarts d'heure pluvieux, donnés par leur début en minutes depuis minuit. */
    private fun wet(on: LocalDate, vararg starts: Int): Map<RainCell, Set<Long>> =
        mapOf(paris to starts.map { on.atStartOfDay(PARIS).plusMinutes(it.toLong()).toEpochSecond() / 900 }.toSet())

    private fun capture(name: String) {
        System.getProperty("carbogo.captures")?.let { rule.onRoot().captureRoboImage(File(it, "$name.png").path) }
    }

    @Test
    fun `seules les parties dehors comptent`() {
        assertNull(rainOn(trip, day, PARIS, emptyMap()))
        // Il pleut pendant le métro, de 8:45 à 9:00 : rien à dire.
        assertNull(rainOn(trip, day, PARIS, wet(day, 525)))
        assertEquals(RainSpell(542, 4, atStart = false, atEnd = true), rainOn(trip, day, PARIS, wet(day, 540)))
        assertEquals(RainSpell(516, 5, atStart = true, atEnd = false), rainOn(trip, day, PARIS, wet(day, 510)))
        assertEquals(RainSpell(516, 9, atStart = false, atEnd = false), rainOn(trip, day, PARIS, wet(day, 510, 540)))
        // La veille ou ailleurs : rien.
        assertNull(rainOn(trip, day, PARIS, wet(day.minusDays(1), 540)))
        assertNull(rainOn(trip, day, PARIS, mapOf(RainCell(436, 14) to wet(day, 540).getValue(paris))))
        // Un trajet entier à vélo : l'heure de la pluie, pas « au départ ».
        val bike = plan(leg(LegType.BIKE, 520, 560))
        assertEquals(RainSpell(540, 15, atStart = false, atEnd = false), rainOn(bike, day, PARIS, wet(day, 540)))
        // Une seule minute sous la pluie : rien.
        assertNull(rainOn(plan(leg(LegType.WALK, 530, 541)), day, PARIS, wet(day, 540)))
    }

    @Test
    fun `apres minuit, le lendemain`() {
        val late = plan(leg(LegType.WALK, 1445, 1455))
        assertEquals(10, rainOn(late, day, PARIS, wet(day.plusDays(1), 0))?.minutes)
    }

    @Test
    fun `l'averse improbable ou trop faible est ignoree`() {
        val h9 = day.atTime(9, 0).toEpochSecond(ZoneOffset.UTC)
        fun place(mm: String, percent: String) = """{"latitude":48.9,"longitude":2.4,
            "minutely_15":{"time":[${h9 - 900},$h9,${h9 + 900}],"precipitation":$mm},
            "hourly":{"time":[$h9,${h9 + 3600}],"precipitation_probability":$percent}}"""
        // La valeur de 9:00 couvre de 8:45 à 9:00, celle de 9:15 dépend de la probabilité de 10:00.
        assertEquals(listOf(setOf(h9 / 900 - 1)), Rain.parse(place("[0.0,0.3,0.4]", "[80,20]")))
        assertEquals(listOf(emptySet<Long>()), Rain.parse(place("[0.0,0.05,null]", "[80,90]")))
        assertEquals(listOf(emptySet<Long>()), Rain.parse(place("[0.5,0.5,0.5]", "[null,null]")))
        assertEquals(2, Rain.parse("[${place("[0,0,0]", "[0,0]")},${place("[1,1,1]", "[90,90]")}]").size)
    }

    private class Answer(url: String, private val code: Int, private val body: String) : HttpURLConnection(URL(url)) {
        override fun connect() = Unit
        override fun disconnect() = Unit
        override fun usingProxy() = false
        override fun getResponseCode() = code
        override fun getInputStream(): InputStream = ByteArrayInputStream(body.toByteArray())
    }

    @Test
    fun `une demande par secteur et par demi-heure, sans position precise`() {
        val asked = ArrayList<String>()
        var clock = 0L
        var code = 500
        val body = """{"minutely_15":{"time":[900],"precipitation":[1.0]},"hourly":{"time":[3600],"precipitation_probability":[90]}}"""
        val rain = Rain({ asked += it; Answer(it, code, body) }, { clock })
        // Une panne ne s'affiche pas et n'est pas retenue.
        assertTrue(rain.at(setOf(paris)).isEmpty())
        code = 200
        assertEquals(mapOf(paris to setOf(0L)), rain.at(setOf(paris)))
        rain.at(setOf(paris))
        assertEquals(2, asked.size)
        assertTrue(asked.last().contains("latitude=48.9&longitude=2.4&"))
        clock += 31 * 60_000
        rain.at(setOf(paris))
        assertEquals(3, asked.size)
        assertTrue(Rain({ throw IOException() }).at(setOf(paris)).isEmpty())
        assertEquals(setOf(paris), rainCells(listOf(trip)))
    }

    @Test
    fun `un avertissement dans la liste, la duree dans le detail`() {
        val today = LocalDate.now(PARIS)
        val s = PlannerState(
            loading = false, lines = mapOf(1u to metro), plans = listOf(trip), navigoKnown = false, dayOffset = 1, minutes = 516,
            rain = wet(today.plusDays(1), 540), screen = Screen.RESULTS,
        )
        assertEquals(listOf("Pluie probable à l'arrivée"), tripNotices(trip, s, { null }).map { it.text })
        assertEquals("Pluie probable vers 9:00", rainNotice(plan(leg(LegType.BIKE, 520, 560)), s)?.text)
        assertNull(rainNotice(trip, s.copy(rain = emptyMap())))
        val vm = PlannerViewModel(ApplicationProvider.getApplicationContext<Application>())
        var detail by mutableStateOf(false)
        rule.setContent {
            CarboGoTheme {
                Column(Modifier.fillMaxSize()) {
                    if (detail) { DetailHeader(s, vm); DetailSheet(s, vm) {} } else ResultsSheet(s, vm)
                }
            }
        }
        rule.onNodeWithText("Pluie probable à l'arrivée").assertIsDisplayed()
        capture("16-pluie-liste")
        detail = true
        rule.onNodeWithText("Pluie probable à l'arrivée : 4 min dehors").assertIsDisplayed()
        capture("17-pluie-detail")
    }

    @Test
    fun `la meteo se coupe dans les reglages`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = PlannerViewModel(app)
        assertTrue(vm.state.value.rainOn)
        rule.setContent { CarboGoTheme { PrefsScreen(vm.state.value, vm) } }
        rule.onNodeWithText("Pluie signalée sur les trajets").assertIsDisplayed()
        rule.onNodeWithText("Météo").performClick()
        rule.onNodeWithText("Open-Meteo reçoit", substring = true).assertExists()
        capture("18-reglages-meteo")
        vm.setRain(false)
        assertFalse(vm.state.value.rainOn || Prefs(app).rain)
    }
}
