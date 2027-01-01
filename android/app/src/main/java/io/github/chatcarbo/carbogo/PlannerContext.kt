package io.github.chatcarbo.carbogo

import android.app.Application
import io.github.chatcarbo.carbogo.PlannerViewModel.Companion.HERE_LABEL
import io.github.chatcarbo.carbogo.core.CarboGo
import io.github.chatcarbo.carbogo.core.StationInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/** Minute de la journée, à Paris. */
fun minuteOfDay(): Int = LocalTime.now(LOCAL_ZONE).let { it.hour * 60 + it.minute }

/**
 * Minutes écoulées depuis minuit du jour [epochDay], comme les heures d'un trajet de ce jour-là :
 * 1445 à 0 h 05 le lendemain, négatif la veille.
 */
fun minutesSince(epochDay: Long, now: LocalDateTime = LocalDateTime.now(LOCAL_ZONE)): Int =
    ((now.toLocalDate().toEpochDay() - epochDay) * 1440).toInt() + now.hour * 60 + now.minute

/**
 * Ce que partagent les parties de [PlannerViewModel] : l'état affiché, les réglages, le moteur
 * en service, et les autres parties.
 */
internal class PlannerContext(val app: Application, val scope: CoroutineScope) {
    val prefs = Prefs(app).also { it.migrateDefaults() }
    val ledger = Co2Ledger(app)
    val visited = VisitedLog(app)

    init {
        Lang.apply(app)
        CarboData.watchCrashes(app)
    }

    val state = MutableStateFlow(
        PlannerState(
            lang = prefs.lang,
            avoidModes = prefs.avoidModes,
            avoidLines = prefs.avoidLines,
            avoidStations = prefs.avoidStations,
            places = prefs.places,
            trips = prefs.trips,
            sort = sortModeOf(prefs.sort) ?: SortMode.RAPIDE,
            cowUnit = prefs.cowUnit,
            walkPace = prefs.walkPace,
            avoidSteps = prefs.avoidSteps,
            bikeKind = prefs.bikeKind,
            achievementNotif = prefs.achievementNotif,
            opensFast = CarboData.opensFast(app),
        ),
    )

    /** Moteur de recherche ; en changer vide le cache des gares, dont les numéros ont pu changer. */
    var core: CarboGo? = null
        set(value) {
            field = value
            stationCache = HashMap()
        }
    private var stationCache = HashMap<UInt, StationInfo>()

    val data = DataPart(this)
    val regions = RegionsPart(this)
    val map = MapPart(this)
    val position = PositionPart(this)
    val search = SearchPart(this)
    val choices = ChoicesPart(this)
    val follow = FollowPart(this)
    val live = LivePart(this)
    val records = RecordsPart(this)
    val rain = RainPart(this)
    val board = BoardPart(this)
    val reminders = RemindersPart(this)

    /** L'app passe à l'heure du lieu de départ. */
    fun departFrom(p: GeoPoint) {
        if (Territory.follow(p)) prefs.zone = Territory.zone.id
    }

    fun station(idx: UInt?): StationInfo? {
        idx ?: return null
        return stationCache[idx] ?: core?.station(idx)?.also { stationCache[idx] = it }
    }
}

/** Une partie de [PlannerViewModel] : raccourcis vers le contexte commun. */
internal abstract class PlannerPart(private val ctx: PlannerContext) {
    protected val app get() = ctx.app
    protected val scope get() = ctx.scope
    protected val prefs get() = ctx.prefs
    protected val ledger get() = ctx.ledger
    protected val visited get() = ctx.visited
    protected val state get() = ctx.state
    protected var core by ctx::core

    // Lues au moment de l'appel : les parties se créent l'une après l'autre.
    protected val data get() = ctx.data
    protected val regions get() = ctx.regions
    protected val map get() = ctx.map
    protected val position get() = ctx.position
    protected val search get() = ctx.search
    protected val choices get() = ctx.choices
    protected val follow get() = ctx.follow
    protected val live get() = ctx.live
    protected val board get() = ctx.board
    protected val reminders get() = ctx.reminders

    protected fun station(idx: UInt?): StationInfo? = ctx.station(idx)

    protected fun departFrom(p: GeoPoint) = ctx.departFrom(p)

    protected fun open(screen: Screen) = state.update { it.copy(screen = screen) }

    protected fun endpointLabel(e: Endpoint?, station: UInt?): String = when (e) {
        is Endpoint.At -> e.station.label
        is Endpoint.Place -> e.address.label
        else -> station(station)?.label ?: HERE_LABEL
    }

    protected fun today(): UInt = LocalDate.now(LOCAL_ZONE).toEpochDay().toUInt()

    protected fun nowMinutes(): Int = minuteOfDay()
}
