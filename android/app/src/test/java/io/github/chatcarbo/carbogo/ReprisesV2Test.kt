package io.github.chatcarbo.carbogo

import android.Manifest
import android.app.Application
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.chatcarbo.carbogo.core.LineInfo
import io.github.chatcarbo.carbogo.ui.AlertRows
import io.github.chatcarbo.carbogo.ui.AlertedLines
import io.github.chatcarbo.carbogo.ui.CarboApp
import io.github.chatcarbo.carbogo.ui.CarboGoTheme
import io.github.chatcarbo.carbogo.ui.LineBadge
import io.github.chatcarbo.carbogo.ui.LocalLineAlerts
import io.github.chatcarbo.carbogo.ui.badgeText
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowNetworkCapabilities
import java.io.ByteArrayInputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.DayOfWeek
import java.time.LocalDate

/**
 * Corrections de la V2 reprises dans la V1 (24/12), sur l'app entière avec le vrai cœur Rust.
 * Les tests de trajets sont ignorés sans paquet dans out/.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "fr-rFR-w400dp-h860dp-xhdpi")
class ReprisesV2Test {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val app: Application = ApplicationProvider.getApplicationContext()
    private lateinit var vm: PlannerViewModel
    private val s get() = vm.state.value
    private val realOpen = WalkRouter.open

    private val tuesday = (1..13).first { LocalDate.now(PARIS).plusDays(it.toLong()).dayOfWeek == DayOfWeek.TUESDAY }

    private fun ouvrir() {
        assumeTrue("paquet absent de out/", app.assets.list("data").orEmpty().contains("manifest.json"))
        vm = PlannerViewModel(app)
        rule.setContent {
            CompositionLocalProvider(LocalInspectionMode provides true) { CarboGoTheme { CarboApp(vm) } }
        }
        waitFor("chargement") { !s.loading }
    }

    @After
    fun retablir() {
        WalkRouter.open = realOpen
    }

    private fun waitFor(what: String, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + 60_000
        while (!cond()) {
            if (System.currentTimeMillis() > end) throw AssertionError("délai dépassé : $what")
            ShadowLooper.idleMainLooper()
            Thread.sleep(20)
        }
        rule.waitForIdle()
    }

    private fun choose(field: Field, name: String) {
        vm.edit(field, name)
        waitFor(name) { s.suggestions.isNotEmpty() }
        vm.choose(s.suggestions.first())
    }

    @Test
    fun `plus de trajet le soir, le prochain départ est proposé`() {
        ouvrir()
        vm.startSearch(Field.FROM)
        choose(Field.FROM, "Épernon")
        choose(Field.TO, "Gare Montparnasse")
        // La veille au soir : après le dernier train, avant le premier du lendemain.
        vm.setWhen(tuesday - 1, 23 * 60 + 50)
        waitFor("recherche") { !s.searching && !s.searchingNext }
        assertTrue("aucun trajet à 23 h 50", s.plans.isEmpty())
        val next = s.nextTrip
        assertNotNull("prochain trajet", next)
        assertEquals(tuesday, next!!.dayOffset)
        rule.onNodeWithText("Voir ce trajet").performClick()
        waitFor("trajet") { !s.searching && s.plans.isNotEmpty() }
        assertEquals(tuesday to next.depart, s.dayOffset to s.minutes)
        assertTrue(s.plans.any { it.depart.toInt() == next.depart && it.arrive.toInt() == next.arrive })
    }

    @Test
    fun `date après la fin des horaires, la recherche le dit`() {
        ouvrir()
        vm.startSearch(Field.FROM)
        choose(Field.FROM, "Épernon")
        choose(Field.TO, "Gare Montparnasse")
        val left = java.time.temporal.ChronoUnit.DAYS.between(LocalDate.now(PARIS), s.dataLast!!).toInt()
        assumeTrue("horaires expirés dans out/", left >= 0)
        // Des horaires du jour couvrent tout le calendrier : aucune date choisie ne les dépasse.
        if (left < PlannerViewModel.MAX_DAYS_AHEAD) {
            vm.setWhen(left + 1, 9 * 60)
            waitFor("recherche") { !s.searching && !s.searchingNext }
            rule.onNodeWithText("Horaires non disponibles après le", substring = true).assertExists()
        }
        // Dernier soir couvert : les jours suivants n'ont pas pu être essayés.
        vm.setWhen(minOf(left, PlannerViewModel.MAX_DAYS_AHEAD), 23 * 60 + 50)
        waitFor("dernier soir") { !s.searching && !s.searchingNext }
        assertTrue(s.plans.isEmpty() && s.nextTrip == null)
        rule.onNodeWithText("Horaires non disponibles après le", substring = true).assertExists()
    }

    @Test
    fun `favori depuis ma position sans localisation, la recherche dit pourquoi`() {
        ouvrir()
        vm.edit(Field.TO, "Nation")
        waitFor("Nation") { s.suggestions.isNotEmpty() }
        val nation = s.suggestions.first()
        vm.open(Screen.HOME)
        vm.openTrip(FavTrip(null, nation.idx))
        rule.waitForIdle()
        assertEquals(Screen.SEARCH, s.screen)
        rule.onNodeWithText("Position inconnue : activez la localisation ou choisissez une gare.").assertExists()
        rule.onNodeWithText("Activer la localisation").assertExists()
        assertEquals("Paris · Nation", s.toText)
    }

    @Test
    fun `chemin à pied redemandé quand le réseau revient`() {
        var online = false
        WalkRouter.open = { url -> if (online) Reply(url) else throw IOException("hors ligne") }
        ouvrir()
        vm.startSearch(Field.FROM)
        vm.chooseAddress(Address("Rue de Picpus", "Paris", 48.8440, 2.4010))
        choose(Field.TO, "La Défense")
        vm.plan()
        waitFor("tuiles") { s.tiles != null && !s.searching }
        vm.selectWalk()
        repeat(20) { ShadowLooper.idleMainLooper(); Thread.sleep(20) }
        assertTrue("hors ligne : ligne droite", s.streetPaths.isEmpty())

        online = true
        val cm = app.getSystemService(ConnectivityManager::class.java)
        val caps = ShadowNetworkCapabilities.newInstance()
        shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        val network = cm.activeNetwork!!
        shadowOf(cm).networkCallbacks.forEach { it.onCapabilitiesChanged(network, caps) }
        waitFor("chemin dans les rues") { s.streetPaths.isNotEmpty() }
    }

    /** Réponse minimale du service d'itinéraire. */
    private class Reply(url: String) : HttpURLConnection(URL(url)) {
        override fun connect() = Unit
        override fun disconnect() = Unit
        override fun usingProxy() = false
        override fun getResponseCode() = 200
        override fun getInputStream() = ByteArrayInputStream(
            """{"geometry":{"type":"LineString","coordinates":[[2.4010,48.8440],[2.35,48.86],[2.2380,48.8919]]},"distance":14000,"duration":11000}""".toByteArray(),
        )
    }

    // Vraies largeurs de texte.
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun `le nombre d'autres lignes perturbées tient sur une rangée`() {
        val lines = (1..6).map { line(it.toUInt(), "RER $it") }
        rule.setContent {
            CarboGoTheme { AlertedLines(lines, 14, Modifier.width(190.dp)) }
        }
        val shown = (0..6).count { n -> runCatching { rule.onNodeWithText("+${14 - n}").assertExists() }.isSuccess }
        assertEquals("un seul compteur", 1, shown)
        val n = (0..6).first { n -> runCatching { rule.onNodeWithText("+${14 - n}").assertExists() }.isSuccess }
        assertTrue("des pastilles laissent la place", n in 1..5)
        val box = rule.onNodeWithText("+${14 - n}").getUnclippedBoundsInRoot()
        assertTrue("dans la largeur : $box", box.right <= 190.dp)
        assertTrue("sur une ligne : $box", box.bottom - box.top < 28.dp)
    }

    /** Retour de testeur (1er janvier) : le point rouge a un nom, et chaque ligne est dans la bonne rangée. */
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun `les lignes interrompues et perturbées ont chacune leur rangée nommée`() {
        val metro = line(1u, "8").copy(mode = 0u, color = 0xCEADD2u, textColor = 0u)
        val rerA = line(2u, "A").copy(mode = 1u, color = 0xE2231Au)
        val rerB = line(3u, "B").copy(mode = 1u, color = 0x5291CEu)
        val alerts = mapOf(metro to Severity.DISTURBED, rerA to Severity.DISTURBED, rerB to Severity.BLOCKING)
        rule.setContent {
            CarboGoTheme {
                androidx.compose.foundation.layout.Column(Modifier.background(Color.White).padding(12.dp).width(300.dp)) {
                    AlertRows(alerts)
                    androidx.compose.foundation.layout.Spacer(Modifier.height(20.dp))
                    // Ailleurs, la pastille « i » reste à côté du nom de la ligne.
                    CompositionLocalProvider(LocalLineAlerts provides alerts.mapKeys { it.key.idx }) {
                        androidx.compose.foundation.layout.Row { listOf(metro, rerA, rerB).forEach { LineBadge(it) } }
                    }
                }
            }
        }
        System.getProperty("carbogo.captures")?.let { rule.onRoot().captureRoboImage("$it/pastilles.png") }
        val cut = rule.onNodeWithText("Interrompu").getUnclippedBoundsInRoot()
        val late = rule.onNodeWithText("Perturbé").getUnclippedBoundsInRoot()
        assertTrue("interruptions d'abord", cut.bottom <= late.top)
        val dots = rule.onAllNodes(hasContentDescription("Perturbé") or hasContentDescription("Interrompu"))
        dots.assertCountEquals(3)
        val names = rule.onAllNodesWithText(badgeText(metro))
        names.assertCountEquals(2)
        listOf(metro, rerA, rerB).forEachIndexed { i, l ->
            val name = rule.onAllNodesWithText(badgeText(l))[1].getUnclippedBoundsInRoot()
            val dot = dots[i].getUnclippedBoundsInRoot()
            assertTrue("pastille à droite du nom ${l.shortName} : $name $dot", dot.left >= name.right)
        }
    }

    private fun line(idx: UInt, name: String) = LineInfo(
        idx = idx, id = "L$idx", shortName = name, longName = "", mode = 2u, color = 0u, textColor = 0xFFFFFFu, replacement = false,
    )

    /** Point 7 : la ville devant l'arrêt, dans la recherche, le titre et le texte partagé. */
    @Test
    fun `la ville est ecrite devant le nom de l'arret`() {
        ouvrir()
        vm.startSearch(Field.TO)
        vm.edit(Field.TO, "Place des Fêtes")
        waitFor("Place des Fêtes") { s.suggestions.isNotEmpty() }
        assertEquals("Paris · Place des Fêtes", s.suggestions.first().label)
        rule.waitForIdle()
        rule.onNodeWithText("Brie-Comte-Robert · Place des Fêtes").assertExists()
        choose(Field.FROM, "Nation")
        choose(Field.TO, "La Défense")
        vm.plan()
        waitFor("trajets") { s.plans.isNotEmpty() }
        rule.waitForIdle()
        rule.onNodeWithText("Paris · Nation → Puteaux · La Défense").assertExists()
        vm.select(0)
        assertTrue(vm.shareText()!!.startsWith("Paris · Nation → Puteaux · La Défense"))
    }
}
