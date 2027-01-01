package io.github.chatcarbo.carbogo

import io.github.chatcarbo.carbogo.core.CarboGo
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate

/**
 * Sauvegarde des données du téléphone dans un fichier JSON choisi par
 * l'utilisateur (sélecteur de fichiers d'Android, sans permission) : favoris,
 * éléments à éviter, réglages, compteur de CO₂, succès et gares visitées.
 *
 * Les gares sont écrites par leurs zones d'arrêt IDFM et les lignes par leur
 * identifiant GTFS, pour rester valables d'un paquet horaires à l'autre et
 * d'un téléphone à l'autre. La clé PRIM personnelle n'est jamais exportée.
 *
 * L'import fusionne : rien de ce qui est déjà sur le téléphone n'est effacé.
 */
object Backup {
    const val APP = "CarboGO"
    const val FORMAT = 1

    /** Taille maximale acceptée à l'import (un an de trajets tient dans quelques centaines de ko). */
    const val MAX_BYTES = 8 * 1024 * 1024

    /** Ce que l'import a ajouté, et ce qui n'a pas pu être retrouvé dans les horaires actuels. */
    data class Summary(
        val places: Int,
        val trips: Int,
        val avoid: Int,
        val co2Trips: Int,
        val visited: Int,
        val missing: Int,
    ) {
        fun text(): String {
            val parts = listOfNotNull(
                places.takeIf { it > 0 }?.let { tr("$it lieu${if (it > 1) "x" else ""} favori${if (it > 1) "s" else ""}", "$it favourite place${if (it > 1) "s" else ""}") },
                trips.takeIf { it > 0 }?.let { tr("$it trajet${if (it > 1) "s" else ""} favori${if (it > 1) "s" else ""}", "$it favourite trip${if (it > 1) "s" else ""}") },
                avoid.takeIf { it > 0 }?.let { tr("$it élément${if (it > 1) "s" else ""} à éviter", "$it item${if (it > 1) "s" else ""} to avoid") },
                co2Trips.takeIf { it > 0 }?.let { tr("$it trajet${if (it > 1) "s" else ""} suivi${if (it > 1) "s" else ""} pour le CO₂", "$it trip${if (it > 1) "s" else ""} followed for CO₂") },
                visited.takeIf { it > 0 }?.let { tr("$it gare${if (it > 1) "s" else ""} visitée${if (it > 1) "s" else ""}", "$it station${if (it > 1) "s" else ""} visited") },
            )
            val added = if (parts.isEmpty()) tr("Rien de nouveau à ajouter", "Nothing new to add") else tr("Ajouté : ", "Added: ") + parts.joinToString(", ")
            val lost = if (missing > 0) tr(" · $missing gare${if (missing > 1) "s" else ""} ou ligne${if (missing > 1) "s" else ""} introuvable${if (missing > 1) "s" else ""} dans les horaires actuels", " · $missing station${if (missing > 1) "s" else ""} or line${if (missing > 1) "s" else ""} not found in the current timetables") else ""
            return tr("$added. Réglages repris du fichier$lost.", "$added. Settings restored from the file$lost.")
        }
    }

    fun export(core: CarboGo, prefs: Prefs, ledger: Co2Ledger, visited: VisitedLog, now: Instant = Instant.now()): String {
        val lineIds = core.lines().associate { it.idx to it.id }
        fun station(idx: UInt): JSONObject? {
            val areas = core.stationAreas(idx)
            if (areas.isEmpty()) return null
            val o = JSONObject().put("areas", JSONArray(areas))
            core.station(idx)?.let { o.put("name", it.name) }
            return o
        }
        val places = JSONArray()
        prefs.places.forEach { p -> station(p.station)?.let { places.put(JSONObject().put("label", p.label).put("station", it)) } }
        val trips = JSONArray()
        prefs.trips.forEach { t ->
            val to = station(t.to) ?: return@forEach
            val o = JSONObject().put("to", to)
            if (t.from != null) o.put("from", station(t.from) ?: return@forEach)
            trips.put(o)
        }
        val avoid = JSONObject()
            .put("modes", JSONArray(prefs.avoidModes.map { it.toLong() }.sorted()))
            .put("lines", JSONArray(prefs.avoidLines.mapNotNull { lineIds[it] }.sorted()))
            .put("stations", JSONArray().also { a -> prefs.avoidStations.forEach { i -> station(i)?.let(a::put) } })
            .put("steps", prefs.avoidSteps)
        val settings = JSONObject()
            .put("cow_unit", prefs.cowUnit)
            .put("eco_slack", prefs.ecoSlack)
            .put("achievement_notif", prefs.achievementNotif)
            .put("data_mobile", prefs.dataMobile)
            .put("regional_live", prefs.regionalLive)
            .put("rain", prefs.rain)
            .put("walk_pace", prefs.walkPace.name)
            .put("bike_kind", prefs.bikeKind.name)
        prefs.sort?.let { settings.put("sort", it) }
        return JSONObject()
            .put("app", APP)
            .put("format", FORMAT)
            .put("exported", now.toString())
            .put("places", places)
            .put("trips", trips)
            .put("avoid", avoid)
            .put("settings", settings)
            .put("co2", ledger.exportJson())
            .put("visited", visited.exportJson())
            .toString(2)
    }

    /** Zones d'arrêt des gares citées par le fichier, pour ajouter leurs régions avant [import] ; vide s'il est illisible. */
    fun areas(text: String): List<String> = try {
        val root = JSONObject(text)
        val items = { o: JSONObject?, key: String -> o?.optJSONArray(key)?.let { a -> (0 until a.length()).mapNotNull(a::optJSONObject) }.orEmpty() }
        val stations = items(root, "places").map { it.optJSONObject("station") } +
            items(root, "trips").flatMap { listOf(it.optJSONObject("from"), it.optJSONObject("to")) } +
            items(root.optJSONObject("avoid"), "stations")
        stations.mapNotNull { it?.optJSONArray("areas") }.flatMap { a -> (0 until a.length()).map(a::getString) }
    } catch (e: org.json.JSONException) {
        emptyList()
    }

    /** Fusionne le fichier avec les données du téléphone. Lève [IllegalArgumentException] si le fichier n'est pas une sauvegarde lisible. */
    fun import(core: CarboGo, prefs: Prefs, ledger: Co2Ledger, visited: VisitedLog, text: String, today: LocalDate): Summary {
        val root = try {
            JSONObject(text)
        } catch (e: Exception) {
            throw IllegalArgumentException(tr("ce fichier n'est pas une sauvegarde CarboGO", "this file is not a CarboGO backup"))
        }
        if (root.optString("app") != APP) throw IllegalArgumentException(tr("ce fichier n'est pas une sauvegarde CarboGO", "this file is not a CarboGO backup"))
        if (root.optInt("format", 0) !in 1..FORMAT) {
            throw IllegalArgumentException(tr("sauvegarde d'une version plus récente de l'app : mets CarboGO à jour", "backup made by a newer version of the app: please update CarboGO"))
        }
        var missing = 0
        fun station(o: JSONObject?): UInt? {
            val a = o?.optJSONArray("areas") ?: return null
            val areas = (0 until a.length()).map { a.getString(it) }
            val found = core.stationsForAreas(areas).firstOrNull()
            if (found == null) missing++
            return found
        }

        // Lieux favoris : un libellé déjà présent sur le téléphone est gardé tel quel.
        val places = prefs.places.toMutableList()
        var addedPlaces = 0
        root.optJSONArray("places")?.let { a ->
            for (i in 0 until a.length()) {
                val o = a.optJSONObject(i) ?: continue
                val label = o.optString("label").trim().take(40)
                if (label.isEmpty()) continue
                val st = station(o.optJSONObject("station")) ?: continue
                if (places.any { it.label == label || it.station == st }) continue
                places += FavPlace(label, st)
                addedPlaces++
            }
        }

        val trips = prefs.trips.toMutableList()
        var addedTrips = 0
        root.optJSONArray("trips")?.let { a ->
            for (i in 0 until a.length()) {
                val o = a.optJSONObject(i) ?: continue
                val to = station(o.optJSONObject("to")) ?: continue
                val from = if (o.has("from")) station(o.optJSONObject("from")) ?: continue else null
                val t = FavTrip(from, to)
                if (t in trips) continue
                trips += t
                addedTrips++
            }
        }

        var addedAvoid = 0
        val avoid = root.optJSONObject("avoid")
        val modes = prefs.avoidModes.toMutableSet()
        avoid?.optJSONArray("modes")?.let { a ->
            for (i in 0 until a.length()) {
                val m = a.optInt(i, -1)
                if (m in 0..6 && modes.add(m.toUInt())) addedAvoid++
            }
        }
        val byId = core.lines().associate { it.id to it.idx }
        val lines = prefs.avoidLines.toMutableSet()
        avoid?.optJSONArray("lines")?.let { a ->
            for (i in 0 until a.length()) {
                val idx = byId[a.optString(i)]
                if (idx == null) missing++ else if (lines.add(idx)) addedAvoid++
            }
        }
        if (avoid?.optBoolean("steps") == true && !prefs.avoidSteps) {
            prefs.avoidSteps = true
            addedAvoid++
        }
        val stations = prefs.avoidStations.toMutableSet()
        avoid?.optJSONArray("stations")?.let { a ->
            for (i in 0 until a.length()) {
                val st = station(a.optJSONObject(i)) ?: continue
                if (stations.add(st)) addedAvoid++
            }
        }

        // Réglages : ceux du fichier, pour retrouver son téléphone tel qu'il était.
        root.optJSONObject("settings")?.let { s ->
            if (s.has("cow_unit")) prefs.cowUnit = s.optBoolean("cow_unit")
            s.optInt("eco_slack", 0).takeIf { it in listOf(20, 25, 30) }?.let { prefs.ecoSlack = it }
            if (s.has("achievement_notif")) prefs.achievementNotif = s.optBoolean("achievement_notif")
            if (s.has("data_mobile")) prefs.dataMobile = s.optBoolean("data_mobile")
            if (s.has("regional_live")) prefs.regionalLive = s.optBoolean("regional_live", true)
            if (s.has("rain")) prefs.rain = s.optBoolean("rain", true)
            WalkPace.of(s.optString("walk_pace"))?.let { prefs.walkPace = it }
            if (s.has("bike_kind")) prefs.bikeKind = BikeKind.of(s.optString("bike_kind"))
            s.optString("sort").takeIf { it.isNotEmpty() }?.let { prefs.sort = it }
        }

        prefs.places = places
        prefs.trips = trips
        prefs.avoidModes = modes
        prefs.avoidLines = lines
        prefs.avoidStations = stations
        val co2 = root.optJSONObject("co2")?.let { ledger.merge(it, today) } ?: 0
        val stationsAdded = root.optJSONArray("visited")?.let(visited::merge) ?: 0
        return Summary(addedPlaces, addedTrips, addedAvoid, co2, stationsAdded, missing)
    }

    /** « carbogo-2026-12-17.json » */
    fun fileName(today: LocalDate): String = "carbogo-$today.json"
}
