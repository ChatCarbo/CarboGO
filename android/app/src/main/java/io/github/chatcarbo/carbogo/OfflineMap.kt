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

/**
 * Description de la carte publiée (carte-auto.json, .github/scripts/decouper-carte.py).
 * GitHub limite un fichier à 2 Gio : la France tient dans plusieurs fichiers de tuiles
 * ([parts]), chacun avec son index.
 */
data class MapManifest(val format: Int, val version: String, val parts: List<Part>, val assets: MapFile) {
    data class Part(val name: String, val index: MapFile)

    companion object {
        fun parse(text: String): MapManifest? = try {
            val o = JSONObject(text)
            val file = { from: JSONObject, key: String -> from.getJSONObject(key).let { MapFile(it.getString("name"), it.getLong("size"), it.getString("sha256")) } }
            val more = o.optJSONArray("suite") ?: JSONArray()
            val parts = (listOf(o) + (0 until more.length()).map(more::getJSONObject)).map { Part(it.getString("name"), file(it, "index")) }
            MapManifest(o.getInt("format"), o.getString("version"), parts, file(o, "assets"))
        } catch (e: Exception) {
            null
        }
    }
}

/** Place d'un morceau dans le fichier de tuiles [file] ; nom vide dans l'index gardé sur le téléphone. */
private class Slot(val file: String, val offset: Long, val length: Int, val size: Int, val sha256: String)

/** Un morceau présent sur le téléphone. */
private data class Held(val sha256: String, val bytes: Long, val seen: Long)

/**
 * Carte hors ligne : les morceaux de carte utiles à cet utilisateur, et eux seuls.
 *
 * La CI publie chaque mois la carte, découpée
 * en carrés (release « carte-auto-v<format> »). L'app dit ce qu'elle veut couvrir
 * ([MapNeed]) ; [sync] télécharge les morceaux manquants par plages d'octets, les vérifie
 * (SHA-256) et range leurs tuiles dans une base MBTiles que MapLibre lit directement.
 *
 * Zstandard compresse fort mais MapLibre ne le lit pas : chaque morceau est décompressé
 * une fois, à l'arrivée, et ses tuiles sont gardées en gzip. L'affichage n'attend rien.
 *
 * La base affichée n'est jamais modifiée : une copie complétée la remplace. Une région
 * entière est longue à télécharger : l'état est noté en route ([STEP]), et un
 * téléchargement coupé reprend où il en était.
 */
class OfflineMap(
    private val context: Context,
    private val dataUrl: String = BuildConfig.DATA_URL,
) {
    sealed interface Outcome {
        /** Rien à télécharger. */
        data object UpToDate : Outcome
        data object Installed : Outcome
        data object WaitingWifi : Outcome
        data class Failed(val reason: String) : Outcome
    }

    private val base = dataUrl.trimEnd('/') + "/carte-auto-v$FORMAT"
    private val dir = File(context.filesDir, "carte-auto")
    private val stateFile = File(dir, "etat.json")
    private val work = File(dir, "travail")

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

    /** La carte du téléphone, prête à afficher ; null si elle n'est pas installée. */
    fun view(): OfflineView? {
        val s = state() ?: return null
        return try {
            recover(File(dir, s.file))
            val assets = File(dir, s.assets)
            val tiles = "mbtiles://${File(dir, s.file).absolutePath}?file={x}/{y}/{z}.mlt"
            val style = JSONObject(File(assets, "style.json").readText().replace("{CARTE}", "file://${assets.absolutePath}").replace("{TUILES}", tiles))
            // Le fond en ligne nomme sa source pareil, et MapLibre garde pour un même nom le
            // format de tuiles vu en premier (MVT ou MLT) : un nom à part, sinon la carte
            // reste vide en passant de l'un à l'autre.
            val sources = style.getJSONObject("sources")
            val top = sources.keys().asSequence().maxOf { sources.getJSONObject(it).optInt("maxzoom", OfflineView.STREET_ZOOM) }
            style.put("sources", JSONObject().also { own -> sources.keys().forEach { own.put(OWN + it, sources.getJSONObject(it).put("maxzoom", "{ZOOM}")) } })
            val layers = style.getJSONArray("layers")
            for (i in 0 until layers.length()) layers.getJSONObject(i).let { l -> if (l.has("source")) l.put("source", OWN + l.getString("source")) }
            OfflineView(style.toString(), s.cells.keys, top)
        } catch (e: Exception) {
            null
        }
    }

    /** Version (AAAAMMJJ) et place occupée, pour les réglages. */
    fun summary(): Pair<String, Long>? = state()?.let { s -> s.version to dir.walk().filter { it.isFile }.sumOf { it.length() } }

    fun metered(): Boolean =
        (context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager).isActiveNetworkMetered

    /**
     * Télécharge ce qui manque pour couvrir [wanted] (les plus utiles d'abord), et ce qui a
     * changé dans la carte du mois. Bloquant. [pinned] : régions entières, hors du
     * plafond [LIMIT]. [keep] : relu entre deux demandes, arrête tout si la carte n'est plus
     * demandée ou si le choix a changé. [progress] : de 0 à 100.
     */
    fun sync(
        wanted: List<MapCell>,
        allowMetered: Boolean,
        pinned: Set<MapCell> = emptySet(),
        keep: () -> Boolean = { true },
        progress: (Int) -> Unit = {},
    ): Outcome {
        if (dataUrl.isBlank()) return Outcome.Failed(tr("adresse de téléchargement absente", "download address missing"))
        val now = System.currentTimeMillis()
        val old = state()
        val stale = old == null || now - old.checkedAt !in 0 until CHECK_MS
        // Hors des régions publiées, un morceau manque pour toujours : l'index évite d'insister.
        if (old != null && !stale) {
            val index = readIndex()
            if (index != null && wanted.all { it in old.cells || it !in index }) {
                touch(old, wanted, now)
                return Outcome.UpToDate
            }
        }
        if (!allowMetered && metered()) return Outcome.WaitingWifi
        return try {
            work.deleteRecursively()
            work.mkdirs()
            fetchMissing(old, wanted, pinned, now, keep, progress)
        } catch (e: HttpStatus) {
            Outcome.Failed(if (e.code == 404) tr("aucune carte publiée", "no map published") else tr("téléchargement refusé (${e.code})", "download refused (${e.code})"))
        } catch (e: BadFile) {
            Outcome.Failed(e.message!!)
        } catch (e: IOException) {
            Outcome.Failed(tr("téléchargement interrompu", "download interrupted"))
        } catch (e: Exception) {
            Outcome.Failed(tr("installation impossible", "could not install"))
        } finally {
            work.deleteRecursively()
        }
    }

    /**
     * Ne garde que les morceaux de [cells] et la vue d'ensemble : région retirée, ou carte
     * automatique coupée. Une base neuve, pour rendre la place au téléphone.
     */
    fun prune(cells: Set<MapCell>) {
        val s = state() ?: return
        val kept = s.cells.filterKeys { it in cells || it == MapCell.BASE }
        if (kept.size == s.cells.size) return
        val from = File(dir, s.file)
        recover(from)
        val file = freshName(s)
        val target = File(dir, file)
        try {
            openTiles(target).use { db ->
                db.execSQL("ATTACH DATABASE ? AS avant", arrayOf(from.path))
                db.beginTransaction()
                try {
                    kept.keys.forEach { c -> forTiles(c) { where, args -> db.execSQL("INSERT INTO tiles SELECT * FROM avant.tiles WHERE $where", args) } }
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
                db.execSQL("DETACH DATABASE avant")
            }
            save(State(file, s.assets, s.version, s.checkedAt, kept))
        } catch (e: Exception) {
            // Pas assez de place, par exemple : la carte d'avant reste entière.
            target.delete()
            return
        }
        cleanTiles(setOf(file))
    }

    /** Avancement de ces régions ; vide tant que la carte publiée n'a pas été vue. */
    fun cover(regions: List<MapRegion>): Map<String, RegionCover> {
        val index = readIndex() ?: return emptyMap()
        val held = state()?.cells.orEmpty()
        return regions.associate { r ->
            val there = r.cells.filter { it in index }
            r.id to RegionCover(there.size.toDouble() / r.cells.size, if (there.isEmpty()) 0.0 else there.count { it in held }.toDouble() / there.size)
        }
    }

    /** Supprime la carte du téléphone. */
    fun remove() {
        dir.deleteRecursively()
        removeLegacy()
    }

    /** Cartes par région des versions précédentes : jusqu'à 1,5 Go rendu au téléphone. */
    fun removeLegacy() = listOf("carte", "carte-maj", "carte-ancienne", "cartes").forEach { File(context.filesDir, it).deleteRecursively() }

    private fun openTiles(file: File): SQLiteDatabase = SQLiteDatabase.openOrCreateDatabase(file, null).also { db ->
        // Journal classique : une coupure en plein téléchargement laisse la base lisible.
        db.rawQuery("PRAGMA journal_mode=DELETE", null).use { it.moveToFirst() }
        db.execSQL("CREATE TABLE IF NOT EXISTS metadata (name TEXT, value TEXT)")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS tiles (zoom_level INTEGER, tile_column INTEGER, tile_row INTEGER, tile_data BLOB, " +
                "PRIMARY KEY (zoom_level, tile_column, tile_row)) WITHOUT ROWID",
        )
    }

    /** App arrêtée pendant une écriture : SQLite annule ce qui n'était pas fini, avant toute lecture ou copie. */
    private fun recover(file: File) {
        if (File(file.path + "-journal").exists()) openTiles(file).close()
    }

    private fun freshName(old: State?): String =
        generateSequence(System.currentTimeMillis()) { it + 1 }.map { "tuiles-$it.mbtiles" }.first { it != old?.file && !File(dir, it).exists() }

    private fun cleanTiles(keep: Set<String>) =
        dir.listFiles().orEmpty().filter { it.name.startsWith("tuiles-") && it.name.removeSuffix("-journal") !in keep }.forEach { it.delete() }

    private fun fetchMissing(old: State?, wanted: List<MapCell>, pinned: Set<MapCell>, now: Long, keep: () -> Boolean, progress: (Int) -> Unit): Outcome {
        val manifest = MapManifest.parse(fetch("carte-auto.json").toString(Charsets.UTF_8)) ?: throw BadFile(tr("carte illisible", "unreadable map"))
        if (manifest.format != FORMAT) throw BadFile(tr("carte d'un autre format : mets l'app à jour", "map in another format: please update the app"))
        val assets = installAssets(manifest.assets)
        val index = fetchIndex(manifest.parts)

        val missing = wanted.filter { c -> index[c]?.let { it.sha256 != old?.cells?.get(c)?.sha256 } ?: false }
        val total = missing.sumOf { index.getValue(it).length.toLong() }
        // Copie de la base, tuiles un peu plus grosses qu'à l'arrivée, et une marge.
        val room = 2 * (old?.let { File(dir, it.file).length() } ?: 0) + 2 * total + 20_000_000
        if (context.filesDir.usableSpace < room) throw BadFile(tr("pas assez de place (il faut ${room / 1_000_000} Mo libres)", "not enough space (${room / 1_000_000} MB free needed)"))

        val cells = LinkedHashMap(old?.cells.orEmpty())
        val file = freshName(old)
        val target = File(dir, file)
        // Dès que l'état désigne la base neuve, elle ne se jette plus.
        var saved = false
        var failure: Exception? = null
        try {
            old?.let {
                recover(File(dir, it.file))
                File(dir, it.file).copyTo(target)
            }
            openTiles(target).use { db ->
                var done = 0L
                var noted = 0L
                try {
                    for (run in runs(missing, index)) {
                        if (!keep()) throw IOException(tr("carte plus demandée", "map no longer requested"))
                        val first = index.getValue(run.first())
                        val last = index.getValue(run.last())
                        val data = fetchRange(first.file, first.offset, (last.offset + last.length - first.offset).toInt())
                        val stored = HashMap<MapCell, Held>()
                        db.beginTransaction()
                        try {
                            for (c in run) {
                                val slot = index.getValue(c)
                                stored[c] = Held(slot.sha256, store(db, c, unpack(data, (slot.offset - first.offset).toInt(), slot)), now)
                            }
                            db.setTransactionSuccessful()
                        } finally {
                            db.endTransaction()
                        }
                        cells += stored
                        done += data.size
                        progress((done * 100 / total.coerceAtLeast(1)).toInt())
                        if (done - noted >= STEP && MapCell.BASE in cells) {
                            save(State(file, assets, manifest.version, 0L, cells))
                            saved = true
                            noted = done
                        }
                    }
                } catch (e: IOException) {
                    // Réseau perdu en route : les morceaux déjà rangés servent quand même.
                    if (!saved && !keep() || MapCell.BASE !in cells) throw e
                    failure = e
                }
                wanted.forEach { c -> cells[c]?.let { cells[c] = it.copy(seen = now) } }
                evict(db, cells, wanted.toSet(), pinned)
            }
            if (!saved && !keep()) throw IOException(tr("carte plus demandée", "map no longer requested"))
            save(State(file, assets, manifest.version, if (failure == null) now else 0L, cells))
            saved = true
        } finally {
            if (!saved) target.delete()
        }
        // La base précédente peut être encore affichée : elle part à la mise à jour suivante.
        cleanTiles(setOfNotNull(file, old?.file))
        dir.listFiles().orEmpty().filter { it.name.startsWith("habillage-") && it.name != assets && it.name != old?.assets }.forEach { it.deleteRecursively() }
        removeLegacy()
        failure?.let { throw it }
        return if (missing.isEmpty() && old != null) Outcome.UpToDate else Outcome.Installed
    }

    /** Morceaux voisins dans le fichier publié, regroupés en une seule demande (8 Mo au plus). */
    private fun runs(cells: List<MapCell>, index: Map<MapCell, Slot>): List<List<MapCell>> {
        val out = ArrayList<MutableList<MapCell>>()
        // La vue d'ensemble d'abord (zoom 0) : sans elle, rien ne s'affiche. Puis les
        // environs, puis les rues : l'ordre du fichier publié.
        for (c in cells.sortedWith(compareBy({ it.zoom }, { index.getValue(it).file }, { index.getValue(it).offset }))) {
            val run = out.lastOrNull()
            val last = run?.last()?.let { index.getValue(it) }
            val slot = index.getValue(c)
            if (run != null && last!!.file == slot.file && last.offset + last.length == slot.offset && slot.offset + slot.length - index.getValue(run.first()).offset <= 8_000_000) run += c else out += mutableListOf(c)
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
            throw BadFile(tr("fichier abîmé", "damaged file"))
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

    private fun delete(db: SQLiteDatabase, cell: MapCell) =
        forTiles(cell) { where, args -> db.execSQL("DELETE FROM tiles WHERE $where", args) }

    /** Les tuiles d'un morceau, zoom par zoom : condition SQL et ses valeurs. */
    private fun forTiles(cell: MapCell, run: (String, Array<Any>) -> Unit) {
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
            run(
                "zoom_level = ? AND tile_column BETWEEN ? AND ? AND tile_row BETWEEN ? AND ?",
                arrayOf(z, cell.x.toLong() shl shift, ((cell.x + 1L) shl shift) - 1, top - y1, top - y0),
            )
        }
    }

    /** Au-delà de [LIMIT], les morceaux qui n'ont pas servi depuis le plus longtemps s'en vont. */
    private fun evict(db: SQLiteDatabase, cells: MutableMap<MapCell, Held>, wanted: Set<MapCell>, pinned: Set<MapCell>) {
        var bytes = cells.entries.filter { it.key !in pinned }.sumOf { it.value.bytes }
        for ((c, h) in cells.entries.filter { it.key !in wanted && it.key !in pinned && it.key != MapCell.BASE }.map { it.key to it.value }.sortedBy { it.second.seen }) {
            if (bytes <= LIMIT) break
            delete(db, c)
            cells.remove(c)
            bytes -= h.bytes
        }
    }

    /** Note que ces morceaux servent encore, une fois par jour au plus. */
    private fun touch(s: State, wanted: List<MapCell>, now: Long) {
        val late = wanted.filter { c -> s.cells[c]?.let { now - it.seen > DAY_MS } ?: false }
        if (late.isEmpty()) return
        val cells = s.cells + late.associateWith { s.cells.getValue(it).copy(seen = now) }
        save(State(s.file, s.assets, s.version, s.checkedAt, cells))
    }

    // ---------------------------------------------------------------- fichiers publiés

    /** Les index de tous les fichiers de tuiles, réunis ; gardés bout à bout sur le téléphone. */
    private fun fetchIndex(parts: List<MapManifest.Part>): Map<MapCell, Slot> {
        val all = File(work, "index-tous")
        val out = HashMap<MapCell, Slot>()
        for (p in parts) {
            val packed = File(work, "index.zst").apply { writeBytes(fetch(p.index.name)) }
            val raw = File(work, "index")
            try {
                decompressZstdChecked(packed.path, raw.path, p.index.size.toULong(), p.index.sha256)
            } catch (e: Exception) {
                throw BadFile(tr("fichier abîmé", "damaged file"))
            }
            val bytes = raw.readBytes()
            out += parseIndex(bytes, p.name) ?: throw BadFile(tr("carte illisible", "unreadable map"))
            all.appendBytes(bytes)
        }
        if (!all.renameTo(File(dir, INDEX))) throw IOException("installation de l'index")
        return out
    }

    private fun readIndex(): Map<MapCell, Slot>? = try {
        parseIndex(File(dir, INDEX).readBytes(), "")
    } catch (e: IOException) {
        null
    }

    private fun parseIndex(bytes: ByteArray, file: String): Map<MapCell, Slot>? = try {
        val b = ByteBuffer.wrap(bytes)
        val out = HashMap<MapCell, Slot>()
        while (b.hasRemaining()) {
            val cell = MapCell(b.get().toInt(), b.getShort().toInt() and 0xffff, b.getShort().toInt() and 0xffff)
            val offset = b.getLong()
            val length = b.getInt()
            val size = b.getInt()
            out[cell] = Slot(file, offset, length, size, hex(ByteArray(32).also(b::get)))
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
        if (hex(MessageDigest.getInstance("SHA-256").digest(data)) != f.sha256) throw BadFile(tr("fichier abîmé", "damaged file"))
        val tmp = File(work, name)
        unzip(data, tmp)
        target.deleteRecursively()
        if (!File(tmp, "style.json").exists() || !tmp.renameTo(target)) throw BadFile(tr("carte incomplète", "incomplete map"))
        return name
    }

    private fun unzip(zip: ByteArray, to: File) {
        val root = to.canonicalFile
        ZipInputStream(zip.inputStream()).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                val f = File(root, e.name).canonicalFile
                // Pas de chemin qui sorte du dossier de la carte.
                if (!f.path.startsWith(root.path + File.separator)) throw BadFile(tr("chemin refusé : ${e.name}", "path refused: ${e.name}"))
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
            if (data.size != length) throw IOException(tr("plage incomplète", "incomplete download"))
            return data
        } finally {
            conn.disconnect()
        }
    }

    /** Sans String.format, trop lent : l'index a plus de 21 000 empreintes pour toute la France. */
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

        /** Place accordée aux tuiles ; ce qui sert en ce moment reste, même au-delà. */
        const val LIMIT = 150_000_000L

        /** Téléchargé entre deux états notés : ce qu'une coupure peut faire perdre. */
        private const val STEP = 32_000_000L

        private const val DIGITS = "0123456789abcdef"
        private const val INDEX = "index.bin"

        /** Devant le nom des sources de la carte du téléphone. */
        private const val OWN = "telephone-"
        private const val DAY_MS = 24 * 3_600_000L

        /** Carte du mois : vérifiée une fois par semaine. */
        private const val CHECK_MS = 7 * DAY_MS
    }
}
