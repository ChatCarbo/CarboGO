package io.github.chatcarbo.carbogo

import io.github.chatcarbo.carbogo.core.CarboGo
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Horaires de la semaine, régions et carte hors ligne : chargement, téléchargement, installation. */
internal class DataPart(ctx: PlannerContext) : PlannerPart(ctx) {
    private val dataUpdater = DataUpdater(app)
    private var dataJob: Job? = null
    private val offlineMap = OfflineMap(app)
    private var mapJob: Job? = null

    /** Au lancement : carte hors ligne déjà installée, moteur, puis vérifications de la semaine. */
    suspend fun start() {
        val style = withContext(Dispatchers.IO) { if (prefs.offlineMap) offlineMap.style() else null }
        state.update {
            it.copy(
                offlineMap = prefs.offlineMap,
                offlineStyle = style,
                offlineVersion = if (style != null) offlineMap.installed()?.version else null,
            )
        }
        load(null)
        checkData(force = false)
        checkOfflineMap(force = false)
    }

    /**
     * Ouvre le paquet horaires (le plus récent : installé, embarqué ou téléchargé).
     * [previous] : moteur en service, lors de l'installation des horaires de la semaine.
     */
    suspend fun load(previous: CarboGo?) {
        try {
            val c = withContext(Dispatchers.IO) { CarboData.open(app, previous) }
            core = c
            if (c == null) {
                state.update { it.copy(loading = false, noData = true) }
                return
            }
            val (lines, version) = withContext(Dispatchers.IO) { c.lines().associateBy { it.idx } to c.dataVersion() }
            val (manifest, regions) = withContext(Dispatchers.IO) { CarboData.installed(app) to CarboData.regions(app) }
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
                    regions = regions,
                    attribution = manifest?.packs.orEmpty().flatMap { p -> p.attribution }.distinct(),
                    schoolLines = prefs.schoolLines,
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
            val regions = withContext(Dispatchers.IO) { CarboData.regions(app) }
            state.update { it.copy(dataBusy = false, dataNote = note, dataCheckedAt = prefs.dataCheckedAt, regions = regions) }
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
            if (outcome is DataUpdater.Outcome.Ready) {
                prefs.dataCheckedAt = System.currentTimeMillis()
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

    fun applyDataUpdate() = applyDataUpdate("Nouveaux horaires installés")

    private fun applyDataUpdate(done: String) {
        val previous = core ?: return
        scope.launch {
            live.stop()
            // Départ et arrivée gardés à travers le changement de numéros des gares.
            val areas = { e: Endpoint? -> (e as? Endpoint.At)?.let { previous.stationAreas(it.station.idx) } }
            val fromAreas = areas(state.value.from)
            val toAreas = areas(state.value.to)
            load(previous)
            val c = core ?: return@launch
            // L'ancien réseau est resté en place si le nouveau n'a pas pu être installé.
            val kept = withContext(Dispatchers.IO) { CarboData.hasUpdate(app) }
            val remap = { e: Endpoint?, a: List<String>? ->
                if (a == null) e else c.stationsForAreas(a).firstOrNull()?.let { station(it) }?.let { Endpoint.At(it) }
            }
            state.update {
                val from = remap(it.from, fromAreas)
                val to = remap(it.to, toAreas)
                it.copy(
                    from = from, to = to,
                    fromText = if (from == null) "" else it.fromText,
                    toText = if (to == null) "" else it.toText,
                    fromStations = emptySet(), toStations = emptySet(),
                    tempAvoidLines = emptySet(), tempAvoidStations = emptySet(),
                    plans = emptyList(), soberPlans = emptyList(), tiles = null, live = emptyMap(), liveError = null, detours = emptyMap(),
                    dataNote = if (kept) "Installation impossible : vérifiez la place libre sur le téléphone" else done,
                    dataBusy = false,
                )
            }
            state.value.location?.let { position.refreshNearby(it) }
        }
    }

    /**
     * Ajoute ou retire une région : télécharge son paquet s'il n'est pas dans l'app
     * (l'appui vaut accord sur réseau mobile), puis refait le réseau du téléphone.
     */
    fun setRegion(id: String, on: Boolean) {
        val s = state.value
        if (s.dataBusy || s.following || dataJob?.isActive == true || core == null) return
        prefs.regions = if (on) prefs.regions + id else prefs.regions - id
        dataJob = scope.launch {
            state.update { it.copy(dataBusy = true, dataNote = if (on) "Ajout de la région…" else "Retrait de la région…") }
            val failed = withContext(Dispatchers.IO) {
                val here = CarboData.available(app).map { it.id }
                if (CarboData.wantedIds(app).all { it in here }) null else dataUpdater.check(allowMetered = true) as? DataUpdater.Outcome.Failed
            }
            if (failed != null) {
                prefs.regions = if (on) prefs.regions - id else prefs.regions + id
                val regions = withContext(Dispatchers.IO) { CarboData.regions(app) }
                state.update { it.copy(dataBusy = false, regions = regions, dataNote = "Téléchargement impossible : ${failed.reason}") }
                return@launch
            }
            applyDataUpdate(if (on) "Région ajoutée" else "Région retirée")
        }
    }

    fun setSchoolLines(on: Boolean) {
        prefs.schoolLines = on
        state.update { it.copy(schoolLines = on) }
    }

    /** Active la carte hors ligne (téléchargement immédiat) ou la supprime du téléphone. */
    fun setOfflineMap(on: Boolean) {
        prefs.offlineMap = on
        if (on) {
            state.update { it.copy(offlineMap = true) }
            checkOfflineMap(force = true)
        } else {
            mapJob?.cancel()
            scope.launch {
                withContext(Dispatchers.IO) { offlineMap.remove() }
                state.update { it.copy(offlineMap = false, offlineStyle = null, offlineVersion = null, offlineBusy = false, offlineProgress = null, offlineNote = "Carte hors ligne supprimée du téléphone") }
            }
        }
    }

    /** Taille de la carte publiée, pour l'annoncer avant le téléchargement. */
    fun loadOfflineMapSize() {
        if (state.value.offlineSize != null) return
        scope.launch {
            val size = withContext(Dispatchers.IO) { offlineMap.remote()?.size }
            state.update { it.copy(offlineSize = size) }
        }
    }

    /**
     * Met la carte hors ligne à jour : à la demande ([force], tout réseau), sinon une
     * fois tous les 7 jours, en Wi-Fi ou si le réseau mobile est autorisé pour les horaires.
     */
    fun checkOfflineMap(force: Boolean) {
        if (!prefs.offlineMap || mapJob?.isActive == true) return
        if (!force && System.currentTimeMillis() - prefs.offlineMapCheckedAt < 7 * 24 * 3_600_000L) return
        mapJob = scope.launch {
            state.update { it.copy(offlineBusy = true, offlineNote = if (force) "Téléchargement de la carte…" else it.offlineNote) }
            val outcome = withContext(Dispatchers.IO) {
                offlineMap.update(force || prefs.dataMobile) { pct -> state.update { it.copy(offlineProgress = pct) } }
            }
            if (outcome !is OfflineMap.Outcome.Failed) prefs.offlineMapCheckedAt = System.currentTimeMillis()
            // Option désactivée pendant le téléchargement : on ne garde rien.
            if (!prefs.offlineMap) withContext(Dispatchers.IO) { offlineMap.remove() }
            val style = withContext(Dispatchers.IO) { if (prefs.offlineMap) offlineMap.style() else null }
            val note = when (outcome) {
                OfflineMap.Outcome.UpToDate -> "Carte hors ligne à jour"
                is OfflineMap.Outcome.Installed -> "Carte hors ligne installée (${outcome.manifest.size / 1_000_000} Mo)"
                is OfflineMap.Outcome.WaitingWifi -> "Nouvelle carte disponible (${outcome.manifest.size / 1_000_000} Mo) : téléchargement au prochain Wi-Fi"
                is OfflineMap.Outcome.Failed -> "Carte hors ligne : ${outcome.reason}"
            }
            state.update {
                it.copy(
                    offlineBusy = false,
                    offlineProgress = null,
                    offlineNote = note,
                    offlineStyle = style,
                    offlineVersion = if (style != null) offlineMap.installed()?.version else null,
                )
            }
        }
    }

    fun setDataMobile(on: Boolean) {
        prefs.dataMobile = on
        state.update { it.copy(dataMobile = on) }
        if (on) checkData(force = false)
    }
}
