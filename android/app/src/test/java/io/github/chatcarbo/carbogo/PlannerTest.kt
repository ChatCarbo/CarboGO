package io.github.chatcarbo.carbogo

import android.Manifest
import android.app.Application
import android.location.Location
import android.location.LocationManager
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import io.github.chatcarbo.carbogo.core.LegType
import io.github.chatcarbo.carbogo.core.PlanInfo
import io.github.chatcarbo.carbogo.ui.CarboApp
import io.github.chatcarbo.carbogo.ui.CarboGoTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.time.DayOfWeek
import java.time.LocalDate

/**
 * Recherche, évitements, favoris et « Y aller » dans l'app entière, avec le vrai cœur Rust
 * et l'Île-de-France de out/. Ignoré sans paquets.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w400dp-h860dp-xhdpi")
class PlannerTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val app: Application = ApplicationProvider.getApplicationContext()
    private lateinit var vm: PlannerViewModel
    private val s get() = vm.state.value

    /** Un mardi à venir : trajets de semaine, à la même heure quel que soit le moment du test. */
    private val tuesday = (1..13).first { LocalDate.now(PARIS).plusDays(it.toLong()).dayOfWeek == DayOfWeek.TUESDAY }

    @Before
    fun ouvrir() {
        assumeTrue("paquets absents de out/", CarboData.available(app).any { it.required })
        vm = PlannerViewModel(app)
        rule.setContent {
            CompositionLocalProvider(LocalInspectionMode provides true) { CarboGoTheme { CarboApp(vm) } }
        }
        waitFor("chargement") { !s.loading }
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

    private fun plans(): List<PlanInfo> {
        waitFor("itinéraires") { !s.searching && s.plans.isNotEmpty() }
        return s.plans
    }

    private fun search(from: String, to: String): List<PlanInfo> {
        vm.startSearch(Field.FROM)
        choose(Field.FROM, from)
        choose(Field.TO, to)
        vm.setWhen(tuesday, 8 * 60 + 30)
        return plans()
    }

    @Test
    fun `chercher, ouvrir un trajet, inverser, revenir à l'accueil`() {
        search("Nation", "La Défense")
        assertEquals(Screen.RESULTS, s.screen)
        vm.select(0)
        assertEquals(Screen.DETAIL, s.screen)
        assertTrue(vm.shareText()!!.startsWith("Paris · Nation → Puteaux · La Défense"))
        assertTrue(vm.back())
        assertEquals(Screen.RESULTS, s.screen)
        vm.swap()
        plans()
        assertEquals("Puteaux · La Défense" to "Paris · Nation", s.fromText to s.toText)
        assertTrue(vm.back())
        assertEquals(Screen.SEARCH, s.screen)
        assertTrue(vm.back())
        assertEquals(Screen.HOME, s.screen)
        assertFalse(vm.back())
    }

    @Test
    fun `une ligne évitée disparaît des trajets, puis revient`() {
        val rerA = search("Nation", "La Défense").flatMap { it.legs }.mapNotNull { it.line }.first { s.lines[it]?.shortName == "A" }
        vm.avoidLineAndReplan(rerA)
        assertTrue(plans().none { p -> p.legs.any { it.line == rerA } })
        // Évitement gardé pour les recherches suivantes, y compris au prochain lancement.
        vm.keepAvoids()
        assertEquals(setOf(rerA), PlannerViewModel(app).state.value.avoidLines)
        vm.dropLineAvoid(rerA)
        assertTrue(plans().any { p -> p.legs.any { it.line == rerA } })
        assertTrue(Prefs(app).avoidLines.isEmpty())
    }

    @Test
    fun `lieux et trajets favoris gardés au prochain lancement`() {
        search("Nation", "La Défense")
        val nation = (s.from as Endpoint.At).station.idx
        vm.addPlace("Maison", nation)
        vm.toggleCurrentTrip()
        val again = PlannerViewModel(app).state.value
        assertEquals(listOf(FavPlace("Maison", nation)), again.places)
        assertEquals(listOf(vm.currentTrip()), again.trips)
        vm.toggleCurrentTrip()
        vm.removePlace(s.places.single())
        assertTrue(Prefs(app).places.isEmpty() && Prefs(app).trips.isEmpty())
    }

    @Test
    fun `choisir ses stations sur la carte`() {
        vm.pickPoint(GeoPoint(48.8484, 2.3960))
        assertEquals(Screen.PICK, s.screen)
        waitFor("stations proches") { s.pickNearby.isNotEmpty() }
        val first = s.pickNearby.first().station.idx
        vm.togglePickStation(first)
        assertEquals(setOf(first), s.toStations)
        vm.clearPick()
        assertTrue(s.toStations.isEmpty())
        vm.confirmPick()
        assertEquals(Screen.SEARCH, s.screen)
    }

    @Test
    fun `Y aller sans localisation l'explique, puis part une fois autorisée`() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        search("Nation", "La Défense")
        vm.select(0)
        rule.onNodeWithText("Y aller").performClick()
        rule.waitForIdle()
        assertFalse(s.following)
        rule.onNodeWithText("Activer la localisation").assertExists()

        // Autorisée depuis les réglages d'Android : relue au toucher suivant, sans relancer l'app.
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        rule.onNodeWithText("Y aller").performClick()
        rule.waitForIdle()
        assertTrue(s.following)
        rule.onNodeWithText("Activer la localisation").assertDoesNotExist()
    }

    @Test
    fun `Y aller, écart proposé puis ignoré, arrivée comptée`() {
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.POST_NOTIFICATIONS)
        val lm = shadowOf(app.getSystemService(LocationManager::class.java))
        lm.setProviderEnabled(LocationManager.GPS_PROVIDER, true)
        // À 600 m environ de la place de la Nation : le trajet commence à pied.
        val start = GeoPoint(48.8440, 2.4010)
        fun fix(p: GeoPoint) {
            // Android n'envoie une position que 2 s au moins après la précédente.
            ShadowLooper.idleMainLooper(3, java.util.concurrent.TimeUnit.SECONDS)
            lm.simulateLocation(
                Location(LocationManager.GPS_PROVIDER).apply {
                    latitude = p.lat
                    longitude = p.lon
                    accuracy = 8f
                    time = System.currentTimeMillis()
                    elapsedRealtimeNanos = android.os.SystemClock.elapsedRealtimeNanos()
                },
            )
            ShadowLooper.idleMainLooper()
        }
        vm.onLocationPermission(true)
        fix(start)
        waitFor("position") { s.location != null }
        vm.chooseHere(Field.FROM)
        choose(Field.TO, "La Défense")
        vm.setWhen(tuesday, 8 * 60 + 30)
        val walked = plans().indexOfFirst { p -> p.legs.first().kind == LegType.WALK && p.legs.any { it.kind == LegType.RIDE } }
        assertTrue("trajet qui commence à pied", walked >= 0)
        vm.select(walked)

        rule.onNodeWithText("Y aller").performClick()
        waitFor("suivi") { s.following && s.guide != null }
        assertEquals(0, s.guide!!.leg)
        rule.onNodeWithText("En route · arrêter le suivi").assertExists()

        // Trois positions loin du trajet : on propose de recalculer, sans rien imposer.
        fix(start)
        val plan = s.selectedPlan
        repeat(3) { fix(GeoPoint(start.lat - 0.02, start.lon + 0.0001 * it)) }
        assertTrue("écart proposé", s.offRoute)
        assertTrue(s.following)
        assertEquals(plan, s.selectedPlan)
        vm.dismissOffRoute()
        assertFalse(s.offRoute)

        val end = s.guidedPlan!!.legs.last().path.last()
        fix(GeoPoint(end.lat, end.lon))
        assertFalse("arrivé", s.following)
        assertNull(s.guide)
        assertEquals(plan!!.savedCo2G.toInt(), s.arrivedSavedG)
        assertEquals(1, s.today!!.trips.size)
        assertNotNull(s.co2)
    }
}
