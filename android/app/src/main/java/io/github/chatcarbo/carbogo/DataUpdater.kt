package io.github.chatcarbo.carbogo

import android.content.Context
import android.net.ConnectivityManager
import io.github.chatcarbo.carbogo.core.decompressZstdChecked
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Récupère le paquet horaires publié chaque semaine sur la GitHub Release
 * « donnees-v<format> » du dépôt (routine .github/workflows/donnees.yml).
 *
 * Seul le manifeste (moins de 1 ko) est lu à chaque vérification ; les fichiers
 * (une dizaine de Mo) ne sont téléchargés que s'ils sont plus récents, vérifiés
 * par leur empreinte SHA-256 avant et après décompression, puis rangés dans
 * files/data-maj. [CarboData.open] les installe ensuite.
 * Aucune donnée personnelle n'est envoyée : de simples téléchargements de fichiers.
 */
class DataUpdater(private val context: Context) {
    sealed interface Outcome {
        /** Le téléphone a déjà les horaires les plus récents. */
        data object UpToDate : Outcome
        /** Nouveau paquet téléchargé, prêt à être installé. */
        data class Ready(val manifest: DataManifest) : Outcome
        /** Nouveau paquet disponible, mais on attend le Wi-Fi. */
        data class WaitingWifi(val manifest: DataManifest) : Outcome
        data class Failed(val reason: String) : Outcome
    }

    private val base get() = dataUrl.trimEnd('/') + "/donnees-v${CarboData.FORMAT}"

    fun metered(): Boolean =
        (context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager).isActiveNetworkMetered

    /** Vérifie la release et télécharge le paquet s'il est plus récent ; [progress] suit le téléchargement (0 à 100). Bloquant. */
    fun check(allowMetered: Boolean, progress: (Int) -> Unit = {}): Outcome {
        if (dataUrl.isBlank()) return Outcome.UpToDate
        val remote = try {
            DataManifest.parse(fetch("$base/manifest.json").toString(Charsets.UTF_8))
                ?: return Outcome.Failed(tr("paquet illisible", "unreadable package"))
        } catch (e: Exception) {
            return Outcome.Failed(if (e is HttpStatus && e.code == 404) tr("aucun paquet publié", "no package published") else tr("hors ligne", "offline"))
        }
        // Un autre format attendra une nouvelle version de l'app.
        if (remote.format != CarboData.FORMAT) return Outcome.UpToDate
        val staged = CarboData.staged(context)
        if (staged != null && !remote.newerThan(staged)) {
            return if (staged.newerThan(CarboData.installed(context))) Outcome.Ready(staged) else Outcome.UpToDate
        }
        if (!remote.newerThan(CarboData.installed(context))) return Outcome.UpToDate
        if (!allowMetered && metered()) return Outcome.WaitingWifi(remote)
        return try {
            download(remote, progress)
            Outcome.Ready(remote)
        } catch (e: Exception) {
            CarboData.stagingDir(context).deleteRecursively()
            Outcome.Failed(if (e is IOException && e.message?.startsWith("empreinte") == true) tr("fichier abîmé", "damaged file") else tr("téléchargement interrompu", "download interrupted"))
        }
    }

    private fun download(m: DataManifest, progress: (Int) -> Unit) {
        val size = m.downloadSize.coerceAtLeast(1)
        var done = 0L
        var shown = 0
        progress(0)
        val dir = CarboData.stagingDir(context)
        dir.deleteRecursively()
        dir.mkdirs()
        for (f in m.files) {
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
                            done += n
                            val pct = (done * 100 / size).toInt().coerceIn(0, 100)
                            if (pct != shown) {
                                shown = pct
                                progress(pct)
                            }
                        }
                    }
                }
            } finally {
                conn.disconnect()
            }
            if (hex(digest.digest()) != f.compressedSha256) throw IOException("empreinte de ${f.compressedName}")
            val plain = File(dir, f.name)
            // Décompression bornée à la taille annoncée, empreinte vérifiée avant
            // que le fichier n'apparaisse sous son nom (C34).
            try {
                decompressZstdChecked(zst.path, plain.path, f.size.toULong(), f.sha256)
            } catch (e: Exception) {
                throw IOException("empreinte de ${f.name}", e)
            }
            zst.delete()
        }
        // Le manifeste en dernier : sa présence signale un paquet complet.
        val tmp = File(dir, "manifest.json.tmp")
        tmp.writeText(m.raw)
        if (!tmp.renameTo(File(dir, "manifest.json"))) throw IOException("écriture du manifeste")
    }

    companion object {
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
