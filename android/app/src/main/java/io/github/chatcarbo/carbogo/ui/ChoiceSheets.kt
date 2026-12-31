@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
package io.github.chatcarbo.carbogo.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.chatcarbo.carbogo.AvoidCandidate
import io.github.chatcarbo.carbogo.Field
import io.github.chatcarbo.carbogo.PlannerState
import io.github.chatcarbo.carbogo.PlannerViewModel
import io.github.chatcarbo.carbogo.Steps
import io.github.chatcarbo.carbogo.walkMinutes

@Composable
fun ColumnScope.PickSheet(s: PlannerState, vm: PlannerViewModel) {
    val from = s.pickField == Field.FROM
    val chosen = if (from) s.fromStations else s.toStations
    Text(if (from) "Stations de départ" else "Stations d'arrivée", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Navy)
    Hint(
        if (chosen.isEmpty()) "Touche une ou plusieurs stations, sur la carte ou dans la liste. Sans choix, toutes les stations à moins de 1 km comptent."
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
                    Text(p.station.label, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(top = 4.dp)) {
                        badgeLines(p.station.lines.mapNotNull { s.lines[it] }.sortedBy { it.mode }).take(10).forEach { LineBadge(it) }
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
            colors = ButtonDefaults.buttonColors(containerColor = Forest),
            modifier = Modifier.weight(1f),
        ) { Text("Valider", maxLines = 1) }
    }
}

@Composable
private fun OptionRow(onClick: () -> Unit, highlight: Boolean = false, content: @Composable () -> Unit) {
    Surface(onClick = onClick, shape = RoundedCornerShape(12.dp), color = if (highlight) GreenSoft else Mist) {
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            content()
        }
    }
}

@Composable
fun ColumnScope.SettingsSheet(s: PlannerState, vm: PlannerViewModel) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        SectionTitle("À éviter", Modifier.weight(1f))
        Button(onClick = vm::closeSettings, colors = ButtonDefaults.buttonColors(containerColor = Forest)) { Text("Terminé") }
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
            FilterChip(
                selected = s.avoidSteps,
                onClick = vm::toggleSteps,
                enabled = s.knowsSteps || s.avoidSteps,
                label = { Text("Escaliers des gares") },
            )
            Steps.setting(s.avoidSteps, s.knowsSteps)?.let { Hint(it) }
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
                    Text(listOfNotNull(networkLabel(cand.line), terRoute(cand.line) ?: tgvRoute(cand.line) ?: cand.line.longName).joinToString(" · "), fontSize = 14.sp, color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                }
                is AvoidCandidate.Station -> OptionRow(onClick = { vm.toggleStation(cand.station.idx); vm.searchAvoid("") }) {
                    Icon(Icons.Filled.LocationOn, null, tint = Muted)
                    Spacer(Modifier.width(10.dp))
                    Text(cand.station.label, fontSize = 14.sp, color = Ink)
                }
            }
        }
        if (s.avoidLines.isNotEmpty() || s.avoidStations.isNotEmpty()) {
            item { Hint("Évités (touche pour retirer)", Modifier.padding(top = 6.dp)) }
            item {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    s.avoidLines.mapNotNull { s.lines[it] }.forEach { l ->
                        FilterChip(selected = true, onClick = { vm.toggleLine(l.idx) }, label = { Text("${lineTitle(l)} ✕") })
                    }
                    s.avoidStations.forEach { idx ->
                        FilterChip(selected = true, onClick = { vm.toggleStation(idx) }, label = { Text("${vm.station(idx)?.label ?: "?"} ✕") })
                    }
                }
            }
        }
    }
}
