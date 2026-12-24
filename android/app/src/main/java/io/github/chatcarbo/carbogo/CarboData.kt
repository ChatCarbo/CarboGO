package io.github.chatcarbo.carbogo

import android.content.Context
import io.github.chatcarbo.carbogo.core.CarboGo
import io.github.chatcarbo.carbogo.core.PackPaths
import io.github.chatcarbo.carbogo.core.decompressZstdChecked
import io.github.chatcarbo.carbogo.core.mergePacks
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.time.LocalDate

/** Un fichier d'un paquet horaires, tel que décrit par manifest.json (carbogo-builder). */
data class DataFile(
    val compressedName: String,
    val size: Long,
    val compressedSize: Long,
    val sha256: String,
    val compressedSha256: String,
)

/** Un paquet régional du manifeste (« fr-idfm », « fr-trains », « fr-cvl »). */
data class PackInfo(
    /** Entrée du manifeste, avec sa date de construction : gardée telle quelle sur le téléphone. */
    val raw: String,
    val id: String,
    val name: String,
    /** Le socle : toujours installé. */
    val required: Boolean,
    val dependsOn: List<String>,
    val datasetId: String,
    val generatedAt: String,
    val firstDay: LocalDate,
    val lastDay: LocalDate,
    val network: DataFile,
    val timetable: DataFile,
    val attribution: List<String>,
) {
    val files: List<DataFile> get() = listOf(network, timetable)
    val downloadSize: Long get() = files.sumOf { it.compressedSize }

    /** Ce paquet est-il plus récent que [other] (premier jour, puis date de construction) ? */
    fun newerThan(other: PackInfo?): Boolean = other == null || ORDER.compare(this, other) > 0

    companion object {
        val ORDER: Comparator<PackInfo> = compareBy<PackInfo>({ it.firstDay }, { it.generatedAt })

        fun parse(o: JSONObject, generatedAt: String): PackInfo {
            if (!o.has("generated_at")) o.put("generated_at", generatedAt)
            val files = o.getJSONObject("files")
            val file = { key: String ->
                val f = files.getJSONObject(key)
                val name = f.getString("compressed_name")
                // Ces noms deviennent des chemins : rien d'autre qu'un nom de fichier.
                require(SAFE_NAME.matches(name)) { "nom de fichier : $name" }
                DataFile(name, f.getLong("size"), f.getLong("compressed_size"), f.getString("sha256"), f.getString("compressed_sha256"))
            }
            val id = o.getString("id")
            require(SAFE_NAME.matches(id)) { "identifiant de paquet : $id" }
            return PackInfo(
                raw = o.toString(),
                id = id,
                name = o.getString("name"),
                required = o.optBoolean("required"),
                dependsOn = strings(o.optJSONArray("depends_on")),
                datasetId = o.getString("dataset_id"),
                generatedAt = o.getString("generated_at"),
                firstDay = LocalDate.parse(o.getString("valid_from")),
                lastDay = LocalDate.parse(o.getString("valid_until")),
                network = file("network"),
                timetable = file("timetable"),
                attribution = strings(o.optJSONArray("attribution")),
            )
        }

        private val SAFE_NAME = Regex("[A-Za-z0-9_-][A-Za-z0-9._-]*")

        private fun strings(a: JSONArray?): List<String> = a?.let { (0 until it.length()).map(it::getString) }.orEmpty()
    }
}

/** Manifeste : les paquets proposés, ou ceux qui sont installés. */
data class DataManifest(val packs: List<PackInfo>) {
    /** Le paquet toujours installé, dont les jours font foi. */
    val base: PackInfo? get() = packs.firstOrNull { it.required }

    fun pack(id: String): PackInfo? = packs.firstOrNull { it.id == id }

    fun toJson(): String =
        JSONObject().put("schema_version", SCHEMA).put("packs", JSONArray(packs.map { JSONObject(it.raw) })).toString()

    companion object {
        private const val SCHEMA = 2

        /** Null si le manifeste est illisible ; les paquets d'un autre format sont ignorés. */
        fun parse(text: String?): DataManifest? = try {
            val o = JSONObject(text ?: return null)
            if (o.getInt("schema_version") != SCHEMA) {
                null
            } else {
                val packs = o.getJSONArray("packs")
                DataManifest(
                    (0 until packs.length()).map(packs::getJSONObject)
                        .filter { it.getInt("format") == CarboData.FORMAT }
                        .map { PackInfo.parse(it, o.optString("generated_at")) },
                )
            }
        } catch (e: Exception) {
            null
        }
    }
}

/** Une région dans les réglages. */
data class Region(
    val id: String,
    val name: String,
    val size: Long,
    val lastDay: LocalDate,
    val on: Boolean,
    /** Socle, ou paquet dont une région choisie a besoin : ne peut pas être décoché. */
    val locked: Boolean,
)

/**
 * Paquets horaires sur le téléphone.
 *
 * Chaque paquet a deux sources possibles, la plus récente gagne :
 * - l'APK (assets/data, .zst) ;
 * - les téléchargements de [DataUpdater] (files/packs/<id>, .zst vérifiés).
 *
 * L'Île-de-France et les régions choisies sont décompressées, fusionnées par le cœur
 * Rust et rangées dans files/data, seul endroit que l'app lit ensuite. manifest.json y
 * décrit les paquets du résultat.
 *
 * Les fichiers sont remplacés par renommage, jamais modifiés en place : un moteur
 * encore ouvert sur l'ancien réseau continue de fonctionner. Quand le réseau change,
 * les numéros de gares et de lignes peuvent changer : favoris et évitements sont
 * retrouvés par les zones d'arrêt et l'identifiant des lignes.
 */
object CarboData {
    /** Format de paquet lu par cette version de l'app (PACK_FORMAT du builder). */
    const val FORMAT = 3
    private const val NETWORK = "network.sqlite"
    private const val TIMETABLE = "timetable.bin"

    private fun dir(context: Context) = File(context.filesDir, "data")
    private fun workDir(context: Context) = File(context.filesDir, "data-maj")

    /** Paquets téléchargés, un dossier par paquet ; pack.json signale un paquet complet. */
    fun packsDir(context: Context) = File(context.filesDir, "packs")

    private fun paths(d: File) = File(d, NETWORK).path to File(d, TIMETABLE).path

    private fun complete(d: File) = File(d, NETWORK).exists() && File(d, TIMETABLE).exists()

    /** Paquets du réseau installé et utilisé. */
    fun installed(context: Context): DataManifest? {
        val d = dir(context)
        if (!complete(d)) return null
        return DataManifest.parse(File(d, "manifest.json").takeIf { it.exists() }?.readText())?.takeIf { it.base != null }
    }

    private fun bundled(context: Context): DataManifest? = try {
        DataManifest.parse(context.assets.open("data/manifest.json").bufferedReader().use { it.readText() })
    } catch (e: IOException) {
        null
    }

    /** Paquet téléchargé, complet et vérifié. */
    private fun downloaded(context: Context, id: String): PackInfo? {
        val d = File(packsDir(context), id)
        return try {
            PackInfo.parse(JSONObject(File(d, "pack.json").readText()), "")
                .takeIf { it.id == id && it.files.all { f -> File(d, f.compressedName).exists() } }
        } catch (e: Exception) {
            null
        }
    }

    /** La version la plus récente de chaque paquet présent sur le téléphone. */
    fun available(context: Context): List<PackInfo> {
        val bundled = bundled(context)?.packs.orEmpty()
        val ids = bundled.map { it.id } + packsDir(context).list().orEmpty().sorted()
        return ids.distinct().mapNotNull { id ->
            listOfNotNull(bundled.firstOrNull { it.id == id }, downloaded(context, id)).maxWithOrNull(PackInfo.ORDER)
        }
    }

    private fun catalogFile(context: Context) = File(packsDir(context), "catalogue.json")

    /** Garde la liste des paquets publiés, pour proposer les régions pas encore téléchargées. */
    fun saveCatalog(context: Context, m: DataManifest) {
        packsDir(context).mkdirs()
        writeText(catalogFile(context), m.toJson())
    }

    /** Tous les paquets connus : ceux du téléphone, puis ceux qui se téléchargent. */
    private fun known(context: Context): List<PackInfo> {
        val here = available(context)
        val catalog = DataManifest.parse(catalogFile(context).takeIf { it.exists() }?.readText())?.packs.orEmpty()
        return here + catalog.filter { c -> here.none { it.id == c.id } }
    }

    /** Régions choisies, socle et dépendances compris, dans l'ordre du manifeste. */
    fun wantedIds(packs: List<PackInfo>, chosen: Set<String>): List<String> {
        val on = LinkedHashSet<String>()
        fun add(p: PackInfo) {
            if (on.add(p.id)) p.dependsOn.forEach { d -> packs.firstOrNull { it.id == d }?.let(::add) }
        }
        packs.filter { it.required || it.id in chosen }.forEach(::add)
        return packs.sortedByDescending { it.required }.map { it.id }.filter { it in on }
    }

    fun wantedIds(context: Context): List<String> = wantedIds(known(context), Prefs(context).regions)

    /** Faut-il télécharger avant d'ajouter une région : paquet absent, ou resté sur le téléphone et périmé ? */
    fun mustDownload(wanted: List<String>, here: List<PackInfo>, today: LocalDate): Boolean = wanted.any { id ->
        val p = here.firstOrNull { it.id == id }
        // Le socle, déjà en service, est suivi par la vérification de la semaine.
        p == null || (!p.required && p.lastDay.isBefore(today))
    }

    /** Paquets à installer, le socle d'abord ; vide sans socle. */
    private fun wanted(context: Context): List<PackInfo> {
        val here = available(context)
        val packs = wantedIds(context).mapNotNull { id -> here.firstOrNull { it.id == id } }
        return if (packs.firstOrNull()?.required == true) packs else emptyList()
    }

    /** Régions proposées dans les réglages. */
    fun regions(context: Context): List<Region> {
        val packs = known(context)
        val chosen = Prefs(context).regions
        val on = wantedIds(packs, chosen).toSet()
        return packs.map { p ->
            val needed = packs.any { it.id in on && p.id in it.dependsOn }
            Region(p.id, p.name, p.downloadSize, p.lastDay, on = p.id in on, locked = p.required || needed)
        }
    }

    private fun same(a: DataManifest?, b: List<PackInfo>): Boolean = a?.packs?.map { it.datasetId } == b.map { it.datasetId }

    /** Le réseau installé est-il à refaire (horaires plus récents, régions changées) ? */
    fun hasUpdate(context: Context): Boolean = wanted(context).let { it.isNotEmpty() && !same(installed(context), it) }

    /**
     * Prépare le réseau (paquets les plus récents, régions choisies) si besoin et ouvre le
     * cœur Rust. [previous] : moteur déjà ouvert (rechargement à chaud), pour retrouver
     * favoris et évitements.
     */
    @Synchronized
    fun open(context: Context, previous: CarboGo? = null): CarboGo? {
        val d = dir(context).apply { mkdirs() }
        val current = installed(context)
        val wanted = wanted(context)
        if (wanted.isEmpty() && current == null) return null
        if (current != null && (wanted.isEmpty() || same(current, wanted))) {
            try {
                return openIn(d)
            } catch (e: Exception) {
                // Réseau installé illisible ou fichiers de générations différentes (C05) : on le refait.
                if (wanted.isEmpty()) throw e
            }
        }

        // Le réseau change : on note d'abord les gares et lignes des favoris et évitements,
        // y compris depuis un paquet d'une version plus ancienne de l'app.
        val prefs = Prefs(context)
        val keys = when {
            previous != null -> PrefKeys.of(previous, prefs)
            !complete(d) -> null
            else -> try {
                openIn(d).use { PrefKeys.of(it, prefs) }
            } catch (e: Exception) {
                null
            }
        }
        val core = try {
            install(context, wanted)
        } catch (e: Exception) {
            // Un paquet téléchargé est peut-être illisible : on les oublie et on revient à ceux
            // de l'APK. Sinon (plus de place ?), on garde le réseau installé, ou l'Île-de-France seule.
            packsDir(context).deleteRecursively()
            val again = wanted(context)
            try {
                install(context, again.ifEmpty { throw e })
            } catch (e: Exception) {
                if (installed(context) != null) return openIn(d)
                install(context, again.take(1).ifEmpty { throw e })
            }
        }
        keys?.applyTo(core, prefs)
        return core
    }

    private fun openIn(d: File): CarboGo = paths(d).let { (n, t) -> CarboGo.open(n, t) }

    /** Décompresse et fusionne [packs] à part, puis remplace le réseau installé. */
    private fun install(context: Context, packs: List<PackInfo>): CarboGo {
        val work = workDir(context)
        work.deleteRecursively()
        work.mkdirs()
        try {
            val files = packs.map { p ->
                val to = { f: DataFile, name: String -> File(work, name).path.also { unpack(context, p, f, it) } }
                PackPaths(to(p.network, "${p.id}.sqlite"), to(p.timetable, "${p.id}.bin"))
            }
            val (network, timetable) = paths(work)
            if (files.size == 1) {
                rename(File(files[0].network), File(network))
                rename(File(files[0].timetable), File(timetable))
                // Vérifié avant de toucher au réseau installé ; la fusion le fait elle-même.
                CarboGo.open(network, timetable).close()
            } else {
                mergePacks(files, network, timetable)
            }
            val d = dir(context)
            // Manifeste effacé d'abord : une installation interrompue entre les deux
            // renommages ne passe pas pour un réseau complet (C05).
            File(d, "manifest.json").delete()
            rename(File(network), File(d, NETWORK))
            rename(File(timetable), File(d, TIMETABLE))
            writeText(File(d, "manifest.json"), DataManifest(packs).toJson())
            return openIn(d)
        } finally {
            work.deleteRecursively()
        }
    }

    /** Taille et empreinte sont vérifiées avant que [to] n'apparaisse (C34). */
    private fun unpack(context: Context, p: PackInfo, f: DataFile, to: String) {
        val local = File(File(packsDir(context), p.id), f.compressedName)
        if (local.exists()) {
            decompressZstdChecked(local.path, to, f.size.toULong(), f.sha256)
            return
        }
        val tmp = File("$to.zst")
        try {
            context.assets.open("data/${f.compressedName}").use { input -> tmp.outputStream().use { input.copyTo(it) } }
            decompressZstdChecked(tmp.path, to, f.size.toULong(), f.sha256)
        } finally {
            tmp.delete()
        }
    }

    private fun rename(from: File, to: File) {
        if (!from.renameTo(to)) throw IOException("installation de ${to.name}")
    }

    fun writeText(to: File, text: String) {
        val tmp = File(to.path + ".tmp")
        tmp.writeText(text)
        rename(tmp, to)
    }
}

/**
 * Gares et lignes citées par les favoris et évitements, sous une forme qui ne dépend
 * pas des numéros internes du paquet : zones d'arrêt pour les gares,
 * identifiant GTFS pour les lignes.
 */
private class PrefKeys(val stations: Map<UInt, List<String>>, val lines: Map<UInt, String>) {
    fun applyTo(core: CarboGo, prefs: Prefs) {
        val byId = core.lines().associate { it.id to it.idx }
        val st = HashMap<UInt, UInt?>()
        stations.forEach { (old, areas) -> st[old] = core.stationsForAreas(areas).firstOrNull() }
        val station = { i: UInt -> st[i] }
        prefs.avoidStations = prefs.avoidStations.mapNotNull(station).toSet()
        prefs.avoidLines = prefs.avoidLines.mapNotNull { lines[it]?.let(byId::get) }.toSet()
        prefs.places = prefs.places.mapNotNull { p -> station(p.station)?.let { p.copy(station = it) } }
        prefs.trips = prefs.trips.mapNotNull { t ->
            val to = station(t.to) ?: return@mapNotNull null
            val from = t.from?.let { station(it) ?: return@mapNotNull null }
            FavTrip(from, to)
        }
    }

    companion object {
        fun of(core: CarboGo, prefs: Prefs): PrefKeys {
            val used = prefs.avoidStations + prefs.places.map { it.station } +
                prefs.trips.flatMap { listOfNotNull(it.from, it.to) }
            val stations = used.associateWith { core.stationAreas(it) }.filterValues { it.isNotEmpty() }
            val ids = core.lines().associate { it.idx to it.id }
            val lines = prefs.avoidLines.mapNotNull { i -> ids[i]?.let { i to it } }.toMap()
            return PrefKeys(stations, lines)
        }
    }
}
