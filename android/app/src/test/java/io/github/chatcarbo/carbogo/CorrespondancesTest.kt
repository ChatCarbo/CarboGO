package io.github.chatcarbo.carbogo

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.chatcarbo.carbogo.TightChange.Risk
import io.github.chatcarbo.carbogo.core.ChangeInfo
import io.github.chatcarbo.carbogo.core.ExitInfo
import io.github.chatcarbo.carbogo.core.LegInfo
import io.github.chatcarbo.carbogo.core.LegType
import io.github.chatcarbo.carbogo.core.LineInfo
import io.github.chatcarbo.carbogo.core.PlanInfo
import io.github.chatcarbo.carbogo.core.StationInfo
import io.github.chatcarbo.carbogo.ui.CarboGoTheme
import io.github.chatcarbo.carbogo.ui.DetailHeader
import io.github.chatcarbo.carbogo.ui.DetailSheet
import io.github.chatcarbo.carbogo.ui.GuideBanner
import io.github.chatcarbo.carbogo.ui.ResultsSheet
import io.github.chatcarbo.carbogo.ui.tripNotices
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Correspondance serrée : dite seulement quand la rater fait attendre (V2.5). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "fr-rFR-w400dp-h860dp-xhdpi")
class CorrespondancesTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val rer = LineInfo(1u, "l1", "C", "RER C", 1u, 0xFFCD00u, 0u, false, "", false)
    private val ter = LineInfo(2u, "l2", "TER", "Paris - Orléans", 6u, 0x0088CEu, 0xFFFFFFu, false, "TER", false)
    private val lines = listOf(rer, ter).associateBy { it.idx }
    private val names = mapOf(10u to "Austerlitz", 11u to "Juvisy", 12u to "Étampes")

    private fun ride(line: UInt, from: UInt, to: UInt, depart: Int, arrive: Int, change: ChangeInfo? = null) = LegInfo(
        LegType.RIDE, line, from, to, null, depart.toUInt(), arrive.toUInt(), 1u,
        emptyList(), listOf(from, to), listOf(depart.toUInt(), arrive.toUInt()), 0u, 0u, change = change,
    )

    /** Descente à 8 h 20, départ à 8 h 25 par défaut, et le suivant arrive [loss] minutes plus tard. */
    private fun plan(depart: Int = 505, needed: Int = 5, loss: Int? = 47): PlanInfo {
        val change = ChangeInfo(needed.toUInt(), loss?.let { (depart + it).toUInt() }, loss?.let { (depart + 25 + it).toUInt() })
        val legs = listOf(ride(1u, 10u, 11u, 480, 500), ride(2u, 11u, 12u, depart, depart + 25, change))
        return PlanInfo(480u, legs.last().arrive, 1u, legs, 40u, 1000u, 960u)
    }

    private fun tight(p: PlanInfo, first: Int = 0, second: Int = 0) =
        Changes.of(p.legs) { if (it.line == 1u) first else second }.singleOrNull()?.let { it.risk to it.detail }

    @Test
    fun `serree seulement si la rater fait attendre`() {
        assertEquals(Risk.TIGHT to "5 min pour changer. Suivant à 9:12", tight(plan()))
        assertEquals(Risk.TIGHT to "7 min pour changer. Suivant à 9:14", tight(plan(depart = 507)))
        assertEquals(null, tight(plan(depart = 508)))
        // Dans le métro, le suivant passe tout de suite.
        assertEquals(null, tight(plan(loss = 3)))
        assertEquals(null, tight(plan(loss = 19)))
        assertEquals(Risk.TIGHT to "5 min pour changer. Rien d'autre dans les 2 h", tight(plan(loss = null)))
    }

    @Test
    fun `les retards annonces changent l'avis`() {
        assertEquals(Risk.RISKY to "3 min pour changer. Suivant à 9:12", tight(plan(), first = 2))
        assertEquals(Risk.LOST to "Suivant à 9:12", tight(plan(), first = 6))
        // Le suivant est raté aussi : on ne l'annonce pas.
        assertEquals(Risk.LOST to "", tight(plan(loss = 20), first = 30))
        // Menacée, elle est dite même quand le suivant passe plus tôt, sauf s'il suit de près.
        assertEquals(Risk.RISKY to "3 min pour changer. Suivant à 8:37", tight(plan(loss = 12), first = 2))
        assertEquals(null, tight(plan(loss = 8), first = 6))
        // Le second a du retard : le temps revient. En avance, il manque.
        assertEquals(null, tight(plan(), second = 4))
        assertEquals(Risk.RISKY to "4 min pour changer. Suivant à 9:12", tight(plan(), second = -1))
        // Un premier train en avance ne donne rien de sûr.
        assertEquals(Risk.TIGHT to "5 min pour changer. Suivant à 9:12", tight(plan(), first = -3))
    }

    private fun guide(now: Int, late: Int = 0, fired: Set<String> = emptySet()) = Guidance.compute(
        plan(), now, null, { names[it] ?: "?" }, { if (it == 1u) "RER C" else "TER" }, fired,
    ) { if (it.line == 1u) Visit("l1", "", 0, late * 60L, null, null) else null }

    @Test
    fun `y aller previent une fois quand un retard menace la correspondance`() {
        val warned = { g: GuideState -> g.alerts.filter { it.key.startsWith("change") } }
        assertEquals(emptyList<GuideAlert>(), warned(guide(485)))
        val late = guide(485, late = 3)
        val keys = late.alerts.map { it.key }.toSet()
        assertEquals(listOf("Correspondance risquée à Juvisy" to "TER · 2 min pour changer. Suivant à 9:12"), warned(late).map { it.title to it.text })
        assertEquals(emptyList<GuideAlert>(), warned(guide(486, late = 3, fired = keys)))
        assertEquals("Correspondance sans doute ratée à Juvisy", warned(guide(487, late = 8, fired = keys)).single().title)
        // Sans retard, seule la consigne de descente le rappelle.
        assertEquals("Juvisy · puis TER  à 8:25 · correspondance serrée", guide(499).alerts.single { it.key == "prochaine-0" }.text)
        // Sur le quai du second train, il n'y a plus rien à craindre.
        assertEquals(emptyList<TightChange>(), guide(502).changes)
    }

    @Test
    fun `en anglais, correspondance et sortie`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        try {
            Prefs(app).lang = LangChoice.EN
            Lang.apply(app)
            assertEquals(Risk.TIGHT to "5 min to change. Next at 9:12", tight(plan()))
            assertEquals("Risky connection at Juvisy", guide(485, late = 3).alerts.single { it.key.startsWith("change") }.title)
            assertEquals("Exit 4, boulevard Voltaire", StationExit.label(ExitInfo("4", "boulevard Voltaire")))
        } finally {
            Prefs(app).lang = LangChoice.FR
            Lang.apply(app)
        }
    }

    private val stations = { i: UInt? -> names[i]?.let { StationInfo(i!!, it, 48.7, 2.4, true, listOf(1u, 2u), "", it) } }

    private fun capture(name: String) {
        System.getProperty("carbogo.captures")?.let { rule.onRoot().captureRoboImage(File(it, "$name.png").path) }
    }

    @Test
    fun `la liste le dit une fois, le detail a l'etape`() {
        val vm = PlannerViewModel(ApplicationProvider.getApplicationContext<Application>())
        val s = PlannerState(lines = lines, plans = listOf(plan(), plan(depart = 512)), selected = 0, dayOffset = 1)
        assertEquals(listOf("Correspondance serrée à Juvisy"), tripNotices(plan(), s, stations).map { it.text })
        assertEquals(emptyList<String>(), tripNotices(plan(depart = 512), s, stations).map { it.text })
        rule.setContent { CarboGoTheme { Column(Modifier.fillMaxSize()) { DetailSheet(s, vm) {} } } }
        rule.onNodeWithText("Correspondance serrée : 5 min pour changer. Suivant à 9:12").assertIsDisplayed()
        capture("09-correspondance-detail")
    }

    @Test
    fun `la liste des trajets`() {
        val vm = PlannerViewModel(ApplicationProvider.getApplicationContext<Application>())
        val s = PlannerState(lines = lines, plans = listOf(plan(), plan(depart = 512)), dayOffset = 1, minutes = 475)
        rule.setContent { CarboGoTheme { Column(Modifier.fillMaxSize()) { ResultsSheet(s, vm) } } }
        rule.onNodeWithText("Correspondance serrée").assertIsDisplayed()
        capture("09-correspondance-liste")
    }

    @Test
    fun `y aller montre la correspondance menacee sous la suite`() {
        val vm = PlannerViewModel(ApplicationProvider.getApplicationContext<Application>())
        val g = guide(490, late = 3)
        val s = PlannerState(lines = lines, plans = listOf(plan()), selected = 0, following = true, guide = g)
        rule.setContent {
            CarboGoTheme {
                Column(Modifier.fillMaxSize()) {
                    GuideBanner(g, s)
                    DetailHeader(s, vm)
                    DetailSheet(s, vm) {}
                }
            }
        }
        rule.onNodeWithText("Correspondance risquée : 2 min pour changer. Suivant à 9:12").assertIsDisplayed()
        capture("09-correspondance-guidage")
    }
}
