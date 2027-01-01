package io.github.chatcarbo.carbogo

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.chatcarbo.carbogo.core.LegInfo
import io.github.chatcarbo.carbogo.core.LegType
import io.github.chatcarbo.carbogo.core.LineInfo
import io.github.chatcarbo.carbogo.core.PlanInfo
import io.github.chatcarbo.carbogo.core.StationInfo
import io.github.chatcarbo.carbogo.ui.CarboGoTheme
import io.github.chatcarbo.carbogo.ui.FaresBox
import io.github.chatcarbo.carbogo.ui.LineBadge
import io.github.chatcarbo.carbogo.ui.TripLine
import io.github.chatcarbo.carbogo.ui.faresLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Abonnements nommés sur un trajet : Navigo, celui de la région, celui du réseau. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class, qualifiers = "fr-rFR-w411dp-h891dp-xxhdpi")
class FaresTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun line(idx: Int, name: String, mode: Int, network: String = "", color: Long = 0x00643C, booking: Boolean = false) =
        LineInfo(idx.toUInt(), "l$idx", name, "", mode.toUInt(), color.toUInt(), 0xFFFFFFu, false, network, booking)

    private val lines = listOf(
        line(1, "6", 0, color = 0x6ECA97),
        line(2, "TER", 6, "TER", 0x1D3C6E),
        line(3, "R", 2, color = 0xE4B4D1),
        line(4, "1", 3, "Naolib", 0x007A3D),
        line(5, "Filibus 4", 4, "Filibus", 0x9B2D8E),
        line(6, "22", 8, "Rémi", 0xB5451B),
        line(7, "TGV INOUI", 9, "TGV INOUI", 0x9B2743, booking = true),
        line(8, "ORLYVAL", 3),
        line(9, "Intercités", 7, "Intercités"),
        line(10, "9140", 4),
        line(11, "R", 4).copy(replacement = true),
    ).associateBy { it.idx }

    private val stations = listOf(
        "Montparnasse" to "Île-de-France", "Rambouillet" to "Île-de-France", "Chartres" to "Centre-Val de Loire",
        "Montargis" to "Centre-Val de Loire", "Malesherbes" to "Centre-Val de Loire", "Le Mans" to "Pays de la Loire",
        "Commerce" to "Pays de la Loire", "Kehl" to "",
    ).mapIndexed { i, (name, region) ->
        // Le champ `navigo` du paquet est faux dans toute région installée : il ne doit pas compter.
        StationInfo(i.toUInt(), name, 0.0, 0.0, false, emptyList(), "", name, region)
    }

    private fun station(idx: UInt?) = idx?.let { stations.getOrNull(it.toInt()) }

    private fun ride(line: Int, vararg stops: String): LegInfo {
        val at = stops.map { s -> stations.first { it.name == s }.idx }
        return LegInfo(
            LegType.RIDE, line.toUInt(), at.first(), at.last(), null, 480u, 540u, at.size.toUInt(),
            emptyList(), at, at.map { 480u }, 0u, 0u,
        )
    }

    private fun plan(vararg legs: LegInfo) = PlanInfo(480u, 540u, 0u, legs.toList(), 40u, 1000u, 960u)

    private fun fares(vararg legs: LegInfo) = Fares.of(plan(*legs), lines, ::station).map { it.name }

    @Test
    fun `un trajet a Nantes nomme le reseau de Nantes, jamais Navigo`() {
        assertEquals(listOf("Naolib"), fares(ride(4, "Commerce", "Commerce")))
    }

    @Test
    fun `Navigo jusqu'a la derniere gare d'Ile-de-France, l'abonnement de la region au-dela`() {
        assertEquals(listOf("Navigo"), fares(ride(1, "Montparnasse"), ride(2, "Montparnasse", "Rambouillet"), ride(10, "Rambouillet", "Chartres")))
        assertEquals(listOf("Rémi"), fares(ride(2, "Montparnasse", "Rambouillet", "Chartres")))
        assertEquals(listOf("Navigo", "Rémi"), fares(ride(1, "Montparnasse"), ride(2, "Montparnasse", "Chartres")))
        // Transilien R : desservi par IDFM, mais Navigo n'y vaut pas. Malesherbes est la seule exception.
        assertEquals(listOf("Rémi"), fares(ride(3, "Montparnasse", "Montargis")))
        assertEquals(listOf("Navigo"), fares(ride(3, "Montparnasse", "Malesherbes")))
        assertEquals("bus de remplacement", listOf("Rémi"), fares(ride(11, "Montparnasse", "Montargis")))
    }

    @Test
    fun `chaque reseau a son abonnement, et les cars ont le leur`() {
        assertEquals(
            listOf("Filibus", "Rémi", "Cars Rémi"),
            fares(ride(5, "Chartres"), ride(2, "Chartres", "Montargis"), ride(6, "Montargis")),
        )
        assertEquals(listOf("Rémi ou Aléop"), fares(ride(2, "Montparnasse", "Chartres", "Le Mans")))
        assertEquals(listOf("billet TER"), fares(ride(2, "Kehl")))
    }

    @Test
    fun `un train a reservation, un Intercites et Orlyval demandent un billet`() {
        assertEquals(listOf("billet TGV INOUI", "Naolib"), fares(ride(7, "Montparnasse", "Commerce"), ride(4, "Commerce")))
        assertEquals(listOf("billet Intercités"), fares(ride(9, "Montparnasse", "Montargis")))
        assertEquals(listOf("Navigo"), fares(ride(9, "Montparnasse", "Rambouillet")))
        assertEquals(listOf("billet Orlyval"), fares(ride(8, "Montparnasse")))
    }

    @Test
    fun `rien pour un trajet sans transport`() {
        assertNull(faresLabel(Fares.of(plan(), lines, ::station)))
    }

    @Test
    fun `la liste et le detail`() {
        val chartres = plan(ride(1, "Montparnasse"), ride(2, "Montparnasse", "Rambouillet", "Chartres"), ride(5, "Chartres"))
        val paris = plan(ride(1, "Montparnasse"))
        val nantes = plan(ride(7, "Montparnasse", "Commerce"), ride(4, "Commerce"))
        rule.setContent {
            CarboGoTheme {
                Column(Modifier.fillMaxSize().padding(16.dp)) {
                    listOf(paris, chartres, nantes).forEachIndexed { i, p ->
                        TripLine(p, main = i == 0, detail = "direct", notice = null, fares = faresLabel(Fares.of(p, lines, ::station)), onClick = {}) {
                            p.legs.forEach { l -> LineBadge(lines.getValue(l.line!!)) }
                        }
                    }
                    Column(Modifier.padding(top = 24.dp)) {
                        FaresBox(Fares.of(paris, lines, ::station))
                        FaresBox(Fares.of(chartres, lines, ::station))
                    }
                }
            }
        }
        rule.onNodeWithText("Navigo + Rémi + Filibus").assertIsDisplayed()
        rule.onNodeWithText("Couvert par le forfait Navigo").assertIsDisplayed()
        rule.onNodeWithText("Rémi : TER").assertIsDisplayed()
        System.getProperty("carbogo.captures")?.let { rule.onRoot().captureRoboImage(File(it, "21-abonnements.png").path) }
    }
}
