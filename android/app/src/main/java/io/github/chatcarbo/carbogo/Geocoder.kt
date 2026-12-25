package io.github.chatcarbo.carbogo

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Adresse trouvée par le service de géocodage. */
data class Address(
    val label: String,
    val context: String,
    val lat: Double,
    val lon: Double,
    /** Zone d'arrêt, pour une gare d'une région en cours d'ajout : elle redevient une gare après. */
    val area: String? = null,
    val city: String = "",
)

/**
 * Recherche d'adresses avec le service de géocodage de la Géoplateforme
 * (IGN, Base Adresse Nationale) : gratuit, sans clé ni compte. Seul le texte
 * saisi est envoyé, avec un point de Paris pour favoriser l'Île-de-France quand elle sert.
 */
object Geocoder {
    private const val ENDPOINT = "https://data.geopf.fr/geocodage/search"

    /** Appel bloquant : à lancer hors du fil principal. Liste vide en cas d'erreur. */
    fun search(query: String, aroundParis: Boolean, limit: Int = 5): List<Address> = try {
        val q = URLEncoder.encode(query.trim(), "UTF-8")
        val conn = URL("$ENDPOINT?q=$q&limit=$limit${if (aroundParis) "&lat=48.8566&lon=2.3522" else ""}&index=address").openConnection() as HttpURLConnection
        conn.connectTimeout = 4000
        conn.readTimeout = 4000
        conn.setRequestProperty("User-Agent", "CarboGO")
        try {
            if (conn.responseCode != 200) {
                emptyList()
            } else {
                val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                val features = json.optJSONArray("features") ?: return emptyList()
                (0 until features.length()).mapNotNull { i ->
                    val f = features.getJSONObject(i)
                    val coords = f.optJSONObject("geometry")?.optJSONArray("coordinates") ?: return@mapNotNull null
                    val p = f.optJSONObject("properties") ?: return@mapNotNull null
                    Address(
                        label = p.optString("name").ifBlank { p.optString("label") },
                        context = listOf(p.optString("postcode"), p.optString("city")).filter { it.isNotBlank() }.joinToString(" "),
                        lat = coords.getDouble(1),
                        lon = coords.getDouble(0),
                        city = p.optString("city"),
                    )
                }
            }
        } finally {
            conn.disconnect()
        }
    } catch (e: Exception) {
        emptyList()
    }
}
