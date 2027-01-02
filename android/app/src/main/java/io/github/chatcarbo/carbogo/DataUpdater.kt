package io.github.chatcarbo.carbogo

import android.content.Context
import android.net.ConnectivityManager
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.time.LocalDate

/**
 * Récupère les paquets horaires publiés chaque semaine sur la GitHub Release
 * « donnees-v<format> » du dépôt.
 *
 * À chaque vérification, l'app lit le manifeste (quelques ko) et la liste des arrêts des
 * régions, puis télécharge les paquets plus récents que ceux du téléphone : les trains
 * d'abord, puis les seules régions déjà utiles ([Prefs.regions]). Ils sont
 * vérifiés par leur empreinte SHA-256, puis rangés dans files/packs. [CarboData.open]
 * les installe ensuite.
 * Aucune donnée personnelle n'est envoyée : de simples téléchargements de fichiers.
 */
class DataUpdater(private val context: Context) {
    sealed interface Outcome {
        /** Le téléphone a déjà les horaires les plus récents. */
        data object UpToDate : Outcome
        /** Nouveaux paquets téléchargés, prêts à être installés. */
        data object Ready : Outcome
        /** Nouveaux paquets disponibles ([size] octets), mais on attend le Wi-Fi. */
        data class WaitingWifi(val size: Long) : Outcome
        data class Failed(val reason: String) : Outcome
    }

    private val base get() = dataUrl.trimEnd('/') + "/donnees-v${CarboData.FORMAT}"

    fun metered(): Boolean =
        (context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager).isActiveNetworkMetered

    /** Vérifie la release et télécharge les paquets plus récents ; [progress] suit le téléchargement (0 à 100). Bloquant. */
    fun check(allowMetered: Boolean, progress: (Int) -> Unit = {}): Outcome {
        val upToDate = { if (CarboData.hasUpdate(context)) Outcome.Ready else Outcome.UpToDate }
        if (dataUrl.isBlank()) return upToDate()
        val regions = Prefs(context).regions
        return update(allowMetered, upToDate, progress) { !it.onDemand || it.id in regions }
    }

    /** Télécharge les régions [ids], sans toucher aux autres horaires : quelques Mo. Bloquant. */
    fun fetchRegions(ids: Set<String>, allowMetered: Boolean): Outcome {
        val ready = { CarboData.usable(context, ids, LocalDate.now(LOCAL_ZONE)) }
        if (dataUrl.isBlank()) return if (ready()) Outcome.Ready else Outcome.Failed(tr("aucun paquet publié", "no package published"))
        return update(allowMetered, { if (ready()) Outcome.Ready else Outcome.Failed(tr("région absente cette semaine", "region missing this week")) }, {}) { it.id in ids }
    }

    private fun update(allowMetered: Boolean, upToDate: () -> Outcome, progress: (Int) -> Unit, wanted: (PackInfo) -> Boolean): Outcome = synchronized(LOCK) {
        val remote = try {
            DataManifest.parse(fetch("$base/manifest.json").toString(Charsets.UTF_8))
                ?: return Outcome.Failed(tr("paquet illisible", "unreadable package"))
        } catch (e: Exception) {
            return Outcome.Failed(if (e is HttpStatus && e.code == 404) tr("aucun paquet publié", "no package published") else tr("hors ligne", "offline"))
        }
        return try {
            for (f in CarboData.missingStops(context, remote)) CarboData.storeStops(context, f, fetchFile(f, newTmpDir()))
            CarboData.storeCatalogue(context, remote)
            val here = CarboData.available(context)
            val missing = remote.packs.sortedBy { it.onDemand }
                .filter { p -> wanted(p) && p.newerThan(here.firstOrNull { it.id == p.id }) }
            if (missing.isEmpty()) return upToDate()
            if (!allowMetered && metered()) return Outcome.WaitingWifi(missing.sumOf { it.downloadSize })
            val size = missing.sumOf { it.downloadSize }.coerceAtLeast(1)
            var done = 0L
            var shown = -1
            val count = { n: Int ->
                done += n
                val pct = (done * 100 / size).toInt().coerceIn(0, 100)
                if (pct != shown) {
                    shown = pct
                    progress(pct)
                }
            }
            count(0)
            missing.forEach { download(it, count) }
            Outcome.Ready
        } catch (e: Exception) {
            Outcome.Failed(if (e is IOException && e.message?.startsWith("empreinte") == true) tr("fichier abîmé", "damaged file") else tr("téléchargement interrompu", "download interrupted"))
        } finally {
            tmpDir().deleteRecursively()
        }
    }

    private fun tmpDir() = File(context.cacheDir, "paquet")

    private fun newTmpDir() = tmpDir().apply { deleteRecursively(); mkdirs() }

    /** Télécharge [f] dans [dir], taille et empreinte vérifiées. */
    private fun fetchFile(f: DataFile, dir: File, count: (Int) -> Unit = {}): File {
        val zst = File(dir, f.compressedName)
        val digest = MessageDigest.getInstance("SHA-256")
        val conn = open("$base/${f.compressedName}")
        try {
            conn.inputStream.use { input ->
                zst.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        total += n
                        // Pas plus que la taille annoncée par le manifeste (C34).
                        if (total > f.compressedSize) throw IOException("empreinte de ${f.compressedName} : trop long")
                        digest.update(buf, 0, n)
                        out.write(buf, 0, n)
                        count(n)
                    }
                }
            }
        } finally {
            conn.disconnect()
        }
        if (hex(digest.digest()) != f.compressedSha256) throw IOException("empreinte de ${f.compressedName}")
        return zst
    }

    private fun download(p: PackInfo, count: (Int) -> Unit) {
        val dir = newTmpDir()
        for (f in p.files) fetchFile(f, dir, count)
        // La description en dernier : sa présence signale un paquet complet.
        CarboData.writeText(File(dir, "pack.json"), p.raw)
        val to = File(CarboData.packsDir(context).apply { mkdirs() }, p.id)
        to.deleteRecursively()
        if (!dir.renameTo(to)) throw IOException("rangement de ${p.id}")
    }

    companion object {
        /** Un téléchargement à la fois : horaires de la semaine et région partagent le dossier temporaire. */
        private val LOCK = Any()

        /** Adresse des releases ; les tests la remplacent par un serveur local. */
        @androidx.annotation.VisibleForTesting
        internal var dataUrl: String = BuildConfig.DATA_URL
    }

    private class HttpStatus(val code: Int) : IOException("HTTP $code")

    private fun open(url: String): HttpURLConnection {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 10_000
        conn.readTimeout = 30_000
        conn.instanceFollowRedirects = true
        conn.setRequestProperty("User-Agent", "CarboGO")
        val code = conn.responseCode
        if (code != 200) {
            conn.disconnect()
            throw HttpStatus(code)
        }
        return conn
    }

    private fun fetch(url: String): ByteArray {
        val conn = open(url)
        try {
            return conn.inputStream.use { it.readBytes() }
        } finally {
            conn.disconnect()
        }
    }

    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
}
