package io.github.chatcarbo.carbogo

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.sun.net.httpserver.HttpServer
import io.github.chatcarbo.carbogo.core.LegInfo
import io.github.chatcarbo.carbogo.core.LegType
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.time.LocalDate

/** V2.1 : temps réel des trains et des réseaux hors Île-de-France, course par course. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class RegionalLiveTest {
    private val ligne = "tao:A"
    private val jour = LocalDate.of(2026, 12, 24)
    private val prevu = jour.atTime(8, 40).atZone(PARIS).toEpochSecond()
    private val gare = setOf("tao:Q1", "tao:ZONE")

    private val etape = LegInfo(
        kind = LegType.RIDE, line = 1u, fromStation = 1u, toStation = 2u, direction = 2u,
        depart = 520u, arrive = 540u, stops = 3u, path = emptyList(), stations = emptyList(), times = emptyList(),
        distanceM = 0u, co2G = 0u, tripId = "tao:7", serviceDay = jour.toEpochDay().toUInt(),
    )

    private fun passage(runs: String, planned: Long = prevu): Visit? {
        val live = RegionalLive.parse(JSONObject("""{"trips":{"tao:7":{"runs":$runs}}}"""), listOf("tao:7")).getValue("tao:7")
        return RegionalLive.visit(etape, ligne, live, gare, planned)
    }

    @Test
    fun retard_a_l_arret_de_depart() {
        val v = passage("""[{"d":"20261224","u":[["tao:Q0",${prevu - 300},null,0],["tao:Q1",${prevu + 420},420,0]]}]""")!!
        assertEquals(7, v.delayMin)
        assertFalse(v.cancelled)
        // Reconnu par l'affichage et le guidage comme le passage de cette étape.
        assertEquals(v, LiveMatch.match(listOf(v), ligne, prevu, "Terminus", "tao:7"))
    }

    @Test
    fun retard_sans_heure() {
        assertEquals(prevu - 60, passage("""[{"u":[["tao:ZONE",null,-60,0]]}]""")!!.expectedS)
    }

    @Test
    fun course_ou_arret_supprime() {
        assertTrue(passage("""[{"d":"20261224","x":1,"u":[]}]""")!!.cancelled)
        assertTrue(passage("""[{"d":"20261224","u":[["tao:Q1",null,null,1]]}]""")!!.cancelled)
        // Un arrêt sauté ailleurs ne supprime pas le nôtre.
        assertFalse(passage("""[{"d":"20261224","u":[["tao:Q0",null,null,1],["tao:Q1",$prevu,0,0]]}]""")!!.cancelled)
    }

    @Test
    fun autre_jour_ou_autre_arret_rien() {
        assertNull(passage("""[{"d":"20261225","u":[["tao:Q1",${prevu + 86400},0,0]]}]"""))
        assertNull(passage("""[{"u":[["tao:Q1",${prevu + 86400},0,0]]}]"""))
        assertNull(passage("""[{"x":1,"u":[]}]"""))
        assertNull(passage("""[{"d":"20261224","u":[["tao:Q9",$prevu,0,0]]}]"""))
        assertNull(passage("[]"))
    }

    @Test
    fun boucle_et_trajet_apres_minuit() {
        val boucle = """[{"d":"20261224","u":[["tao:Q1",${prevu + 60},null,0],["tao:Q1",${prevu + 3000},null,0]]}]"""
        assertEquals(prevu + 60, passage(boucle)!!.expectedS)
        // L'app compte l'heure prévue depuis le lendemain : le retard reste de 1 min.
        assertEquals(1, passage(boucle, prevu + 86400)!!.delayMin)
    }

    @Test
    fun lignes_d_ile_de_france_par_prim() {
        assertFalse(RegionalLive.isRegional("IDFM:C01742"))
        assertTrue(RegionalLive.isRegional("REMI28:Line:1"))
    }

    // ---- Appels au relais ----

    private val demandes = ArrayList<List<String>>()
    private val arrets = ArrayList<List<String>>()
    private var status = 200
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
        createContext("/trips") { x ->
            val q = x.requestURI.rawQuery.split("&").map { URLDecoder.decode(it, "UTF-8") }
            val ids = q.filter { it.startsWith("t=") }.map { it.drop(2) }
            demandes += ids
            arrets += q.filter { it.startsWith("s=") }.map { it.drop(2) }
            val trips = JSONObject()
            ids.forEach { trips.put(it, JSONObject("""{"none":true}""")) }
            val bytes = JSONObject().put("trips", trips).toString().toByteArray()
            x.sendResponseHeaders(status, bytes.size.toLong())
            x.responseBody.write(bytes)
            x.close()
        }
        start()
    }

    @After
    fun arrete() = server.stop(0)

    /** Le relais des courses est donné à part : celui d'Île-de-France, ici fermé, ne doit pas être appelé. */
    private fun client() =
        RealtimeClient(ApplicationProvider.getApplicationContext<Application>(), "http://127.0.0.1:1", "http://127.0.0.1:${server.address.port}")

    @Test
    fun appels_groupes_et_gardes_trente_secondes() {
        val c = client()
        // Identifiants réels : « # », espaces et deux-points doivent arriver intacts.
        val ids = listOf("tours:#JDD-1536-5#3235083", "a b:c&d") + (1..23).map { "tao:$it" }
        val voulues = ids.associateWith { emptySet<String>() }
        assertTrue(c.trips(voulues).values.all { it.none })
        assertEquals(listOf(20, 5), demandes.map { it.size })
        assertEquals(ids.sorted(), demandes.flatten())
        assertEquals(listOf(emptyList<String>(), emptyList()), arrets) // arrêt inconnu : tous
        c.trips(voulues)
        assertEquals(2, demandes.size)
    }

    @Test
    fun seulement_l_arret_de_montee() {
        val c = client()
        c.trips(mapOf("tao:2" to setOf("tao:B", "IDFM:71264"), "tao:1" to setOf("tao:A#1")))
        assertEquals(listOf("tao:1", "tao:2"), demandes.single())
        assertEquals(listOf("tao:A#1", "tao:B"), arrets.single())
        // Même course, au même arrêt : gardée. À un autre arrêt : redemandée.
        c.trips(mapOf("tao:1" to setOf("tao:A#1"), "tao:2" to setOf("tao:B", "IDFM:71264")))
        assertEquals(1, demandes.size)
        c.trips(mapOf("tao:1" to setOf("tao:Z")))
        assertEquals(listOf("tao:Z"), arrets.last())
        // Trop d'arrêts pour une adresse : tous sont reçus, et la réponse vaut pour n'importe lequel.
        c.trips(mapOf("tao:3" to (1..101).map { "tao:$it" }.toSet()))
        assertEquals(emptyList<String>(), arrets.last())
        c.trips(mapOf("tao:3" to setOf("tao:Z")))
        assertEquals(3, demandes.size)
    }

    @Test
    fun relais_en_panne_ou_absent() {
        status = 503
        assertEquals("erreur 503", client().trips(mapOf("tao:1" to setOf("tao:A"))).getValue("tao:1").error)
        val sans = RealtimeClient(ApplicationProvider.getApplicationContext<Application>(), "", "")
        assertTrue(sans.trips(mapOf("tao:1" to setOf("tao:A"))).isEmpty())
    }
}
