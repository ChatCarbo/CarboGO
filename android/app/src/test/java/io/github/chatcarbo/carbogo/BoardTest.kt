package io.github.chatcarbo.carbogo

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.chatcarbo.carbogo.core.DepartureInfo
import io.github.chatcarbo.carbogo.core.LineInfo
import io.github.chatcarbo.carbogo.core.StationInfo
import io.github.chatcarbo.carbogo.ui.BoardScreen
import io.github.chatcarbo.carbogo.ui.CarboApp
import io.github.chatcarbo.carbogo.ui.CarboGoTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.io.File

/** Horaires d'une gare, ouverts depuis la recherche. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "fr-rFR-w400dp-h860dp-xhdpi")
class BoardTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val app: Application = ApplicationProvider.getApplicationContext()

    private fun line(idx: UInt, name: String, mode: UInt) = LineInfo(idx, "l$idx", name, name, mode, 0x1F6B35u, 0xFFFFFFu, false, "", false)
    private val lines = listOf(line(1u, "10", 0u), line(2u, "2", 0u), line(3u, "56", 4u), line(4u, "A", 1u)).associateBy { it.idx }
    private val nation = StationInfo(7u, "Nation", 48.8484, 2.3960, true, listOf(1u, 2u, 3u, 4u), "Nation", "Paris")

    private fun dep(line: UInt, direction: UInt, at: Int) = DepartureInfo(line, 0u, 0u, 0, 0u, 7u, direction, at.toUInt(), 0uL)

    private fun capture(name: String) {
        System.getProperty("carbogo.captures")?.let { rule.onRoot().captureRoboImage(File(it, "$name.png").path) }
    }

    @Test
    fun `une ligne par direction, trois départs, le bus à la fin`() {
        val rows = boardRows(
            listOf(dep(3u, 9u, 601), dep(1u, 9u, 605), dep(2u, 8u, 612), dep(2u, 9u, 610), dep(4u, 9u, 602)) +
                listOf(640, 620, 620, 630).map { dep(2u, 9u, it) },
            lines,
        )
        assertEquals(listOf(2u, 2u, 1u, 4u, 3u), rows.map { it.line })
        // Deux courses à la même minute ne font qu'un départ.
        assertEquals(listOf(610, 620, 630), rows.first().departs)
    }

    @Test
    fun `départs lointains repliés, ou montrés s'il n'y a rien avant`() {
        val vm = PlannerViewModel(app)
        val later = listOf(BoardRow(4u, 9u, listOf(1452, 1470)))
        val s = PlannerState(lines = lines, closedStations = setOf(7u))
        val b = StationBoard(nation, now = 600, soon = listOf(BoardRow(2u, 9u, listOf(604, 610, 616))), later = later, loading = false)
        val shown = androidx.compose.runtime.mutableStateOf(b)
        rule.setContent { CarboGoTheme { BoardScreen(s.copy(board = shown.value), vm) } }
        rule.onNodeWithText("4 min").assertIsDisplayed()
        rule.onNodeWithText("10:10 · 10:16").assertIsDisplayed()
        rule.onNodeWithText("Gare non desservie en ce moment, d'après l'info trafic.").assertIsDisplayed()
        rule.onNodeWithText("0:12 (+1 j)").assertDoesNotExist()
        rule.onNodeWithText("Voir les départs plus tard").performClick()
        rule.onNodeWithText("0:12 (+1 j)").assertIsDisplayed()
        shown.value = b.copy(station = nation.copy(idx = 8u), soon = emptyList())
        rule.onNodeWithText("Aucun départ dans les deux heures.").assertIsDisplayed()
        rule.onNodeWithText("0:12 (+1 j)").assertIsDisplayed()
        shown.value = b.copy(soon = emptyList(), later = emptyList())
        rule.onNodeWithText("Aucun départ dans les prochaines 24 heures.").assertIsDisplayed()
    }

    @Test
    fun `depuis la recherche, avec les vrais horaires, puis retour à la saisie`() {
        assumeTrue("paquets absents de out/", CarboData.available(app).any { it.id == CarboData.BASE })
        Prefs(app).regions = setOf(CarboData.IDFM)
        Prefs(app).offlineMap = false
        val vm = PlannerViewModel(app)
        val s = { vm.state.value }
        rule.setContent { CompositionLocalProvider(LocalInspectionMode provides true) { CarboGoTheme { CarboApp(vm) } } }
        fun waitFor(what: String, cond: () -> Boolean) {
            val end = System.currentTimeMillis() + 60_000
            while (!cond()) {
                if (System.currentTimeMillis() > end) throw AssertionError("délai dépassé : $what")
                ShadowLooper.idleMainLooper()
                Thread.sleep(20)
            }
            rule.waitForIdle()
        }
        waitFor("chargement") { !s().loading && !s().dataBusy && s().dataNote != null }
        vm.startSearch(Field.TO)
        vm.edit(Field.TO, "Nation")
        waitFor("Nation") { s().suggestions.isNotEmpty() }
        capture("16-recherche-horaires")
        rule.onNodeWithContentDescription("Horaires de Nation").performClick()
        waitFor("départs") { s().board?.loading == false }
        assertEquals(Screen.BOARD, s().screen)
        val rows = s().board!!.let { it.soon + it.later }
        val names = rows.mapNotNull { s().lines[it.line]?.shortName }.toSet()
        assertTrue("métros et RER de Nation dans les 24 h : $names", names.containsAll(listOf("1", "2", "6", "9", "A")))
        assertTrue(rows.all { r -> r.departs.size <= 3 && r.departs.all { it >= s().board!!.now } })
        capture("17-horaires-gare")

        rule.onNodeWithContentDescription("Retour").performClick()
        rule.waitForIdle()
        assertEquals(Screen.SEARCH to "Nation", s().screen to s().toText)
        assertNull(s().board)
        rule.onNodeWithContentDescription("Horaires de Nation").performClick()
        waitFor("départs") { s().board?.loading == false }
        rule.onNodeWithText("Aller à cette gare").performClick()
        rule.waitForIdle()
        // Sans localisation, l'arrivée est la gare et il reste à choisir le départ.
        assertEquals("Nation", (s().to as Endpoint.At).station.name)
        assertEquals(Screen.SEARCH to Field.FROM, s().screen to s().editing)
    }
}
