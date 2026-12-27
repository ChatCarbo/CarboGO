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
import io.github.chatcarbo.carbogo.Navigo
import io.github.chatcarbo.carbogo.NetworkTrust
import io.github.chatcarbo.carbogo.Notifier
import io.github.chatcarbo.carbogo.MODE_TGV
import io.github.chatcarbo.carbogo.PlannerState
import io.github.chatcarbo.carbogo.PlannerViewModel
import io.github.chatcarbo.carbogo.core.LegInfo
import io.github.chatcarbo.carbogo.Severity
import io.github.chatcarbo.carbogo.core.LegType
import io.github.chatcarbo.carbogo.core.LineInfo
import io.github.chatcarbo.carbogo.core.NextRideInfo
import io.github.chatcarbo.carbogo.core.PlanInfo
import io.github.chatcarbo.carbogo.formatCo2
import io.github.chatcarbo.carbogo.formatPets
import io.github.chatcarbo.carbogo.walkKey

/** Haut du détail : durée et heures, ou heure d'arrivée pendant « Y aller ». Le reste est dans le menu. */
@Composable
fun DetailHeader(s: PlannerState, vm: PlannerViewModel) {
    val plan = s.selectedPlan ?: return
    Row(Modifier.padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        if (s.following) {
            Column(Modifier.weight(1f)) {
                Text("Arrivée ${formatTime(plan.arrive)}", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Navy)
                val left = plan.arrive.toInt() - vm.nowMinutes()
                if (s.dayOffset == 0 && left > 0) Text("dans ${formatDuration(left)}", fontSize = 15.sp, color = Muted)
            }
            TextButton(onClick = vm::toggleGuideExpanded) {
                Text(if (s.guideExpanded) "Réduire" else "Tout le trajet", color = Forest, fontWeight = FontWeight.SemiBold)
            }
        } else {
            FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(formatDuration((plan.arrive - plan.depart).toInt()), fontSize = 28.sp, fontWeight = FontWeight.Bold, color = Navy, modifier = Modifier.alignByBaseline())
                Text(
                    "${formatTime(plan.depart)} → ${formatTime(plan.arrive)} · ${transfersLabel(plan.transfers).lowercase()}",
                    fontSize = 15.sp, color = Muted, modifier = Modifier.alignByBaseline(),
                )
            }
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
        IconButton(onClick = { open = true }) { Icon(Icons.Filled.MoreVert, "Partager, favori, signaler", tint = Navy) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text("Partager le trajet") }, onClick = {
                open = false
                vm.shareText()?.let { text ->
                    val send = android.content.Intent(android.content.Intent.ACTION_SEND)
                        .setType("text/plain")
                        .putExtra(android.content.Intent.EXTRA_TEXT, text)
                    context.startActivity(android.content.Intent.createChooser(send, "Partager le trajet"))
                }
            })
            vm.currentTrip()?.let { trip ->
                DropdownMenuItem(
                    text = { Text(if (trip in s.trips) "Retirer des favoris" else "Ajouter aux favoris") },
                    onClick = { open = false; vm.toggleCurrentTrip() },
                )
            }
            if (plan.legs.any { it.kind == LegType.RIDE }) {
                DropdownMenuItem(text = { Text("Signaler une erreur") }, onClick = { open = false; reporting = true })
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
        // « Y aller », panneau réduit : la suite seulement.
        if (s.following && !s.guideExpanded) {
            s.guide?.let { g -> item { UpNext(g, plan, s, vm) } }
            return@LazyColumn
        }
        val notices = tripNotices(plan, s, vm::station, s.detours[s.selected]).filterNot { it.inStep }
        if (notices.isNotEmpty()) item { NoticeBox(notices) }
        if (rides) item { LiveOutage(s) }
        itemsIndexed(plan.legs) { i, leg -> LegStep(leg, i, s, vm) }
        item { ArrivalStep(plan, vm) }
        if (plan.carCo2G > 0u) item { Co2Line(plan, s) }
        // Sans zones tarifaires dans le paquet, on ne sait pas : ni « couvert » ni « hors forfait » (C32).
        if (s.navigoKnown && Navigo.usesTransit(plan) && Navigo.exitStation(plan, vm::station) == null) {
            item { Hint("Couvert par le forfait Navigo", Modifier.padding(bottom = 6.dp)) }
        }
        if (rides) item { NetworkTrustNote(NetworkTrust.of(plan, s)) }
    }
    if (s.following) {
        OutlinedButton(onClick = vm::stopFollowing, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp).height(50.dp)) {
            Text("Arrêter", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Navy)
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
                title = { Text("Tu es déjà à ${if (d < 10) "moins de 10" else "${(d / 10) * 10}"} m de ${vm.arrivalName()}") },
                text = { Text("Le guidage dira « Arrivée » dès la première position GPS.") },
                confirmButton = { TextButton(onClick = { already = null; go() }) { Text("Y aller quand même") } },
                dismissButton = { TextButton(onClick = { already = null }) { Text("Fermer") } },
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
            "Activez la localisation pour suivre le trajet. Si Android ne la propose pas, autorisez-la dans les réglages du téléphone.",
            color = MaterialTheme.colorScheme.error,
            fontSize = 13.sp,
        )
        TextButton(onClick = askLocation) { Text("Activer la localisation", color = Forest, fontWeight = FontWeight.SemiBold) }
    }
    Button(
        onClick = {
            refused = !checkLocation()
            if (!refused) onGo()
        },
        colors = ButtonDefaults.buttonColors(containerColor = Forest),
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp).height(50.dp),
    ) { Text("Y aller", fontSize = 16.sp) }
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
        Text("Active la localisation ou choisis un point de départ pour voir les trajets à pied et à vélo", fontSize = 14.sp, color = Ink)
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
        ) { Text("Activer la localisation") }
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
        Text("Tu t'es écarté du trajet", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Navy)
        Text("Recalculer un trajet depuis ta position ?", fontSize = 14.sp, color = Muted)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = { vm.confirmReroute() }, colors = ButtonDefaults.buttonColors(containerColor = Forest)) { Text("Recalculer") }
            OutlinedButton(onClick = { vm.dismissOffRoute() }) { Text("Ignorer", color = Navy) }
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
                    saved <= 0 -> "Pas d'économie de CO₂ par rapport à la voiture"
                    s.cowUnit -> "${formatPets(saved, s.fartLitre)} de moins qu'en voiture"
                    else -> "${formatCo2(saved)} de CO₂ de moins qu'en voiture"
                },
                fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = if (saved > 0) Co2Green else Muted, modifier = Modifier.weight(1f),
            )
            Chevron(open)
        }
        if (open) {
            Co2Summary(plan, s)
            Hint(
                "Estimation : facteurs ADEME (Base Empreinte) par voyageur et par km ; voiture moyenne sur 1,3 × la distance à vol d'oiseau.",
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
                Amount(g, s, suffix = " évités", fontSize = 17.sp, weight = FontWeight.Bold)
                Text("soit environ ${formatCo2(g)} de CO₂ · ${Co2Equivalent.forTrip(g)}", fontSize = 13.sp, color = Co2Green)
            } else {
                Text("Environ ${formatCo2(g)} de CO₂ économisé", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = Co2Green)
                Text("soit ${Co2Equivalent.forTrip(g)}", fontSize = 13.sp, color = Co2Green)
            }
        } else {
            Text("Pas d'économie de CO₂ par rapport à la voiture sur ce trajet", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Ink)
        }
        Co2Bar("Ce trajet", trip, maxOf(trip, car), Forest, s)
        Co2Bar("En voiture", car, maxOf(trip, car), Muted, s)
    }
}

@Composable
private fun ArrivalCard(grams: Int, s: PlannerState, vm: PlannerViewModel) {
    Column(
        Modifier.fillMaxWidth().padding(bottom = 10.dp).background(Co2Soft, RoundedCornerShape(16.dp)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text("Vous êtes arrivé", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Co2Green)
        if (grams > 0) {
            Amount(grams, s, prefix = "Environ ", suffix = " évités, ajoutés au compteur", fontSize = 14.sp, weight = FontWeight.Normal)
            if (s.cowUnit) Hint("soit ${formatCo2(grams)} de CO₂")
        } else {
            Text("Trajet terminé.", fontSize = 14.sp, color = Co2Green)
        }
        if (s.cowUnit) s.justUnlocked.forEach { a -> AchievementBanner(a, vm) }
        Row {
            if (s.cowUnit) {
                TextButton(onClick = vm::openPets) { Text("Compteur du jour", color = Co2Green) }
            } else {
                TextButton(onClick = vm::openCo2) { Text("Mon CO₂", color = Co2Green) }
            }
            TextButton(onClick = vm::dismissArrival) { Text("OK", color = Co2Green) }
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
        var open by rememberSaveable(leg.depart.toInt(), leg.line?.toInt()) { mutableStateOf(false) }
        Column(Modifier.weight(1f).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            when (leg.kind) {
                LegType.RIDE -> {
                    Text(from?.label ?: "", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Ink)
                    val direction = vm.station(leg.direction)?.name
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClickLabel = if (open) "Replier l'étape" else "Déplier l'étape") { open = !open },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        line?.let { LineBadge(it, large = true) }
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            direction?.let { Text("vers $it", fontSize = 15.sp, fontWeight = FontWeight.Medium, color = Ink) }
                            Hint("${leg.stops} arrêt${if (leg.stops > 1u) "s" else ""} · ${formatDuration((leg.arrive - leg.depart).toInt())}")
                        }
                        Chevron(open)
                    }
                    // Ce qui change le voyage reste visible, étape repliée.
                    if (line?.replacement == true) Hint("Bus de remplacement")
                    if (line?.reservation == true) {
                        // Trains seulement : un car à la demande se réserve auprès de son réseau.
                        val train = line.mode == 7u || line.mode == MODE_TGV
                        PlainCard {
                            Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                                NoticeRow(TripNotice("Réservation obligatoire"))
                                if (train) SncfBooking(sncfSearch(from?.name, to?.name, s.dayOffset, leg.depart.toInt()))
                            }
                        }
                    }
                    if (!open) {
                        legLive(leg, s, direction)?.match?.let { MatchStatus(it) }
                        if (line != null && s.lineAlerts[line.idx] == Severity.DISTURBED) {
                            Text("Trafic perturbé", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = WarnText)
                        }
                    } else {
                        LegLiveRow(leg, s, direction)
                        line?.let { LineAlerts(it, s) }
                        RideDetails(leg, line, s, vm)
                    }
                }
                LegType.WALK -> {
                    Text(from?.label ?: if (index == 0) endpointName(s.from) else "", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Ink)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(CarboIcons.Walk, null, tint = Muted, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Hint("${formatDuration((leg.arrive - leg.depart).toInt())} à pied")
                    }
                    if (leg.distanceM >= 60u && !s.online && walkKey(leg)?.let { s.streetPaths[it] } == null) {
                        Hint("Sans réseau, le chemin est dessiné en ligne droite.")
                    }
                }
                LegType.TRANSFER -> {
                    Text(from?.label ?: "", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Ink)
                    Hint("Correspondance ${formatDuration((leg.arrive - leg.depart).toInt())}")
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
            InfoRow("Prochains", list.filter { it.depart >= leg.depart }.ifEmpty { list }.take(3).joinToString(" · ") { formatTime(it.depart) }, ridesOpen) { ridesOpen = !ridesOpen }
            if (ridesOpen) NextRides(list, leg, s, vm)
        }
        Crowd.label(maxOf(leg.crowdBoard, leg.crowdPeak).toInt())?.let { level ->
            val at = leg.crowdPeakStation?.takeIf { leg.crowdPeak > leg.crowdBoard }?.let { vm.station(it)?.name }
            InfoRow("Affluence estimée", level + (at?.let { " à $it" } ?: ""))
        }
        Crowd.placement(leg)?.let { InfoRow("Où monter", it) }
        if (leg.stations.size >= 2 && leg.times.size == leg.stations.size) {
            InfoRow("Arrêts", if (stopsOpen) "Masquer" else "Voir les ${leg.stations.size}", stopsOpen) { stopsOpen = !stopsOpen }
            if (stopsOpen) StopsList(leg, s, vm, line?.let { lineColor(it) } ?: Forest)
        }
        line?.let(::terRoute)?.let { InfoRow("Ligne", it) }
        line?.let(::networkLabel)?.let { InfoRow("Réseau", it.removePrefix("Réseau ")) }
        if (leg.distanceM > 0u) InfoRow("Distance et CO₂", "${formatDistance(leg.distanceM.toDouble())} · ${formatCo2(leg.co2G.toInt())}")
        HorizontalDivider(color = Hairline)
        line?.let { l ->
            TextButton(onClick = { vm.avoidLineAndReplan(l.idx) }, contentPadding = PaddingValues(0.dp)) {
                Text(if (isTer(l) || l.mode == MODE_TGV) "Éviter cette ligne" else "Éviter ${badgeText(l)}", color = Forest, fontWeight = FontWeight.SemiBold)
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
    val now = if (s.dayOffset == 0) vm.nowMinutes() else -1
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
                        vm.station(r.direction)?.name?.let { "direction $it" },
                        if (mine) "ce trajet" else if (now >= 0) (r.depart.toInt() - now).takeIf { it >= 0 }?.let { "dans $it min" } else null,
                    ).joinToString(" · "),
                    fontSize = 12.sp,
                    color = if (mine) Forest else Muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Hint("Horaires prévus ; le temps réel du prochain départ est affiché plus haut.")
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
        if (delay >= 2) Hint("Heures recalées sur le temps réel : + $delay min", Modifier.padding(bottom = 4.dp))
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
            Hint("À vélo jusqu'à $toName : $details")
            Tip("Compter 2 min pour garer et attacher le vélo.")
        } else {
            Hint("À vélo : $details")
        }
    } else {
        Text("Station ${v.service.label} ${v.from.name}", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Ink)
        Hint(
            v.fromStatus?.let { st ->
                "${st.mechanical} mécanique${if (st.mechanical > 1) "s" else ""} · ${st.ebike} électrique${if (st.ebike > 1) "s" else ""} disponibles"
            } ?: "Disponibilités inconnues (pas de réseau)",
        )
        Hint(v.service.label + (if (v.electric) " électrique : " else " : ") + details + " (1 min pour prendre et 1 min pour rendre le vélo)")
        Text("Rendre à ${v.to.name}", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Ink)
        Hint(v.toStatus?.let { "${it.docks} place${if (it.docks > 1) "s" else ""} libre${if (it.docks > 1) "s" else ""}" } ?: "Places libres inconnues")
        Hint("Disponibilités en direct, relues chaque minute. Source : ${v.service.operator} (${v.service.licence}).")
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

private const val SNCF_CONNECT = "https://www.sncf-connect.com/"

/**
 * Billet d'un train à réservation : CarboGO n'a que l'horaire, SNCF Connect a le prix et les places.
 * SNCF Connect ne documente aucun lien qui préremplit la recherche, mais sa barre de recherche
 * comprend une phrase : on la copie, le voyageur la colle.
 */
@Composable
private fun SncfBooking(search: String?) {
    val context = LocalContext.current
    Hint("Le train peut être complet." + if (search != null) " Le bouton copie le trajet : collez-le dans la recherche." else "")
    StepButton("Réserver sur SNCF Connect") {
        if (search != null) {
            context.getSystemService(android.content.ClipboardManager::class.java)
                ?.setPrimaryClip(android.content.ClipData.newPlainText("Trajet", search))
            android.widget.Toast.makeText(context, "Trajet copié : collez-le dans la recherche", android.widget.Toast.LENGTH_LONG).show()
        }
        runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(SNCF_CONNECT))) }
    }
}
