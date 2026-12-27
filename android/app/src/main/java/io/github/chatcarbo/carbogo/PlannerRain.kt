package io.github.chatcarbo.carbogo

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

/** Pluie probable sur les trajets affichés, demandée après la recherche sans la retarder. */
internal class RainPart(ctx: PlannerContext) : PlannerPart(ctx) {
    private val rain = Rain()

    init {
        state.update { it.copy(rainOn = prefs.rain) }
    }

    /** Suit les trajets trouvés ; une même liste de secteurs n'est demandée qu'une fois par demi-heure ([Rain]). */
    suspend fun start() {
        state.map(::wanted).distinctUntilChanged().collectLatest { cells ->
            // La marche, puis les trajets, puis les trajets mixtes arrivent en quelques instants : une demande pour tous.
            if (cells.isNotEmpty()) delay(500)
            val found = if (cells.isEmpty()) emptyMap() else withContext(Dispatchers.IO) { rain.at(cells) }
            state.update { it.copy(rain = found) }
        }
    }

    private fun wanted(s: PlannerState): Set<RainCell> {
        if (!s.rainOn || s.dayOffset > Rain.MAX_DAY_OFFSET) return emptySet()
        return rainCells(s.plans + s.soberPlans + listOfNotNull(s.tiles?.walk, s.tiles?.bike, s.tiles?.velib?.plan))
    }

    fun setRain(on: Boolean) {
        prefs.rain = on
        state.update { it.copy(rainOn = on) }
    }
}
