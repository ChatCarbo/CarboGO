package io.github.chatcarbo.carbogo

import android.content.Context
import android.net.ConnectivityManager
import org.json.JSONArray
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

/** Zones proposées en carte hors ligne : [id] = identifiant dans construire-carte.sh. */
enum class OfflineZone(val id: String, val label: String, val covers: String, val embedded: Boolean = false) {
    IDF("idf", "Île-de-France", "Et les gares desservies au-delà : Épernon, Creil, Château-Thierry…"),
    CVL("cvl", "Centre-Val de Loire", "Toute la région"),
    HDF("hdf", "Hauts-de-France", "Oise, Aisne et Somme"),
    NOR("nor", "Normandie", "Toute la région"),
    BFC("bfc", "Bourgogne-Franche-Comté", "Yonne, Nièvre, Côte-d'Or et Saône-et-Loire"),
    GES("ges", "Grand Est", "Marne, Aube, Ardennes et Haute-Marne"),

    /** Essai : même territoire en tuiles MLT, embarqué dans l'APK (assets/cartes), rien à télécharger. */
    CHA("cha", "ESSAI : Champagne-Ardenne allégée", "Format compact MLT. À comparer avec « Grand Est », une carte à la fois", embedded = true),
}

/** État d'une zone dans les réglages. */
data class OfflineZoneState(
    val zone: OfflineZone,
    val on: Boolean = false,
    /** Taille de la carte publiée, en octets (connue après la première vérification). */
    val size: Long? = null,
    /** Version installée (AAAAMMJJ) ; null si la carte n'est pas sur le téléphone. */
    val version: String? = null,
    /** Téléchargement ou vérification en cours, ou en attente derrière une autre carte. */
    val busy: Boolean = false,
    /** Avancement du téléchargement (0 à 100) ; null hors téléchargement. */
    val progress: Int? = null,
    val note: String? = null,
)

/**
 * Carte hors ligne d'une zone, en option (Réglages → Cartes hors ligne).
 *
 * Construite chaque mois par la CI à partir d'OpenStreetMap (tuiles vectorielles
 * PMTiles au schéma OpenMapTiles, style Liberty d'OpenFreeMap, polices et
 * pictogrammes) et publiée sur la release « carte-v<format> » (Île-de-France) ou
 * « cartes-regions-v<format> ». Une fois téléchargée, la carte ne demande plus
 * aucun réseau : la position et le trajet affichés ne quittent pas le téléphone.
 *
 * Les fichiers sont téléchargés à part, vérifiés (SHA-256), décompressés, puis mis
 * en place par renommage : la carte affichée n'est jamais modifiée en place.
 */
class OfflineMap(
    private val context: Context,
    val zone: OfflineZone,
    private val dataUrl: String = BuildConfig.DATA_URL,
) {
    sealed interface Outcome {
        data object UpToDate : Outcome
        data class Installed(val manifest: MapManifest) : Outcome
        data class WaitingWifi(val manifest: MapManifest) : Outcome
        data class Failed(val reason: String) : Outcome
    }

    private val idf = zone == OfflineZone.IDF
    private val base = dataUrl.trimEnd('/') + (if (idf) "/carte-v$FORMAT" else "/cartes-regions-v$FORMAT")
    private val manifestUrl = if (idf) "$base/carte.json" else "$base/carte-${zone.id}.json"

    // L'Île-de-France garde son dossier de la V1 : la carte déjà téléchargée reste valable.
    private val dir = if (idf) File(context.filesDir, "carte") else File(context.filesDir, "cartes/${zone.id}")
    private val staging = File(dir.path + "-maj")
    private val previous = File(dir.path + "-ancienne")
    private val tiles = "${zone.id}.pmtiles"

    /** Carte installée, ou null. */
    fun installed(): MapManifest? {
        val d = dir
        if (!File(d, tiles).exists() || !File(d, "style.json").exists()) return null
        return MapManifest.parse(File(d, "carte.json").takeIf { it.exists() }?.readText())
    }

    private fun manifestText(): String =
        if (zone.embedded) context.assets.open("cartes/carte-${zone.id}.json").use { it.readBytes().toString(Charsets.UTF_8) }
        else fetch(manifestUrl).toString(Charsets.UTF_8)

    /** Taille de la carte publiée (pour l'afficher avant de télécharger), ou null hors ligne. */
    fun remote(): MapManifest? = try {
        MapManifest.parse(manifestText())?.takeIf { it.format == FORMAT }
    } catch (e: Exception) {
        null
    }

    fun metered(): Boolean =
        (context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager).isActiveNetworkMetered

    /**
     * Télécharge et installe la carte si elle est absente ou plus ancienne que celle publiée. Bloquant.
     * [wanted] : relu pendant le téléchargement, qui s'arrête dès que la carte n'est plus demandée.
     */
    fun update(allowMetered: Boolean, wanted: () -> Boolean = { true }, progress: (Int) -> Unit = {}): Outcome {
        if (dataUrl.isBlank()) return Outcome.Failed("adresse de téléchargement absente")
        val remote = try {
            MapManifest.parse(manifestText()) ?: return Outcome.Failed("carte illisible")
        } catch (e: Exception) {
            return Outcome.Failed(if (e is HttpStatus && e.code == 404) "aucune carte publiée" else "hors ligne")
        }
        if (remote.format != FORMAT) return Outcome.Failed("carte d'un autre format : mettez l'app à jour")
        val current = installed()
        if (current != null && current.version >= remote.version) return Outcome.UpToDate
        if (!allowMetered && !zone.embedded && metered()) return Outcome.WaitingWifi(remote)
        // Archive et carte décompressée coexistent un moment.
        if (context.filesDir.usableSpace < 2 * remote.size) return Outcome.Failed("pas assez de place (il faut ${2 * remote.size / 1_000_000} Mo libres)")
        return try {
            download(remote, wanted, progress)
            Outcome.Installed(remote)
        } catch (e: Exception) {
            staging.deleteRecursively()
            Outcome.Failed(if (e.message?.startsWith("empreinte") == true) "fichier abîmé" else "téléchargement interrompu")
        }
    }

    /** Supprime la carte du téléphone. */
    fun remove() {
        staging.deleteRecursively()
        previous.deleteRecursively()
        dir.deleteRecursively()
    }

    private fun download(m: MapManifest, wanted: () -> Boolean, progress: (Int) -> Unit) {
        val st = staging
        st.deleteRecursively()
        st.mkdirs()
        val zip = File(st, "carte.zip")
        val digest = MessageDigest.getInstance("SHA-256")
        val conn = if (zone.embedded) null else open("$base/${m.name}")
        try {
            (conn?.inputStream ?: context.assets.open("cartes/${m.name}")).use { input ->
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
                            if (!wanted()) throw IOException("carte plus demandée")
                            progress(pct)
                        }
                    }
                }
            }
        } finally {
            conn?.disconnect()
        }
        if (digest.digest().joinToString("") { "%02x".format(it) } != m.sha256) throw IOException("empreinte de ${m.name}")
        val pack = File(st, "pack")
        unzip(zip, pack)
        zip.delete()
        if (!File(pack, tiles).exists() || !File(pack, "style.json").exists()) throw IOException("carte incomplète")
        File(pack, "carte.json").writeText(m.raw)
        // Mise en place : l'ancienne carte est écartée, puis supprimée.
        val old = previous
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

        /**
         * Style MapLibre qui réunit les cartes installées de [zones], chemins locaux compris ; null sans carte.
         * Polices, pictogrammes et couches viennent de la carte la plus récente. Chaque couche
         * est répétée pour chaque zone juste à sa suite : les routes d'une zone restent ainsi
         * au-dessus des forêts de sa voisine, et sous les noms des deux.
         */
        fun style(context: Context, zones: Collection<OfflineZone>): String? {
            val maps = OfflineZone.entries.filter { it in zones }.map { OfflineMap(context, it) }
                .mapNotNull { m -> m.installed()?.let { m to it.version } }
            val main = maps.maxByOrNull { it.second }?.first ?: return null
            return try {
                val style = File(main.dir, "style.json").readText().replace("{CARTE}", "file://" + main.dir.absolutePath)
                merge(style, maps.map { it.first }.filter { it !== main }.associate { it.zone.id to "pmtiles://file://${File(it.dir, it.tiles).absolutePath}" })
            } catch (e: Exception) {
                null
            }
        }

        /** Ajoute au [style] d'une carte les tuiles d'autres zones ([others] : identifiant → adresse). */
        internal fun merge(style: String, others: Map<String, String>): String {
            if (others.isEmpty()) return style
            val root = JSONObject(style)
            val sources = root.getJSONObject("sources")
            val main = sources.keys().next()
            others.forEach { (id, url) ->
                sources.put("$main-$id", JSONObject(sources.getJSONObject(main).toString()).put("url", url))
            }
            val layers = root.getJSONArray("layers")
            val all = JSONArray()
            for (i in 0 until layers.length()) {
                val layer = layers.getJSONObject(i)
                all.put(layer)
                if (layer.optString("source") != main) continue
                others.keys.forEach { id ->
                    all.put(JSONObject(layer.toString()).put("id", "${layer.getString("id")}-$id").put("source", "$main-$id"))
                }
            }
            return root.put("layers", all).toString()
        }
    }
}
