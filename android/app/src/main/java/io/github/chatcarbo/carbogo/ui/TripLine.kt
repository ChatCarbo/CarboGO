package io.github.chatcarbo.carbogo.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.chatcarbo.carbogo.Crowd
import io.github.chatcarbo.carbogo.Fare
import io.github.chatcarbo.carbogo.Fares
import io.github.chatcarbo.carbogo.LOCAL_ZONE
import io.github.chatcarbo.carbogo.PlannerState
import io.github.chatcarbo.carbogo.Severity
import io.github.chatcarbo.carbogo.core.LegType
import io.github.chatcarbo.carbogo.core.PlanInfo
import io.github.chatcarbo.carbogo.core.StationInfo
import io.github.chatcarbo.carbogo.duration
import io.github.chatcarbo.carbogo.rainOn
import io.github.chatcarbo.carbogo.tr
import java.time.LocalDate

enum class NoticeTone { ALERT, WARN, GOOD }

/**
 * Un avertissement sur un trajet. [inStep] : le détail le montre déjà à l'étape concernée.
 * [more] : ce que le détail ajoute au texte de la liste.
 */
data class TripNotice(
    val text: String,
    val tone: NoticeTone = NoticeTone.WARN,
    val inStep: Boolean = false,
    val more: String = "",
    val icon: ImageVector = Icons.Filled.Warning,
)

/**
 * Avertissements d'un trajet, le plus important d'abord. La liste n'en montre qu'un, le premier ;
 * le détail les montre tous. [detour] : « Évite RER B (interrompu) » pour un contournement.
 */
fun tripNotices(plan: PlanInfo, s: PlannerState, station: (UInt?) -> StationInfo?, detour: String? = null): List<TripNotice> = buildList {
    plan.legs.mapNotNull { it.line }.distinct().filter { s.lineAlerts[it] == Severity.BLOCKING }.mapNotNull { s.lines[it] }
        .takeIf { it.isNotEmpty() }
        ?.let { cut -> add(TripNotice(tr("${cut.joinToString(", ") { lineLabel(it) }} : trafic interrompu", "${cut.joinToString(", ") { lineLabel(it) }}: service suspended"), NoticeTone.ALERT)) }
    plan.legs.firstOrNull { it.kind == LegType.RIDE }?.let { legLive(it, s, station(it.direction)?.name) }?.match?.let { v ->
        val delay = v.delayMin ?: 0
        if (v.cancelled) {
            add(TripNotice(tr("Départ supprimé", "Departure cancelled"), NoticeTone.ALERT, inStep = true))
        } else if (delay >= 2) {
            add(TripNotice(tr("Retardé de $delay min, départ ${clock(v.expectedS)}", "Delayed by $delay min, leaves ${clock(v.expectedS)}"), NoticeTone.ALERT, inStep = true))
        }
    }
    // Une seule, la plus menacée ; le détail dit à chaque étape de quoi il s'agit.
    val change = tightChanges(plan, s, station).maxByOrNull { it.risk }
        ?.let { TripNotice("${it.risk.title}${station(plan.legs[it.leg].fromStation)?.let { st -> tr(" à ${st.name}", " at ${st.name}") }.orEmpty()}", it.tone, inStep = true) }
    change?.takeIf { it.tone == NoticeTone.ALERT }?.let(::add)
    detour?.let { add(TripNotice(it, NoticeTone.GOOD)) }
    if (s.needsBooking(plan)) add(TripNotice(tr("Réservation obligatoire", "Booking required"), inStep = true))
    change?.takeIf { it.tone == NoticeTone.WARN }?.let(::add)
    if (!s.needsBooking(plan) && s.plans.any(s::needsBooking)) add(TripNotice(tr("Sans réservation", "No booking"), NoticeTone.GOOD, inStep = true))
    rainNotice(plan, s)?.let(::add)
    when (Crowd.peak(plan.legs)) {
        3 -> add(TripNotice(tr("Trajet chargé", "Busy trip")))
        4 -> add(TripNotice(tr("Trajet très chargé", "Very busy trip")))
    }
}

/** « Pluie probable à l'arrivée », et dans le détail « : 4 min dehors ». Rien s'il ne doit pas pleuvoir. */
fun rainNotice(plan: PlanInfo, s: PlannerState): TripNotice? {
    val spell = rainOn(plan, LocalDate.now(LOCAL_ZONE).plusDays(s.dayOffset.toLong()), LOCAL_ZONE, s.rain) ?: return null
    val where = when {
        spell.atStart -> tr("au départ", "when you leave")
        spell.atEnd -> tr("à l'arrivée", "when you arrive")
        else -> tr("vers ${formatTime(spell.minute.toUInt())}", "around ${formatTime(spell.minute.toUInt())}")
    }
    return TripNotice(tr("Pluie probable $where", "Rain likely $where"), more = tr(" : ${formatDuration(spell.minutes)} dehors", ": ${formatDuration(spell.minutes)} outdoors"), icon = CarboIcons.Rain)
}

@Composable
fun NoticeRow(n: TripNotice, full: Boolean = false) {
    val color = when (n.tone) {
        NoticeTone.ALERT -> AlertRed
        NoticeTone.WARN -> WarnText
        NoticeTone.GOOD -> Forest
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (n.tone != NoticeTone.GOOD) {
            Icon(n.icon, null, tint = color, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(6.dp))
        }
        Text(if (full) n.text + n.more else n.text, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = color)
    }
}

/** « Navigo + Rémi » : les abonnements du trajet, sur chaque trajet de la liste ; null à pied ou à vélo. */
fun faresLabel(fares: List<Fare>): String? = fares.takeIf { it.isNotEmpty() }?.joinToString(" + ") { it.name }?.replaceFirstChar(Char::uppercase)

/** Détail : une ligne si Navigo suffit, sinon chaque abonnement avec les lignes où il sert. */
@Composable
fun FaresBox(fares: List<Fare>) {
    if (fares.isEmpty()) return
    if (fares.singleOrNull()?.name == Fares.NAVIGO) {
        Hint(tr("Couvert par le forfait Navigo", "Covered by the Navigo pass"), Modifier.padding(bottom = 6.dp))
        return
    }
    Column(Modifier.padding(bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(tr("Abonnements et billets", "Passes and tickets"), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Ink)
        fares.forEach { f ->
            Text(
                tr("${f.name.replaceFirstChar(Char::uppercase)} : ${f.lines.map(::lineLabel).distinct().joinToString(", ")}", "${f.name.replaceFirstChar(Char::uppercase)}: ${f.lines.map(::lineLabel).distinct().joinToString(", ")}"),
                fontSize = 14.sp, color = Ink,
            )
        }
        Hint(tr("À vérifier avant d'acheter : dans les trains, un abonnement régional vaut souvent pour un seul parcours.", "Check before you buy: on trains, a regional pass is often valid for a single route only."))
    }
}

/** Détail : les avertissements du trajet, dans un seul cadre. */
@Composable
fun NoticeBox(notices: List<TripNotice>) {
    val calm = notices.all { it.tone == NoticeTone.GOOD }
    Column(
        Modifier.padding(bottom = 14.dp).fillMaxWidth()
            .background(if (calm) GreenSoft else WarnSoft, RoundedCornerShape(14.dp))
            .padding(horizontal = 14.dp, vertical = 11.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) { notices.forEach { NoticeRow(it, full = true) } }
}

/**
 * Un trajet de la liste, dans son cadre : la durée en grand, les lignes, les heures, les abonnements
 * ([fares]) et un avertissement au plus.
 * [main] : le meilleur de l'onglet, en vert.
 */
@Composable
fun TripLine(
    plan: PlanInfo,
    main: Boolean,
    detail: String?,
    notice: TripNotice?,
    fares: String? = null,
    onClick: () -> Unit,
    lead: @Composable () -> Unit,
) {
    val minutes = duration(plan)
    val color = if (main) Forest else Ink
    PlainCard(Modifier.padding(top = 8.dp)) {
        Row(
            Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(start = 14.dp, end = 10.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Duration(minutes, color, Modifier.width(76.dp))
            Spacer(Modifier.width(6.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) { lead() }
                Text(
                    listOfNotNull("${formatTime(plan.depart)} → ${formatTime(plan.arrive)}", detail).joinToString(" · "),
                    fontSize = 14.sp, color = Muted,
                )
                fares?.let { Text(it, fontSize = 14.sp, color = Muted) }
                notice?.let { NoticeRow(it) }
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = Muted)
        }
    }
}

/** « 25 min » en grand jusqu'à 99 min, « 2 h 05 » au-delà. */
@Composable
private fun Duration(minutes: Int, color: Color, modifier: Modifier) {
    Row(modifier) {
        if (minutes < 100) {
            Text("$minutes", fontSize = 30.sp, fontWeight = FontWeight.Bold, color = color, modifier = Modifier.alignByBaseline())
            Spacer(Modifier.width(3.dp))
            Text("min", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = color, modifier = Modifier.alignByBaseline())
        } else {
            Text(formatDuration(minutes), fontSize = 21.sp, fontWeight = FontWeight.Bold, color = color, maxLines = 1)
        }
    }
}
