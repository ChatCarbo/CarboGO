package io.github.chatcarbo.carbogo

import android.content.Context
import io.github.chatcarbo.carbogo.core.CarboGo
import io.github.chatcarbo.carbogo.core.checkFiles
import io.github.chatcarbo.carbogo.core.decompressZstdChecked
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.time.LocalDate

/** Un fichier d'un paquet horaires, tel que décrit par manifest.json (carbogo-builder). */
data class DataFile(
    val name: String,
    val compressedName: String,
    val size: Long,
    val compressedSize: Long,
    val sha256: String,
    val compressedSha256: String,
)

/** Manifeste d'un paquet horaires : version, jours couverts et fichiers. */
data class DataManifest(
    val raw: String,
    val format: Int,
    val version: String,
    val generatedAt: String,
    val serviceStart: LocalDate,
    val serviceDays: Int,
    val files: List<DataFile>,
) {
    /** Dernier jour de service couvert. */
    val lastDay: LocalDate get() = serviceStart.plusDays(serviceDays - 1L)
    val downloadSize: Long get() = files.sumOf { it.compressedSize }

    /** Ce paquet est-il plus récent que [other] (premier jour, puis date de construction) ? */
    fun newerThan(other: DataManifest?): Boolean = other == null || ORDER.compare(this, other) > 0

    companion object {
        val ORDER: Comparator<DataManifest> = compareBy<DataManifest>({ it.serviceStart }, { it.generatedAt })

        fun parse(text: String?): DataManifest? = try {
            val o = JSONObject(text ?: return null)
            val files = o.getJSONArray("files")
            DataManifest(
                raw = text,
                format = o.getInt("format"),
                version = o.getString("version"),
                generatedAt = o.optString("generated_at"),
                serviceStart = LocalDate.parse(o.getString("service_start")),
                serviceDays = o.getInt("service_days"),
                files = (0 until files.length()).map { i ->
                    val f = files.getJSONObject(i)
                    DataFile(
                        f.getString("name"),
                        f.getString("compressed_name"),
                        f.getLong("size"),
                        f.getLong("compressed_size"),
                        f.getString("sha256"),
                        f.getString("compressed_sha256"),
                    )
                },
            )
        } catch (e: Exception) {
            null
        }
    }
}

/**
 * Paquets horaires sur le téléphone. Trois sources possibles, la plus récente gagne :
 * - le paquet installé (files/data, décompressé) ;
 * - le paquet embarqué dans l'APK (assets/data, .zst) ;
 * - le paquet téléchargé par [DataUpdater] (files/data-maj, déjà décompressé et vérifié).
 *
 * Les fichiers sont remplacés par renommage, jamais modifiés en place : un moteur
 * encore ouvert sur l'ancien paquet continue de fonctionner. Quand le paquet change,
 * les numéros de gares et de lignes peuvent changer : favoris et évitements sont
 * retrouvés par les zones d'arrêt IDFM et l'identifiant des lignes.
 */
object CarboData {
    /**
     * Format de paquet lu par cette version de l'app (DATA_FORMAT du builder).
     * Format 2 : identifiant de génération commun aux deux fichiers, restrictions
     * de montée et de descente. Un paquet installé de format 1 est remplacé par
     * celui de l'APK ; la release « donnees-v1 » reste pour les anciennes versions.
     */
    const val FORMAT = 2
    private val FILES = listOf("network.sqlite", "timetable.bin")

    private fun dir(context: Context) = File(context.filesDir, "data")
    fun stagingDir(context: Context) = File(context.filesDir, "data-maj")

    /** Paquet installé et utilisé. */
    fun installed(context: Context): DataManifest? {
        val d = dir(context)
        if (FILES.any { !File(d, it).exists() }) return null
        return DataManifest.parse(File(d, "manifest.json").takeIf { it.exists() }?.readText())
            ?.takeIf { it.format == FORMAT }
    }

    /** Paquet téléchargé, complet et vérifié, pas encore installé. */
    fun staged(context: Context): DataManifest? {
        val d = stagingDir(context)
        val m = DataManifest.parse(File(d, "manifest.json").takeIf { it.exists() }?.readText()) ?: return null
        return m.takeIf { it.format == FORMAT && FILES.all { n -> File(d, n).exists() } }
    }

    private fun bundled(context: Context): DataManifest? = try {
        DataManifest.parse(context.assets.open("data/manifest.json").bufferedReader().use { it.readText() })
            ?.takeIf { it.format == FORMAT }
    } catch (e: IOException) {
        null
    }

    /** Un nouveau paquet attend-il d'être installé ? */
    fun hasUpdate(context: Context): Boolean = staged(context)?.newerThan(installed(context)) == true

    /**
     * Installe le paquet le plus récent si besoin et ouvre le cœur Rust.
     * [previous] : moteur déjà ouvert (rechargement à chaud), pour retrouver favoris et évitements.
     */
    @Synchronized
    fun open(context: Context, previous: CarboGo? = null): CarboGo? {
        val d = dir(context).apply { mkdirs() }
        val current = installed(context)
        val bundled = bundled(context)
        val staged = staged(context)
        val best = listOfNotNull(current, bundled, staged).maxWithOrNull(DataManifest.ORDER) ?: return null
        if (current != null && best.raw == current.raw) {
            if (staged != null && !staged.newerThan(current)) stagingDir(context).deleteRecursively()
            try {
                return openIn(d)
            } catch (e: Exception) {
                // Paquet installé illisible ou fichiers de générations différentes (C05) :
                // on revient à celui de l'APK.
                if (bundled == null) throw e
                installBundled(context)
                return openIn(d)
            }
        }

        // Le paquet change : on note d'abord les gares et lignes des favoris et évitements.
        val keys = when {
            previous != null -> runCatching { PrefKeys.of(previous, Prefs(context)) }.getOrNull()
            current == null -> null
            else -> try {
                openIn(d).use { PrefKeys.of(it, Prefs(context)) }
            } catch (e: Exception) {
                null
            }
        }
        val core = try {
            if (best === staged) installStaged(context, staged) else installBundled(context)
            openIn(d)
        } catch (e: Exception) {
            // Paquet téléchargé illisible : on l'oublie et on revient à celui de l'APK.
            if (best !== staged || bundled == null) throw e
            stagingDir(context).deleteRecursively()
            installBundled(context)
            openIn(d)
        }
        keys?.applyTo(core, Prefs(context))
        if (staged != null && best !== staged) stagingDir(context).deleteRecursively()
        return core
    }

    /**
     * Ouvre le réseau de [d]. Tout son contenu est vérifié à la première ouverture, puis quand
     * les fichiers ou la version de l'app changent. Sinon il est rouvert sans tout relire :
     * cette vérification prenait l'essentiel du temps d'ouverture.
     */
    private fun openIn(d: File): CarboGo {
        val network = File(d, "network.sqlite").path
        val timetable = File(d, "timetable.bin").path
        if (verified(d)) runCatching { CarboGo.openVerified(network, timetable) }.onSuccess { return it }
        mark(d).delete()
        // Sans la marque (plus de place ?), le prochain lancement vérifie de nouveau.
        return CarboGo.open(network, timetable).also { runCatching { mark(d).writeText(state(d)) } }
    }

    /**
     * Relit en entier les horaires installés, après une recherche qui échoue. Abîmés, ils sont
     * oubliés : la prochaine installation les refait. Vrai s'ils étaient abîmés.
     */
    @Synchronized
    fun forgetIfDamaged(context: Context): Boolean {
        val d = dir(context)
        if (runCatching { checkFiles(File(d, "network.sqlite").path, File(d, "timetable.bin").path) }.isSuccess) return false
        mark(d).delete()
        File(d, "manifest.json").delete()
        return true
    }

    /** L'APK ou un téléchargement permet-il de réinstaller des horaires tout de suite ? */
    fun canReinstall(context: Context): Boolean = bundled(context) != null || staged(context) != null

    private var watching = false

    /** Après un arrêt brutal, peut-être dû à des horaires abîmés, le lancement suivant vérifie tout. */
    fun watchCrashes(context: Context) {
        if (watching) return
        watching = true
        val d = dir(context)
        val next = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            mark(d).delete()
            next?.uncaughtException(thread, e)
        }
    }

    private fun mark(d: File) = File(d, "verifie")

    /** Version de l'app, taille et date des fichiers : ce qui était vrai à la dernière vérification complète. */
    private fun state(d: File): String =
        "${BuildConfig.VERSION_CODE} " + listOf(File(d, "network.sqlite"), File(d, "timetable.bin")).joinToString(" ") { "${it.length()}/${it.lastModified()}" }

    private fun verified(d: File): Boolean = runCatching { mark(d).readText() }.getOrNull() == state(d)

    /** Les horaires s'ouvriront-ils en quelques instants, sans rien vérifier ni installer ? */
    fun opensFast(context: Context): Boolean = verified(dir(context)) && !File(stagingDir(context), "manifest.json").exists()

    private fun installStaged(context: Context, m: DataManifest) {
        val src = stagingDir(context)
        val d = dir(context)
        // Manifeste effacé d'abord : une installation interrompue entre les deux
        // renommages ne passe pas pour un paquet complet (C05).
        File(d, "manifest.json").delete()
        for (name in FILES) {
            if (!File(src, name).renameTo(File(d, name))) throw IOException("installation de $name")
        }
        writeManifest(d, m.raw)
        src.deleteRecursively()
    }

    private fun installBundled(context: Context) {
        val d = dir(context)
        val raw = context.assets.open("data/manifest.json").bufferedReader().use { it.readText() }
        val m = DataManifest.parse(raw) ?: throw IOException("manifeste de l'APK illisible")
        File(d, "manifest.json").delete()
        for (name in FILES) {
            val f = m.files.firstOrNull { it.name == name } ?: throw IOException("$name absent du manifeste")
            val tmp = File(context.cacheDir, "$name.zst")
            try {
                context.assets.open("data/$name.zst").use { input ->
                    tmp.outputStream().use { input.copyTo(it) }
                }
                // Taille et empreinte vérifiées avant de remplacer le fichier (C34).
                decompressZstdChecked(tmp.path, File(d, name).path, f.size.toULong(), f.sha256)
            } finally {
                tmp.delete()
            }
        }
        writeManifest(d, raw)
    }

    private fun writeManifest(d: File, raw: String) {
        val tmp = File(d, "manifest.json.tmp")
        tmp.writeText(raw)
        if (!tmp.renameTo(File(d, "manifest.json"))) throw IOException("écriture du manifeste")
    }
}

/**
 * Gares et lignes citées par les favoris et évitements, sous une forme qui ne dépend
 * pas des numéros internes du paquet : zones d'arrêt IDFM pour les gares,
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
