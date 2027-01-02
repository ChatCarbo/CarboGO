@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package io.github.chatcarbo.carbogo.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.IconButton
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import io.github.chatcarbo.carbogo.AvoidCandidate
import io.github.chatcarbo.carbogo.Co2Equivalent
import io.github.chatcarbo.carbogo.formatCo2
import io.github.chatcarbo.carbogo.Field
import io.github.chatcarbo.carbogo.SortMode
import io.github.chatcarbo.carbogo.ResultTabs
import io.github.chatcarbo.carbogo.SOFT_MAX_MIN
import io.github.chatcarbo.carbogo.soberExtras
import io.github.chatcarbo.carbogo.NEXT_TRIP_DAYS
import io.github.chatcarbo.carbogo.dataEndText
import io.github.chatcarbo.carbogo.duration
import io.github.chatcarbo.carbogo.bikeMinutes
import io.github.chatcarbo.carbogo.RAPID_WINDOW_MIN
import io.github.chatcarbo.carbogo.SOBER_MAX_MIN
import io.github.chatcarbo.carbogo.lateness
import io.github.chatcarbo.carbogo.formatPets
import io.github.chatcarbo.carbogo.formatLitres
import io.github.chatcarbo.carbogo.Achievement
import io.github.chatcarbo.carbogo.walkKey
import io.github.chatcarbo.carbogo.Notifier
import android.Manifest
import android.app.TimePickerDialog
import android.app.DatePickerDialog
import io.github.chatcarbo.carbogo.PARIS
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.material3.AlertDialog
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import kotlin.math.roundToInt
import io.github.chatcarbo.carbogo.walkMinutes
import io.github.chatcarbo.carbogo.PlannerState
import io.github.chatcarbo.carbogo.PlannerViewModel
import io.github.chatcarbo.carbogo.core.LegInfo
import io.github.chatcarbo.carbogo.core.LegType
import io.github.chatcarbo.carbogo.core.LineInfo
import io.github.chatcarbo.carbogo.core.PlanInfo
import io.github.chatcarbo.carbogo.Lang
import io.github.chatcarbo.carbogo.LangChoice
import io.github.chatcarbo.carbogo.shortDate
import io.github.chatcarbo.carbogo.tr

private fun transfersLabel(n: UInt): String = when (n.toInt()) {
    0 -> tr("Direct", "Direct")
    1 -> tr("1 correspondance", "1 change")
    else -> tr("$n correspondances", "$n changes")
}

// ------------------------------------------------------------------ résultats

/** En-tête des résultats : trajet, heure et onglets. Il défile avec la liste (INS-09). */
@Composable
private fun ResultsHeader(s: PlannerState, vm: PlannerViewModel, tabs: ResultTabs, shown: SortMode) {
    val context = LocalContext.current
    Text(
        "${endpointName(s.from)} → ${endpointName(s.to)}",
        fontSize = 18.sp,
        fontWeight = FontWeight.Bold,
        color = Navy,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
    // Maquette de ChatCarbo (17/12) : « Partir à | Arriver à » sur toute la largeur,
    // puis « Aujourd'hui · Maintenant ▾ » et « −15m | +15m » : tout tient sans défiler.
    Row(Modifier.fillMaxWidth().padding(top = 8.dp).background(Mist, RoundedCornerShape(18.dp)).padding(3.dp)) {
        Segment(tr("Partir à", "Leave at"), !s.arriveBy, Modifier.weight(1f)) { vm.setArriveBy(false) }
        Segment(tr("Arriver à", "Arrive by"), s.arriveBy, Modifier.weight(1f)) { vm.setArriveBy(true) }
    }
    Row(
        Modifier.fillMaxWidth().padding(top = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val shown = s.minutes ?: vm.nowMinutes()
        val day = java.time.LocalDate.now(PARIS).plusDays(s.dayOffset.toLong())
        val custom = s.minutes != null || s.dayOffset > 0
        val label = dayLabel(s.dayOffset, day) + " · " + if (s.minutes == null) tr("Maintenant", "Now") else formatTime(shown.toUInt())
        Surface(
            onClick = {
                // L'heure, puis le jour ; on part de l'heure du moment, calculée au toucher.
                val start = PlannerViewModel.pickerStart(s.minutes, s.dayOffset, vm.nowMinutes())
                val today = java.time.LocalDate.now(PARIS)
                val shownDay = today.plusDays(s.dayOffset.toLong())
                TimePickerDialog(context, { _, h, m ->
                    DatePickerDialog(context, { _, y, mo, d ->
                        val offset = java.time.temporal.ChronoUnit.DAYS.between(java.time.LocalDate.now(PARIS), java.time.LocalDate.of(y, mo + 1, d)).toInt()
                        vm.setWhen(offset, h * 60 + m)
                    }, shownDay.year, shownDay.monthValue - 1, shownDay.dayOfMonth).apply {
                        val zone = java.time.ZoneId.systemDefault()
                        datePicker.minDate = today.atStartOfDay(zone).toInstant().toEpochMilli()
                        datePicker.maxDate = today.plusDays(PlannerViewModel.MAX_DAYS_AHEAD.toLong()).atStartOfDay(zone).toInstant().toEpochMilli()
                    }.show()
                }, start / 60 % 24, start % 60, true).show()
            },
            shape = RoundedCornerShape(18.dp),
            color = Mist,
            modifier = Modifier.weight(1f),
        ) {
            Row(Modifier.padding(start = 12.dp, end = 6.dp).height(38.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (custom) {
                    // ✕ : retour à « Maintenant ».
                    Text("✕", fontSize = 14.sp, color = Muted, modifier = Modifier.clickable { vm.resetTime() }.padding(horizontal = 8.dp, vertical = 6.dp))
                } else {
                    Text("▾", fontSize = 13.sp, color = Muted, modifier = Modifier.padding(horizontal = 6.dp))
                }
            }
        }
        Row(
            Modifier.border(1.dp, Hairline, RoundedCornerShape(18.dp)).background(Color.White, RoundedCornerShape(18.dp)).height(38.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("−15m", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = Ink, modifier = Modifier.clickable { vm.shiftTime(-15) }.padding(horizontal = 12.dp, vertical = 8.dp))
            Box(Modifier.width(1.dp).height(20.dp).background(Hairline))
            Text("+15m", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = Ink, modifier = Modifier.clickable { vm.shiftTime(15) }.padding(horizontal = 12.dp, vertical = 8.dp))
        }
    }
    // Onglets (retour du 18/12) : Rapide, Confort seulement s'il diffère de Rapide, Écolo.
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        SortMode.entries.filter { it != SortMode.CONFORT || tabs.confort.isNotEmpty() }
            .forEach { m -> ModeTab(m, shown == m, Modifier.weight(1f)) { vm.chooseSort(m) } }
    }
    Hint(
        when (shown) {
            SortMode.RAPIDE -> tr("Le temps de trajet le plus court, parmi les départs des $RAPID_WINDOW_MIN prochaines minutes. La feuille signale le trajet qui émet le moins de CO₂.", "The shortest travel time among departures in the next $RAPID_WINDOW_MIN minutes. The leaf marks the trip that emits the least CO₂.") +
                if (tabs.confort.isEmpty() && s.plans.size > 1) tr(" Aucun trajet plus confortable que le plus rapide.", " No trip is more comfortable than the fastest one.") else ""
            SortMode.CONFORT -> tr("Moins de correspondances ou de marche que le plus rapide.", "Fewer changes or less walking than the fastest trip.")
            SortMode.ECOLO -> tr("À pied, à vélo, en Vélib, ou à vélo ou à pied jusqu'aux transports ($SOBER_MAX_MIN min au plus).", "On foot, by bike, by Vélib, or cycling or walking to public transport ($SOBER_MAX_MIN min at most).")
        },
        Modifier.padding(bottom = 8.dp),
    )
    AvoidRecall(s, vm)
    LiveOutage(s)
    AvoidedCuts(s)
    s.error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp) }
    when {
        s.searching && s.plans.isEmpty() -> Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Forest) }
        s.plans.isEmpty() && !s.searching && s.error == null && shown != SortMode.ECOLO -> NoTrip(s, vm)
    }
}

/** Aucun trajet : on le dit, et on propose le premier possible. */
@Composable
private fun NoTrip(s: PlannerState, vm: PlannerViewModel) {
    val next = s.nextTrip
    // Les jours suivants n'ont pas tous pu être essayés : les horaires du téléphone s'arrêtent avant.
    val end = if (next != null || s.searchingNext) null else {
        val today = java.time.LocalDate.now(PARIS)
        dataEndText(s.dataStart, s.dataLast, today.plusDays((s.dayOffset + NEXT_TRIP_DAYS).toLong()), today)
    }
    Hint(
        when {
            s.arriveBy -> tr("Aucun trajet n'arrive à temps", "No trip arrives in time")
            next != null || s.searchingNext -> tr("Plus aucun trajet à cette heure", "No more trips at this time")
            end != null -> tr("Aucun trajet trouvé à cette heure", "No trip found at this time")
            else -> tr("Aucun trajet trouvé à cette heure, ni les jours suivants", "No trip found at this time or on the following days")
        } + if (s.avoidCount > 0) tr(" avec ces critères.", " with these criteria.") else ".",
        Modifier.padding(top = 12.dp),
    )
    when {
        s.searchingNext -> Hint(tr("Recherche du prochain départ…", "Looking for the next departure…"), Modifier.padding(vertical = 8.dp))
        end != null -> Hint(end, Modifier.padding(vertical = 8.dp))
        next != null -> {
            val today = java.time.LocalDate.now(PARIS)
            val day = dayLabel(next.dayOffset, today.plusDays(next.dayOffset.toLong()))
            val arriveDay = if (next.arriveDayOffset == next.dayOffset) "" else " (" + dayLabel(next.arriveDayOffset, today.plusDays(next.arriveDayOffset.toLong())).replaceFirstChar { it.lowercase() } + ")"
            Hint(
                tr("Prochain trajet : $day, départ ${formatTime(next.depart.toUInt())}, arrivée ${formatTime(next.arrive.toUInt())}$arriveDay.", "Next trip: $day, leave ${formatTime(next.depart.toUInt())}, arrive ${formatTime(next.arrive.toUInt())}$arriveDay."),
                Modifier.padding(top = 8.dp),
            )
            Button(onClick = { vm.showNextTrip() }, modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp)) { Text(tr("Voir ce trajet", "Show this trip")) }
        }
    }
}

@Composable
fun ColumnScope.ResultsSheet(s: PlannerState, vm: PlannerViewModel) {
    val at = s.minutes ?: vm.nowMinutes()
    val tabs = remember(s.plans, s.lineAlerts, s.arriveBy, at) { vm.tabs(s) }
    // Confort disparu (rien de plus confortable) : on montre Rapide.
    val shown = if (s.sort == SortMode.CONFORT && tabs.confort.isEmpty()) SortMode.RAPIDE else s.sort
    val worstG = s.plans.maxOfOrNull { it.co2G } ?: 0u
    val worstUnique = s.plans.count { it.co2G == worstG } == 1 && s.plans.size > 1
    val groups = when (shown) {
        SortMode.RAPIDE -> tabs.rapide
        SortMode.CONFORT -> tabs.confort
        SortMode.ECOLO -> emptyList()
    }
    // Changer d'onglet, ou un nouvel ordre (ligne interrompue connue après coup,
    // contournement ajouté), remonte en haut : sinon la liste restait calée sur
    // l'ancienne première carte, et un trajet passé à la fin semblait en tête
    // (retour du 18/12, bus 277 « trafic interrompu »).
    val listState = rememberLazyListState()
    val order = groups.map { g -> g.first().index }
    LaunchedEffect(shown, order) { listState.scrollToItem(0) }
    // Tout le panneau défile, en-tête compris (INS-09) : les cartes ne sont plus
    // coincées sous un bloc fixe quand la police est grande ou les évitements nombreux.
    LazyColumn(Modifier.weight(1f), state = listState, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item(key = "entete") { Column { ResultsHeader(s, vm, tabs, shown) } }
        if (shown == SortMode.ECOLO) {
            // Écolo : marche, vélo et Vélib (jusqu'à 1 h 30), puis vélo ou marche jusqu'aux transports.
            val noStart = io.github.chatcarbo.carbogo.ecoloNeedsStart(
                fromIsHere = s.from == io.github.chatcarbo.carbogo.Endpoint.Here,
                hasLocation = s.location != null,
                tilesKnown = s.tiles != null,
                searching = s.searching,
            )
            if (noStart) item(key = "ecolo-sans-depart") { NoStartCard(s.hasLocationPermission) }
            s.tiles?.takeIf { !noStart }?.let { t ->
                val velibNote = { v: io.github.chatcarbo.carbogo.VelibTrip ->
                    v.fromStatus?.let { tr("${it.bikes} vélo${if (it.bikes > 1) "s" else ""} dispo", "${it.bikes} bike${if (it.bikes > 1) "s" else ""} available") + if (v.electric) tr(" (électriques)", " (electric)") else "" }
                }
                val soft = listOfNotNull(
                    t.walk?.takeIf { duration(it) <= SOFT_MAX_MIN }?.let { SoftTrip(tr("À pied", "On foot"), it, t.walkSavedG, null, vm::selectWalk) },
                    t.bike?.takeIf { duration(it) <= SOFT_MAX_MIN }?.let { SoftTrip(tr("À vélo", "By bike"), it, t.bikeSavedG, null, vm::selectBike) },
                    t.velib?.takeIf { duration(it.plan) <= SOFT_MAX_MIN }?.let { v ->
                        SoftTrip(tr("En Vélib", "By Vélib"), v.plan, v.plan.savedCo2G.toInt(), velibNote(v), vm::selectVelib)
                    },
                ).sortedBy { duration(it.plan) }
                items(soft, key = { "ecolo-" + it.label }) { SoberCard(it, s) }
                if (t.velib == null) {
                    item(key = "ecolo-velib") {
                        Hint(if (t.velibChecked) tr("Vélib : pas de station proche.", "Vélib: no station nearby.") else tr("Vélib : recherche des stations…", "Vélib: looking for stations…"))
                    }
                }
            }
            val extras = soberExtras(s.soberPlans, s.plans)
            if (extras.isNotEmpty()) {
                item(key = "ecolo-mixte") {
                    Text(tr("Vélo ou marche, puis transports", "Cycle or walk, then public transport"), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Muted, modifier = Modifier.padding(top = 4.dp))
                }
                items(extras, key = { "ecolo-mixte-${it.index}" }) { (k, plan) ->
                    val bike = bikeMinutes(plan)
                    PlanCard(
                        plan,
                        s,
                        vm,
                        best = false,
                        fastest = tabs.top?.value,
                        isFastest = false,
                        isWorst = false,
                        tag = if (bike > 0) tr("Vélo $bike min puis transports", "Cycle $bike min then public transport") else tr("À pied ${walkMinutes(plan)} min puis transports", "Walk ${walkMinutes(plan)} min then public transport"),
                    ) { vm.selectSober(k) }
                }
            }
        }
        // Une seule carte par suite de lignes : les autres départs s'affichent dessous.
        // Les trajets qui empruntent une ligne interrompue passent à la fin, contournements compris.
        val first = groups.firstOrNull()?.first()
        items(groups, key = { it.first().index }) { group ->
            val (i, plan) = group.first()
            // Confort se compare au plus rapide ; Rapide, à sa première carte.
            val ref = if (shown == SortMode.CONFORT) tabs.top else first
            PlanCard(
                plan,
                s,
                vm,
                best = shown == SortMode.RAPIDE && i == first?.index,
                // Carte interrompue : pas de « −48 min, −89 % de CO₂ », ce trajet n'est pas faisable.
                fastest = ref?.value?.takeIf { i != ref.index && !vm.isBlocked(plan) },
                isFastest = group.any { it.index == tabs.top?.index },
                isWorst = worstUnique && plan.co2G == worstG,
                greenest = group.any { it.index == tabs.greenest },
                others = group.drop(1).sortedBy { it.value.depart },
                onOther = { vm.select(it) },
                note = s.detours[i],
            ) { vm.select(i) }
        }
    }
}

@Composable
private fun Segment(text: String, on: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = RoundedCornerShape(15.dp), color = if (on) Color.White else Color.Transparent, modifier = modifier) {
        Text(
            text,
            fontSize = 14.sp,
            fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
            color = if (on) Forest else Muted,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
        )
    }
}

@Composable
private fun ModeTab(m: SortMode, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = if (on) Forest else Color.White,
        modifier = modifier.border(1.dp, if (on) Forest else Hairline, RoundedCornerShape(12.dp)),
    ) {
        Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            if (m == SortMode.ECOLO) {
                Icon(CarboIcons.Leaf, null, tint = if (on) Color.White else Forest, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(3.dp))
            }
            Text(m.label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = if (on) Color.White else Ink, maxLines = 1)
        }
    }
}

/** « 22 L de prout » avec la vache qui pète, ou « 350 g de CO₂ ». */
@Composable
fun Amount(
    grams: Int,
    s: PlannerState,
    prefix: String = "",
    suffix: String = "",
    color: Color = Co2Green,
    fontSize: androidx.compose.ui.unit.TextUnit = 13.sp,
    weight: FontWeight = FontWeight.SemiBold,
    short: Boolean = false,
) {
    if (s.cowUnit) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CowIcon((fontSize.value + 6).dp)
            Spacer(Modifier.width(4.dp))
            Text(
                prefix + (if (short) formatLitres(grams, s.fartLitre) else formatPets(grams, s.fartLitre)) + suffix,
                fontSize = fontSize,
                fontWeight = weight,
                color = color,
            )
        }
    } else {
        Text(prefix + formatCo2(grams) + (if (short) " CO₂" else tr(" de CO₂", " of CO₂")) + suffix, fontSize = fontSize, fontWeight = weight, color = color)
    }
}

/** Pourquoi le trajet habituel n'est pas là : la ligne interrompue, et le message officiel à déplier. */
@Composable
internal fun AvoidedCuts(s: PlannerState) {
    if (s.avoidedCuts.isEmpty()) return
    Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        s.avoidedCuts.forEach { cut ->
            Text(cut.label + if (s.plans.isEmpty()) "." else tr(". Les trajets proposés l'évitent.", ". The trips shown avoid it."), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = AlertRed)
        }
        s.avoidedCuts.map { it.disruption }.distinctBy { it.id }.forEach { DisruptionCard(it, line = null) }
    }
}

/** Rappel des évitements actifs, retirables d'un geste. */
@Composable
private fun AvoidRecall(s: PlannerState, vm: PlannerViewModel) {
    val lines = (s.avoidLines + s.tempAvoidLines).mapNotNull { s.lines[it] }
    val stations = (s.avoidStations + s.tempAvoidStations).toList()
    if (lines.isEmpty() && stations.isEmpty() && s.avoidModes.isEmpty()) return
    FlowRow(
        Modifier.fillMaxWidth().padding(bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(tr("Évite :", "Avoiding:"), fontSize = 13.sp, color = Muted, modifier = Modifier.align(Alignment.CenterVertically))
        s.avoidModes.forEach { m -> SmallChip("${modeName(m)} ✕", true) { vm.toggleMode(m) } }
        lines.forEach { l -> SmallChip("${badgeText(l)} ✕", true) { vm.dropLineAvoid(l.idx) } }
        stations.forEach { st -> SmallChip("${vm.station(st)?.label ?: "?"} ✕", true) { vm.dropStationAvoid(st) } }
        if (s.tempAvoidLines.isNotEmpty() || s.tempAvoidStations.isNotEmpty()) {
            SmallChip(tr("Toujours éviter", "Always avoid"), false) { vm.keepAvoids() }
        }
        SmallChip(tr("Plus…", "More…"), false) { vm.open(io.github.chatcarbo.carbogo.Screen.SETTINGS) }
    }
}

@Composable
private fun Tile(title: String, value: String, modifier: Modifier, savedG: Int, s: PlannerState, onClick: (() -> Unit)?, note: String? = null) {
    Surface(
        onClick = onClick ?: {},
        enabled = onClick != null,
        shape = RoundedCornerShape(14.dp),
        color = Mist,
        modifier = modifier,
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            Text(title, fontSize = 12.sp, color = Muted)
            Text(value, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            note?.let { Text(it, fontSize = 11.sp, color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            if (savedG > 0) Amount(savedG, s, prefix = "− ", fontSize = 11.sp, short = true)
        }
    }
}

private class SoftTrip(val label: String, val plan: PlanInfo, val savedG: Int, val note: String?, val open: () -> Unit)

/** « Sobre » : la marche, le vélo ou le Vélib en tête quand ils prennent 30 min ou moins. */
@Composable
private fun SoberCard(t: SoftTrip, s: PlannerState) {
    Surface(
        onClick = t.open,
        shape = RoundedCornerShape(16.dp),
        color = Co2Soft,
        modifier = Modifier.fillMaxWidth().border(1.5.dp, Co2Green, RoundedCornerShape(16.dp)),
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(t.label, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Navy)
                Text(
                    tr("Départ ${formatTime(t.plan.depart)} · arrivée ${formatTime(t.plan.arrive)}", "Leave ${formatTime(t.plan.depart)} · arrive ${formatTime(t.plan.arrive)}") + (t.note?.let { " · $it" } ?: ""),
                    fontSize = 13.sp,
                    color = Muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (t.savedG > 0) Amount(t.savedG, s, prefix = "− ", fontSize = 12.sp)
            }
            Text(formatDuration(duration(t.plan)), fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Co2Green)
        }
    }
}

@Composable
private fun SmallChip(text: String, active: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(18.dp),
        color = if (active) Orange else Mist,
    ) {
        Text(text, fontSize = 13.sp, fontWeight = FontWeight.Medium, color = Ink, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
    }
}

@Composable
private fun PlanCard(
    plan: PlanInfo,
    s: PlannerState,
    vm: PlannerViewModel,
    best: Boolean,
    /** Le premier trajet de la liste, pour la ligne de comparaison ; null pour lui-même. */
    fastest: PlanInfo?,
    isFastest: Boolean,
    isWorst: Boolean,
    /** Le trajet en transport qui émet le moins de CO₂ : une feuille (retour du 18/12). */
    greenest: Boolean = false,
    /** Autres départs de la même suite de lignes. */
    others: List<IndexedValue<PlanInfo>> = emptyList(),
    onOther: (Int) -> Unit = {},
    /** « Évite RER B (interrompu) » pour un trajet de contournement. */
    note: String? = null,
    /** Sobre : « Vélo 7 min puis transports ». */
    tag: String? = null,
    onClick: () -> Unit,
) {
    val lines = s.lines
    val firstRide = plan.legs.firstOrNull { it.kind == LegType.RIDE }
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = Color.White,
        modifier = Modifier.fillMaxWidth().border(if (best) 2.dp else 1.dp, if (best) Forest else Hairline, RoundedCornerShape(16.dp)),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            note?.let { Text(it.uppercase(), fontSize = 11.sp, fontWeight = FontWeight.Bold, color = AlertRed, letterSpacing = 0.6.sp) }
            tag?.let { Text(it.uppercase(), fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Co2Green, letterSpacing = 0.6.sp) }
            val fastestTag = isFastest && s.plans.size > 1 && note == null
            if (fastestTag || greenest) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (fastestTag) Text(tr("LE PLUS RAPIDE", "FASTEST"), fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Forest, letterSpacing = 0.6.sp)
                    if (greenest) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(CarboIcons.Leaf, null, tint = Co2Green, modifier = Modifier.size(13.dp))
                            Spacer(Modifier.width(3.dp))
                            Text(tr("LE PLUS ÉCOLO", "GREENEST"), fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Co2Green, letterSpacing = 0.6.sp)
                        }
                    }
                }
            }
            // Ligne interrompue sur ce trajet : prévenir avant même d'ouvrir le détail.
            plan.legs.mapNotNull { it.line }.distinct()
                .mapNotNull { idx -> lines[idx]?.takeIf { s.lineAlerts[idx] == io.github.chatcarbo.carbogo.Severity.BLOCKING } }
                .takeIf { it.isNotEmpty() }
                ?.let { cut -> Text(tr("${cut.joinToString(", ") { lineLabel(it) }} : trafic interrompu", "${cut.joinToString(", ") { lineLabel(it) }}: service suspended"), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = AlertRed) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                FlowRow(
                    Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    rideLines(plan, lines).forEachIndexed { i, l ->
                        if (i > 0) Text("·", color = Muted, modifier = Modifier.align(Alignment.CenterVertically))
                        LineBadge(l)
                    }
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    "${(plan.arrive - plan.depart).toInt()} min",
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (best) Forest else Ink,
                )
            }
            PlanBar(plan, lines)
            firstRide?.let { legLive(it, s, vm.station(it.direction)?.name) }?.match?.let { MatchStatus(it) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    firstRide?.let { tr("Départ ${formatTime(it.depart)} · ", "Leave ${formatTime(it.depart)} · ") } ?: "",
                    fontSize = 13.sp,
                    color = Ink,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    tr("arrivée ${formatTime(plan.arrive)}", "arrive ${formatTime(plan.arrive)}"),
                    fontSize = 13.sp,
                    color = Forest,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    tr(" · ${transfersLabel(plan.transfers).lowercase()} · ${walkMinutes(plan)} min à pied", " · ${transfersLabel(plan.transfers).lowercase()} · ${walkMinutes(plan)} min walk"),
                    fontSize = 13.sp,
                    color = Muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            // Pastille : litres de prout émis (orangée pour le plus émetteur), ou CO₂ économisé en kg.
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (s.cowUnit) {
                    Surface(shape = RoundedCornerShape(10.dp), color = if (isWorst) Color(0xFFFCEBD3) else Co2Soft) {
                        Box(Modifier.padding(horizontal = 8.dp, vertical = 3.dp)) {
                            Amount(plan.co2G.toInt(), s, color = if (isWorst) Color(0xFF8A4B00) else Co2Green, fontSize = 12.sp)
                        }
                    }
                } else if (plan.savedCo2G > 0u) {
                    Co2Badge(plan.savedCo2G.toInt())
                }
                // Affluence estimée forte sur le trajet.
                io.github.chatcarbo.carbogo.Crowd.peak(plan.legs).takeIf { it >= 3 }?.let { lv ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CrowdDots(lv)
                        Spacer(Modifier.width(4.dp))
                        Text(if (lv >= 4) tr("Très chargé", "Very busy") else tr("Chargé", "Busy"), fontSize = 12.sp, color = Color(0xFF8A4B00))
                    }
                }
                // Badge dès la liste si le trajet passe par une gare hors forfait (ex. Creil).
                if (s.navigoKnown) io.github.chatcarbo.carbogo.Navigo.exitStation(plan, s.lines, vm::station)?.let { NavigoBadge(it.name) }
            }
            if (others.isNotEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(if (s.arriveBy) tr("Ou partir à", "Or leave at") else tr("Aussi à", "Also at"), fontSize = 13.sp, color = Muted)
                    others.take(3).forEach { (j, p) ->
                        Surface(onClick = { onOther(j) }, shape = RoundedCornerShape(10.dp), color = Mist) {
                            Text(formatTime(p.depart), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Ink, modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp))
                        }
                    }
                }
            }
            fastest?.let { f -> Comparison(plan, f, s) }
        }
    }
}

/**
 * Écart avec le premier trajet de la liste : « + 7 min · 2× plus de CO₂ » ou
 * « + 6 min mais − 45 % de CO₂ », puis, en litres de prout, « 3 L de prout au lieu de 20 L ».
 */
@Composable
private fun Comparison(plan: PlanInfo, f: PlanInfo, s: PlannerState) {
    val late = lateness(plan, f, s.arriveBy)
    val fg = f.co2G.toInt()
    val pg = plan.co2G.toInt()
    val time = when {
        late > 0 -> "+ $late min"
        late < 0 -> "− ${-late} min"
        else -> tr("Même heure", "Same time")
    }
    val co2 = when {
        fg <= 0 || pg == fg -> ""
        pg < fg -> tr("${if (late > 0) " mais" else ","} − ${((fg - pg) * 100.0 / fg).roundToInt()} % de CO₂", "${if (late > 0) " but" else ","} − ${((fg - pg) * 100.0 / fg).roundToInt()}% CO₂")
        pg >= 2 * fg -> {
            val r = pg.toDouble() / fg
            " · " + (if (r < 10) String.format(Lang.numbers, "%.1f", r).replace(tr(",0", ".0"), "") else r.roundToInt().toString()) + tr("× plus de CO₂", "× the CO₂")
        }
        else -> tr(" · + ${((pg - fg) * 100.0 / fg).roundToInt()} % de CO₂", " · + ${((pg - fg) * 100.0 / fg).roundToInt()}% CO₂")
    }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(time + co2, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = if (pg < fg) Co2Green else Muted)
        if (s.cowUnit && pg != fg) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CowIcon(15.dp)
                Spacer(Modifier.width(4.dp))
                Text(
                    tr("${formatPets(pg, s.fartLitre)} au lieu de ${formatLitres(fg, s.fartLitre)}, par rapport au premier trajet", "${formatPets(pg, s.fartLitre)} instead of ${formatLitres(fg, s.fartLitre)}, compared with the first trip"),
                    fontSize = 12.sp,
                    color = Muted,
                )
            }
        }
    }
}

private fun dayLabel(offset: Int, d: java.time.LocalDate): String = when (offset) {
    0 -> tr("Aujourd'hui", "Today")
    1 -> tr("Demain", "Tomorrow")
    else -> shortDate(d)
}

// ------------------------------------------------------------------ détail

/** Haut du détail : durée et heures. Fixe ; pendant le suivi, le glisser change la taille du panneau. */
@Composable
fun DetailHeader(s: PlannerState) {
    val plan = s.selectedPlan ?: return
    Row(verticalAlignment = Alignment.Bottom) {
        Text(formatDuration((plan.arrive - plan.depart).toInt()), fontSize = 26.sp, fontWeight = FontWeight.Bold, color = Navy)
        Spacer(Modifier.width(10.dp))
        Text("${formatTime(plan.depart)} → ${formatTime(plan.arrive)} · ${transfersLabel(plan.transfers).lowercase()}", fontSize = 14.sp, color = Muted, modifier = Modifier.padding(bottom = 4.dp))
    }
    Spacer(Modifier.height(10.dp))
}

@Composable
fun ColumnScope.DetailSheet(s: PlannerState, vm: PlannerViewModel, askLocation: () -> Unit) {
    val plan = s.selectedPlan ?: return
    LazyColumn(Modifier.weight(1f)) {
        s.arrivedSavedG?.let { g -> item { ArrivalCard(g, s, vm) } }
        // Bouton en premier : visible même quand le panneau est réduit.
        if (s.following) item {
            TextButton(onClick = vm::toggleGuideExpanded, modifier = Modifier.padding(bottom = 4.dp)) {
                Text(if (s.guideExpanded) tr("Réduire pour voir la carte", "Collapse to see the map") else tr("Voir tout le trajet", "Show the whole trip"), color = Forest, fontWeight = FontWeight.SemiBold)
            }
        }
        if (s.following) s.guide?.let { g -> item { GuideCard(g) } }
        if (s.following && s.offRoute) item { OffRouteCard(vm) }
        s.followNote?.let { note -> item { Hint(note, Modifier.padding(bottom = 10.dp)) } }
        if (plan.carCo2G > 0u) item { Co2Summary(plan, s) }
        // Sans zones tarifaires dans le paquet, on ne sait pas : ni « couvert » ni « hors forfait » (C32).
        if (s.navigoKnown && io.github.chatcarbo.carbogo.Navigo.usesTransit(plan)) item {
            Box(Modifier.padding(top = 8.dp)) {
                val out = io.github.chatcarbo.carbogo.Navigo.exitStation(plan, s.lines, vm::station)
                if (out != null) NavigoBadge(out.label) else NavigoCoveredBadge()
            }
        }
        item { Spacer(Modifier.height(12.dp)) }
        if (plan.legs.any { it.kind == LegType.RIDE }) item { LiveOutage(s) }
        itemsIndexed(plan.legs) { i, leg -> LegStep(leg, i, s, vm) }
        item { ArrivalStep(plan, vm) }
        item {
            Hint(
                tr("Estimation du CO₂ : facteurs ADEME (Base Empreinte) par voyageur et par km ; voiture moyenne sur 1,3 × la distance à vol d'oiseau.", "CO₂ estimate: ADEME factors (Base Empreinte) per passenger and per km; average car over 1.3 × the straight-line distance."),
                Modifier.padding(bottom = 8.dp),
            )
        }
    }
    val shareCtx = LocalContext.current
    TextButton(
        onClick = {
            vm.shareText()?.let { text ->
                val send = android.content.Intent(android.content.Intent.ACTION_SEND)
                    .setType("text/plain")
                    .putExtra(android.content.Intent.EXTRA_TEXT, text)
                shareCtx.startActivity(android.content.Intent.createChooser(send, tr("Partager le trajet", "Share trip")))
            }
        },
    ) {
        Icon(CarboIcons.Share, null, tint = Forest, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(tr("Partager le trajet", "Share trip"), color = Forest)
    }
    if (s.following) {
        OutlinedButton(onClick = vm::stopFollowing, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp).height(50.dp)) {
            Text(tr("En route · arrêter le suivi", "On the way · stop following"), color = Navy)
        }
    } else if (s.arrivedSavedG == null) {
        val context = LocalContext.current
        // Guidage et succès : la permission est demandée au premier « Y aller » (Android 13 et plus).
        // Puis, une seule fois, l'exclusion de l'optimisation de batterie (guidage écran éteint).
        val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
            vm.startFollowing()
            if (vm.shouldAskBattery()) io.github.chatcarbo.carbogo.Battery.request(context)
        }
        val go = {
            if (Build.VERSION.SDK_INT >= 33 && !Notifier.allowed(context)) {
                notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                vm.startFollowing()
                if (vm.shouldAskBattery()) io.github.chatcarbo.carbogo.Battery.request(context)
            }
        }
        // Déjà arrivé (10 m à pied, 150 m en véhicule) : on demande d'abord (choix de ChatCarbo du 20/12).
        var already by remember { mutableStateOf<Int?>(null) }
        GoButton(s.hasLocationPermission, vm::locationAllowed, askLocation) {
            val d = vm.alreadyThere()
            if (d != null) already = d else go()
        }
        already?.let { d ->
            AlertDialog(
                onDismissRequest = { already = null },
                title = { Text(tr("Tu es déjà à ${if (d < 10) "moins de 10" else "${(d / 10) * 10}"} m de ${vm.arrivalName()}", "You are already ${if (d < 10) "less than 10" else "${(d / 10) * 10}"} m from ${vm.arrivalName()}")) },
                text = { Text(tr("Le guidage dira « Arrivée » dès la première position GPS.", "Guidance will say “Arrived” at the first GPS fix.")) },
                confirmButton = { TextButton(onClick = { already = null; go() }) { Text(tr("Y aller quand même", "Go anyway")) } },
                dismissButton = { TextButton(onClick = { already = null }) { Text(tr("Fermer", "Close")) } },
            )
        }
    }
}

/** « Y aller ». Sans localisation, le suivi est impossible : on le dit au-dessus du bouton, avec de quoi l'activer. */
@Composable
internal fun GoButton(permitted: Boolean, checkLocation: () -> Boolean, askLocation: () -> Unit, onGo: () -> Unit) {
    var refused by remember { mutableStateOf(false) }
    if (refused && !permitted) {
        Text(
            tr("Activez la localisation pour suivre le trajet. Si Android ne la propose pas, autorisez-la dans les réglages du téléphone.", "Turn on location to follow the trip. If Android does not offer it, allow it in the phone settings."),
            color = MaterialTheme.colorScheme.error,
            fontSize = 13.sp,
        )
        TextButton(onClick = askLocation) { Text(tr("Activer la localisation", "Turn on location"), color = Forest, fontWeight = FontWeight.SemiBold) }
    }
    Button(
        onClick = {
            refused = !checkLocation()
            if (!refused) onGo()
        },
        colors = ButtonDefaults.buttonColors(containerColor = Forest),
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp).height(50.dp),
    ) { Text(tr("Y aller", "Go"), fontSize = 16.sp) }
}

/** Consigne du guidage pendant « Y aller » (la même que dans la notification). */
@Composable
private fun GuideCard(g: io.github.chatcarbo.carbogo.GuideState) {
    val urgent = g.stopsLeft == 1
    Column(
        Modifier.fillMaxWidth().padding(bottom = 10.dp)
            .background(if (urgent) Forest else Co2Soft, RoundedCornerShape(16.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(g.title, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = if (urgent) Color.White else Muted)
        Text(g.text, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = if (urgent) Color.White else Navy)
    }
}

/**
 * Écolo sans point de départ connu : à la place des cartes À pied et À vélo,
 * un message et un bouton qui ouvre le réglage (localisation du téléphone, ou
 * autorisation de l'app quand elle n'est pas accordée).
 */
@Composable
private fun NoStartCard(permitted: Boolean) {
    val context = LocalContext.current
    Column(
        Modifier.fillMaxWidth()
            .border(1.dp, Hairline, RoundedCornerShape(16.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(tr("Active la localisation ou choisis un point de départ pour voir les trajets à pied et à vélo", "Turn on location or choose a starting point to see walking and cycling trips"), fontSize = 14.sp, color = Ink)
        Button(
            onClick = {
                val intent = if (permitted) {
                    android.content.Intent(android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS)
                } else {
                    android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", context.packageName, null))
                }
                runCatching { context.startActivity(intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
            },
            colors = ButtonDefaults.buttonColors(containerColor = Forest),
        ) { Text(tr("Activer la localisation", "Turn on location")) }
    }
}

/** À pied, écart du trajet : on propose de recalculer, rien n'est imposé. */
@Composable
private fun OffRouteCard(vm: PlannerViewModel) {
    Column(
        Modifier.fillMaxWidth().padding(bottom = 10.dp)
            .border(1.dp, Orange, RoundedCornerShape(16.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(tr("Tu t'es écarté du trajet", "You have left the route"), fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Navy)
        Text(tr("Recalculer un trajet depuis ta position ?", "Recalculate a trip from your location?"), fontSize = 14.sp, color = Muted)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = { vm.confirmReroute() }, colors = ButtonDefaults.buttonColors(containerColor = Forest)) { Text(tr("Recalculer", "Recalculate")) }
            OutlinedButton(onClick = { vm.dismissOffRoute() }) { Text(tr("Ignorer", "Ignore"), color = Navy) }
        }
    }
}

/** Pastille verte « − 1,0 kg CO₂ ». */
@Composable
fun Co2Badge(grams: Int, modifier: Modifier = Modifier) {
    Surface(shape = RoundedCornerShape(10.dp), color = Co2Soft, modifier = modifier) {
        Text(
            "− ${formatCo2(grams)} CO₂",
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = Co2Green,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}

/** CO₂ économisé, équivalence, et barres « ce trajet / en voiture ». */
@Composable
private fun Co2Summary(plan: PlanInfo, s: PlannerState) {
    val trip = plan.co2G.toInt()
    val car = plan.carCo2G.toInt()
    Column(
        Modifier.fillMaxWidth().background(Co2Soft, RoundedCornerShape(16.dp)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (plan.savedCo2G > 0u) {
            val g = plan.savedCo2G.toInt()
            if (s.cowUnit) {
                Amount(g, s, suffix = tr(" évités", " avoided"), fontSize = 17.sp, weight = FontWeight.Bold)
                Text(tr("soit environ ${formatCo2(g)} de CO₂ · ${Co2Equivalent.forTrip(g)}", "about ${formatCo2(g)} of CO₂ · ${Co2Equivalent.forTrip(g)}"), fontSize = 13.sp, color = Co2Green)
            } else {
                Text(tr("Environ ${formatCo2(g)} de CO₂ économisé", "About ${formatCo2(g)} of CO₂ saved"), fontSize = 17.sp, fontWeight = FontWeight.Bold, color = Co2Green)
                Text(tr("soit ${Co2Equivalent.forTrip(g)}", "that's ${Co2Equivalent.forTrip(g)}"), fontSize = 13.sp, color = Co2Green)
            }
        } else {
            Text(tr("Pas d'économie de CO₂ par rapport à la voiture sur ce trajet", "No CO₂ saved compared with driving on this trip"), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Ink)
        }
        Co2Bar(tr("Ce trajet", "This trip"), trip, maxOf(trip, car), Forest, s)
        Co2Bar(tr("En voiture", "By car"), car, maxOf(trip, car), Muted, s)
    }
}

@Composable
fun Co2Bar(label: String, grams: Int, max: Int, color: Color, s: PlannerState) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 13.sp, color = Ink, modifier = Modifier.width(90.dp))
        Box(Modifier.weight(1f).height(10.dp).background(Color.White, RoundedCornerShape(5.dp))) {
            val f = if (max == 0) 0f else (grams.toFloat() / max).coerceIn(0.02f, 1f)
            Box(Modifier.fillMaxWidth(f).height(10.dp).background(color, RoundedCornerShape(5.dp)))
        }
        Row(Modifier.width(84.dp).padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (s.cowUnit) {
                CowIcon(14.dp)
                Spacer(Modifier.width(3.dp))
                Text(formatLitres(grams, s.fartLitre), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Ink, maxLines = 1)
            } else {
                Text(formatCo2(grams), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Ink, maxLines = 1)
            }
        }
    }
}

@Composable
private fun ArrivalCard(grams: Int, s: PlannerState, vm: PlannerViewModel) {
    Column(
        Modifier.fillMaxWidth().padding(bottom = 10.dp).background(Co2Soft, RoundedCornerShape(16.dp)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(tr("Vous êtes arrivé", "You have arrived"), fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Co2Green)
        if (grams > 0) {
            Amount(grams, s, prefix = tr("Environ ", "About "), suffix = tr(" évités, ajoutés au compteur", " avoided, added to the counter"), fontSize = 14.sp, weight = FontWeight.Normal)
            if (s.cowUnit) Hint(tr("soit ${formatCo2(grams)} de CO₂", "that's ${formatCo2(grams)} of CO₂"))
        } else {
            Text(tr("Trajet terminé.", "Trip finished."), fontSize = 14.sp, color = Co2Green)
        }
        if (s.cowUnit) s.justUnlocked.forEach { a -> AchievementBanner(a, vm) }
        Row {
            if (s.cowUnit) {
                TextButton(onClick = vm::openPets) { Text(tr("Compteur du jour", "Today's counter"), color = Co2Green) }
            } else {
                TextButton(onClick = vm::openCo2) { Text(tr("Mon CO₂", "My CO₂"), color = Co2Green) }
            }
            TextButton(onClick = vm::dismissArrival) { Text("OK", color = Co2Green) }
        }
    }
}

/** Bannière « Succès débloqué », avec une petite animation d'entrée. */
@Composable
fun AchievementBanner(a: Achievement, vm: PlannerViewModel) {
    val scale = remember { Animatable(0.6f) }
    LaunchedEffect(a) { scale.animateTo(1f, spring(dampingRatio = 0.45f, stiffness = 300f)) }
    Surface(
        onClick = vm::openAchievements,
        shape = RoundedCornerShape(14.dp),
        color = Color(0xFFFFF4E0),
        modifier = Modifier.fillMaxWidth().graphicsLayer { scaleX = scale.value; scaleY = scale.value },
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(CarboIcons.Trophy, null, tint = Color(0xFF8A4B00), modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(10.dp))
            Column {
                Text(tr("Succès débloqué : ${a.title}", "Achievement unlocked: ${a.title}"), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Ink)
                Text(a.condition, fontSize = 12.sp, color = Muted)
            }
        }
    }
}

@Composable
private fun LegStep(leg: LegInfo, index: Int, s: PlannerState, vm: PlannerViewModel) {
    val line = leg.line?.let(s.lines::get)
    val from = vm.station(leg.fromStation)
    val to = vm.station(leg.toStation)
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
        Text(formatTime(leg.depart), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Ink, modifier = Modifier.width(50.dp).padding(top = 1.dp))
        Column(Modifier.width(16.dp).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
            if (leg.kind == LegType.RIDE && line != null) {
                Box(Modifier.padding(top = 3.dp).size(14.dp).background(lineColor(line), CircleShape))
                Box(Modifier.width(6.dp).weight(1f).background(lineColor(line), RoundedCornerShape(3.dp)))
            } else {
                Box(Modifier.padding(top = 4.dp).size(12.dp).border(3.dp, if (index == 0) Forest else Ink, CircleShape))
                Box(Modifier.width(2.dp).weight(1f).background(Hairline))
            }
        }
        Spacer(Modifier.width(12.dp))
        // Double tap sur une étape en véhicule : tous les arrêts, avec l'heure de passage (retour du 17/12).
        var stopsOpen by remember(leg.depart, leg.line) { androidx.compose.runtime.mutableStateOf(false) }
        var ridesOpen by remember(leg.depart, leg.line) { androidx.compose.runtime.mutableStateOf(false) }
        val canOpen = leg.kind == LegType.RIDE && leg.stations.size >= 2 && leg.times.size == leg.stations.size
        Column(
            Modifier.weight(1f).padding(bottom = 16.dp).then(
                if (canOpen) Modifier.pointerInput(leg.depart) { detectTapGestures(onDoubleTap = { stopsOpen = !stopsOpen }) } else Modifier,
            ),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            when (leg.kind) {
                LegType.RIDE -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(from?.label ?: "", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Ink, modifier = Modifier.weight(1f, fill = false))
                        Spacer(Modifier.width(8.dp))
                        // Un appui sur la ligne : ses prochains passages (retour du 18/12, comme Citymapper).
                        line?.let { Box(Modifier.clickable { ridesOpen = !ridesOpen }) { LineBadge(it) } }
                    }
                    val direction = vm.station(leg.direction)?.name
                    Hint(
                        listOfNotNull(
                            direction?.let { tr("Direction $it", "Towards $it") },
                            tr("${leg.stops} arrêt${if (leg.stops > 1u) "s" else ""}", "${leg.stops} stop${if (leg.stops > 1u) "s" else ""}"),
                            formatDuration((leg.arrive - leg.depart).toInt()),
                            leg.distanceM.takeIf { it > 0u }?.let { formatDistance(it.toDouble()) },
                            leg.distanceM.takeIf { it > 0u }?.let { "${formatCo2(leg.co2G.toInt())} CO₂" },
                        ).joinToString(" · "),
                    )
                    if (line?.replacement == true) Hint(tr("Bus de remplacement", "Replacement bus"))
                    LegLiveRow(leg, s, vm.station(leg.direction)?.name)
                    if (canOpen) {
                        Text(
                            if (stopsOpen) tr("Masquer les arrêts ▴", "Hide stops ▴") else tr("Voir les ${leg.stations.size} arrêts et leurs heures ▾", "Show the ${leg.stations.size} stops and times ▾"),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Forest,
                            modifier = Modifier.clickable { stopsOpen = !stopsOpen }.padding(vertical = 2.dp),
                        )
                        if (stopsOpen) StopsList(leg, s, vm, line?.let { lineColor(it) } ?: Forest)
                    }
                    if (line != null && leg.fromStation != null && leg.toStation != null) {
                        Text(
                            if (ridesOpen) tr("Masquer les prochains passages ▴", "Hide next departures ▴") else tr("Prochains passages et heures d'arrivée ▾", "Next departures and arrival times ▾"),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Forest,
                            modifier = Modifier.clickable { ridesOpen = !ridesOpen }.padding(vertical = 2.dp),
                        )
                        if (ridesOpen) NextRides(leg, s, vm)
                    }
                    CrowdRow(leg, vm)
                    line?.let { LineAlerts(it, s) }
                    if (to != null && !to.navigo) NavigoBadge()
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        line?.let { l -> StepButton(tr("Éviter ${badgeText(l)}", "Avoid ${badgeText(l)}")) { vm.avoidLineAndReplan(l.idx) } }
                    }
                }
                LegType.WALK -> {
                    Text(from?.label ?: if (index == 0) endpointName(s.from) else "", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Ink)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(CarboIcons.Walk, null, tint = Muted, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Hint(tr("Marcher ${formatDuration((leg.arrive - leg.depart).toInt())}", "Walk ${formatDuration((leg.arrive - leg.depart).toInt())}") + (to?.let { tr(" jusqu'à ${it.name}", " to ${it.name}") } ?: ""))
                    }
                    if (leg.distanceM >= 60u) {
                        val street = walkKey(leg)?.let { s.streetPaths[it] } != null
                        Hint(if (street) tr("Chemin dans les rues sur la carte", "Street route shown on the map") else tr("Chemin dans les rues : en attente de réseau (ligne droite)", "Street route: waiting for a connection (straight line)"))
                    }
                }
                LegType.TRANSFER -> {
                    Text(from?.label ?: "", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Ink)
                    Hint(tr("Correspondance ${formatDuration((leg.arrive - leg.depart).toInt())}", "Change ${formatDuration((leg.arrive - leg.depart).toInt())}"))
                }
                LegType.BIKE -> BikeStep(leg, index, s, to?.name)
            }
        }
    }
}

/**
 * Prochains passages de la ligne d'une étape, de la gare de montée à celle de
 * descente, avec l'heure d'arrivée (horaires du paquet, hors ligne) ; le départ
 * du trajet est en gras. Comme dans Citymapper (retour du 18/12).
 */
@Composable
private fun NextRides(leg: LegInfo, s: PlannerState, vm: PlannerViewModel) {
    val rides by androidx.compose.runtime.produceState<List<io.github.chatcarbo.carbogo.core.NextRideInfo>?>(null, leg.depart, leg.line, leg.fromStation, leg.toStation) {
        value = vm.nextRides(leg)
    }
    val now = if (s.dayOffset == 0) vm.nowMinutes() else -1
    Column(Modifier.padding(top = 2.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        val list = rides
        when {
            list == null -> Hint(tr("Recherche des prochains passages…", "Looking for next departures…"))
            list.isEmpty() -> Hint(tr("Aucun autre passage dans les 2 heures.", "No other departure within 2 hours."))
            else -> list.forEach { r ->
                val mine = r.depart == leg.depart && r.arrive == leg.arrive
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "${formatTime(r.depart)} → ${formatTime(r.arrive)}",
                        fontSize = 13.sp,
                        fontWeight = if (mine) FontWeight.Bold else FontWeight.Normal,
                        color = Ink,
                        modifier = Modifier.width(110.dp),
                    )
                    Text(
                        listOfNotNull(
                            formatDuration((r.arrive - r.depart).toInt()),
                            vm.station(r.direction)?.name?.let { tr("direction $it", "towards $it") },
                            if (mine) tr("ce trajet", "this trip") else if (now >= 0) (r.depart.toInt() - now).takeIf { it >= 0 }?.let { tr("dans $it min", "in $it min") } else null,
                        ).joinToString(" · "),
                        fontSize = 12.sp,
                        color = if (mine) Forest else Muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        if (!list.isNullOrEmpty()) Hint(tr("Horaires prévus ; le temps réel du prochain départ est affiché plus haut.", "Scheduled times; the live time of the next departure is shown above."))
    }
}

/**
 * Arrêts d'une étape en véhicule et heure de passage à chacun. Si le temps réel
 * annonce un retard au départ, les heures sont décalées d'autant (l'horaire prévu
 * reste barré à côté). Pendant le trajet, les arrêts déjà passés sont grisés.
 */
@Composable
private fun StopsList(leg: LegInfo, s: PlannerState, vm: PlannerViewModel, color: Color) {
    val delay = legLive(leg, s, vm.station(leg.direction)?.name)?.match?.takeIf { !it.cancelled }?.delayMin?.coerceIn(-3, 120) ?: 0
    val now = if (s.dayOffset == 0) vm.nowMinutes() else -1
    Column(Modifier.padding(top = 2.dp, bottom = 4.dp)) {
        if (delay >= 2) Hint(tr("Heures recalées sur le temps réel : + $delay min", "Times adjusted to real time: + $delay min"), Modifier.padding(bottom = 4.dp))
        // La ville seulement au premier arrêt et quand elle change : la liste reste lisible.
        val stops = leg.stations.map(vm::station)
        leg.stations.indices.forEach { k ->
            val stop = stops[k]
            val planned = leg.times[k].toInt()
            val at = planned + delay
            val passed = now >= 0 && at < now
            val ends = k == 0 || k == leg.stations.lastIndex
            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(if (ends) 10.dp else 7.dp).background(if (passed) Hairline else color, CircleShape))
                Spacer(Modifier.width(10.dp))
                Text(
                    formatTime(at.toUInt()),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = when {
                        passed -> Muted
                        delay >= 2 -> AlertRed
                        else -> Ink
                    },
                    modifier = Modifier.width(46.dp),
                )
                if (delay >= 2) {
                    Text(
                        formatTime(planned.toUInt()),
                        fontSize = 11.sp,
                        color = Muted,
                        textDecoration = androidx.compose.ui.text.style.TextDecoration.LineThrough,
                        modifier = Modifier.width(40.dp),
                    )
                }
                Text(
                    (if (k == 0 || stop?.city != stops[k - 1]?.city) stop?.label else stop?.name) ?: "?",
                    fontSize = 13.sp,
                    fontWeight = if (ends) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (passed) Muted else Ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * Affluence estimée en gare (validations IDFM) et conseil de placement pour la
 * correspondance suivante.
 */
@Composable
private fun CrowdRow(leg: LegInfo, vm: PlannerViewModel) {
    val board = io.github.chatcarbo.carbogo.Crowd.label(leg.crowdBoard.toInt())
    val peak = io.github.chatcarbo.carbogo.Crowd.label(leg.crowdPeak.toInt())
    if (board != null || peak != null) {
        val peakAt = leg.crowdPeakStation?.takeIf { leg.crowdPeak > leg.crowdBoard }?.let { vm.station(it)?.name }
        Row(verticalAlignment = Alignment.CenterVertically) {
            CrowdDots(maxOf(leg.crowdBoard, leg.crowdPeak).toInt())
            Spacer(Modifier.width(6.dp))
            Hint(
                buildString {
                    append(tr("Affluence estimée", "Estimated crowding"))
                    board?.let { append(tr(" : $it au départ", ": $it when boarding")) }
                    if (peakAt != null && peak != null) append(if (board != null) tr(", $peak à $peakAt", ", $peak at $peakAt") else tr(" : $peak à $peakAt", ": $peak at $peakAt"))
                },
            )
        }
    }
    io.github.chatcarbo.carbogo.Crowd.placement(leg)?.let { where ->
        Tip(tr("Pour la correspondance, monte plutôt $where", "For your change, board $where"))
    }
}

/** Conseil d'une étape : cadre bleu à texte blanc, pour le distinguer des informations du trajet (retour du 24/12). */
@Composable
private fun Tip(text: String) {
    Text(
        text,
        fontSize = 13.sp,
        color = Color.White,
        modifier = Modifier.padding(vertical = 2.dp).background(Navy, RoundedCornerShape(10.dp)).padding(horizontal = 10.dp, vertical = 6.dp),
    )
}

/** Quatre points, remplis selon le niveau d'affluence (orange au-delà de « normale »). */
@Composable
fun CrowdDots(level: Int) {
    val on = if (level >= 3) Orange else Forest
    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        repeat(4) { i ->
            Box(Modifier.size(7.dp).background(if (i < level) on else Hairline, CircleShape))
        }
    }
}

/** Étape à vélo : Vélib (stations et disponibilités en direct) ou vélo personnel. */
@Composable
private fun BikeStep(leg: io.github.chatcarbo.carbogo.core.LegInfo, index: Int, s: PlannerState, toName: String? = null) {
    val v = s.tiles?.velib?.takeIf { s.selected == io.github.chatcarbo.carbogo.PlannerViewModel.VELIB_SELECTED }
    val ride = formatDuration((leg.arrive - leg.depart).toInt())
    val details = listOfNotNull(ride, formatDistance(leg.distanceM.toDouble()), "${formatCo2(leg.co2G.toInt())} CO₂").joinToString(" · ")
    if (v == null) {
        Text(if (index == 0) endpointName(s.from) else "", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Ink)
        if (toName != null) {
            // Sobre, trajet mixte : le vélo personnel jusqu'à la gare, puis les transports.
            Hint(tr("À vélo jusqu'à $toName : $details", "Cycle to $toName: $details"))
            Tip(tr("Compter 2 min pour garer et attacher le vélo.", "Allow 2 min to park and lock your bike."))
        } else {
            Hint(tr("À vélo : $details", "By bike: $details"))
        }
    } else {
        Text(tr("Station Vélib ${v.from.name}", "Vélib station ${v.from.name}"), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Ink)
        Hint(
            v.fromStatus?.let { st ->
                tr("${st.mechanical} mécanique${if (st.mechanical > 1) "s" else ""} · ${st.ebike} électrique${if (st.ebike > 1) "s" else ""} disponibles", "${st.mechanical} mechanical · ${st.ebike} electric available")
            } ?: tr("Disponibilités inconnues (pas de réseau)", "Availability unknown (no connection)"),
        )
        Hint((if (v.electric) tr("Vélib électrique : ", "Electric Vélib: ") else tr("Vélib : ", "Vélib: ")) + details + tr(" (1 min pour prendre et 1 min pour rendre le vélo)", " (1 min to pick up and 1 min to return the bike)"))
        Text(tr("Rendre à ${v.to.name}", "Return at ${v.to.name}"), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Ink)
        Hint(v.toStatus?.let { tr("${it.docks} place${if (it.docks > 1) "s" else ""} libre${if (it.docks > 1) "s" else ""}", "${it.docks} free dock${if (it.docks > 1) "s" else ""}") } ?: tr("Places libres inconnues", "Free docks unknown"))
        Hint(tr("Disponibilités Vélib Métropole en direct, relues chaque minute (licence ODbL).", "Live Vélib Métropole availability, refreshed every minute (ODbL licence)."))
    }
}

@Composable
private fun ArrivalStep(plan: PlanInfo, vm: PlannerViewModel) {
    val last = plan.legs.lastOrNull()
    val name = vm.station(last?.toStation)?.label ?: endpointName(vm.state.value.to)
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 12.dp)) {
        Text(formatTime(plan.arrive), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Ink, modifier = Modifier.width(50.dp))
        Box(Modifier.width(16.dp), contentAlignment = Alignment.Center) { Box(Modifier.size(14.dp).background(Orange, RoundedCornerShape(4.dp))) }
        Spacer(Modifier.width(12.dp))
        Text(name, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Ink)
    }
}

@Composable
private fun StepButton(text: String, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        contentPadding = ButtonDefaults.TextButtonContentPadding,
        modifier = Modifier.heightIn(min = 36.dp),
    ) {
        Text(text, fontSize = 13.sp, color = Navy, maxLines = 1)
    }
}

// ------------------------------------------------------------------ choix sur la carte

@Composable
fun ColumnScope.PickSheet(s: PlannerState, vm: PlannerViewModel) {
    val from = s.pickField == Field.FROM
    val chosen = if (from) s.fromStations else s.toStations
    Text(if (from) tr("Stations de départ", "Start stations") else tr("Stations d'arrivée", "Destination stations"), fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Navy)
    Hint(
        if (chosen.isEmpty()) tr("Touchez une ou plusieurs stations, sur la carte ou dans la liste. Sans choix, toutes les stations à moins de 1 km comptent.", "Tap one or more stations, on the map or in the list. If you choose none, all stations within 1 km count.")
        else tr("${chosen.size} station${if (chosen.size > 1) "s" else ""} choisie${if (chosen.size > 1) "s" else ""} : l'itinéraire ${if (from) "partira" else "arrivera"} de l'une d'elles.", "${chosen.size} station${if (chosen.size > 1) "s" else ""} chosen: the trip will ${if (from) "start from" else "end at"} ${if (chosen.size > 1) "one of them" else "it"}."),
    )
    Spacer(Modifier.height(8.dp))
    LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (s.pickNearby.isEmpty()) {
            item { Hint(tr("Aucune station à moins de 800 m.", "No station within 800 m."), Modifier.padding(vertical = 8.dp)) }
        }
        items(s.pickNearby, key = { it.station.idx.toLong() }) { p ->
            val on = p.station.idx in chosen
            OptionRow(onClick = { vm.togglePickStation(p.station.idx) }, highlight = on) {
                Checkbox(checked = on, onCheckedChange = { vm.togglePickStation(p.station.idx) })
                Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                    Text(p.station.label, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(top = 4.dp)) {
                        p.station.lines.mapNotNull { s.lines[it] }.sortedBy { it.mode }.take(10).forEach { LineBadge(it) }
                        if (!p.station.navigo) NavigoBadge()
                    }
                }
                Spacer(Modifier.width(8.dp))
                Column(horizontalAlignment = Alignment.End) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(CarboIcons.Walk, null, tint = Muted, modifier = Modifier.size(14.dp))
                        Text("${p.walkMinutes} min", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Ink)
                    }
                    Hint(formatDistance(p.distanceM))
                }
            }
        }
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = vm::clearPick, enabled = chosen.isNotEmpty(), modifier = Modifier.weight(1f)) {
            Text(tr("Toutes les stations", "All stations"), maxLines = 1)
        }
        Button(
            onClick = vm::confirmPick,
            colors = ButtonDefaults.buttonColors(containerColor = Forest),
            modifier = Modifier.weight(1f),
        ) { Text(tr("Valider", "Confirm"), maxLines = 1) }
    }
}

@Composable
private fun OptionRow(onClick: () -> Unit, highlight: Boolean = false, content: @Composable () -> Unit) {
    Surface(onClick = onClick, shape = RoundedCornerShape(12.dp), color = if (highlight) GreenSoft else Mist) {
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            content()
        }
    }
}

@Composable
private fun SwitchRow(label: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 14.sp, color = Ink, modifier = Modifier.weight(1f))
        Switch(checked = on, onCheckedChange = onChange, colors = SwitchDefaults.colors(checkedTrackColor = Forest))
    }
}

// ------------------------------------------------------------------ réglages

@Composable
fun ColumnScope.SettingsSheet(s: PlannerState, vm: PlannerViewModel) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        SectionTitle(tr("À éviter", "To avoid"), Modifier.weight(1f))
        Button(onClick = vm::closeSettings, colors = ButtonDefaults.buttonColors(containerColor = Forest)) { Text(tr("Terminé", "Done")) }
    }
    LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Hint(tr("Modes de transport", "Transport modes"))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                MODE_NAMES.forEachIndexed { i, name ->
                    val mode = i.toUInt()
                    FilterChip(selected = mode in s.avoidModes, onClick = { vm.toggleMode(mode) }, label = { Text(name) })
                }
            }
        }
        item {
            OutlinedTextField(
                value = s.avoidQuery,
                onValueChange = vm::searchAvoid,
                singleLine = true,
                label = { Text(tr("Ajouter une ligne ou une gare", "Add a line or a station")) },
                placeholder = { Text("13, RER B, Châtelet…") },
                modifier = Modifier.fillMaxWidth(),
            )
        }
        items(s.avoidCandidates) { cand ->
            when (cand) {
                is AvoidCandidate.Line -> OptionRow(onClick = { vm.toggleLine(cand.line.idx); vm.searchAvoid("") }) {
                    LineBadge(cand.line)
                    Spacer(Modifier.width(10.dp))
                    Text(cand.line.longName, fontSize = 14.sp, color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                }
                is AvoidCandidate.Station -> OptionRow(onClick = { vm.toggleStation(cand.station.idx); vm.searchAvoid("") }) {
                    Icon(Icons.Filled.LocationOn, null, tint = Muted)
                    Spacer(Modifier.width(10.dp))
                    Text(cand.station.label, fontSize = 14.sp, color = Ink)
                }
            }
        }
        if (s.avoidLines.isNotEmpty() || s.avoidStations.isNotEmpty()) {
            item { Hint(tr("Évités (touchez pour retirer)", "Avoided (tap to remove)"), Modifier.padding(top = 6.dp)) }
            item {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    s.avoidLines.mapNotNull { s.lines[it] }.forEach { l ->
                        FilterChip(selected = true, onClick = { vm.toggleLine(l.idx) }, label = { Text("${badgeText(l)} ✕") })
                    }
                    s.avoidStations.forEach { idx ->
                        FilterChip(selected = true, onClick = { vm.toggleStation(idx) }, label = { Text("${vm.station(idx)?.label ?: "?"} ✕") })
                    }
                }
            }
        }
    }
}

/** Réglages : horaires de la semaine (paquet publié chaque lundi, téléchargé par l'app). */
@Composable
private fun OfflineMapPrefs(s: PlannerState, vm: PlannerViewModel) {
    Text(tr("Carte hors ligne", "Offline map"), fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Navy)
    SwitchRow(tr("Télécharger la carte de l'Île-de-France (environ 105 Mo à télécharger, 135 Mo sur le téléphone)", "Download the Paris region map (about 105 MB to download, 135 MB on the phone)"), s.offlineMap, vm::setOfflineMap)
    Hint(
        tr("La carte s'affiche alors sans réseau, et plus aucune tuile n'est demandée en ligne. ", "The map then works without a connection, and no more tiles are requested online. ") +
            tr("Elle est mise à jour une fois par mois (vérifiée chaque semaine, en Wi-Fi seulement). ", "It is updated once a month (checked every week, on Wi-Fi only). ") +
            tr("Elle couvre l'Île-de-France et les gares desservies au-delà (Épernon, Creil, Château-Thierry…), avec une marge d'environ 5 km. Désactiver supprime la carte du téléphone.", "It covers the Paris region and the stations served beyond it (Épernon, Creil, Château-Thierry…), with a margin of about 5 km. Turning this off deletes the map from the phone."),
    )
    s.offlineProgress?.let { pct ->
        androidx.compose.material3.LinearProgressIndicator(progress = { pct / 100f }, color = Forest, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp))
        Hint(tr("Téléchargement : $pct %", "Download: $pct%"))
    }
    if (s.offlineMap && !s.offlineBusy) {
        OutlinedButton(onClick = { vm.checkOfflineMap(force = true) }) { Text(tr("Vérifier maintenant", "Check now"), color = Navy) }
    }
    listOfNotNull(
        s.offlineVersion?.takeIf { it.length == 8 }?.let { v -> tr("Carte du ${v.substring(6, 8)}/${v.substring(4, 6)}/${v.substring(0, 4)}", "Map from ${v.substring(0, 4)}-${v.substring(4, 6)}-${v.substring(6, 8)}") },
        s.offlineNote,
    ).forEach { Hint(it) }
}

/** Réglages : guidage écran éteint (optimisation de batterie). */
@Composable
private fun GuidePrefs() {
    val context = LocalContext.current
    // Relu au retour sur l'écran (après la fenêtre du système).
    var ignoring by remember { androidx.compose.runtime.mutableStateOf(io.github.chatcarbo.carbogo.Battery.ignoring(context)) }
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    androidx.compose.runtime.DisposableEffect(lifecycle) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) ignoring = io.github.chatcarbo.carbogo.Battery.ignoring(context)
        }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs) }
    }
    Text(tr("Guidage", "Guidance"), fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Navy)
    if (ignoring) {
        Hint(tr("CarboGO n'est pas limité par l'optimisation de batterie : les alertes « Descends à la prochaine » partent aussi téléphone dans la poche.", "CarboGO is not limited by battery optimisation: “Get off at the next stop” alerts also work with the phone in your pocket."))
    } else {
        Hint(tr("Certains téléphones coupent le guidage quand l'écran est éteint. Excluez CarboGO de l'optimisation de batterie pour recevoir « Descends à la prochaine » téléphone dans la poche. Le guidage ne tourne que pendant « Y aller ».", "Some phones stop guidance when the screen is off. Exclude CarboGO from battery optimisation to get “Get off at the next stop” with the phone in your pocket. Guidance only runs during “Go”."))
        if (io.github.chatcarbo.carbogo.BuildConfig.PLAY) Hint(tr("Dans la liste qui s'ouvre, affichez toutes les applications, puis choisissez CarboGO.", "In the list that opens, show all apps, then choose CarboGO."))
        OutlinedButton(onClick = { io.github.chatcarbo.carbogo.Battery.request(context) }) { Text(tr("Ne plus limiter CarboGO", "Stop limiting CarboGO"), color = Navy) }
    }
}

/** Réglages : export et import des données (changer de téléphone sans rien perdre). */
@Composable
private fun BackupPrefs(s: PlannerState, vm: PlannerViewModel) {
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        uri?.let(vm::exportData)
    }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(vm::importData)
    }
    Text(tr("Sauvegarde", "Backup"), fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Navy)
    Hint(
        tr("La sauvegarde Android est désactivée : rien ne quitte le téléphone sans vous. ", "Android backup is turned off: nothing leaves the phone without you. ") +
            tr("Exportez favoris, éléments à éviter, réglages, compteur de CO₂ et succès dans un fichier JSON, ", "Export favourites, items to avoid, settings, CO₂ counter and achievements to a JSON file, ") +
            tr("puis importez-le sur un autre téléphone. L'import ajoute aux données présentes sans rien effacer. ", "then import it on another phone. Importing adds to the existing data without deleting anything. ") +
            tr("La clé PRIM personnelle n'est jamais exportée.", "Your personal PRIM key is never exported."),
    )
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedButton(
            onClick = { exporter.launch(io.github.chatcarbo.carbogo.Backup.fileName(java.time.LocalDate.now(io.github.chatcarbo.carbogo.PARIS))) },
            enabled = !s.loading,
        ) { Text(tr("Exporter", "Export"), color = Navy) }
        OutlinedButton(
            onClick = { importer.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) },
            enabled = !s.loading,
        ) { Text(tr("Importer", "Import"), color = Navy) }
    }
    s.backupNote?.let { Hint(it) }
}

@Composable
private fun DataPrefs(s: PlannerState, vm: PlannerViewModel) {
    Text(tr("Horaires", "Timetables"), fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Navy)
    val range = if (s.dataStart != null && s.dataLast != null) {
        tr("Horaires du ${frenchDate(s.dataStart)} au ${frenchDate(s.dataLast)}", "Timetables from ${frenchDate(s.dataStart)} to ${frenchDate(s.dataLast)}")
    } else {
        tr("Horaires : dates inconnues", "Timetables: unknown dates")
    }
    Text(range, fontSize = 14.sp, color = Ink)
    Hint(tr("Mis à jour automatiquement chaque semaine, sans nouvelle version de l'app : un nouveau paquet est publié le lundi et le téléphone le télécharge (environ 10 Mo).", "Updated automatically every week, without a new version of the app: a new package is published on Mondays and the phone downloads it (about 10 MB)."))
    SwitchRow(tr("Télécharger aussi sur réseau mobile", "Also download on mobile data"), s.dataMobile, vm::setDataMobile)
    if (!s.dataMobile) Hint(tr("Sinon en Wi-Fi seulement, sauf si les horaires expirent dans moins de 3 jours.", "Otherwise on Wi-Fi only, unless the timetables expire in less than 3 days."))
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        val step = dataStep(s)
        OutlinedButton(onClick = { vm.checkData(force = true) }, enabled = step == null) {
            Text(step ?: tr("Vérifier maintenant", "Check now"), color = Navy)
        }
        if (s.dataPending && step == null) {
            OutlinedButton(onClick = vm::applyDataUpdate) { Text(tr("Installer", "Install"), color = Forest) }
        }
    }
    s.dataProgress?.let { pct ->
        androidx.compose.material3.LinearProgressIndicator(progress = { pct / 100f }, color = Forest, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp))
    }
    val checked = if (s.dataCheckedAt > 0) {
        val t = java.time.Instant.ofEpochMilli(s.dataCheckedAt).atZone(io.github.chatcarbo.carbogo.PARIS)
        tr("Dernière vérification : ", "Last checked: ") + frenchDate(t.toLocalDate()) + tr(" à ", " at ") + t.format(java.time.format.DateTimeFormatter.ofPattern(tr("H'h'mm", "H:mm")))
    } else {
        null
    }
    listOfNotNull(s.dataNote.takeIf { dataStep(s) == null }, checked).forEach { Hint(it) }
}

/** Où en est la mise à jour des horaires ; null si rien n'est en cours. */
internal fun dataStep(s: PlannerState): String? = when {
    s.dataInstalling -> tr("Installation…", "Installing…")
    s.dataProgress != null -> tr("Téléchargement : ${s.dataProgress} %", "Download: ${s.dataProgress}%")
    s.dataBusy -> tr("Vérification…", "Checking…")
    else -> null
}

/** Écran « Réglages », avec un onglet « À propos » à part (retour du 17/12). */
@Composable
fun PrefsScreen(s: PlannerState, vm: PlannerViewModel) {
    var tab by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableIntStateOf(0) }
    Surface(color = Meadow, modifier = Modifier.fillMaxSize()) {
        Column(Modifier.statusBarsPadding()) {
            Row(Modifier.padding(horizontal = 18.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { vm.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("Retour", "Back"), tint = Navy) }
                Text(if (tab == 0) tr("Réglages", "Settings") else tr("À propos", "About"), fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Navy)
            }
            Row(Modifier.padding(horizontal = 18.dp).fillMaxWidth().background(Mist, RoundedCornerShape(18.dp)).padding(3.dp)) {
                Segment(tr("Réglages", "Settings"), tab == 0, Modifier.weight(1f)) { tab = 0 }
                Segment(tr("À propos", "About"), tab == 1, Modifier.weight(1f)) { tab = 1 }
            }
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (tab == 0) SettingsTab(s, vm) else AboutTab(s)
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

/** Langue de l'app, en tête des réglages : le titre se lit dans les deux langues. */
@Composable
private fun LanguagePrefs(s: PlannerState, vm: PlannerViewModel) {
    val activity = androidx.activity.compose.LocalActivity.current
    Text("Langue · Language", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Navy)
    Row(Modifier.fillMaxWidth().background(Mist, RoundedCornerShape(18.dp)).padding(3.dp)) {
        LangChoice.entries.forEach { c ->
            val name = when (c) {
                LangChoice.AUTO -> tr("Automatique", "Automatic")
                LangChoice.FR -> "Français"
                LangChoice.EN -> "English"
            }
            Segment(name, s.lang == c, Modifier.weight(1f)) {
                // L'écran est recréé : les fenêtres d'Android (heure, jour) changent aussi de langue.
                if (s.lang != c) {
                    vm.setLang(c)
                    activity?.recreate()
                }
            }
        }
    }
    Hint(tr("Automatique : français si le téléphone est en français, sinon anglais.", "Automatic: French if the phone is in French, otherwise English."))
}

@Composable
private fun SettingsTab(s: PlannerState, vm: PlannerViewModel) {
    LanguagePrefs(s, vm)
    HorizontalDivider(color = Hairline, modifier = Modifier.padding(vertical = 8.dp))
    OutlinedButton(onClick = { vm.open(io.github.chatcarbo.carbogo.Screen.SETTINGS) }, modifier = Modifier.fillMaxWidth()) {
        Text(if (s.avoidCount > 0) tr("Lignes, gares et modes à éviter (${s.avoidCount})", "Lines, stations and modes to avoid (${s.avoidCount})") else tr("Lignes, gares et modes à éviter", "Lines, stations and modes to avoid"), color = Navy)
    }
    HorizontalDivider(color = Hairline, modifier = Modifier.padding(vertical = 8.dp))
    RealtimePrefs(s, vm)
    HorizontalDivider(color = Hairline, modifier = Modifier.padding(vertical = 8.dp))
    GuidePrefs()
    HorizontalDivider(color = Hairline, modifier = Modifier.padding(vertical = 8.dp))
    DataPrefs(s, vm)
    HorizontalDivider(color = Hairline, modifier = Modifier.padding(vertical = 8.dp))
    OfflineMapPrefs(s, vm)
    HorizontalDivider(color = Hairline, modifier = Modifier.padding(vertical = 8.dp))
    BackupPrefs(s, vm)
    HorizontalDivider(color = Hairline, modifier = Modifier.padding(vertical = 8.dp))
    Text("CO₂", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Navy)
    SwitchRow(tr("Compter en litres de prout (unité ludique)", "Count in litres of cow fart (fun unit)"), s.cowUnit, vm::setCowUnit)
    // Les succès vont avec l'unité ludique.
    if (s.cowUnit) SwitchRow(tr("Notification à chaque succès", "Notification for each achievement"), s.achievementNotif, vm::setAchievementNotif)
}
