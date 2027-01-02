package io.github.chatcarbo.carbogo

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.chatcarbo.carbogo.core.LegInfo
import io.github.chatcarbo.carbogo.core.NextRideInfo
import io.github.chatcarbo.carbogo.core.PlanInfo
import io.github.chatcarbo.carbogo.core.StationInfo
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Point d'entrée des écrans : un état, et des actions confiées chacune à une partie
 * (recherche, choix, suivi, temps réel, horaires, CO₂). Le code est dans ces parties,
 * reliées par [PlannerContext].
 */
class PlannerViewModel(app: Application) : AndroidViewModel(app) {
    private val ctx = PlannerContext(app, viewModelScope)
    private val data = ctx.data
    private val regions = ctx.regions
    private val map = ctx.map
    private val position = ctx.position
    private val search = ctx.search
    private val choices = ctx.choices
    private val follow = ctx.follow
    private val live = ctx.live
    private val records = ctx.records

    val state: StateFlow<PlannerState> = ctx.state

    init {
        if (BuildConfig.ESSAI) {
            Measures.startCounting()
            Measures.recordCrashes(app)
        }
        Territory.restore(ctx.prefs.zone)
        // L'heure affichée suit le départ dès qu'il est choisi, avant la recherche.
        viewModelScope.launch {
            state.map { s ->
                when (val f = s.from) {
                    is Endpoint.At -> GeoPoint(f.station.lat, f.station.lon)
                    is Endpoint.Place -> GeoPoint(f.address.lat, f.address.lon)
                    else -> s.location
                }
            }.distinctUntilChanged().collect { it?.let(ctx::departFrom) }
        }
        viewModelScope.launch { data.start() }
        viewModelScope.launch { map.start() }
        viewModelScope.launch { ctx.rain.start() }
        viewModelScope.launch { ctx.reminders.start() }
        // « Arrêter » dans la notification de guidage.
        viewModelScope.launch {
            var seen = GuideNotes.stopRequests.value
            GuideNotes.stopRequests.collect { n ->
                if (n != seen) {
                    seen = n
                    follow.stopFollowing()
                }
            }
        }
    }

    /** Appelé par l'activité : le temps réel ne tourne qu'au premier plan. */
    fun setForeground(on: Boolean) {
        live.setForeground(on)
        position.setForeground(on)
        if (on) ctx.board.start() else ctx.board.stop()
        if (on) {
            data.checkData(force = false)
            map.check()
        }
    }

    override fun onCleared() {
        follow.stopFollowing()
        map.stop()
        super.onCleared()
    }

    fun station(idx: UInt?): StationInfo? = ctx.station(idx)

    fun nowMinutes(): Int = minuteOfDay()

    /** Heure qu'il est, dans le repère du trajet affiché ; -1 si le trajet est pour un autre jour. */
    fun tripNow(s: PlannerState): Int = when {
        s.following -> follow.tripMinutes()
        s.dayOffset == 0 -> nowMinutes()
        else -> -1
    }

    fun minutesUntil(depart: Int): Int = depart - nowMinutes()

    // ---------------------------------------------------------------- navigation

    fun open(screen: Screen) = ctx.state.update { it.copy(screen = screen) }

    /** Retour arrière ; renvoie false si l'on est déjà à l'accueil. */
    fun back(): Boolean {
        val s = ctx.state.value
        if (s.screen == Screen.BOARD) {
            // La saisie et ses propositions sont encore là : on reprend la recherche où elle en était.
            ctx.board.stop()
            ctx.state.update { it.copy(screen = Screen.SEARCH, board = null) }
            return true
        }
        val target = when (s.screen) {
            Screen.HOME -> return false
            Screen.SEARCH, Screen.BOARD -> Screen.HOME
            Screen.RESULTS -> Screen.SEARCH
            Screen.DETAIL -> {
                follow.stopFollowing()
                Screen.RESULTS
            }
            Screen.CO2 -> Screen.HOME
            Screen.PETS, Screen.ACHIEVEMENTS, Screen.VISITED -> Screen.CO2
            Screen.TRAFFIC -> if (s.plans.isNotEmpty()) Screen.RESULTS else Screen.HOME
            Screen.PREFS -> if (s.plans.isNotEmpty()) Screen.RESULTS else Screen.HOME
            Screen.PICK -> Screen.SEARCH
            Screen.SETTINGS -> if (s.plans.isNotEmpty()) Screen.RESULTS else Screen.HOME
        }
        ctx.state.update {
            it.copy(screen = target, editing = null, suggestions = emptyList(), addresses = emptyList(), regionStops = emptyList(), pickField = null)
        }
        if (target == Screen.HOME && s.dataPending) data.onDataReady()
        if (target == Screen.RESULTS && search.paceChanged()) search.plan()
        return true
    }

    /** Panneau des résultats : true agrandi, false réduit, null bascule. */
    fun setResultsExpanded(expanded: Boolean?) = ctx.state.update { it.copy(resultsExpanded = expanded ?: !it.resultsExpanded) }

    // ---------------------------------------------------------------- position

    fun onLocationPermission(granted: Boolean) = position.onLocationPermission(granted)
    fun locationAllowed() = position.locationAllowed()

    // ---------------------------------------------------------------- recherche

    fun choose(s: StationInfo) = search.choose(s)
    fun chooseAddress(a: Address) = search.chooseAddress(a)
    fun chooseRegionStop(s: RegionStop) = search.chooseRegionStop(s)
    fun chooseHere(field: Field) = search.chooseHere(field)
    fun chooseSort(mode: SortMode) = search.chooseSort(mode)
    fun clearAll() = search.clearAll()
    fun edit(field: Field, text: String) = search.edit(field, text)
    fun focus(field: Field) = search.focus(field)
    fun goTo(s: StationInfo) = search.goTo(s)
    fun goTo(p: FavPlace) = search.goTo(p)
    fun isBlocked(plan: PlanInfo): Boolean = search.isBlocked(plan)
    suspend fun nextRides(leg: LegInfo): List<NextRideInfo> = search.nextRides(leg)
    fun openTrip(t: FavTrip) = search.openTrip(t)
    fun plan() = search.plan()
    fun openBoard(s: StationInfo) = ctx.board.open(s)
    fun reopenSearch() = search.reopenSearch()
    fun resetTime() = search.resetTime()
    fun select(i: Int) = search.select(i)
    fun selectBike() = search.selectBike()
    fun selectSober(k: Int) = search.selectSober(k)
    fun selectVelib() = search.selectVelib()
    fun selectWalk() = search.selectWalk()
    fun setArriveBy(arriveBy: Boolean) = search.setArriveBy(arriveBy)
    fun setWhen(dayOffset: Int, minutes: Int) = search.setWhen(dayOffset, minutes)
    fun setWhen(dayOffset: Int, minutes: Int, arriveBy: Boolean) = search.setWhen(dayOffset, minutes, arriveBy)
    fun showOnMap(i: Int) = search.showOnMap(i)
    fun showNextTrip() = search.showNextTrip()
    fun shareText(): String? = search.shareText()
    fun shiftTime(deltaMinutes: Int) = search.shiftTime(deltaMinutes)
    fun startSearch(field: Field = Field.TO) = search.startSearch(field)
    fun swap() = search.swap()
    fun tabs(s: PlannerState = state.value): ResultTabs = search.tabs(s)

    // ---------------------------------------------------------------- favoris, à éviter, choix sur la carte

    fun addPlace(label: String, station: UInt) = choices.addPlace(label, station)
    fun avoidLineAndReplan(line: UInt) = choices.avoidLineAndReplan(line)
    fun avoidStationAndReplan(station: UInt) = choices.avoidStationAndReplan(station)
    fun clearPick() = choices.clearPick()
    fun closeSettings() = choices.closeSettings()
    fun confirmPick() = choices.confirmPick()
    fun currentTrip(): FavTrip? = choices.currentTrip()
    fun dropLineAvoid(line: UInt) = choices.dropLineAvoid(line)
    fun dropStationAvoid(station: UInt) = choices.dropStationAvoid(station)
    fun isFavorite(station: UInt) = choices.isFavorite(station)
    fun keepAvoids() = choices.keepAvoids()
    fun pickPoint(p: GeoPoint) = choices.pickPoint(p)
    fun removePlace(p: FavPlace) = choices.removePlace(p)
    fun removeTrip(t: FavTrip) = choices.removeTrip(t)
    fun searchAvoid(text: String) = choices.searchAvoid(text)
    fun startPick(field: Field) = choices.startPick(field)
    fun toggleCurrentTrip() = choices.toggleCurrentTrip()
    fun toggleSteps() = choices.toggleSteps()
    fun toggleLine(line: UInt) = choices.toggleLine(line)
    fun toggleMode(mode: UInt) = choices.toggleMode(mode)
    fun togglePickStation(idx: UInt) = choices.togglePickStation(idx)
    fun toggleStation(station: UInt) = choices.toggleStation(station)

    // ---------------------------------------------------------------- suivi du trajet

    fun arrivalName(): String = follow.arrivalName()
    fun confirmReroute() = follow.confirmReroute()
    fun dismissArrival() = follow.dismissArrival()
    fun dismissOffRoute() = follow.dismissOffRoute()
    fun alreadyThere(): Int? = follow.alreadyThere()
    fun setGuideExpanded(expanded: Boolean?) = follow.setGuideExpanded(expanded)
    fun shouldAskBattery(): Boolean = follow.shouldAskBattery()
    fun startFollowing() = follow.startFollowing()
    fun stopFollowing() = follow.stopFollowing()
    fun toggleGuideExpanded() = follow.toggleGuideExpanded()

    // ---------------------------------------------------------------- rappels de départ

    /** [s] en paramètre : l'écran se redessine quand le rappel change. */
    fun reminder(s: PlannerState): Reminder? = ctx.reminders.current(s)
    fun reminderLeads(s: PlannerState): List<Int> = ctx.reminders.leads(s)
    fun setReminder(lead: Int) = ctx.reminders.set(lead)
    fun removeReminder(r: Reminder) = ctx.reminders.remove(r)
    fun openReminder(r: Reminder) = ctx.reminders.open(r.json().toString())

    // ---------------------------------------------------------------- temps réel et info trafic

    fun openTraffic() = live.openTraffic()
    fun refreshTraffic(force: Boolean = false) = live.refreshTraffic(force)
    /** Info trafic lue par ailleurs (tests). */
    internal fun applyTraffic(t: Traffic?) = live.applyTraffic(t)
    fun setPersonalKey(key: String?) = live.setPersonalKey(key)
    fun setRegionalLive(on: Boolean) = live.setRegionalLive(on)
    fun setRain(on: Boolean) = ctx.rain.setRain(on)
    fun setWalkPace(pace: WalkPace) = choices.setWalkPace(pace)

    // ---------------------------------------------------------------- horaires, régions, carte hors ligne

    fun addAllRegions() = regions.addAll()
    fun clearRegions() = regions.clear()
    fun addRegions() = regions.retry()
    fun applyDataUpdate() = data.applyDataUpdate()
    fun checkData(force: Boolean) = data.checkData(force)
    fun downloadFirstData() = data.downloadFirstData()
    fun skipFirstUpdate() = data.skipFirstUpdate()
    fun setDataMobile(on: Boolean) = data.setDataMobile(on)
    fun setOfflineMap(on: Boolean) = map.setOfflineMap(on)
    fun chooseMaps(auto: Boolean, regions: Set<String>, regionalLive: Boolean) {
        live.setRegionalLive(regionalLive)
        map.choose(auto, regions)
    }
    fun addMapRegion(id: String) = map.addRegion(id)
    fun removeMapRegion(id: String) = map.removeRegion(id)
    fun postponeOfflineMap() = map.postponeChoice()

    // ---------------------------------------------------------------- CO₂, succès, sauvegarde

    fun exportData(uri: Uri) = records.exportData(uri)
    fun importData(uri: Uri) = records.importData(uri)
    fun openAchievements() = records.openAchievements()
    fun openCo2() = records.openCo2()
    fun openFromNotification(target: String?) = records.openFromNotification(target)
    fun openPets() = records.openPets()
    fun clearVisited() = records.clearVisited()
    fun resetCo2() = records.resetCo2()
    fun setAchievementNotif(on: Boolean) = records.setAchievementNotif(on)
    fun setCo2YearView(year: Boolean) = records.setCo2YearView(year)
    fun setBikeKind(kind: BikeKind) = search.setBikeKind(kind)

    fun setCowUnit(on: Boolean) = records.setCowUnit(on)

    /** Langue choisie dans les réglages (voir [Lang]). */
    fun setLang(choice: LangChoice) {
        ctx.prefs.lang = choice
        ctx.state.update { it.copy(lang = choice) }
        if (Lang.apply(getApplication())) languageChanged()
    }

    /**
     * La langue vient de changer. Les écrans se redessinent seuls ; restent les textes déjà écrits
     * dans l'état : « Ma position », les notes, et les lignes interrompues des trajets et du trafic.
     */
    fun languageChanged() {
        ctx.state.update {
            it.copy(
                fromText = if (it.from == Endpoint.Here) HERE_LABEL else it.fromText,
                toText = if (it.to == Endpoint.Here) HERE_LABEL else it.toText,
                dataNote = null, offlineNote = null, backupNote = null, followNote = null, error = null,
            )
        }
        live.applyTraffic(state.value.traffic)
        val s = state.value
        if (s.plans.isNotEmpty() && !s.following) {
            search.plan()
            // La recherche refaite ne change pas d'écran.
            ctx.state.update { it.copy(screen = s.screen) }
        }
        if (s.following) follow.updateGuide()
    }

    companion object {
        val HERE_LABEL: String get() = tr("Ma position", "My location")
        const val WALK_SELECTED = -1

        /** Message du suivi tant qu'aucune position n'est arrivée depuis « Y aller ». */
        val WAITING_GPS: String get() = tr("En attente du GPS…", "Waiting for GPS…")

        const val BIKE_SELECTED = -2
        const val VELIB_SELECTED = -3
        /** Trajets mixtes de Sobre : -100 pour le premier, -101 pour le deuxième… */
        const val SOBER_SELECTED = -100
        /** Le paquet horaires couvre 14 jours : aujourd'hui et les 13 suivants. */
        const val MAX_DAYS_AHEAD = 13

        /**
         * Heure proposée à l'ouverture du sélecteur : l'heure choisie si elle est encore
         * à venir, sinon l'heure du moment (calculée au toucher, pas à l'affichage).
         */
        fun pickerStart(minutes: Int?, dayOffset: Int, now: Int): Int =
            minutes?.takeIf { dayOffset > 0 || it > now } ?: now
    }
}
