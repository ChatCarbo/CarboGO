@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package io.github.chatcarbo.carbogo.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import io.github.chatcarbo.carbogo.AvoidCandidate
import io.github.chatcarbo.carbogo.Co2Equivalent
import io.github.chatcarbo.carbogo.formatCo2
import io.github.chatcarbo.carbogo.Field
import io.github.chatcarbo.carbogo.SortMode
import io.github.chatcarbo.carbogo.sortPlans
import io.github.chatcarbo.carbogo.walkMinutes
import io.github.chatcarbo.carbogo.PlannerState
import io.github.chatcarbo.carbogo.PlannerViewModel
import io.github.chatcarbo.carbogo.core.LegInfo
import io.github.chatcarbo.carbogo.core.LegType
import io.github.chatcarbo.carbogo.core.LineInfo
import io.github.chatcarbo.carbogo.core.PlanInfo

private fun transfersLabel(n: UInt): String = when (n.toInt()) {
    0 -> "Direct"
    1 -> "1 correspondance"
    else -> "$n correspondances"
}

// ------------------------------------------------------------------ résultats

@Composable
fun ColumnScope.ResultsSheet(s: PlannerState, vm: PlannerViewModel) {
    Text(
        "${endpointName(s.from)} → ${endpointName(s.to)}",
        fontSize = 18.sp,
        fontWeight = FontWeight.Bold,
        color = Navy,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
    Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        SmallChip("−15 min", false) { vm.shiftTime(-15) }
        SmallChip(s.minutes?.let { "Départ : ${formatTime(it.toUInt())}" } ?: "Départ : maintenant", s.minutes != null) { vm.resetTime() }
        SmallChip("+15 min", false) { vm.shiftTime(15) }
    }
    // Tuiles des modes sans transport en commun.
    s.tiles?.let { t ->
        Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            t.walk?.let { w -> Tile("À pied", formatDuration((w.arrive - w.depart).toInt()), Modifier.weight(1f), t.walkSavedG, vm::selectWalk) }
            Tile("Vélo", formatDuration(t.bikeMinutes), Modifier.weight(1f), t.bikeSavedG, null)
        }
    }
    AvoidRecall(s, vm)
    s.error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp) }
    Text("Suggérés", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Navy, modifier = Modifier.padding(bottom = 6.dp))
    when {
        s.searching && s.plans.isEmpty() -> Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Teal) }
        s.plans.isEmpty() && !s.searching && s.error == null -> Hint("Aucun trajet en transport en commun avec ces critères.", Modifier.padding(vertical = 12.dp))
    }
    LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val ordered = sortPlans(s.plans, s.sort, s.lines)
        items(ordered, key = { it.index }) { (i, plan) -> PlanCard(plan, s.lines, best = i == 0) { vm.select(i) } }
    }
    // Filtres : réordonnent la même liste sans la vider.
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        SortMode.entries.forEach { m ->
            FilterChip(selected = s.sort == m, onClick = { vm.chooseSort(m) }, label = { Text(m.label) })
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
        lines.forEach { l -> SmallChip("${badgeText(l)} ✕", true) { vm.dropLineAvoid(l.idx) } }
        stations.forEach { st -> SmallChip("${vm.station(st)?.name ?: "?"} ✕", true) { vm.dropStationAvoid(st) } }
        if (s.tempAvoidLines.isNotEmpty() || s.tempAvoidStations.isNotEmpty()) {
            SmallChip("Toujours éviter", false) { vm.keepAvoids() }
        }
        SmallChip("Plus…", false) { vm.open(io.github.chatcarbo.carbogo.Screen.SETTINGS) }
    }
}

@Composable
private fun Tile(title: String, value: String, modifier: Modifier, savedG: Int, onClick: (() -> Unit)?) {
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
            if (savedG > 0) Text("− ${formatCo2(savedG)} CO₂", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = Co2Green, maxLines = 1)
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
private fun PlanCard(plan: PlanInfo, lines: Map<UInt, LineInfo>, best: Boolean, onClick: () -> Unit) {
    val firstRide = plan.legs.firstOrNull { it.kind == LegType.RIDE }
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = Color.White,
        modifier = Modifier.fillMaxWidth().border(if (best) 2.dp else 1.dp, if (best) Teal else Hairline, RoundedCornerShape(16.dp)),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
                    color = if (best) Teal else Ink,
                )
            }
            PlanBar(plan, lines)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    firstRide?.let { "Départ ${formatTime(it.depart)}" } ?: "",
                    fontSize = 13.sp,
                    color = Ink,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    "${formatTime(plan.depart)} → ${formatTime(plan.arrive)} · ${transfersLabel(plan.transfers).lowercase()} · ${walkMinutes(plan)} min à pied",
                    fontSize = 13.sp,
                    color = Muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (plan.savedCo2G > 0u) {
                    Spacer(Modifier.width(6.dp))
                    Co2Badge(plan.savedCo2G.toInt())
                }
            }
        }
    }
}

// ------------------------------------------------------------------ détail

@Composable
fun ColumnScope.DetailSheet(s: PlannerState, vm: PlannerViewModel) {
    val plan = s.selectedPlan ?: return
    Row(verticalAlignment = Alignment.Bottom) {
        Text(formatDuration((plan.arrive - plan.depart).toInt()), fontSize = 26.sp, fontWeight = FontWeight.Bold, color = Navy)
        Spacer(Modifier.width(10.dp))
        Text("${formatTime(plan.depart)} → ${formatTime(plan.arrive)} · ${transfersLabel(plan.transfers).lowercase()}", fontSize = 14.sp, color = Muted, modifier = Modifier.padding(bottom = 4.dp))
    }
    Spacer(Modifier.height(10.dp))
    LazyColumn(Modifier.weight(1f)) {
        s.arrivedSavedG?.let { g -> item { ArrivalCard(g, vm) } }
        s.followNote?.let { note -> item { Hint(note, Modifier.padding(bottom = 10.dp)) } }
        if (plan.carCo2G > 0u) item { Co2Summary(plan) }
        item { Spacer(Modifier.height(12.dp)) }
        itemsIndexed(plan.legs) { i, leg -> LegStep(leg, i, s, vm) }
        item { ArrivalStep(plan, vm) }
        item {
            Hint(
                "Estimation du CO₂ : facteurs ADEME (Base Empreinte) par voyageur et par km ; voiture thermique sur 1,3 × la distance à vol d'oiseau.",
                Modifier.padding(bottom = 8.dp),
            )
        }
    }
    if (s.following) {
        OutlinedButton(onClick = vm::stopFollowing, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp).height(50.dp)) {
            Text("En route · arrêter le suivi", color = Navy)
        }
    } else if (s.arrivedSavedG == null) {
        Button(
            onClick = vm::startFollowing,
            colors = ButtonDefaults.buttonColors(containerColor = Teal),
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp).height(50.dp),
        ) { Text("Y aller", fontSize = 16.sp) }
    }
}

/** Pastille verte « − 1,0 kg CO₂ ». */
@Composable
fun Co2Badge(grams: Int, modifier: Modifier = Modifier) {
    Surface(shape = RoundedCornerShape(10.dp), color = Co2Soft, modifier = modifier) {
        Text(
            "− ${formatCo2(grams)} CO₂",
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = Co2Green,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}

/** CO₂ économisé, équivalence, et barres « ce trajet / en voiture ». */
@Composable
private fun Co2Summary(plan: PlanInfo) {
    val trip = plan.co2G.toInt()
    val car = plan.carCo2G.toInt()
    Column(
        Modifier.fillMaxWidth().background(Co2Soft, RoundedCornerShape(16.dp)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (plan.savedCo2G > 0u) {
            Text("Environ ${formatCo2(plan.savedCo2G.toInt())} de CO₂ économisé", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = Co2Green)
            Text("soit ${Co2Equivalent.forTrip(plan.savedCo2G.toInt())}", fontSize = 13.sp, color = Co2Green)
        } else {
            Text("Pas d'économie de CO₂ par rapport à la voiture sur ce trajet", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Ink)
        }
        Co2Bar("Ce trajet", trip, maxOf(trip, car), Teal)
        Co2Bar("En voiture", car, maxOf(trip, car), Muted)
    }
}

@Composable
private fun Co2Bar(label: String, grams: Int, max: Int, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 13.sp, color = Ink, modifier = Modifier.width(90.dp))
        Box(Modifier.weight(1f).height(10.dp).background(Color.White, RoundedCornerShape(5.dp))) {
            val f = if (max == 0) 0f else (grams.toFloat() / max).coerceIn(0.02f, 1f)
            Box(Modifier.fillMaxWidth(f).height(10.dp).background(color, RoundedCornerShape(5.dp)))
        }
        Text(formatCo2(grams), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Ink, modifier = Modifier.width(64.dp).padding(start = 8.dp))
    }
}

@Composable
private fun ArrivalCard(grams: Int, vm: PlannerViewModel) {
    Column(
        Modifier.fillMaxWidth().padding(bottom = 10.dp).background(Co2Soft, RoundedCornerShape(16.dp)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text("Vous êtes arrivé", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Co2Green)
        Text(
            if (grams > 0) "Environ ${formatCo2(grams)} de CO₂ économisé, ajouté à votre compteur." else "Trajet terminé.",
            fontSize = 14.sp,
            color = Co2Green,
        )
        TextButton(onClick = vm::dismissArrival) { Text("OK", color = Co2Green) }
    }
}

@Composable
private fun LegStep(leg: LegInfo, index: Int, s: PlannerState, vm: PlannerViewModel) {
    val line = leg.line?.let(s.lines::get)
    val from = vm.station(leg.fromStation)
    val to = vm.station(leg.toStation)
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
        Text(formatTime(leg.depart), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Ink, modifier = Modifier.width(50.dp).padding(top = 1.dp))
        Column(Modifier.width(16.dp).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
            if (leg.kind == LegType.RIDE && line != null) {
                Box(Modifier.padding(top = 3.dp).size(14.dp).background(lineColor(line), CircleShape))
                Box(Modifier.width(6.dp).weight(1f).background(lineColor(line), RoundedCornerShape(3.dp)))
            } else {
                Box(Modifier.padding(top = 4.dp).size(12.dp).border(3.dp, if (index == 0) Teal else Ink, CircleShape))
                Box(Modifier.width(2.dp).weight(1f).background(Hairline))
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            when (leg.kind) {
                LegType.RIDE -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(from?.name ?: "", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Ink, modifier = Modifier.weight(1f, fill = false))
                        Spacer(Modifier.width(8.dp))
                        line?.let { LineBadge(it) }
                    }
                    val direction = vm.station(leg.direction)?.name
                    Hint(
                        listOfNotNull(
                            direction?.let { "Direction $it" },
                            "${leg.stops} arrêt${if (leg.stops > 1u) "s" else ""}",
                            formatDuration((leg.arrive - leg.depart).toInt()),
                            leg.distanceM.takeIf { it > 0u }?.let { formatDistance(it.toDouble()) },
                            leg.distanceM.takeIf { it > 0u }?.let { "${formatCo2(leg.co2G.toInt())} CO₂" },
                        ).joinToString(" · "),
                    )
                    if (line?.replacement == true) Hint("Bus de remplacement")
                    if (to != null && !to.navigo) NavigoBadge()
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        line?.let { l -> StepButton("Éviter ${badgeText(l)}") { vm.avoidLineAndReplan(l.idx) } }
                    }
                }
                LegType.WALK -> {
                    Text(from?.name ?: if (index == 0) endpointName(s.from) else "", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Ink)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(CarboIcons.Walk, null, tint = Muted, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Hint("Marcher ${formatDuration((leg.arrive - leg.depart).toInt())}" + (to?.let { " jusqu'à ${it.name}" } ?: ""))
                    }
                }
                LegType.TRANSFER -> {
                    Text(from?.name ?: "", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Ink)
                    Hint("Correspondance ${formatDuration((leg.arrive - leg.depart).toInt())}")
                }
            }
        }
    }
}

@Composable
private fun ArrivalStep(plan: PlanInfo, vm: PlannerViewModel) {
    val last = plan.legs.lastOrNull()
    val name = vm.station(last?.toStation)?.name ?: endpointName(vm.state.value.to)
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 12.dp)) {
        Text(formatTime(plan.arrive), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Ink, modifier = Modifier.width(50.dp))
        Box(Modifier.width(16.dp), contentAlignment = Alignment.Center) { Box(Modifier.size(14.dp).background(Orange, RoundedCornerShape(4.dp))) }
        Spacer(Modifier.width(12.dp))
        Text(name, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Ink)
    }
}

@Composable
private fun StepButton(text: String, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        contentPadding = ButtonDefaults.TextButtonContentPadding,
        modifier = Modifier.heightIn(min = 36.dp),
    ) {
        Text(text, fontSize = 13.sp, color = Navy, maxLines = 1)
    }
}

// ------------------------------------------------------------------ choix sur la carte

@Composable
fun ColumnScope.PickSheet(s: PlannerState, vm: PlannerViewModel) {
    val from = s.pickField == Field.FROM
    val chosen = if (from) s.fromStations else s.toStations
    Text(if (from) "Stations de départ" else "Stations d'arrivée", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Navy)
    Hint(
        if (chosen.isEmpty()) "Touchez une ou plusieurs stations, sur la carte ou dans la liste. Sans choix, toutes les stations à moins de 1 km comptent."
        else "${chosen.size} station${if (chosen.size > 1) "s" else ""} choisie${if (chosen.size > 1) "s" else ""} : l'itinéraire ${if (from) "partira" else "arrivera"} de l'une d'elles.",
    )
    Spacer(Modifier.height(8.dp))
    LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (s.pickNearby.isEmpty()) {
            item { Hint("Aucune station à moins de 800 m.", Modifier.padding(vertical = 8.dp)) }
        }
        items(s.pickNearby, key = { it.station.idx.toLong() }) { p ->
            val on = p.station.idx in chosen
            OptionRow(onClick = { vm.togglePickStation(p.station.idx) }, highlight = on) {
                Checkbox(checked = on, onCheckedChange = { vm.togglePickStation(p.station.idx) })
                Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                    Text(p.station.name, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(top = 4.dp)) {
                        p.station.lines.mapNotNull { s.lines[it] }.sortedBy { it.mode }.take(10).forEach { LineBadge(it) }
                        if (!p.station.navigo) NavigoBadge()
                    }
                }
                Spacer(Modifier.width(8.dp))
                Column(horizontalAlignment = Alignment.End) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(CarboIcons.Walk, null, tint = Muted, modifier = Modifier.size(14.dp))
                        Text("${p.walkMinutes} min", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Ink)
                    }
                    Hint(formatDistance(p.distanceM))
                }
            }
        }
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = vm::clearPick, enabled = chosen.isNotEmpty(), modifier = Modifier.weight(1f)) {
            Text("Toutes les stations", maxLines = 1)
        }
        Button(
            onClick = vm::confirmPick,
            colors = ButtonDefaults.buttonColors(containerColor = Teal),
            modifier = Modifier.weight(1f),
        ) { Text("Valider", maxLines = 1) }
    }
}

@Composable
private fun OptionRow(onClick: () -> Unit, highlight: Boolean = false, content: @Composable () -> Unit) {
    Surface(onClick = onClick, shape = RoundedCornerShape(12.dp), color = if (highlight) TealSoft else Mist) {
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            content()
        }
    }
}

// ------------------------------------------------------------------ réglages

@Composable
fun ColumnScope.SettingsSheet(s: PlannerState, vm: PlannerViewModel) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        SectionTitle("À éviter", Modifier.weight(1f))
        Button(onClick = vm::closeSettings, colors = ButtonDefaults.buttonColors(containerColor = Teal)) { Text("Terminé") }
    }
    LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Hint("Modes de transport")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                MODE_NAMES.forEachIndexed { i, name ->
                    val mode = i.toUInt()
                    FilterChip(selected = mode in s.avoidModes, onClick = { vm.toggleMode(mode) }, label = { Text(name) })
                }
            }
        }
        item {
            OutlinedTextField(
                value = s.avoidQuery,
                onValueChange = vm::searchAvoid,
                singleLine = true,
                label = { Text("Ajouter une ligne ou une gare") },
                placeholder = { Text("13, RER B, Châtelet…") },
                modifier = Modifier.fillMaxWidth(),
            )
        }
        items(s.avoidCandidates) { cand ->
            when (cand) {
                is AvoidCandidate.Line -> OptionRow(onClick = { vm.toggleLine(cand.line.idx); vm.searchAvoid("") }) {
                    LineBadge(cand.line)
                    Spacer(Modifier.width(10.dp))
                    Text(cand.line.longName, fontSize = 14.sp, color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                }
                is AvoidCandidate.Station -> OptionRow(onClick = { vm.toggleStation(cand.station.idx); vm.searchAvoid("") }) {
                    Icon(Icons.Filled.LocationOn, null, tint = Muted)
                    Spacer(Modifier.width(10.dp))
                    Text(cand.station.name, fontSize = 14.sp, color = Ink)
                }
            }
        }
        if (s.avoidLines.isNotEmpty() || s.avoidStations.isNotEmpty()) {
            item { Hint("Évités (touchez pour retirer)", Modifier.padding(top = 6.dp)) }
            item {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    s.avoidLines.mapNotNull { s.lines[it] }.forEach { l ->
                        FilterChip(selected = true, onClick = { vm.toggleLine(l.idx) }, label = { Text("${badgeText(l)} ✕") })
                    }
                    s.avoidStations.forEach { idx ->
                        FilterChip(selected = true, onClick = { vm.toggleStation(idx) }, label = { Text("${vm.station(idx)?.name ?: "?"} ✕") })
                    }
                }
            }
        }
        item {
            HorizontalDivider(color = Mist, modifier = Modifier.padding(vertical = 8.dp))
            Hint("Données horaires : Île-de-France Mobilités, licence ouverte Etalab" + (s.dataVersion?.let { " · version $it" } ?: ""))
            Hint("Fond de carte : OpenFreeMap, © contributeurs OpenStreetMap")
            Hint("Recherche d'adresses : Géoplateforme de l'IGN (Base Adresse Nationale). Seul le texte saisi est envoyé.")
            Hint("Aucune statistique, aucun compte : favoris et réglages restent sur ce téléphone.")
        }
    }
}
