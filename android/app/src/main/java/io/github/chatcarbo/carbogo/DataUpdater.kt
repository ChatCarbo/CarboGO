package io.github.chatcarbo.carbogo

import android.content.Context
import android.net.ConnectivityManager
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Récupère les paquets horaires publiés chaque semaine sur la GitHub Release
 * « donnees-v<format> » du dépôt.
 *
 * Seul le manifeste (quelques ko) est lu à chaque vérification ; seuls les paquets de
 * l'Île-de-France et des régions choisies sont téléchargés, s'ils sont plus récents,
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

    private val base = BuildConfig.DATA_URL.trimEnd('/') + "/donnees-v${CarboData.FORMAT}"

    fun metered(): Boolean =
        (context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager).isActiveNetworkMetered

    /** Vérifie la release et télécharge les paquets plus récents. Bloquant. */
    fun check(allowMetered: Boolean): Outcome {
        val upToDate = { if (CarboData.hasUpdate(context)) Outcome.Ready else Outcome.UpToDate }
        if (BuildConfig.DATA_URL.isBlank()) return upToDate()
        val remote = try {
            DataManifest.parse(fetch("$base/manifest.json").toString(Charsets.UTF_8))
                ?: return Outcome.Failed("paquet illisible")
        } catch (e: Exception) {
            return Outcome.Failed(if (e is HttpStatus && e.code == 404) "aucun paquet publié" else "hors ligne")
        }
        CarboData.saveCatalog(context, remote)
        val here = CarboData.available(context)
        val missing = CarboData.wantedIds(context).mapNotNull(remote::pack)
            .filter { p -> p.newerThan(here.firstOrNull { it.id == p.id }) }
        if (missing.isEmpty()) return upToDate()
        if (!allowMetered && metered()) return Outcome.WaitingWifi(missing.sumOf { it.downloadSize })
        return try {
            missing.forEach(::download)
            Outcome.Ready
        } catch (e: Exception) {
            Outcome.Failed(if (e is IOException && e.message?.startsWith("empreinte") == true) "fichier abîmé" else "téléchargement interrompu")
        } finally {
            tmpDir().deleteRecursively()
        }
    }

    private fun tmpDir() = File(context.cacheDir, "paquet")

    private fun download(p: PackInfo) {
        val dir = tmpDir()
        dir.deleteRecursively()
        dir.mkdirs()
        for (f in p.files) {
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
                        }
                    }
                }
            } finally {
                conn.disconnect()
            }
            if (hex(digest.digest()) != f.compressedSha256) throw IOException("empreinte de ${f.compressedName}")
        }
        // La description en dernier : sa présence signale un paquet complet.
        CarboData.writeText(File(dir, "pack.json"), p.raw)
        val to = File(CarboData.packsDir(context).apply { mkdirs() }, p.id)
        to.deleteRecursively()
        if (!dir.renameTo(to)) throw IOException("rangement de ${p.id}")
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
