package io.github.chatcarbo.carbogo

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.chatcarbo.carbogo.ui.CarboApp
import io.github.chatcarbo.carbogo.ui.CarboGoTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.DayOfWeek
import java.time.LocalDate

/**
 * Régions ajoutées au premier besoin, avec le vrai cœur Rust et les
 * paquets embarqués (out/). Ignoré sans -Pcarbogo.essai=v2, qui embarque toutes les régions. Avec -Pcarbogo.captures, garde aussi
 * des captures (region-*.png).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w400dp-h860dp-xhdpi")
class RegionsTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val out: File? = System.getProperty("carbogo.captures")?.let(::File)

    private fun waitFor(what: String, timeoutMs: Long = 120_000, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (!cond()) {
            if (System.currentTimeMillis() > end) throw AssertionError("délai dépassé : $what")
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            Thread.sleep(50)
        }
        rule.waitForIdle()
    }

    /** Sans horaires, rien à tester ; mais l'app d'essai embarque toutes les régions, et la CI doit s'en servir. */
    private fun needRegions(app: Application) {
        val ids = CarboData.available(app).map { it.id }
        assumeTrue("aucun horaire dans out/", "fr-idfm" in ids)
        if (BuildConfig.ESSAI) assertTrue("régions absentes de l'APK d'essai : $ids", "fr-ges" in ids)
        assumeTrue("version publiée : régions à télécharger", "fr-ges" in ids)
    }

    private fun shot(name: String) {
        val dir = out ?: return
        rule.waitForIdle()
        rule.onRoot().captureRoboImage(File(dir, "region-$name.png").path)
    }

    @Test
    fun `de Chartres au métro, sans rien régler`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        needRegions(app)

        val vm = PlannerViewModel(app)
        val s = { vm.state.value }
        rule.setContent {
            CompositionLocalProvider(LocalInspectionMode provides true) { CarboGoTheme { CarboApp(vm) } }
        }
        // Vérification des horaires au lancement comprise.
        waitFor("chargement") { !s().loading && !s().dataBusy && s().dataNote != null }
        // Au départ, les trains seulement.
        val installed = { CarboData.installed(app)!!.packs.map { it.id }.toSet() }
        assertEquals(setOf("fr-trains"), installed())
        assertFalse(CarboData.hasUpdate(app))

        // Un jour de semaine ordinaire, de Chartres au métro.
        val today = LocalDate.now(PARIS)
        val offset = (1..13).first { today.plusDays(it.toLong()).dayOfWeek == DayOfWeek.TUESDAY }
        vm.startSearch(Field.FROM)
        vm.edit(Field.FROM, "Chartres")
        waitFor("Chartres") { s().suggestions.isNotEmpty() }
        val chartres = s().suggestions.first()
        assertEquals("Chartres", chartres.name)
        vm.choose(chartres)
        vm.edit(Field.TO, "Nation")
        waitFor("arrêts d'Île-de-France") { s().regionStops.any { it.name == "Nation" } }
        // La station avant les « Route Nationale » des cars TER, et pas de forfait Navigo sans l'Île-de-France.
        assertTrue(s().regionStopsFirst)
        assertFalse(s().navigoKnown)
        shot("2-ile-de-france")
        vm.chooseRegionStop(s().regionStops.first { it.name == "Nation" && it.region == "Île-de-France" })
        vm.setWhen(offset, 8 * 60)
        waitFor("itinéraires") { s().regions.size == 2 && s().regionAdd == null && !s().searching && s().plans.isNotEmpty() }
        // Chartres et Nation ont fait venir leurs deux régions, et elles seules ; la recherche est restée.
        assertEquals(listOf("Centre-Val de Loire", "Île-de-France"), s().regions)
        assertEquals("Nation", (s().to as Endpoint.At).station.name)
        assertTrue(s().navigoKnown)
        assertEquals(setOf("fr-idfm", "fr-trains", "fr-cvl"), installed())
        assertEquals("Chartres", (s().from as Endpoint.At).station.name)
        assertEquals(offset, s().dayOffset)
        val direct = s().plans.indexOfFirst { p -> p.legs.any { it.line?.let(s().lines::get)?.network == "TER" } }
        assertTrue("un TER part de Chartres", direct >= 0)
        assertTrue(Navigo.exitStation(s().plans[direct], vm::station) != null)
        shot("3-trajets")
        vm.select(direct)
        waitFor("détail") { s().screen == Screen.DETAIL }
        shot("4-detail")
    }

    @Test
    fun `un arrêt et un favori d'une région pas encore là`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        needRegions(app)
        Prefs(app).regions = setOf(CarboData.IDFM)
        val vm = PlannerViewModel(app)
        val s = { vm.state.value }
        rule.setContent {
            CompositionLocalProvider(LocalInspectionMode provides true) { CarboGoTheme { CarboApp(vm) } }
        }
        waitFor("chargement") { !s().loading && !s().dataBusy && s().dataNote != null }
        vm.startSearch(Field.FROM)
        vm.edit(Field.FROM, "Chatelet")
        waitFor("Châtelet") { s().suggestions.isNotEmpty() }
        vm.choose(s().suggestions.first())
        vm.edit(Field.TO, "theatre des arts")
        waitFor("arrêts des régions") { s().regionStops.isNotEmpty() }
        shot("10-arret-voisin")
        val stop = s().regionStops.first { it.region == "Normandie" && it.name == "Théâtre des Arts" }
        vm.chooseRegionStop(stop)
        // Pas encore une gare, déjà une destination ; elle devient une gare une fois la région là.
        assertTrue(s().to is Endpoint.Place)
        waitFor("Normandie") { "Normandie" in s().regions && s().regionAdd == null }
        waitFor("gare") { s().to is Endpoint.At }
        val station = (s().to as Endpoint.At).station
        vm.addPlace("Rouen", station.idx)
        rule.waitForIdle()

        // Sauvegarde, puis nouveau téléphone sans la Normandie : l'import la fait revenir.
        val saved = Backup.export(CarboData.open(app)!!, Prefs(app), Co2Ledger(app))
        assertTrue(Backup.areas(saved).isNotEmpty())
        vm.removePlace(s().places.single())
        vm.clearAll()
        vm.open(Screen.HOME)
        vm.clearRegions()
        waitFor("régions retirées") { s().regions.isEmpty() && !CarboData.hasUpdate(app) }
        val file = File(app.cacheDir, "sauvegarde.json").apply { writeText(saved) }
        vm.importData(android.net.Uri.fromFile(file))
        waitFor("import") { s().places.isNotEmpty() }
        assertEquals(station.name, vm.station(s().places.single().station)!!.name)
        assertTrue("Normandie" in s().regions)
    }

    /** Premier lancement : cocher une région garde sa carte et ajoute ses horaires. */
    @Test
    fun `une région choisie au premier lancement`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        needRegions(app)
        val vm = PlannerViewModel(app)
        val s = { vm.state.value }
        rule.setContent {
            CompositionLocalProvider(LocalInspectionMode provides true) { CarboGoTheme { CarboApp(vm) } }
        }
        waitFor("chargement") { !s().loading && !s().dataBusy && s().dataNote != null }
        waitFor("choix proposé") { rule.onAllNodes(hasText("Cartes et temps réel")).fetchSemanticsNodes().isNotEmpty() }
        out?.let { rule.onNode(androidx.compose.ui.test.isDialog()).captureRoboImage(File(it, "region-20-choix.png").path) }
        // Petit forfait : temps réel des régions coupé (deuxième interrupteur, après la carte).
        rule.onAllNodes(isToggleable())[1].performScrollTo().performClick()
        rule.onNodeWithText("Normandie").assertDoesNotExist()
        rule.onNodeWithText("Garder une région entière").performScrollTo().performClick()
        rule.onNodeWithText("Normandie").performScrollTo().performClick()
        rule.onNodeWithText("1 région entière", substring = true).assertExists()
        out?.let { rule.onNode(androidx.compose.ui.test.isDialog()).captureRoboImage(File(it, "region-21-choix-region.png").path) }
        rule.onNodeWithText("Télécharger et continuer").performClick()
        waitFor("horaires de Normandie") { s().regions == listOf("Normandie") }
        assertFalse(s().offlineAsk)
        assertTrue(s().offlineOn)
        assertEquals(setOf("nor"), Prefs(app).mapRegions)
        assertFalse(s().regionalLive || Prefs(app).regionalLive)
        vm.open(Screen.PREFS)
        rule.waitForIdle()
        rule.onNodeWithText("Carte hors ligne").performScrollTo().performClick()
        rule.onNodeWithText("Garder une région entière…").performScrollTo().performClick()
        shot("22-reglages-cartes")
        rule.onNodeWithContentDescription("Retirer Normandie").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(emptySet<String>(), Prefs(app).mapRegions)
        // Ses horaires restent.
        assertEquals(listOf("Normandie"), s().regions)
    }

    /** Outre-mer : la région s'ajoute comme les autres, et l'app passe à l'heure locale. */
    @Test
    fun `de Saint-Denis à Saint-Pierre de La Réunion`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        needRegions(app)
        val vm = PlannerViewModel(app)
        val s = { vm.state.value }
        rule.setContent {
            CompositionLocalProvider(LocalInspectionMode provides true) { CarboGoTheme { CarboApp(vm) } }
        }
        waitFor("chargement") { !s().loading && !s().dataBusy && s().dataNote != null }
        try {
            for ((field, city) in listOf(Field.FROM to "Saint-Denis", Field.TO to "Saint-Pierre")) {
                vm.startSearch(field)
                vm.edit(field, "$city gare routiere")
                waitFor(city) { s().regionStops.any { it.region == "La Réunion" && it.city == city } }
                vm.chooseRegionStop(s().regionStops.first { it.region == "La Réunion" && it.city == city })
            }
            val today = LocalDate.now(PARIS)
            vm.setWhen((1..13).first { today.plusDays(it.toLong()).dayOfWeek == DayOfWeek.TUESDAY }, 8 * 60)
            waitFor("itinéraires") { "La Réunion" in s().regions && s().regionAdd == null && !s().searching && s().plans.isNotEmpty() }
            assertEquals("Indian/Reunion", LOCAL_ZONE.id)
            assertEquals("Indian/Reunion", Prefs(app).zone)
            assertTrue(s().plans.any { p -> p.legs.any { it.line?.let(s().lines::get)?.network == "Car Jaune" } })
            shot("30-la-reunion")
        } finally {
            Territory.restore(null)
        }
    }

    /** Nouméa n'est dans aucun paquet : l'app le dit, au lieu d'un « Aucun trajet trouvé » qui fait chercher une carte. */
    @Test
    fun `un lieu sans horaires, et un lieu trop loin d'un arrêt`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        needRegions(app)
        val vm = PlannerViewModel(app)
        val s = { vm.state.value }
        rule.setContent {
            CompositionLocalProvider(LocalInspectionMode provides true) { CarboGoTheme { CarboApp(vm) } }
        }
        waitFor("chargement") { !s().loading && !s().dataBusy && s().dataNote != null }
        fun plan(from: Address, to: Address) {
            vm.startSearch(Field.FROM)
            vm.chooseAddress(from)
            vm.startSearch(Field.TO)
            vm.chooseAddress(to)
            vm.setWhen(1, 8 * 60)
            waitFor("recherche finie") { s().regionAdd == null && !s().searching && !s().searchingNext && s().noService.isNotEmpty() }
            assertTrue(s().plans.isEmpty())
        }
        val noumea = Address("Rue de Sébastopol", "98800 Nouméa", -22.2711, 166.4416, city = "Nouméa")
        plan(noumea, Address("Route de l'Anse Vata", "98800 Nouméa", -22.3000, 166.4470, city = "Nouméa"))
        assertEquals(listOf(NoService("Nouméa", outside = true)), s().noService)
        rule.onNodeWithText("CarboGO ne couvre pas encore cet endroit : Nouméa.").assertIsDisplayed()
        shot("31-noumea")
        // Au large de la Camargue : des arrêts existent dans la région, mais aucun à pied.
        plan(Address("Au large", "", 43.25, 4.50), Address("Anse Vata", "98800 Nouméa", -22.3000, 166.4470, city = "Nouméa"))
        assertEquals(listOf(NoService("Au large", outside = false), NoService("Nouméa", outside = true)), s().noService)
    }

    /** Version publiée : la région se télécharge. Hors ligne d'abord, puis « Réessayer » avec le réseau revenu. */
    @Test
    fun `région hors ligne puis téléchargée`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val ids = CarboData.available(app).map { it.id }
        assumeTrue("aucun horaire dans out/", "fr-idfm" in ids)
        assumeTrue("app d'essai : régions déjà dans l'APK", "fr-cvl" !in ids)
        val packs = File("../../out")
        val asked = java.util.concurrent.CopyOnWriteArrayList<String>()
        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/donnees-v${CarboData.FORMAT}/") { x ->
            val name = x.requestURI.path.substringAfterLast('/')
            asked += name
            val bytes = File(packs, name).readBytes()
            x.sendResponseHeaders(200, bytes.size.toLong())
            x.responseBody.use { it.write(bytes) }
        }
        Prefs(app).regions = setOf(CarboData.IDFM)
        val before = DataUpdater.dataUrl
        // Port fermé : personne ne répond, comme sans réseau.
        DataUpdater.dataUrl = "http://127.0.0.1:1"
        try {
            val vm = PlannerViewModel(app)
            val s = { vm.state.value }
            rule.setContent {
                CompositionLocalProvider(LocalInspectionMode provides true) { CarboGoTheme { CarboApp(vm) } }
            }
            waitFor("chargement") { !s().loading && !s().dataBusy && s().dataNote != null }
            vm.startSearch(Field.TO)
            vm.edit(Field.TO, "Nation")
            waitFor("Nation") { s().suggestions.isNotEmpty() }
            vm.choose(s().suggestions.first())
            vm.startSearch(Field.FROM)
            vm.edit(Field.FROM, "Chartres")
            waitFor("Chartres") { s().suggestions.isNotEmpty() }
            vm.choose(s().suggestions.first())
            val offset = (1..13).first { LocalDate.now(PARIS).plusDays(it.toLong()).dayOfWeek == DayOfWeek.TUESDAY }
            vm.setWhen(offset, 8 * 60)
            waitFor("échec annoncé") { s().regionAdd?.status == RegionAdd.Status.FAILED && !s().searching }
            assertEquals("hors ligne", s().regionAdd!!.reason)
            assertTrue("les trains répondent déjà", s().plans.isNotEmpty())
            shot("11-hors-ligne")

            server.start()
            DataUpdater.dataUrl = "http://127.0.0.1:${server.address.port}"
            rule.onNodeWithText("Réessayer").performClick()
            waitFor("région téléchargée") { s().regions == listOf("Centre-Val de Loire", "Île-de-France") && s().regionAdd == null }
            waitFor("trajets recalculés") { !s().searching && s().plans.isNotEmpty() }
            assertEquals(Screen.RESULTS, s().screen)
            assertEquals("Chartres", (s().from as Endpoint.At).station.name)
            // Rien d'autre que le manifeste et la région : pas les horaires d'Île-de-France.
            assertTrue(asked.toString(), asked.all { it == "manifest.json" || "-cvl." in it })
            assertEquals(3, asked.size)
        } finally {
            DataUpdater.dataUrl = before
            server.stop(0)
        }
    }

    @Test
    fun `toutes les régions et les TGV`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        needRegions(app)

        val vm = PlannerViewModel(app)
        val s = { vm.state.value }
        rule.setContent {
            CompositionLocalProvider(LocalInspectionMode provides true) { CarboGoTheme { CarboApp(vm) } }
        }
        // Vérification des horaires au lancement comprise.
        waitFor("chargement") { !s().loading && !s().dataBusy && s().dataNote != null }
        vm.addAllRegions()
        // Toute la France à fusionner : plus d'une minute sur un ordinateur lent.
        waitFor("toutes les régions", timeoutMs = 400_000) { s().regions.size >= 13 && s().regionAdd == null }
        val networks = s().lines.values.map { it.network }.toSet()
        listOf("TER", "Rémi", "Oise", "Aisne", "Nomad", "Mobigo", "Fluo", "Aléop", "BreizhGo", "TBM", "Tisséo", "TAG", "ZOU !").forEach {
            assertTrue("réseau absent : $it", it in networks)
        }
        vm.open(Screen.PREFS)
        rule.waitForIdle()
        rule.onNodeWithText("Mesures").performScrollTo().performClick()
        waitFor("mesures de l'app d'essai") {
            rule.onAllNodes(hasText("Mémoire en ce moment", substring = true)).fetchSemanticsNodes().isNotEmpty()
        }
        shot("5-reglages")
        rule.onNodeWithText("Régions").assertDoesNotExist()
        rule.onNodeWithText("Proposer les TGV et OUIGO").assertDoesNotExist()

        // Le soir, plus aucun train ne mène d'Épernon à Metz : l'app le dit et propose le lendemain.
        val find = { name: String ->
            vm.edit(Field.TO, name)
            waitFor("recherche $name") { s().suggestions.any { it.name == name } }
            s().suggestions.first { it.name == name }
        }
        val from = find("Épernon")
        val metz = find("Metz")
        vm.startSearch(Field.FROM)
        vm.choose(from)
        vm.choose(metz)
        val today = LocalDate.now(PARIS)
        val monday = (1..10).first { today.plusDays(it.toLong()).dayOfWeek == DayOfWeek.MONDAY }
        vm.setWhen(monday, 21 * 60 + 35)
        waitFor("prochain trajet") { !s().searching && !s().searchingNext }
        assertTrue(s().plans.isEmpty())
        assertEquals(monday + 1, s().nextTrip!!.dayOffset)
        assertTrue("départ inutilement tôt", s().nextTrip!!.depart >= 5 * 60)
        shot("6-aucun-trajet")
        rule.onNodeWithText("Voir ce trajet").performScrollTo().performClick()
        waitFor("trajets du lendemain") { !s().searching && s().plans.isNotEmpty() }
        assertEquals(monday + 1, s().dayOffset)

        // « Arriver à » trop tôt : le premier trajet du jour demandé, même s'il arrive plus tard.
        vm.setWhen(monday, 7 * 60)
        vm.setArriveBy(true)
        waitFor("arrivée trop tôt") { !s().searching && !s().searchingNext }
        assertTrue(s().plans.isEmpty())
        assertEquals(monday, s().nextTrip!!.dayOffset)
        vm.showNextTrip()
        waitFor("trajets du jour") { !s().searching && s().plans.isNotEmpty() }
        assertFalse(s().arriveBy)

        // TGV et OUIGO : proposés d'office, avec la réservation, sans cacher les autres trains.
        val withTgv = { s().plans.indexOfFirst { p -> p.legs.any { it.line?.let(s().lines::get)?.mode == MODE_TGV } } }
        val est = find("Gare de l'Est")
        vm.startSearch(Field.FROM)
        vm.choose(est)
        vm.choose(metz)
        vm.setWhen(monday, 8 * 60)
        waitFor("trajets avec et sans TGV") { !s().searching && withTgv() >= 0 && s().plans.any { !s().needsBooking(it) } }
        rule.onAllNodes(hasScrollToNodeAction()).onLast().performScrollToNode(hasText("Sans réservation"))
        shot("7-sans-reservation")
        vm.select(withTgv())
        waitFor("détail du TGV") { s().screen == Screen.DETAIL }
        rule.onAllNodes(hasScrollToNodeAction()).onLast().performScrollToNode(hasText("Réserver sur SNCF Connect"))
        shot("9-detail-tgv")
        rule.onNodeWithText("Réserver sur SNCF Connect").performClick()
        val copied = app.getSystemService(android.content.ClipboardManager::class.java).primaryClip!!.getItemAt(0).text.toString()
        assertTrue(copied, copied.startsWith("De Paris à Metz le "))

        // Hors des cinq régions : Paris – Lyon direct.
        val paris = find("Gare de Lyon")
        val lyon = find("Lyon Part Dieu")
        vm.startSearch(Field.FROM)
        vm.choose(paris)
        vm.choose(lyon)
        vm.setWhen(monday, 8 * 60)
        waitFor("Paris - Lyon") { !s().searching && s().plans.isNotEmpty() }
        assertTrue(s().plans.any { p -> p.transfers == 0u && p.arrive - p.depart < 150u && p.legs.any { it.line?.let(s().lines::get)?.mode == MODE_TGV } })
    }
}
