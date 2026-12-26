@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
package io.github.chatcarbo.carbogo.ui

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.chatcarbo.carbogo.LOCAL_ZONE
import io.github.chatcarbo.carbogo.NEXT_TRIP_DAYS
import io.github.chatcarbo.carbogo.PlannerState
import io.github.chatcarbo.carbogo.PlannerViewModel
import io.github.chatcarbo.carbogo.RAPID_WINDOW_MIN
import io.github.chatcarbo.carbogo.RegionAdd
import io.github.chatcarbo.carbogo.ResultTabs
import io.github.chatcarbo.carbogo.SOBER_MAX_MIN
import io.github.chatcarbo.carbogo.SOFT_MAX_MIN
import io.github.chatcarbo.carbogo.SortMode
import io.github.chatcarbo.carbogo.bikeMinutes
import io.github.chatcarbo.carbogo.core.LegType
import io.github.chatcarbo.carbogo.core.PlanInfo
import io.github.chatcarbo.carbogo.duration
import io.github.chatcarbo.carbogo.endedNote
import io.github.chatcarbo.carbogo.formatLitres
import io.github.chatcarbo.carbogo.formatPets
import io.github.chatcarbo.carbogo.lateness
import io.github.chatcarbo.carbogo.soberExtras
import io.github.chatcarbo.carbogo.walkMinutes
import kotlin.math.roundToInt

/** Aucun trajet : on dit pourquoi, et on propose le premier possible. */
@Composable
private fun NoTrip(s: PlannerState, vm: PlannerViewModel) {
    val next = s.nextTrip
    val trains = s.lines.values.any { it.mode == io.github.chatcarbo.carbogo.MODE_TGV }
    Hint(
        when {
            s.arriveBy -> "Aucun trajet n'arrive à temps."
            next != null || s.searchingNext -> "Plus aucun trajet à cette heure."
            else -> "Aucun trajet trouvé à cette heure, ni les jours suivants."
        } + if (trains) " CarboGO cherche avec les trains, TGV compris, et les cars." else "",
        Modifier.padding(top = 12.dp),
    )
    when {
        s.searchingNext -> Hint("Recherche du prochain départ…", Modifier.padding(vertical = 8.dp))
        next != null -> {
            val today = java.time.LocalDate.now(LOCAL_ZONE)
            val day = dayLabel(next.dayOffset, today.plusDays(next.dayOffset.toLong()))
            val arriveDay = if (next.arriveDayOffset == next.dayOffset) "" else " (" + dayLabel(next.arriveDayOffset, today.plusDays(next.arriveDayOffset.toLong())).lowercase() + ")"
            Hint(
                "Prochain trajet : $day, départ ${formatTime(next.depart.toUInt())}, arrivée ${formatTime(next.arrive.toUInt())}$arriveDay.",
                Modifier.padding(top = 8.dp),
            )
            Button(onClick = { vm.showNextTrip() }, modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp)) { Text("Voir ce trajet") }
        }
    }
}

/** En-tête des résultats : trajet, heure et onglets. Il défile avec la liste (INS-09). */
@Composable
private fun ResultsHeader(s: PlannerState, vm: PlannerViewModel, tabs: ResultTabs, shown: SortMode) {
    val context = LocalContext.current
    Text(
        "${endpointName(s.from)} → ${endpointName(s.to)}",
        fontSize = 18.sp,
        fontWeight = FontWeight.Bold,
        color = Navy,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
    // Maquette de ChatCarbo (17/12) : « Partir à | Arriver à » sur toute la largeur,
    // puis « Aujourd'hui · Maintenant ▾ » et « −15m | +15m » : tout tient sans défiler.
    Row(Modifier.fillMaxWidth().padding(top = 8.dp).background(Mist, RoundedCornerShape(18.dp)).padding(3.dp)) {
        Segment("Partir à", !s.arriveBy, Modifier.weight(1f)) { vm.setArriveBy(false) }
        Segment("Arriver à", s.arriveBy, Modifier.weight(1f)) { vm.setArriveBy(true) }
    }
    Row(
        Modifier.fillMaxWidth().padding(top = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val shown = s.minutes ?: vm.nowMinutes()
        val day = java.time.LocalDate.now(LOCAL_ZONE).plusDays(s.dayOffset.toLong())
        val custom = s.minutes != null || s.dayOffset > 0
        val label = dayLabel(s.dayOffset, day) + " · " + if (s.minutes == null) "Maintenant" else formatTime(shown.toUInt())
        Surface(
            onClick = {
                // L'heure, puis le jour ; on part de l'heure du moment, calculée au toucher.
                val start = PlannerViewModel.pickerStart(s.minutes, s.dayOffset, vm.nowMinutes())
                val today = java.time.LocalDate.now(LOCAL_ZONE)
                val shownDay = today.plusDays(s.dayOffset.toLong())
                TimePickerDialog(context, { _, h, m ->
                    DatePickerDialog(context, { _, y, mo, d ->
                        val offset = java.time.temporal.ChronoUnit.DAYS.between(java.time.LocalDate.now(LOCAL_ZONE), java.time.LocalDate.of(y, mo + 1, d)).toInt()
                        vm.setWhen(offset, h * 60 + m)
                    }, shownDay.year, shownDay.monthValue - 1, shownDay.dayOfMonth).apply {
                        val zone = java.time.ZoneId.systemDefault()
                        datePicker.minDate = today.atStartOfDay(zone).toInstant().toEpochMilli()
                        datePicker.maxDate = today.plusDays(PlannerViewModel.MAX_DAYS_AHEAD.toLong()).atStartOfDay(zone).toInstant().toEpochMilli()
                    }.show()
                }, start / 60 % 24, start % 60, true).show()
            },
            shape = RoundedCornerShape(18.dp),
            color = Mist,
            modifier = Modifier.weight(1f),
        ) {
            Row(Modifier.padding(start = 12.dp, end = 6.dp).height(38.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (custom) {
                    // ✕ : retour à « Maintenant ».
                    Text("✕", fontSize = 14.sp, color = Muted, modifier = Modifier.clickable { vm.resetTime() }.padding(horizontal = 8.dp, vertical = 6.dp))
                } else {
                    Text("▾", fontSize = 13.sp, color = Muted, modifier = Modifier.padding(horizontal = 6.dp))
                }
            }
        }
        Row(
            Modifier.border(1.dp, Hairline, RoundedCornerShape(18.dp)).background(Color.White, RoundedCornerShape(18.dp)).height(38.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("−15m", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = Ink, modifier = Modifier.clickable { vm.shiftTime(-15) }.padding(horizontal = 12.dp, vertical = 8.dp))
            Box(Modifier.width(1.dp).height(20.dp).background(Hairline))
            Text("+15m", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = Ink, modifier = Modifier.clickable { vm.shiftTime(15) }.padding(horizontal = 12.dp, vertical = 8.dp))
        }
    }
    // Onglets (retour du 18/12) : Rapide, Confort seulement s'il diffère de Rapide, Écolo.
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        SortMode.entries.filter { it != SortMode.CONFORT || tabs.confort.isNotEmpty() }
            .forEach { m -> ModeTab(m, shown == m, Modifier.weight(1f)) { vm.chooseSort(m) } }
    }
    Hint(
        when (shown) {
            SortMode.RAPIDE -> "Le temps de trajet le plus court, parmi les départs des $RAPID_WINDOW_MIN prochaines minutes. La feuille signale le trajet qui émet le moins de CO₂." +
                if (tabs.confort.isEmpty() && s.plans.size > 1) " Aucun trajet plus confortable que le plus rapide." else ""
            SortMode.CONFORT -> "Moins de correspondances ou de marche que le plus rapide."
            SortMode.ECOLO -> "À pied, à vélo, en Vélib ou Vélo'v, ou à vélo ou à pied jusqu'aux transports ($SOBER_MAX_MIN min au plus)."
        },
        Modifier.padding(bottom = 8.dp),
    )
    RegionBanner(s.regionAdd, vm::addRegions, Modifier.padding(bottom = 8.dp))
    AvoidRecall(s, vm)
    LiveOutage(s)
    if (s.cancelledAvoided) Hint("Un départ supprimé par le réseau a été écarté des trajets.", Modifier.padding(bottom = 8.dp))
    s.error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp) }
    // Sans trajet ni prochain départ, la recherche a aussi essayé les jours suivants.
    val nothing = s.plans.isEmpty() && s.nextTrip == null && !s.searching && !s.searchingNext
    val ended = endedNote(s.endedTrip, java.time.LocalDate.now(LOCAL_ZONE).plusDays(s.dayOffset.toLong() + if (nothing) NEXT_TRIP_DAYS else 0))
    ended?.let { Hint(it, Modifier.padding(bottom = 8.dp)) }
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
    val worstG = s.plans.maxOfOrNull { it.co2G } ?: 0u
    val worstUnique = s.plans.count { it.co2G == worstG } == 1 && s.plans.size > 1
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
    val order = groups.map { g -> g.first().index }
    LaunchedEffect(shown, order) { listState.scrollToItem(0) }
    // Tout le panneau défile, en-tête compris (INS-09) : les cartes ne sont plus
    // coincées sous un bloc fixe quand la police est grande ou les évitements nombreux.
    LazyColumn(Modifier.weight(1f), state = listState, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item(key = "entete") { Column { ResultsHeader(s, vm, tabs, shown) } }
        if (shown == SortMode.ECOLO) {
            // Écolo : marche, vélo et Vélib (jusqu'à 1 h 30), puis vélo ou marche jusqu'aux transports.
            val noStart = io.github.chatcarbo.carbogo.ecoloNeedsStart(
                fromIsHere = s.from == io.github.chatcarbo.carbogo.Endpoint.Here,
                hasLocation = s.location != null,
                tilesKnown = s.tiles != null,
                searching = s.searching,
            )
            if (noStart) item(key = "ecolo-sans-depart") { NoStartCard(s.hasLocationPermission) }
            s.tiles?.takeIf { !noStart }?.let { t ->
                val velibNote = { v: io.github.chatcarbo.carbogo.VelibTrip ->
                    v.fromStatus?.let { "${it.bikes} vélo${if (it.bikes > 1) "s" else ""} dispo" + if (v.electric) " (électriques)" else "" }
                }
                val soft = listOfNotNull(
                    t.walk?.takeIf { duration(it) <= SOFT_MAX_MIN }?.let { SoftTrip("À pied", it, t.walkSavedG, null, vm::selectWalk) },
                    t.bike?.takeIf { duration(it) <= SOFT_MAX_MIN }?.let { SoftTrip("À vélo", it, t.bikeSavedG, null, vm::selectBike) },
                    t.velib?.takeIf { duration(it.plan) <= SOFT_MAX_MIN }?.let { v ->
                        SoftTrip("En ${v.service.label}", v.plan, v.plan.savedCo2G.toInt(), velibNote(v), vm::selectVelib)
                    },
                ).sortedBy { duration(it.plan) }
                items(soft, key = { "ecolo-" + it.label }) { SoberCard(it, s) }
                val service = t.bikeShare
                if (t.velib == null && service != null) {
                    item(key = "ecolo-velib") {
                        Hint(service.label + if (t.velibChecked) " : pas de station proche." else " : recherche des stations…")
                    }
                }
            }
            val extras = soberExtras(s.soberPlans, s.plans)
            if (extras.isNotEmpty()) {
                item(key = "ecolo-mixte") {
                    Text("Vélo ou marche, puis transports", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Muted, modifier = Modifier.padding(top = 4.dp))
                }
                items(extras, key = { "ecolo-mixte-${it.index}" }) { (k, plan) ->
                    val bike = bikeMinutes(plan)
                    PlanCard(
                        plan,
                        s,
                        vm,
                        best = false,
                        fastest = tabs.top?.value,
                        isFastest = false,
                        isWorst = false,
                        tag = if (bike > 0) "Vélo $bike min puis transports" else "À pied ${walkMinutes(plan)} min puis transports",
                    ) { vm.selectSober(k) }
                }
            }
        }
        // Une seule carte par suite de lignes : les autres départs s'affichent dessous.
        // Les trajets qui empruntent une ligne interrompue passent à la fin, contournements compris.
        val first = groups.firstOrNull()?.first()
        items(groups, key = { it.first().index }) { group ->
            val (i, plan) = group.first()
            // Confort se compare au plus rapide ; Rapide, à sa première carte.
            val ref = if (shown == SortMode.CONFORT) tabs.top else first
            PlanCard(
                plan,
                s,
                vm,
                best = shown == SortMode.RAPIDE && i == first?.index,
                // Carte interrompue : pas de « −48 min, −89 % de CO₂ », ce trajet n'est pas faisable.
                fastest = ref?.value?.takeIf { i != ref.index && !vm.isBlocked(plan) },
                isFastest = group.any { it.index == tabs.top?.index },
                isWorst = worstUnique && plan.co2G == worstG,
                greenest = group.any { it.index == tabs.greenest },
                others = group.drop(1).sortedBy { it.value.depart },
                onOther = { vm.select(it) },
                note = s.detours[i],
            ) { vm.select(i) }
        }
    }
}

@Composable
private fun ModeTab(m: SortMode, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = if (on) Forest else Color.White,
        modifier = modifier.border(1.dp, if (on) Forest else Hairline, RoundedCornerShape(12.dp)),
    ) {
        Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            if (m == SortMode.ECOLO) {
                Icon(CarboIcons.Leaf, null, tint = if (on) Color.White else Forest, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(3.dp))
            }
            Text(m.label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = if (on) Color.White else Ink, maxLines = 1)
        }
    }
}

/** Rappel des évitements actifs, retirables d'un geste. */
@Composable
private fun AvoidRecall(s: PlannerState, vm: PlannerViewModel) {
    val lines = (s.avoidLines + s.tempAvoidLines).mapNotNull { s.lines[it] }
    val stations = (s.avoidStations + s.tempAvoidStations).toList()
    if (lines.isEmpty() && stations.isEmpty() && s.avoidModes.isEmpty()) return
    FlowRow(
        Modifier.fillMaxWidth().padding(bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text("Évite :", fontSize = 13.sp, color = Muted, modifier = Modifier.align(Alignment.CenterVertically))
        s.avoidModes.forEach { m -> SmallChip("${modeName(m)} ✕", true) { vm.toggleMode(m) } }
        lines.forEach { l -> SmallChip("${lineTitle(l)} ✕", true) { vm.dropLineAvoid(l.idx) } }
        stations.forEach { st -> SmallChip("${vm.station(st)?.label ?: "?"} ✕", true) { vm.dropStationAvoid(st) } }
        if (s.tempAvoidLines.isNotEmpty() || s.tempAvoidStations.isNotEmpty()) {
            SmallChip("Toujours éviter", false) { vm.keepAvoids() }
        }
        SmallChip("Plus…", false) { vm.open(io.github.chatcarbo.carbogo.Screen.SETTINGS) }
    }
}

@Composable
private fun Tile(title: String, value: String, modifier: Modifier, savedG: Int, s: PlannerState, onClick: (() -> Unit)?, note: String? = null) {
    Surface(
        onClick = onClick ?: {},
        enabled = onClick != null,
        shape = RoundedCornerShape(14.dp),
        color = Mist,
        modifier = modifier,
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            Text(title, fontSize = 12.sp, color = Muted)
            Text(value, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            note?.let { Text(it, fontSize = 11.sp, color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            if (savedG > 0) Amount(savedG, s, prefix = "− ", fontSize = 11.sp, short = true)
        }
    }
}

private class SoftTrip(val label: String, val plan: PlanInfo, val savedG: Int, val note: String?, val open: () -> Unit)

/** « Sobre » : la marche, le vélo ou le Vélib en tête quand ils prennent 30 min ou moins. */
@Composable
private fun SoberCard(t: SoftTrip, s: PlannerState) {
    Surface(
        onClick = t.open,
        shape = RoundedCornerShape(16.dp),
        color = Co2Soft,
        modifier = Modifier.fillMaxWidth().border(1.5.dp, Co2Green, RoundedCornerShape(16.dp)),
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(t.label, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Navy)
                Text(
                    "Départ ${formatTime(t.plan.depart)} · arrivée ${formatTime(t.plan.arrive)}" + (t.note?.let { " · $it" } ?: ""),
                    fontSize = 13.sp,
                    color = Muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (t.savedG > 0) Amount(t.savedG, s, prefix = "− ", fontSize = 12.sp)
            }
            Text(formatDuration(duration(t.plan)), fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Co2Green)
        }
    }
}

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

@Composable
private fun PlanCard(
    plan: PlanInfo,
    s: PlannerState,
    vm: PlannerViewModel,
    best: Boolean,
    /** Le premier trajet de la liste, pour la ligne de comparaison ; null pour lui-même. */
    fastest: PlanInfo?,
    isFastest: Boolean,
    isWorst: Boolean,
    /** Le trajet en transport qui émet le moins de CO₂ : une feuille (retour du 18/12). */
    greenest: Boolean = false,
    /** Autres départs de la même suite de lignes. */
    others: List<IndexedValue<PlanInfo>> = emptyList(),
    onOther: (Int) -> Unit = {},
    /** « Évite RER B (interrompu) » pour un trajet de contournement. */
    note: String? = null,
    /** Sobre : « Vélo 7 min puis transports ». */
    tag: String? = null,
    onClick: () -> Unit,
) {
    val lines = s.lines
    val firstRide = plan.legs.firstOrNull { it.kind == LegType.RIDE }
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = Color.White,
        modifier = Modifier.fillMaxWidth().border(if (best) 2.dp else 1.dp, if (best) Forest else Hairline, RoundedCornerShape(16.dp)),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            note?.let { Text(it.uppercase(), fontSize = 11.sp, fontWeight = FontWeight.Bold, color = AlertRed, letterSpacing = 0.6.sp) }
            tag?.let { Text(it.uppercase(), fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Co2Green, letterSpacing = 0.6.sp) }
            val fastestTag = isFastest && s.plans.size > 1 && note == null
            if (fastestTag || greenest) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (fastestTag) Text("LE PLUS RAPIDE", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Forest, letterSpacing = 0.6.sp)
                    if (greenest) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(CarboIcons.Leaf, null, tint = Co2Green, modifier = Modifier.size(13.dp))
                            Spacer(Modifier.width(3.dp))
                            Text("LE PLUS ÉCOLO", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Co2Green, letterSpacing = 0.6.sp)
                        }
                    }
                }
            }
            // Ligne interrompue sur ce trajet : prévenir avant même d'ouvrir le détail.
            plan.legs.mapNotNull { it.line }.distinct()
                .mapNotNull { idx -> lines[idx]?.takeIf { s.lineAlerts[idx] == io.github.chatcarbo.carbogo.Severity.BLOCKING } }
                .takeIf { it.isNotEmpty() }
                ?.let { cut -> Text("${cut.joinToString(", ") { lineLabel(it) }} : trafic interrompu", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = AlertRed) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                FlowRow(
                    Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    rideLines(plan, lines).forEachIndexed { i, l ->
                        if (i > 0) Text("·", color = Muted, modifier = Modifier.align(Alignment.CenterVertically))
                        LineBadge(l)
                    }
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    "${(plan.arrive - plan.depart).toInt()} min",
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (best) Forest else Ink,
                )
            }
            PlanBar(plan, lines)
            if (s.needsBooking(plan)) {
                Text("Réservation obligatoire", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF8A4B00))
            } else if (s.plans.any(s::needsBooking)) {
                Text("Sans réservation", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Co2Green)
            }
            firstRide?.let { legLive(it, s, vm.station(it.direction)?.name) }?.match?.let { MatchStatus(it) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    firstRide?.let { "Départ ${formatTime(it.depart)} · " } ?: "",
                    fontSize = 13.sp,
                    color = Ink,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    "arrivée ${formatTime(plan.arrive)}",
                    fontSize = 13.sp,
                    color = Forest,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    " · ${transfersLabel(plan.transfers).lowercase()} · ${walkMinutes(plan)} min à pied",
                    fontSize = 13.sp,
                    color = Muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            // Pastille : litres de prout émis (orangée pour le plus émetteur), ou CO₂ économisé en kg.
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (s.cowUnit) {
                    Surface(shape = RoundedCornerShape(10.dp), color = if (isWorst) Color(0xFFFCEBD3) else Co2Soft) {
                        Box(Modifier.padding(horizontal = 8.dp, vertical = 3.dp)) {
                            Amount(plan.co2G.toInt(), s, color = if (isWorst) Color(0xFF8A4B00) else Co2Green, fontSize = 12.sp)
                        }
                    }
                } else if (plan.savedCo2G > 0u) {
                    Co2Badge(plan.savedCo2G.toInt())
                }
                // Affluence estimée forte sur le trajet.
                io.github.chatcarbo.carbogo.Crowd.peak(plan.legs).takeIf { it >= 3 }?.let { lv ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CrowdDots(lv)
                        Spacer(Modifier.width(4.dp))
                        Text(if (lv >= 4) "Très chargé" else "Chargé", fontSize = 12.sp, color = Color(0xFF8A4B00))
                    }
                }
                // Badge dès la liste si le trajet passe par une gare hors forfait (ex. Creil).
                if (s.navigoKnown) io.github.chatcarbo.carbogo.Navigo.exitStation(plan, vm::station)?.let { NavigoBadge(it.name) }
            }
            if (others.isNotEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(if (s.arriveBy) "Ou partir à" else "Aussi à", fontSize = 13.sp, color = Muted)
                    others.take(3).forEach { (j, p) ->
                        Surface(onClick = { onOther(j) }, shape = RoundedCornerShape(10.dp), color = Mist) {
                            Text(formatTime(p.depart), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Ink, modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp))
                        }
                    }
                }
            }
            fastest?.let { f -> Comparison(plan, f, s) }
        }
    }
}

/**
 * Écart avec le premier trajet de la liste : « + 7 min · 2× plus de CO₂ » ou
 * « + 6 min mais − 45 % de CO₂ », puis, en litres de prout, « 3 L de prout au lieu de 20 L ».
 */
@Composable
private fun Comparison(plan: PlanInfo, f: PlanInfo, s: PlannerState) {
    val late = lateness(plan, f, s.arriveBy)
    val fg = f.co2G.toInt()
    val pg = plan.co2G.toInt()
    val time = when {
        late > 0 -> "+ $late min"
        late < 0 -> "− ${-late} min"
        else -> "Même heure"
    }
    val co2 = when {
        fg <= 0 || pg == fg -> ""
        pg < fg -> "${if (late > 0) " mais" else ","} − ${((fg - pg) * 100.0 / fg).roundToInt()} % de CO₂"
        pg >= 2 * fg -> {
            val r = pg.toDouble() / fg
            " · " + (if (r < 10) String.format(java.util.Locale.FRANCE, "%.1f", r).replace(",0", "") else r.roundToInt().toString()) + "× plus de CO₂"
        }
        else -> " · + ${((pg - fg) * 100.0 / fg).roundToInt()} % de CO₂"
    }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(time + co2, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = if (pg < fg) Co2Green else Muted)
        if (s.cowUnit && pg != fg) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CowIcon(15.dp)
                Spacer(Modifier.width(4.dp))
                Text(
                    "${formatPets(pg, s.fartLitre)} au lieu de ${formatLitres(fg, s.fartLitre)}, par rapport au premier trajet",
                    fontSize = 12.sp,
                    color = Muted,
                )
            }
        }
    }
}

private fun dayLabel(offset: Int, d: java.time.LocalDate): String = when (offset) {
    0 -> "Aujourd'hui"
    1 -> "Demain"
    else -> "%02d/%02d".format(d.dayOfMonth, d.monthValue)
}
