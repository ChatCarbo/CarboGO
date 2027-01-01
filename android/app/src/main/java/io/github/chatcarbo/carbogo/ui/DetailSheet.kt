package io.github.chatcarbo.carbogo.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.chatcarbo.carbogo.Co2Equivalent
import io.github.chatcarbo.carbogo.Crowd
import io.github.chatcarbo.carbogo.Fares
import io.github.chatcarbo.carbogo.NetworkTrust
import io.github.chatcarbo.carbogo.Notifier
import io.github.chatcarbo.carbogo.MODE_TGV
import io.github.chatcarbo.carbogo.PlannerState
import io.github.chatcarbo.carbogo.PlannerViewModel
import io.github.chatcarbo.carbogo.StationExit
import io.github.chatcarbo.carbogo.TightChange
import io.github.chatcarbo.carbogo.core.LegInfo
import io.github.chatcarbo.carbogo.Severity
import io.github.chatcarbo.carbogo.core.LegType
import io.github.chatcarbo.carbogo.core.LineInfo
import io.github.chatcarbo.carbogo.core.NextRideInfo
import io.github.chatcarbo.carbogo.core.PlanInfo
import io.github.chatcarbo.carbogo.formatCo2
import io.github.chatcarbo.carbogo.formatPets
import io.github.chatcarbo.carbogo.waitAfter
import io.github.chatcarbo.carbogo.walkKey
import io.github.chatcarbo.carbogo.tr

/** Haut du détail : durée et heures, ou heure d'arrivée pendant « Y aller ». Le reste est dans le menu. */
@Composable
fun DetailHeader(s: PlannerState, vm: PlannerViewModel) {
    val plan = s.selectedPlan ?: return
    Row(Modifier.padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        if (s.following) {
            Column(Modifier.weight(1f)) {
                Text(tr("Arrivée ${formatTime(plan.arrive)}", "Arrive ${formatTime(plan.arrive)}"), fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Navy)
                timeLeft(plan.arrive.toInt(), vm.tripNow(s))?.let { Text(it, fontSize = 15.sp, color = Muted) }
            }
            TextButton(onClick = vm::toggleGuideExpanded) {
                Text(if (s.guideExpanded) tr("Réduire", "Collapse") else tr("Tout le trajet", "Whole trip"), color = Forest, fontWeight = FontWeight.SemiBold)
            }
        } else {
            FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(formatDuration((plan.arrive - plan.depart).toInt()), fontSize = 28.sp, fontWeight = FontWeight.Bold, color = Navy, modifier = Modifier.alignByBaseline())
                Text(
                    "${formatTime(plan.depart)} → ${formatTime(plan.arrive)} · ${transfersLabel(plan.transfers).lowercase()}",
                    fontSize = 15.sp, color = Muted, modifier = Modifier.alignByBaseline(),
                )
            }
            ReminderButton(s, vm)
            TripMenu(plan, s, vm)
        }
    }
}

/** « … » : favori, partage et signalement, rangés hors de l'écran. */
@Composable
private fun TripMenu(plan: PlanInfo, s: PlannerState, vm: PlannerViewModel) {
    val context = LocalContext.current
    var open by remember { mutableStateOf(false) }
    var reporting by remember { mutableStateOf(false) }
    if (reporting) ReportDialog(plan, s, { vm.station(it)?.label }) { reporting = false }
    Box {
        IconButton(onClick = { open = true }) { Icon(Icons.Filled.MoreVert, tr("Partager, favori, signaler", "Share, favourite, report"), tint = Navy) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text(tr("Partager le trajet", "Share trip")) }, onClick = {
                open = false
                vm.shareText()?.let { text ->
                    val send = android.content.Intent(android.content.Intent.ACTION_SEND)
                        .setType("text/plain")
                        .putExtra(android.content.Intent.EXTRA_TEXT, text)
                    context.startActivity(android.content.Intent.createChooser(send, tr("Partager le trajet", "Share trip")))
                }
            })
            vm.currentTrip()?.let { trip ->
                DropdownMenuItem(
                    text = { Text(if (trip in s.trips) tr("Retirer des favoris", "Remove from favourites") else tr("Ajouter aux favoris", "Add to favourites")) },
                    onClick = { open = false; vm.toggleCurrentTrip() },
                )
            }
            if (plan.legs.any { it.kind == LegType.RIDE }) {
                DropdownMenuItem(text = { Text(tr("Signaler une erreur", "Report an error")) }, onClick = { open = false; reporting = true })
            }
        }
    }
}

@Composable
fun ColumnScope.DetailSheet(s: PlannerState, vm: PlannerViewModel, askLocation: () -> Unit) {
    val plan = s.selectedPlan ?: return
    val rides = plan.legs.any { it.kind == LegType.RIDE }
    LazyColumn(Modifier.weight(1f)) {
        s.arrivedSavedG?.let { g -> item { ArrivalCard(g, s, vm) } }
        if (s.following && s.offRoute) item { OffRouteCard(vm) }
        s.followNote?.let { note -> item { Hint(note, Modifier.padding(bottom = 10.dp)) } }
        if (!s.following) vm.reminder(s)?.let { r -> item { Hint(tr("Rappel ${reminderTime(r)}", "Reminder ${reminderTime(r)}"), Modifier.padding(bottom = 10.dp)) } }
        // « Y aller », panneau réduit : la suite seulement.
        if (s.following && !s.guideExpanded) {
            s.guide?.let { g -> item { UpNext(g, plan, s, vm) } }
            return@LazyColumn
        }
        val notices = tripNotices(plan, s, vm::station, s.detours[s.selected]).filterNot { it.inStep }
        if (notices.isNotEmpty()) item { NoticeBox(notices) }
        if (rides) item { LiveOutage(s) }
        val changes = tightChanges(plan, s, vm::station).associateBy { it.leg }
        itemsIndexed(plan.legs) { i, leg -> LegStep(leg, i, s, vm, changes[i], waitAfter(plan, i)) }
        item { ArrivalStep(plan, vm) }
        if (plan.carCo2G > 0u) item { Co2Line(plan, s) }
        item { FaresBox(Fares.of(plan, s.lines, vm::station)) }
        if (rides) item { NetworkTrustNote(NetworkTrust.of(plan, s)) }
    }
    if (s.following) {
        OutlinedButton(onClick = vm::stopFollowing, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp).height(50.dp)) {
            Text(tr("Arrêter", "Stop"), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Navy)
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
            tr("Active la localisation pour suivre le trajet. Si Android ne la propose pas, autorise-la dans les réglages du téléphone.", "Turn on location to follow the trip. If Android does not offer it, allow it in the phone settings."),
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

/**
 * Écolo sans point de départ connu : à la place des cartes À pied et À vélo,
 * un message et un bouton qui ouvre le réglage (localisation du téléphone, ou
 * autorisation de l'app quand elle n'est pas accordée).
 */
@Composable
internal fun NoStartCard(permitted: Boolean) {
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

/** Une ligne de CO₂ ; un appui montre la comparaison avec la voiture. */
@Composable
private fun Co2Line(plan: PlanInfo, s: PlannerState) {
    var open by rememberSaveable { mutableStateOf(false) }
    val saved = plan.savedCo2G.toInt()
    Column(Modifier.padding(bottom = 6.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { open = !open }, verticalAlignment = Alignment.CenterVertically) {
            if (s.cowUnit) CowIcon(20.dp) else Icon(CarboIcons.Leaf, null, tint = Forest, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                when {
                    saved <= 0 -> tr("Pas d'économie de CO₂ par rapport à la voiture", "No CO₂ saved compared with driving")
                    s.cowUnit -> tr("${formatPets(saved, s.fartLitre)} de moins qu'en voiture", "${formatPets(saved, s.fartLitre)} less than driving")
                    else -> tr("${formatCo2(saved)} de CO₂ de moins qu'en voiture", "${formatCo2(saved)} of CO₂ less than driving")
                },
                fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = if (saved > 0) Co2Green else Muted, modifier = Modifier.weight(1f),
            )
            Chevron(open)
        }
        if (open) {
            Co2Summary(plan, s)
            Hint(
                tr("Estimation : facteurs ADEME (Base Empreinte) par voyageur et par km ; voiture moyenne sur 1,3 × la distance à vol d'oiseau.", "Estimate: ADEME factors (Base Empreinte) per passenger and per km; average car over 1.3 × the straight-line distance."),
                Modifier.padding(top = 6.dp),
            )
        }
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
private fun ArrivalCard(grams: Int, s: PlannerState, vm: PlannerViewModel) {
    Column(
        Modifier.fillMaxWidth().padding(bottom = 10.dp).background(Co2Soft, RoundedCornerShape(16.dp)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(tr("Tu es arrivé", "You have arrived"), fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Co2Green)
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

@Composable
private fun LegStep(leg: LegInfo, index: Int, s: PlannerState, vm: PlannerViewModel, change: TightChange?, wait: Int?) {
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
        var open by rememberSaveable(leg.depart.toInt(), leg.line?.toInt()) { mutableStateOf(false) }
        Column(Modifier.weight(1f).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            when (leg.kind) {
                LegType.RIDE -> {
                    Text(from?.label ?: "", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Ink)
                    change?.let { ChangeNote(it) }
                    val direction = vm.station(leg.direction)?.name
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClickLabel = if (open) tr("Replier l'étape", "Collapse this step") else tr("Déplier l'étape", "Expand this step")) { open = !open },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        line?.let { LineBadge(it, large = true) }
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            direction?.let { Text(tr("vers $it", "to $it"), fontSize = 15.sp, fontWeight = FontWeight.Medium, color = Ink) }
                            Hint(tr("${leg.stops} arrêt${if (leg.stops > 1u) "s" else ""} · ${formatDuration((leg.arrive - leg.depart).toInt())}", "${leg.stops} stop${if (leg.stops > 1u) "s" else ""} · ${formatDuration((leg.arrive - leg.depart).toInt())}"))
                        }
                        Chevron(open)
                    }
                    // Ce qui change le voyage reste visible, étape repliée.
                    if (line?.replacement == true) Hint(tr("Bus de remplacement", "Replacement bus"))
                    if (line?.reservation == true) {
                        // Un car à la demande se réserve auprès de son réseau.
                        val site = bookingSite(line)
                        PlainCard {
                            Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                                NoticeRow(TripNotice(tr("Réservation obligatoire", "Booking required")))
                                site?.let { (name, url) -> Booking(name, url) }
                            }
                        }
                    }
                    if (!open) {
                        legLive(leg, s, direction)?.match?.let { MatchStatus(it) }
                        if (line != null && s.lineAlerts[line.idx] == Severity.DISTURBED) {
                            Text(tr("Trafic perturbé", "Service disrupted"), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = WarnText)
                        }
                    } else {
                        LegLiveRow(leg, s, direction)
                        line?.let { LineAlerts(it, s) }
                        RideDetails(leg, line, s, vm)
                    }
                    // Changement sur place : pas d'étape à pied pour porter l'attente.
                    wait?.let { Hint(tr("Puis attente ${formatDuration(it)}", "Then wait ${formatDuration(it)}")) }
                }
                LegType.WALK -> {
                    Text(from?.label ?: if (index == 0) endpointName(s.from) else "", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Ink)
                    leg.exit?.let { Text(StationExit.label(it), fontSize = 15.sp, fontWeight = FontWeight.Medium, color = Ink) }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(CarboIcons.Walk, null, tint = Muted, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Hint(tr("${formatDuration((leg.arrive - leg.depart).toInt())} à pied", "${formatDuration((leg.arrive - leg.depart).toInt())} walk"))
                    }
                    wait?.let { Hint(tr("Puis attente ${formatDuration(it)}", "Then wait ${formatDuration(it)}")) }
                    if (leg.distanceM >= 60u && !s.online && walkKey(leg)?.let { s.streetPaths[it] } == null) {
                        Hint(tr("Sans réseau, le chemin est dessiné en ligne droite.", "Without a connection, the route is drawn as a straight line."))
                    }
                }
                LegType.TRANSFER -> {
                    Text(from?.label ?: "", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Ink)
                    Hint(tr("Correspondance ${formatDuration((leg.arrive - leg.depart).toInt())}", "Change ${formatDuration((leg.arrive - leg.depart).toInt())}"))
                    wait?.let { Hint(tr("Attente ${formatDuration(it)}", "Wait ${formatDuration(it)}")) }
                }
                LegType.BIKE -> BikeStep(leg, index, s, to?.name)
            }
        }
    }
}

/** Étape dépliée : une information par ligne, et « Éviter » à la fin. */
@Composable
private fun RideDetails(leg: LegInfo, line: LineInfo?, s: PlannerState, vm: PlannerViewModel) {
    var stopsOpen by rememberSaveable { mutableStateOf(false) }
    var ridesOpen by rememberSaveable { mutableStateOf(false) }
    val rides by androidx.compose.runtime.produceState<List<NextRideInfo>?>(null, leg.depart, leg.line, leg.fromStation, leg.toStation) {
        value = vm.nextRides(leg)
    }
    Column {
        rides?.takeIf { it.isNotEmpty() }?.let { list ->
            InfoRow(tr("Prochains", "Next"), list.filter { it.depart >= leg.depart }.ifEmpty { list }.take(3).joinToString(" · ") { formatTime(it.depart) }, ridesOpen) { ridesOpen = !ridesOpen }
            if (ridesOpen) NextRides(list, leg, s, vm)
        }
        Crowd.label(maxOf(leg.crowdBoard, leg.crowdPeak).toInt())?.let { level ->
            val at = leg.crowdPeakStation?.takeIf { leg.crowdPeak > leg.crowdBoard }?.let { vm.station(it)?.name }
            InfoRow(tr("Affluence estimée", "Estimated crowding"), level + (at?.let { tr(" à $it", " at $it") } ?: ""))
        }
        Crowd.placement(leg)?.let { InfoRow(tr("Où monter", "Where to board"), it) }
        if (leg.stations.size >= 2 && leg.times.size == leg.stations.size) {
            InfoRow(tr("Arrêts", "Stops"), if (stopsOpen) tr("Masquer", "Hide") else tr("Voir les ${leg.stations.size}", "Show all ${leg.stations.size}"), stopsOpen) { stopsOpen = !stopsOpen }
            if (stopsOpen) StopsList(leg, s, vm, line?.let { lineColor(it) } ?: Forest)
        }
        line?.let(::terRoute)?.let { InfoRow(tr("Ligne", "Line"), it) }
        line?.let(::networkLabel)?.let { InfoRow(tr("Réseau", "Network"), line.network) }
        if (leg.distanceM > 0u) InfoRow(tr("Distance et CO₂", "Distance and CO₂"), "${formatDistance(leg.distanceM.toDouble())} · ${formatCo2(leg.co2G.toInt())}")
        HorizontalDivider(color = Hairline)
        line?.let { l ->
            TextButton(onClick = { vm.avoidLineAndReplan(l.idx) }, contentPadding = PaddingValues(0.dp)) {
                Text(if (isTer(l) || l.mode == MODE_TGV) tr("Éviter cette ligne", "Avoid this line") else tr("Éviter ${badgeText(l)}", "Avoid ${badgeText(l)}"), color = Forest, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

/** « Affluence estimée … normale » ; avec [onClick], la ligne se déplie. */
@Composable
private fun InfoRow(label: String, value: String, open: Boolean = false, onClick: (() -> Unit)? = null) {
    HorizontalDivider(color = Hairline)
    Row(
        Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).heightIn(min = 44.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(label, fontSize = 14.sp, color = Muted)
        Text(value, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Ink, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
        if (onClick != null) Chevron(open)
    }
}

@Composable
private fun Chevron(open: Boolean) {
    Icon(if (open) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, null, tint = Muted)
}

/**
 * Prochains passages de la ligne d'une étape, de la gare de montée à celle de
 * descente, avec l'heure d'arrivée (horaires du paquet, hors ligne) ; le départ
 * du trajet est en gras. Comme dans Citymapper (retour du 18/12).
 */
@Composable
private fun NextRides(list: List<NextRideInfo>, leg: LegInfo, s: PlannerState, vm: PlannerViewModel) {
    val now = vm.tripNow(s)
    Column(Modifier.padding(top = 2.dp, bottom = 6.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        list.forEach { r ->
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
        Hint(tr("Horaires prévus ; le temps réel du prochain départ est affiché plus haut.", "Scheduled times; the live time of the next departure is shown above."))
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
    val now = vm.tripNow(s)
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
        Text(tr("Station ${v.service.label} ${v.from.name}", "${v.service.label} station ${v.from.name}"), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Ink)
        Hint(
            v.fromStatus?.let { st ->
                tr("${st.mechanical} mécanique${if (st.mechanical > 1) "s" else ""} · ${st.ebike} électrique${if (st.ebike > 1) "s" else ""} disponibles", "${st.mechanical} mechanical · ${st.ebike} electric available")
            } ?: tr("Disponibilités inconnues (pas de réseau)", "Availability unknown (no connection)"),
        )
        Hint(v.service.label + (if (v.electric) tr(" électrique : ", " electric: ") else tr(" : ", ": ")) + details + tr(" (1 min pour prendre et 1 min pour rendre le vélo)", " (1 min to pick up and 1 min to return the bike)"))
        Text(tr("Rendre à ${v.to.name}", "Return at ${v.to.name}"), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Ink)
        Hint(v.toStatus?.let { tr("${it.docks} place${if (it.docks > 1) "s" else ""} libre${if (it.docks > 1) "s" else ""}", "${it.docks} free dock${if (it.docks > 1) "s" else ""}") } ?: tr("Places libres inconnues", "Free docks unknown"))
        Hint(tr("Disponibilités en direct, relues chaque minute. Source : ${v.service.operator} (${v.service.licence}).", "Live availability, refreshed every minute. Source: ${v.service.operator} (${v.service.licence})."))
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

/**
 * Billet à réserver : CarboGO n'a que l'horaire, la compagnie a le prix et les places.
 * Le trajet n'est pas copié : SNCF Connect ne documente que des phrases pour un aller, et le retour
 * se perdait (retour du 27/12). Chacun y choisit son aller et son retour.
 */
@Composable
private fun Booking(site: String, url: String) {
    val context = LocalContext.current
    Hint(tr("Pour réserver, connecte-toi à $site.", "To book, sign in at $site."))
    StepButton(tr("Ouvrir $site", "Open $site")) {
        runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))) }
    }
}
