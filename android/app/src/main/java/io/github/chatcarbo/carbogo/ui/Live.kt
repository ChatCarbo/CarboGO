package io.github.chatcarbo.carbogo.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import io.github.chatcarbo.carbogo.Disruption
import io.github.chatcarbo.carbogo.LiveMatch
import io.github.chatcarbo.carbogo.Outage
import io.github.chatcarbo.carbogo.PARIS
import io.github.chatcarbo.carbogo.PlannerState
import io.github.chatcarbo.carbogo.PlannerViewModel
import io.github.chatcarbo.carbogo.Severity
import io.github.chatcarbo.carbogo.Visit
import io.github.chatcarbo.carbogo.core.LegInfo
import io.github.chatcarbo.carbogo.core.LineInfo
import io.github.chatcarbo.carbogo.Lang
import io.github.chatcarbo.carbogo.tr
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

fun clock(epochS: Long): String = Instant.ofEpochSecond(epochS).atZone(PARIS).format(HM)

/** [terminus] : nom du terminus de l'étape, pour écarter un train de sens inverse (C39). */
fun legLive(leg: LegInfo, s: PlannerState, terminus: String?): LegLive? {
    if (s.dayOffset != 0) return null
    val station = leg.fromStation ?: return null
    val lineId = leg.line?.let { s.lines[it]?.id } ?: return null
    val visits = s.live[station]?.visits?.filter { it.line == lineId } ?: return null
    if (visits.isEmpty()) return null
    val planned = LocalDate.now(PARIS).atStartOfDay(PARIS).plusMinutes(leg.depart.toLong()).toEpochSecond()
    val match = LiveMatch.match(visits, lineId, planned, terminus, leg.tripId)
    val now = System.currentTimeMillis() / 1000
    return LegLive(match, visits.filter { !it.cancelled && it.expectedS >= now - 30 }.take(3))
}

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
        // La raison est donnée une fois, en haut du trajet ([LiveOutage]).
        s.dayOffset == 0 && station != null && s.live[station]?.error != null ->
            Hint(tr("Temps réel indisponible : horaire prévu.", "Real time unavailable: scheduled time."))
        s.realtime && s.dayOffset == 0 && station != null && s.live.containsKey(station) ->
            Hint(tr("Pas de passage en direct pour cette ligne : horaire théorique.", "No live times for this line: scheduled time."))
    }
}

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

/** Écran « État du trafic » : toutes les lignes perturbées, les interruptions d'abord. */
@Composable
fun TrafficScreen(s: PlannerState, vm: PlannerViewModel) {
    Surface(color = Meadow, modifier = Modifier.fillMaxSize()) {
        Column(
            Modifier.statusBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { vm.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("Retour", "Back"), tint = Navy) }
                Text(tr("État du trafic", "Service status"), fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Navy, modifier = Modifier.weight(1f))
                TextButton(onClick = { vm.refreshTraffic(force = true) }) { Text(tr("Actualiser", "Refresh"), color = Forest) }
            }
            val t = s.traffic
            if (!s.realtime) {
                Hint(tr("Temps réel non configuré : ajoutez votre clé PRIM dans Réglages → Temps réel.", "Real time not set up: add your PRIM key in Settings → Real time."))
                return@Column
            }
            s.trafficError?.let { Text(Outage.traffic(it, s.personalKey), fontSize = 14.sp, color = AlertRed) }
            if (t == null) {
                if (s.trafficError == null) Hint(tr("Info trafic pas encore reçue. Vérifiez la connexion puis « Actualiser ».", "Traffic info not received yet. Check your connection, then “Refresh”."))
                return@Column
            }
            val ageMin = ((System.currentTimeMillis() - t.updatedMs) / 60_000).coerceAtLeast(0)
            Hint(tr("Info trafic IDFM de ${clock(t.updatedMs / 1000)}", "IDFM traffic info from ${clock(t.updatedMs / 1000)}") + if (ageMin >= 10) tr(" (il y a $ageMin min)", " ($ageMin min ago)") else "")
            // Bus : seulement ceux des trajets affichés, sinon la liste serait noyée.
            val myBuses = (s.plans + listOfNotNull(s.selectedPlan)).flatMap { p -> p.legs.mapNotNull { it.line } }.toSet() + s.avoidedCuts.map { it.line }
            val shown = s.lines.values.filter { it.mode != 4u || it.idx in myBuses }
            val rows = shown.flatMap { l -> t.active(l.id).map { (d, _) -> l to d } }
                .sortedWith(compareByDescending<Pair<LineInfo, Disruption>> { it.second.severity }.thenBy { it.first.mode }.thenBy { it.first.shortName })
            // Gares non desservies retenues pour le calcul des trajets du jour (TRJ-03).
            if (s.closedNotes.isNotEmpty()) {
                Text(tr("Gares évitées dans les trajets", "Stations avoided in trips"), fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Navy)
                s.closedNotes.forEach { Text(it, fontSize = 14.sp, color = Ink) }
            }
            // En panne, une liste vide ne veut pas dire que tout roule.
            if (rows.isEmpty() && s.trafficError == null) {
                Text(tr("Aucune perturbation en cours.", "No current disruptions."), fontSize = 15.sp, color = Forest, fontWeight = FontWeight.SemiBold)
            }
            // Une perturbation touche souvent plusieurs lignes : un seul message, toutes les pastilles.
            rows.groupBy { it.second.id }.values.forEach { group ->
                val d = group.first().second
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (group.size > 1) {
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) { group.take(8).forEach { LineBadge(it.first) } }
                        DisruptionCard(d, line = null)
                    } else {
                        DisruptionCard(d, line = group.first().first)
                    }
                }
            }
            // Messages d'information (grève annoncée, travaux…), mêmes lignes.
            val infos = shown
                .flatMap { l -> t.active(l.id, includeInfo = true).filter { it.first.severity == Severity.INFO }.map { (d, _) -> l to d } }
                .sortedWith(compareBy<Pair<LineInfo, Disruption>> { it.first.mode }.thenBy { it.first.shortName })
            if (infos.isNotEmpty()) {
                Text(tr("Informations", "Information"), fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Navy, modifier = Modifier.padding(top = 6.dp))
                infos.groupBy { it.second.id }.values.forEach { group ->
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (group.size > 1) {
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) { group.take(8).forEach { LineBadge(it.first) } }
                            DisruptionCard(group.first().second, line = null)
                        } else {
                            DisruptionCard(group.first().second, line = group.first().first)
                        }
                    }
                }
            }
            Hint(tr("Bus : seules les lignes de vos trajets en cours sont affichées.", "Buses: only the lines in your current trips are shown."))
            if (Lang.en) Hint("Disruption messages are written by Île-de-France Mobilités, in French.")
        LicenceMobilitesHint(tr("Info trafic", "Traffic info"), "PRIM, Île-de-France Mobilités", IDFM_PRIM)
        }
    }
}

/** Réglages → Temps réel : état du relais et clé PRIM personnelle en secours. */
@Composable
fun RealtimePrefs(s: PlannerState, vm: PlannerViewModel) {
    Text(tr("Temps réel", "Real time"), fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Navy)
    Hint(
        when {
            s.personalKey -> tr("Votre clé PRIM est utilisée : l'app appelle PRIM directement, avec votre propre quota.", "Your PRIM key is in use: the app calls PRIM directly, with your own quota.")
            s.relayConfigured -> tr("Prochains passages et info trafic par le relais CarboGO, sans compte.", "Next departures and traffic info through the CarboGO relay, no account needed.")
            else -> tr("Relais CarboGO pas encore en service : ajoutez votre clé PRIM pour le temps réel.", "CarboGO relay not in service yet: add your PRIM key for real time.")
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
        modifier = Modifier.fillMaxWidth(),
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { vm.setPersonalKey(key); key = "" }, enabled = key.length >= 16) { Text(tr("Enregistrer", "Save"), color = Navy) }
        if (s.personalKey) OutlinedButton(onClick = { vm.setPersonalKey(null) }) { Text(tr("Retirer ma clé", "Remove my key"), color = Navy) }
    }
    Hint(tr("Compte gratuit sur prim.iledefrance-mobilites.fr. La clé reste chiffrée sur ce téléphone et n'est envoyée qu'à PRIM.", "Free account at prim.iledefrance-mobilites.fr. The key stays encrypted on this phone and is only sent to PRIM."))
}
