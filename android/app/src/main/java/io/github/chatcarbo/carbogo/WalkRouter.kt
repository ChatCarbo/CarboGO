package io.github.chatcarbo.carbogo

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/**
 * Manœuvre d'un chemin piéton, au point `at` où elle se fait : `type` et
 * `modifier` au format du service (turn / left, continue / straight, arrive…),
 * puis le nom de la rue empruntée ensuite, tel que donné (« R DE RIVOLI »).
 */
data class WalkStep(val at: GeoPoint, val type: String, val modifier: String, val name: String)

/** Chemin piéton dans les rues : points, longueur (m) et durée (s) annoncées par le service, étapes. */
data class StreetPath(
    val points: List<GeoPoint>,
    val distanceM: Double,
    val durationS: Double,
    val steps: List<WalkStep> = emptyList(),
)

/**
 * Chemins piétons réels avec le service d'itinéraire de la Géoplateforme
 * (IGN) : gratuit, sans clé ni compte, 5 requêtes par seconde par adresse IP.
 * Seuls les points de départ et d'arrivée de la marche sont envoyés.
 *
 * - Cache local des 200 derniers chemins (dossier cache, hors sauvegardes).
 * - Code 429 (trop de requêtes) : nouvel essai après 1 s puis 2 s.
 * - Toute autre erreur : null, l'appelant garde la ligne droite.
 */
class WalkRouter(cacheDir: File) {
    private val file = File(cacheDir, "chemins-pietons-2.json")
    private val cache = object : LinkedHashMap<String, StreetPath>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, StreetPath>?) = size > MAX_CACHED
    }
    /** Ressources essayées dans l'ordre ; une ressource refusée par le service n'est plus essayée. */
    private val resources = ArrayDeque(listOf("bdtopo-osrm", "bdtopo-valhalla", "bdtopo-pgr"))
    private var lastCall = 0L

    init {
        // Ancien cache sans les étapes : remplacé.
        File(cacheDir, "chemins-pietons.json").delete()
        runCatching { load() }
    }

    /**
     * Appel bloquant : à lancer hors du fil principal. `via` : point de passage
     * (recalcul en marchant : un point devant soi, pour ne pas imposer de demi-tour).
     */
    @Synchronized
    fun route(from: GeoPoint, to: GeoPoint, via: GeoPoint? = null): StreetPath? {
        val key = key(from, to) + (via?.let { String.format(Locale.ROOT, "|%.4f,%.4f", it.lat, it.lon) } ?: "")
        cache[key]?.let { return it }
        while (resources.isNotEmpty()) {
            when (val r = fetch(resources.first(), from, to, via)) {
                is Result.Ok -> {
                    cache[key] = r.path
                    runCatching { save() }
                    return r.path
                }
                Result.BadResource -> resources.removeFirst()
                Result.Failed -> return null
            }
        }
        return null
    }

    private sealed interface Result {
        data class Ok(val path: StreetPath) : Result
        data object BadResource : Result
        data object Failed : Result
    }

    private fun fetch(resource: String, from: GeoPoint, to: GeoPoint, via: GeoPoint? = null): Result {
        val url = String.format(
            Locale.ROOT,
            "%s?resource=%s&profile=pedestrian&optimization=fastest&start=%.6f,%.6f&end=%.6f,%.6f" +
                "&geometryFormat=geojson&getSteps=true&distanceUnit=meter&timeUnit=second&crs=EPSG:4326",
            ENDPOINT, resource, from.lon, from.lat, to.lon, to.lat,
        ) + (via?.let { String.format(Locale.ROOT, "&intermediates=%.6f,%.6f", it.lon, it.lat) } ?: "")
        for (attempt in 0..2) {
            // Au plus 4 requêtes par seconde, sous la limite de 5 du service.
            val wait = lastCall + 250 - System.currentTimeMillis()
            if (wait > 0) Thread.sleep(wait)
            lastCall = System.currentTimeMillis()
            val conn = try {
                open(url)
            } catch (e: Exception) {
                return Result.Failed
            }
            try {
                conn.connectTimeout = 5000
                conn.readTimeout = 6000
                conn.setRequestProperty("User-Agent", "CarboGO")
                val code = conn.responseCode
                when {
                    code == 429 -> {
                        val retry = conn.getHeaderField("Retry-After")?.toLongOrNull()?.coerceIn(1, 5)
                        Thread.sleep((retry ?: (1L shl attempt)) * 1000)
                    }
                    code == 200 -> {
                        val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                        return parse(json)?.let { Result.Ok(it) } ?: Result.Failed
                    }
                    else -> {
                        val body = runCatching { conn.errorStream?.bufferedReader()?.use { it.readText() } }.getOrNull().orEmpty()
                        return if (code in 400..499 && ("resource" in body || "profile" in body)) Result.BadResource else Result.Failed
                    }
                }
            } catch (e: Exception) {
                return Result.Failed
            } finally {
                conn.disconnect()
            }
        }
        return Result.Failed
    }

    /** Réponse du service : geometry (GeoJSON LineString), distance (m), duration (s). */
    fun parse(json: JSONObject): StreetPath? {
        val geometry = json.opt("geometry")
        val geo = when (geometry) {
            is JSONObject -> geometry
            is String -> runCatching { JSONObject(geometry) }.getOrNull()
            else -> null
        } ?: return null
        val coords = geo.optJSONArray("coordinates") ?: return null
        val points = (0 until coords.length()).mapNotNull { i ->
            val c = coords.optJSONArray(i) ?: return@mapNotNull null
            GeoPoint(c.getDouble(1), c.getDouble(0))
        }
        if (points.size < 2) return null
        val steps = ArrayList<WalkStep>()
        val portions = json.optJSONArray("portions")
        val nPortions = portions?.length() ?: 0
        for (p in 0 until nPortions) {
            val arr = portions?.optJSONObject(p)?.optJSONArray("steps") ?: continue
            for (i in 0 until arr.length()) {
                val st = arr.optJSONObject(i) ?: continue
                // Point de passage : ni « arrivée » au bout d'une portion, ni « départ » de la suivante.
                val type = st.optJSONObject("instruction")?.optString("type").orEmpty()
                if ((type == "arrive" && p < nPortions - 1) || (type == "depart" && p > 0)) continue
                val g = st.optJSONObject("geometry")?.optJSONArray("coordinates")?.optJSONArray(0) ?: continue
                val ins = st.optJSONObject("instruction")
                val name = when (val n = st.optJSONObject("attributes")?.opt("name")) {
                    is String -> n
                    is JSONObject -> n.optString("nom_1_droite").ifEmpty { n.optString("nom_1_gauche") }
                    else -> ""
                }
                steps += WalkStep(
                    GeoPoint(g.getDouble(1), g.getDouble(0)),
                    ins?.optString("type").orEmpty(),
                    ins?.optString("modifier").orEmpty(),
                    name.trim(),
                )
            }
        }
        return StreetPath(points, json.optDouble("distance", Double.NaN), json.optDouble("duration", Double.NaN), steps)
    }

    private fun load() {
        if (!file.exists()) return
        val root = JSONObject(file.readText())
        root.keys().forEach { k ->
            val o = root.getJSONObject(k)
            val pts = o.getJSONArray("p")
            val points = (0 until pts.length() / 2).map { GeoPoint(pts.getDouble(2 * it), pts.getDouble(2 * it + 1)) }
            val st = o.optJSONArray("s") ?: JSONArray()
            val steps = (0 until st.length()).map { i ->
                val a = st.getJSONArray(i)
                WalkStep(GeoPoint(a.getDouble(0), a.getDouble(1)), a.getString(2), a.getString(3), a.getString(4))
            }
            cache[k] = StreetPath(points, o.optDouble("d", Double.NaN), o.optDouble("t", Double.NaN), steps)
        }
    }

    private fun save() {
        val root = JSONObject()
        cache.forEach { (k, v) ->
            val pts = JSONArray()
            v.points.forEach { pts.put(it.lat); pts.put(it.lon) }
            val o = JSONObject().put("p", pts)
            if (v.steps.isNotEmpty()) {
                o.put("s", JSONArray(v.steps.map { JSONArray().put(it.at.lat).put(it.at.lon).put(it.type).put(it.modifier).put(it.name) }))
            }
            // JSONObject refuse NaN : distance et durée seulement si le service les a données.
            if (v.distanceM.isFinite()) o.put("d", v.distanceM)
            if (v.durationS.isFinite()) o.put("t", v.durationS)
            root.put(k, o)
        }
        file.writeText(root.toString())
    }

    companion object {
        /** Remplacé dans les tests, qui n'ont pas de réseau. */
        internal var open: (String) -> HttpURLConnection = { URL(it).openConnection() as HttpURLConnection }

        private const val ENDPOINT = "https://data.geopf.fr/navigation/itineraire"
        const val MAX_CACHED = 200

        /** Clé arrondie à environ 10 m. */
        fun key(from: GeoPoint, to: GeoPoint): String =
            String.format(Locale.ROOT, "%.4f,%.4f>%.4f,%.4f", from.lat, from.lon, to.lat, to.lon)
    }
}
