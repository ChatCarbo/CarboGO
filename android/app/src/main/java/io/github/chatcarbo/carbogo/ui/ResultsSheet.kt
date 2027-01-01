@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
package io.github.chatcarbo.carbogo.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.chatcarbo.carbogo.BikeKind
import io.github.chatcarbo.carbogo.Endpoint
import io.github.chatcarbo.carbogo.Fares
import io.github.chatcarbo.carbogo.LOCAL_ZONE
import io.github.chatcarbo.carbogo.NEXT_TRIP_DAYS
import io.github.chatcarbo.carbogo.PlannerState
import io.github.chatcarbo.carbogo.PlannerViewModel
import io.github.chatcarbo.carbogo.RegionAdd
import io.github.chatcarbo.carbogo.ResultTabs
import io.github.chatcarbo.carbogo.SOFT_MAX_MIN
import io.github.chatcarbo.carbogo.SortMode
import io.github.chatcarbo.carbogo.Steps
import io.github.chatcarbo.carbogo.VelibTrip
import io.github.chatcarbo.carbogo.bikeMinutes
import io.github.chatcarbo.carbogo.core.PlanInfo
import io.github.chatcarbo.carbogo.duration
import io.github.chatcarbo.carbogo.endedNote
import io.github.chatcarbo.carbogo.soberExtras
import io.github.chatcarbo.carbogo.trainWithoutMetro
import io.github.chatcarbo.carbogo.tripRows
import io.github.chatcarbo.carbogo.walkMinutes
import io.github.chatcarbo.carbogo.shortDate
import io.github.chatcarbo.carbogo.tr

/** Aucun trajet : on dit pourquoi, et on propose le premier possible. */
@Composable
private fun NoTrip(s: PlannerState, vm: PlannerViewModel) {
    val next = s.nextTrip
    val trains = s.lines.values.any { it.mode == io.github.chatcarbo.carbogo.MODE_TGV }
    Hint(
        when {
            s.arriveBy -> tr("Aucun trajet n'arrive à temps.", "No trip arrives in time.")
            next != null || s.searchingNext -> tr("Plus aucun trajet à cette heure.", "No more trips at this time.")
            else -> tr("Aucun trajet trouvé à cette heure, ni les jours suivants.", "No trip found at this time or on the following days.")
        } + if (trains) tr(" CarboGO cherche avec les trains, TGV compris, et les cars.", " CarboGO searches trains, including TGV, and coaches.") else "",
        Modifier.padding(top = 12.dp),
    )
    if (s.avoidSteps && s.knowsSteps) Hint(Steps.NO_TRIP, Modifier.padding(top = 8.dp))
    when {
        s.searchingNext -> Hint(tr("Recherche du prochain départ…", "Looking for the next departure…"), Modifier.padding(vertical = 8.dp))
        next != null -> {
            val today = java.time.LocalDate.now(LOCAL_ZONE)
            val day = dayLabel(next.dayOffset, today.plusDays(next.dayOffset.toLong()))
            val arriveDay = if (next.arriveDayOffset == next.dayOffset) "" else " (" + dayLabel(next.arriveDayOffset, today.plusDays(next.arriveDayOffset.toLong())).lowercase() + ")"
            Hint(
                tr("Prochain trajet : $day, départ ${formatTime(next.depart.toUInt())}, arrivée ${formatTime(next.arrive.toUInt())}$arriveDay.", "Next trip: $day, leave ${formatTime(next.depart.toUInt())}, arrive ${formatTime(next.arrive.toUInt())}$arriveDay."),
                Modifier.padding(top = 8.dp),
            )
            Button(onClick = { vm.showNextTrip() }, modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp)) { Text(tr("Voir ce trajet", "Show this trip")) }
        }
    }
}

/** En-tête des résultats : trajet, heure et onglets. Il défile avec la liste (INS-09). */
@Composable
private fun ResultsHeader(s: PlannerState, vm: PlannerViewModel, tabs: ResultTabs, shown: SortMode) {
    Text(
        tripTitle(s.from, s.to),
        fontSize = 18.sp,
        fontWeight = FontWeight.Bold,
        color = Navy,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
    var choosing by remember { mutableStateOf(false) }
    Row(
        Modifier.padding(vertical = 6.dp).clip(RoundedCornerShape(12.dp)).background(Mist)
            .clickable(onClickLabel = tr("Changer l'heure", "Change the time")) { choosing = true }
            .heightIn(min = 44.dp).padding(start = 14.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(whenLabel(s), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Forest)
        Icon(Icons.Filled.KeyboardArrowDown, null, tint = Forest)
    }
    if (choosing) WhenPanel(s, vm) { choosing = false }
    // Onglets : Rapide, Confort seulement s'il diffère de Rapide, Écolo.
    Row(Modifier.fillMaxWidth().padding(bottom = 2.dp)) {
        SortMode.entries.filter { it != SortMode.CONFORT || tabs.confort.isNotEmpty() }
            .forEach { m -> ModeTab(m, shown == m, Modifier.weight(1f)) { vm.chooseSort(m) } }
    }
    RegionBanner(s.regionAdd, vm::addRegions, Modifier.padding(vertical = 8.dp))
    AvoidRecall(s, vm)
    LiveOutage(s)
    if (s.cancelledAvoided) Hint(tr("Un départ supprimé par le réseau a été écarté des trajets.", "A departure cancelled by the network has been left out of the trips."), Modifier.padding(top = 8.dp))
    AvoidedCuts(s)
    s.error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp) }
    // Sans trajet ni prochain départ, la recherche a aussi essayé les jours suivants.
    val nothing = s.plans.isEmpty() && s.nextTrip == null && !s.searching && !s.searchingNext
    val ended = endedNote(s.endedTrip, java.time.LocalDate.now(LOCAL_ZONE).plusDays(s.dayOffset.toLong() + if (nothing) NEXT_TRIP_DAYS else 0))
    ended?.let { Hint(it, Modifier.padding(top = 8.dp)) }
    when {
        s.searching && s.plans.isEmpty() -> Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Forest) }
        // Le réseau arrêté explique déjà pourquoi il n'y a rien.
        s.plans.isEmpty() && !s.searching && s.error == null && !(nothing && ended != null) && shown != SortMode.ECOLO &&
            // Pas de « Aucun trajet » tant que les horaires de la région arrivent.
            s.regionAdd?.status != RegionAdd.Status.BUSY -> NoTrip(s, vm)
    }
}

@Composable
fun ColumnScope.ResultsSheet(s: PlannerState, vm: PlannerViewModel) {
    val at = s.minutes ?: vm.nowMinutes()
    val tabs = remember(s.plans, s.lineAlerts, s.arriveBy, at) { vm.tabs(s) }
    // Confort disparu (rien de plus confortable) : on montre Rapide.
    val shown = if (s.sort == SortMode.CONFORT && tabs.confort.isEmpty()) SortMode.RAPIDE else s.sort
    val groups = when (shown) {
        SortMode.RAPIDE -> tabs.rapide
        SortMode.CONFORT -> tabs.confort
        SortMode.ECOLO -> emptyList()
    }
    // Changer d'onglet, ou un nouvel ordre (ligne interrompue connue après coup,
    // contournement ajouté), remonte en haut : sinon la liste restait calée sur
    // l'ancienne première carte, et un trajet passé à la fin semblait en tête
    // (retour du 18/12, bus 277 « trafic interrompu »).
    val listState = rememberLazyListState()
    val rows = remember(groups, s.arriveBy, s.lineAlerts, s.lines) {
        tripRows(groups, s.arriveBy, vm::isBlocked) { shown == SortMode.RAPIDE && trainWithoutMetro(it, s.lines) }
    }
    val order = rows.map { it.index }
    LaunchedEffect(shown, order) { listState.scrollToItem(0) }
    val ecolo = shown == SortMode.ECOLO
    // Écolo : marche, vélo et Vélib (jusqu'à 1 h 30), puis vélo ou marche jusqu'aux transports.
    val noStart = ecolo && io.github.chatcarbo.carbogo.ecoloNeedsStart(
        fromIsHere = s.from == io.github.chatcarbo.carbogo.Endpoint.Here,
        hasLocation = s.location != null,
        tilesKnown = s.tiles != null,
        searching = s.searching,
    )
    val soft = s.tiles?.takeIf { ecolo && !noStart }?.let { t ->
        listOfNotNull(
            t.walk?.let { SoftTrip(tr("À pied", "On foot"), CarboIcons.Walk, it, null, PlannerViewModel.WALK_SELECTED, vm::selectWalk) },
            t.bike?.let { SoftTrip(tr("Vélo", "Bike"), CarboIcons.Bike, it, null, PlannerViewModel.BIKE_SELECTED, vm::selectBike) },
            t.velib?.let { v -> SoftTrip(v.service.label, CarboIcons.Bike, v.plan, bikesNote(v), PlannerViewModel.VELIB_SELECTED, vm::selectVelib) },
        ).filter { duration(it.plan) <= SOFT_MAX_MIN }.sortedBy { duration(it.plan) }
    }.orEmpty()
    val extras = if (ecolo) soberExtras(s.soberPlans, s.plans) else emptyList()
    // La carte suit la première carte de la liste : après une recherche, un changement d'onglet ou d'ordre.
    val head = order.firstOrNull() ?: soft.firstOrNull()?.selection ?: extras.firstOrNull()?.let { PlannerViewModel.SOBER_SELECTED - it.index }
    LaunchedEffect(head, s.selected) { if (head != null) vm.showOnMap(head) }
    // Tout le panneau défile, en-tête compris (INS-09) : les cartes ne sont plus
    // coincées sous un bloc fixe quand la police est grande ou les évitements nombreux.
    LazyColumn(Modifier.weight(1f), state = listState) {
        item(key = "entete") { Column { ResultsHeader(s, vm, tabs, shown) } }
        if (ecolo) {
            if (noStart) item(key = "ecolo-sans-depart") { NoStartCard(s.hasLocationPermission) }
            s.tiles?.takeIf { !noStart }?.let { t ->
                itemsIndexed(soft, key = { _, it -> "ecolo-" + it.label }) { i, it ->
                    TripLine(it.plan, main = i == 0, detail = it.note, notice = rainNotice(it.plan, s), onClick = it.open) {
                        Icon(it.icon, null, tint = Forest, modifier = Modifier.size(22.dp))
                        Text(it.label, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Ink)
                    }
                }
                val service = t.bikeShare
                if (t.velib == null && service != null) {
                    item(key = "ecolo-velib") {
                        Hint(
                            service.label + when {
                                t.velibOtherKind -> tr(" : pas de vélo ${s.bikeKind.label.lowercase()} à proximité.", ": no ${s.bikeKind.label.lowercase()} bike nearby.")
                                t.velibChecked -> tr(" : pas de station proche.", ": no station nearby.")
                                else -> tr(" : recherche des stations…", ": looking for stations…")
                            },
                        )
                    }
                }
            }
            items(extras, key = { "ecolo-mixte-${it.index}" }) { (k, plan) ->
                val bike = bikeMinutes(plan)
                TripLine(
                    plan,
                    main = false,
                    detail = if (bike > 0) tr("$bike min de vélo", "$bike min by bike") else tr("${walkMinutes(plan)} min à pied", "${walkMinutes(plan)} min walk"),
                    notice = tripNotices(plan, s, vm::station).firstOrNull(),
                    fares = faresLabel(Fares.of(plan, s.lines, vm::station)),
                    onClick = { vm.selectSober(k) },
                ) {
                    Icon(if (bike > 0) CarboIcons.Bike else CarboIcons.Walk, if (bike > 0) tr("Vélo, puis", "Cycle, then") else tr("À pied, puis", "Walk, then"), tint = Forest, modifier = Modifier.size(22.dp))
                    rideLines(plan, s.lines).forEach { LineBadge(it) }
                }
            }
        }
        // Un cadre par trajet ; ceux qui empruntent une ligne interrompue passent à la fin.
        itemsIndexed(rows, key = { _, it -> it.index }) { at, (i, plan) ->
            TripLine(
                plan,
                main = at == 0 && !vm.isBlocked(plan),
                detail = transfersLabel(plan.transfers).lowercase() + if (shown == SortMode.CONFORT) walkMinutes(plan).let { if (it > 0) tr(" · $it min à pied", " · $it min walk") else tr(" · sans marche", " · no walking") } else "",
                notice = tripNotices(plan, s, vm::station, s.detours[i]).firstOrNull(),
                fares = faresLabel(Fares.of(plan, s.lines, vm::station)),
                onClick = { vm.select(i) },
            ) {
                rideLines(plan, s.lines).forEach { LineBadge(it) }
                if (i == tabs.greenest) Icon(CarboIcons.Leaf, tr("Le moins de CO₂", "Least CO₂"), tint = Forest, modifier = Modifier.size(16.dp))
            }
        }
    }
}

/** « 3 vélos », ou « 3 vélos électriques » quand le type est choisi ou qu'il ne reste que ceux-là. */
internal fun bikesNote(v: VelibTrip): String? = v.fromStatus?.count(v.kind)?.let { n ->
    val s = if (n > 1) "s" else ""
    when {
        v.electric -> tr("$n vélo$s électrique$s", "$n electric bike$s")
        v.kind == BikeKind.MECHANICAL -> tr("$n vélo$s mécanique$s", "$n mechanical bike$s")
        else -> tr("$n vélo$s", "$n bike$s")
    }
}

/** « Paris · Nation → Gare Montparnasse » : la ville n'est pas répétée. */
internal fun tripTitle(from: Endpoint?, to: Endpoint?): String {
    val a = (from as? Endpoint.At)?.station
    val b = (to as? Endpoint.At)?.station
    val same = a != null && b != null && b.city.isNotBlank() && a.city == b.city
    return "${endpointName(from)} → ${if (same) b.name else endpointName(to)}"
}

/** Onglet fin : un trait vert sous celui qui est choisi. */
@Composable
private fun ModeTab(m: SortMode, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier.height(46.dp).selectable(selected = on, role = Role.Tab, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(m.label, fontSize = 15.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium, color = if (on) Forest else Muted, maxLines = 1)
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(if (on) 3.dp else 1.dp).background(if (on) Forest else Hairline))
    }
}

/** Pourquoi le trajet habituel n'est pas là : la ligne interrompue, et le message officiel à déplier. */
@Composable
internal fun AvoidedCuts(s: PlannerState) {
    if (s.avoidedCuts.isEmpty()) return
    Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        s.avoidedCuts.forEach { cut ->
            Text(cut.label + if (s.plans.isEmpty()) "." else tr(". Les trajets proposés l'évitent.", ". The trips shown avoid it."), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = AlertRed)
        }
        s.avoidedCuts.map { it.disruption }.distinctBy { it.id }.forEach { DisruptionCard(it, line = null) }
    }
}

/** Rappel des évitements actifs, retirables d'un geste. */
@Composable
private fun AvoidRecall(s: PlannerState, vm: PlannerViewModel) {
    val lines = (s.avoidLines + s.tempAvoidLines).mapNotNull { s.lines[it] }
    val stations = (s.avoidStations + s.tempAvoidStations).toList()
    if (s.avoidCount == 0) return
    FlowRow(
        Modifier.fillMaxWidth().padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(tr("Évite :", "Avoiding:"), fontSize = 13.sp, color = Muted, modifier = Modifier.align(Alignment.CenterVertically))
        s.avoidModes.forEach { m -> SmallChip("${modeName(m)} ✕", true) { vm.toggleMode(m) } }
        if (s.avoidSteps) SmallChip(tr("Escaliers des gares ✕", "Station stairs ✕"), true) { vm.toggleSteps() }
        lines.forEach { l -> SmallChip("${lineTitle(l)} ✕", true) { vm.dropLineAvoid(l.idx) } }
        stations.forEach { st -> SmallChip("${vm.station(st)?.label ?: "?"} ✕", true) { vm.dropStationAvoid(st) } }
        if (s.tempAvoidLines.isNotEmpty() || s.tempAvoidStations.isNotEmpty()) {
            SmallChip(tr("Toujours éviter", "Always avoid"), false) { vm.keepAvoids() }
        }
        SmallChip(tr("Plus…", "More…"), false) { vm.open(io.github.chatcarbo.carbogo.Screen.SETTINGS) }
    }
    if (s.avoidSteps) Hint(Steps.results(s.knowsSteps), Modifier.padding(bottom = 8.dp))
}

/** À pied, à vélo ou en libre-service, d'un bout à l'autre. */
private class SoftTrip(val label: String, val icon: ImageVector, val plan: PlanInfo, val note: String?, val selection: Int, val open: () -> Unit)

@Composable
private fun SmallChip(text: String, active: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(18.dp),
        color = if (active) Orange else Mist,
    ) {
        Text(text, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = Ink, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
    }
}

internal fun dayLabel(offset: Int, d: java.time.LocalDate): String = when (offset) {
    0 -> tr("Aujourd'hui", "Today")
    1 -> tr("Demain", "Tomorrow")
    else -> shortDate(d)
}
