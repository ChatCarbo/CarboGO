package io.github.chatcarbo.carbogo

import io.github.chatcarbo.carbogo.PlannerViewModel.Companion.VELIB_SELECTED
import io.github.chatcarbo.carbogo.core.CarboGo
import io.github.chatcarbo.carbogo.core.LegInfo
import io.github.chatcarbo.carbogo.core.LegType
import io.github.chatcarbo.carbogo.core.PlaceArg
import io.github.chatcarbo.carbogo.core.PlanInfo
import io.github.chatcarbo.carbogo.ui.lineLabel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

/** Temps réel et info trafic : passages, gares fermées, contournements. */
internal class LivePart(ctx: PlannerContext) : PlannerPart(ctx) {
    private val rt = RealtimeClient(app)
    private var liveJob: Job? = null
    private var foreground = false
    private var lastTouch = 0L

    fun setForeground(on: Boolean) {
        foreground = on
        if (on) {
            touch()
            startLive()
        } else {
            stop()
        }
    }

    fun stop() {
        liveJob?.cancel()
        liveJob = null
    }

    init {
        state.update { it.copy(realtime = rt.available) }
    }

    /** Moteur ouvert : dernière info trafic connue, puis passages en direct. */
    suspend fun onDataLoaded() {
        state.update { it.copy(realtime = rt.available, relayConfigured = rt.relayConfigured, personalKey = rt.hasPersonalKey) }
        val cached = withContext(Dispatchers.IO) { rt.cachedTraffic() }
        applyTraffic(cached)
        startLive()
    }

    fun touch() {
        lastTouch = System.currentTimeMillis()
    }

    /**
     * Rafraîchissement au premier plan : passages toutes les 30 s sur l'écran
     * des résultats ou du détail, info trafic toutes les 5 min, arrêt après
     * 10 min sans interaction (rien en arrière-plan).
     */
    fun startLive() {
        if (!foreground || core == null || liveJob?.isActive == true) return
        liveJob = scope.launch {
            var tick = 0
            while (true) {
                if (System.currentTimeMillis() - lastTouch > 10 * 60_000) break
                // Info trafic toutes les 5 min au plus (10 × 30 s) ; le client garde le cache.
                if (tick % 10 == 0) refreshTraffic()
                val screen = state.value.screen
                if (tick > 0 && (screen == Screen.RESULTS || screen == Screen.DETAIL)) refreshLive()
                // Vélib : disponibilités toutes les minutes, sauf pendant un trajet Vélib suivi (stations figées).
                val st = state.value
                if (tick > 0 && tick % 2 == 0 && st.tiles != null && (screen == Screen.RESULTS || screen == Screen.DETAIL) &&
                    !(st.following && st.selected == VELIB_SELECTED)
                ) search.refreshVelib()
                tick++
                kotlinx.coroutines.delay(30_000)
            }
            liveJob = null
        }
    }

    fun refreshTraffic(force: Boolean = false) {
        if (!rt.available) return
        scope.launch {
            val t = withContext(Dispatchers.IO) { rt.traffic(force) }
            applyTraffic(t)
        }
    }

    fun applyTraffic(t: Traffic?) {
        state.update { it.copy(trafficError = rt.trafficError) }
        t ?: return
        val alerts = HashMap<UInt, Severity>()
        state.value.lines.values.forEach { l ->
            Closures.lineSeverity(t, l.id)?.let { alerts[l.idx] = it }
        }
        state.update { it.copy(traffic = t, lineAlerts = alerts) }
        val c = core ?: return
        scope.launch {
            val lines = state.value.lines
            val (closed, notes) = withContext(Dispatchers.Default) {
                val found = LinkedHashMap<UInt, String>()
                Closures.closedStops(t).forEach { cs ->
                    val line = lines.values.firstOrNull { it.id == cs.lineId }
                    stationsHit(c, line?.idx, cs.areas, cs.names).forEach { st ->
                        val until = Closures.untilLabel(cs.until).let { u -> if (u.isEmpty()) "" else " jusqu'au $u" }
                        val label = (c.station(st)?.name ?: "?") + (line?.let { " (${lineLabel(it)})" } ?: "") + " : non desservie$until"
                        if (st !in found) found[st] = label
                    }
                }
                found.keys.toSet() to found.values.toList()
            }
            val before = state.value
            if (closed == before.closedStations && notes == before.closedNotes) return@launch
            state.update { it.copy(closedStations = closed, closedNotes = notes) }
            if (closed == before.closedStations) return@launch
            // Info trafic arrivée après la recherche : on recalcule si un trajet affiché passe par une gare fermée.
            if (before.screen == Screen.RESULTS && !before.searching && before.dayOffset == 0 &&
                before.plans.any { Closures.usesClosed(it, closed) }
            ) search.plan()
        }
    }

    /**
     * Gares visées par une perturbation : par leurs zones d'arrêt quand le paquet
     * les connaît, sinon par le nom que donne PRIM, parmi les gares de la ligne
     * (PRIM vise souvent les quais, que le paquet ne relie pas aux gares).
     */
    private fun stationsHit(c: CarboGo, line: UInt?, areas: List<String>, names: List<String>): Set<UInt> {
        val byArea = if (areas.isEmpty()) emptyList() else c.stationsForAreas(areas)
            .filter { idx -> line == null || c.station(idx)?.lines?.contains(line) == true }
        if (byArea.isNotEmpty()) return byArea.toSet()
        line ?: return emptySet()
        return names.mapNotNull { name ->
            // Large : la recherche donne aussi les arrêts de la ville, et la gare est choisie par sa ligne.
            val hits = runCatching { c.search(name, 200u) }.getOrDefault(emptyList())
            Closures.matchStation(name, line, hits.map { Triple(it.idx, it.name, it.lines) })
        }.toSet()
    }

    /** Étapes dont on veut le temps réel : toutes celles du trajet ouvert, ou les premières de la liste. */
    private fun liveLegs(s: PlannerState): List<LegInfo> {
        if (s.dayOffset != 0) return emptyList()
        val plans = if (s.screen == Screen.DETAIL) listOfNotNull(s.selectedPlan) else s.plans.take(10)
        return if (s.screen == Screen.DETAIL) plans.flatMap { p -> p.legs.filter { it.kind == LegType.RIDE } }
        else plans.mapNotNull { p -> p.legs.firstOrNull { it.kind == LegType.RIDE } }
    }

    fun refreshLive() {
        val c = core ?: return
        if (!rt.available) return
        val s = state.value
        val (regional, idf) = liveLegs(s).filter { it.fromStation != null }
            .partition { leg -> leg.line?.let { s.lines[it]?.id }?.let(RegionalLive::isRegional) == true }
        if (regional.isEmpty() && idf.isEmpty()) return
        scope.launch {
            val (byStation, failure) = withContext(Dispatchers.IO) {
                val (prim, reason) = primLive(c, idf.mapNotNull { it.fromStation }.distinct())
                val trips = regionalLive(c, regional, s)
                // Une même gare peut avoir des lignes des deux côtés.
                val all = (prim.keys + trips.keys).associateWith { st ->
                    val p = prim[st]
                    val t = trips[st] ?: return@associateWith p!!
                    t.copy(visits = (p?.visits.orEmpty() + t.visits).sortedBy { it.expectedS }, error = p?.error)
                }
                // Sans réseau, le dire une fois en haut, même si le trajet évite l'Île-de-France.
                all to (reason ?: Outage.OFFLINE.takeIf { idf.isEmpty() && rt.offline && trips.values.any { it.failed.isNotEmpty() } })
            }
            state.update { it.copy(live = it.live + byStation, liveError = failure) }
        }
    }

    /** Passages d'Île-de-France aux gares données, et la raison si rien n'a répondu. */
    private fun primLive(c: CarboGo, stations: List<UInt>): Pair<Map<UInt, StopLive>, String?> {
        // « tao:…:00001046 » n'est pas la zone IDFM 1046.
        val areas = stations.associateWith { st ->
            c.stationAreas(st).filter { !RegionalLive.isRegional(it) }.mapNotNull { PrimParse.areaNumber(it) }
        }
        // Au plus 20 zones d'arrêt (deux appels groupés au relais).
        val res = rt.arrivals(areas.values.flatten().distinct().take(20))
        return areas.mapValues { (_, nums) ->
            val lives = nums.mapNotNull { res[it] }
            val visits = lives.flatMap { it.visits }.sortedBy { it.expectedS }
            StopLive(visits, if (visits.isEmpty()) lives.firstNotNullOfOrNull { it.error } else null)
        } to Outage.of(res.values)
    }

    /** Passages hors Île-de-France, reconnus par l'identifiant de leur course. */
    private fun regionalLive(c: CarboGo, legs: List<LegInfo>, s: PlannerState): Map<UInt, StopLive> {
        if (legs.isEmpty()) return emptyMap()
        val stopsOf = legs.map { it.fromStation!! }.distinct().associateWith { c.liveStops(it).toSet() }
        val wanted = legs.filter { it.tripId != null }.groupBy({ it.tripId!! }, { stopsOf.getValue(it.fromStation!!) })
        val res = rt.trips(wanted.mapValues { (_, s) -> s.flatten().toSet() })
        val midnight = LocalDate.now(LOCAL_ZONE).atStartOfDay(LOCAL_ZONE)
        val now = System.currentTimeMillis() / 1000
        return legs.groupBy { it.fromStation!! }.mapValues { (station, here) ->
            val stops = stopsOf.getValue(station)
            val visits = ArrayList<Visit>()
            val without = HashSet<String>()
            val failed = HashSet<String>()
            for (leg in here) {
                val lineId = leg.line?.let { s.lines[it]?.id } ?: continue
                // Relais non configuré : même effet qu'un réseau sans temps réel.
                val live = leg.tripId?.let { res[it] ?: TripLive(none = true) } ?: continue
                if (live.none) without += lineId
                if (live.error != null) failed += lineId
                val planned = midnight.plusMinutes(leg.depart.toLong()).toEpochSecond()
                RegionalLive.visit(leg, lineId, live, stops, planned)
                    ?.takeIf { it.cancelled || it.expectedS >= now - 60 }?.let { visits += it }
            }
            StopLive(visits.distinct().sortedBy { it.expectedS }, without = without, failed = failed)
        }
    }

    /**
     * Contournement : si un trajet proposé emprunte une ligne interrompue, nouveau
     * calcul qui évite les gares touchées (ou toute la ligne), classé comme les autres trajets.
     */
    suspend fun addDetours(c: CarboGo, from: PlaceArg, to: PlaceArg, minutes: Int, s: PlannerState, plans: List<PlanInfo>) {
        val t = state.value.traffic ?: return
        val blocked = LinkedHashMap<UInt, List<LineImpact>>()
        plans.take(5).forEach { p ->
            p.legs.mapNotNull { it.line }.forEach { idx ->
                val line = state.value.lines[idx] ?: return@forEach
                // Seules les interruptions de toute la ligne : les arrêts non desservis sont déjà
                // évités par la recherche (voir [Closures]).
                val impacts = Closures.wholeLineBlocked(t, line.id)
                if (impacts.isNotEmpty()) blocked[idx] = impacts
            }
        }
        if (blocked.isEmpty()) return
        // Le contournement évite toutes les lignes interrompues du réseau, pas seulement
        // celles du trajet : sinon il pouvait passer par une autre ligne interrompue
        // (retour du 17/12 : « Évite bus 137 » proposait le bus 277, lui aussi interrompu).
        val everywhere = LinkedHashMap<UInt, List<LineImpact>>(blocked)
        state.value.lines.values.forEach { line ->
            if (line.idx in everywhere) return@forEach
            val impacts = Closures.wholeLineBlocked(t, line.id)
            if (impacts.isNotEmpty()) everywhere[line.idx] = impacts
        }
        val avoidLines = HashSet<UInt>()
        val avoidStations = HashSet<UInt>()
        withContext(Dispatchers.Default) {
            everywhere.forEach { (idx, impacts) ->
                if (impacts.any { it.whole }) {
                    avoidLines += idx
                } else {
                    val st = stationsHit(c, idx, impacts.flatMap { it.stops }, impacts.flatMap { it.names })
                    if (st.isEmpty()) avoidLines += idx else avoidStations += st
                }
            }
        }
        val req = search.request(from, to, minutes, s).let {
            it.copy(avoidLines = (it.avoidLines + avoidLines).distinct(), avoidStations = (it.avoidStations + avoidStations).distinct())
        }
        val found = runCatching {
            withContext(Dispatchers.Default) { if (s.arriveBy) c.suggestArriveBy(req) else c.suggest(req) }
        }.getOrNull().orEmpty()
        val known = plans.map { p -> p.legs.mapNotNull { it.line } }.toSet()
        val fresh = found.filter { p ->
            val used = p.legs.mapNotNull { it.line }
            used !in known && used.none { it in avoidLines }
        }.take(2)
        if (fresh.isEmpty()) return
        val label = "Évite " + blocked.keys.mapNotNull { state.value.lines[it] }.joinToString(", ") { lineLabel(it) } + " (interrompu)"
        state.update { st ->
            if (st.plans !== plans) return@update st
            val all = st.plans + fresh
            st.copy(plans = all, detours = fresh.indices.associate { plans.size + it to label })
        }
    }

    fun openTraffic() {
        state.update { it.copy(screen = Screen.TRAFFIC) }
        touch()
        startLive()
        refreshTraffic(force = false)
    }

    /** Clé PRIM personnelle (Réglages) : vide = retour au relais. */
    fun setPersonalKey(key: String?) {
        scope.launch {
            withContext(Dispatchers.IO) { rt.setPersonalKey(key) }
            state.update { it.copy(realtime = rt.available, personalKey = rt.hasPersonalKey, live = emptyMap(), liveError = null) }
            refreshTraffic(force = true)
            refreshLive()
        }
    }
}
