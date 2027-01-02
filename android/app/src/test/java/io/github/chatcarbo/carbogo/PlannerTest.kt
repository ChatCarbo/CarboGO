package io.github.chatcarbo.carbogo

import android.Manifest
import android.app.Application
import android.location.Location
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.sun.net.httpserver.HttpServer
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.chatcarbo.carbogo.core.LegType
import io.github.chatcarbo.carbogo.core.PlaceArg
import io.github.chatcarbo.carbogo.core.PlanInfo
import io.github.chatcarbo.carbogo.core.PlanRequest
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
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowNetworkCapabilities
import java.io.ByteArrayInputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URL
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * Recherche, évitements, favoris et « Y aller » dans l'app entière, avec le vrai cœur Rust
 * et l'Île-de-France de out/. Ignoré sans paquets.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "fr-rFR-w400dp-h860dp-xhdpi")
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
        assumeTrue("paquets absents de out/", CarboData.available(app).any { it.id == CarboData.BASE })
        Prefs(app).regions = setOf(CarboData.IDFM)
        vm = PlannerViewModel(app)
        rule.setContent {
            CompositionLocalProvider(LocalInspectionMode provides true) { CarboGoTheme { CarboApp(vm) } }
        }
        // Vérification des horaires comprise : la fin de l'ouverture efface les suggestions en cours.
        waitFor("chargement") { !s.loading && !s.dataBusy && s.dataNote != null }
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

    private fun capture(name: String) {
        System.getProperty("carbogo.captures")?.let { rule.onRoot().captureRoboImage(java.io.File(it, "$name.png").path) }
    }

    private val lm get() = shadowOf(app.getSystemService(LocationManager::class.java))

    private fun gps() {
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.POST_NOTIFICATIONS)
        lm.setProviderEnabled(LocationManager.GPS_PROVIDER, true)
    }

    /** Écoutes de position en cours. */
    private fun listening() = lm.getLocationUpdateListeners(LocationManager.GPS_PROVIDER).size

    private fun fix(p: GeoPoint, speed: Float? = null, accuracy: Float = 8f) {
        // Android n'envoie une position que 2 s au moins après la précédente.
        ShadowLooper.idleMainLooper(3, java.util.concurrent.TimeUnit.SECONDS)
        lm.simulateLocation(
            Location(LocationManager.GPS_PROVIDER).apply {
                latitude = p.lat
                longitude = p.lon
                this.accuracy = accuracy
                speed?.let { this.speed = it }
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

    /** Changer l'allure dans les réglages recalcule les trajets au retour, et elle suit dans la sauvegarde. */
    @Test
    fun allureDeMarche() {
        vm.startSearch(Field.FROM)
        vm.chooseAddress(address)
        choose(Field.TO, "Louvre Rivoli")
        vm.setWhen(tuesday, 8 * 60 + 30)
        val normal = plans()
        val onFoot = { s.tiles!!.walk!!.let { it.arrive - it.depart } }
        val normalOnFoot = onFoot()
        val walk = { p: PlanInfo -> p.legs.first().let { (it.arrive - it.depart).toInt() } }
        assertEquals(LegType.WALK, normal.first().legs.first().kind)
        vm.open(Screen.PREFS)
        vm.setWalkPace(WalkPace.LENTE)
        assertTrue(vm.back())
        assertTrue("trajets recalculés", s.searching)
        val slow = plans()
        assertTrue("${walk(slow.first())} min", walk(slow.first()) > walk(normal.first()))
        assertTrue(slow.minOf { it.arrive } >= normal.minOf { it.arrive })
        assertTrue(onFoot() > normalOnFoot)
        vm.open(Screen.PREFS)
        assertTrue(vm.back())
        assertFalse("même allure, rien à refaire", s.searching)

        val core = CarboData.open(app)!!
        val saved = Backup.export(core, Prefs(app), Co2Ledger(app), VisitedLog(app))
        Prefs(app).walkPace = WalkPace.RAPIDE
        Backup.import(core, Prefs(app), Co2Ledger(app), VisitedLog(app), saved, LocalDate.now(PARIS))
        assertEquals(WalkPace.LENTE, Prefs(app).walkPace)
    }

    /** Sans escaliers : le métro 1 et ses gares à escaliers laissent la place au RER A ; un appui rend le métro. */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun sansEscaliers() {
        assumeTrue("horaires d'avant la V2.5", s.knowsSteps)
        search("Nation", "La Défense")
        vm.setWhen(tuesday, 8 * 60 + 30)
        val used = { p: List<PlanInfo> -> p.flatMap { it.legs }.mapNotNull { it.line }.map { s.lines[it]!! } }
        val metro1 = { p: List<PlanInfo> -> used(p).any { it.mode == 0u && it.shortName == "1" } }
        assertTrue(metro1(plans()))
        vm.open(Screen.SETTINGS)
        rule.onNodeWithText("Escaliers des gares").performClick()
        rule.waitForIdle()
        assertEquals(1, s.avoidCount)
        capture("sans-escaliers-reglage")
        rule.onNodeWithText("Terminé").performClick()
        val free = plans()
        assertFalse("métro 1 encore proposé", metro1(free))
        assertTrue("RER A absent", used(free).any { it.mode == 1u && it.shortName == "A" })
        rule.onNodeWithText("CarboGO ne sait pas si un ascenseur est en panne", substring = true).assertExists()
        capture("sans-escaliers-resultats")

        val core = CarboData.open(app)!!
        val saved = Backup.export(core, Prefs(app), Co2Ledger(app), VisitedLog(app))
        Prefs(app).avoidSteps = false
        Backup.import(core, Prefs(app), Co2Ledger(app), VisitedLog(app), saved, LocalDate.now(PARIS))
        assertTrue(Prefs(app).avoidSteps)

        rule.onNodeWithText("Escaliers des gares ✕").performClick()
        assertTrue(metro1(plans()))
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
    fun `un train annoncé supprimé est remplacé dans la liste`() {
        var file = gtfsRt(1 to gtfsRt(3 to System.currentTimeMillis() / 1000))
        val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
            createContext("/") { x ->
                x.sendResponseHeaders(200, file.size.toLong())
                x.responseBody.write(file)
                x.close()
            }
            start()
        }
        try {
            val feeds = """{"trains": "http://127.0.0.1:${server.address.port}/", "debuts": [], "reseaux": {}}"""
            CarboData.storeCatalogue(app, DataManifest(emptyList(), "2099-01-01T00:00:00Z", feeds))
            vm.startSearch(Field.FROM)
            choose(Field.FROM, "Chartres")
            choose(Field.TO, "Montparnasse")
            if (BuildConfig.ESSAI) {
                // La région de Chartres s'ajoute d'abord : son arrivée relance la recherche.
                vm.setWhen(tuesday, 8 * 60 + 30)
                waitFor("région de Chartres") { "Centre-Val de Loire" in s.regions && s.regionAdd == null && !s.searching }
            }
            // Fichier du réseau pas encore demandé : la première recherche ignore la suppression.
            val c = CarboData.open(app)!!
            val day = LocalDate.now(PARIS)
            val from = PlaceArg.Station((s.from as Endpoint.At).station.idx)
            val to = PlaceArg.Station((s.to as Endpoint.At).station.idx)
            // Une course décrite deux fois ce jour-là par le réseau n'a pas d'identifiant : on cherche
            // une heure dont le train en a un.
            val ids = (12 * 60..20 * 60 step 60).associateWith { at ->
                c.suggest(PlanRequest(from, to, day.toEpochDay().toUInt(), at.toUInt())).map { p -> p.legs.first { it.kind == LegType.RIDE }.tripId }
            }
            val (at, train) = ids.firstNotNullOfOrNull { (at, found) -> found.firstOrNull { it?.startsWith("OCE") == true }?.let { at to it } }
                ?: throw AssertionError("aucun train de la SNCF le $day : $ids")
            file += gtfsRt(2 to gtfsRt(3 to gtfsRt(1 to gtfsRt(1 to train, 3 to day.format(DateTimeFormatter.BASIC_ISO_DATE), 4 to 3))))

            vm.setWhen(0, at)
            waitFor("train supprimé écarté") { s.cancelledAvoided && !s.searching && s.plans.isNotEmpty() }
            assertTrue(s.plans.none { p -> p.legs.any { it.tripId == train } })
            rule.onNodeWithText("Un départ supprimé par le réseau a été écarté des trajets.").assertExists()
            // Une seule relance : le nouveau résultat ne contient plus rien à écarter.
            repeat(20) { ShadowLooper.idleMainLooper(); Thread.sleep(20) }
            assertFalse(s.searching)
        } finally {
            server.stop(0)
        }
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
        gps()
        // À 600 m environ de la place de la Nation : le trajet commence à pied.
        val start = GeoPoint(48.8440, 2.4010)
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
        rule.onNodeWithText("Arrêter").assertExists()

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

        // Collection : les gares du trajet, sans les arrêts de bus ; gardées par l'export et l'import.
        val expected = VisitedLog.stationsOf(plan, s.lines).map { vm.station(it)!!.label }.toSet()
        val log = VisitedLog(app)
        assertTrue(expected.isNotEmpty())
        assertEquals(expected, log.all().map { it.label }.toSet())
        vm.openCo2()
        assertEquals(log.all(), s.visited)
        val c = CarboData.open(app)!!
        val saved = Backup.export(c, Prefs(app), Co2Ledger(app), log)
        vm.clearVisited()
        assertTrue(log.all().isEmpty())
        val today = LocalDate.now(LOCAL_ZONE)
        val summary = Backup.import(c, Prefs(app), Co2Ledger(app), log, saved, today)
        assertEquals(expected.size, summary.visited)
        assertEquals(s.visited.size, 0)
        assertEquals(expected, log.all().map { it.label }.toSet())
        assertEquals(0, Backup.import(c, Prefs(app), Co2Ledger(app), log, saved, today).visited)
    }

    @Test
    fun `gare vue de près, comptée seulement après avoir roulé`() {
        gps()
        vm.onLocationPermission(true)
        search("Nation", "La Défense")
        val ridden = s.plans.indexOfFirst { p -> VisitedLog.stationsOf(p, s.lines).size >= 2 }
        assertTrue("trajet sur rails", ridden >= 0)
        vm.select(ridden)
        rule.onNodeWithText("Y aller").performClick()
        waitFor("suivi") { s.following && s.guide != null }
        val stations = VisitedLog.stationsOf(s.selectedPlan!!, s.lines).map { vm.station(it)!! }
        val log = VisitedLog(app)
        val first = GeoPoint(stations[0].lat, stations[0].lon)
        fix(first)
        assertTrue("devant la gare, sans prendre le train", log.all().isEmpty())
        fix(GeoPoint((first.lat + stations[1].lat) / 2, (first.lon + stations[1].lon) / 2), speed = 15f)
        // Trajet arrêté en route : la gare de départ reste dans la collection.
        vm.stopFollowing()
        assertEquals(listOf(stations[0].label), log.all().map { it.label })
    }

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

    @Test
    fun `favori depuis ma position sans localisation, la recherche dit pourquoi`() {
        vm.edit(Field.TO, "Nation")
        waitFor("Nation") { s.suggestions.isNotEmpty() }
        val nation = s.suggestions.first()
        vm.open(Screen.HOME)
        vm.openTrip(FavTrip(null, nation.idx))
        rule.waitForIdle()
        assertEquals(Screen.SEARCH, s.screen)
        rule.onNodeWithText("Position inconnue : active la localisation ou choisis une gare.").assertExists()
        rule.onNodeWithText("Activer la localisation").assertExists()
        vm.onLocationPermission(true)
        assertNull("message périmé", s.error)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `rappel de départ, la notification rouvre le trajet, Y aller le retire`() {
        vm.startSearch(Field.FROM)
        vm.chooseAddress(address)
        choose(Field.TO, "La Défense")
        vm.setWhen(tuesday, 8 * 60 + 30)
        val plan = plans().first()
        vm.select(0)
        assertEquals(Reminder.LEADS, vm.reminderLeads(s))
        vm.setReminder(10)
        ShadowLooper.idleMainLooper()
        val r = vm.reminder(s)!!
        assertEquals(plan.depart.toInt(), r.minute)
        assertEquals("Rue de Picpus → ${(s.to as Endpoint.At).station.label}", r.trip)
        val to = s.to
        rule.waitForIdle()
        capture("10-rappel-detail")

        // Le lendemain, dans une app rouverte par la notification.
        vm.clearAll()
        vm.postponeOfflineMap()
        vm.open(Screen.HOME)
        rule.waitForIdle()
        rule.onNodeWithText(r.trip).assertExists()
        capture("10-rappel-accueil")
        vm.openFromNotification(Reminders.OPEN + r.json())
        assertEquals(tuesday to plan.depart.toInt(), s.dayOffset to s.minutes)
        assertEquals(to, s.to)
        assertTrue("même trajet", plans().any { it.depart == plan.depart && it.arrive == plan.arrive })
        vm.select(s.plans.indexOfFirst { it.depart == plan.depart && it.arrive == plan.arrive })
        assertEquals(r, vm.reminder(s))

        gps()
        vm.onLocationPermission(true)
        vm.startFollowing()
        ShadowLooper.idleMainLooper()
        assertEquals(emptyList<Reminder>(), s.reminders)
        vm.stopFollowing()
    }

    @Test
    fun `rappel au départ de Ma position, la recherche attend le GPS`() {
        val defense = ReminderPlace("La Défense", 48.8919, 2.2380)
        gps()
        vm.onLocationPermission(true)
        val at = System.currentTimeMillis() + 3_600_000
        vm.openReminder(Reminder(at, at + 1_800_000, LocalDate.now(PARIS).toEpochDay() + tuesday, 510, 10, "", "", null, defense))
        assertEquals(Screen.SEARCH, s.screen)
        assertNull(s.error)
        fix(GeoPoint(address.lat, address.lon))
        assertTrue(plans().isNotEmpty())
        assertEquals(tuesday to 510, s.dayOffset to s.minutes)
    }

    @Test
    fun `sur la carte, un véhicule suit le tracé de sa ligne`() {
        choose(Field.FROM, "Nation")
        choose(Field.TO, "La Défense")
        vm.plan()
        waitFor("trajets") { s.plans.isNotEmpty() && !s.searching }
        vm.select(0)
        val rides = s.selectedPlan!!.legs.withIndex().filter { it.value.kind == LegType.RIDE }
        waitFor("tracés") { s.rideShapes.isNotEmpty() }
        assertTrue(rides.any { (i, leg) -> s.mapPlan!!.legs[i].path.size > leg.stations.size })
        // Le guidage compte les arrêts : son trajet ne change pas.
        rides.forEach { (i, leg) -> assertEquals(leg.stations.size, s.guidedPlan!!.legs[i].path.size) }
    }

    @Test
    fun `chemin à pied redemandé quand le réseau revient`() {
        val realOpen = WalkRouter.open
        var online = false
        WalkRouter.open = { url -> if (online) Reply(url) else throw IOException("hors ligne") }
        try {
            vm.startSearch(Field.FROM)
            vm.chooseAddress(address)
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
            shadowOf(cm).networkCallbacks.forEach { it.onCapabilitiesChanged(cm.activeNetwork!!, caps) }
            waitFor("chemin dans les rues") { s.streetPaths.isNotEmpty() }
        } finally {
            WalkRouter.open = realOpen
        }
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
}
