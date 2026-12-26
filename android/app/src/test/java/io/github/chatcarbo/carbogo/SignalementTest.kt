package io.github.chatcarbo.carbogo

import android.app.Application
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.chatcarbo.carbogo.core.LegInfo
import io.github.chatcarbo.carbogo.core.LegType
import io.github.chatcarbo.carbogo.core.LineInfo
import io.github.chatcarbo.carbogo.core.PlanInfo
import io.github.chatcarbo.carbogo.ui.CarboGoTheme
import io.github.chatcarbo.carbogo.ui.NetworkTrustNote
import io.github.chatcarbo.carbogo.ui.ReportDialog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate

/** Réseaux vérifiés ou « au mieux », et « Signaler une erreur » (demande de ChatCarbo du 24/12). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "w400dp-h860dp-xhdpi")
class SignalementTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val ter = LineInfo(1u, "l1", "P13", "Paris - Chartres", 6u, 0u, 0u, false, "TER", false)
    private val bus = LineInfo(2u, "l2", "12", "Gare - Hôpital", 4u, 0u, 0u, false, "TBM", false)
    private val rer = LineInfo(3u, "l3", "B", "B", 1u, 0u, 0u, false, "", false)
    private val lines = listOf(ter, bus, rer).associateBy { it.idx }
    private val jour = LocalDate.of(2026, 12, 20)

    private fun leg(line: UInt?) = LegInfo(
        if (line == null) LegType.WALK else LegType.RIDE, line, 10u, 11u, null, 485u, 510u, 3u, emptyList(), emptyList(), emptyList(), 0u, 0u,
    )

    private fun plan(vararg used: UInt?) = PlanInfo(485u, 510u, 0u, used.map(::leg), 0u, 0u, 0u)

    private fun state(
        verified: Map<String, LocalDate> = emptyMap(),
        compared: Map<String, LocalDate> = emptyMap(),
        verifiedLines: Map<String, String> = emptyMap(),
    ) = PlannerState(lines = lines, verified = verified, compared = compared, verifiedLines = verifiedLines)

    @Test
    fun `sans vrai trajet confirme, un reseau est au mieux`() {
        val p = plan(null, 1u, 2u, 2u, 3u)
        assertEquals(NetworkTrust(emptyMap(), emptyMap(), listOf("TER", "TBM", "Île-de-France")), NetworkTrust.of(p, state()))
        val t = NetworkTrust.of(p, state(mapOf("TER" to jour, "Île-de-France" to jour, "Rémi" to jour)))
        assertEquals(listOf("TBM"), t.bestEffort)
        assertEquals("TER (20/12/2026), Île-de-France (20/12/2026)", NetworkTrust.names(t.verified))
    }

    @Test
    fun `un reseau compare reste a part d'un reseau verifie`() {
        val s = state(verified = mapOf("TER" to jour), compared = mapOf("TER" to jour, "Île-de-France" to jour))
        val t = NetworkTrust.of(plan(1u, 2u, 3u), s)
        assertEquals(NetworkTrust(mapOf("TER" to "20/12/2026"), mapOf("Île-de-France" to "20/12/2026"), listOf("TBM")), t)
        assertEquals(listOf("vérifié", "comparé", "au mieux"), listOf(ter, rer, bus).map { NetworkTrust.label(it, s) })
        rule.setContent { CarboGoTheme { NetworkTrustNote(t) } }
        rule.onNodeWithText("Vérifié par un vrai trajet : TER (20/12/2026)").assertIsDisplayed()
        rule.onNodeWithText("Comparé au calculateur officiel : Île-de-France (20/12/2026). Pas encore contrôlé à bord.").assertIsDisplayed()
    }

    @Test
    fun `une ligne prise a bord ne verifie pas tout son reseau`() {
        val autre = LineInfo(4u, "l4", "P3", "Chartres - Le Mans", 6u, 0u, 0u, false, "TER", false)
        val s = state(compared = mapOf("Île-de-France" to jour), verifiedLines = mapOf("l1" to "décembre 2026", "l3" to "décembre 2026", "absente" to "x"))
            .copy(lines = lines + (4u to autre))
        val t = NetworkTrust.of(plan(1u, 4u, 3u), s)
        assertEquals("TER Paris - Chartres (décembre 2026), RER B (décembre 2026)", NetworkTrust.names(t.verified))
        assertEquals(emptyMap<String, String>(), t.compared)
        assertEquals(listOf("TER"), t.bestEffort)
        assertEquals("vérifié", NetworkTrust.label(ter, s))
        assertEquals("au mieux", NetworkTrust.label(autre, s))
        assertEquals(t.verified, NetworkTrust.allVerified(s))
    }

    @Test
    fun `le ticket ne contient que le texte montre`() {
        val r = Report.of(ReportKind.TIME, ter, "au mieux", "2.0", "20261221-14", null)
        assertEquals("TER, TER Paris - Chartres : horaire faux", r.title)
        assertEquals("Erreur : Horaire faux\nRéseau : TER (au mieux)\nLigne : TER Paris - Chartres\nCarboGO 2.0, horaires 20261221-14", r.text)
        val uri = android.net.Uri.parse(r.url)
        assertEquals("github.com/ChatCarbo/CarboGO/issues/new", uri.host + uri.path)
        assertEquals(setOf("title", "body"), uri.queryParameterNames)
        assertEquals(r.text, uri.getQueryParameter("body"))
        assertEquals(r.title, uri.getQueryParameter("title"))
    }

    private fun capture(name: String) {
        System.getProperty("carbogo.captures")?.let { rule.onNode(isDialog()).captureRoboImage(File(it, "$name.png").path) }
    }

    @Test
    fun `rien ne part sans un geste, et les arrets seulement si on les joint`() {
        val s = PlannerState(lines = lines, dataVersion = "20261221-14")
        rule.setContent {
            CarboGoTheme {
                Column {
                    NetworkTrustNote(NetworkTrust.of(plan(1u, 2u), state(mapOf("TER" to jour))))
                    ReportDialog(plan(1u, 2u), s, { if (it == 10u) "Bordeaux · Gare" else "Pessac · Hôpital" }) {}
                }
            }
        }
        val sent = { shadowOf(rule.activity).nextStartedActivity }
        rule.onNodeWithText("Bus 12").performScrollTo().performClick()
        rule.onNodeWithText("Réseau : TBM (au mieux)", substring = true).performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Bordeaux · Gare", substring = true).assertDoesNotExist()
        capture("signalement")
        assertNull(sent())
        rule.onNodeWithText("Ouvrir GitHub").performClick()
        val sans = sent()
        assertEquals(Intent.ACTION_VIEW, sans.action)
        assertFalse("Bordeaux" in sans.dataString!!)

        rule.onNodeWithText("Joindre les arrêts", substring = true).performScrollTo().performClick()
        rule.onNodeWithText("Bordeaux · Gare → Pessac · Hôpital", substring = true).performScrollTo().assertIsDisplayed()
        capture("signalement-arrets")
        rule.onNodeWithText("Ouvrir GitHub").performClick()
        assertTrue("Bordeaux" in sent().dataString!!)
    }
}
