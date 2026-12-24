package io.github.chatcarbo.carbogo

import io.github.chatcarbo.carbogo.core.CarboGo
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Horaires de la semaine et cartes hors ligne : chargement, téléchargement, installation. */
internal class DataPart(ctx: PlannerContext) : PlannerPart(ctx) {
    private val dataUpdater = DataUpdater(app)
    private var dataJob: Job? = null
    private val offlineMaps = OfflineZone.entries.associateWith { OfflineMap(app, it) }
    private val mapJobs = HashMap<OfflineZone, Job>()
    /** Un seul téléchargement de carte à la fois : les autres attendent leur tour. */
    private val mapLock = Mutex()
    private var sizesJob: Job? = null

    /** Au lancement : carte hors ligne déjà installée, moteur, puis vérifications de la semaine. */
    suspend fun start() {
        val zones = prefs.offlineZones
        val versions = withContext(Dispatchers.IO) { zones.associateWith { offlineMaps.getValue(it).installed()?.version } }
        state.update { s -> s.copy(offlineZones = s.offlineZones.map { it.copy(on = it.zone in zones, version = versions[it.zone]) }) }
        showOfflineStyle()
        load(null)
        checkData(force = false)
        checkOfflineMaps(force = false)
    }

    /**
     * Ouvre le paquet horaires (le plus récent : installé, embarqué ou téléchargé).
     * [previous] : moteur en service, lors de l'installation des horaires de la semaine.
     */
    suspend fun load(previous: CarboGo?, prepared: CarboData.Prepared? = null) {
        try {
            val c = withContext(Dispatchers.IO) { CarboData.open(app, previous, prepared) }
            core = c
            if (c == null) {
                state.update { it.copy(loading = false, noData = true) }
                return
            }
            val (lines, version) = withContext(Dispatchers.IO) { c.lines().associateBy { it.idx } to c.dataVersion() }
            val manifest = withContext(Dispatchers.IO) { CarboData.installed(app) }
            val factors = c.co2Factors()
            search.co2Factors = factors
            // « Mois au vert » se valide au début du mois suivant, même sans nouveau trajet.
            ledger.unlockNew(LocalDate.now(PARIS))
            state.update {
                it.copy(
                    loading = false,
                    noData = false,
                    lines = lines,
                    dataVersion = version,
                    navigoKnown = c.navigoKnown(),
                    crowdPeriod = c.crowdPeriod(),
                    dataStart = manifest?.base?.firstDay,
                    dataLast = manifest?.base?.lastDay,
                    attribution = manifest?.packs.orEmpty().flatMap { p -> p.attribution }.distinct(),
                    dataCheckedAt = prefs.dataCheckedAt,
                    dataMobile = prefs.dataMobile,
                    dataPending = false,
                    // Les numéros de gares et de lignes ont pu changer avec le paquet.
                    avoidLines = prefs.avoidLines,
                    avoidStations = prefs.avoidStations,
                    places = prefs.places,
                    trips = prefs.trips,
                    co2 = ledger.stats(LocalDate.now(PARIS)),
                    fartLitre = factors.fartLitre.takeIf { h -> h > 0 } ?: FART_LITRE_G,
                )
            }
            state.value.location?.let { position.refreshNearby(it) }
            live.onDataLoaded()
            regions.onDataLoaded(manifest?.packs.orEmpty())
        } catch (e: Exception) {
            state.update { it.copy(loading = false, error = e.message ?: e.toString()) }
        }
    }

    /**
     * Horaires de la semaine : au plus une vérification par 20 h (ou sur demande).
     * Téléchargement en Wi-Fi seulement, sauf réglage contraire, appui sur
     * « Vérifier maintenant » ou horaires qui expirent dans moins de 3 jours.
     */
    fun checkData(force: Boolean) {
        if (dataJob?.isActive == true || core == null) return
        val now = System.currentTimeMillis()
        if (!force && now - prefs.dataCheckedAt < 20 * 3_600_000L) {
            if (CarboData.hasUpdate(app)) onDataReady()
            return
        }
        dataJob = scope.launch {
            state.update { it.copy(dataBusy = true, dataNote = if (force) "Vérification…" else it.dataNote) }
            val last = state.value.dataLast
            val expiring = last == null || !last.isAfter(LocalDate.now(PARIS).plusDays(2))
            val outcome = withContext(Dispatchers.IO) { dataUpdater.check(force || prefs.dataMobile || expiring) }
            if (outcome !is DataUpdater.Outcome.Failed) prefs.dataCheckedAt = System.currentTimeMillis()
            val note = when (outcome) {
                DataUpdater.Outcome.UpToDate -> "Horaires à jour"
                DataUpdater.Outcome.Ready -> "Nouveaux horaires téléchargés"
                is DataUpdater.Outcome.WaitingWifi ->
                    "Nouveaux horaires disponibles (${outcome.size / 1_000_000} Mo) : téléchargement au prochain Wi-Fi"
                is DataUpdater.Outcome.Failed -> "Vérification impossible : ${outcome.reason}"
            }
            state.update { it.copy(dataBusy = false, dataNote = note, dataCheckedAt = prefs.dataCheckedAt) }
            if (outcome is DataUpdater.Outcome.Ready) onDataReady()
        }
    }

    /**
     * Premier lancement d'une version sans paquet horaires (F-Droid) : télécharge celui
     * de la semaine puis ouvre le cœur. L'appui sur le bouton vaut accord sur réseau mobile.
     */
    fun downloadFirstData() {
        if (dataJob?.isActive == true || core != null) return
        dataJob = scope.launch {
            state.update { it.copy(dataBusy = true, dataNote = null) }
            val outcome = withContext(Dispatchers.IO) { dataUpdater.check(allowMetered = true) }
            val ready = outcome is DataUpdater.Outcome.Ready
            // L'Île-de-France vient en premier : si une région a manqué, l'app sert déjà, et le
            // reste se télécharge au lancement suivant (la vérification n'est pas notée faite).
            if (ready || withContext(Dispatchers.IO) { CarboData.hasUpdate(app) }) {
                if (ready) prefs.dataCheckedAt = System.currentTimeMillis()
                load(null)
                state.update { it.copy(dataBusy = false, dataNote = if (core == null) "Horaires illisibles : réessayez" else null) }
            } else {
                val why = (outcome as? DataUpdater.Outcome.Failed)?.reason ?: "aucun paquet pour cette version"
                state.update { it.copy(dataBusy = false, dataNote = "Téléchargement impossible : $why") }
            }
        }
    }

    /** Installe tout de suite si rien n'est en cours, sinon au prochain retour à l'accueil. */
    fun onDataReady() {
        val s = state.value
        val idle = (s.screen == Screen.HOME || s.screen == Screen.PREFS) && !s.following
        if (idle) applyDataUpdate() else state.update { it.copy(dataPending = true) }
    }

    fun applyDataUpdate() {
        scope.launch { installNow() }
    }

    /** Un changement de réseau à la fois : horaires de la semaine et région peuvent arriver ensemble. */
    private val installLock = Mutex()

    /**
     * Installe les paquets prêts et passe au nouveau réseau : départ, arrivée et choix du
     * voyageur sont gardés, et la recherche affichée est relancée.
     */
    suspend fun installNow() = installLock.withLock {
        // La partie longue d'abord, moteur en service ; puis on attend un écran qui s'y prête.
        val prepared = withContext(Dispatchers.IO) { runCatching { CarboData.prepare(app) }.getOrNull() }
        if (prepared != null) {
            regions.awaitIdle()
            swap(prepared)
        }
        // L'ancien réseau est resté en place si le nouveau n'a pas pu être installé.
        val kept = withContext(Dispatchers.IO) { CarboData.hasUpdate(app) }
        state.update {
            it.copy(
                dataPending = false,
                dataBusy = false,
                dataNote = if (kept) "Installation impossible : vérifiez la place libre sur le téléphone" else "Nouveaux horaires installés",
            )
        }
    }

    private suspend fun swap(prepared: CarboData.Prepared) {
        val previous = core ?: return
        live.stop()
        // Tout ce que l'écran désigne par un numéro de gare ou de ligne passe par un identifiant durable.
        val before = state.value
        val stations = { ids: Set<UInt> -> ids.map { previous.stationAreas(it) } }
        val areas = { e: Endpoint? ->
            when (e) {
                is Endpoint.At -> previous.stationAreas(e.station.idx)
                // Gare choisie avant que sa région ne soit là.
                is Endpoint.Place -> e.address.area?.let(::listOf)
                else -> null
            }
        }
        val from = areas(before.from)
        val to = areas(before.to)
        val fromStations = stations(before.fromStations)
        val toStations = stations(before.toStations)
        val avoidStations = stations(before.tempAvoidStations)
        val avoidLines = before.tempAvoidLines.mapNotNull { before.lines[it]?.id }
        load(previous, prepared)
        val c = core ?: return
        val find = { a: List<String> -> c.stationsForAreas(a).firstOrNull() }
        val remap = { e: Endpoint?, a: List<String>? ->
            val found = a?.let(find)?.let { station(it) }?.let { Endpoint.At(it) }
            // Une gare disparue s'efface ; un lieu reste un lieu.
            found ?: e.takeIf { a == null || e is Endpoint.Place }
        }
        state.update {
            // Départ ou arrivée changés pendant l'installation : c'est le dernier choix qui compte.
            val newFrom = if (it.from == before.from) remap(it.from, from) else it.from as? Endpoint.Place ?: Endpoint.Here.takeIf { _ -> it.from == Endpoint.Here }
            val newTo = if (it.to == before.to) remap(it.to, to) else it.to as? Endpoint.Place ?: Endpoint.Here.takeIf { _ -> it.to == Endpoint.Here }
            it.copy(
                from = newFrom, to = newTo,
                fromText = if (newFrom == null && it.from != null) "" else it.fromText,
                toText = if (newTo == null && it.to != null) "" else it.toText,
                fromStations = fromStations.mapNotNull(find).toSet(), toStations = toStations.mapNotNull(find).toSet(),
                tempAvoidLines = it.lines.values.filter { l -> l.id in avoidLines }.map { l -> l.idx }.toSet(),
                tempAvoidStations = avoidStations.mapNotNull(find).toSet(),
                plans = emptyList(), nextTrip = null, searchingNext = false, soberPlans = emptyList(), tiles = null, live = emptyMap(), liveError = null, detours = emptyMap(),
                avoidQuery = "", avoidCandidates = emptyList(),
            )
        }
        when (state.value.screen) {
            // Un trajet ouvert pendant la seconde du changement : retour à la liste, recalculée.
            Screen.RESULTS, Screen.DETAIL -> search.plan()
            Screen.SEARCH -> search.refreshSuggestions()
            else -> {}
        }
    }

    /** Active la carte hors ligne d'une zone (téléchargement immédiat) ou la supprime du téléphone. */
    fun setOfflineMap(zone: OfflineZone, on: Boolean) {
        prefs.offlineZones = if (on) prefs.offlineZones + zone else prefs.offlineZones - zone
        updateZone(zone) { it.copy(on = on) }
        if (on) {
            // Suppression encore en cours : on attend sa fin avant de retélécharger.
            val before = mapJobs[zone]
            scope.launch {
                before?.join()
                checkOfflineMap(zone, force = true)
            }
        } else if (mapJobs[zone]?.isActive != true) {
            // Sinon, la tâche en cours voit que la carte n'est plus demandée et la supprime.
            mapJobs[zone] = scope.launch { mapLock.withLock { dropMap(zone) } }
        }
    }

    /** Tailles des cartes publiées, pour les annoncer avant le téléchargement. */
    fun loadOfflineMapSizes() {
        if (sizesJob?.isActive == true) return
        sizesJob = scope.launch {
            state.value.offlineZones.filter { it.size == null }.forEach { z ->
                launch {
                    val size = withContext(Dispatchers.IO) { offlineMaps.getValue(z.zone).remote()?.size } ?: return@launch
                    updateZone(z.zone) { it.copy(size = size) }
                }
            }
        }
    }

    /**
     * Met les cartes hors ligne à jour : à la demande ([force], tout réseau), sinon une
     * fois tous les 7 jours, en Wi-Fi ou si le réseau mobile est autorisé pour les horaires.
     */
    fun checkOfflineMaps(force: Boolean) = prefs.offlineZones.forEach { checkOfflineMap(it, force) }

    private fun checkOfflineMap(zone: OfflineZone, force: Boolean) {
        if (mapJobs[zone]?.isActive == true) return
        if (!force && System.currentTimeMillis() - prefs.offlineCheckedAt(zone) < 7 * 24 * 3_600_000L) return
        val map = offlineMaps.getValue(zone)
        val wanted = { zone in prefs.offlineZones }
        mapJobs[zone] = scope.launch {
            updateZone(zone) { it.copy(busy = true, note = if (force) "En attente…" else it.note) }
            mapLock.withLock {
                if (force) updateZone(zone) { it.copy(note = "Téléchargement de la carte…") }
                val outcome = withContext(Dispatchers.IO) {
                    if (!wanted()) return@withContext null
                    map.update(force || prefs.dataMobile, wanted) { pct -> updateZone(zone) { it.copy(progress = pct) } }
                }
                // Option désactivée pendant le téléchargement : on ne garde rien.
                if (outcome == null || !wanted()) return@withLock dropMap(zone)
                if (outcome !is OfflineMap.Outcome.Failed) prefs.setOfflineCheckedAt(zone, System.currentTimeMillis())
                val version = withContext(Dispatchers.IO) { map.installed()?.version }
                val note = when (outcome) {
                    OfflineMap.Outcome.UpToDate -> "À jour"
                    is OfflineMap.Outcome.Installed -> "Carte installée"
                    is OfflineMap.Outcome.WaitingWifi -> "Nouvelle carte disponible (${outcome.manifest.size / 1_000_000} Mo) : téléchargement au prochain Wi-Fi"
                    is OfflineMap.Outcome.Failed -> "Échec : ${outcome.reason}"
                }
                updateZone(zone) { it.copy(busy = false, progress = null, note = note, version = version) }
                showOfflineStyle()
            }
        }
    }

    private suspend fun dropMap(zone: OfflineZone) {
        if (zone !in prefs.offlineZones) {
            withContext(Dispatchers.IO) { offlineMaps.getValue(zone).remove() }
        }
        val version = withContext(Dispatchers.IO) { offlineMaps.getValue(zone).installed()?.version }
        updateZone(zone) { it.copy(busy = false, progress = null, version = version, note = if (it.on) null else "Carte supprimée du téléphone") }
        showOfflineStyle()
    }

    /** Affiche les cartes installées, réunies ; sans aucune, retour à la carte en ligne. */
    private suspend fun showOfflineStyle() {
        val style = withContext(Dispatchers.IO) { OfflineMap.style(app, prefs.offlineZones) }
        state.update { it.copy(offlineStyle = style) }
    }

    private fun updateZone(zone: OfflineZone, change: (OfflineZoneState) -> OfflineZoneState) =
        state.update { s -> s.copy(offlineZones = s.offlineZones.map { if (it.zone == zone) change(it) else it }) }

    fun setDataMobile(on: Boolean) {
        prefs.dataMobile = on
        state.update { it.copy(dataMobile = on) }
        if (on) checkData(force = false)
    }
}
