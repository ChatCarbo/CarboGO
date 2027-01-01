package io.github.chatcarbo.carbogo.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.chatcarbo.carbogo.GuideState
import io.github.chatcarbo.carbogo.LOCAL_ZONE
import io.github.chatcarbo.carbogo.PlannerState
import io.github.chatcarbo.carbogo.PlannerViewModel
import io.github.chatcarbo.carbogo.Rain
import io.github.chatcarbo.carbogo.StationExit
import io.github.chatcarbo.carbogo.core.LegInfo
import io.github.chatcarbo.carbogo.core.LegType
import io.github.chatcarbo.carbogo.core.PlanInfo
import io.github.chatcarbo.carbogo.rainyMinutes
import io.github.chatcarbo.carbogo.tr
import java.time.LocalDate

/** « Y aller » : une seule consigne, en grand, en haut de la carte (la notification dit la même chose). */
@Composable
internal fun GuideBanner(g: GuideState, s: PlannerState, modifier: Modifier = Modifier) {
    val leg = s.selectedPlan?.legs?.getOrNull(g.leg)
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = Forest,
        contentColor = Color.White,
        shadowElevation = 8.dp,
        modifier = modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 12.dp).padding(top = 12.dp),
    ) {
        Column(Modifier.padding(horizontal = 18.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val line = leg?.line?.let(s.lines::get)
                when {
                    line != null -> LineBadge(line, large = true)
                    leg?.kind == LegType.BIKE -> Icon(CarboIcons.Bike, null, Modifier.size(28.dp))
                    else -> Icon(CarboIcons.Walk, null, Modifier.size(28.dp))
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(g.headline, fontSize = 24.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold)
                    Text(g.place, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                }
            }
            if (leg != null && g.stopsLeft != null) RideProgress(leg.stations.size, g.stopsLeft)
        }
    }
}

/** Avancement jusqu'à la descente : un trait, et un point par arrêt quand ils tiennent. */
@Composable
private fun RideProgress(stops: Int, left: Int) {
    val last = (stops - 1).coerceAtLeast(1)
    val at = (last - left).coerceIn(0, last)
    Canvas(Modifier.fillMaxWidth().height(12.dp)) {
        val r = 4.dp.toPx()
        val y = size.height / 2
        fun x(i: Int) = r + (size.width - 2 * r) * i / last
        val rest = Color.White.copy(alpha = 0.45f)
        drawLine(rest, Offset(x(0), y), Offset(x(last), y), strokeWidth = 4.dp.toPx(), cap = StrokeCap.Round)
        if (at > 0) drawLine(Color.White, Offset(x(0), y), Offset(x(at), y), strokeWidth = 4.dp.toPx(), cap = StrokeCap.Round)
        if (last <= MAX_DOTS) (0 until last).forEach { drawCircle(if (it <= at) Color.White else Color(0xFFA5C4AE), r, Offset(x(it), y)) }
        drawCircle(Color.White, 6.dp.toPx(), Offset(size.width - 6.dp.toPx(), y))
    }
}

private const val MAX_DOTS = 14

/** « Ensuite » : les deux étapes d'après, ou l'arrivée. */
@Composable
internal fun UpNext(g: GuideState, plan: PlanInfo, s: PlannerState, vm: PlannerViewModel) {
    val next = plan.legs.withIndex().drop(g.leg + 1).take(2)
    Column(Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(tr("Ensuite", "Then"), fontSize = 13.sp, color = Muted)
        next.forEach { (i, leg) ->
            NextStep(leg, s, vm)
            g.changes.firstOrNull { it.leg == i }?.let { ChangeNote(it) }
        }
        if (next.size < 2) {
            val name = vm.station(plan.legs.lastOrNull()?.toStation)?.label ?: endpointName(s.to)
            StepRow(CarboIcons.Flag, tr("Arrivée : $name", "Arrive at $name"))
        }
    }
}

@Composable
private fun NextStep(leg: LegInfo, s: PlannerState, vm: PlannerViewModel) {
    val time = formatDuration((leg.arrive - leg.depart).toInt())
    when (leg.kind) {
        LegType.RIDE -> Row(Modifier.heightIn(min = 28.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            leg.line?.let(s.lines::get)?.let { LineBadge(it) }
            Text(
                listOfNotNull(vm.station(leg.direction)?.name?.let { tr("vers $it", "to $it") }, tr("à ${formatTime(leg.depart)}", "at ${formatTime(leg.depart)}")).joinToString(" "),
                fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Ink,
            )
        }
        LegType.TRANSFER -> StepRow(CarboIcons.Walk, tr("Correspondance, $time", "Change, $time"))
        LegType.BIKE -> StepRow(CarboIcons.Bike, tr("$time à vélo", "$time by bike"), rain = rainAhead(leg, s))
        LegType.WALK -> {
            leg.exit?.let { StepRow(CarboIcons.Exit, StationExit.label(it)) }
            StepRow(CarboIcons.Walk, tr("$time à pied", "$time walk"), rain = rainAhead(leg, s))
        }
    }
}

private fun rainAhead(leg: LegInfo, s: PlannerState): Boolean =
    rainyMinutes(leg, LocalDate.now(LOCAL_ZONE).plusDays(s.dayOffset.toLong()), LOCAL_ZONE, s.rain).size >= Rain.MIN_MINUTES

@Composable
private fun StepRow(icon: ImageVector, text: String, rain: Boolean = false) {
    Row(Modifier.heightIn(min = 28.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = Navy, modifier = Modifier.width(22.dp))
        Text(text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Ink, modifier = Modifier.padding(start = 10.dp).weight(1f))
        if (rain) NoticeRow(TripNotice(tr("Pluie probable", "Likely rain"), icon = CarboIcons.Rain))
    }
}
