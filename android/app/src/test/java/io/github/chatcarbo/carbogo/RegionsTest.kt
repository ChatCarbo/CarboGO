package io.github.chatcarbo.carbogo

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onLast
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
 * Ajout puis retrait d'une région depuis les réglages, avec le vrai cœur Rust et les
 * paquets embarqués (out/). Ignoré sans paquets. Avec -Pcarbogo.captures, garde aussi
 * des captures (region-*.png).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w400dp-h860dp-xhdpi")
class RegionsTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val out: File? = System.getProperty("carbogo.captures")?.let(::File)

    private fun waitFor(what: String, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + 120_000
        while (!cond()) {
            if (System.currentTimeMillis() > end) throw AssertionError("délai dépassé : $what")
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            Thread.sleep(50)
        }
        rule.waitForIdle()
    }

    private fun shot(name: String) {
        val dir = out ?: return
        rule.waitForIdle()
        rule.onRoot().captureRoboImage(File(dir, "region-$name.png").path)
    }

    @Test
    fun `ajouter puis retirer le Centre-Val de Loire`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val packs = CarboData.available(app)
        val centre = packs.firstOrNull { it.id == "fr-cvl" }
        assumeTrue("paquets régionaux absents de out/", centre != null && packs.any { it.required })

        val vm = PlannerViewModel(app)
        val s = { vm.state.value }
        rule.setContent {
            CompositionLocalProvider(LocalInspectionMode provides true) { CarboGoTheme { CarboApp(vm) } }
        }
        // Vérification des horaires au lancement comprise : les cases sont inactives pendant ce temps.
        waitFor("chargement") { !s().loading && !s().dataBusy && s().dataNote != null }
        assertEquals(listOf("fr-idfm"), s().regions.filter { it.on }.map { it.id })
        val find = { name: String ->
            vm.edit(Field.TO, name)
            waitFor("recherche $name") { s().suggestions.isNotEmpty() }
            s().suggestions.first()
        }
        vm.addPlace("Maison", find("Gare de Lyon").idx)
        vm.clearAll()

        // Ajout, depuis l'écran des réglages.
        vm.open(Screen.PREFS)
        rule.waitForIdle()
        shot("1-avant")
        rule.onNodeWithText(centre!!.name).performScrollTo().performClick()
        waitFor("ajout") { s().dataNote == "Région ajoutée" && !s().dataBusy }
        assertEquals(setOf("fr-idfm", "fr-trains", "fr-cvl"), s().regions.filter { it.on }.map { it.id }.toSet())
        assertTrue("trains nécessaires aux cars", s().regions.first { it.id == "fr-trains" }.locked)
        assertEquals("Gare de Lyon", vm.station(s().places.single().station)?.name)
        shot("2-apres")

        // Un jour de semaine ordinaire, de Chartres au métro.
        val today = LocalDate.now(PARIS)
        val offset = (1..13).first { today.plusDays(it.toLong()).dayOfWeek == DayOfWeek.TUESDAY }
        vm.startSearch(Field.FROM)
        vm.edit(Field.FROM, "Chartres")
        waitFor("Chartres") { s().suggestions.isNotEmpty() }
        val chartres = s().suggestions.first()
        assertEquals("Chartres", chartres.name)
        vm.choose(chartres)
        vm.choose(find("Nation"))
        vm.setWhen(offset, 8 * 60)
        waitFor("itinéraires") { !s().searching && s().plans.isNotEmpty() }
        val direct = s().plans.indexOfFirst { p -> p.legs.any { it.line?.let(s().lines::get)?.network == "TER" } }
        assertTrue("un TER part de Chartres", direct >= 0)
        assertTrue(Navigo.exitStation(s().plans[direct], vm::station) != null)
        shot("3-trajets")
        vm.select(direct)
        waitFor("détail") { s().screen == Screen.DETAIL }
        shot("4-detail")

        // Retrait : retour à l'Île-de-France seule, favori compris.
        vm.clearAll()
        vm.setRegion("fr-cvl", false)
        waitFor("retrait") { s().dataNote == "Région retirée" && !s().dataBusy }
        assertEquals(listOf("fr-idfm"), CarboData.installed(app)!!.packs.map { it.id })
        assertTrue(s().lines.values.all { it.network.isEmpty() })
        assertEquals("Gare de Lyon", vm.station(s().places.single().station)?.name)
        assertFalse(CarboData.hasUpdate(app))
    }

    @Test
    fun `toutes les régions ensemble`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val packs = CarboData.available(app)
        assumeTrue("paquets régionaux absents de out/", packs.any { it.id == "fr-ges" } && packs.any { it.required })

        val vm = PlannerViewModel(app)
        val s = { vm.state.value }
        rule.setContent {
            CompositionLocalProvider(LocalInspectionMode provides true) { CarboGoTheme { CarboApp(vm) } }
        }
        // Vérification des horaires au lancement comprise : les cases sont inactives pendant ce temps.
        waitFor("chargement") { !s().loading && !s().dataBusy && s().dataNote != null }
        val wanted = packs.filter { !it.required }.map { it.id }.filter { it != "fr-trains" }
        wanted.forEach { id ->
            waitFor("ajout de $id") {
                // Sans effet tant que l'ajout précédent n'est pas tout à fait terminé.
                if (!s().dataBusy && !s().regions.first { it.id == id }.on) vm.setRegion(id, true)
                !s().dataBusy && s().regions.first { it.id == id }.on
            }
        }
        assertEquals(packs.map { it.id }.toSet(), s().regions.filter { it.on }.map { it.id }.toSet())
        val networks = s().lines.values.map { it.network }.toSet()
        listOf("TER", "Rémi", "Oise", "Aisne", "Nomad", "Mobigo", "Fluo").forEach {
            assertTrue("réseau absent : $it", it in networks)
        }
        vm.open(Screen.PREFS)
        rule.waitForIdle()
        rule.onNodeWithText(packs.last().name).performScrollTo()
        shot("5-toutes")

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

        // TGV et OUIGO : écartés par défaut, proposés d'un geste, avec la réservation.
        val withTgv = { s().plans.indexOfFirst { p -> p.legs.any { it.line?.let(s().lines::get)?.mode == MODE_TGV } } }
        vm.setWhen(monday, 16 * 60 + 30)
        waitFor("trajets sans TGV") { !s().searching && !s().searchingNext }
        assertEquals(-1, withTgv())
        assertTrue(s().tgvLeftOut)
        vm.setWhen(monday, 21 * 60 + 35)
        waitFor("plus de trajet") { !s().searching && !s().searchingNext }
        shot("7-offre-tgv")
        rule.onNodeWithText("Chercher aussi en TGV et OUIGO").performScrollTo().performClick()
        waitFor("recherche avec TGV") { s().tgv && !s().searching && !s().searchingNext }
        vm.setWhen(monday, 16 * 60 + 30)
        waitFor("trajets en TGV") { !s().searching && withTgv() >= 0 }
        shot("8-trajets-tgv")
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
