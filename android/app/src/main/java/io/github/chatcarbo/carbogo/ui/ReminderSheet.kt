package io.github.chatcarbo.carbogo.ui

import android.Manifest
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.chatcarbo.carbogo.Notifier
import io.github.chatcarbo.carbogo.PlannerState
import io.github.chatcarbo.carbogo.PlannerViewModel
import io.github.chatcarbo.carbogo.Reminder
import io.github.chatcarbo.carbogo.Reminders
import java.time.LocalDate

/** « 10 min avant », « 1 h avant » ou « Au moment de partir ». */
internal fun leadLabel(lead: Int): String = when {
    lead == 0 -> "Au moment de partir"
    lead % 60 == 0 -> "${lead / 60} h avant"
    else -> "$lead min avant"
}

/** « à 7:52 », « demain à 7:52 » ou « le 02/01 à 7:52 », dans l'heure du lieu de départ. */
internal fun reminderTime(r: Reminder, today: LocalDate = LocalDate.now(io.github.chatcarbo.carbogo.LOCAL_ZONE)): String {
    val total = r.minute - r.lead
    val date = LocalDate.ofEpochDay(r.day + Math.floorDiv(total, 1440))
    val time = "à ${formatTime(Math.floorMod(total, 1440).toUInt())}"
    return when (date) {
        today -> time
        today.plusDays(1) -> "demain $time"
        else -> "le %02d/%02d %s".format(date.dayOfMonth, date.monthValue, time)
    }
}

/** La cloche du détail : pleine quand un rappel est réglé, absente quand il est trop tard pour en demander un. */
@Composable
internal fun ReminderButton(s: PlannerState, vm: PlannerViewModel) {
    val set = vm.reminder(s)
    var open by remember { mutableStateOf(false) }
    if (set == null && !open && vm.reminderLeads(s).isEmpty()) return
    IconButton(onClick = { open = true }) {
        Icon(
            if (set != null) CarboIcons.BellOn else CarboIcons.Bell,
            set?.let { "Rappel ${reminderTime(it)}, modifier" } ?: "Me prévenir avant le départ",
            tint = if (set != null) Forest else Navy,
        )
    }
    if (open) ReminderDialog(set, s, vm) { open = false }
}

@Composable
private fun ReminderDialog(set: Reminder?, s: PlannerState, vm: PlannerViewModel, onClose: () -> Unit) {
    val context = LocalContext.current
    var refused by remember { mutableStateOf(false) }
    // Relu au retour des réglages d'Android.
    var exact by remember { mutableStateOf(Reminders.exact(context)) }
    LifecycleResumeEffect(Unit) {
        exact = Reminders.exact(context)
        if (Notifier.allowed(context)) refused = false
        onPauseOrDispose { }
    }
    fun choose(lead: Int) {
        vm.setReminder(lead)
        // Sinon la fenêtre reste, pour dire que l'heure ne sera pas exacte.
        if (exact) onClose()
    }
    var asked by remember { mutableStateOf<Int?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        refused = !ok
        if (ok) asked?.let(::choose)
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Me prévenir") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                // En haut : sous les choix, un petit écran le cacherait.
                if (refused) {
                    Hint("Android bloque les notifications de CarboGO : sans elles, pas de rappel.")
                    TextButton(onClick = {
                        runCatching {
                            context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
                        }
                    }) { Text("Autoriser les notifications", color = Forest) }
                } else if (set != null && !exact) {
                    Hint("Rappel ${reminderTime(set)}, mais Android peut le retarder, parfois d'une heure.")
                    TextButton(onClick = { Reminders.askExact(context) }) { Text("Autoriser les rappels à l'heure", color = Forest) }
                }
                vm.reminderLeads(s).forEach { lead ->
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(set?.lead == lead, role = Role.RadioButton) {
                            asked = lead
                            if (Build.VERSION.SDK_INT >= 33 && !Notifier.allowed(context)) launcher.launch(Manifest.permission.POST_NOTIFICATIONS) else choose(lead)
                        },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        RadioButton(selected = set?.lead == lead, onClick = null)
                        Text(leadLabel(lead), fontSize = 16.sp, color = Ink)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Fermer") } },
        dismissButton = set?.let { r -> { TextButton(onClick = { vm.removeReminder(r); onClose() }) { Text("Retirer le rappel") } } },
    )
}

/** Accueil : un rappel à venir ; un appui rouvre le trajet. */
@Composable
internal fun ReminderRow(r: Reminder, vm: PlannerViewModel) {
    Row(
        Modifier.fillMaxWidth().clickable { vm.openReminder(r) }.padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(CarboIcons.BellOn, null, tint = Forest, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text("Rappel ${reminderTime(r)}", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Ink)
            Text(r.trip, fontSize = 13.sp, color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        IconButton(onClick = { vm.removeReminder(r) }) { Icon(CarboIcons.Clear, "Retirer le rappel", tint = Muted, modifier = Modifier.size(16.dp)) }
    }
}
