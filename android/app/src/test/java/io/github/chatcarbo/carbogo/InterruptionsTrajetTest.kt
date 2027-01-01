package io.github.chatcarbo.carbogo

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.chatcarbo.carbogo.ui.CarboApp
import io.github.chatcarbo.carbogo.ui.CarboGoTheme
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.time.DayOfWeek
import java.time.LocalDate

/**
 * L'app entière, les vrais horaires de out/ et l'info trafic réelle du 27/12 : le RER B interrompu entre
 * Antony et Le Guichet n'est plus proposé. Ignoré sans paquets.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "fr-rFR-w400dp-h860dp-xhdpi")
class InterruptionsTrajetTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val app: Application = ApplicationProvider.getApplicationContext()
    private lateinit var vm: PlannerViewModel
    private val s get() = vm.state.value

    @Before
    fun ouvrir() {
        assumeTrue("paquets absents de out/", CarboData.available(app).any { it.id == CarboData.BASE })
        // Le seul incident du RER B, prolongé pour que le test vaille tous les jours.
        val json = JSONObject(javaClass.getResource("/trafic-20261227.json")!!.readText())
        val all = json.getJSONArray("disruptions")
        val rerB = (0 until all.length()).map(all::getJSONObject).single { "Interruption Antony" in it.getString("title") }
        rerB.put("applicationPeriods", JSONArray("""[{"begin":"20261225T030000","end":"20991229T030000"}]"""))
        json.put("disruptions", JSONArray(listOf(rerB)))
        File(app.filesDir, "trafic.json").writeText(json.toString())
        Prefs(app).regions = setOf(CarboData.IDFM)
        vm = PlannerViewModel(app)
        rule.setContent {
            CompositionLocalProvider(LocalInspectionMode provides true) { CarboGoTheme { CarboApp(vm) } }
        }
        waitFor("chargement") { !s.loading && !s.dataBusy && s.dataNote != null }
        waitFor("interruptions") { s.interruptions.isNotEmpty() }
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

    private fun search(from: String, to: String) {
        vm.startSearch(Field.FROM)
        for ((field, name) in listOf(Field.FROM to from, Field.TO to to)) {
            vm.edit(field, name)
            waitFor(name) { s.suggestions.isNotEmpty() }
            vm.choose(s.suggestions.first())
        }
        vm.setWhen(1, 9 * 60 + 20)
        waitFor("itinéraires") { !s.searching && s.plans.isNotEmpty() }
    }

    private val rerB get() = s.lines.values.single { it.id == "IDFM:C01743" }.idx

    /**
     * Étapes en RER B qui touchent le tronçon coupé, de la gare de montée à celle de descente.
     * Au sud du Guichet, le RER B roule : Orsay Ville vers Le Guichet reste permis.
     */
    private val cutLegs get() = s.plans.flatMap { it.legs }.filter { it.line == rerB }
        .map { l -> l.stations.map { vm.station(it)?.name } }
        .filter { names -> names.count { it in CUT } >= 2 }

    private fun capture(name: String) {
        System.getProperty("carbogo.captures")?.let { rule.onRoot().captureRoboImage(File(it, "$name.png").path) }
    }

    @Test
    fun `d'Antony au Guichet, le RER B n'est plus proposé et l'app dit pourquoi`() {
        search("Antony", "Le Guichet")
        assertTrue("$cutLegs", cutLegs.isEmpty())
        waitFor("raison") { s.avoidedCuts.isNotEmpty() }
        assertEquals("RER B interrompu entre Antony et Le Guichet", s.avoidedCuts.single().label)
        rule.onNodeWithText("RER B interrompu entre Antony et Le Guichet. Les trajets proposés l'évitent.").assertExists()
        capture("interruption-antony-le-guichet")
    }

    @Test
    fun `depuis Paris, le RER B va jusqu'à Antony, jamais au-delà`() {
        search("Denfert-Rochereau", "Antony")
        assertTrue("il roule jusqu'à Antony", s.plans.any { p -> p.legs.any { it.line == rerB } })
        assertTrue(s.avoidedCuts.isEmpty())
        // Destination au-delà du tronçon : le train direct est coupé aussi.
        search("Denfert-Rochereau", "Orsay Ville")
        val names = s.plans.flatMap { it.legs }.filter { it.line == rerB }
            .map { vm.station(it.fromStation)?.name to vm.station(it.toStation)?.name }
        val beyond = setOf("Massy - Palaiseau", "Palaiseau", "Lozère", "Le Guichet", "Orsay Ville")
        assertTrue("$names", names.none { (a, b) -> a !in beyond && b in beyond })
        waitFor("raison") { s.avoidedCuts.isNotEmpty() }
        assertEquals("RER B interrompu entre Antony et Le Guichet", s.avoidedCuts.single().label)
    }

    /** L'info trafic arrive souvent après la recherche : la liste se corrige seule. */
    @Test
    fun `une interruption apprise après la recherche corrige la liste`() {
        val known = s.traffic!!
        vm.applyTraffic(Traffic(0, emptyMap(), emptyMap()))
        waitFor("plus d'interruption") { s.interruptions.isEmpty() }
        search("Antony", "Le Guichet")
        assertTrue(cutLegs.isNotEmpty())
        vm.applyTraffic(known)
        waitFor("liste corrigée") { !s.searching && s.plans.isNotEmpty() && cutLegs.isEmpty() }
    }

    /** Retour du 31/12 : la carte dessinait le premier trajet trouvé, pas celui en tête de liste. */
    @Test
    fun `la carte montre le trajet en tête de liste`() {
        // Les horaires changent d'un jour et d'une livraison à l'autre : on cherche, sur une journée
        // de semaine, une heure où l'ordre de la liste n'est pas celui du calcul.
        val tuesday = (1..7).first { LocalDate.now(PARIS).plusDays(it.toLong()).dayOfWeek == DayOfWeek.TUESDAY }
        val differs = (6 * 60..22 * 60 step 30).any { at ->
            if (s.from == null) search("Antony", "Le Guichet")
            vm.chooseSort(SortMode.RAPIDE)
            vm.setWhen(tuesday, at)
            waitFor("itinéraires à $at") { !s.searching && s.plans.isNotEmpty() }
            val head = tripRows(vm.tabs(s).rapide, s.arriveBy, vm::isBlocked).first()
            waitFor("carte à $at") { s.selectedPlan == s.plans[head.index] }
            head.index != 0
        }
        assertTrue("aucun cas où l'ordre de la liste diffère", differs)
        vm.chooseSort(SortMode.ECOLO)
        rule.waitForIdle()
        waitFor("carte en Écolo") { s.selected < 0 }
    }

    private companion object {
        val CUT = setOf("Antony", "Massy - Verrières", "Massy - Palaiseau", "Palaiseau", "Palaiseau - Villebon", "Lozère", "Le Guichet")
    }
}
