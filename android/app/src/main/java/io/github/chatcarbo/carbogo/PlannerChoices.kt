package io.github.chatcarbo.carbogo

import io.github.chatcarbo.carbogo.PlannerViewModel.Companion.HERE_LABEL
import io.github.chatcarbo.carbogo.core.CarboException
import io.github.chatcarbo.carbogo.core.LineInfo
import io.github.chatcarbo.carbogo.ui.hexColor
import io.github.chatcarbo.carbogo.ui.isTer
import io.github.chatcarbo.carbogo.ui.terRoute
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Choix du voyageur : favoris, lignes et gares à éviter, stations choisies sur la carte. */
internal class ChoicesPart(ctx: PlannerContext) : PlannerPart(ctx) {
    private var avoidJob: Job? = null

    fun isFavorite(station: UInt) = state.value.places.any { it.station == station }

    fun addPlace(label: String, station: UInt) {
        val places = state.value.places.filter { it.station != station && placeLabel(it.label) != placeLabel(label) } + FavPlace(label, station)
        prefs.places = places
        state.update { it.copy(places = places) }
        regions.onFavourites()
    }

    fun removePlace(p: FavPlace) {
        val places = state.value.places - p
        prefs.places = places
        state.update { it.copy(places = places) }
    }

    fun currentTrip(): FavTrip? {
        val s = state.value
        val to = (s.to as? Endpoint.At)?.station?.idx ?: return null
        // Un favori ne garde que des gares : une adresse de départ y deviendrait « Ma position ».
        if (s.from is Endpoint.Place) return null
        return FavTrip((s.from as? Endpoint.At)?.station?.idx, to)
    }

    fun toggleCurrentTrip() {
        val t = currentTrip() ?: return
        val trips = state.value.trips.let { if (t in it) it - t else it + t }
        prefs.trips = trips
        state.update { it.copy(trips = trips) }
        regions.onFavourites()
    }

    fun removeTrip(t: FavTrip) {
        val trips = state.value.trips - t
        prefs.trips = trips
        state.update { it.copy(trips = trips) }
    }

    fun toggleMode(mode: UInt) {
        val v = state.value.avoidModes.let { if (mode in it) it - mode else it + mode }
        prefs.avoidModes = v
        state.update { it.copy(avoidModes = v) }
        replanIfNeeded()
    }

    fun toggleSteps() {
        val v = !state.value.avoidSteps
        prefs.avoidSteps = v
        state.update { it.copy(avoidSteps = v) }
        replanIfNeeded()
    }

    fun toggleLine(line: UInt) {
        val v = state.value.avoidLines.let { if (line in it) it - line else it + line }
        prefs.avoidLines = v
        state.update { it.copy(avoidLines = v) }
        replanIfNeeded()
    }

    fun toggleStation(station: UInt) {
        val v = state.value.avoidStations.let { if (station in it) it - station else it + station }
        prefs.avoidStations = v
        state.update { it.copy(avoidStations = v) }
        replanIfNeeded()
    }

    /** Éviter une ligne depuis le détail d'un trajet, puis recalculer. */
    fun avoidLineAndReplan(line: UInt) {
        state.update { it.copy(tempAvoidLines = it.tempAvoidLines + line) }
        search.plan()
    }

    /** Éviter une gare pour cette recherche, puis recalculer. */
    fun avoidStationAndReplan(station: UInt) {
        state.update { it.copy(tempAvoidStations = it.tempAvoidStations + station) }
        search.plan()
    }

    /** Retirer un évitement rappelé au-dessus des résultats (permanent ou ponctuel). */
    fun dropLineAvoid(line: UInt) {
        if (line in state.value.avoidLines) toggleLine(line)
        state.update { it.copy(tempAvoidLines = it.tempAvoidLines - line) }
        search.plan()
    }

    fun dropStationAvoid(station: UInt) {
        if (station in state.value.avoidStations) toggleStation(station)
        state.update { it.copy(tempAvoidStations = it.tempAvoidStations - station) }
        search.plan()
    }

    /** Rendre permanent un évitement ponctuel. */
    fun keepAvoids() {
        val s = state.value
        prefs.avoidLines = s.avoidLines + s.tempAvoidLines
        prefs.avoidStations = s.avoidStations + s.tempAvoidStations
        state.update {
            it.copy(
                avoidLines = it.avoidLines + it.tempAvoidLines,
                avoidStations = it.avoidStations + it.tempAvoidStations,
                tempAvoidLines = emptySet(),
                tempAvoidStations = emptySet(),
            )
        }
    }

    /** Les trajets déjà trouvés sont recalculés en quittant les réglages ([SearchPart.paceChanged]). */
    fun setWalkPace(pace: WalkPace) {
        prefs.walkPace = pace
        state.update { it.copy(walkPace = pace) }
    }

    private fun replanIfNeeded() {
        if (state.value.plans.isNotEmpty() && state.value.screen != Screen.SETTINGS) search.plan()
    }

    fun closeSettings() {
        val hadPlans = state.value.plans.isNotEmpty()
        state.update { it.copy(avoidQuery = "", avoidCandidates = emptyList()) }
        val s = state.value
        if (hadPlans) search.plan() else open(if (s.from != null || s.to != null) Screen.SEARCH else Screen.HOME)
    }

    /** « ter chartres » : les lignes TER se cherchent par leur parcours, leur code n'étant pas affiché. */
    private fun matchesTer(l: LineInfo, q: String): Boolean {
        val words = q.split(' ').filter { it.isNotBlank() }
        return words.size >= 2 && words[0].equals("ter", true) && isTer(l) && words.drop(1).all { terRoute(l).orEmpty().contains(it, true) }
    }

    fun searchAvoid(text: String) {
        state.update { it.copy(avoidQuery = text) }
        val c = core ?: return
        avoidJob?.cancel()
        avoidJob = scope.launch {
            val q = text.trim()
            val candidates = withContext<List<AvoidCandidate>>(Dispatchers.Default) {
                if (q.isEmpty()) return@withContext emptyList()
                val lines = state.value.lines.values
                    .filter { it.shortName.equals(q, true) || (q.length >= 2 && it.shortName.startsWith(q, true)) || matchesTer(it, q) }
                    .sortedWith(compareBy({ it.mode == 4u }, { !it.shortName.equals(q, true) }, { it.mode }, { it.shortName }))
                    .take(6)
                    .map { AvoidCandidate.Line(it) }
                val stations = search.findStations(c, q, 6u)
                lines + stations.map { AvoidCandidate.Station(it) }
            }
            state.update { it.copy(avoidCandidates = candidates) }
        }
    }

    /** Ouvre la carte autour du départ ou de l'arrivée pour y choisir les stations. */
    fun startPick(field: Field) {
        val s = state.value
        val e = (if (field == Field.FROM) s.from else s.to) ?: run {
            search.startSearch(field)
            return
        }
        val center = search.endpointPoint(e) ?: run {
            state.update { it.copy(error = tr("Position inconnue : active la localisation ou tape une adresse.", "Location unknown: turn on location or type an address.")) }
            return
        }
        search.whenOpen {
            state.update { it.copy(screen = Screen.PICK, pickField = field, pickCenter = center, editing = null) }
            loadPickNearby(center)
        }
    }

    /** Appui long sur la carte : ce point devient l'arrivée, puis choix des stations. */
    fun pickPoint(p: GeoPoint) {
        val a = Address(tr("Point sur la carte", "Point on the map"), "%.5f, %.5f".format(p.lat, p.lon), p.lat, p.lon)
        state.update {
            val from = it.from ?: if (it.location != null) Endpoint.Here else null
            it.copy(
                to = Endpoint.Place(a),
                toText = a.label,
                toStations = emptySet(),
                from = from,
                fromText = if (from == Endpoint.Here) HERE_LABEL else it.fromText,
            )
        }
        startPick(Field.TO)
    }

    private fun loadPickNearby(center: GeoPoint) {
        val c = core ?: return
        val pace = state.value.walkPace
        scope.launch {
            val (near, shapes) = withContext(Dispatchers.Default) {
                val near = c.nearby(center.lat, center.lon, 800.0, 30u).map {
                    PickStation(it.station, it.distanceM, pace.minutes(it.distanceM).coerceAtLeast(1))
                }
                // Tracés des lignes qui desservent les stations proches (au plus 15 lignes).
                val lines = state.value.lines
                val wanted = near.flatMap { it.station.lines }.distinct().take(15)
                val shapes = wanted.flatMap { l ->
                    val color = lines[l]?.let { hexColor(it.color) } ?: "#777777"
                    try {
                        c.lineShapes(l).map { MapLine(decodePolyline(it), color) }
                    } catch (e: CarboException) {
                        emptyList()
                    }
                }
                near to shapes
            }
            state.update { it.copy(pickNearby = near, pickShapes = shapes) }
        }
    }

    fun togglePickStation(idx: UInt) {
        state.update {
            when (it.pickField) {
                Field.FROM -> it.copy(fromStations = it.fromStations.let { v -> if (idx in v) v - idx else v + idx })
                Field.TO -> it.copy(toStations = it.toStations.let { v -> if (idx in v) v - idx else v + idx })
                null -> it
            }
        }
    }

    /** Revenir à « toutes les stations proches » pour ce côté du trajet. */
    fun clearPick() {
        state.update {
            when (it.pickField) {
                Field.FROM -> it.copy(fromStations = emptySet())
                Field.TO -> it.copy(toStations = emptySet())
                null -> it
            }
        }
    }

    fun confirmPick() {
        val s = state.value
        state.update { it.copy(pickField = null, pickNearby = emptyList(), pickShapes = emptyList()) }
        if (s.from != null && s.to != null) search.plan() else open(Screen.SEARCH)
    }
}
