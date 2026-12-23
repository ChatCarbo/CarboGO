package io.github.chatcarbo.carbogo

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.test.core.app.ApplicationProvider
import com.sun.net.httpserver.HttpServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetworkCapabilities
import java.net.InetAddress
import java.net.InetSocketAddress
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** Relais en panne, quota PRIM épuisé ou téléphone hors ligne : raisons et messages. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PanneTempsReelTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private var status = 200
    private var body = "{}"
    private var modified: Instant? = null

    private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
        createContext("/") { x ->
            modified?.let { x.responseHeaders.add("Last-Modified", DateTimeFormatter.RFC_1123_DATE_TIME.format(it.atOffset(ZoneOffset.UTC))) }
            val bytes = body.toByteArray()
            x.sendResponseHeaders(status, if (status == 304) -1 else bytes.size.toLong())
            if (status != 304) x.responseBody.write(bytes)
            x.close()
        }
        start()
    }
    private val url = "http://127.0.0.1:${server.address.port}"
    private fun client() = RealtimeClient(app, url)

    @After
    fun arrete() = server.stop(0)

    private fun panne(code: Int, reponse: String): String? {
        status = code
        body = reponse
        return Outage.of(client().arrivals(listOf("1", "2")).values)
    }

    @Test
    fun relais_en_erreur() {
        assertEquals("erreur 503", panne(503, "{}"))
        assertEquals(Outage.QUOTA, panne(429, "error code: 1027"))
    }

    @Test
    fun page_web_a_la_place_du_relais_ne_plante_pas() {
        assertEquals(Outage.UNREADABLE, panne(200, "<html>Wi-Fi</html>"))
        val c = client()
        assertNull(c.traffic())
        assertEquals(Outage.UNREADABLE, c.trafficError)
    }

    @Test
    fun quota_prim_epuise() {
        assertEquals("quota", panne(200, """{"stops":{"1":{"error":"quota"},"2":{"error":"quota"}}}"""))
    }

    @Test
    fun une_zone_qui_repond_suffit() {
        assertNull(panne(200, """{"stops":{"1":{"error":"quota"},"2":{"visits":[]}}}"""))
    }

    @Test
    fun relais_injoignable_ou_telephone_hors_ligne() {
        server.stop(0)
        val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val reseau = ShadowNetworkCapabilities.newInstance()
        shadowOf(cm).setNetworkCapabilities(cm.activeNetwork, reseau)
        assertEquals(Outage.OFFLINE, Outage.of(client().arrivals(listOf("1")).values))
        shadowOf(reseau).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        assertEquals(Outage.UNREACHABLE, Outage.of(client().arrivals(listOf("1")).values))
    }

    @Test
    fun info_trafic_recente_puis_figee() {
        body = """{"disruptions":[],"lines":[]}"""
        modified = Instant.now().minusSeconds(50 * 60)
        client().let {
            assertNotNull(it.traffic())
            assertNull(it.trafficError)
        }
        // Le relais répond toujours, mais PRIM ne lui donne plus rien depuis 3 h.
        java.io.File(app.filesDir, "trafic.json").setLastModified(0)
        modified = Instant.now().minusSeconds(3 * 3600)
        for (code in listOf(200, 304)) {
            status = code
            val c = client()
            val t = c.traffic()!!
            assertEquals(Outage.STALE, c.trafficError)
            assertEquals(180.0, (System.currentTimeMillis() - t.updatedMs) / 60_000.0, 1.0)
        }
    }

    @Test
    fun messages() {
        val relais = Outage.arrivals("erreur 503", personalKey = false)
        assertTrue(relais, "horaires prévus restent valables" in relais && "votre propre clé PRIM" in relais)
        // Sans réseau, une clé ne changerait rien ; avec une clé, inutile d'en proposer une.
        assertFalse("clé" in Outage.arrivals(Outage.OFFLINE, personalKey = false))
        assertTrue("quota de votre clé" in Outage.arrivals(Outage.QUOTA, personalKey = true))
        assertTrue("Vérifiez-la" in Outage.traffic(Outage.KEY, personalKey = true))
    }
}
