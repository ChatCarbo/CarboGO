package io.github.chatcarbo.carbogo

import io.github.chatcarbo.carbogo.core.PlanInfo
import io.github.chatcarbo.carbogo.ui.lineLabel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate

/** Rappels de départ : les demander pour le trajet affiché, et le rouvrir depuis la notification. */
internal class RemindersPart(ctx: PlannerContext) : PlannerPart(ctx) {
    /** Suit la liste gardée par [Reminders], que l'alarme change aussi. */
    suspend fun start() {
        // L'autorisation des heures exactes a pu être retirée, ce qui efface l'alarme sans prévenir.
        Reminders.sync(app)
        Reminders.list.collect { all -> state.update { it.copy(reminders = all) } }
    }

    private fun day(s: PlannerState): LocalDate = LocalDate.now(LOCAL_ZONE).plusDays(s.dayOffset.toLong())

    /** Avances encore possibles pour le trajet choisi ; vide s'il est parti ou déjà suivi. */
    fun leads(s: PlannerState): List<Int> {
        val plan = s.selectedPlan ?: return emptyList()
        if (s.following) return emptyList()
        return Reminder.leads(plan, Reminder.instant(day(s), plan.depart.toInt(), LOCAL_ZONE), System.currentTimeMillis())
    }

    /** Rappel déjà demandé pour le trajet choisi. */
    fun current(s: PlannerState = state.value): Reminder? {
        val key = build(s, 0)?.key ?: return null
        return s.reminders.firstOrNull { it.key == key }
    }

    fun set(lead: Int) {
        build(state.value, lead)?.let { Reminders.set(app, it) }
    }

    fun remove(r: Reminder) = Reminders.remove(app, r.key)

    private fun build(s: PlannerState, lead: Int): Reminder? {
        val plan: PlanInfo = s.selectedPlan ?: return null
        val to = s.to?.let(::place) ?: return null
        val from = s.from?.let(::place)
        return Reminder.of(plan, day(s), LOCAL_ZONE, lead, from, to, { station(it)?.name }) { i -> i?.let { s.lines[it] }?.let(::lineLabel) ?: tr("Ligne", "Line") }
    }

    private fun place(e: Endpoint): ReminderPlace? = when (e) {
        Endpoint.Here -> null
        is Endpoint.At -> ReminderPlace(e.station.label, e.station.lat, e.station.lon, core?.stationAreas(e.station.idx).orEmpty())
        is Endpoint.Place -> ReminderPlace(e.address.label, e.address.lat, e.address.lon)
    }

    private fun endpoint(p: ReminderPlace): Endpoint =
        p.areas.takeIf { it.isNotEmpty() }?.let { core?.stationsForAreas(it)?.firstOrNull() }?.let(::station)?.let { Endpoint.At(it) }
            ?: Endpoint.Place(Address(p.label, "", p.lat, p.lon))

    /** Notification touchée : le même trajet, cherché de nouveau pour avoir les retards. */
    fun open(json: String) {
        val r = Reminder.parse(json) ?: return
        // Un guidage en cours passe avant.
        if (state.value.following) return
        search.whenOpen {
            val from = r.from?.let(::endpoint) ?: Endpoint.Here
            val to = endpoint(r.to)
            search.endpointPoint(from)?.let(::departFrom)
            // Parti depuis : les prochains départs.
            val late = System.currentTimeMillis() > r.departAt
            state.update {
                it.copy(
                    from = from,
                    fromText = r.from?.label ?: PlannerViewModel.HERE_LABEL,
                    to = to,
                    toText = r.to.label,
                    fromStations = emptySet(),
                    toStations = emptySet(),
                    arriveBy = false,
                    minutes = if (late) null else r.minute,
                    dayOffset = if (late) 0 else (r.day - LocalDate.now(LOCAL_ZONE).toEpochDay()).toInt().coerceIn(0, PlannerViewModel.MAX_DAYS_AHEAD),
                )
            }
            if (from != Endpoint.Here || state.value.location != null || !position.locationAllowed()) return@whenOpen search.plan()
            // App rouverte par la notification : la position n'arrive qu'après quelques secondes.
            state.update { it.copy(screen = Screen.SEARCH, editing = null) }
            scope.launch {
                withTimeoutOrNull(WAIT_POSITION_MS) { state.first { it.location != null } }
                val s = state.value
                if (s.screen == Screen.SEARCH && s.from == from && s.to == to) search.plan()
            }
        }
    }

    private companion object {
        const val WAIT_POSITION_MS = 15_000L
    }
}
