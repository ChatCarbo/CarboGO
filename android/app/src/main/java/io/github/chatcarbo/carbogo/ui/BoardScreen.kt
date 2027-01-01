package io.github.chatcarbo.carbogo.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.chatcarbo.carbogo.BoardRow
import io.github.chatcarbo.carbogo.PlannerState
import io.github.chatcarbo.carbogo.PlannerViewModel
import io.github.chatcarbo.carbogo.endedNote
import io.github.chatcarbo.carbogo.tr

/** Horaires d'une gare : chaque ligne, chaque direction, les trois prochains départs prévus. */
@Composable
fun BoardScreen(s: PlannerState, vm: PlannerViewModel) {
    val b = s.board ?: return
    var showLater by remember(b.station.idx) { mutableStateOf(false) }
    Surface(color = Meadow, modifier = Modifier.fillMaxSize()) {
        Column(Modifier.statusBarsPadding().navigationBarsPadding().padding(horizontal = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 8.dp)) {
                IconButton(onClick = { vm.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("Retour", "Back"), tint = Navy) }
                Column(Modifier.weight(1f)) {
                    Text(cityLabel(b.station), fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Navy, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Hint(tr("Horaires prévus, sans le temps réel", "Scheduled times, without real time"))
                }
            }
            if (b.station.idx in s.closedStations) {
                Text(tr("Gare non desservie en ce moment, d'après l'info trafic.", "Station not served at the moment, according to traffic info."), fontSize = 14.sp, color = AlertRed, modifier = Modifier.padding(bottom = 6.dp))
            }
            LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                if (b.loading) {
                    item { Hint(tr("Calcul des départs…", "Calculating departures…"), Modifier.padding(vertical = 12.dp)) }
                } else if (b.soon.isEmpty()) {
                    val none = if (b.later.isEmpty()) tr("Aucun départ dans les prochaines 24 heures.", "No departures in the next 24 hours.") else tr("Aucun départ dans les deux heures.", "No departures in the next two hours.")
                    item { Hint(b.day?.let { endedNote(b.ended, it) } ?: none, Modifier.padding(vertical = 12.dp)) }
                }
                items(b.soon) { BoardLine(it, b.now, s, vm) }
                if (b.later.isNotEmpty()) {
                    // Rien avant : les départs suivants se lisent tout de suite.
                    if (b.soon.isEmpty() || showLater) {
                        item { SectionTitle(tr("Plus tard", "Later"), Modifier.padding(top = 14.dp, bottom = 2.dp)) }
                        items(b.later) { BoardLine(it, b.now, s, vm) }
                    } else {
                        item {
                            TextButton(onClick = { showLater = true }, contentPadding = PaddingValues(horizontal = 4.dp)) {
                                Text(tr("Voir les départs plus tard", "Show later departures"), color = Forest)
                            }
                        }
                    }
                }
            }
            Button(
                onClick = { vm.goTo(b.station) },
                colors = ButtonDefaults.buttonColors(containerColor = Forest),
                modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp).height(52.dp),
            ) { Text(tr("Aller à cette gare", "Go to this station"), fontSize = 16.sp) }
        }
    }
}

/** « RER A vers Cergy », le prochain départ en grand, les deux suivants dessous. */
@Composable
private fun BoardLine(r: BoardRow, now: Int, s: PlannerState, vm: PlannerViewModel) {
    Row(Modifier.fillMaxWidth().padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
        s.lines[r.line]?.let { LineBadge(it, large = true) }
        Spacer(Modifier.width(12.dp))
        Text(
            tr("vers ${vm.station(r.direction)?.name ?: "?"}", "to ${vm.station(r.direction)?.name ?: "?"}"),
            fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Ink,
            maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End) {
            val first = r.departs.first()
            Text(formatWait(first - now, first.toUInt()), fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Forest)
            if (r.departs.size > 1) {
                Text(r.departs.drop(1).joinToString(" · ") { clockTime(it) }, fontSize = 13.sp, color = Muted)
            }
        }
    }
    HorizontalDivider(color = Hairline)
}

/** « 0:12 » : le jour se devine, l'écran ne va pas au-delà de 24 h. */
private fun clockTime(minutes: Int): String = formatTime((minutes % 1440).toUInt())
