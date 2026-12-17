package io.github.chatcarbo.carbogo

import android.content.Context
import android.net.ConnectivityManager
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.zip.ZipInputStream

/** Description de la carte publiée (carte.json, .github/scripts/construire-carte.sh). */
data class MapManifest(
    val raw: String,
    val format: Int,
    val version: String,
    val name: String,
    val size: Long,
    val sha256: String,
) {
    companion object {
        fun parse(text: String?): MapManifest? = try {
            val o = JSONObject(text ?: return null)
            MapManifest(text, o.getInt("format"), o.getString("version"), o.getString("name"), o.getLong("size"), o.getString("sha256"))
        } catch (e: Exception) {
            null
        }
    }
}

/**
 * Carte hors ligne de l'Île-de-France, en option (Réglages → Carte hors ligne).
 *
 * Construite chaque mois par la CI à partir d'OpenStreetMap (tuiles vectorielles
 * PMTiles au schéma OpenMapTiles, style Liberty d'OpenFreeMap, polices et
 * pictogrammes) et publiée sur la release « carte-v<format> ». Une fois
 * téléchargée, la carte ne demande plus aucun réseau : la position et le trajet
 * affichés ne quittent pas le téléphone. Elle couvre toutes les gares desservies, plus environ 5 km.
 *
 * Les fichiers sont téléchargés dans files/carte-maj, vérifiés (SHA-256),
 * décompressés, puis mis en place par renommage : la carte affichée n'est jamais
 * modifiée en place.
 */
class OfflineMap(private val context: Context) {
    sealed interface Outcome {
        data object UpToDate : Outcome
        data class Installed(val manifest: MapManifest) : Outcome
        data class WaitingWifi(val manifest: MapManifest) : Outcome
        data class Failed(val reason: String) : Outcome
    }

    private val base = BuildConfig.DATA_URL.trimEnd('/') + "/carte-v$FORMAT"
    private val dir get() = File(context.filesDir, "carte")
    private val staging get() = File(context.filesDir, "carte-maj")

    /** Carte installée, ou null. */
    fun installed(): MapManifest? {
        val d = dir
        if (!File(d, "idf.pmtiles").exists() || !File(d, "style.json").exists()) return null
        return MapManifest.parse(File(d, "carte.json").takeIf { it.exists() }?.readText())
    }

    /** Style MapLibre de la carte installée, chemins locaux compris ; null sans carte. */
    fun style(): String? {
        installed() ?: return null
        return try {
            File(dir, "style.json").readText().replace("{CARTE}", "file://" + dir.absolutePath)
        } catch (e: IOException) {
            null
        }
    }

    /** Taille de la carte publiée (pour l'afficher avant de télécharger), ou null hors ligne. */
    fun remote(): MapManifest? = try {
        MapManifest.parse(fetch("$base/carte.json").toString(Charsets.UTF_8))?.takeIf { it.format == FORMAT }
    } catch (e: Exception) {
        null
    }

    fun metered(): Boolean =
        (context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager).isActiveNetworkMetered

    /** Télécharge et installe la carte si elle est absente ou plus ancienne que celle publiée. Bloquant. */
    fun update(allowMetered: Boolean, progress: (Int) -> Unit = {}): Outcome {
        if (BuildConfig.DATA_URL.isBlank()) return Outcome.Failed("adresse de téléchargement absente")
        val remote = try {
            MapManifest.parse(fetch("$base/carte.json").toString(Charsets.UTF_8)) ?: return Outcome.Failed("carte illisible")
        } catch (e: Exception) {
            return Outcome.Failed(if (e is HttpStatus && e.code == 404) "aucune carte publiée" else "hors ligne")
        }
        if (remote.format != FORMAT) return Outcome.Failed("carte d'un autre format : mettez l'app à jour")
        val current = installed()
        if (current != null && current.version >= remote.version) return Outcome.UpToDate
        if (!allowMetered && metered()) return Outcome.WaitingWifi(remote)
        return try {
            download(remote, progress)
            Outcome.Installed(remote)
        } catch (e: Exception) {
            staging.deleteRecursively()
            Outcome.Failed(if (e.message?.startsWith("empreinte") == true) "fichier abîmé" else "téléchargement interrompu")
        }
    }

    /** Supprime la carte du téléphone. */
    fun remove() {
        staging.deleteRecursively()
        dir.deleteRecursively()
    }

    private fun download(m: MapManifest, progress: (Int) -> Unit) {
        val st = staging
        st.deleteRecursively()
        st.mkdirs()
        val zip = File(st, "carte.zip")
        val digest = MessageDigest.getInstance("SHA-256")
        val conn = open("$base/${m.name}")
        try {
            conn.inputStream.use { input ->
                zip.outputStream().use { out ->
                    val buf = ByteArray(256 * 1024)
                    var done = 0L
                    var last = -1
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        digest.update(buf, 0, n)
                        out.write(buf, 0, n)
                        done += n
                        val pct = (done * 100 / m.size.coerceAtLeast(1)).toInt().coerceIn(0, 100)
                        if (pct != last) {
                            last = pct
                            progress(pct)
                        }
                    }
                }
            }
        } finally {
            conn.disconnect()
        }
        if (digest.digest().joinToString("") { "%02x".format(it) } != m.sha256) throw IOException("empreinte de ${m.name}")
        val pack = File(st, "pack")
        unzip(zip, pack)
        zip.delete()
        if (!File(pack, "idf.pmtiles").exists() || !File(pack, "style.json").exists()) throw IOException("carte incomplète")
        File(pack, "carte.json").writeText(m.raw)
        // Mise en place : l'ancienne carte est écartée, puis supprimée.
        val old = File(context.filesDir, "carte-ancienne")
        old.deleteRecursively()
        if (dir.exists() && !dir.renameTo(old)) throw IOException("remplacement de la carte")
        if (!pack.renameTo(dir)) throw IOException("installation de la carte")
        old.deleteRecursively()
        st.deleteRecursively()
    }

    private fun unzip(zip: File, to: File) {
        val root = to.canonicalFile
        ZipInputStream(zip.inputStream().buffered()).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                val f = File(root, e.name).canonicalFile
                // Pas de chemin qui sorte du dossier de la carte.
                if (!f.path.startsWith(root.path + File.separator)) throw IOException("chemin refusé : ${e.name}")
                if (e.isDirectory) {
                    f.mkdirs()
                } else {
                    f.parentFile?.mkdirs()
                    f.outputStream().use { z.copyTo(it, 256 * 1024) }
                }
            }
        }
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

    companion object {
        /** Format de carte lu par cette version de l'app (format de carte.json). */
        const val FORMAT = 1
    }
}
