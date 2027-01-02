package io.github.chatcarbo.carbogo

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import com.sun.net.httpserver.HttpServer
import io.github.chatcarbo.carbogo.ui.CarboApp
import io.github.chatcarbo.carbogo.ui.CarboGoTheme
import io.github.chatcarbo.carbogo.ui.dataStep
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Horaires de la semaine sur réseau mobile (retour de ChatCarbo du 02/01/2027) : permis par
 * défaut, et l'écran dit ce qui se passe, de la vérification à l'installation. Le réseau de
 * Robolectric est un réseau mobile. Ignoré sans paquets dans out/.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "fr-rFR-w400dp-h860dp-xhdpi")
class HorairesMobileTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val packs = File("../../out")

    /** Retient la deuxième moitié des horaires des trains, le temps de regarder l'écran. */
    private val gate = CountDownLatch(1)
    private val asked = java.util.concurrent.CopyOnWriteArrayList<String>()
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)

    @After
    fun fermer() {
        gate.countDown()
        DataUpdater.dataUrl = ""
        server.stop(0)
    }

    /** Les horaires embarqués, publiés de nouveau un an plus tard : plus récents, mêmes fichiers. */
    private fun publish() {
        val m = JSONObject(File(packs, "manifest.json").readText())
        val list = m.getJSONArray("packs")
        for (i in 0 until list.length()) list.getJSONObject(i).put("generated_at", "2099-01-01T00:00:00Z")
        server.executor = java.util.concurrent.Executors.newCachedThreadPool()
        server.createContext("/donnees-v${CarboData.FORMAT}/") { x ->
            val name = x.requestURI.path.substringAfterLast('/')
            asked += name
            val body = if (name == "manifest.json") m.toString().toByteArray() else File(packs, name).readBytes()
            x.sendResponseHeaders(200, body.size.toLong())
            x.responseBody.use {
                if (name.startsWith("timetable-")) {
                    it.write(body, 0, body.size / 2)
                    it.flush()
                    gate.await(60, TimeUnit.SECONDS)
                    it.write(body, body.size / 2, body.size - body.size / 2)
                } else {
                    it.write(body)
                }
            }
        }
        server.start()
        DataUpdater.dataUrl = "http://127.0.0.1:${server.address.port}"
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

    private fun open(online: Boolean = true): PlannerViewModel {
        assumeTrue("paquets absents de out/", CarboData.available(app).any { it.id == CarboData.BASE })
        Prefs(app).offlineMap = false
        publish()
        if (!online) server.stop(0)
        val vm = PlannerViewModel(app)
        rule.setContent {
            CompositionLocalProvider(LocalInspectionMode provides true) { CarboGoTheme { CarboApp(vm) } }
        }
        return vm
    }

    @Test
    fun `sur réseau mobile, les horaires se téléchargent sans rien régler et l'écran le dit`() {
        assertTrue(DataUpdater(app).metered())
        val vm = open()
        val s = { vm.state.value }
        assertTrue(s().dataMobile)
        vm.open(Screen.PREFS)
        waitFor("téléchargement à moitié") { (s().dataProgress ?: 0) >= 50 }
        rule.onNodeWithText("Horaires").performScrollTo().performClick()
        rule.onNodeWithText("Téléchargement : ${s().dataProgress} %").performScrollTo().assertExists()
        rule.onNodeWithText("Vérification…").assertDoesNotExist()
        System.getProperty("carbogo.captures")?.let { rule.onRoot().captureRoboImage(File(it, "horaires-telechargement.png").path) }
        gate.countDown()
        waitFor("installation") { dataStep(s()) == null && s().dataNote == "Nouveaux horaires installés" }
        rule.onNodeWithText("Vérifier maintenant").assertExists()
        assertNull(s().dataProgress)
        assertFalse(CarboData.hasUpdate(app))
    }

    @Test
    fun `premier lancement, les horaires se mettent à jour avant l'accueil`() {
        val vm = open()
        val s = { vm.state.value }
        waitFor("téléchargement à moitié") { (s().dataProgress ?: 0) >= 50 }
        rule.onNodeWithText("Mise à jour des horaires").assertExists()
        rule.onNodeWithText("Téléchargement : ${s().dataProgress} %").assertExists()
        rule.onNodeWithText("Où vas-tu ?").assertDoesNotExist()
        System.getProperty("carbogo.captures")?.let { rule.onRoot().captureRoboImage(File(it, "premier-lancement.png").path) }
        gate.countDown()
        waitFor("accueil") { !s().firstUpdate }
        rule.onNodeWithText("Où vas-tu ?").assertExists()
        assertFalse(CarboData.hasUpdate(app))
    }

    @Test
    fun `premier lancement, le voyageur peut passer et le téléchargement continue`() {
        val vm = open()
        val s = { vm.state.value }
        waitFor("téléchargement à moitié") { (s().dataProgress ?: 0) >= 50 }
        rule.onNodeWithText("Continuer sans attendre").performClick()
        rule.onNodeWithText("Où vas-tu ?").assertExists()
        gate.countDown()
        waitFor("installation") { dataStep(s()) == null && s().dataNote == "Nouveaux horaires installés" }
    }

    @Test
    fun `premier lancement sans réseau, l'accueil s'ouvre et la mise à jour repassera devant`() {
        val vm = open(online = false)
        waitFor("accueil") { !vm.state.value.loading && !vm.state.value.firstUpdate }
        rule.onNodeWithText("Où vas-tu ?").assertExists()
        assertEquals(0L, Prefs(app).dataCheckedAt)
    }

    @Test
    fun `horaires déjà vérifiés, l'accueil s'ouvre sans attendre`() {
        Prefs(app).dataCheckedAt = System.currentTimeMillis()
        val vm = open()
        waitFor("accueil") { !vm.state.value.loading }
        assertFalse(vm.state.value.firstUpdate)
        rule.onNodeWithText("Où vas-tu ?").assertExists()
    }

    @Test
    fun `réseau mobile coupé, le téléchargement reprend dès qu'il est permis`() {
        Prefs(app).dataMobile = false
        // Sinon, à moins de 3 jours de la fin des horaires, le réseau mobile sert quand même.
        assumeTrue("horaires de out/ trop vieux", CarboData.available(app).firstOrNull()?.lastDay?.isAfter(java.time.LocalDate.now(PARIS).plusDays(2)) == true)
        gate.countDown()
        val vm = open()
        val s = { vm.state.value }
        waitFor("attente du Wi-Fi") { s().dataNote?.contains("prochain Wi-Fi") == true && dataStep(s()) == null }
        assertTrue(asked.none { it.startsWith("timetable-") })
        assertTrue(Prefs(app).dataWaiting)
        // Vérifié à l'instant : l'interrupteur suffit pourtant à lancer le téléchargement.
        vm.setDataMobile(true)
        waitFor("installation") { dataStep(s()) == null && s().dataNote == "Nouveaux horaires installés" }
        assertEquals(1, asked.count { it.startsWith("timetable-trains") })
        assertFalse(Prefs(app).dataWaiting)
    }
}
