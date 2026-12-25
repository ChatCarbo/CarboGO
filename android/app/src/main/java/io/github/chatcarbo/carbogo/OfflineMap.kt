package io.github.chatcarbo.carbogo

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.ConnectivityManager
import io.github.chatcarbo.carbogo.core.decompressZstdChecked
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipInputStream

/** Un fichier de la carte publiée : [size] et [sha256] sont ceux du contenu décompressé. */
data class MapFile(val name: String, val size: Long, val sha256: String)

/** Description de la carte publiée (carte-auto.json, .github/scripts/decouper-carte.py). */
data class MapManifest(val format: Int, val version: String, val name: String, val index: MapFile, val assets: MapFile) {
    companion object {
        fun parse(text: String): MapManifest? = try {
            val o = JSONObject(text)
            val file = { key: String -> o.getJSONObject(key).let { MapFile(it.getString("name"), it.getLong("size"), it.getString("sha256")) } }
            MapManifest(o.getInt("format"), o.getString("version"), o.getString("name"), file("index"), file("assets"))
        } catch (e: Exception) {
            null
        }
    }
}

/** Place d'un morceau dans le fichier publié. */
private class Slot(val offset: Long, val length: Int, val size: Int, val sha256: String)

/** Un morceau présent sur le téléphone, arrivé à [seen]. */
private data class Held(val sha256: String, val bytes: Long, val seen: Long)

/**
 * Carte hors ligne de l'Île-de-France, en option (Réglages → Carte hors ligne).
 *
 * La CI publie chaque mois la carte de l'Île-de-France et des régions voisines, découpée en
 * carrés (release « carte-auto-v<format> »). [update] télécharge par plages d'octets tous les
 * morceaux de [zone], les vérifie (SHA-256) et range leurs tuiles dans une base MBTiles que
 * MapLibre lit directement. Toujours la même zone : le téléchargement ne dit rien de la position.
 *
 * Zstandard compresse fort mais MapLibre ne le lit pas : chaque morceau est décompressé
 * une fois, à l'arrivée, et ses tuiles sont gardées en gzip. L'affichage n'attend rien.
 *
 * La base affichée n'est jamais modifiée : une copie complétée la remplace.
 *
 * Quand l'app contient déjà sa carte ([embedded]), MapLibre la lit dans l'APK : rien n'est
 * téléchargé ni copié, et une carte téléchargée par une version précédente est supprimée.
 */
class OfflineMap(
    private val context: Context,
    private val dataUrl: String = BuildConfig.DATA_URL,
    zone: MapBox = MapBox.IDF,
    /** Carte livrée dans l'app (assets, .github/scripts/carte-embarquee.py). */
    val embedded: Boolean = context.assets.list(EMBEDDED).orEmpty().contains("carte.pmtiles"),
) {
    sealed interface Outcome {
        data object UpToDate : Outcome
        /** [bytes] : place occupée sur le téléphone. */
        data class Installed(val bytes: Long) : Outcome
        data object WaitingWifi : Outcome
        data class Failed(val reason: String) : Outcome
    }

    private val wanted = zone.cells()
    private val base = dataUrl.trimEnd('/') + "/carte-auto-v$FORMAT"
    private val dir = File(context.filesDir, "carte-auto")
    private val stateFile = File(dir, "etat.json")
    private val work = File(dir, "travail")

    /** Carte de la 1.0.2 et avant (PMTiles) : affichée jusqu'à ce que la nouvelle soit entière. */
    private val legacy = File(context.filesDir, "carte")

    /** Une seule opération à la fois : l'option peut être coupée pendant un téléchargement. */
    private val lock = Any()

    private class State(val file: String, val assets: String, val version: String, val checkedAt: Long, val cells: Map<MapCell, Held>) {
        fun toJson(): String = JSONObject()
            .put("format", FORMAT).put("file", file).put("assets", assets).put("version", version).put("checked_at", checkedAt)
            .put("cells", JSONArray(cells.map { (c, h) -> JSONArray(listOf(c.zoom, c.x, c.y, h.sha256, h.bytes, h.seen)) }))
            .toString()

        companion object {
            fun parse(text: String): State {
                val o = JSONObject(text)
                val a = o.getJSONArray("cells")
                val cells = (0 until a.length()).associate { i ->
                    val c = a.getJSONArray(i)
                    MapCell(c.getInt(0), c.getInt(1), c.getInt(2)) to Held(c.getString(3), c.getLong(4), c.getLong(5))
                }
                return State(o.getString("file"), o.getString("assets"), o.getString("version"), o.getLong("checked_at"), cells)
            }
        }
    }

    private fun state(): State? = try {
        // Carte d'un autre format : à reprendre en entier, les deux ne se mélangent pas.
        val text = stateFile.readText().takeIf { JSONObject(it).optInt("format", 1) == FORMAT }
        text?.let(State::parse)?.takeIf { File(dir, it.file).exists() && File(dir, "${it.assets}/style.json").exists() }
    } catch (e: Exception) {
        null
    }

    /** Écrit à part puis renommé : jamais d'état à moitié écrit. */
    private fun save(s: State) {
        val tmp = File(stateFile.path + ".tmp")
        tmp.writeText(s.toJson())
        if (!tmp.renameTo(stateFile)) throw IOException("installation de la carte")
    }

    /** Rien ne manque : un téléchargement interrompu garde ses morceaux, mais ne s'affiche pas. */
    private fun whole(s: State): Boolean = readIndex()?.let { index -> wanted.all { it in s.cells || it !in index } } ?: false

    /** Style MapLibre de la carte installée, chemins locaux compris ; null sans carte. */
    fun style(): String? = if (embedded) embeddedStyle(asset("style.json")) else try {
        val s = state()?.takeIf(::whole)
        if (s != null) {
            val assets = File(dir, s.assets)
            val tiles = "mbtiles://${File(dir, s.file).absolutePath}?file={x}/{y}/{z}.mlt"
            File(assets, "style.json").readText().replace("{CARTE}", "file://${assets.absolutePath}").replace("{TUILES}", tiles)
        } else if (File(legacy, "idf.pmtiles").exists()) {
            File(legacy, "style.json").readText().replace("{CARTE}", "file://${legacy.absolutePath}")
        } else {
            null
        }
    } catch (e: IOException) {
        null
    }

    private fun asset(name: String): String = context.assets.open("$EMBEDDED/$name").use { it.readBytes().toString(Charsets.UTF_8) }

    /** Version (AAAAMMJJ) de la carte affichée. */
    fun version(): String? = try {
        if (embedded) asset("version.txt").trim() else state()?.takeIf(::whole)?.version ?: JSONObject(File(legacy, "carte.json").readText()).getString("version")
    } catch (e: Exception) {
        null
    }

    fun metered(): Boolean =
        (context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager).isActiveNetworkMetered

    /**
     * Télécharge la carte, ce qui en manque, ou ce qui a changé dans la carte du mois. Bloquant.
     * [keep] : relu entre deux morceaux, arrête tout si la carte n'est plus demandée.
     * [progress] : de 0 à 100.
     */
    fun update(allowMetered: Boolean, keep: () -> Boolean = { true }, progress: (Int) -> Unit = {}): Outcome = synchronized(lock) {
        if (embedded) return Outcome.UpToDate
        if (dataUrl.isBlank()) return Outcome.Failed("adresse de téléchargement absente")
        try {
            val manifest = MapManifest.parse(fetch("carte-auto.json").toString(Charsets.UTF_8)) ?: throw BadFile("carte illisible")
            if (manifest.format != FORMAT) throw BadFile("carte d'un autre format : mettez l'app à jour")
            val old = state()
            // checkedAt nul : dernier téléchargement interrompu.
            if (old != null && old.checkedAt > 0 && old.version >= manifest.version && whole(old)) return Outcome.UpToDate
            if (!allowMetered && metered()) return Outcome.WaitingWifi
            work.deleteRecursively()
            work.mkdirs()
            fetchMissing(manifest, old, keep, progress)
        } catch (e: HttpStatus) {
            Outcome.Failed(if (e.code == 404) "aucune carte publiée" else "téléchargement refusé (${e.code})")
        } catch (e: BadFile) {
            Outcome.Failed(e.message!!)
        } catch (e: IOException) {
            Outcome.Failed("téléchargement interrompu, il reprendra où il s'est arrêté")
        } catch (e: Exception) {
            Outcome.Failed("installation impossible")
        } finally {
            work.deleteRecursively()
        }
    }

    /** Supprime la carte du téléphone, sauf si elle est de nouveau demandée ([keep]) entre-temps. */
    fun remove(keep: () -> Boolean = { false }) {
        synchronized(lock) {
            if (keep()) return
            dir.deleteRecursively()
            removeLegacy()
        }
    }

    private fun removeLegacy() = listOf("carte", "carte-maj", "carte-ancienne").forEach { File(context.filesDir, it).deleteRecursively() }

    private fun fetchMissing(manifest: MapManifest, old: State?, keep: () -> Boolean, progress: (Int) -> Unit): Outcome {
        val now = System.currentTimeMillis()
        val assets = installAssets(manifest.assets)
        val index = fetchIndex(manifest.index)

        val missing = wanted.filter { c -> index[c]?.let { it.sha256 != old?.cells?.get(c)?.sha256 } ?: false }
        val total = missing.sumOf { index.getValue(it).length.toLong() }
        // Copie de la base, tuiles un peu plus grosses qu'à l'arrivée, et une marge.
        val room = 2 * (old?.let { File(dir, it.file).length() } ?: 0) + 2 * total + 20_000_000
        if (context.filesDir.usableSpace < room) throw BadFile("pas assez de place (il faut ${room / 1_000_000} Mo libres)")

        val cells = LinkedHashMap(old?.cells.orEmpty())
        val file = "tuiles-$now.mbtiles"
        val tmp = File(work, file)
        old?.let { File(dir, it.file).copyTo(tmp) }
        var failure: Exception? = null
        val db = SQLiteDatabase.openOrCreateDatabase(tmp, null)
        try {
            // Copie de travail, jetée en cas d'échec : pas besoin de journal.
            db.rawQuery("PRAGMA journal_mode=OFF", null).use { it.moveToFirst() }
            db.execSQL("CREATE TABLE IF NOT EXISTS metadata (name TEXT, value TEXT)")
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS tiles (zoom_level INTEGER, tile_column INTEGER, tile_row INTEGER, tile_data BLOB, " +
                    "PRIMARY KEY (zoom_level, tile_column, tile_row)) WITHOUT ROWID",
            )
            var done = 0L
            try {
                for (run in runs(missing, index)) {
                    if (!keep()) throw IOException("carte plus demandée")
                    val first = index.getValue(run.first())
                    val last = index.getValue(run.last())
                    val data = fetchRange(manifest.name, first.offset, (last.offset + last.length - first.offset).toInt())
                    for (c in run) {
                        val slot = index.getValue(c)
                        val raw = unpack(data, (slot.offset - first.offset).toInt(), slot)
                        cells[c] = Held(slot.sha256, store(db, c, raw), now)
                        done += slot.length
                        progress((done * 100 / total.coerceAtLeast(1)).toInt())
                    }
                }
            } catch (e: IOException) {
                // Réseau perdu en route : les morceaux déjà rangés servent quand même.
                if (!keep() || MapCell.BASE !in cells) throw e
                failure = e
            }
        } finally {
            db.close()
        }
        if (!keep()) throw IOException("carte plus demandée")
        val checkedAt = if (failure == null) now else 0L
        val target = File(dir, file)
        if (!tmp.renameTo(target)) throw IOException("installation de la carte")
        val state = State(file, assets, manifest.version, checkedAt, cells)
        save(state)
        // La base précédente peut être encore affichée : elle part à la mise à jour suivante.
        dir.listFiles().orEmpty().filter { it.name.startsWith("tuiles-") && it.name != file && it.name != old?.file }.forEach { it.delete() }
        dir.listFiles().orEmpty().filter { it.name.startsWith("habillage-") && it.name != assets && it.name != old?.assets }.forEach { it.deleteRecursively() }
        if (whole(state)) removeLegacy()
        failure?.let { throw it }
        return Outcome.Installed(target.length() + File(dir, assets).walk().filter { it.isFile }.sumOf { it.length() })
    }

    /** Morceaux voisins dans le fichier publié, regroupés en une seule demande (8 Mo au plus). */
    private fun runs(cells: List<MapCell>, index: Map<MapCell, Slot>): List<List<MapCell>> {
        val out = ArrayList<MutableList<MapCell>>()
        // La vue d'ensemble d'abord : sans elle, rien ne s'affiche.
        for (c in cells.sortedBy { index.getValue(it).offset }) {
            val run = out.lastOrNull()
            val end = run?.last()?.let { index.getValue(it) }?.let { it.offset + it.length }
            val slot = index.getValue(c)
            if (run != null && end == slot.offset && slot.offset + slot.length - index.getValue(run.first()).offset <= 8_000_000) run += c else out += mutableListOf(c)
        }
        return out
    }

    private fun unpack(data: ByteArray, at: Int, slot: Slot): ByteBuffer {
        val packed = File(work, "morceau.zst")
        val raw = File(work, "morceau")
        packed.outputStream().use { it.write(data, at, slot.length) }
        try {
            decompressZstdChecked(packed.path, raw.path, slot.size.toULong(), slot.sha256)
        } catch (e: Exception) {
            throw BadFile("fichier abîmé")
        }
        return ByteBuffer.wrap(raw.readBytes())
    }

    /** Range les tuiles d'un morceau, à la place des anciennes ; renvoie leur taille. */
    private fun store(db: SQLiteDatabase, cell: MapCell, raw: ByteBuffer): Long {
        var bytes = 0L
        db.beginTransaction()
        try {
            delete(db, cell)
            db.compileStatement("INSERT OR REPLACE INTO tiles VALUES (?, ?, ?, ?)").use { insert ->
                while (raw.hasRemaining()) {
                    val z = raw.get().toInt()
                    val x = raw.getInt()
                    val y = raw.getInt()
                    val tile = ByteArray(raw.getInt()).also(raw::get)
                    val packed = ByteArrayOutputStream(tile.size / 2 + 32).also { out -> GZIPOutputStream(out).use { it.write(tile) } }.toByteArray()
                    insert.bindLong(1, z.toLong())
                    insert.bindLong(2, x.toLong())
                    // MBTiles compte les rangées depuis le sud.
                    insert.bindLong(3, (1L shl z) - 1 - y)
                    insert.bindBlob(4, packed)
                    insert.executeInsert()
                    bytes += packed.size
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return bytes
    }

    private fun delete(db: SQLiteDatabase, cell: MapCell) {
        val zooms = when (cell.zoom) {
            MapCell.STREETS -> 13..14
            MapCell.AREA -> 9..12
            else -> 0..8
        }
        for (z in zooms) {
            val shift = z - cell.zoom
            val top = (1L shl z) - 1
            val y0 = cell.y.toLong() shl shift
            val y1 = ((cell.y + 1L) shl shift) - 1
            db.execSQL(
                "DELETE FROM tiles WHERE zoom_level = ? AND tile_column BETWEEN ? AND ? AND tile_row BETWEEN ? AND ?",
                arrayOf<Any>(z, cell.x.toLong() shl shift, ((cell.x + 1L) shl shift) - 1, top - y1, top - y0),
            )
        }
    }

    // ---------------------------------------------------------------- fichiers publiés

    private fun fetchIndex(f: MapFile): Map<MapCell, Slot> {
        val local = File(dir, INDEX)
        val packed = File(work, "index.zst").apply { writeBytes(fetch(f.name)) }
        val raw = File(work, "index")
        try {
            decompressZstdChecked(packed.path, raw.path, f.size.toULong(), f.sha256)
        } catch (e: Exception) {
            throw BadFile("fichier abîmé")
        }
        if (!raw.renameTo(local)) throw IOException("installation de l'index")
        return readIndex() ?: throw BadFile("carte illisible")
    }

    private fun readIndex(): Map<MapCell, Slot>? = try {
        val b = ByteBuffer.wrap(File(dir, INDEX).readBytes())
        val out = HashMap<MapCell, Slot>()
        while (b.hasRemaining()) {
            val cell = MapCell(b.get().toInt(), b.getShort().toInt() and 0xffff, b.getShort().toInt() and 0xffff)
            val offset = b.getLong()
            val length = b.getInt()
            val size = b.getInt()
            out[cell] = Slot(offset, length, size, hex(ByteArray(32).also(b::get)))
        }
        out
    } catch (e: Exception) {
        null
    }

    /** Style, polices et pictogrammes : repris seulement si leur contenu a changé. */
    private fun installAssets(f: MapFile): String {
        val name = "habillage-${f.sha256.take(12)}"
        val target = File(dir, name)
        if (File(target, "style.json").exists()) return name
        val data = fetch(f.name)
        if (hex(MessageDigest.getInstance("SHA-256").digest(data)) != f.sha256) throw BadFile("fichier abîmé")
        val tmp = File(work, name)
        unzip(data, tmp)
        target.deleteRecursively()
        if (!File(tmp, "style.json").exists() || !tmp.renameTo(target)) throw BadFile("carte incomplète")
        return name
    }

    private fun unzip(zip: ByteArray, to: File) {
        val root = to.canonicalFile
        ZipInputStream(zip.inputStream()).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                val f = File(root, e.name).canonicalFile
                // Pas de chemin qui sorte du dossier de la carte.
                if (!f.path.startsWith(root.path + File.separator)) throw BadFile("chemin refusé : ${e.name}")
                if (e.isDirectory) {
                    f.mkdirs()
                } else {
                    f.parentFile?.mkdirs()
                    f.outputStream().use { z.copyTo(it) }
                }
            }
        }
    }

    // ---------------------------------------------------------------- réseau

    private class HttpStatus(val code: Int) : IOException("HTTP $code")

    /** Échec à expliquer tel quel à l'utilisateur. */
    private class BadFile(message: String) : IOException(message)

    /** Fichier de tuiles et son adresse finale, après la redirection de GitHub : évite de la refaire à chaque morceau. */
    private var direct: Pair<String, URL>? = null

    private fun open(url: URL, range: String? = null): HttpURLConnection {
        val conn = url.openConnection() as HttpURLConnection
        conn.connectTimeout = 10_000
        conn.readTimeout = 30_000
        conn.instanceFollowRedirects = true
        conn.setRequestProperty("User-Agent", "CarboGO")
        range?.let { conn.setRequestProperty("Range", it) }
        val code = conn.responseCode
        if (code != if (range == null) 200 else 206) {
            conn.disconnect()
            throw HttpStatus(code)
        }
        return conn
    }

    private fun fetch(name: String): ByteArray {
        val conn = open(URL("$base/$name"))
        try {
            return conn.inputStream.use { it.readBytes() }
        } finally {
            conn.disconnect()
        }
    }

    private fun fetchRange(name: String, offset: Long, length: Int): ByteArray {
        val range = "bytes=$offset-${offset + length - 1}"
        val known = direct?.takeIf { it.first == name }?.second
        val conn = try {
            open(known ?: URL("$base/$name"), range)
        } catch (e: HttpStatus) {
            // Adresse finale expirée : on repart de la release.
            if (known == null) throw e
            direct = null
            open(URL("$base/$name"), range)
        }
        try {
            direct = name to conn.url
            val data = conn.inputStream.use { it.readBytes() }
            if (data.size != length) throw IOException("plage incomplète")
            return data
        } finally {
            conn.disconnect()
        }
    }

    /** Sans String.format : l'index a près de 18 000 empreintes, relues à l'ouverture de l'app. */
    private fun hex(b: ByteArray): String {
        val out = CharArray(b.size * 2)
        for (i in b.indices) {
            val v = b[i].toInt() and 0xff
            out[2 * i] = DIGITS[v ushr 4]
            out[2 * i + 1] = DIGITS[v and 15]
        }
        return String(out)
    }

    companion object {
        /** Format de carte lu par cette version de l'app (format de carte-auto.json). */
        const val FORMAT = 2

        private const val INDEX = "index.bin"
        private const val EMBEDDED = "carte"
        private const val DIGITS = "0123456789abcdef"

        /** Style de la carte livrée dans l'app, tuiles lues dans l'APK : seule l'adresse de la source change. */
        fun embeddedStyle(template: String): String {
            val style = JSONObject(template.replace("{CARTE}", "asset://$EMBEDDED"))
            val sources = style.getJSONObject("sources")
            sources.keys().forEach { key ->
                sources.getJSONObject(key).takeIf { it.has("tiles") }?.apply {
                    remove("tiles")
                    put("url", "pmtiles://asset://$EMBEDDED/carte.pmtiles")
                }
            }
            return style.toString()
        }
    }
}
