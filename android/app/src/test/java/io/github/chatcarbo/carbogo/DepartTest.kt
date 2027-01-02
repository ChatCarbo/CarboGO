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
 * « Ma position » ne remplace pas un départ choisi (24/12) : l'app entière, avec le vrai cœur
 * Rust et le paquet de out/. Ignoré sans paquet.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "fr-rFR-w400dp-h860dp-xhdpi")
class DepartTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val app: Application = ApplicationProvider.getApplicationContext()
    private lateinit var vm: PlannerViewModel
    private val s get() = vm.state.value

    /** Un mardi à venir : trajets de semaine, à la même heure quel que soit le moment du test. */
    private val tuesday = (1..13).first { LocalDate.now(PARIS).plusDays(it.toLong()).dayOfWeek == DayOfWeek.TUESDAY }

    @Before
    fun ouvrir() {
        assumeTrue("paquet absent de out/", app.assets.list("data").orEmpty().contains("manifest.json"))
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

    private val lm get() = shadowOf(app.getSystemService(LocationManager::class.java))

    private fun gps() {
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.POST_NOTIFICATIONS)
        lm.setProviderEnabled(LocationManager.GPS_PROVIDER, true)
    }

    /** Écoutes de position en cours. */
    private fun listening() = lm.getLocationUpdateListeners(LocationManager.GPS_PROVIDER).size

    private fun fix(p: GeoPoint, accuracy: Float = 8f) {
        // Android n'envoie une position que 2 s au moins après la précédente.
        ShadowLooper.idleMainLooper(3, java.util.concurrent.TimeUnit.SECONDS)
        lm.simulateLocation(
            Location(LocationManager.GPS_PROVIDER).apply {
                latitude = p.lat
                longitude = p.lon
                this.accuracy = accuracy
                time = System.currentTimeMillis()
                elapsedRealtimeNanos = android.os.SystemClock.elapsedRealtimeNanos()
            },
        )
        ShadowLooper.idleMainLooper()
    }

    /** Adresse à 600 m environ de la place de la Nation : le trajet commence à pied. */
    private val address = Address("Rue de Picpus", "Paris", 48.8440, 2.4010)

    /** Versailles : loin de tous les trajets de ces tests. */
    private val far = GeoPoint(48.8010, 2.1300)

    @Test
    fun `GPS seul, position trouvée après plus de 30 s, ou introuvable`() {
        gps()
        lm.setProviderEnabled(LocationManager.NETWORK_PROVIDER, false)
        lm.setProviderEnabled("fused", false)
        vm.onLocationPermission(true)
        assertEquals(true to LocationIssue.GPS_ONLY, s.locating to s.locationIssue)
        // Un GPS sans aide du réseau met souvent plus de 30 s.
        ShadowLooper.idleMainLooper(90, java.util.concurrent.TimeUnit.SECONDS)
        assertTrue(s.locating)
        fix(far)
        assertEquals(far.lat, s.location!!.lat, 1e-6)
        assertEquals(false to null, s.locating to s.locationIssue)
    }

    @Test
    fun `position introuvable ou localisation coupée, le dire`() {
        gps()
        lm.setProviderEnabled(LocationManager.NETWORK_PROVIDER, false)
        lm.setProviderEnabled("fused", false)
        vm.onLocationPermission(true)
        ShadowLooper.idleMainLooper(200, java.util.concurrent.TimeUnit.SECONDS)
        assertEquals(false to LocationIssue.NOT_FOUND, s.locating to s.locationIssue)
        rule.onNodeWithText("Position introuvable", substring = true).assertExists()

        lm.setProviderEnabled(LocationManager.GPS_PROVIDER, false)
        vm.onLocationPermission(true)
        assertEquals(LocationIssue.OFF, s.locationIssue)
        rule.onNodeWithText("Ouvrir les réglages").assertExists()
    }

    @Test
    fun `le GPS coupé pendant l'écoute ne fait rien planter`() {
        // Avant Android 11, ces méthodes n'ont pas de corps par défaut : l'écoute doit les écrire elle-même.
        val own = FixListener::class.java.declaredMethods.map { it.name }
        assertTrue(own.containsAll(listOf("onProviderDisabled", "onProviderEnabled", "onStatusChanged")))
    }

    @Test
    fun `une position qui arrive ne remplace pas le départ en cours de saisie`() {
        gps()
        vm.startSearch(Field.FROM)
        vm.edit(Field.FROM, "Nat")
        vm.onLocationPermission(true)
        fix(far)
        waitFor("position") { s.location != null }
        assertEquals(null to "Nat", s.from to s.fromText)

        // « Tout effacer » : le départ reste vide, au choix.
        vm.clearAll()
        fix(GeoPoint(far.lat + 0.001, far.lon))
        vm.onLocationPermission(true)
        waitFor("position") { s.location!!.lat > far.lat + 0.0005 }
        assertEquals(null to "", s.from to s.fromText)
    }

    @Test
    fun `« Ma position » proposée tant que le départ n'est pas touché`() {
        gps()
        vm.startSearch()
        assertNull(s.from)
        vm.onLocationPermission(true)
        fix(far)
        waitFor("position") { s.location != null }
        assertEquals(Endpoint.Here to PlannerViewModel.HERE_LABEL, s.from to s.fromText)

        // Écrire dans le champ remplace « Ma position » au lieu de s'y ajouter.
        vm.edit(Field.FROM, "Ma positionN")
        assertEquals(null to "N", s.from to s.fromText)
        vm.chooseHere(Field.FROM)
        vm.edit(Field.FROM, "Ma positio")
        assertEquals("", s.fromText)
    }

    @Test
    fun `Y aller loin du départ choisi garde ce départ`() {
        gps()
        vm.onLocationPermission(true)
        fix(far)
        waitFor("position") { s.location != null }
        vm.startSearch(Field.FROM)
        vm.chooseAddress(address)
        choose(Field.TO, "La Défense")
        vm.setWhen(tuesday, 8 * 60 + 30)
        val walked = plans().indexOfFirst { p -> p.legs.first().kind == LegType.WALK && p.legs.any { it.kind == LegType.RIDE } }
        assertTrue("trajet qui commence à pied", walked >= 0)
        vm.select(walked)
        val plan = s.selectedPlan
        rule.onNodeWithText("Y aller").performClick()
        waitFor("suivi") { s.following && s.guide != null }
        repeat(4) { fix(GeoPoint(far.lat, far.lon + 0.0001 * it)) }
        waitFor("fin du recalcul") { !s.rerouting }
        assertEquals(Endpoint.Place(address), s.from)
        assertEquals(plan, s.selectedPlan)

        // Arrivé près du départ, puis écarté : le trajet est de nouveau recalculé d'ici.
        fix(GeoPoint(address.lat, address.lon))
        repeat(3) { fix(GeoPoint(address.lat - 0.004, address.lon + 0.0001 * it)) }
        waitFor("trajet recalculé") { s.from == Endpoint.Here && !s.rerouting }
    }

    @Test
    fun `à pied, le guidage continue à 30 m et finit à moins de 10 m`() {
        gps()
        vm.onLocationPermission(true)
        fix(GeoPoint(address.lat, address.lon))
        waitFor("position") { s.location != null }
        vm.chooseHere(Field.FROM)
        choose(Field.TO, "Nation")
        vm.plan()
        waitFor("tuiles") { s.tiles != null && !s.searching }
        vm.selectWalk()
        rule.onNodeWithText("Y aller").performClick()
        waitFor("suivi") { s.following && s.guide != null }

        fun fromEnd(m: Double) = s.guidedPlan!!.legs.last().path.let { path ->
            val end = GeoPoint(path.last().lat, path.last().lon)
            val before = path.last { distanceM(GeoPoint(it.lat, it.lon), end) > 1 }
            WalkNavigator.offset(end, WalkNavigator.bearing(end, GeoPoint(before.lat, before.lon)), m)
        }
        listOf(140.0, 60.0, 30.0, 15.0).forEach { m ->
            fix(fromEnd(m))
            assertTrue("encore guidé à $m m", s.following)
            assertNull(s.arrivedSavedG)
        }
        fix(fromEnd(5.0))
        assertFalse("arrivé", s.following)
        assertEquals(1, s.today!!.trips.size)
    }

    @Test
    fun `la position est relue à chaque recherche, et le trajet refait si elle a changé`() {
        gps()
        vm.onLocationPermission(true)
        val start = GeoPoint(address.lat, address.lon)
        fix(start)
        waitFor("position") { s.location != null }
        assertEquals("trouvée, le GPS se repose", 0, listening())
        vm.startSearch()
        assertEquals("relue en ouvrant la recherche", 1, listening())
        fix(start)
        assertEquals(0, listening())
        vm.chooseHere(Field.FROM)
        choose(Field.TO, "La Défense")
        vm.setWhen(tuesday, 8 * 60 + 30)
        assertEquals("relue en cherchant", 1, listening())
        val first = plans()
        assertEquals("une seule écoute à la fois", 1, listening())

        // Le réseau, à 2 km près, ne contredit pas le GPS : rien ne bouge.
        fix(GeoPoint(start.lat + 0.01, start.lon), accuracy = 2_000f)
        assertEquals(start.lat, s.location!!.lat, 1e-6)
        assertFalse(s.searching)
        // Quelques mètres : même trajet.
        fix(GeoPoint(start.lat + 0.0003, start.lon))
        assertFalse(s.searching)
        assertEquals(first, s.plans)

        // Une nouvelle recherche, loin de la précédente : elle repart de la position relue.
        vm.shiftTime(0)
        plans()
        fix(far)
        assertTrue("trajets refaits", s.searching)
        val moved = plans()
        assertEquals(far.lat, moved.first().legs.first().path.first().lat, 0.01)

        // Trajet ouvert : il ne change pas sous les yeux, la liste est refaite en y revenant.
        vm.shiftTime(0)
        plans()
        vm.select(0)
        val open = s.selectedPlan
        fix(start)
        assertFalse(s.searching)
        assertEquals(open, s.selectedPlan)
        assertTrue(vm.back())
        assertTrue("trajets refaits au retour", s.searching)
        assertEquals(start.lat, plans().first().legs.first().path.first().lat, 0.01)

        // Un départ choisi reste choisi, et la position ne le concerne pas.
        vm.startSearch(Field.FROM)
        vm.chooseAddress(address)
        vm.plan()
        plans()
        fix(far)
        assertFalse(s.searching)
        assertEquals(Endpoint.Place(address), s.from)
    }

    @Test
    fun `un trajet qui part d'une adresse ne devient pas un favori depuis ma position`() {
        vm.startSearch(Field.FROM)
        vm.chooseAddress(address)
        choose(Field.TO, "La Défense")
        assertNull(vm.currentTrip())
        vm.chooseHere(Field.FROM)
        assertNull(vm.currentTrip()!!.from)
    }
}
