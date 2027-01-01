package io.github.chatcarbo.carbogo.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.chatcarbo.carbogo.LineStatus
import io.github.chatcarbo.carbogo.Outage
import io.github.chatcarbo.carbogo.PlannerState
import io.github.chatcarbo.carbogo.PlannerViewModel
import io.github.chatcarbo.carbogo.StatusItem
import io.github.chatcarbo.carbogo.StatusKind
import io.github.chatcarbo.carbogo.lineStatuses
import io.github.chatcarbo.carbogo.Lang
import io.github.chatcarbo.carbogo.tr

/**
 * Écran « État du trafic » : une rangée par ligne, avec son état en deux mots et son premier
 * message ; les interruptions d'abord. On touche la rangée pour lire tous les messages.
 */
@Composable
fun TrafficScreen(s: PlannerState, vm: PlannerViewModel) {
    Surface(color = Meadow, modifier = Modifier.fillMaxSize()) {
        Column(
            Modifier.statusBarsPadding().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 18.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { vm.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("Retour", "Back"), tint = Navy) }
                Text(tr("État du trafic", "Service status"), fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Navy, modifier = Modifier.weight(1f))
                TextButton(onClick = { vm.refreshTraffic(force = true) }) { Text(tr("Actualiser", "Refresh"), color = Forest) }
            }
            TrafficList(s) { vm.station(it)?.name }
        }
    }
}

@Composable
internal fun TrafficList(s: PlannerState, station: (UInt?) -> String?) {
    val t = s.traffic
    if (!s.realtime) {
        Hint(tr("Temps réel non configuré : ajoute ta clé PRIM dans Réglages → Temps réel.", "Real time not set up: add your PRIM key in Settings → Real time."))
        return
    }
    s.trafficError?.let { Text(Outage.traffic(it, s.personalKey), fontSize = 14.sp, color = AlertRed) }
    if (t == null) {
        if (s.trafficError == null) Hint(tr("Info trafic pas encore reçue. Vérifie la connexion puis « Actualiser ».", "Traffic info not received yet. Check your connection, then “Refresh”."))
        return
    }
    val ageMin = ((System.currentTimeMillis() - t.updatedMs) / 60_000).coerceAtLeast(0)
    Hint(tr("Info trafic IDFM de ${clock(t.updatedMs / 1000)}", "IDFM traffic info from ${clock(t.updatedMs / 1000)}") + if (ageMin >= 10) tr(" (il y a $ageMin min)", " ($ageMin min ago)") else "")
    // Bus : seulement ceux des trajets affichés, sinon la liste serait noyée.
    val myBuses = (s.plans + listOfNotNull(s.selectedPlan)).flatMap { p -> p.legs.mapNotNull { it.line } }.toSet() + s.avoidedCuts.map { it.line }
    val statuses = remember(t, s.lines, s.interruptions, myBuses, Lang.en) {
        lineStatuses(t, s.lines.values.filter { it.mode != 4u || it.idx in myBuses }, s.interruptions)
    }
    val (infos, touched) = statuses.partition { it.kind == StatusKind.INFO }
    val (cut, disturbed) = touched.partition { it.cut }
    // En panne, une liste vide ne veut pas dire que tout roule.
    if (touched.isEmpty() && s.trafficError == null) {
        Text(tr("Aucune perturbation en cours.", "No disruption at the moment."), fontSize = 15.sp, color = Forest, fontWeight = FontWeight.SemiBold)
    }
    // La pastille « i » répéterait l'état écrit à côté.
    CompositionLocalProvider(LocalLineAlerts provides emptyMap()) {
        StatusSection(tr("Lignes interrompues", "Suspended lines"), cut, station)
        StatusSection(tr("Lignes perturbées", "Disrupted lines"), disturbed, station)
        StatusSection(tr("Informations", "Information"), infos, station)
    }
    // Gares non desservies retenues pour le calcul des trajets du jour (TRJ-03).
    if (s.closedNotes.isNotEmpty()) {
        FoldCard(
            tr("Gares évitées dans les trajets", "Stations skipped in trips"),
            if (s.closedNotes.size == 1) tr("1 gare ou arrêt non desservi", "1 station or stop not served")
            else tr("${s.closedNotes.size} gares et arrêts non desservis", "${s.closedNotes.size} stations and stops not served"),
            CarboIcons.Clear,
        ) { s.closedNotes.forEach { Text(it, fontSize = 14.sp, color = Ink) } }
    }
    Hint(tr("Bus : seules les lignes de tes trajets en cours sont affichées.", "Buses: only the lines in your current trips are shown."))
    if (Lang.en && statuses.isNotEmpty()) Hint("The detailed messages come from Île-de-France Mobilités, in French only.")
    LicenceMobilitesHint(tr("Info trafic", "Traffic info"), "PRIM, Île-de-France Mobilités", IDFM_PRIM)
}

@Composable
private fun StatusSection(title: String, list: List<LineStatus>, station: (UInt?) -> String?) {
    if (list.isEmpty()) return
    Text("$title (${list.size})", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Navy, modifier = Modifier.padding(top = 6.dp))
    PlainCard {
        list.forEachIndexed { i, status ->
            if (i > 0) HorizontalDivider(color = Hairline, modifier = Modifier.padding(start = 14.dp))
            StatusRow(status, station)
        }
    }
}

@Composable
private fun StatusRow(status: LineStatus, station: (UInt?) -> String?) {
    var open by rememberSaveable(status.line.id) { mutableStateOf(false) }
    val first = status.items.first()
    val state = if (open) tr("Ouvert", "Open") else tr("Fermé", "Closed")
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button) { open = !open }.semantics { stateDescription = state }
            .padding(horizontal = 14.dp, vertical = 11.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Largeur commune : les états s'alignent d'une ligne à l'autre.
        Box(Modifier.widthIn(min = 52.dp)) { LineBadge(status.line) }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(if (open) 12.dp else 2.dp)) {
            if (open) {
                status.items.forEach { StatusMessage(it, station) }
            } else {
                StatusLabel(first, station)
                if (first.title.isNotBlank()) {
                    Text(first.title, fontSize = 13.sp, color = Muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                val more = status.items.size - 1
                if (more > 0) Text(if (more == 1) tr("+ 1 autre message", "+ 1 more message") else tr("+ $more autres messages", "+ $more more messages"), fontSize = 13.sp, color = Forest)
            }
        }
        Arrow(open)
    }
}

/** « Interrompu entre Antony et Le Guichet », « Perturbé · jusqu'au 02/01 à 3 h 00 ». */
@Composable
private fun StatusLabel(item: StatusItem, station: (UInt?) -> String?) {
    val until = if (item.until.isEmpty()) "" else tr(" · jusqu'au ${item.until}", " · until ${item.until}")
    Text(statusText(item, station) + until, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = statusColor(item.kind))
}

@Composable
private fun StatusMessage(item: StatusItem, station: (UInt?) -> String?) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        StatusLabel(item, station)
        if (item.title.isNotBlank()) Text(item.title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Ink)
        if (item.disruption.message.isNotBlank()) Text(item.disruption.message, fontSize = 13.sp, color = Ink)
    }
}

private fun statusText(item: StatusItem, station: (UInt?) -> String?): String = when (item.kind) {
    StatusKind.CUT -> tr("Interrompu", "Suspended")
    StatusKind.SECTION_CUT -> cutEnds(item, station)?.let { (a, b) -> tr("Interrompu entre $a et $b", "Suspended between $a and $b") }
        ?: tr("Interrompu en partie", "Partly suspended")
    StatusKind.STOPS -> tr("Arrêt non desservi", "Stop not served")
    StatusKind.WORKS -> tr("Travaux", "Engineering works")
    StatusKind.DISTURBED -> tr("Perturbé", "Disrupted")
    StatusKind.INFO -> tr("Information", "Information")
}

/** Les deux bouts du tronçon coupé, dans l'ordre du message officiel : PRIM les donne dans chaque sens. */
private fun cutEnds(item: StatusItem, station: (UInt?) -> String?): Pair<String, String>? {
    val a = station(item.section?.fromStation) ?: return null
    val b = station(item.section?.toStation) ?: return null
    val text = item.disruption.title + "\n" + item.disruption.message
    return if (text.indexOf(b) in 0..<text.indexOf(a)) b to a else a to b
}

private fun statusColor(kind: StatusKind): Color = when (kind) {
    StatusKind.CUT, StatusKind.SECTION_CUT -> AlertRed
    StatusKind.INFO -> Navy
    else -> WarnText
}
