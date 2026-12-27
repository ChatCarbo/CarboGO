package io.github.chatcarbo.carbogo

import io.github.chatcarbo.carbogo.core.LegInfo
import io.github.chatcarbo.carbogo.core.LegType
import io.github.chatcarbo.carbogo.core.PlanInfo
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import kotlin.math.roundToInt

/** Secteur de prévision : coordonnées arrondies au dixième de degré (environ 10 km), en dixièmes. */
data class RainCell(val lat: Int, val lon: Int)

/**
 * Pluie probable sur les parties dehors d'un trajet : première minute sous la pluie (depuis minuit
 * du jour du trajet) et durée. [atStart], [atEnd] : seulement en allant à la première station, ou
 * en venant de la dernière.
 */
data class RainSpell(val minute: Int, val minutes: Int, val atStart: Boolean, val atEnd: Boolean)

/** Étape dehors : à pied ou à vélo. Un changement se fait en général dans la gare. */
private val LegInfo.outdoor get() = (kind == LegType.WALK || kind == LegType.BIKE) && path.isNotEmpty()

/** Secteur du milieu de l'étape ; null si elle n'est pas dehors. */
internal fun rainCell(leg: LegInfo): RainCell? =
    if (leg.outdoor) leg.path[leg.path.size / 2].let { RainCell((it.lat * 10).roundToInt(), (it.lon * 10).roundToInt()) } else null

/** Les secteurs à demander pour ces trajets. */
internal fun rainCells(plans: List<PlanInfo>): Set<RainCell> =
    plans.flatMap { it.legs }.mapNotNull(::rainCell).distinct().take(Rain.MAX_CELLS).toSet()

/** Minutes sous la pluie pendant l'étape, comptées depuis minuit de [day]. [rain] : voir [Rain.parse]. */
internal fun rainyMinutes(leg: LegInfo, day: LocalDate, zone: ZoneId, rain: Map<RainCell, Set<Long>>): List<Int> {
    val wet = rainCell(leg)?.let(rain::get)?.takeIf { it.isNotEmpty() } ?: return emptyList()
    // Comme les horaires : minutes à la montre depuis minuit, même la nuit du changement d'heure.
    val midnight = day.atStartOfDay()
    return (leg.depart.toInt() until leg.arrive.toInt()).filter { m ->
        midnight.plusMinutes(m.toLong()).atZone(zone).toEpochSecond() / Rain.QUARTER_S in wet
    }
}

internal fun rainOn(plan: PlanInfo, day: LocalDate, zone: ZoneId, rain: Map<RainCell, Set<Long>>): RainSpell? {
    if (rain.isEmpty()) return null
    val wet = plan.legs.indices.associateWith { rainyMinutes(plan.legs[it], day, zone, rain) }.filterValues { it.isNotEmpty() }
    val minutes = wet.values.sumOf { it.size }
    if (minutes < Rain.MIN_MINUTES) return null
    val rides = plan.legs.any { it.kind == LegType.RIDE }
    val only = wet.keys.singleOrNull()
    return RainSpell(
        wet.values.minOf { it.first() }, minutes,
        atStart = rides && only == 0,
        atEnd = rides && only == plan.legs.lastIndex,
    )
}

/**
 * Prévisions de pluie d'Open-Meteo : sans clé ni compte, pour une app sans publicité.
 * Seuls des secteurs d'environ 10 km sont envoyés, ni l'heure, ni le trajet, ni la position précise.
 */
class Rain(
    private val open: (String) -> HttpURLConnection = { URL(it).openConnection() as HttpURLConnection },
    private val now: () -> Long = System::currentTimeMillis,
) {
    private class Known(val at: Long, val wet: Set<Long>)

    private val known = HashMap<RainCell, Known>()

    /** Quarts d'heure pluvieux par secteur. Appel bloquant ; un secteur sans réponse manque. */
    @Synchronized
    fun at(cells: Set<RainCell>): Map<RainCell, Set<Long>> {
        known.values.removeAll { now() - it.at > KEEP_MS }
        val missing = (cells - known.keys).toList()
        if (missing.isNotEmpty()) {
            fetch(missing)?.let { found -> missing.zip(found).forEach { (c, wet) -> known[c] = Known(now(), wet) } }
        }
        return cells.mapNotNull { c -> known[c]?.let { c to it.wet } }.toMap()
    }

    private fun fetch(cells: List<RainCell>): List<Set<Long>>? = try {
        val conn = open(url(cells))
        conn.connectTimeout = 4000
        conn.readTimeout = 4000
        conn.setRequestProperty("User-Agent", "CarboGO")
        try {
            if (conn.responseCode == 200) parse(conn.inputStream.bufferedReader().use { it.readText() }).takeIf { it.size == cells.size } else null
        } finally {
            conn.disconnect()
        }
    } catch (_: IOException) {
        null
    } catch (_: JSONException) {
        null
    }

    companion object {
        internal const val QUARTER_S = 900L
        internal const val MAX_CELLS = 8
        /** Moins de deux minutes sous la pluie : rien à dire. */
        internal const val MIN_MINUTES = 2
        /** Au-delà d'aujourd'hui et demain, une averse au quart d'heure près n'est pas prévisible. */
        internal const val MAX_DAY_OFFSET = 1
        private const val KEEP_MS = 30 * 60_000L
        /** Pluie (mm) en un quart d'heure, et probabilité (%) sur l'heure, à partir desquelles elle est « probable ». */
        private const val MIN_MM = 0.1
        private const val MIN_PROBABILITY = 50

        internal fun url(cells: List<RainCell>): String {
            fun join(v: (RainCell) -> Int) = cells.joinToString(",") { String.format(Locale.ROOT, "%.1f", v(it) / 10.0) }
            // Quatre jours en temps universel : aujourd'hui et demain partout, outre-mer compris.
            return "https://api.open-meteo.com/v1/forecast?latitude=${join { it.lat }}&longitude=${join { it.lon }}" +
                "&minutely_15=precipitation&hourly=precipitation_probability&forecast_days=4&timeformat=unixtime&timezone=GMT"
        }

        /**
         * Quarts d'heure pluvieux de chaque lieu, numérotés depuis 1970. Open-Meteo date une valeur
         * de la fin de sa période : 9 h 00 couvre de 8 h 45 à 9 h 00.
         */
        internal fun parse(text: String): List<Set<Long>> {
            val places = if (text.trimStart().startsWith("[")) JSONArray(text).let { a -> List(a.length(), a::getJSONObject) } else listOf(JSONObject(text))
            return places.map { place ->
                val hourly = place.getJSONObject("hourly")
                val likely = series(hourly, "precipitation_probability").filterValues { it >= MIN_PROBABILITY }.keys
                series(place.getJSONObject("minutely_15"), "precipitation")
                    .filter { (end, mm) -> mm >= MIN_MM && (end + 3599) / 3600 * 3600 in likely }
                    .mapTo(HashSet()) { (end, _) -> end / QUARTER_S - 1 }
            }
        }

        /** Valeurs par heure (secondes depuis 1970), sans celles qui manquent. */
        private fun series(o: JSONObject, name: String): Map<Long, Double> {
            val times = o.getJSONArray("time")
            val values = o.getJSONArray(name)
            return (0 until minOf(times.length(), values.length())).filterNot(values::isNull).associate { times.getLong(it) to values.getDouble(it) }
        }
    }
}
