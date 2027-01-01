package io.github.chatcarbo.carbogo

import android.content.Context
import io.github.chatcarbo.carbogo.core.LatLon
import io.github.chatcarbo.carbogo.core.LegInfo
import io.github.chatcarbo.carbogo.core.LegType
import io.github.chatcarbo.carbogo.core.PlanInfo
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Vélos en libre-service proposés dans l'app. Chaque ville publie ses stations au format
 * GBFS, sans clé ni compte ; le téléphone les lit directement, et seulement pour un trajet
 * dont les deux bouts sont dans [area].
 */
enum class BikeShare(val label: String, val operator: String, val licence: String, val base: String, val area: MapBox) {
    VELIB(
        "Vélib", "Vélib Métropole", "ODbL",
        "https://velib-metropole-opendata.smovengo.cloud/opendata/Velib_Metropole",
        MapBox(south = 48.68, west = 2.05, north = 49.03, east = 2.65),
    ),
    VELOV(
        "Vélo'v", "Métropole de Lyon et JCDecaux", "Licence Ouverte 2.0",
        "https://download.data.grandlyon.com/files/rdata/jcd_jcdecaux.jcdvelov",
        MapBox(south = 45.55, west = 4.65, north = 45.95, east = 5.10),
    ),
    ;

    private fun covers(p: GeoPoint) = p.lat in area.south..area.north && p.lon in area.west..area.east

    companion object {
        /** Le service qui peut servir de [a] à [b], s'il y en a un. */
        fun between(a: GeoPoint, b: GeoPoint): BikeShare? = entries.firstOrNull { it.covers(a) && it.covers(b) }
    }
}

/** Type de vélo voulu en libre-service (Réglages → Vélib et Vélo'v). */
enum class BikeKind(private val fr: String, private val en: String) {
    ANY("Peu importe", "Any"),
    MECHANICAL("Mécanique", "Mechanical"),
    ELECTRIC("Électrique", "Electric"),
    ;

    val label: String get() = tr(fr, en)

    companion object {
        fun of(name: String?): BikeKind = entries.firstOrNull { it.name == name } ?: ANY
    }
}

/** Station de vélos en libre-service (flux GBFS station_information). */
data class VelibStation(val id: String, val name: String, val lat: Double, val lon: Double, val capacity: Int) {
    val point: GeoPoint get() = GeoPoint(lat, lon)
}

/** Disponibilités d'une station (flux GBFS station_status). */
data class VelibStatus(
    val mechanical: Int,
    val ebike: Int,
    val docks: Int,
    val renting: Boolean,
    val returning: Boolean,
) {
    val bikes: Int get() = mechanical + ebike

    /** Vélos libres du type voulu. */
    fun count(kind: BikeKind): Int = when (kind) {
        BikeKind.ANY -> bikes
        BikeKind.MECHANICAL -> mechanical
        BikeKind.ELECTRIC -> ebike
    }
}

/**
 * Trajet à Vélib ou Vélo'v : marche jusqu'à la station de départ, vélo, station
 * d'arrivée, marche finale. `fromStatus` / `toStatus` null = disponibilités
 * inconnues (pas de réseau) : le trajet est alors calculé sur la liste des
 * stations seule.
 */
data class VelibTrip(
    val plan: PlanInfo,
    val from: VelibStation,
    val to: VelibStation,
    val fromStatus: VelibStatus?,
    val toStatus: VelibStatus?,
    /** Vélo électrique : demandé, ou aucun mécanique libre au départ. */
    val electric: Boolean,
    val service: BikeShare = BikeShare.VELIB,
    val kind: BikeKind = BikeKind.ANY,
)

/**
 * Flux GBFS public d'un service de vélos : sans clé ni compte, lu directement
 * par le téléphone (aucun appel au relais). Liste des stations gardée un jour
 * dans le cache, disponibilités relues au plus toutes les 60 s.
 */
class VelibClient(context: Context, private val service: BikeShare) {
    private val infoFile = File(context.cacheDir, "${service.name.lowercase()}-stations.json")
    private var stations: List<VelibStation>? = null
    private var status: Map<String, VelibStatus> = emptyMap()
    private var statusAt = 0L

    /** Appel bloquant. Liste vide sans réseau ni cache. */
    @Synchronized
    fun stations(): List<VelibStation> {
        stations?.let { if (System.currentTimeMillis() - infoFile.lastModified() < DAY_MS) return it }
        val fresh = infoFile.exists() && System.currentTimeMillis() - infoFile.lastModified() < DAY_MS
        val text = if (fresh) null else fetch("${service.base}/station_information.json")?.also { runCatching { infoFile.writeText(it) } }
        val body = text ?: runCatching { infoFile.readText() }.getOrNull() ?: return emptyList()
        val list = runCatching { parseStations(JSONObject(body)) }.getOrDefault(emptyList())
        if (list.isNotEmpty()) stations = list
        return list
    }

    /** Appel bloquant. Disponibilités par station ; vide sans réseau. */
    @Synchronized
    fun status(): Map<String, VelibStatus> {
        if (System.currentTimeMillis() - statusAt < STATUS_MS && status.isNotEmpty()) return status
        val body = fetch("${service.base}/station_status.json") ?: return status
        runCatching { parseStatus(JSONObject(body)) }.getOrNull()?.let {
            status = it
            statusAt = System.currentTimeMillis()
        }
        return status
    }

    private fun fetch(url: String): String? = try {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 5000
            c.readTimeout = 8000
            c.setRequestProperty("User-Agent", "CarboGO")
            if (c.responseCode == 200) c.inputStream.bufferedReader().use { it.readText() } else null
        } finally {
            c.disconnect()
        }
    } catch (e: Exception) {
        null
    }

    companion object {
        private const val DAY_MS = 24 * 3600 * 1000L
        private const val STATUS_MS = 60_000L

        fun parseStations(json: JSONObject): List<VelibStation> {
            val arr = json.optJSONObject("data")?.optJSONArray("stations") ?: return emptyList()
            return (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val id = id(o) ?: return@mapNotNull null
                VelibStation(id, o.optString("name"), o.optDouble("lat"), o.optDouble("lon"), o.optInt("capacity"))
                    // Station fermée : Lyon la laisse dans la liste, sans nom, à la position 0, 0.
                    .takeIf { !it.lat.isNaN() && !it.lon.isNaN() && (it.lat != 0.0 || it.lon != 0.0) }
            }
        }

        /** Nombre à Paris, texte dans les versions récentes du format. */
        private fun id(o: JSONObject): String? = o.optString("station_id").takeIf { it.isNotEmpty() }

        /** « 1 » à Paris (GBFS 1), « true » à Lyon (GBFS 2). */
        private fun yes(o: JSONObject, key: String): Boolean = when (val v = o.opt(key)) {
            null -> true
            is Boolean -> v
            else -> v.toString() == "1"
        }

        fun parseStatus(json: JSONObject): Map<String, VelibStatus> {
            val arr = json.optJSONObject("data")?.optJSONArray("stations") ?: return emptyMap()
            val out = HashMap<String, VelibStatus>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = id(o) ?: continue
                var mech = 0
                var ebike = 0
                val types = o.optJSONArray("num_bikes_available_types")
                for (k in 0 until (types?.length() ?: 0)) {
                    val t = types?.optJSONObject(k) ?: continue
                    mech += t.optInt("mechanical", 0)
                    ebike += t.optInt("ebike", 0)
                }
                // GBFS 2 : un compte par modèle de vélo, « mechanical » ou « electrical » à Lyon.
                val models = o.optJSONArray("vehicle_types_available")
                for (k in 0 until (models?.length() ?: 0)) {
                    val m = models?.optJSONObject(k) ?: continue
                    if (m.optString("vehicle_type_id").contains("elec", ignoreCase = true)) ebike += m.optInt("count", 0) else mech += m.optInt("count", 0)
                }
                if (types == null && models == null) mech = o.optInt("num_bikes_available", 0)
                out[id] = VelibStatus(
                    mech,
                    ebike,
                    o.optInt("num_docks_available", 0),
                    yes(o, "is_renting") && yes(o, "is_installed"),
                    yes(o, "is_returning") && yes(o, "is_installed"),
                )
            }
            return out
        }
    }
}

/**
 * CO₂ économisé (g) : voiture arrondie à 10 g moins trajet arrondi à 10 g, comme
 * le cœur Rust (CO2-04) : la marche, le vélo et le Vélib mécanique, dont les
 * émissions tiennent en quelques dixièmes de gramme, économisent autant.
 */
fun savedCo2G(car: Double, trip: Double): Int {
    if (!car.isFinite() || !trip.isFinite()) return 0
    fun r(g: Double) = kotlin.math.round(g.coerceAtLeast(0.0) / 10.0) * 10.0
    return (r(car) - r(trip)).coerceAtLeast(0.0).toInt()
}

/**
 * Calcul hors ligne d'un trajet à Vélib (ou à vélo personnel), à vol
 * d'oiseau × 1,3 comme le trajet À pied : marche à l'allure choisie ([WalkPace]), vélo à
 * 200 m/min (12 km/h, vitesse moyenne en ville, feux compris ; retour TRJ-01 du
 * 18/12 : à 15 km/h, 15 min là où Citymapper en compte 22). Vélo électrique en
 * libre-service : 14 km/h, soit les 15 % de plus relevés sur un million de trajets
 * Vélib (9,65 et 11,14 km/h à vol d'oiseau, https://alc.io/fr/posts/2025-11-22-data-velib/).
 */
object BikePlanner {
    const val BIKE_M_MIN = 200.0
    const val EBIKE_M_MIN = 14_000.0 / 60
    private const val DETOUR = 1.3
    /** Distance à pied maximale jusqu'à une station, et nombre de stations essayées de chaque côté. */
    private const val MAX_WALK_M = 800.0
    private const val CANDIDATES = 8
    /** Convention : une minute pour décrocher le vélo, une pour le raccrocher. */
    private const val DOCK_MIN = 1

    private fun bikeMin(d: Double, speed: Double = BIKE_M_MIN) = kotlin.math.ceil(d * DETOUR / speed).toInt().coerceAtLeast(1)

    private fun leg(kind: LegType, a: GeoPoint, b: GeoPoint, depart: Int, minutes: Int, co2PerKm: Double, fromSt: UInt?, toSt: UInt?): LegInfo {
        val d = distanceM(a, b) * DETOUR
        return LegInfo(
            kind = kind,
            line = null,
            fromStation = fromSt,
            toStation = toSt,
            direction = null,
            depart = depart.toUInt(),
            arrive = (depart + minutes).toUInt(),
            stops = 0u,
            path = listOf(LatLon(a.lat, a.lon), LatLon(b.lat, b.lon)),
            stations = emptyList(),
            times = emptyList(),
            distanceM = d.toUInt(),
            co2G = kotlin.math.round(d / 1000 * co2PerKm).toUInt(),
        )
    }

    /** Vélo personnel : une minute pour le détacher, une pour l'attacher. */
    const val OWN_BIKE_LOCK_MIN = 2

    /** Vélo personnel, porte à porte. */
    fun ownBike(a: GeoPoint, b: GeoPoint, at: Int, arriveBy: Boolean, co2PerKm: Double, carG: Double, saved: (Double, Double) -> Int, fromSt: UInt?, toSt: UInt?): PlanInfo {
        val m = bikeMin(distanceM(a, b)) + OWN_BIKE_LOCK_MIN
        val start = if (arriveBy) (at - m).coerceAtLeast(0) else at
        val l = leg(LegType.BIKE, a, b, start, m, co2PerKm, fromSt, toSt)
        return PlanInfo(l.depart, l.arrive, 0u, listOf(l), l.co2G, carG.toUInt(), saved(carG, distanceM(a, b) * DETOUR / 1000 * co2PerKm).toUInt())
    }

    /**
     * Meilleur trajet à Vélib : stations de départ qui louent et ont un vélo du type voulu
     * ([kind] ; sans préférence, l'électrique seulement s'il n'y a plus de mécanique),
     * stations d'arrivée qui acceptent les retours et ont une place. Une seule
     * place ou un seul vélo compte 3 minutes de plus (risque qu'il soit pris).
     * Null si aucune station n'est à moins de 800 m de chaque bout, ou si le
     * trajet est trop court pour valoir un vélo.
     */
    fun velib(
        a: GeoPoint,
        b: GeoPoint,
        at: Int,
        arriveBy: Boolean,
        stations: List<VelibStation>,
        status: Map<String, VelibStatus>,
        mechanicalCo2: Double,
        ebikeCo2: Double,
        carG: Double,
        saved: (Double, Double) -> Int,
        fromSt: UInt?,
        toSt: UInt?,
        service: BikeShare = BikeShare.VELIB,
        kind: BikeKind = BikeKind.ANY,
        pace: WalkPace = WalkPace.NORMALE,
    ): VelibTrip? {
        if (stations.isEmpty() || distanceM(a, b) < 500) return null
        val live = status.isNotEmpty()
        fun near(p: GeoPoint, ok: (VelibStatus) -> Boolean) = stations.asSequence()
            .map { it to distanceM(p, it.point) }
            .filter { (s, d) -> d <= MAX_WALK_M && (!live || status[s.id]?.let(ok) == true) }
            .sortedBy { it.second }
            .take(CANDIDATES)
            .toList()
        val starts = near(a) { it.renting && it.count(kind) > 0 }
        val ends = near(b) { it.returning && it.docks > 0 }
        fun electricAt(s: VelibStation) = when (kind) {
            BikeKind.ANY -> status[s.id]?.let { it.mechanical == 0 && it.ebike > 0 } == true
            else -> kind == BikeKind.ELECTRIC
        }
        fun rideMin(s: VelibStation, e: VelibStation) =
            bikeMin(distanceM(s.point, e.point), if (electricAt(s)) EBIKE_M_MIN else BIKE_M_MIN) + 2 * DOCK_MIN
        var best: Triple<VelibStation, VelibStation, Int>? = null
        for ((s, ds) in starts) for ((e, de) in ends) {
            if (s.id == e.id) continue
            val penalty = (if (live && (status[s.id]?.count(kind) ?: 0) < 2) 3 else 0) + (if (live && (status[e.id]?.docks ?: 0) < 2) 3 else 0)
            val total = pace.minutes(ds) + rideMin(s, e) + pace.minutes(de) + penalty
            if (best == null || total < best.third) best = Triple(s, e, total)
        }
        val (s, e, _) = best ?: return null
        val st = status[s.id]
        val electric = electricAt(s)
        val w1 = pace.minutes(distanceM(a, s.point))
        val ride = rideMin(s, e)
        val w2 = pace.minutes(distanceM(e.point, b))
        val total = w1 + ride + w2
        val start = if (arriveBy) (at - total).coerceAtLeast(0) else at
        val legs = buildList {
            if (w1 > 0) add(leg(LegType.WALK, a, s.point, start, w1, 0.0, fromSt, null))
            add(leg(LegType.BIKE, s.point, e.point, start + w1, ride, if (electric) ebikeCo2 else mechanicalCo2, null, null))
            if (w2 > 0) add(leg(LegType.WALK, e.point, b, start + w1 + ride, w2, 0.0, null, toSt))
        }
        val rideG = distanceM(s.point, e.point) * DETOUR / 1000 * (if (electric) ebikeCo2 else mechanicalCo2)
        val co2 = kotlin.math.round(rideG).toUInt()
        val plan = PlanInfo(legs.first().depart, legs.last().arrive, 0u, legs, co2, carG.toUInt(), saved(carG, rideG).toUInt())
        return VelibTrip(plan, s, e, st, status[e.id], electric, service, kind)
    }
}
