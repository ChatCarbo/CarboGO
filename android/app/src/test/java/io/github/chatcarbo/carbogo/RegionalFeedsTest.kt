package io.github.chatcarbo.carbogo

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import io.github.chatcarbo.carbogo.core.CancelledTrip
import com.sun.net.httpserver.HttpServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.time.LocalDate
import java.util.Collections
import java.util.zip.GZIPOutputStream

private fun varint(n: Long): ByteArray {
    var v = n
    val out = ByteArrayOutputStream()
    do {
        val rest = v ushr 7
        out.write((v and 127).toInt() or if (rest != 0L) 128 else 0)
        v = rest
    } while (v != 0L)
    return out.toByteArray()
}

/** Petit encodeur GTFS-RT : champ to (entier, texte ou sous-message). */
internal fun gtfsRt(vararg fields: Pair<Int, Any>): ByteArray = fields.fold(ByteArray(0)) { out, (field, v) ->
    if (v is Number) return@fold out + varint(field * 8L) + varint(v.toLong())
    val bytes = if (v is String) v.toByteArray() else v as ByteArray
    out + varint(field * 8L + 2) + varint(bytes.size.toLong()) + bytes
}

/** Temps réel hors Île-de-France : fichiers des réseaux, téléchargés et lus par le téléphone. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class RegionalFeedsTest {
    private val now = System.currentTimeMillis() / 1000
    private fun header(timeS: Long = now) = 1 to gtfsRt(1 to "2.0", 3 to timeS)
    private fun course(id: String, vararg stops: ByteArray, day: String = "20261226", relation: Int = 0) =
        2 to gtfsRt(1 to "e$id", 3 to gtfsRt(1 to gtfsRt(1 to id, 3 to day, 4 to relation), *stops.map { 2 to it }.toTypedArray()))

    private val fichier = gtfsRt(
        header(),
        2 to gtfsRt(1 to "v", 4 to gtfsRt(1 to gtfsRt(1 to "A"))), // position d'un véhicule
        course(
            "A",
            gtfsRt(1 to 1, 2 to gtfsRt(2 to now + 30), 3 to gtfsRt(1 to -120, 2 to now + 60), 4 to "S1"),
            gtfsRt(1 to 2, 2 to gtfsRt(1 to 90), 4 to "S2"),
            gtfsRt(1 to 3, 4 to "S3", 5 to 1),
            gtfsRt(1 to 4, 2 to gtfsRt(2 to now), 4 to "S4", 5 to 2),
            gtfsRt(1 to 5, 4 to "S5"),
        ),
        course("A", day = "20261227", relation = 3),
        course("OCESN876550F9999_F:TER:autre-version", gtfsRt(3 to gtfsRt(1 to 60), 4 to "StopPoint:1")),
        course("AA", gtfsRt(3 to gtfsRt(1 to 60), 4 to "S1")),
    )
    private val courseA = listOf(
        TripRun(
            "20261226", false,
            listOf(TripStop("tao:S1", now + 60, -120, false), TripStop("tao:S2", null, 90, false), TripStop("tao:S3", null, null, true)),
        ),
        TripRun("20261227", true, emptyList()),
    )

    // ---- Serveurs des réseaux ----

    private val demandes: MutableList<String> = Collections.synchronizedList(ArrayList())
    private val contenus = HashMap<String, ByteArray>()
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
        createContext("/") { x ->
            demandes += x.requestURI.path
            val body = contenus[x.requestURI.path]
            if (body == null) x.sendResponseHeaders(503, -1)
            else {
                if (body[0] == 0x1f.toByte()) x.responseHeaders.add("Content-Encoding", "gzip")
                x.sendResponseHeaders(200, body.size.toLong())
                x.responseBody.write(body)
            }
            x.close()
        }
        start()
    }
    private val url: String get() = "http://127.0.0.1:${server.address.port}"

    @After
    fun arrete() = server.stop(0)

    private fun client() = RegionalFeeds {
        FeedList(
            JSONObject(
                """{"trains": "$url/sncf",
                    "debuts": [{"debut": "REMI_?\\d+:", "flux": ["$url/remi"]}],
                    "reseaux": {"tao": {"flux": ["$url/tao"]}, "rouen": {"flux": ["$url/r1", "$url/r2"]}}}""",
            ),
        )
    }

    @Test
    fun course_lue_dans_le_fichier_du_reseau() {
        contenus["/tao"] = fichier
        val c = client()
        val lu = c.trips(listOf("tao:A", "tao:absente", "inconnu:1", "sans-reseau"))
        assertEquals(courseA, lu.getValue("tao:A").runs)
        assertEquals(TripLive(), lu["tao:absente"])
        assertTrue(lu.getValue("inconnu:1").none && lu.getValue("sans-reseau").none)
        assertEquals(listOf("/tao"), demandes)
    }

    /** Toutes les suppressions du réseau sont retenues, pas seulement celles des trajets affichés. */
    @Test
    fun suppressions_du_reseau() {
        contenus["/tao"] = gtfsRt(header(), course("A"), course("B", relation = 3), course("C", day = "", relation = 3))
        contenus["/sncf"] = gtfsRt(header(), course("OCESN5F1_F:TER:autre", relation = 3), course("OCESN6F1_F:TER:autre", relation = 3))
        val c = client()
        val t = now * 1000
        val jour = LocalDate.of(2026, 12, 26).toEpochDay().toUInt()
        c.trips(listOf("tao:A", "OCESN5F9_F:TER:app"), t)
        val lues = setOf(CancelledTrip("tao:B", jour), CancelledTrip("tao:C", null), CancelledTrip("OCESN5F9_F:TER:app", jour))
        assertEquals(lues, c.cancelled(t))
        // Rétablie par le réseau : elle ne reste pas écartée.
        contenus["/tao"] = gtfsRt(header(), course("A"), course("B"))
        c.trips(listOf("tao:A"), t + 60_000)
        assertEquals(setOf(CancelledTrip("OCESN5F9_F:TER:app", jour)), c.cancelled(t + 60_000))
        assertEquals(emptySet<CancelledTrip>(), c.cancelled(t + 3600_000))
    }

    @Test
    fun train_reconnu_par_son_numero_et_car_sans_prefixe() {
        contenus["/sncf"] = fichier
        contenus["/remi"] = gtfsRt(header(), course("REMI28:7", gtfsRt(3 to gtfsRt(1 to 60), 4 to "REMI28:S")))
        val train = "OCESN876550F1187_F:TER:FR:Line::A997:20270531"
        val lu = client().trips(listOf(train, "REMI28:7"))
        assertEquals("StopPoint:1", lu.getValue(train).runs.single().stops.single().stop)
        assertEquals("REMI28:S", lu.getValue("REMI28:7").runs.single().stops.single().stop)
    }

    @Test
    fun octets_recus_comptes_meme_en_panne() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val avant = Measures.read(app)
        contenus["/tao"] = fichier
        client().trips(listOf("tao:A"))
        contenus.remove("/tao")
        client().trips(listOf("tao:A"))
        val apres = Measures.read(app)
        assertEquals(fichier.size.toLong(), apres.feedBytes - avant.feedBytes)
        assertEquals(1, apres.feedFiles - avant.feedFiles)
        assertEquals(1, apres.feedFailures - avant.feedFailures)
        assertTrue(apres.text(emptyList()).contains("dont temps réel des régions : "))
    }

    @Test
    fun fichier_garde_trente_secondes_puis_relu() {
        contenus["/tao"] = fichier
        val c = client()
        val t = now * 1000
        c.trips(listOf("tao:A"), t)
        c.trips(listOf("tao:AA"), t + 24_000)
        assertEquals(1, demandes.size)
        c.trips(listOf("tao:A"), t + 29_900) // Demande des 30 s, tombée un peu tôt.
        assertEquals(2, demandes.size)
    }

    @Test
    fun panne_fichier_perime_ou_illisible() {
        fun erreur() = client().trips(listOf("tao:A")).getValue("tao:A").error
        assertEquals(Outage.UNREACHABLE, erreur())
        contenus["/tao"] = fichier.copyOf(fichier.size - 3)
        assertEquals(Outage.UNREADABLE, erreur())
        contenus["/tao"] = "<html>Erreur</html>".toByteArray()
        assertEquals(Outage.UNREADABLE, erreur())
        contenus["/tao"] = gtfsRt(header(now - 3600), course("A"))
        assertEquals(Outage.STALE, erreur())
        contenus["/tao"] = fichier
        assertNull(erreur())
    }

    @Test
    fun reseau_en_plusieurs_fichiers() {
        contenus["/r2"] = fichier
        val lu = client().trips(listOf("rouen:A", "rouen:absente"))
        assertEquals(2, lu.getValue("rouen:A").runs.size)
        // Introuvable dans le second, mais peut-être dans le premier, en panne.
        assertEquals(Outage.UNREACHABLE, lu.getValue("rouen:absente").error)
    }

    @Test
    fun gros_fichier_garde_deux_minutes_sauf_s_il_arrive_compresse() {
        val gros = fichier + gtfsRt(course("B".repeat(300_000)))
        fun demandes(body: ByteArray): Int {
            contenus["/tao"] = body
            demandes.clear()
            val c = client()
            val t = now * 1000
            assertEquals(courseA, c.trips(listOf("tao:A"), t).getValue("tao:A").runs)
            c.trips(listOf("tao:A"), t + 114_000)
            return demandes.size
        }
        assertEquals(1, demandes(gros))
        // Demande des 2 min, tombée un peu tôt : le fichier est bien relu.
        val c = client()
        demandes.clear()
        c.trips(listOf("tao:A"), now * 1000)
        c.trips(listOf("tao:A"), now * 1000 + 119_900)
        assertEquals(2, demandes.size)
        val gz = ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(gros) } }.toByteArray()
        assertEquals(2, demandes(gz))
    }

    @Test
    fun liste_du_manifeste_le_plus_recent() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val texte = File("../../crates/carbogo-builder/temps-reel.json").readText()
        val liste = FeedList(JSONObject(texte))
        listOf("naolib:1", "REMI_45:1", "ATOUMOD004:1", "ATOUMOD007:1", "OCESN1F1:TER").forEach { assertTrue(it, liste.locate(it) != null) }
        assertNull(liste.locate("IDFM:1"))

        // Publié après cette version de l'app : une ville a changé d'adresse.
        fun publie(realtime: String?) = CarboData.storeCatalogue(app, DataManifest(emptyList(), "2099-01-01T00:00:00Z", realtime))
        publie(texte.replace("naolib-nantes", "nouvelle-adresse"))
        assertTrue(CarboData.realtimeFeeds(app)!!.locate("naolib:1")!!.urls.single().contains("nouvelle-adresse"))
        // Sans liste ou illisible : celle de l'app, s'il y en a une, jamais une erreur.
        for (r in listOf(null, "{}")) {
            publie(r)
            assertTrue(CarboData.realtimeFeeds(app)?.locate("naolib:1")?.urls.orEmpty().none { it.contains("nouvelle-adresse") })
        }
    }
}
