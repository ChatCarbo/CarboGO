package io.github.chatcarbo.carbogo

import android.content.Context
import io.github.chatcarbo.carbogo.core.CarboGo
import io.github.chatcarbo.carbogo.core.checkFiles
import io.github.chatcarbo.carbogo.core.PackPaths
import io.github.chatcarbo.carbogo.core.StopFile
import io.github.chatcarbo.carbogo.core.StopIndex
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
    val datasetId: String,
    val generatedAt: String,
    val firstDay: LocalDate,
    val lastDay: LocalDate,
    val network: DataFile,
    val timetable: DataFile,
    /** Arrêts d'une région installée au besoin ; null pour le socle, ou un paquet d'avant la V2.5. */
    val stops: DataFile?,
    val attribution: List<String>,
    /** Réseaux vérifiés par un vrai trajet, et jour de ce trajet ; les autres sont « au mieux ». */
    val verified: Map<String, LocalDate> = emptyMap(),
    /** Réseaux dont des trajets ont été comparés au calculateur officiel, et jour de la comparaison. */
    val compared: Map<String, LocalDate> = emptyMap(),
    /** Lignes prises à bord, par identifiant, et jour ou mois de ce trajet, prêt à afficher. */
    val verifiedLines: Map<String, String> = emptyMap(),
    /** Réseaux dont les horaires publiés s'arrêtent avant la fin du paquet, et leur dernier jour (Ended.kt). */
    val ended: Map<String, LocalDate> = emptyMap(),
) {
    val files: List<DataFile> get() = listOf(network, timetable)
    val downloadSize: Long get() = files.sumOf { it.compressedSize }

    /** Région que l'app n'installe qu'au premier besoin ([RegionsPart]) : tout sauf les trains. */
    val onDemand: Boolean get() = id != CarboData.BASE

    /** Région sans le détail du paquet : « Hauts-de-France, cars interurbains » → « Hauts-de-France ». */
    val regionName: String get() = name.substringBefore(" (").substringBefore(",")

    /** Ce paquet est-il plus récent que [other] (premier jour, puis date de construction) ? */
    fun newerThan(other: PackInfo?): Boolean = other == null || ORDER.compare(this, other) > 0

    companion object {
        val ORDER: Comparator<PackInfo> = compareBy<PackInfo>({ it.firstDay }, { it.generatedAt })

        fun parse(o: JSONObject, generatedAt: String): PackInfo {
            if (!o.has("generated_at")) o.put("generated_at", generatedAt)
            val files = o.getJSONObject("files")
            val file = { f: JSONObject ->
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
                datasetId = o.getString("dataset_id"),
                generatedAt = o.getString("generated_at"),
                firstDay = LocalDate.parse(o.getString("valid_from")),
                lastDay = LocalDate.parse(o.getString("valid_until")),
                network = file(files.getJSONObject("network")),
                timetable = file(files.getJSONObject("timetable")),
                // L'Île-de-France range sa liste à part, pour rester lisible par l'app V2.
                stops = (files.optJSONObject("stops") ?: o.optJSONObject("stops"))?.let { file(it) },
                attribution = strings(o.optJSONArray("attribution")),
                verified = days(o.optJSONObject("verified")),
                compared = days(o.optJSONObject("compared")),
                ended = days(o.optJSONObject("ended")),
                verifiedLines = o.optJSONObject("verified_lines")
                    ?.let { v -> v.keys().asSequence().associateWith { NetworkTrust.date(v.getString(it)) } }.orEmpty(),
            )
        }

        private val SAFE_NAME = Regex("[A-Za-z0-9_-][A-Za-z0-9._-]*")

        /** « {"TER": "2026-12-20"} » : un jour par réseau. */
        private fun days(o: JSONObject?): Map<String, LocalDate> =
            o?.let { v -> v.keys().asSequence().associateWith { LocalDate.parse(v.getString(it)) } }.orEmpty()

        private fun strings(a: JSONArray?): List<String> = a?.let { (0 until it.length()).map(it::getString) }.orEmpty()
    }
}

/** Manifeste : les paquets proposés, ou ceux qui sont installés. */
data class DataManifest(
    val packs: List<PackInfo>,
    val generatedAt: String = "",
    /** Adresses du temps réel des régions ([FeedList]) ; null pour les paquets installés. */
    val realtime: String? = null,
) {
    /** Le socle, toujours installé. */
    val base: PackInfo? get() = pack(CarboData.BASE)

    /** Le premier paquet fusionné, dont les jours sont ceux du réseau installé. */
    val calendar: PackInfo? get() = packs.firstOrNull()

    fun pack(id: String): PackInfo? = packs.firstOrNull { it.id == id }

    fun toJson(): String =
        JSONObject().put("schema_version", SCHEMA).put("packs", JSONArray(packs.map { JSONObject(it.raw) }))
            .put("generated_at", generatedAt).put("realtime", realtime?.let(::JSONObject)).toString()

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
                    o.optString("generated_at"),
                    o.optJSONObject("realtime")?.toString(),
                )
            }
        } catch (e: Exception) {
            null
        }
    }
}

/**
 * Paquets horaires sur le téléphone.
 *
 * Chaque paquet a deux sources possibles, la plus récente gagne :
 * - l'APK (assets/data, .zst) ;
 * - les téléchargements de [DataUpdater] (files/packs/<id>, .zst vérifiés).
 *
 * Les trains et les régions déjà utiles ([Prefs.regions]), Île-de-France comprise, sont
 * décompressés, fusionnés par le cœur Rust et rangés dans files/data, seul endroit que
 * l'app lit ensuite. manifest.json y décrit les paquets du résultat. Les autres régions
 * n'ont sur le téléphone que la liste de leurs arrêts ([regionIndex]).
 *
 * Les fichiers sont remplacés par renommage, jamais modifiés en place : un moteur
 * encore ouvert sur l'ancien réseau continue de fonctionner. Quand le réseau change,
 * les numéros de gares et de lignes peuvent changer : favoris et évitements sont
 * retrouvés par les zones d'arrêt et l'identifiant des lignes.
 */
object CarboData {
    /** Format de paquet lu par cette version de l'app (PACK_FORMAT du builder). */
    const val FORMAT = 3

    /** Le socle, toujours installé : les trains de toute la France. */
    const val BASE = "fr-trains"

    /** L'Île-de-France : une région comme les autres, mais toujours la première à fusionner. */
    const val IDFM = "fr-idfm"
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

    /** Fichiers de paquets réellement dans l'APK : son manifeste décrit aussi les régions à télécharger. */
    private fun bundledFiles(context: Context): Set<String> = context.assets.list("data").orEmpty().toSet()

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
        val inApk = bundledFiles(context)
        val bundled = bundled(context)?.packs.orEmpty().filter { p -> p.files.all { it.compressedName in inApk } }
        val ids = bundled.map { it.id } + packsDir(context).list().orEmpty().sorted()
        return ids.distinct().mapNotNull { id ->
            listOfNotNull(bundled.firstOrNull { it.id == id }, downloaded(context, id)).maxWithOrNull(PackInfo.ORDER)
        }
    }

    /** Paquets à installer, dans l'ordre de la fusion ; vide sans socle. */
    private fun wanted(context: Context): List<PackInfo> = wanted(available(context), Prefs(context).regions)

    /**
     * Le socle et les régions de [regions]. L'Île-de-France passe devant : ses noms de gares,
     * ses forfaits et ses durées de correspondance l'emportent (merge.rs). Un paquet qui
     * n'est plus publié finit par ne plus couvrir aucun jour du socle : on le laisse de côté
     * plutôt que de montrer des gares sans passage.
     */
    fun wanted(here: List<PackInfo>, regions: Set<String>): List<PackInfo> {
        val base = here.firstOrNull { it.id == BASE } ?: return emptyList()
        val used = here.filter { it.onDemand && it.id in regions && !it.lastDay.isBefore(base.firstDay) && !it.firstDay.isAfter(base.lastDay) }
        val (idfm, others) = used.partition { it.id == IDFM }
        return idfm + base + others
    }

    /** Les régions [ids] peuvent-elles être installées sans rien télécharger, avec des horaires encore valables ? */
    fun usable(context: Context, ids: Set<String>, today: LocalDate): Boolean =
        wanted(available(context), ids).filter { !it.lastDay.isBefore(today) }.map { it.id }.containsAll(ids)

    private fun same(a: DataManifest?, b: List<PackInfo>): Boolean = a?.packs?.map { it.datasetId } == b.map { it.datasetId }

    /** Le réseau installé est-il à refaire (horaires plus récents) ? */
    fun hasUpdate(context: Context): Boolean = wanted(context).let { it.isNotEmpty() && !same(installed(context), it) }

    /** Réseau fusionné dans files/data-maj, prêt à remplacer celui qui est installé. */
    class Prepared internal constructor(internal val packs: List<PackInfo>)

    /**
     * Décompresse et fusionne les paquets à installer, sans toucher au réseau en service :
     * c'est la partie longue. Null s'il n'y a rien à changer, ou si rien de mieux que le
     * réseau installé n'a pu être préparé.
     */
    @Synchronized
    fun prepare(context: Context): Prepared? {
        val wanted = wanted(context)
        return if (wanted.isEmpty() || same(installed(context), wanted)) null else prepare(context, wanted)
    }

    private fun prepare(context: Context, wanted: List<PackInfo>): Prepared? = try {
        build(context, wanted)
    } catch (e: Exception) {
        // Un paquet téléchargé est peut-être illisible : on les oublie et on revient à ceux
        // de l'APK. Sinon (plus de place ?), on garde le réseau installé, ou les trains seuls.
        packsDir(context).deleteRecursively()
        val again = wanted(context)
        try {
            build(context, again.ifEmpty { throw e })
        } catch (e: Exception) {
            // Le réseau de la V1 n'a pas de manifeste lisible ici, mais il s'ouvre et a les gares du voyageur.
            if (installed(context) != null || opens(context)) null else build(context, again.filter { !it.onDemand }.ifEmpty { throw e })
        }
    }

    private fun opens(context: Context): Boolean = dir(context).let { d -> complete(d) && runCatching { openIn(d).close() }.isSuccess }

    /**
     * Ouvre le cœur Rust sur le réseau le plus récent, après l'avoir préparé si besoin.
     * [previous] : moteur déjà ouvert (rechargement à chaud), pour retrouver favoris et
     * évitements. [prepared] : résultat de [prepare], déjà fait.
     */
    @Synchronized
    fun open(context: Context, previous: CarboGo? = null, prepared: Prepared? = null): CarboGo? {
        val d = dir(context).apply { mkdirs() }
        val current = installed(context)
        keepIdfm(context, complete(d) && (current == null || current.pack(IDFM) != null))
        val prefs = Prefs(context)
        // Changement de réseau interrompu avant d'avoir retrouvé les favoris : on le termine.
        val pending = Choices.pending(prefs)
        var wanted = prepared?.packs ?: wanted(context)
        if (wanted.isEmpty() && current == null) return null
        if (prepared == null && current != null && (wanted.isEmpty() || same(current, wanted))) {
            try {
                return openIn(d).also { pending?.applyTo(it, prefs) }
            } catch (e: Exception) {
                // Réseau installé illisible ou fichiers de générations différentes (C05) : on le refait.
                if (wanted.isEmpty()) throw e
            }
        }

        // Le réseau change : on note d'abord les gares et lignes des favoris et évitements,
        // y compris depuis un paquet d'une version plus ancienne de l'app.
        val choices = when {
            pending != null -> pending
            previous != null -> runCatching { Choices.of(previous, prefs) }.getOrNull()
            !complete(d) -> null
            else -> try {
                openIn(d).use { Choices.of(it, prefs) }
            } catch (e: Exception) {
                null
            }
        }
        val ready = prepared ?: run {
            // Un réseau d'avant les régions au besoin les contient toutes : on garde celles des favoris.
            val used = choices?.areas().orEmpty()
            if (current?.packs.orEmpty().any { it.id !in wanted.map { w -> w.id } } && used.isNotEmpty()) {
                regionIndex(context)?.use { prefs.regions += it.packsOf(used) }
                wanted = wanted(context)
            }
            prepare(context, wanted) ?: return openIn(d).also { pending?.applyTo(it, prefs) }
        }
        // Notés sur le téléphone avant de toucher au réseau : une coupure ne les fait pas pointer ailleurs.
        if (choices != null && !choices.note(prefs) && complete(d)) {
            workDir(context).deleteRecursively()
            return openIn(d).also { choices.applyTo(it, prefs) }
        }
        val core = install(context, ready)
        choices?.applyTo(core, prefs)
        return core
    }

    /** Un réseau installé par la V1 (sans manifeste lisible) ou la V2 contient l'Île-de-France : elle reste. */
    private fun keepIdfm(context: Context, had: Boolean) {
        val prefs = Prefs(context)
        if (prefs.idfmChecked) return
        if (had) prefs.regions += IDFM
        prefs.idfmChecked = true
    }

    private fun openIn(d: File): CarboGo {
        val start = System.nanoTime()
        return openChecked(d).also { Measures.openMs = (System.nanoTime() - start) / 1_000_000 }
    }

    /**
     * Ouvre le réseau de [d]. Tout son contenu est vérifié à la première ouverture, puis quand
     * les fichiers ou la version de l'app changent. Sinon il est rouvert sans tout relire :
     * cette vérification prenait l'essentiel du temps d'ouverture.
     */
    private fun openChecked(d: File): CarboGo {
        val network = File(d, NETWORK).path
        val timetable = File(d, TIMETABLE).path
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
        if (runCatching { checkFiles(File(d, NETWORK).path, File(d, TIMETABLE).path) }.isSuccess) return false
        mark(d).delete()
        File(d, "manifest.json").delete()
        return true
    }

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
        "${BuildConfig.VERSION_CODE} " + listOf(File(d, NETWORK), File(d, TIMETABLE)).joinToString(" ") { "${it.length()}/${it.lastModified()}" }

    private fun verified(d: File): Boolean = runCatching { mark(d).readText() }.getOrNull() == state(d)

    /**
     * Les horaires s'ouvriront-ils en quelques instants, sans rien vérifier ni préparer ? Faux s'il
     * faut refaire le réseau (nouveaux horaires, région ajoutée).
     */
    fun opensFast(context: Context): Boolean = verified(dir(context)) && !hasUpdate(context)

    /** Décompresse et fusionne [packs] dans [workDir]. */
    private fun build(context: Context, packs: List<PackInfo>): Prepared {
        val start = System.nanoTime()
        val work = workDir(context)
        work.deleteRecursively()
        work.mkdirs()
        try {
            val files = packs.map { p ->
                val to = { f: DataFile, name: String -> File(work, name).path.also { unpack(context, p.id, f, it) } }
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
                files.forEach { File(it.network).delete(); File(it.timetable).delete() }
            }
            Measures.prepareMs = (System.nanoTime() - start) / 1_000_000
            return Prepared(packs)
        } catch (e: Exception) {
            work.deleteRecursively()
            throw e
        }
    }

    /** Remplace le réseau installé par celui de [build]. */
    private fun install(context: Context, ready: Prepared): CarboGo {
        val work = workDir(context)
        try {
            val (network, timetable) = paths(work)
            val d = dir(context)
            // Manifeste effacé d'abord : une installation interrompue entre les deux
            // renommages ne passe pas pour un réseau complet (C05).
            File(d, "manifest.json").delete()
            rename(File(network), File(d, NETWORK))
            rename(File(timetable), File(d, TIMETABLE))
            writeText(File(d, "manifest.json"), DataManifest(ready.packs).toJson())
            return openIn(d)
        } finally {
            work.deleteRecursively()
        }
    }

    /** Taille et empreinte sont vérifiées avant que [to] n'apparaisse (C34). */
    private fun unpack(context: Context, id: String, f: DataFile, to: String) {
        val local = File(File(packsDir(context), id), f.compressedName)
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

    // ---------------------------------------------------------------- régions à installer au besoin

    /** Arrêts des régions, décompressés (<empreinte>.tsv), et dernier manifeste publié. */
    private fun stopsDir(context: Context) = File(context.filesDir, "stops")

    private fun stopsFile(context: Context, f: DataFile) = File(stopsDir(context), "${f.sha256}.tsv")

    /** Dernier manifeste publié que le téléphone a reçu. */
    private fun published(context: Context): DataManifest? =
        DataManifest.parse(File(stopsDir(context), "manifest.json").takeIf { it.exists() }?.readText())

    /** Adresses du temps réel des régions : celles du manifeste le plus récent qui les donne, publié ou livré avec l'app. */
    fun realtimeFeeds(context: Context): FeedList? = listOfNotNull(published(context), bundled(context))
        .sortedByDescending { it.generatedAt }
        .firstNotNullOfOrNull { m -> m.realtime?.let { runCatching { FeedList(JSONObject(it)) }.getOrNull() } }

    /** Régions proposées : la description la plus récente de chacune, de l'APK ou du dernier manifeste publié. */
    fun regions(context: Context): List<PackInfo> {
        return (published(context)?.packs.orEmpty() + bundled(context)?.packs.orEmpty())
            .filter { it.onDemand }
            .groupBy { it.id }
            // Un manifeste d'avant la V2.5 ne donne pas les arrêts d'Île-de-France.
            .map { (_, same) -> (same.filter { it.stops != null }.ifEmpty { same }).maxWith(PackInfo.ORDER) }
    }

    /** Arrêts des régions que [remote] décrit mais dont la liste n'est pas encore sur le téléphone. */
    fun missingStops(context: Context, remote: DataManifest): List<DataFile> {
        val inApk = bundledFiles(context)
        return remote.packs.mapNotNull { it.stops }.filter { !stopsFile(context, it).exists() && it.compressedName !in inApk }
    }

    fun storeStops(context: Context, f: DataFile, zst: File) {
        stopsDir(context).mkdirs()
        decompressZstdChecked(zst.path, stopsFile(context, f).path, f.size.toULong(), f.sha256)
    }

    /** Retient le manifeste publié, une fois les listes d'arrêts sur le téléphone, et oublie les anciennes. */
    fun storeCatalogue(context: Context, remote: DataManifest) {
        stopsDir(context).mkdirs()
        writeText(File(stopsDir(context), "manifest.json"), remote.toJson())
        val keep = regions(context).mapNotNull { it.stops?.sha256 }.map { "$it.tsv" }
        stopsDir(context).listFiles { f -> f.extension == "tsv" && f.name !in keep }?.forEach { it.delete() }
    }

    /** Arrêts de toutes les régions ; null si aucune liste n'est lisible. */
    @Synchronized
    fun regionIndex(context: Context): StopIndex? = try {
        val files = regions(context).mapNotNull { p ->
            val f = p.stops ?: return@mapNotNull null
            val to = stopsFile(context, f)
            if (!to.exists()) {
                stopsDir(context).mkdirs()
                unpack(context, p.id, f, to.path)
            }
            StopFile(p.id, to.path)
        }
        if (files.isEmpty()) null else StopIndex.open(files)
    } catch (e: Exception) {
        null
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
 * Favoris et évitements, sous une forme qui ne dépend pas des numéros internes du réseau :
 * zones d'arrêt pour les gares, identifiant GTFS pour les lignes.
 *
 * Gardés dans les préférences ([Prefs.choices]) d'un réseau à l'autre. Ce que le nouveau
 * réseau n'a pas (région pas installée faute de place, arrêt retiré) y reste, et revient
 * avec le premier réseau qui l'a.
 */
internal class Choices private constructor(private val items: JSONObject) {
    private fun list(key: String): List<JSONObject> = items.optJSONArray(key)?.let { a -> List(a.length(), a::getJSONObject) }.orEmpty()

    /** Zones d'arrêt de toutes les gares citées. */
    fun areas(): List<String> =
        (list(PLACES) + list(TRIPS) + list(STATIONS)).flatMap { o -> listOf("station", "from", "to").flatMap { o.areas(it).orEmpty() } }

    /** À faire avant de changer de réseau. Faux si le téléphone n'a pas pu l'écrire. */
    fun note(prefs: Prefs): Boolean = prefs.noteChoices(JSONObject(items.toString()).put(TO_APPLY, true).toString())

    /** Remplace les numéros des préférences par ceux de [core], en une seule écriture. */
    fun applyTo(core: CarboGo, prefs: Prefs) {
        val lineIds = core.lines().associate { it.id to it.idx }
        val station = { o: JSONObject, key: String -> o.areas(key)?.let { core.stationsForAreas(it).firstOrNull() } }
        val rest = JSONObject()

        /** Ce que [find] ne retrouve pas reste à retrouver. */
        fun <T : Any> resolve(key: String, find: (JSONObject) -> T?): List<T> {
            val (found, lost) = list(key).map { it to find(it) }.partition { it.second != null }
            if (lost.isNotEmpty()) rest.put(key, JSONArray(lost.map { it.first }))
            return found.mapNotNull { it.second }
        }
        prefs.applyChoices(
            // Un nom donné entre-temps à un autre lieu l'emporte.
            places = resolve(PLACES) { o -> station(o, "station")?.let { FavPlace(o.getString("label"), it) } }.distinctBy { it.label },
            trips = resolve(TRIPS) { o ->
                val from = station(o, "from")
                station(o, "to")?.takeIf { from != null || !o.has("from") }?.let { FavTrip(from, it) }
            }.distinct(),
            avoidStations = resolve(STATIONS) { station(it, "station") }.toSet(),
            avoidLines = resolve(LINES) { lineIds[it.getString("line")] }.toSet(),
            rest = rest.takeIf { it.length() > 0 }?.toString(),
        )
    }

    companion object {
        private const val PLACES = "places"
        private const val TRIPS = "trips"
        private const val STATIONS = "avoid_stations"
        private const val LINES = "avoid_lines"
        private const val TO_APPLY = "to_apply"

        private fun JSONObject.areas(key: String): List<String>? = optJSONArray(key)?.let { a -> List(a.length(), a::getString) }

        private fun stored(prefs: Prefs): JSONObject? = try {
            prefs.choices?.let(::JSONObject)
        } catch (e: org.json.JSONException) {
            null
        }

        /** Changement de réseau commencé : les numéros des préférences sont peut-être ceux de l'ancien. */
        fun pending(prefs: Prefs): Choices? = stored(prefs)?.takeIf { it.optBoolean(TO_APPLY) }?.let(::Choices)

        /** Choix des préférences, dont les numéros sont ceux de [core], et ceux qui attendent encore leur réseau. */
        fun of(core: CarboGo, prefs: Prefs): Choices {
            val lineIds = core.lines().associate { it.idx to it.id }
            val areas = { i: UInt -> core.stationAreas(i).takeIf { it.isNotEmpty() }?.let { JSONArray(it) } }
            val now = mapOf(
                PLACES to prefs.places.mapNotNull { p -> areas(p.station)?.let { JSONObject().put("label", p.label).put("station", it) } },
                TRIPS to prefs.trips.mapNotNull { t ->
                    val to = areas(t.to) ?: return@mapNotNull null
                    val from = t.from?.let { areas(it) ?: return@mapNotNull null }
                    JSONObject().put("to", to).apply { from?.let { put("from", it) } }
                },
                STATIONS to prefs.avoidStations.mapNotNull { i -> areas(i)?.let { JSONObject().put("station", it) } },
                LINES to prefs.avoidLines.mapNotNull { i -> lineIds[i]?.let { JSONObject().put("line", it) } },
            )
            val waiting = stored(prefs)?.let(::Choices)
            val all = JSONObject()
            now.forEach { (key, items) -> all.put(key, JSONArray(items + waiting?.list(key).orEmpty())) }
            return Choices(all)
        }
    }
}
