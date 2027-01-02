package io.github.chatcarbo.carbogo

import android.app.Application
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.sun.net.httpserver.HttpServer
import io.github.chatcarbo.carbogo.ui.CarboGoTheme
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Nouvelle version de l'app, variante GitHub (-Pcarbogo.maj=github). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "fr-rFR")
class AppUpdateTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
    private val real = AppUpdate.tagsUrl
    private val asked = AtomicInteger()
    private var status = 200
    private val hour = 3_600_000L
    private val t0 = 1_800_000_000_000L

    private fun tags(vararg names: String) = names.joinToString(",", "[", "]") { """{"ref":"refs/tags/$it","object":{"type":"commit"}}""" }
    private var body = tags("v1.0.9", "v2.0.0-beta.2", "v2.9.0", "v2.10.0", "video-y-aller")

    @Before
    fun servir() {
        server.createContext("/") { x ->
            asked.incrementAndGet()
            val b = body.toByteArray()
            x.sendResponseHeaders(status, b.size.toLong())
            x.responseBody.use { it.write(b) }
        }
        server.start()
        AppUpdate.tagsUrl = "http://127.0.0.1:${server.address.port}/"
    }

    @After
    fun fermer() {
        AppUpdate.tagsUrl = real
        server.stop(0)
    }

    @Test
    fun `seule une version stable plus récente est proposée`() {
        assertEquals(AppVersion(2, 10, 0), AppUpdate.latest(body))
        assertEquals("2.10.0", AppUpdate(app).toOffer("2.9.0", t0).toString())
        assertNull(AppUpdate(app).toOffer("2.10.0", t0))
        assertNull(AppUpdate(app).toOffer("3.0.0", t0))
        assertNull(AppUpdate(app).toOffer("2.0.0-beta.2", t0))
    }

    @Test
    fun `une lecture et un message par jour au plus`() {
        val u = AppUpdate(app)
        u.toOffer("2.9.0", t0)
        u.asked(t0)
        assertNull(u.toOffer("2.9.0", t0 + hour))
        assertEquals(1, asked.get())
        assertEquals("2.10.0", u.toOffer("2.9.0", t0 + 21 * hour).toString())
        assertEquals(2, asked.get())
    }

    @Test
    fun `GitHub en panne, rien n'est proposé et l'app réessaie à l'ouverture suivante`() {
        status = 403
        assertNull(AppUpdate(app).toOffer("2.9.0", t0))
        status = 200
        assertEquals("2.10.0", AppUpdate(app).toOffer("2.9.0", t0 + 1000).toString())
    }

    @Test
    fun `le message mène à la page de la version`() {
        body = tags("v99.0.0")
        rule.setContent { CarboGoTheme { AppUpdatePrompt(ready = true) } }
        rule.waitUntil(10_000) { runCatching { rule.onNodeWithText("Mettre à jour").assertExists() }.isSuccess }
        rule.onNodeWithText("Mettre à jour").performClick()
        val sent = shadowOf(app).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, sent.action)
        assertEquals("https://github.com/ChatCarbo/CarboGO/releases/tag/v99.0.0", sent.dataString)
        rule.onNodeWithText("Mettre à jour").assertDoesNotExist()
    }
}
