package io.github.chatcarbo.carbogo.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.chatcarbo.carbogo.BuildConfig
import io.github.chatcarbo.carbogo.LOCAL_ZONE
import io.github.chatcarbo.carbogo.NetworkTrust
import io.github.chatcarbo.carbogo.PlannerState
import io.github.chatcarbo.carbogo.Report
import io.github.chatcarbo.carbogo.ReportKind
import io.github.chatcarbo.carbogo.fullDate
import io.github.chatcarbo.carbogo.tr
import io.github.chatcarbo.carbogo.core.PlanInfo
import java.time.LocalDate

/** Réseaux du trajet : vérifiés par un vrai trajet, comparés au calculateur officiel, ou « au mieux ». */
@Composable
internal fun NetworkTrustNote(trust: NetworkTrust) {
    Column(Modifier.padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (trust.verified.isNotEmpty()) Hint(tr("Vérifié par un vrai trajet : ${NetworkTrust.names(trust.verified)}", "Checked on a real trip: ${NetworkTrust.names(trust.verified)}"))
        if (trust.compared.isNotEmpty()) {
            Hint(tr("Comparé au calculateur officiel : ${NetworkTrust.names(trust.compared)}. Pas encore contrôlé à bord.", "Compared with the official planner: ${NetworkTrust.names(trust.compared)}. Not checked on board yet."))
        }
        if (trust.bestEffort.isNotEmpty()) {
            Hint(tr("Au mieux : ${trust.bestEffort.joinToString(", ")}. Horaires publiés par le réseau, pas encore contrôlés à bord.", "Best effort: ${trust.bestEffort.joinToString(", ")}. Timetables published by the network, not checked on board yet."))
        }
    }
}

/** « Signaler une erreur » : le texte exact est affiché, et rien ne part sans toucher « Ouvrir GitHub ». */
@Composable
internal fun ReportDialog(plan: PlanInfo, s: PlannerState, stop: (UInt?) -> String?, onClose: () -> Unit) {
    val context = LocalContext.current
    val rides = remember(plan) { plan.legs.mapNotNull { leg -> leg.line?.let(s.lines::get)?.let { leg to it } } }
    if (rides.isEmpty()) return
    // Gardé à l'ouverture : le jour affiché ne change pas si minuit passe.
    val today = remember { LocalDate.now(LOCAL_ZONE) }
    var kind by remember { mutableStateOf(ReportKind.TIME) }
    var chosen by remember { mutableIntStateOf(0) }
    var withRide by remember { mutableStateOf(false) }
    val (leg, line) = rides[chosen.coerceIn(rides.indices)]
    val day = fullDate(today.plusDays(s.dayOffset.toLong()))
    val ride = "${stop(leg.fromStation) ?: "?"} → ${stop(leg.toStation) ?: "?"}, " +
        tr("le $day, départ prévu ${formatTime(leg.depart)}, arrivée prévue ${formatTime(leg.arrive)}", "$day, scheduled departure ${formatTime(leg.depart)}, scheduled arrival ${formatTime(leg.arrive)}")
    val report = Report.of(kind, line, NetworkTrust.label(line, s), BuildConfig.VERSION_NAME, s.dataVersion, ride.takeIf { withRide })
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(tr("Signaler une erreur", "Report an error")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ReportKind.entries.forEach { k -> FilterChip(selected = k == kind, onClick = { kind = k }, label = { Text(k.label) }) }
                }
                if (rides.size > 1) {
                    Text(tr("Sur quelle ligne ?", "On which line?"), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Ink)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        rides.forEachIndexed { i, (_, l) -> FilterChip(selected = i == chosen, onClick = { chosen = i }, label = { Text(lineLabel(l)) }) }
                    }
                }
                Row(Modifier.fillMaxWidth().clickable { withRide = !withRide }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = withRide, onCheckedChange = { withRide = it })
                    Text(tr("Joindre les arrêts, la date et l'heure de cette ligne", "Include the stops, date and time of this line"), fontSize = 14.sp, color = Ink)
                }
                Text(tr("Texte transmis", "Text sent"), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Ink)
                Text(report.text, fontSize = 13.sp, color = Ink, modifier = Modifier.fillMaxWidth().background(Mist, RoundedCornerShape(10.dp)).padding(10.dp))
                Hint(
                    tr("« Ouvrir GitHub » lui transmet ce texte. Il devient un ticket public seulement si tu le valides là-bas, ", "“Open GitHub” sends it this text. It only becomes a public issue if you submit it there, ") +
                        tr("avec un compte GitHub gratuit. N'y ajoute rien de personnel.", "with a free GitHub account. Do not add anything personal."),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val opened = runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(report.url))) }.isSuccess
                if (opened) onClose() else Toast.makeText(context, tr("Aucun navigateur : utilise « Copier »", "No browser: use “Copy”"), Toast.LENGTH_LONG).show()
            }) { Text(tr("Ouvrir GitHub", "Open GitHub"), color = Forest) }
        },
        dismissButton = {
            Row {
                TextButton(onClick = {
                    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(tr("Signalement CarboGO", "CarboGO report"), report.text))
                    Toast.makeText(context, tr("Texte copié", "Text copied"), Toast.LENGTH_SHORT).show()
                }) { Text(tr("Copier", "Copy"), color = Navy) }
                TextButton(onClick = onClose) { Text(tr("Annuler", "Cancel"), color = Navy) }
            }
        },
    )
}
