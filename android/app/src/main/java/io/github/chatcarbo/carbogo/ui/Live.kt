package io.github.chatcarbo.carbogo.ui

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
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.graphics.Color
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

/** Pastille « i » orange (perturbation) ou rouge (interruption). */
@Composable
fun AlertDot(s: Severity, modifier: Modifier = Modifier) {
    Box(
        modifier.size(14.dp).background(severityColor(s), CircleShape).border(1.5.dp, Color.White, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text("i", color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold)
    }
}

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
    NoticeRow(TripNotice(c.risk.title, c.tone, more = c.detail.takeIf { it.isNotEmpty() }?.let { " : $it" }.orEmpty()), full = true)
}

val TightChange.tone: NoticeTone get() = if (risk == TightChange.Risk.TIGHT) NoticeTone.WARN else NoticeTone.ALERT

/** « à l'heure » (vert), « retardé 22:50 » ou « supprimé » (rouge). */
@Composable
fun MatchStatus(v: Visit) {
    val delay = v.delayMin ?: 0
    val (text, color) = when {
        v.cancelled -> "supprimé" to AlertRed
        delay >= 2 -> "retardé ${clock(v.expectedS)} (+$delay min)" to AlertRed
        else -> "à l'heure" to Forest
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
                    (if (min == 0L) "à quai" else "$min min") + (v.platform?.let { " (quai $it)" } ?: "")
                }
                Text("En direct : " + parts.joinToString(" · "), fontSize = 13.sp, color = Ink)
            }
        }
        s.dayOffset == 0 && !s.regionalLive && regional(lineId) ->
            Hint("Temps réel coupé dans Réglages : horaire prévu.")
        // La raison est donnée une fois, en haut du trajet ([LiveOutage]).
        s.dayOffset == 0 && here != null && lineId in here.without ->
            Hint("Pas de temps réel sur ce réseau : horaire prévu.")
        s.dayOffset == 0 && here != null && (lineId in here.failed || here.error != null && !regional(lineId)) ->
            Hint("Temps réel indisponible : horaire prévu.")
        // Course connue du réseau, mais pas encore partie ou véhicule sans suivi.
        s.realtime && s.dayOffset == 0 && here != null ->
            Hint(
                if (regional(lineId)) "Pas encore suivi en direct : horaire prévu."
                else "Pas de passage en direct pour cette ligne : horaire théorique.",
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
                    d.title.ifBlank { if (d.severity == Severity.BLOCKING) "Trafic interrompu" else "Trafic perturbé" },
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Ink,
                    maxLines = if (open) 4 else 2,
                    modifier = Modifier.weight(1f),
                )
            }
            if (open && d.message.isNotBlank()) Text(d.message, fontSize = 13.sp, color = Ink)
            if (!open && d.message.isNotBlank()) Text("Voir le message", fontSize = 12.sp, color = Muted)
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
                IconButton(onClick = { vm.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Retour", tint = Navy) }
                Text("État du trafic", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Navy, modifier = Modifier.weight(1f))
                TextButton(onClick = { vm.refreshTraffic(force = true) }) { Text("Actualiser", color = Forest) }
            }
            val t = s.traffic
            if (!s.realtime) {
                Hint("Temps réel non configuré : ajoute ta clé PRIM dans Réglages → Temps réel.")
                return@Column
            }
            s.trafficError?.let { Text(Outage.traffic(it, s.personalKey), fontSize = 14.sp, color = AlertRed) }
            if (t == null) {
                if (s.trafficError == null) Hint("Info trafic pas encore reçue. Vérifie la connexion puis « Actualiser ».")
                return@Column
            }
            val ageMin = ((System.currentTimeMillis() - t.updatedMs) / 60_000).coerceAtLeast(0)
            Hint("Info trafic IDFM de ${clock(t.updatedMs / 1000)}" + if (ageMin >= 10) " (il y a $ageMin min)" else "")
            // Bus : seulement ceux des trajets affichés, sinon la liste serait noyée.
            val myBuses = (s.plans + listOfNotNull(s.selectedPlan)).flatMap { p -> p.legs.mapNotNull { it.line } }.toSet() + s.avoidedCuts.map { it.line }
            val shown = s.lines.values.filter { it.mode != 4u || it.idx in myBuses }
            val rows = shown.flatMap { l -> t.active(l.id).map { (d, _) -> l to d } }
                .sortedWith(compareByDescending<Pair<LineInfo, Disruption>> { it.second.severity }.thenBy { it.first.mode }.thenBy { it.first.shortName })
            // Gares non desservies retenues pour le calcul des trajets du jour (TRJ-03).
            if (s.closedNotes.isNotEmpty()) {
                Text("Gares évitées dans les trajets", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Navy)
                s.closedNotes.forEach { Text(it, fontSize = 14.sp, color = Ink) }
            }
            // En panne, une liste vide ne veut pas dire que tout roule.
            if (rows.isEmpty() && s.trafficError == null) {
                Text("Aucune perturbation en cours.", fontSize = 15.sp, color = Forest, fontWeight = FontWeight.SemiBold)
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
                Text("Informations", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Navy, modifier = Modifier.padding(top = 6.dp))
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
            Hint("Bus : seules les lignes de tes trajets en cours sont affichées.")
            LicenceMobilitesHint("Info trafic", "PRIM, Île-de-France Mobilités", IDFM_PRIM)
        }
    }
}

/**
 * Temps réel des régions : ce que le téléphone télécharge lui-même, avec un avertissement
 * pour qu'un petit forfait pense à le couper. Mesures : docs/v2/temps-reel-regions.md.
 */
@Composable
internal fun RegionalLiveSwitch(on: Boolean, onChange: (Boolean) -> Unit) {
    SwitchRow("Temps réel hors Île-de-France", on, onChange)
    Hint("Retards des trains et des bus, téléchargés tant qu'un trajet est affiché.")
    Text(
        "Petit forfait ? Désactive-le : souvent moins de 1 Mo en 15 minutes, mais jusqu'à 15 Mo dans quelques villes, comme Bordeaux.",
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
            s.personalKey -> "Ta clé PRIM est utilisée, avec ton propre quota."
            s.relayConfigured -> "Par le relais CarboGO, sans compte."
            else -> "Relais CarboGO pas encore en service : ajoute ta clé PRIM."
        },
    )
    var key by remember { mutableStateOf("") }
    OutlinedTextField(
        value = key,
        onValueChange = { key = it.trim() },
        label = { Text(if (s.personalKey) "Remplacer ma clé PRIM" else "Ma clé PRIM (facultatif)") },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        // Le bouton n'apparaît qu'avec une clé à enregistrer.
        trailingIcon = if (key.length >= 16) {
            { TextButton(onClick = { vm.setPersonalKey(key); key = "" }) { Text("Enregistrer", color = Forest) } }
        } else {
            null
        },
        modifier = Modifier.fillMaxWidth(),
    )
    Hint("Compte gratuit sur prim.iledefrance-mobilites.fr. La clé reste chiffrée sur ce téléphone et n'est envoyée qu'à PRIM.")
    if (s.personalKey) OutlinedButton(onClick = { vm.setPersonalKey(null) }) { Text("Retirer ma clé", color = Navy) }
}
