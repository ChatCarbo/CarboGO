package io.github.chatcarbo.carbogo

import io.github.chatcarbo.carbogo.core.CarboGo
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Ce que l'accueil tire du moteur et du compteur de CO₂, lu hors du fil principal pour ne pas retarder l'affichage. */
private class Loaded(c: CarboGo, val manifest: DataManifest?, ledger: Co2Ledger) {
    val lines = c.lines().associateBy { it.idx }
    val version = c.dataVersion()
    val factors = c.co2Factors()
    val crowdPeriod = c.crowdPeriod()
    val knowsSteps = c.knowsSteps()

    // « Mois au vert » se valide au début du mois suivant, même sans nouveau trajet.
    val co2 = LocalDate.now(LOCAL_ZONE).let { today ->
        ledger.unlockNew(today)
        ledger.stats(today)
    }
}

/** Horaires de la semaine : chargement, téléchargement, installation. */
internal class DataPart(ctx: PlannerContext) : PlannerPart(ctx) {
    private val dataUpdater = DataUpdater(app)
    private var dataJob: Job? = null

    /**
     * Au lancement : moteur, puis vérifications de la semaine. Tant qu'aucune n'a réussi, elle passe
     * avant l'accueil ([PlannerState.firstUpdate]) ; sans réseau, l'accueil s'ouvre aussitôt.
     */
    suspend fun start() {
        val first = prefs.dataCheckedAt == 0L
        if (first) state.update { it.copy(firstUpdate = true) }
        load(null)
        checkData(force = false)
        if (first) {
            dataJob?.join()
            state.first { !it.dataInstalling }
            skipFirstUpdate()
        }
    }

    /** L'accueil tout de suite : le téléchargement continue. */
    fun skipFirstUpdate() = state.update { it.copy(firstUpdate = false) }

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
            val d = withContext(Dispatchers.IO) { Loaded(c, CarboData.installed(app), ledger) }
            val manifest = d.manifest
            search.co2Factors = d.factors
            state.update {
                it.copy(
                    loading = false,
                    noData = false,
                    lines = d.lines,
                    dataVersion = d.version,
                    crowdPeriod = d.crowdPeriod,
                    knowsSteps = d.knowsSteps,
                    dataStart = manifest?.calendar?.firstDay,
                    dataLast = manifest?.calendar?.lastDay,
                    attribution = manifest?.packs.orEmpty().flatMap { p -> p.attribution }.distinct(),
                    verified = manifest?.packs.orEmpty().flatMap { p -> p.verified.entries }.associate { v -> v.key to v.value },
                    compared = manifest?.packs.orEmpty().flatMap { p -> p.compared.entries }.associate { v -> v.key to v.value },
                    verifiedLines = manifest?.packs.orEmpty().flatMap { p -> p.verifiedLines.entries }.associate { v -> v.key to v.value },
                    ended = manifest?.packs.orEmpty().flatMap { p -> p.ended.entries }.associate { v -> v.key to v.value },
                    dataCheckedAt = prefs.dataCheckedAt,
                    dataMobile = prefs.dataMobile,
                    regionalLive = prefs.regionalLive,
                    dataPending = false,
                    // Les numéros de gares et de lignes ont pu changer avec le paquet.
                    avoidLines = prefs.avoidLines,
                    avoidStations = prefs.avoidStations,
                    places = prefs.places,
                    trips = prefs.trips,
                    co2 = d.co2,
                    fartLitre = d.factors.fartLitre.takeIf { h -> h > 0 } ?: FART_LITRE_G,
                )
            }
            state.value.location?.let { position.refreshNearby(it) }
            if (previous == null) search.onOpened()
            live.onDataLoaded()
            regions.onDataLoaded(manifest?.packs.orEmpty())
            // Les arrêts des régions pas encore installées se cherchent seulement maintenant.
            if (previous == null) search.refreshSuggestions()
        } catch (e: Exception) {
            state.update { it.copy(loading = false, error = tr(e.message ?: e.toString(), "Could not open the timetables.")) }
        }
    }

    /**
     * Horaires de la semaine : au plus une vérification par 20 h (ou sur demande).
     * Téléchargement sur tout réseau ; si le voyageur a coupé le réseau mobile, en Wi-Fi seulement,
     * sauf appui sur « Vérifier maintenant » ou horaires qui expirent dans moins de 3 jours.
     */
    fun checkData(force: Boolean) {
        if (dataJob?.isActive == true || core == null || state.value.dataInstalling) return
        val now = System.currentTimeMillis()
        // Ce qui attendait le Wi-Fi part dès qu'il est là, ou que le réseau mobile est permis.
        val canResume = prefs.dataWaiting && (prefs.dataMobile || !dataUpdater.metered())
        if (!force && !canResume && now - prefs.dataCheckedAt < 20 * 3_600_000L) {
            scope.launch { if (withContext(Dispatchers.IO) { CarboData.hasUpdate(app) }) onDataReady() }
            return
        }
        dataJob = scope.launch {
            state.update { it.copy(dataBusy = true, dataProgress = null, dataNote = if (force) null else it.dataNote) }
            val last = state.value.dataLast
            val expiring = last == null || !last.isAfter(LocalDate.now(LOCAL_ZONE).plusDays(2))
            val outcome = withContext(Dispatchers.IO) { dataUpdater.check(force || prefs.dataMobile || expiring, ::onProgress) }
            if (outcome !is DataUpdater.Outcome.Failed) prefs.dataCheckedAt = System.currentTimeMillis()
            prefs.dataWaiting = outcome is DataUpdater.Outcome.WaitingWifi
            val note = when (outcome) {
                DataUpdater.Outcome.UpToDate -> tr("Horaires à jour", "Timetables up to date")
                DataUpdater.Outcome.Ready -> tr("Nouveaux horaires téléchargés", "New timetables downloaded")
                is DataUpdater.Outcome.WaitingWifi ->
                    tr("Nouveaux horaires disponibles (${outcome.size / 1_000_000} Mo) : téléchargement au prochain Wi-Fi", "New timetables available (${outcome.size / 1_000_000} MB): download on next Wi-Fi")
                is DataUpdater.Outcome.Failed -> tr("Vérification impossible : ${outcome.reason}", "Check failed: ${outcome.reason}")
            }
            state.update { it.copy(dataBusy = false, dataProgress = null, dataNote = note, dataCheckedAt = prefs.dataCheckedAt) }
            if (outcome is DataUpdater.Outcome.Ready) onDataReady()
        }
    }

    private fun onProgress(pct: Int) = state.update { it.copy(dataProgress = pct) }

    /**
     * Premier lancement d'une version sans paquet horaires (F-Droid) : télécharge celui
     * de la semaine puis ouvre le cœur. L'appui sur le bouton vaut accord sur réseau mobile.
     */
    fun downloadFirstData() {
        if (dataJob?.isActive == true || core != null) return
        dataJob = scope.launch {
            state.update { it.copy(dataBusy = true, dataProgress = null, dataNote = null) }
            val outcome = withContext(Dispatchers.IO) { dataUpdater.check(allowMetered = true, ::onProgress) }
            val ready = outcome is DataUpdater.Outcome.Ready
            // Les trains viennent en premier : si une région a manqué, l'app sert déjà, et le
            // reste se télécharge au lancement suivant (la vérification n'est pas notée faite).
            if (ready || withContext(Dispatchers.IO) { CarboData.hasUpdate(app) }) {
                if (ready) prefs.dataCheckedAt = System.currentTimeMillis()
                state.update { it.copy(dataProgress = null, dataInstalling = true) }
                load(null)
                state.update { it.copy(dataBusy = false, dataInstalling = false, dataNote = if (core == null) tr("Horaires illisibles : réessaie", "Unreadable timetables: please try again") else null) }
            } else {
                val why = (outcome as? DataUpdater.Outcome.Failed)?.reason ?: tr("aucun paquet pour cette version", "no package for this version")
                state.update { it.copy(dataBusy = false, dataProgress = null, dataNote = tr("Téléchargement impossible : $why", "Download failed: $why")) }
            }
        }
    }

    /** Fichiers relus depuis le lancement : une autre recherche sans résultat n'y changerait rien. */
    private var reread = false

    /**
     * Une recherche échoue ou ne trouve rien : les horaires sont peut-être abîmés sur le téléphone.
     * Ils sont relus en entier, une fois par lancement, et reconstruits au besoin ; la recherche
     * affichée est alors relancée.
     */
    fun checkIntact() {
        scope.launch {
            if (reread) return@launch
            reread = true
            if (!withContext(Dispatchers.IO) { CarboData.forgetIfDamaged(app) }) return@launch
            state.update { it.copy(error = tr("Horaires abîmés sur le téléphone : reconstruction en cours…", "Timetables damaged on the phone: rebuilding…")) }
            try {
                installNow()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                // L'ancien moteur ne répond plus : on repart de zéro.
                load(null)
            }
            // Sans effet si la recherche relancée a déjà le sien.
            state.update { if (it.error?.startsWith(tr("Horaires abîmés", "Timetables damaged")) == true) it.copy(error = null) else it }
        }
    }

    /** Installe tout de suite si rien n'est en cours, sinon au prochain retour à l'accueil. */
    fun onDataReady() {
        val s = state.value
        val idle = (s.screen == Screen.HOME || s.screen == Screen.PREFS) && !s.following
        if (idle) applyDataUpdate() else state.update { it.copy(dataPending = true) }
    }

    fun applyDataUpdate() {
        state.update { it.copy(dataInstalling = true) }
        scope.launch {
            try {
                installNow()
            } finally {
                state.update { it.copy(dataInstalling = false) }
            }
        }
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
                dataNote = if (kept) tr("Installation impossible : vérifie la place libre sur le téléphone", "Could not install: check the free space on the phone") else tr("Nouveaux horaires installés", "New timetables installed"),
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
        val boardAreas = before.board?.let { previous.stationAreas(it.station.idx) }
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
            // La gare a changé de numéro ; disparue, retour à la recherche.
            Screen.BOARD -> boardAreas?.let(find)?.let { station(it) }.let {
                if (it != null) board.open(it) else open(Screen.SEARCH)
                search.refreshSuggestions()
            }
            else -> {}
        }
    }

    fun setDataMobile(on: Boolean) {
        prefs.dataMobile = on
        state.update { it.copy(dataMobile = on) }
        if (on) {
            checkData(force = false)
            map.check()
        }
    }
}
