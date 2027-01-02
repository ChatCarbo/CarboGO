package io.github.chatcarbo.carbogo

import io.github.chatcarbo.carbogo.PlannerViewModel.Companion.BIKE_SELECTED
import io.github.chatcarbo.carbogo.PlannerViewModel.Companion.HERE_LABEL
import io.github.chatcarbo.carbogo.PlannerViewModel.Companion.MAX_DAYS_AHEAD
import io.github.chatcarbo.carbogo.PlannerViewModel.Companion.SOBER_SELECTED
import io.github.chatcarbo.carbogo.PlannerViewModel.Companion.VELIB_SELECTED
import io.github.chatcarbo.carbogo.PlannerViewModel.Companion.WALK_SELECTED
import io.github.chatcarbo.carbogo.core.CancelledTrip
import io.github.chatcarbo.carbogo.core.CarboException
import io.github.chatcarbo.carbogo.core.CarboGo
import io.github.chatcarbo.carbogo.core.InternalException
import io.github.chatcarbo.carbogo.core.Co2FactorsInfo
import io.github.chatcarbo.carbogo.core.LatLon
import io.github.chatcarbo.carbogo.core.LegInfo
import io.github.chatcarbo.carbogo.core.LegType
import io.github.chatcarbo.carbogo.core.PlaceArg
import io.github.chatcarbo.carbogo.core.PlanInfo
import io.github.chatcarbo.carbogo.core.PlanRequest
import io.github.chatcarbo.carbogo.core.StationInfo
import io.github.chatcarbo.carbogo.core.namesStop
import io.github.chatcarbo.carbogo.ui.lineLabel
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Mode des TGV INOUI et OUIGO dans les paquets. */
const val MODE_TGV: UInt = 9u

/** Début du service (4 h) et nombre de jours suivants essayés quand une recherche ne donne rien. */
private const val SERVICE_START = 240
internal const val NEXT_TRIP_DAYS = 3

/** Trajets sans réservation ajoutés quand tous les autres en demandent une. */
private const val FREE_MAX = 3

/** Écart entre la position utilisée et la position relue qui fait refaire la recherche. */
private const val MOVED_M = 100.0

/** Recherche d'un trajet : départ, arrivée, heure, calcul, et les modes sans transport (marche, vélo, Vélib). */
internal class SearchPart(ctx: PlannerContext) : PlannerPart(ctx) {
    private val bikeClients = BikeShare.entries.associateWith { VelibClient(app, it) }
    var co2Factors: Co2FactorsInfo? = null
    private var searchJob: Job? = null
    private var planJob: Job? = null

    fun startSearch(field: Field = Field.TO) {
        state.update {
            val from = it.from ?: if (it.location != null) Endpoint.Here else null
            it.copy(
                screen = Screen.SEARCH,
                error = null,
                from = from,
                fromText = if (from == Endpoint.Here) HERE_LABEL else it.fromText,
                editing = field,
                suggestions = emptyList(),
            )
        }
        position.renew()
    }

    /** Revenir à la recherche sans rien effacer (départ et destination gardés). */
    fun reopenSearch() {
        state.update { it.copy(screen = Screen.SEARCH, editing = null, suggestions = emptyList(), addresses = emptyList(), regionStops = emptyList()) }
        position.renew()
    }

    fun edit(field: Field, typed: String) {
        // Écrire dans « Ma position » la remplace, au lieu de chercher « Ma positionLille ».
        val here = state.value.let { if (field == Field.FROM) it.from else it.to } == Endpoint.Here
        val text = if (here) typedOver(HERE_LABEL, typed) else typed
        state.update {
            if (field == Field.FROM) it.copy(fromText = text, from = null, fromStations = emptySet(), editing = field)
            else it.copy(toText = text, to = null, toStations = emptySet(), editing = field)
        }
        afterOpen = null
        val c = core ?: return
        suggest(c, text)
    }

    /** Relance les suggestions après un changement de réseau : les numéros des gares ont pu changer. */
    fun refreshSuggestions() {
        val s = state.value
        val text = if (s.editing == Field.FROM) s.fromText else s.toText
        val chosen = if (s.editing == Field.FROM) s.from else s.to
        state.update { it.copy(suggestions = emptyList(), regionStops = emptyList()) }
        if (s.editing != null && chosen == null && text.isNotBlank()) core?.let { suggest(it, text) }
    }

    private fun suggest(c: CarboGo, text: String) {
        searchJob?.cancel()
        searchJob = scope.launch {
            val hits = withContext(Dispatchers.IO) {
                findStations(c, text, 8u)
            }
            // Un arrêt déjà proposé par le réseau installé (une gare, le plus souvent) n'est pas répété.
            val others = if (text.trim().length < 3) emptyList() else withContext(Dispatchers.Default) {
                regions.search(text).filter { r -> hits.none { distanceM(GeoPoint(it.lat, it.lon), GeoPoint(r.lat, r.lon)) < 150 } }
            }
            // « Nation » désigne la station de Paris avant les « Route Nationale » du réseau installé.
            val othersFirst = others.any { namesStop(text, it.name, it.city) } && hits.none { namesStop(text, it.name, it.city) }
            state.update { it.copy(suggestions = hits, regionStops = others, regionStopsFirst = othersFirst, addresses = if (text.trim().length < 4) emptyList() else it.addresses) }
            // Adresses : seulement après une courte pause de frappe, pour limiter les requêtes.
            if (text.trim().length >= 4) {
                kotlinx.coroutines.delay(400)
                val found = withContext(Dispatchers.IO) { Geocoder.search(text, regions.aroundParis) }
                state.update { it.copy(addresses = found) }
            }
        }
    }

    fun chooseAddress(a: Address) = set(state.value.editing ?: Field.TO, Endpoint.Place(a))

    /** Arrêt d'une région pas encore installée : un simple lieu, qui devient une gare une fois la région ajoutée. */
    fun chooseRegionStop(s: RegionStop) {
        set(state.value.editing ?: Field.TO, Endpoint.Place(Address(s.label, s.network.ifBlank { s.region }, s.lat, s.lon, s.area, s.city)))
        regions.onTrip(listOf(GeoPoint(s.lat, s.lon)))
    }

    fun focus(field: Field) = state.update { it.copy(editing = field, suggestions = emptyList(), regionStops = emptyList()) }

    fun chooseHere(field: Field) = set(field, Endpoint.Here)

    fun choose(s: StationInfo) = set(state.value.editing ?: Field.TO, Endpoint.At(s))

    private fun set(field: Field, e: Endpoint) {
        state.update { it.copy(tempAvoidLines = emptySet(), tempAvoidStations = emptySet()) }
        val label = when (e) {
            Endpoint.Here -> HERE_LABEL
            is Endpoint.At -> e.station.label
            is Endpoint.Place -> e.address.label
        }
        state.update {
            val next = if (field == Field.FROM) it.copy(from = e, fromText = label, fromStations = emptySet()) else it.copy(to = e, toText = label, toStations = emptySet())
            next.copy(
                editing = when {
                    field == Field.FROM && next.to == null -> Field.TO
                    field == Field.TO && next.from == null -> Field.FROM
                    else -> null
                },
                suggestions = emptyList(),
                addresses = emptyList(),
                regionStops = emptyList(),
            )
        }
        // Pas de calcul automatique : on peut encore corriger l'autre champ,
        // puis « Voir les itinéraires ».
    }

    /** « Tout effacer » : départ, arrivée, stations choisies, heure et évitements ponctuels. */
    fun clearAll() {
        state.update {
            it.copy(
                from = null, to = null, fromText = "", toText = "",
                fromStations = emptySet(), toStations = emptySet(),
                tempAvoidLines = emptySet(), tempAvoidStations = emptySet(),
                minutes = null, arriveBy = false, dayOffset = 0,
                plans = emptyList(), nextTrip = null, searchingNext = false, soberPlans = emptyList(), tiles = null, error = null,
                suggestions = emptyList(), addresses = emptyList(), regionStops = emptyList(),
                editing = Field.FROM,
            )
        }
    }

    /** Gares dont le nom correspond ; aucune si la base est illisible, ce qui est alors vérifié. */
    fun findStations(c: CarboGo, text: String, limit: UInt): List<StationInfo> = try {
        c.search(text, limit)
    } catch (e: Exception) {
        data.checkIntact()
        emptyList()
    }

    /** Geste fait avant l'ouverture des horaires : refait dès qu'ils sont là, sauf si l'on tape autre chose. */
    private var afterOpen: (() -> Unit)? = null

    fun whenOpen(action: () -> Unit) {
        if (core != null) action() else afterOpen = action
    }

    /** Horaires ouverts : reprend le geste ou la frappe qui les attendait. */
    fun onOpened() {
        val action = afterOpen
        afterOpen = null
        if (action != null) return action()
        refreshSuggestions()
    }

    /** Lieu favori touché à l'accueil. */
    fun goTo(p: FavPlace) = whenOpen { station(p.station)?.let(::goTo) }

    /** Aller vers une gare depuis la position actuelle (ou le départ déjà choisi). */
    fun goTo(s: StationInfo) {
        state.update {
            val from = it.from ?: if (it.location != null) Endpoint.Here else null
            it.copy(from = from, fromText = if (from == Endpoint.Here) HERE_LABEL else it.fromText, to = Endpoint.At(s), toText = s.label)
        }
        if (state.value.from == null) startSearch(Field.FROM) else plan()
    }

    fun openTrip(t: FavTrip) {
        val to = station(t.to) ?: return
        val from = t.from?.let { station(it) }
        state.update {
            it.copy(
                from = from?.let { s -> Endpoint.At(s) } ?: Endpoint.Here,
                fromText = from?.label ?: HERE_LABEL,
                to = Endpoint.At(to),
                toText = to.label,
            )
        }
        plan()
    }

    fun swap() {
        state.update {
            it.copy(from = it.to, to = it.from, fromText = it.toText, toText = it.fromText, fromStations = it.toStations, toStations = it.fromStations)
        }
        if (state.value.screen == Screen.RESULTS) plan()
    }

    /** Décale l'heure ; après 23:59 on passe au lendemain (et inversement), dans la limite des horaires. */
    fun shiftTime(deltaMinutes: Int) {
        state.update {
            val base = (it.minutes ?: nowMinutes()) + it.dayOffset * 1440 + deltaMinutes
            val total = base.coerceIn(0, MAX_DAYS_AHEAD * 1440 + 1439)
            it.copy(minutes = total % 1440, dayOffset = total / 1440)
        }
        plan()
    }

    /** Texte à partager pour le trajet affiché. */
    fun shareText(): String? {
        val s = state.value
        val p = s.selectedPlan ?: return null
        fun t(m: UInt) = io.github.chatcarbo.carbogo.ui.formatTime(m)
        val date = LocalDate.now(LOCAL_ZONE).plusDays(s.dayOffset.toLong())
        val head = "${endpointLabel(s.from, p.legs.firstOrNull()?.fromStation)} → ${endpointLabel(s.to, p.legs.lastOrNull()?.toStation)}"
        val day = if (s.dayOffset == 0) tr("aujourd'hui", "today") else tr("le ", "") + shortDate(date)
        val lines = mutableListOf(tr("$head, $day : départ ${t(p.depart)}, arrivée ${t(p.arrive)} (${(p.arrive - p.depart).toInt()} min)", "$head, $day: leave ${t(p.depart)}, arrive ${t(p.arrive)} (${(p.arrive - p.depart).toInt()} min)"))
        p.legs.forEach { leg ->
            when (leg.kind) {
                LegType.RIDE -> {
                    val l = leg.line?.let { s.lines[it] }?.let { io.github.chatcarbo.carbogo.ui.lineLabel(it) + if (it.reservation) tr(" (réservation obligatoire)", " (booking required)") else "" } ?: "?"
                    val dir = station(leg.direction)?.name?.let { tr(" direction $it", " towards $it") } ?: ""
                    lines += tr("• ${t(leg.depart)} $l$dir, de ${station(leg.fromStation)?.label ?: "?"} à ${station(leg.toStation)?.label ?: "?"}", "• ${t(leg.depart)} $l$dir, from ${station(leg.fromStation)?.label ?: "?"} to ${station(leg.toStation)?.label ?: "?"}")
                }
                LegType.WALK -> lines += tr("• ${t(leg.depart)} à pied ${(leg.arrive - leg.depart).toInt()} min", "• ${t(leg.depart)} walk ${(leg.arrive - leg.depart).toInt()} min") + (station(leg.toStation)?.label?.let { tr(" jusqu'à $it", " to $it") } ?: "") + leg.exit?.let { " (${StationExit.inline(it)})" }.orEmpty()
                LegType.TRANSFER -> {}
                LegType.BIKE -> lines += tr("• ${t(leg.depart)} à vélo ${(leg.arrive - leg.depart).toInt()} min", "• ${t(leg.depart)} cycle ${(leg.arrive - leg.depart).toInt()} min")
            }
        }
        if (p.savedCo2G > 0u) lines += tr("CO₂ évité par rapport à la voiture : ${formatCo2(p.savedCo2G.toInt())}", "CO₂ saved compared with driving: ${formatCo2(p.savedCo2G.toInt())}")
        lines += tr("Calculé avec CarboGO, hors ligne et sans pistage.", "Planned with CarboGO, offline and without tracking.")
        return lines.joinToString("\n")
    }

    fun resetTime() {
        state.update { it.copy(minutes = null, arriveBy = false, dayOffset = 0) }
        plan()
    }

    /** « Partir à » ou « Arriver à » ; en « Arriver à », l'heure par défaut est dans une heure. */
    fun setArriveBy(arriveBy: Boolean) {
        val s = state.value
        if (s.arriveBy == arriveBy) return
        val minutes = if (arriveBy) s.minutes ?: ((nowMinutes() + 60 + 4) / 5 * 5).coerceAtMost(1439) else s.minutes
        state.update { it.copy(arriveBy = arriveBy, minutes = minutes) }
        plan()
    }

    /** Jour, heure et sens choisis ensemble (panneau de l'heure). */
    fun setWhen(dayOffset: Int, minutes: Int, arriveBy: Boolean = state.value.arriveBy) {
        state.update {
            it.copy(dayOffset = dayOffset.coerceIn(0, MAX_DAYS_AHEAD), minutes = minutes.coerceIn(0, 1439), arriveBy = arriveBy)
        }
        plan()
    }

    /** Affiche le premier trajet possible, proposé quand l'heure demandée n'en donne aucun. */
    fun showNextTrip() {
        val next = state.value.nextTrip ?: return
        state.update { it.copy(arriveBy = false) }
        setWhen(next.dayOffset, next.depart)
    }

    fun select(i: Int) {
        state.update { it.copy(selected = i, screen = Screen.DETAIL) }
        follow.loadStreetPaths()
        live.touch()
        live.refreshLive()
    }

    /** Résultats : la carte dessine le trajet affiché en tête de liste, qui n'est pas toujours le premier trouvé. */
    fun showOnMap(i: Int) {
        if (state.value.let { it.screen != Screen.RESULTS || it.selected == i }) return
        state.update { it.copy(selected = i) }
        follow.loadRideShapes()
    }

    fun place(e: Endpoint, chosen: Set<UInt>): PlaceArg? {
        val closed = closedNow()
        val open = chosen - closed
        if (open.isNotEmpty()) {
            val p = endpointPoint(e) ?: return null
            return PlaceArg.Stations(p.lat, p.lon, open.toList())
        }
        return when (e) {
            Endpoint.Here -> state.value.location?.let { PlaceArg.Point(it.lat, it.lon) }
            // Gare fermée (TRJ-03) : départ ou arrivée à pied depuis la gare, vers les gares ouvertes autour.
            is Endpoint.At -> if (e.station.idx in closed || chosen.isNotEmpty()) PlaceArg.Point(e.station.lat, e.station.lon) else PlaceArg.Station(e.station.idx)
            is Endpoint.Place -> PlaceArg.Point(e.address.lat, e.address.lon)
        }
    }

    fun request(from: PlaceArg, to: PlaceArg, minutes: Int, s: PlannerState, dayOffset: Int = state.value.dayOffset) = PlanRequest(
        from = from,
        to = to,
        epochDay = today() + dayOffset.toUInt(),
        minutes = minutes.toUInt(),
        avoidModes = s.avoidModes.toList(),
        avoidLines = (s.avoidLines + s.tempAvoidLines + cuts(minutes, dayOffset).filter { it.section == null }.map { it.line }).toList(),
        closedSections = cuts(minutes, dayOffset).mapNotNull { it.section },
        avoidStations = (s.avoidStations + s.tempAvoidStations + closedNow(dayOffset)).toList(),
        cancelled = if (s.regionalLive) s.cancelled.toList() else emptyList(),
        cancelledAt = s.cancelledAt,
        walkSpeed = s.walkPace.metersPerMinute,
        stepFree = s.avoidSteps,
    )

    /** La même recherche sans les lignes à réservation obligatoire, sauf celles de [keep]. */
    fun withoutBooking(req: PlanRequest, s: PlannerState, keep: Set<UInt> = emptySet()): PlanRequest {
        val booked = s.lines.values.filter { it.reservation && it.idx !in keep }.map { it.idx }
        return req.copy(avoidLines = (req.avoidLines + booked).distinct())
    }

    /** Gares fermées, prises en compte pour un départ aujourd'hui seulement (l'info trafic décrit le moment présent). */
    private fun closedNow(dayOffset: Int = state.value.dayOffset): Set<UInt> =
        if (dayOffset == 0) state.value.closedStations else emptySet()

    /** Interruptions en cours à l'heure demandée, un autre jour compris : PRIM donne leurs périodes. */
    fun cuts(minutes: Int, dayOffset: Int = state.value.dayOffset): List<Interruption> {
        val all = state.value.interruptions
        if (all.isEmpty()) return all
        val at = LocalDate.now(LOCAL_ZONE).plusDays(dayOffset.toLong()).atStartOfDay().plusMinutes(minutes.toLong()).format(Traffic.STAMP)
        return all.filter { it.disruption.activeAt(at) }
    }

    /** Allure de marche de la dernière recherche. */
    private var plannedPace = WalkPace.NORMALE

    /** Les trajets affichés ont été calculés à une autre allure que celle des réglages. */
    fun paceChanged() = state.value.let { it.plans.isNotEmpty() && it.walkPace != plannedPace }

    /** Interruptions prises en compte par la dernière recherche. */
    private var knownCuts: List<Interruption> = emptyList()

    /** Une interruption apprise ou terminée depuis la recherche change la liste : elle est recalculée. */
    fun avoidCuts() {
        val s = state.value
        if (s.screen != Screen.RESULTS) return
        val now = cuts(s.minutes ?: nowMinutes())
        if (now == knownCuts) return
        val changed = (now - knownCuts.toSet() + (knownCuts - now.toSet())).map { it.line }.toSet()
        val used = (s.plans + s.soberPlans).flatMap { p -> p.legs.mapNotNull { it.line } } + s.avoidedCuts.map { it.line }
        // Une recherche en cours peut encore ignorer l'interruption : elle repart.
        if (s.searching || s.plans.isEmpty() || used.any { it in changed }) plan(renew = false) else knownCuts = now
    }

    /**
     * Dit pourquoi le trajet habituel manque : la même recherche sans tenir compte des
     * interruptions montre celles que la liste évite.
     */
    private suspend fun noteCuts(c: CarboGo, from: PlaceArg, to: PlaceArg, minutes: Int, s: PlannerState, plans: List<PlanInfo>) {
        val cuts = knownCuts.filter { it.cut }
        if (cuts.isEmpty()) return
        val noted = withContext(Dispatchers.Default) {
            val req = request(from, to, minutes, s).copy(avoidLines = (s.avoidLines + s.tempAvoidLines).toList(), closedSections = emptyList())
            val usual = runCatching { if (s.arriveBy) c.suggestArriveBy(req) else c.suggest(req) }.getOrNull().orEmpty()
            // Les premiers seulement : un détour par une autre ligne interrompue n'explique rien.
            usual.take(5).flatMap { it.legs }.mapNotNull { leg -> Interruptions.onLeg(leg, cuts, c::crosses) }
                .distinctBy { it.line }
                .mapNotNull { i -> state.value.lines[i.line]?.let { AvoidedCut(i.line, cutLabel(io.github.chatcarbo.carbogo.ui.lineLabel(it), i), i.disruption) } }
        }
        state.update { st -> if (st.plans !== plans) st else st.copy(avoidedCuts = noted) }
    }

    private fun cutLabel(line: String, i: Interruption): String {
        val s = i.section ?: return tr("$line interrompu", "$line suspended")
        return tr("$line interrompu entre ${station(s.fromStation)?.name ?: "?"} et ${station(s.toStation)?.name ?: "?"}", "$line suspended between ${station(s.fromStation)?.name ?: "?"} and ${station(s.toStation)?.name ?: "?"}")
    }

    /** Suppressions prises en compte par la dernière recherche. */
    private var avoided: Set<CancelledTrip> = emptySet()

    /** Un trajet proposé prend une course supprimée depuis : la liste est recalculée sans elle. */
    fun avoidCancelled() {
        val s = state.value
        if (s.screen != Screen.RESULTS || s.searching || s.dayOffset != 0) return
        val fresh = s.cancelled - avoided
        if ((s.plans + s.soberPlans).any { RegionalLive.usesCancelled(it, fresh, nowMinutes()) }) plan(cancelledAvoided = true, renew = false)
    }

    /** « Ma position » telle que la dernière recherche l'a utilisée ; null si elle part et arrive ailleurs. */
    private var plannedHere: GeoPoint? = null

    /** La position a changé pendant qu'un autre écran cachait les résultats : ils sont refaits en y revenant. */
    var movedSince = false
        private set

    /** Position relue depuis la recherche : si elle a vraiment changé, les trajets sont refaits d'ici. */
    fun onMoved(p: GeoPoint, accuracyM: Float) {
        val d = distanceM(plannedHere ?: return, p)
        if (d < MOVED_M || d < accuracyM) return
        if (state.value.screen != Screen.RESULTS) {
            movedSince = true
            return
        }
        // Les anciens trajets disparaissent : on n'en ouvre pas un qui part d'ailleurs.
        state.update { it.copy(plans = emptyList(), soberPlans = emptyList(), tiles = null) }
        plan(renew = false)
    }

    /** Calcule les trajets ; [renew] à false quand l'app refait seule une recherche. */
    fun plan(cancelledAvoided: Boolean = false, renew: Boolean = true) {
        val c = core ?: return whenOpen { plan() }
        // « Ma position » est relue à chaque recherche : la dernière connue sert tout de suite, [onMoved] corrige.
        plannedHere = null
        movedSince = false
        if (renew && state.value.let { it.from == Endpoint.Here || it.to == Endpoint.Here }) position.renew()
        val s = state.value
        val from = s.from?.let { place(it, s.fromStations) }
        val to = s.to?.let { place(it, s.toStations) }
        if (from == null || to == null) {
            if (s.from == Endpoint.Here || s.to == Endpoint.Here) {
                // Un favori touché depuis l'accueil : la recherche s'ouvre pour montrer pourquoi, et choisir une gare.
                state.update {
                    it.copy(
                        error = if (s.hasLocationPermission) tr("Position pas encore trouvée : attends un peu ou choisis une gare.", "Location not found yet: wait a moment or choose a station.") else tr("Position inconnue : active la localisation ou choisis une gare.", "Location unknown: turn on location or choose a station."),
                        screen = if (it.screen == Screen.HOME) Screen.SEARCH else it.screen,
                        editing = null, suggestions = emptyList(), addresses = emptyList(), regionStops = emptyList(),
                    )
                }
            }
            return
        }
        plannedHere = s.location.takeIf { s.from == Endpoint.Here || s.to == Endpoint.Here }
        coords(from)?.let(::departFrom)
        avoided = s.cancelled
        knownCuts = cuts(s.minutes ?: nowMinutes())
        plannedPace = s.walkPace
        state.update { it.copy(searching = true, cancelledAvoided = cancelledAvoided, avoidedCuts = emptyList(), nextTrip = null, searchingNext = false, error = null, screen = Screen.RESULTS, editing = null, streetPaths = emptyMap(), streetSteps = emptyMap(), rideShapes = emptyMap()) }
        regions.onTrip(listOfNotNull(coords(from), coords(to)))
        // Une seule recherche à la fois (C43) : la précédente est annulée, et son
        // résultat, s'il arrive après coup, n'écrase pas celui de la nouvelle
        // (withContext lève CancellationException au retour d'un travail annulé).
        planJob?.cancel()
        planJob = scope.launch {
            try {
                val minutes = s.minutes ?: nowMinutes()
                val tiles = tiles(from, to, minutes, s.arriveBy)
                val ended = withContext(Dispatchers.Default) { endedNear(c, listOfNotNull(coords(from), coords(to)), state.value.ended, state.value.lines) }
                state.update { it.copy(tiles = tiles, endedTrip = ended) }
                refreshVelib()
                var plans = withContext(Dispatchers.Default) {
                    if (s.arriveBy) c.suggestArriveBy(request(from, to, minutes, s)) else c.suggest(request(from, to, minutes, s))
                }
                state.update { it.copy(plans = plans, soberPlans = emptyList(), selected = 0, searching = false, searchingNext = plans.isEmpty(), detours = emptyMap(), live = emptyMap(), liveError = null) }
                follow.loadRideShapes()
                if (plans.isEmpty()) {
                    val next = nextTrip(c, from, to, s)
                    state.update { it.copy(nextTrip = next, searchingNext = false) }
                    if (next == null) data.checkIntact()
                }
                plans = addFree(c, from, to, minutes, s, plans)
                live.touch()
                addSober(c, from, to, minutes, s, plans)
                live.addDetours(c, from, to, minutes, s, plans)
                noteCuts(c, from, to, minutes, s, state.value.plans)
                live.refreshLive()
            } catch (e: Exception) {
                // InternalException : le cœur s'est arrêté net, sur des horaires abîmés par exemple.
                if (e !is CarboException && e !is InternalException) throw e
                val msg = if (e is CarboException) e.message.orEmpty() else tr("La recherche a échoué.", "The search failed.")
                val expired = "horaires couvrent" in msg
                val text = if (expired) {
                    tr("Horaires expirés pour cette date : les données couvrent 14 jours. Mets à jour les données ou choisis une date plus proche.", "Timetables expired for this date: the data covers 14 days. Update the data or choose an earlier date.")
                } else {
                    // Les erreurs du cœur Rust sont en français.
                    tr(msg, "The search failed.")
                }
                state.update { it.copy(plans = emptyList(), soberPlans = emptyList(), searching = false, searchingNext = false, error = text) }
                if (!expired) data.checkIntact()
            }
        }
    }

    /**
     * Premier trajet après une recherche sans résultat. Le soir, les derniers trains vers une ville
     * lointaine sont partis : on reprend au début du service des jours suivants. En « Arriver à »,
     * on commence par le jour demandé, où un trajet peut exister mais arriver plus tard.
     */
    private suspend fun nextTrip(c: CarboGo, from: PlaceArg, to: PlaceArg, s: PlannerState): NextTrip? {
        val firstDay = if (s.arriveBy) s.dayOffset else s.dayOffset + 1
        for (day in firstDay..minOf(s.dayOffset + NEXT_TRIP_DAYS, MAX_DAYS_AHEAD)) {
            val start = if (day == 0) maxOf(SERVICE_START, nowMinutes()) else SERVICE_START
            val found = withContext(Dispatchers.Default) {
                // Au-delà des horaires embarqués, le cœur lève une erreur : rien à proposer.
                try { c.suggest(request(from, to, start, s, day)) } catch (e: CarboException) { null }
            } ?: return null
            val first = found.minByOrNull { it.arrive } ?: continue
            // Même arrivée en partant le plus tard possible, plutôt que d'attendre en route dès 4 h.
            val p = if (first.arrive >= 1440u) first else withContext(Dispatchers.Default) {
                try { c.suggestArriveBy(request(from, to, first.arrive.toInt(), s, day)) } catch (e: CarboException) { emptyList() }
            }.filter { it.depart >= first.depart }.maxByOrNull { it.depart } ?: first
            val depart = p.depart.toInt()
            val arrive = p.arrive.toInt()
            return NextTrip(day + depart / 1440, depart % 1440, day + arrive / 1440, arrive % 1440)
        }
        return null
    }

    /**
     * Un TGV est souvent si rapide que les TER disparaissent de la liste : si tous les trajets
     * demandent une réservation, on ajoute à la suite les meilleurs qui n'en demandent pas.
     */
    private suspend fun addFree(c: CarboGo, from: PlaceArg, to: PlaceArg, minutes: Int, s: PlannerState, plans: List<PlanInfo>): List<PlanInfo> {
        if (plans.isEmpty() || !plans.all(s::needsBooking)) return plans
        val req = withoutBooking(request(from, to, minutes, s), s)
        val found = runCatching {
            withContext(Dispatchers.Default) { if (s.arriveBy) c.suggestArriveBy(req) else c.suggest(req) }
        }.getOrNull().orEmpty().take(FREE_MAX)
        if (found.isEmpty()) return plans
        val all = plans + found
        state.update { st -> if (st.plans !== plans) st else st.copy(plans = all) }
        return all
    }

    /**
     * Sobre : vélo ou marche jusqu'à une gare (au plus 30 min en tout), puis transports.
     * Calculé après la liste principale pour ne pas la retarder ; pas en « Arriver à ».
     */
    private suspend fun addSober(c: CarboGo, from: PlaceArg, to: PlaceArg, minutes: Int, s: PlannerState, plans: List<PlanInfo>) {
        if (s.arriveBy) return
        val found = runCatching {
            withContext(Dispatchers.Default) { c.suggestSober(request(from, to, minutes, s)) }
        }.getOrNull().orEmpty()
        state.update { st -> if (st.plans !== plans) st else st.copy(soberPlans = found) }
    }

    fun selectSober(k: Int) = select(SOBER_SELECTED - k)

    /** Trajet entièrement à pied, estimé à vol d'oiseau × 1,3 à l'allure choisie, jusqu'à 1 h 30. */
    private fun walkPlan(from: PlaceArg, to: PlaceArg, at: Int, arriveBy: Boolean): PlanInfo? {
        val a = coords(from) ?: return null
        val b = coords(to) ?: return null
        val d = distanceM(a, b)
        val walk = state.value.walkPace.minutes(d).coerceAtLeast(1)
        val minutes = if (arriveBy) (at - walk).coerceAtLeast(0) else at
        val leg = LegInfo(
            kind = LegType.WALK,
            line = null,
            fromStation = (from as? PlaceArg.Station)?.idx,
            toStation = (to as? PlaceArg.Station)?.idx,
            direction = null,
            depart = minutes.toUInt(),
            arrive = (minutes + walk).toUInt(),
            stops = 0u,
            path = listOf(LatLon(a.lat, a.lon), LatLon(b.lat, b.lon)),
            stations = emptyList(),
            times = emptyList(),
            distanceM = (d * 1.3).toUInt(),
            co2G = 0u,
        )
        val car = carG(d)
        return PlanInfo(leg.depart, leg.arrive, 0u, listOf(leg), 0u, car.toUInt(), savedG(car, 0.0).toUInt())
    }

    private fun coords(p: PlaceArg): GeoPoint? = when (p) {
        is PlaceArg.Point -> GeoPoint(p.lat, p.lon)
        is PlaceArg.Stations -> GeoPoint(p.lat, p.lon)
        is PlaceArg.Station -> station(p.idx)?.let { GeoPoint(it.lat, it.lon) }
    }

    /** À pied (allure choisie), Vélo (12 km/h) et Vélib, montrés dans l'onglet Écolo. Pas de taxi ni de trottinette (choix du projet). */
    fun tiles(from: PlaceArg, to: PlaceArg, minutes: Int, arriveBy: Boolean = false): Tiles? {
        val a = coords(from) ?: return null
        val b = coords(to) ?: return null
        val car = carG(distanceM(a, b))
        val bike = BikePlanner.ownBike(
            a, b, minutes, arriveBy, co2Factors?.bike ?: 0.17, car, ::savedG,
            (from as? PlaceArg.Station)?.idx, (to as? PlaceArg.Station)?.idx,
        )
        return Tiles(walkPlan(from, to, minutes, arriveBy), bike, savedG(car, 0.0), bike.savedCo2G.toInt())
    }

    private var velibJob: Job? = null

    /**
     * Tuile Vélib (Vélo'v à Lyon, [BikeShare]) : liste des stations (cache d'un jour) et disponibilités en
     * direct (au plus toutes les 60 s), lues sur le flux GBFS public.
     */
    fun refreshVelib() {
        val s = state.value
        val from = s.from?.let { place(it, s.fromStations) } ?: return
        val to = s.to?.let { place(it, s.toStations) } ?: return
        val a = coords(from) ?: return
        val b = coords(to) ?: return
        val minutes = s.minutes ?: nowMinutes()
        val arriveBy = s.arriveBy
        velibJob?.cancel()
        val service = BikeShare.between(a, b)
        if (service == null) {
            state.update { st -> st.copy(tiles = st.tiles?.copy(velib = null, bikeShare = null)) }
            return
        }
        val client = bikeClients.getValue(service)
        state.update { st -> st.copy(tiles = st.tiles?.copy(bikeShare = service)) }
        velibJob = scope.launch {
            val (stations, status) = withContext(Dispatchers.IO) { client.stations().let { it to if (it.isEmpty()) emptyMap() else client.status() } }
            val car = carG(distanceM(a, b))
            fun trip(kind: BikeKind) = BikePlanner.velib(
                a, b, minutes, arriveBy, stations, status,
                co2Factors?.bike ?: 0.17, co2Factors?.ebike ?: 11.0, car, ::savedG,
                (from as? PlaceArg.Station)?.idx, (to as? PlaceArg.Station)?.idx, service, kind, s.walkPace,
            )
            val kind = s.bikeKind
            val trip = trip(kind)
            val other = trip == null && kind != BikeKind.ANY && trip(BikeKind.ANY) != null
            state.update { st ->
                val t = st.tiles ?: return@update st
                // Trajet Vélib ouvert : on garde les mêmes stations tant qu'elles restent possibles.
                st.copy(tiles = t.copy(velib = trip, velibChecked = true, velibOtherKind = other))
            }
        }
    }

    /** Vélo mécanique ou électrique : la proposition Vélib est refaite, sauf pendant un trajet Vélib suivi (stations figées). */
    fun setBikeKind(kind: BikeKind) {
        prefs.bikeKind = kind
        state.update { it.copy(bikeKind = kind) }
        if (!state.value.let { it.following && it.selected == VELIB_SELECTED }) refreshVelib()
    }

    fun selectBike() {
        state.update { it.copy(selected = BIKE_SELECTED, screen = Screen.DETAIL) }
        follow.loadStreetPaths()
    }

    fun selectVelib() {
        if (state.value.tiles?.velib == null) return
        state.update { it.copy(selected = VELIB_SELECTED, screen = Screen.DETAIL) }
        follow.loadStreetPaths()
    }

    /** Voiture moyenne : vol d'oiseau × 1,3 × facteur voiture (g). */
    private fun carG(crowM: Double): Double {
        val f = co2Factors
        return crowM / 1000.0 * (f?.carDetour ?: 1.3) * (f?.car ?: 160.0)
    }

    private fun savedG(car: Double, trip: Double): Int = savedCo2G(car, trip)

    fun selectWalk() {
        state.update { it.copy(selected = WALK_SELECTED, screen = Screen.DETAIL) }
        follow.loadStreetPaths()
    }

    /** Trajet qui emprunte une ligne interrompue. */
    fun isBlocked(plan: PlanInfo): Boolean = plan.legs.any { leg -> leg.line?.let { state.value.lineAlerts[it] } == Severity.BLOCKING }

    /** Onglets Rapide et Confort de la recherche en cours. */
    fun tabs(s: PlannerState = state.value): ResultTabs =
        resultTabs(s.plans, s.arriveBy, s.minutes ?: nowMinutes()) { p -> p.legs.any { leg -> leg.line?.let { s.lineAlerts[it] } == Severity.BLOCKING } }

    /**
     * Prochains passages de la ligne d'une étape, de sa gare de montée à sa gare
     * de descente, comme dans Citymapper : à partir de 10 min avant le départ
     * prévu (jamais dans le passé), sur 2 h, au plus 8.
     */
    suspend fun nextRides(leg: LegInfo): List<io.github.chatcarbo.carbogo.core.NextRideInfo> {
        val c = core ?: return emptyList()
        val line = leg.line ?: return emptyList()
        val from = leg.fromStation ?: return emptyList()
        val to = leg.toStation ?: return emptyList()
        val s = state.value
        // Pendant « Y aller », le jour reste celui du trajet, même après minuit.
        val day = if (s.following) follow.tripDay() else today() + s.dayOffset.toUInt()
        val floor = if (s.following) follow.tripMinutes().coerceAtLeast(0) else if (s.dayOffset == 0) nowMinutes() else 0
        val start = (leg.depart.toInt() - 10).coerceAtLeast(floor).coerceAtMost(leg.depart.toInt())
        return withContext(Dispatchers.Default) {
            runCatching { c.nextRides(from, to, line, day, start.toUInt(), 8u) }.getOrDefault(emptyList())
        }
    }

    /** Ordre de la liste choisi par l'utilisateur ; retenu pour les recherches suivantes. */
    fun chooseSort(mode: SortMode) {
        prefs.sort = mode.name
        state.update { it.copy(sort = mode) }
    }

    fun endpointPoint(e: Endpoint): GeoPoint? = when (e) {
        Endpoint.Here -> state.value.location
        is Endpoint.At -> GeoPoint(e.station.lat, e.station.lon)
        is Endpoint.Place -> GeoPoint(e.address.lat, e.address.lon)
    }
}
