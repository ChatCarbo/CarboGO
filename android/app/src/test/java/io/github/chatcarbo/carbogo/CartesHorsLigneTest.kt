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
import org.junit.Assert.assertSame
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

/** Carte hors ligne automatique : morceaux à garder, téléchargement et choix du fond. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class CartesHorsLigneTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val files = HashMap<String, ByteArray>()
    private val asked = ArrayList<String>()
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
        createContext("/") { x ->
            val range = x.requestHeaders.getFirst("Range")
            asked += x.requestURI.path.substringAfterLast('/') + (range?.let { " $it" } ?: "")
            var body = files[x.requestURI.path]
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
    private val carte = OfflineMap(app, "http://127.0.0.1:${server.address.port}")
    private val dossier = File(app.filesDir, "carte-auto")

    private val paris = GeoPoint(48.8566, 2.3522)
    private val reims = GeoPoint(49.2575, 4.0335)
    private val area = MapCell.at(paris, MapCell.AREA)
    private val streets = MapCell.at(paris, MapCell.STREETS)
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
    fun telecharge_seulement_les_morceaux_utiles() {
        // Restes des cartes par région : effacés une fois la nouvelle carte installée.
        val ancienne = File(app.filesDir, "cartes/ges").apply { mkdirs() }
        publier("20261224", tout)
        assertEquals(OfflineMap.Outcome.Installed, carte.sync(listOf(MapCell.BASE, area, streets), allowMetered = true))
        assertEquals(listOf("base", "environs", "rues"), tuiles())
        assertFalse(ancienne.exists())
        // Morceaux qui se suivent dans le fichier : une seule demande.
        assertEquals(1, asked.count { it.contains("bytes=") })

        // Rien de neuf : aucune demande. Une région jamais publiée n'y change rien.
        asked.clear()
        val loin = MapCell(MapCell.STREETS, 1, 1)
        assertEquals(OfflineMap.Outcome.UpToDate, carte.sync(listOf(MapCell.BASE, streets, loin), allowMetered = true))
        assertTrue(asked.isEmpty())

        // Un morceau de plus : lui seul est demandé, les autres restent.
        assertEquals(OfflineMap.Outcome.Installed, carte.sync(listOf(MapCell.BASE, east), allowMetered = true))
        assertEquals(listOf("base", "environs", "rues", "rues-est"), tuiles())
        assertEquals(1, asked.count { it.contains("bytes=") })
        assertFalse(asked.contains("habillage.zip"))

        // Source nommée autrement que celle du fond en ligne : MapLibre confondrait leurs formats.
        val whole = JSONObject(carte.view()!!.style(12))
        assertEquals("telephone-osm", whole.getJSONArray("layers").getJSONObject(1).getString("source"))
        val style = whole.getJSONObject("sources").getJSONObject("telephone-osm")
        assertEquals(12, style.getInt("maxzoom"))
        assertEquals("mbtiles://${bases().last().absolutePath}?file={x}/{y}/{z}.mlt", style.getJSONArray("tiles").getString(0))

        // Pas de tuiles de zoom 14 : celles du zoom 13 sont agrandies.
        val complet = JSONObject(carte.view()!!.style(OfflineView.FULL_ZOOM)).getJSONObject("sources").getJSONObject("telephone-osm")
        assertEquals(13, complet.getInt("maxzoom"))

        // Carte du format précédent : reprise en entier.
        val etat = File(dossier, "etat.json")
        etat.writeText(JSONObject(etat.readText()).put("format", 1).toString())
        assertNull(carte.view())
        assertEquals(OfflineMap.Outcome.Installed, carte.sync(listOf(MapCell.BASE, streets), allowMetered = true))
        assertEquals(listOf("base", "rues"), tuiles())

        carte.remove()
        assertNull(carte.view())
    }

    @Test
    fun carte_du_mois_et_morceau_change() {
        publier("20261224", tout)
        carte.sync(tout.keys.toList(), allowMetered = true)
        // Une semaine plus tard, seules les rues ont changé.
        val etat = File(dossier, "etat.json")
        etat.writeText(JSONObject(etat.readText()).put("checked_at", 0).toString())
        publier("20270104", tout + (streets to "rues neuves"))
        assertEquals(OfflineMap.Outcome.Installed, carte.sync(listOf(MapCell.BASE, area, streets), allowMetered = true))
        assertEquals(listOf("base", "environs", "rues neuves", "rues-est"), tuiles())
        assertEquals("20270104", carte.summary()!!.first)
    }

    @Test
    fun echecs() {
        assertEquals(OfflineMap.Outcome.Failed("aucune carte publiée"), carte.sync(listOf(MapCell.BASE), allowMetered = true))
        publier("20261224", tout)
        // Réglage coupé en route : rien n'est gardé.
        assertTrue(carte.sync(tout.keys.toList(), allowMetered = true, keep = { false }) is OfflineMap.Outcome.Failed)
        assertNull(carte.view())
        // Fichier abîmé.
        files["/carte-auto-v2/carte-auto.20261224.bin"]!!.let { it[it.size - 1] = 0 }
        assertTrue(carte.sync(tout.keys.toList(), allowMetered = true) is OfflineMap.Outcome.Failed)
    }

    @Test
    fun rien_avant_le_choix() {
        val prefs = Prefs(app)
        assertFalse(prefs.offlineMap || prefs.offlineMapChosen)
        // L'ancien réglage de la carte de l'Île-de-France ne vaut pas accord.
        app.getSharedPreferences("carbogo", 0).edit().putBoolean("offline_map", true).commit()
        assertFalse(prefs.offlineMap || prefs.offlineMapChosen)
        prefs.offlineMap = false
        assertTrue(prefs.offlineMapChosen)
    }

    @Test
    fun morceaux_a_garder() {
        val here = MapNeed(here = paris).cells()
        assertEquals(MapCell.BASE, here.first())
        assertTrue(area in here && streets in here)
        // 3 km autour de la position : 4 carrés de 6 km au plus.
        assertTrue(here.count { it.zoom == MapCell.STREETS } in 1..4)

        // Paris-Reims en train : les rues aux deux bouts et le long de la voie.
        val trajet = MapNeed(legs = listOf(listOf(paris, reims) to false)).cells()
        assertTrue(MapCell.at(reims, MapCell.STREETS) in trajet)
        assertTrue(MapCell.at(GeoPoint(49.057, 3.193), MapCell.STREETS) in trajet)
        // Paris-Marseille : les rues seulement aux deux bouts.
        val marseille = GeoPoint(43.3027, 5.3806)
        val long = MapNeed(legs = listOf(listOf(paris, marseille) to false)).cells()
        assertTrue(MapCell.at(marseille, MapCell.STREETS) in long)
        assertTrue(long.count { it.zoom == MapCell.STREETS } <= 8)
    }

    @Test
    fun choix_du_fond() {
        val vue = OfflineView("{}", MapNeed(here = paris).cells().toSet())
        fun box(p: GeoPoint, d: Double = 0.005) = MapBox(p.lat - d, p.lon - d, p.lat + d, p.lon + d)
        fun pick(shown: MapGround?, v: OfflineView?, p: GeoPoint, online: Boolean, zoom: Double = 15.0, follow: Boolean = false, d: Double = 0.005) =
            MapGround.pick(shown, v, box(p, d), zoom, online, follow)

        // Sans carte sur le téléphone, celle en ligne.
        assertEquals(MapGround.ONLINE, pick(null, null, paris, online = false))
        // Position couverte : la carte du téléphone, même avec du réseau.
        val ici = pick(null, vue, paris, online = true)
        assertSame(vue, ici.view)
        // Ailleurs : en ligne, ou à défaut la vue d'ensemble agrandie.
        assertEquals(MapGround.ONLINE, pick(ici, vue, reims, online = true))
        assertEquals(OfflineView.BASE_ZOOM, pick(ici, vue, reims, online = false).maxZoom)
        // Passé en ligne, on y reste tant que l'utilisateur déplace la carte avec du réseau.
        assertEquals(MapGround.ONLINE, pick(MapGround.ONLINE, vue, paris, online = true))
        assertSame(vue, pick(MapGround.ONLINE, vue, paris, online = false).view)
        // Une carte complétée ne remplace pas celle affichée si celle-ci suffit.
        val neuve = OfflineView("{}", MapNeed(here = reims).cells().toSet() + MapNeed(here = paris).cells())
        assertSame(vue, pick(ici, neuve, paris, online = true).view)
        assertSame(neuve, pick(ici, neuve, reims, online = true).view)
        // Pendant « Y aller », un bord d'écran manquant ne fait pas quitter la carte du téléphone.
        assertSame(vue, pick(ici, vue, paris, online = true, follow = true, d = 0.2).view)
        // Carte supprimée : retour en ligne.
        assertEquals(MapGround.ONLINE, pick(ici, null, paris, online = false))
    }

    private fun region(id: String, vararg streets: MapCell) = MapRegion(id, id, setOf("fr-$id"), 1, true, streets.toSet())

    @Test
    fun regions_entieres() {
        val regions = MapRegion.load(app)
        assertEquals(13, regions.size)
        assertEquals(regions.map { it.name.replace("Î", "I") }.sorted(), regions.map { it.name.replace("Î", "I") })
        val par = regions.associateBy { it.id }
        val lieux = mapOf(
            "idf" to paris, "ges" to reims, "ara" to GeoPoint(45.7605, 4.8596), "paca" to GeoPoint(43.3027, 5.3806),
            "cor" to GeoPoint(41.9264, 8.7369), "bre" to GeoPoint(48.3879, -4.4806), "pdl" to GeoPoint(47.2173, -1.5421),
            "naq" to GeoPoint(44.8259, -0.5563), "occ" to GeoPoint(43.6112, 1.4539),
        )
        for ((id, p) in lieux) {
            assertTrue(id, MapCell.at(p, MapCell.STREETS) in par.getValue(id).cells && MapCell.at(p, MapCell.AREA) in par.getValue(id).cells)
            assertEquals(id, listOf(id), regions.filter { MapCell.at(p, MapCell.STREETS) in it.cells }.map { it.id })
        }
    }

    @Test
    fun region_gardee_puis_retiree() {
        publier("20261224", tout)
        val est = region("est", east)
        val voulu = MapNeed(regions = listOf(est)).cells()
        assertEquals(OfflineMap.Outcome.Installed, carte.sync(voulu + streets, allowMetered = true, pinned = est.cells))
        assertEquals(listOf("base", "environs", "rues", "rues-est"), tuiles())
        assertTrue(carte.cover(listOf(est)).getValue("est").complete)
        // Pas dans la carte publiée : dit comme tel, sans nouvel essai sans fin.
        val loin = region("loin", MapCell(MapCell.STREETS, 1, 1))
        assertFalse(carte.cover(listOf(loin)).getValue("loin").available)
        assertEquals(OfflineMap.Outcome.UpToDate, carte.sync(voulu + loin.cells, allowMetered = true))

        // Région retirée : sa base est refaite sans elle, et rien d'autre ne reste sur le téléphone.
        carte.prune(setOf(area, streets))
        assertEquals(listOf("base", "environs", "rues"), tuiles())
        assertEquals(1, bases().size)
        assertEquals(0.5, carte.cover(listOf(est)).getValue("est").held, 0.01)
    }

    /** Toute la France dépasse 2 Gio : la suite de la carte est dans un deuxième fichier, avec son index. */
    @Test
    fun carte_en_plusieurs_fichiers() {
        publier("20261225", mapOf(east to "rues-est"))
        val suite = JSONObject(files["/carte-auto-v2/carte-auto.json"]!!.decodeToString())
        publier("20261224", tout - east)
        val o = JSONObject(files["/carte-auto-v2/carte-auto.json"]!!.decodeToString())
        o.put("suite", org.json.JSONArray().put(JSONObject().put("name", suite.getString("name")).put("index", suite.getJSONObject("index"))))
        files["/carte-auto-v2/carte-auto.json"] = o.toString().toByteArray()
        assertEquals(OfflineMap.Outcome.Installed, carte.sync(tout.keys.toList(), allowMetered = true))
        assertEquals(listOf("base", "environs", "rues", "rues-est"), tuiles())
        assertEquals(2, asked.count { it.contains("bytes=") })
        assertEquals(OfflineMap.Outcome.UpToDate, carte.sync(tout.keys.toList(), allowMetered = true))
    }
}
