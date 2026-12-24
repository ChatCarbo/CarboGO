package io.github.chatcarbo.carbogo

import android.app.Application
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import com.sun.net.httpserver.HttpServer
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
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Carte hors ligne de l'Île-de-France : téléchargement par morceaux, reprise, mise à jour du mois. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class CartesHorsLigneTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val files = HashMap<String, ByteArray>()
    private val asked = ArrayList<String>()

    /** Nombre de morceaux servis avant une coupure. */
    @Volatile private var coupe = Int.MAX_VALUE
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
        createContext("/") { x ->
            val range = x.requestHeaders.getFirst("Range")
            asked += x.requestURI.path.substringAfterLast('/') + (range?.let { " $it" } ?: "")
            var body = files[x.requestURI.path]?.takeIf { range == null || coupe-- > 0 }
            if (body != null && range != null) {
                val (from, to) = range.removePrefix("bytes=").split('-').map { it.toInt() }
                body = body.copyOfRange(from, to + 1)
            }
            x.sendResponseHeaders(if (body == null) 404 else if (range != null) 206 else 200, body?.size?.toLong() ?: -1)
            body?.let(x.responseBody::write)
            x.close()
        }
        start()
    }
    /** Une zone réduite à deux carrés de rues, à Paris. */
    private val zone = MapBox(48.85, 2.33, 48.86, 2.40)
    private val carte = OfflineMap(app, "http://127.0.0.1:${server.address.port}", zone, embedded = false)
    private val dossier = File(app.filesDir, "carte-auto")

    private val area = MapCell.inside(zone, MapCell.AREA).single()
    private val streets = MapCell.inside(zone, MapCell.STREETS).first()
    private val east = streets.copy(x = streets.x + 1)

    @After
    fun arrete() = server.stop(0)

    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b)
    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

    /** Trame zstd sans compression : assez pour le vrai décompresseur. */
    private fun zstd(b: ByteArray): ByteArray = ByteBuffer.allocate(b.size + 12).order(ByteOrder.LITTLE_ENDIAN)
        .putInt(0xFD2FB528.toInt()).put(0xA0.toByte()).putInt(b.size)
        .put((1 or (b.size shl 3)).toByte()).put((b.size shr 5).toByte()).put((b.size shr 13).toByte())
        .put(b).array()

    /** Met une carte en ligne, comme decouper-carte.py : une tuile de texte par morceau. */
    private fun publier(version: String, texts: Map<MapCell, String>) {
        val dir = "/carte-auto-v2"
        val bin = ByteArrayOutputStream()
        val index = ByteArrayOutputStream()
        for ((c, text) in texts) {
            val z = when (c.zoom) { 0 -> 0; MapCell.AREA -> 9; else -> 13 }
            val shift = z - c.zoom
            val tile = text.toByteArray()
            val raw = ByteBuffer.allocate(13 + tile.size).put(z.toByte()).putInt(c.x shl shift).putInt(c.y shl shift).putInt(tile.size).put(tile).array()
            val packed = zstd(raw)
            index.write(
                ByteBuffer.allocate(53).put(c.zoom.toByte()).putShort(c.x.toShort()).putShort(c.y.toShort())
                    .putLong(bin.size().toLong()).putInt(packed.size).putInt(raw.size).put(sha(raw)).array(),
            )
            bin.write(packed)
        }
        val zip = ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { z ->
                // Date fixe : republié à l'identique, même empreinte.
                z.putNextEntry(ZipEntry("style.json").apply { time = 1_000_000_000_000 })
                z.write(
                    """{"version":8,"sources":{"osm":{"type":"vector","tiles":["{TUILES}"],"encoding":"mlt","maxzoom":13}},
                    "glyphs":"{CARTE}/fonts/{fontstack}/{range}.pbf","layers":[{"id":"fond"},{"id":"rues","source":"osm"}]}""".toByteArray(),
                )
            }
        }.toByteArray()
        files["$dir/carte-auto.$version.bin"] = bin.toByteArray()
        files["$dir/index.$version"] = zstd(index.toByteArray())
        files["$dir/habillage.zip"] = zip
        files["$dir/carte-auto.json"] = """{"format":2,"version":"$version","name":"carte-auto.$version.bin","size":${bin.size()},
            "index":{"name":"index.$version","size":${index.size()},"sha256":"${hex(sha(index.toByteArray()))}"},
            "assets":{"name":"habillage.zip","size":${zip.size},"sha256":"${hex(sha(zip))}"}}""".toByteArray()
    }

    private val tout = mapOf(MapCell.BASE to "base", area to "environs", streets to "rues", east to "rues-est")

    private fun bases() = dossier.listFiles().orEmpty().filter { it.name.endsWith(".mbtiles") }.sortedBy { it.name }

    private fun tuiles(): List<String> = SQLiteDatabase.openDatabase(bases().last().path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
        db.rawQuery("SELECT tile_data FROM tiles ORDER BY zoom_level, tile_column", null).use { c ->
            generateSequence { if (c.moveToNext()) c.getBlob(0) else null }.map { GZIPInputStream(it.inputStream()).readBytes().decodeToString() }.toList()
        }
    }

    @Test
    fun zone_ile_de_france() {
        val cells = MapBox.IDF.cells()
        assertEquals(896, cells.size)
        // Paris, Épernon et Creil : dedans ; Reims : dehors.
        fun rues(lat: Double, lon: Double) = MapCell.inside(MapBox(lat, lon, lat, lon), MapCell.STREETS).single()
        assertTrue(rues(48.8566, 2.3522) in cells && rues(48.61, 1.676) in cells && rues(49.264, 2.469) in cells)
        assertFalse(rues(49.2575, 4.0335) in cells)
    }

    /** Carte livrée dans l'app : lue dans l'APK, à la place des tuiles téléchargées. */
    @Test
    fun carte_livree_dans_l_app() {
        val style = JSONObject(
            OfflineMap.embeddedStyle(
                """{"sprite":"{CARTE}/sprites/ofm","glyphs":"{CARTE}/fonts/{fontstack}/{range}.pbf",
                "sources":{"osm":{"type":"vector","tiles":["{TUILES}"],"encoding":"mlt","maxzoom":13}},"layers":[]}""",
            ),
        )
        val source = style.getJSONObject("sources").getJSONObject("osm")
        assertEquals("pmtiles://asset://carte/carte.pmtiles", source.getString("url"))
        assertFalse(source.has("tiles"))
        assertEquals("mlt", source.getString("encoding"))
        assertEquals("asset://carte/sprites/ofm", style.getString("sprite"))
        // Rien n'est demandé au réseau.
        assertEquals(OfflineMap.Outcome.UpToDate, OfflineMap(app, "http://127.0.0.1:9", zone, embedded = true).update(allowMetered = true))
    }

    @Test
    fun telecharge_la_zone() {
        // Carte de la 1.0.2 : affichée en attendant, effacée une fois la nouvelle entière.
        val ancienne = File(app.filesDir, "carte").apply { mkdirs() }
        File(ancienne, "idf.pmtiles").writeText("tuiles")
        File(ancienne, "style.json").writeText("""{"sprite":"{CARTE}/sprites/ofm"}""")
        File(ancienne, "carte.json").writeText("""{"version":"20261221"}""")
        assertEquals("""{"sprite":"file://$ancienne/sprites/ofm"}""", carte.style())
        assertEquals("20261221", carte.version())

        val loin = MapCell(MapCell.STREETS, 1, 1)
        publier("20261224", tout + (loin to "ailleurs"))
        assertTrue(carte.update(allowMetered = true) is OfflineMap.Outcome.Installed)
        assertEquals(listOf("base", "environs", "rues", "rues-est"), tuiles())
        assertFalse(ancienne.exists())
        assertEquals("20261224", carte.version())
        // Morceaux qui se suivent dans le fichier : une seule demande.
        assertEquals(1, asked.count { it.contains("bytes=") })
        val osm = JSONObject(carte.style()!!).getJSONObject("sources").getJSONObject("osm")
        assertEquals("mbtiles://${bases().last().absolutePath}?file={x}/{y}/{z}.mlt", osm.getJSONArray("tiles").getString(0))

        // Rien de neuf : seule la description est relue.
        asked.clear()
        assertEquals(OfflineMap.Outcome.UpToDate, carte.update(allowMetered = true))
        assertEquals(listOf("carte-auto.json"), asked)

        // Carte du format précédent : pas affichée, reprise en entier.
        val etat = File(dossier, "etat.json")
        etat.writeText(JSONObject(etat.readText()).put("format", 1).toString())
        assertNull(carte.style())
        assertTrue(carte.update(allowMetered = true) is OfflineMap.Outcome.Installed)
        assertEquals(listOf("base", "environs", "rues", "rues-est"), tuiles())

        // Redemandée entre-temps : gardée.
        carte.remove { true }
        assertEquals("20261224", carte.version())
        carte.remove()
        assertNull(carte.style())
    }

    @Test
    fun carte_du_mois() {
        publier("20261224", tout)
        carte.update(allowMetered = true)
        asked.clear()
        // Seules les rues ont changé : elles seules sont reprises.
        publier("20270104", tout + (streets to "rues neuves"))
        assertTrue(carte.update(allowMetered = true) is OfflineMap.Outcome.Installed)
        assertEquals(listOf("base", "environs", "rues neuves", "rues-est"), tuiles())
        assertEquals("20270104", carte.version())
        assertEquals(1, asked.count { it.contains("bytes=") })
        assertFalse(asked.contains("habillage.zip"))
    }

    @Test
    fun reprise_apres_coupure() {
        // Un trou entre les rues et leurs voisines : deux demandes, la seconde échoue.
        publier("20261224", linkedMapOf(MapCell.BASE to "base", area to "environs", streets to "rues", MapCell(MapCell.STREETS, 1, 1) to "ailleurs", east to "rues-est"))
        coupe = 1
        assertTrue(carte.update(allowMetered = true) is OfflineMap.Outcome.Failed)
        // Incomplète : pas affichée.
        assertNull(carte.style())
        asked.clear()
        coupe = Int.MAX_VALUE
        assertTrue(carte.update(allowMetered = true) is OfflineMap.Outcome.Installed)
        assertEquals(1, asked.count { it.contains("bytes=") })
        assertEquals(listOf("base", "environs", "rues", "rues-est"), tuiles())
        assertTrue(carte.style() != null)
    }

    @Test
    fun echecs() {
        assertEquals(OfflineMap.Outcome.Failed("aucune carte publiée"), carte.update(allowMetered = true))
        publier("20261224", tout)
        // Option coupée en route : rien n'est gardé.
        assertTrue(carte.update(allowMetered = true, keep = { false }) is OfflineMap.Outcome.Failed)
        assertNull(carte.style())
        // Fichier abîmé.
        files["/carte-auto-v2/carte-auto.20261224.bin"]!!.let { it[it.size - 1] = 0 }
        assertEquals(OfflineMap.Outcome.Failed("fichier abîmé"), carte.update(allowMetered = true))
        assertNull(carte.style())
    }
}
