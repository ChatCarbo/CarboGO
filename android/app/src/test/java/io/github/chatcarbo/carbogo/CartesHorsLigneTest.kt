package io.github.chatcarbo.carbogo

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.sun.net.httpserver.HttpServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Cartes hors ligne de plusieurs régions : téléchargement, suppression et style réuni. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class CartesHorsLigneTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val files = HashMap<String, ByteArray>()
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
        createContext("/") { x ->
            val body = files[x.requestURI.path]
            x.sendResponseHeaders(if (body == null) 404 else 200, body?.size?.toLong() ?: -1)
            body?.let(x.responseBody::write)
            x.close()
        }
        start()
    }

    @After
    fun arrete() = server.stop(0)

    private fun carte(zone: OfflineZone) = OfflineMap(app, zone, "http://127.0.0.1:${server.address.port}")

    private fun style(id: String) = """{"version":8,"sources":{"osm":{"type":"vector","url":"pmtiles://{CARTE}/$id.pmtiles"}},
        "glyphs":"{CARTE}/fonts/{fontstack}/{range}.pbf","layers":[{"id":"fond","type":"background"},
        {"id":"bois","type":"fill","source":"osm"},{"id":"noms","type":"symbol","source":"osm"}]}"""

    /** Met une carte en ligne, au même endroit que publier-carte.sh. */
    private fun publier(zone: OfflineZone, version: String) {
        val zip = ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { z ->
                for ((name, text) in listOf("${zone.id}.pmtiles" to "tuiles", "style.json" to style(zone.id))) {
                    z.putNextEntry(ZipEntry(name))
                    z.write(text.toByteArray())
                }
            }
        }.toByteArray()
        val sum = MessageDigest.getInstance("SHA-256").digest(zip).joinToString("") { "%02x".format(it) }
        val idf = zone == OfflineZone.IDF
        val dir = if (idf) "/carte-v1" else "/cartes-regions-v1"
        val name = "carte-${zone.id}.$version.zip"
        files["$dir/$name"] = zip
        files[dir + if (idf) "/carte.json" else "/carte-${zone.id}.json"] =
            """{"format":1,"version":"$version","name":"$name","size":${zip.size},"sha256":"$sum"}""".toByteArray()
    }

    @Test
    fun deux_regions_dans_un_seul_style() {
        publier(OfflineZone.IDF, "20261221")
        publier(OfflineZone.CVL, "20270104")
        val zones = listOf(OfflineZone.IDF, OfflineZone.CVL)
        zones.forEach { assertTrue(carte(it).update(allowMetered = true) is OfflineMap.Outcome.Installed) }
        assertEquals(OfflineMap.Outcome.UpToDate, carte(OfflineZone.CVL).update(allowMetered = true))

        val style = JSONObject(OfflineMap.style(app, zones)!!)
        // La plus récente donne les couches ; l'autre s'intercale, sans second fond.
        val layers = style.getJSONArray("layers")
        assertEquals(listOf("fond", "bois", "bois-idf", "noms", "noms-idf"), List(layers.length()) { layers.getJSONObject(it).getString("id") })
        val sources = style.getJSONObject("sources")
        val urls = listOf("osm" to "cartes/cvl/cvl.pmtiles", "osm-idf" to "carte/idf.pmtiles")
        for ((source, path) in urls) {
            assertEquals("pmtiles://file://${app.filesDir.absolutePath}/$path", sources.getJSONObject(source).getString("url"))
        }
        assertEquals("osm-idf", layers.getJSONObject(2).getString("source"))
        assertFalse(style.toString().contains("{CARTE}"))

        // Une seule zone choisie, puis la carte supprimée : retour à la carte en ligne.
        assertEquals(3, JSONObject(OfflineMap.style(app, listOf(OfflineZone.IDF))!!).getJSONArray("layers").length())
        carte(OfflineZone.CVL).remove()
        assertNull(OfflineMap.style(app, listOf(OfflineZone.CVL)))
        assertNotNull(carte(OfflineZone.IDF).installed())
    }

    @Test
    fun carte_plus_demandee_ou_pas_publiee() {
        publier(OfflineZone.NOR, "20270104")
        assertTrue(carte(OfflineZone.NOR).update(allowMetered = true, wanted = { false }) is OfflineMap.Outcome.Failed)
        assertNull(carte(OfflineZone.NOR).installed())
        assertEquals(OfflineMap.Outcome.Failed("aucune carte publiée"), carte(OfflineZone.GES).update(allowMetered = true))
    }

    @Test
    fun reglage_de_la_v1_repris() {
        app.getSharedPreferences("carbogo", 0).edit().putBoolean("offline_map", true).commit()
        val prefs = Prefs(app)
        assertEquals(setOf(OfflineZone.IDF), prefs.offlineZones)
        prefs.offlineZones += OfflineZone.HDF
        assertEquals(setOf(OfflineZone.IDF, OfflineZone.HDF), Prefs(app).offlineZones)
        prefs.offlineZones = emptySet()
        assertTrue(Prefs(app).offlineZones.isEmpty())
    }
}
