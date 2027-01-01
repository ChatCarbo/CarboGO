package io.github.chatcarbo.carbogo.ui

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.chatcarbo.carbogo.LOCAL_ZONE
import io.github.chatcarbo.carbogo.PlannerState
import io.github.chatcarbo.carbogo.PlannerViewModel
import io.github.chatcarbo.carbogo.tr
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** « Partir maintenant », « Demain, partir à 8:40 », « Aujourd'hui, arriver à 18:00 ». */
fun whenLabel(s: PlannerState, today: LocalDate = LocalDate.now(LOCAL_ZONE)): String {
    val minutes = s.minutes ?: return tr("Partir maintenant", "Leave now")
    val verb = if (s.arriveBy) tr("arriver à", "arrive by") else tr("partir à", "leave at")
    return "${dayLabel(s.dayOffset, today.plusDays(s.dayOffset.toLong()))}, $verb ${formatTime(minutes.toUInt())}"
}

/** Panneau du jour et de l'heure ; rien n'est recherché avant « Voir les trajets ». */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WhenPanel(s: PlannerState, vm: PlannerViewModel, onClose: () -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Meadow,
    ) { WhenForm(s, vm, onClose) }
}

@Composable
internal fun WhenForm(s: PlannerState, vm: PlannerViewModel, onClose: () -> Unit) {
    val context = LocalContext.current
    var arriveBy by remember { mutableStateOf(s.arriveBy) }
    var day by remember { mutableIntStateOf(s.dayOffset) }
    // null : « maintenant », tant qu'on n'a rien changé.
    var picked by remember { mutableStateOf(s.minutes) }
    val shown = picked ?: vm.nowMinutes()
    val today = LocalDate.now(LOCAL_ZONE)
    fun shift(delta: Int) {
        val total = (day * 1440 + shown + delta).coerceIn(0, PlannerViewModel.MAX_DAYS_AHEAD * 1440 + 1439)
        day = total / 1440
        picked = total % 1440
    }
    Column(
        Modifier.navigationBarsPadding().padding(horizontal = 20.dp).padding(bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(Modifier.fillMaxWidth().background(GreenSoft, RoundedCornerShape(24.dp)).padding(4.dp)) {
            Segment(tr("Partir à", "Leave at"), !arriveBy, Modifier.weight(1f)) { arriveBy = false }
            Segment(tr("Arriver à", "Arrive by"), arriveBy, Modifier.weight(1f)) {
                // Une arrivée « maintenant » n'a pas de sens : dans une heure, à cinq minutes près.
                if (!arriveBy && picked == null) shift((shown + 60 + 4) / 5 * 5 - shown)
                arriveBy = true
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DayChoice(tr("Aujourd'hui", "Today"), day == 0, Modifier.weight(1f)) { day = 0 }
            DayChoice(tr("Demain", "Tomorrow"), day == 1, Modifier.weight(1f)) { day = 1; picked = shown }
            DayChoice(if (day > 1) dayLabel(day, today.plusDays(day.toLong())) else tr("Autre jour", "Another day"), day > 1, Modifier.weight(1f)) {
                val from = today.plusDays(day.toLong())
                DatePickerDialog(context, { _, y, m, d ->
                    day = ChronoUnit.DAYS.between(today, LocalDate.of(y, m + 1, d)).toInt().coerceIn(0, PlannerViewModel.MAX_DAYS_AHEAD)
                    picked = shown
                }, from.year, from.monthValue - 1, from.dayOfMonth).apply {
                    val zone = java.time.ZoneId.systemDefault()
                    datePicker.minDate = today.atStartOfDay(zone).toInstant().toEpochMilli()
                    datePicker.maxDate = today.plusDays(PlannerViewModel.MAX_DAYS_AHEAD.toLong()).atStartOfDay(zone).toInstant().toEpochMilli()
                }.show()
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            ShiftButton("− 15", tr("15 minutes plus tôt", "15 minutes earlier")) { shift(-15) }
            Box(
                Modifier.weight(1f).clickable(onClickLabel = tr("Choisir l'heure", "Choose the time")) {
                    TimePickerDialog(context, { _, h, m -> picked = h * 60 + m }, shown / 60, shown % 60, true).show()
                },
                contentAlignment = Alignment.Center,
            ) { Text(formatTime(shown.toUInt()), fontSize = 44.sp, fontWeight = FontWeight.Bold, color = Navy) }
            ShiftButton("+ 15", tr("15 minutes plus tard", "15 minutes later")) { shift(15) }
        }
        Button(
            onClick = {
                val minutes = picked
                if (minutes != null) vm.setWhen(day, minutes, arriveBy) else if (s.minutes != null) vm.resetTime()
                onClose()
            },
            colors = ButtonDefaults.buttonColors(containerColor = Forest),
            modifier = Modifier.fillMaxWidth().height(52.dp),
        ) { Text(tr("Voir les trajets", "Find trips"), fontSize = 16.sp) }
        if (s.minutes != null) {
            TextButton(onClick = { vm.resetTime(); onClose() }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                Text(tr("Partir maintenant", "Leave now"), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Forest)
            }
        }
    }
}

@Composable
private fun DayChoice(text: String, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = if (on) Forest else Color.White,
        border = BorderStroke(1.dp, if (on) Forest else Hairline),
        modifier = modifier.height(46.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = if (on) Color.White else Ink, maxLines = 1)
        }
    }
}

@Composable
private fun ShiftButton(text: String, action: String, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, contentPadding = PaddingValues(horizontal = 18.dp), border = BorderStroke(1.dp, Hairline), modifier = Modifier.height(48.dp)) {
        Text(text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Ink, modifier = Modifier.semantics { contentDescription = action })
    }
}
