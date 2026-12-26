package io.github.chatcarbo.carbogo

import android.app.Application
import androidx.test.core.app.ApplicationProvider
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
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.util.Collections

/** Temps réel hors Île-de-France : fichiers des réseaux, téléchargés et lus par le téléphone. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class RegionalFeedsTest {
    // ---- Petit encodeur GTFS-RT : champ to (entier, texte ou sous-message) ----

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

    private fun msg(vararg fields: Pair<Int, Any>): ByteArray = fields.fold(ByteArray(0)) { out, (field, v) ->
        if (v is Number) return@fold out + varint(field * 8L) + varint(v.toLong())
        val bytes = if (v is String) v.toByteArray() else v as ByteArray
        out + varint(field * 8L + 2) + varint(bytes.size.toLong()) + bytes
    }

    private val now = System.currentTimeMillis() / 1000
    private fun header(timeS: Long = now) = 1 to msg(1 to "2.0", 3 to timeS)
    private fun course(id: String, vararg stops: ByteArray, day: String = "20261226", relation: Int = 0) =
        2 to msg(1 to "e$id", 3 to msg(1 to msg(1 to id, 3 to day, 4 to relation), *stops.map { 2 to it }.toTypedArray()))

    private val fichier = msg(
        header(),
        2 to msg(1 to "v", 4 to msg(1 to msg(1 to "A"))), // position d'un véhicule
        course(
            "A",
            msg(1 to 1, 2 to msg(2 to now + 30), 3 to msg(1 to -120, 2 to now + 60), 4 to "S1"),
            msg(1 to 2, 2 to msg(1 to 90), 4 to "S2"),
            msg(1 to 3, 4 to "S3", 5 to 1),
            msg(1 to 4, 2 to msg(2 to now), 4 to "S4", 5 to 2),
            msg(1 to 5, 4 to "S5"),
        ),
        course("A", day = "20261227", relation = 3),
        course("OCESN876550F9999_F:TER:autre-version", msg(3 to msg(1 to 60), 4 to "StopPoint:1")),
        course("AA", msg(3 to msg(1 to 60), 4 to "S1")),
    )
    private val courseA = listOf(
        TripRun(
            "20261226", false,
            listOf(TripStop("tao:S1", now + 60, -120, false), TripStop("tao:S2", null, 90, false), TripStop("tao:S3", null, null, true)),
        ),
        TripRun("20261227", true, emptyList()),
    )

    // ---- Serveurs des réseaux et relais ----

    private val demandes: MutableList<String> = Collections.synchronizedList(ArrayList())
    private val contenus = HashMap<String, ByteArray>()
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
        createContext("/") { x ->
            demandes += URLDecoder.decode(x.requestURI.toString(), "UTF-8").replace(url, "")
            val body = contenus[x.requestURI.path]
            if (body == null) x.sendResponseHeaders(503, -1)
            else {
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

    private fun client(relay: String = "") = RegionalFeeds(relay) {
        FeedList(
            JSONObject(
                """{"trains": "$url/sncf", "relais": ["$url/gros"],
                    "debuts": [{"debut": "REMI_?\\d+:", "flux": ["$url/remi"]}],
                    "reseaux": {"tao": {"flux": ["$url/tao"]}, "gros": {"flux": ["$url/gros"]}, "rouen": {"flux": ["$url/r1", "$url/r2"]}}}""",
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

    @Test
    fun train_reconnu_par_son_numero_et_car_sans_prefixe() {
        contenus["/sncf"] = fichier
        contenus["/remi"] = msg(header(), course("REMI28:7", msg(3 to msg(1 to 60), 4 to "REMI28:S")))
        val train = "OCESN876550F1187_F:TER:FR:Line::A997:20270531"
        val lu = client().trips(listOf(train, "REMI28:7"))
        assertEquals("StopPoint:1", lu.getValue(train).runs.single().stops.single().stop)
        assertEquals("REMI28:S", lu.getValue("REMI28:7").runs.single().stops.single().stop)
    }

    @Test
    fun fichier_garde_trente_secondes_puis_relu() {
        contenus["/tao"] = fichier
        val c = client()
        val t = now * 1000
        c.trips(listOf("tao:A"), t)
        c.trips(listOf("tao:AA"), t + 29_000)
        assertEquals(1, demandes.size)
        c.trips(listOf("tao:A"), t + 30_000)
        assertEquals(2, demandes.size)
    }

    @Test
    fun gros_fichier_par_le_relais_puis_directement_s_il_est_en_panne() {
        contenus["/flux"] = fichier
        contenus["/tao"] = fichier
        val c = client(url)
        assertEquals(2, c.trips(listOf("gros:A")).getValue("gros:A").runs.size)
        c.trips(listOf("tao:A"))
        assertEquals(listOf("/flux?u=/gros", "/tao"), demandes)

        demandes.clear()
        contenus.remove("/flux")
        contenus["/gros"] = fichier
        assertEquals(2, client(url).trips(listOf("gros:A")).getValue("gros:A").runs.size)
        assertEquals(2, client().trips(listOf("gros:A")).getValue("gros:A").runs.size)
        assertEquals(listOf("/flux?u=/gros", "/gros", "/gros"), demandes)
    }

    @Test
    fun panne_fichier_perime_ou_illisible() {
        fun erreur() = client().trips(listOf("tao:A")).getValue("tao:A").error
        assertEquals(Outage.UNREACHABLE, erreur())
        contenus["/tao"] = fichier.copyOf(fichier.size - 3)
        assertEquals(Outage.UNREADABLE, erreur())
        contenus["/tao"] = "<html>Erreur</html>".toByteArray()
        assertEquals(Outage.UNREADABLE, erreur())
        contenus["/tao"] = msg(header(now - 3600), course("A"))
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
    fun liste_livree_avec_l_app() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val texte = app.assets.open("temps-reel.json").bufferedReader().use { it.readText() }
        val liste = FeedList(JSONObject(texte))
        assertTrue(Regex("\"http:").find(texte) == null)
        val connues = listOf("naolib:1", "zou:1", "REMI_45:1", "ATOUMOD007:1", "OCESN1F1:TER").flatMap { liste.locate(it)!!.urls }
        assertTrue(connues.all { it.startsWith("https://") })
        assertNull(liste.locate("IDFM:1"))
        assertTrue(liste.viaRelay.isNotEmpty())
    }
}
