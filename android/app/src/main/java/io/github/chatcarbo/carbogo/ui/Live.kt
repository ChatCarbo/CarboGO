package io.github.chatcarbo.carbogo.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.chatcarbo.carbogo.Changes
import io.github.chatcarbo.carbogo.Disruption
import io.github.chatcarbo.carbogo.LiveMatch
import io.github.chatcarbo.carbogo.Outage
import io.github.chatcarbo.carbogo.LOCAL_ZONE
import io.github.chatcarbo.carbogo.PlannerState
import io.github.chatcarbo.carbogo.PlannerViewModel
import io.github.chatcarbo.carbogo.RegionalLive
import io.github.chatcarbo.carbogo.Severity
import io.github.chatcarbo.carbogo.TightChange
import io.github.chatcarbo.carbogo.Visit
import io.github.chatcarbo.carbogo.tr
import io.github.chatcarbo.carbogo.core.LegInfo
import io.github.chatcarbo.carbogo.core.LineInfo
import io.github.chatcarbo.carbogo.core.PlanInfo
import io.github.chatcarbo.carbogo.core.StationInfo
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** Perturbation en cours par ligne, lue par [LineBadge] pour sa pastille « i ». */
val LocalLineAlerts = compositionLocalOf<Map<UInt, Severity>> { emptyMap() }

val AlertRed = Color(0xFFC62828)
val AlertOrange = Color(0xFFE07B00)

fun severityColor(s: Severity): Color = if (s == Severity.BLOCKING) AlertRed else AlertOrange

/**
 * Pastille « i » orange (perturbation) ou rouge (interruption). Le « i » est dessiné : écrit en
 * texte, sa ligne dépassait la pastille et seul un point blanc restait visible.
 */
@Composable
fun AlertDot(s: Severity, modifier: Modifier = Modifier) {
    val label = severityLabel(s)
    Canvas(modifier.size(14.dp).semantics { contentDescription = label }) {
        val u = size.minDimension / 14f
        drawCircle(Color.White)
        drawCircle(severityColor(s), radius = 5.75f * u)
        drawCircle(Color.White, radius = 0.95f * u, center = Offset(center.x, 4.3f * u))
        drawLine(Color.White, Offset(center.x, 6.7f * u), Offset(center.x, 9.9f * u), strokeWidth = 1.6f * u, cap = StrokeCap.Round)
    }
}

/** Mot qui accompagne la pastille, à l'écran et pour le lecteur d'écran. */
fun severityLabel(s: Severity): String =
    if (s == Severity.BLOCKING) tr("Interrompu", "Suspended") else tr("Perturbé", "Disrupted")

/** Temps réel d'une étape : le passage prévu (s'il est reconnu) et les suivants sur la même ligne. */
data class LegLive(val match: Visit?, val next: List<Visit>)

private val HM: DateTimeFormatter = DateTimeFormatter.ofPattern("H:mm")

fun clock(epochS: Long): String = Instant.ofEpochSecond(epochS).atZone(LOCAL_ZONE).format(HM)

/** [terminus] : nom du terminus de l'étape, pour écarter un train de sens inverse (C39). */
fun legLive(leg: LegInfo, s: PlannerState, terminus: String?): LegLive? {
    if (s.dayOffset != 0) return null
    val station = leg.fromStation ?: return null
    val lineId = leg.line?.let { s.lines[it]?.id } ?: return null
    val visits = s.live[station]?.visits?.filter { it.line == lineId } ?: return null
    if (visits.isEmpty()) return null
    val planned = LocalDate.now(LOCAL_ZONE).atStartOfDay(LOCAL_ZONE).plusMinutes(leg.depart.toLong()).toEpochSecond()
    val match = LiveMatch.match(visits, lineId, planned, terminus, leg.tripId)
    val now = System.currentTimeMillis() / 1000
    return LegLive(match, visits.filter { !it.cancelled && it.expectedS >= now - 30 }.take(3))
}

/** Correspondances serrées d'un trajet ; pendant « Y aller », celles que le guidage voit encore venir. */
fun tightChanges(plan: PlanInfo, s: PlannerState, station: (UInt?) -> StationInfo?): List<TightChange> {
    s.guide?.takeIf { s.following && plan == s.selectedPlan }?.let { return it.changes }
    return Changes.of(plan.legs) { leg ->
        legLive(leg, s, station(leg.direction)?.name)?.match?.takeIf { !it.cancelled }?.delayMin?.coerceIn(-3, 60) ?: 0
    }
}

/** « Correspondance serrée : 5 min pour changer. Suivant à 9:12 », à l'étape où l'on monte. */
@Composable
fun ChangeNote(c: TightChange) {
    NoticeRow(TripNotice(c.risk.title, c.tone, more = c.detail.takeIf { it.isNotEmpty() }?.let { tr(" : $it", ": $it") }.orEmpty()), full = true)
}

val TightChange.tone: NoticeTone get() = if (risk == TightChange.Risk.TIGHT) NoticeTone.WARN else NoticeTone.ALERT

/** « à l'heure » (vert), « retardé 22:50 » ou « supprimé » (rouge). */
@Composable
fun MatchStatus(v: Visit) {
    val delay = v.delayMin ?: 0
    val (text, color) = when {
        v.cancelled -> tr("supprimé", "cancelled") to AlertRed
        delay >= 2 -> tr("retardé ${clock(v.expectedS)} (+$delay min)", "delayed ${clock(v.expectedS)} (+$delay min)") to AlertRed
        else -> tr("à l'heure", "on time") to Forest
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(7.dp).background(color, CircleShape))
        Spacer(Modifier.width(4.dp))
        Text(text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = color)
    }
}

/** Temps réel en panne : un seul message, au-dessus des trajets ou des étapes. */
@Composable
fun LiveOutage(s: PlannerState) {
    if (s.dayOffset != 0) return
    s.liveError?.let { Hint(Outage.arrivals(it, s.personalKey), Modifier.padding(bottom = 8.dp)) }
}

/** Ligne temps réel d'une étape dans le détail : état du départ et prochains passages. */
@Composable
fun LegLiveRow(leg: LegInfo, s: PlannerState, terminus: String?) {
    val live = legLive(leg, s, terminus)
    val station = leg.fromStation
    val lineId = leg.line?.let { s.lines[it]?.id }
    val here = station?.let { s.live[it] }
    when {
        live != null -> Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            live.match?.let { MatchStatus(it) }
            if (live.next.isNotEmpty()) {
                val now = System.currentTimeMillis() / 1000
                val parts = live.next.map { v ->
                    val min = ((v.expectedS - now) / 60).coerceAtLeast(0)
                    (if (min == 0L) tr("à quai", "now") else "$min min") + (v.platform?.let { tr(" (quai $it)", " (platform $it)") } ?: "")
                }
                Text(tr("En direct : ", "Live: ") + parts.joinToString(" · "), fontSize = 13.sp, color = Ink)
            }
        }
        s.dayOffset == 0 && !s.regionalLive && regional(lineId) ->
            Hint(tr("Temps réel coupé dans Réglages : horaire prévu.", "Real time is off in Settings: scheduled time."))
        // La raison est donnée une fois, en haut du trajet ([LiveOutage]).
        s.dayOffset == 0 && here != null && lineId in here.without ->
            Hint(tr("Pas de temps réel sur ce réseau : horaire prévu.", "No real time on this network: scheduled time."))
        s.dayOffset == 0 && here != null && (lineId in here.failed || here.error != null && !regional(lineId)) ->
            Hint(tr("Temps réel indisponible : horaire prévu.", "Real time unavailable: scheduled time."))
        // Course connue du réseau, mais pas encore partie ou véhicule sans suivi.
        s.realtime && s.dayOffset == 0 && here != null ->
            Hint(
                if (regional(lineId)) tr("Pas encore suivi en direct : horaire prévu.", "Not tracked live yet: scheduled time.")
                else tr("Pas de passage en direct pour cette ligne : horaire théorique.", "No live times for this line: scheduled time."),
            )
    }
}

private fun regional(lineId: String?): Boolean = lineId != null && RegionalLive.isRegional(lineId)

/** Perturbations en cours d'une ligne, dépliables, avec le message officiel IDFM. */
@Composable
fun LineAlerts(line: LineInfo, s: PlannerState) {
    val t = s.traffic ?: return
    val list = t.active(line.id)
    list.forEach { (d, _) -> DisruptionCard(d, line = null) }
}

@Composable
fun DisruptionCard(d: Disruption, line: LineInfo?) {
    var open by rememberSaveable(d.id) { mutableStateOf(false) }
    Surface(
        onClick = { open = !open },
        shape = RoundedCornerShape(12.dp),
        color = if (d.severity == Severity.BLOCKING) Color(0xFFFDECEC) else Color(0xFFFFF3E0),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                line?.let {
                    LineBadge(it)
                    Spacer(Modifier.width(8.dp))
                }
                AlertDot(d.severity)
                Spacer(Modifier.width(6.dp))
                Text(
                    d.title.ifBlank { if (d.severity == Severity.BLOCKING) tr("Trafic interrompu", "Service suspended") else tr("Trafic perturbé", "Service disrupted") },
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Ink,
                    maxLines = if (open) 4 else 2,
                    modifier = Modifier.weight(1f),
                )
            }
            if (open && d.message.isNotBlank()) Text(d.message, fontSize = 13.sp, color = Ink)
            if (!open && d.message.isNotBlank()) Text(tr("Voir le message", "Show message"), fontSize = 12.sp, color = Muted)
        }
    }
}

/**
 * Temps réel des régions : ce que le téléphone télécharge lui-même, avec un avertissement
 * pour qu'un petit forfait pense à le couper. Mesures : docs/v2/temps-reel-regions.md.
 */
@Composable
internal fun RegionalLiveSwitch(on: Boolean, onChange: (Boolean) -> Unit) {
    SwitchRow(tr("Temps réel hors Île-de-France", "Real time outside the Paris region"), on, onChange)
    Hint(tr("Retards des trains et des bus, téléchargés tant qu'un trajet est affiché.", "Train and bus delays, downloaded while a trip is shown."))
    Text(
        tr("Petit forfait ? Désactive-le : souvent moins de 1 Mo en 15 minutes, mais jusqu'à 15 Mo dans quelques villes, comme Bordeaux.", "Small data plan? Turn it off: often less than 1 MB in 15 minutes, but up to 15 MB in a few cities, such as Bordeaux."),
        fontSize = 13.sp, color = WarnText,
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp).background(WarnSoft, RoundedCornerShape(10.dp)).padding(horizontal = 10.dp, vertical = 8.dp),
    )
}

/** Réglages → Temps réel : régions, état du relais et clé PRIM personnelle en secours. */
@Composable
fun RealtimePrefs(s: PlannerState, vm: PlannerViewModel) {
    RegionalLiveSwitch(s.regionalLive, vm::setRegionalLive)
    HorizontalDivider(color = Hairline, modifier = Modifier.padding(vertical = 4.dp))
    Text("Île-de-France", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Ink)
    Hint(
        when {
            s.personalKey -> tr("Ta clé PRIM est utilisée, avec ton propre quota.", "Your PRIM key is used, with your own quota.")
            s.relayConfigured -> tr("Par le relais CarboGO, sans compte.", "Through the CarboGO relay, no account needed.")
            else -> tr("Relais CarboGO pas encore en service : ajoute ta clé PRIM.", "CarboGO relay not in service yet: add your PRIM key.")
        },
    )
    var key by remember { mutableStateOf("") }
    OutlinedTextField(
        value = key,
        onValueChange = { key = it.trim() },
        label = { Text(if (s.personalKey) tr("Remplacer ma clé PRIM", "Replace my PRIM key") else tr("Ma clé PRIM (facultatif)", "My PRIM key (optional)")) },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        // Le bouton n'apparaît qu'avec une clé à enregistrer.
        trailingIcon = if (key.length >= 16) {
            { TextButton(onClick = { vm.setPersonalKey(key); key = "" }) { Text(tr("Enregistrer", "Save"), color = Forest) } }
        } else {
            null
        },
        modifier = Modifier.fillMaxWidth(),
    )
    Hint(tr("Compte gratuit sur prim.iledefrance-mobilites.fr. La clé reste chiffrée sur ce téléphone et n'est envoyée qu'à PRIM.", "Free account at prim.iledefrance-mobilites.fr. The key stays encrypted on this phone and is only sent to PRIM."))
    if (s.personalKey) OutlinedButton(onClick = { vm.setPersonalKey(null) }) { Text(tr("Retirer ma clé", "Remove my key"), color = Navy) }
}
