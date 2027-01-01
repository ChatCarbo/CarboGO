package io.github.chatcarbo.carbogo

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.chatcarbo.carbogo.core.LineInfo
import io.github.chatcarbo.carbogo.ui.CarboGoTheme
import io.github.chatcarbo.carbogo.ui.Meadow
import io.github.chatcarbo.carbogo.ui.TrafficList
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDateTime
import java.time.ZonedDateTime

/** « État du trafic », une rangée par ligne (demande de ChatCarbo du 1er janvier), avec l'info trafic réelle du 27/12. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "fr-rFR-w400dp-h1500dp-xhdpi")
class EtatTraficTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val json = JSONObject(javaClass.getResource("/trafic-20261227.json")!!.readText())
    private val then = ZonedDateTime.of(2026, 12, 27, 12, 0, 0, 0, PARIS)
    private val lines = json.getJSONArray("lines").let { a -> List(a.length(), a::getJSONObject) }.mapIndexed { i, l ->
        val name = l.getString("shortName")
        val (mode, color) = when (name) {
            "12" -> 0u to 0x00814Fu
            "B" -> 1u to 0x3C91DCu
            "D" -> 1u to 0x00AC41u
            "H", "J", "L" -> 2u to 0x7D5B3Au
            "T2", "T9", "T14" -> 3u to 0x3C5AA0u
            else -> 4u to 0x555555u
        }
        LineInfo(
            idx = i.toUInt(), id = l.getString("id").removePrefix("line:"), shortName = name, longName = "", mode = mode,
            color = color, textColor = 0xFFFFFFu, replacement = false,
        )
    }
    private val traffic = PrimParse.bulkDisruptions(json, then)
    private val names = listOf("Antony", "Le Guichet")
    private val cuts = Interruptions.of(traffic, lines.associate { it.id to it.idx }) { _, stop -> names.indexOf(stop.name).takeIf { it >= 0 }?.toUInt() }

    private fun line(name: String) = lines.single { it.shortName == name }

    private fun statuses() = lineStatuses(traffic, lines.filter { it.mode != 4u }, cuts, then)

    private fun use(choice: LangChoice) {
        val app: Application = ApplicationProvider.getApplicationContext()
        Prefs(app).lang = choice
        Lang.apply(app)
    }

    @After
    fun `retour au francais`() = use(LangChoice.FR)

    @Test
    fun `chaque ligne touchee a une seule rangee, le plus grave d'abord`() {
        val all = statuses()
        assertEquals(all.map { it.line.id }.distinct(), all.map { it.line.id })
        all.forEach { st -> assertEquals(st.items.map { it.kind }.sorted(), st.items.map { it.kind }) }
        val b = all.single { it.line.shortName == "B" }
        assertEquals(StatusKind.SECTION_CUT, b.kind)
        assertEquals(names.toSet(), b.items.first().section!!.let { setOf(names[it.fromStation.toInt()], names[it.toStation.toInt()]) })
    }

    @Test
    fun `la pastille dit deja la ligne, le titre ne la repete pas`() {
        val b = line("B")
        assertEquals("Interruption Antony <> Le Guichet", shortTitle("RER B: Interruption Antony <> Le Guichet", b))
        assertEquals("Du 21/12 au 03/01", shortTitle("RER B :du 21/12 au 03/01.", b))
        // Une branche ou une autre ligne reste dite.
        assertEquals("Ligne J5: Réduction", shortTitle("Ligne J5: Réduction", b))
        assertEquals("RER B", shortTitle("RER B", b))
    }

    /** Même info trafic, avancée au jour de l'essai. */
    private fun today(): Traffic {
        val days = java.time.temporal.ChronoUnit.DAYS.between(then.toLocalDate(), ZonedDateTime.now(PARIS).toLocalDate())
        fun move(s: String) = if (s.isEmpty() || s.startsWith("9999")) s else LocalDateTime.parse(s, Traffic.STAMP).plusDays(days).format(Traffic.STAMP)
        val stamp = then.format(Traffic.STAMP)
        return traffic.copy(
            updatedMs = System.currentTimeMillis(),
            // L'heure de l'essai ne compte pas : ce qui était en cours à midi l'est toute la journée.
            disruptions = traffic.disruptions.filterValues { it.activeAt(stamp) }.mapValues { (_, d) ->
                d.copy(periods = d.periods.filter { (b, e) -> b <= stamp && stamp <= e }.map { (_, e) -> "" to move(e).let { it.take(9) + maxOf(it.drop(9), "235900") } })
            },
        )
    }

    private fun show() {
        val s = PlannerState(
            lines = lines.associateBy { it.idx }, realtime = true, traffic = today(), interruptions = cuts,
            closedNotes = listOf("Gabriel Péri (Métro 13) : non desservie", "Odéon (Métro 4) : non desservie"),
        )
        rule.setContent {
            CarboGoTheme {
                Column(Modifier.fillMaxWidth().background(Meadow).padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    TrafficList(s) { it?.let { i -> names[i.toInt()] } }
                }
            }
        }
    }

    private fun capture(name: String) {
        System.getProperty("carbogo.captures")?.let { rule.onRoot().captureRoboImage(File(it, "$name.png").path) }
    }

    @Test
    fun `en anglais, l'etat de chaque ligne se lit sans ouvrir, le message au toucher`() {
        use(LangChoice.EN)
        show()
        rule.onNodeWithText("Suspended between Antony and Le Guichet", substring = true).assertExists()
        rule.onAllNodesWithText("Interrompu", substring = true).assertCountEquals(0)
        capture("trafic-en")
        val message = today().disruptions.values.single { "Interruption Antony" in it.title }.message
        rule.onAllNodesWithText(message).assertCountEquals(0)
        rule.onNodeWithText("Suspended between Antony and Le Guichet", substring = true).performClick()
        rule.waitForIdle()
        rule.onNodeWithText(message).assertExists()
        capture("trafic-en-ouvert")
    }

    @Test
    fun `en francais aussi`() {
        show()
        rule.onNodeWithText("Interrompu entre Antony et Le Guichet", substring = true).assertExists()
        rule.onNodeWithText("2 gares et arrêts non desservis").assertExists()
        capture("trafic-fr")
        assertFalse(Lang.en)
    }
}
