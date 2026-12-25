package io.github.chatcarbo.carbogo.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.chatcarbo.carbogo.Co2Equivalent
import io.github.chatcarbo.carbogo.NetworkTrust
import io.github.chatcarbo.carbogo.Notifier
import io.github.chatcarbo.carbogo.MODE_TGV
import io.github.chatcarbo.carbogo.PlannerState
import io.github.chatcarbo.carbogo.PlannerViewModel
import io.github.chatcarbo.carbogo.core.LegInfo
import io.github.chatcarbo.carbogo.core.LegType
import io.github.chatcarbo.carbogo.core.PlanInfo
import io.github.chatcarbo.carbogo.formatCo2
import io.github.chatcarbo.carbogo.walkKey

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
                Text(if (s.guideExpanded) "Réduire pour voir la carte" else "Voir tout le trajet", color = Forest, fontWeight = FontWeight.SemiBold)
            }
        }
        if (s.following) s.guide?.let { g -> item { GuideCard(g) } }
        if (s.following && s.offRoute) item { OffRouteCard(vm) }
        s.followNote?.let { note -> item { Hint(note, Modifier.padding(bottom = 10.dp)) } }
        if (plan.carCo2G > 0u) item { Co2Summary(plan, s) }
        // Sans zones tarifaires dans le paquet, on ne sait pas : ni « couvert » ni « hors forfait » (C32).
        if (s.navigoKnown && io.github.chatcarbo.carbogo.Navigo.usesTransit(plan)) item {
            Box(Modifier.padding(top = 8.dp)) {
                val out = io.github.chatcarbo.carbogo.Navigo.exitStation(plan, vm::station)
                if (out != null) NavigoBadge(out.label) else NavigoCoveredBadge()
            }
        }
        item { Spacer(Modifier.height(12.dp)) }
        if (plan.legs.any { it.kind == LegType.RIDE }) item { LiveOutage(s) }
        if (plan.legs.any { it.kind == LegType.RIDE }) item { NetworkTrustNote(NetworkTrust.of(plan, s.lines, s.verified)) }
        itemsIndexed(plan.legs) { i, leg -> LegStep(leg, i, s, vm) }
        item { ArrivalStep(plan, vm) }
        item {
            Hint(
                "Estimation du CO₂ : facteurs ADEME (Base Empreinte) par voyageur et par km ; voiture thermique sur 1,3 × la distance à vol d'oiseau.",
                Modifier.padding(bottom = 8.dp),
            )
        }
    }
    val shareCtx = LocalContext.current
    var reporting by remember { mutableStateOf(false) }
    if (reporting) ReportDialog(plan, s, { vm.station(it)?.label }) { reporting = false }
    FlowRow {
        TextButton(
            onClick = {
                vm.shareText()?.let { text ->
                    val send = android.content.Intent(android.content.Intent.ACTION_SEND)
                        .setType("text/plain")
                        .putExtra(android.content.Intent.EXTRA_TEXT, text)
                    shareCtx.startActivity(android.content.Intent.createChooser(send, "Partager le trajet"))
                }
            },
        ) {
            Icon(CarboIcons.Share, null, tint = Forest, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Partager le trajet", color = Forest)
        }
        if (plan.legs.any { it.kind == LegType.RIDE }) TextButton(onClick = { reporting = true }) { Text("Signaler une erreur", color = Forest) }
    }
    if (s.following) {
        OutlinedButton(onClick = vm::stopFollowing, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp).height(50.dp)) {
            Text("En route · arrêter le suivi", color = Navy)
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
        // Déjà à moins de 150 m de l'arrivée : on demande d'abord (choix de ChatCarbo du 20/12).
        var already by remember { mutableStateOf<Int?>(null) }
        GoButton(s.hasLocationPermission, vm::locationAllowed, askLocation) {
            val d = vm.distanceToArrival()
            if (d != null && d < io.github.chatcarbo.carbogo.PlannerViewModel.ARRIVAL_M) already = d else go()
        }
        already?.let { d ->
            AlertDialog(
                onDismissRequest = { already = null },
                title = { Text("Tu es déjà à ${(d / 10) * 10} m de ${vm.arrivalName()}") },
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
                    line?.let(::networkLabel)?.let { Hint(it) }
                    line?.let(::terRoute)?.let { Hint("Ligne $it") }
                    Hint(
                        listOfNotNull(
                            direction?.let { "Direction $it" },
                            "${leg.stops} arrêt${if (leg.stops > 1u) "s" else ""}",
                            formatDuration((leg.arrive - leg.depart).toInt()),
                            leg.distanceM.takeIf { it > 0u }?.let { formatDistance(it.toDouble()) },
                            leg.distanceM.takeIf { it > 0u }?.let { "${formatCo2(leg.co2G.toInt())} CO₂" },
                        ).joinToString(" · "),
                    )
                    if (line?.replacement == true) Hint("Bus de remplacement")
                    if (line?.reservation == true) {
                        Text("Réservation obligatoire", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF8A4B00))
                        // Trains seulement : un car à la demande se réserve auprès de son réseau.
                        if (line.mode == 7u || line.mode == MODE_TGV) SncfBooking(sncfSearch(from?.name, to?.name, s.dayOffset, leg.depart.toInt()))
                    }
                    LegLiveRow(leg, s, vm.station(leg.direction)?.name)
                    if (canOpen) {
                        Text(
                            if (stopsOpen) "Masquer les arrêts ▴" else "Voir les ${leg.stations.size} arrêts et leurs heures ▾",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Forest,
                            modifier = Modifier.clickable { stopsOpen = !stopsOpen }.padding(vertical = 2.dp),
                        )
                        if (stopsOpen) StopsList(leg, s, vm, line?.let { lineColor(it) } ?: Forest)
                    }
                    if (line != null && leg.fromStation != null && leg.toStation != null) {
                        Text(
                            if (ridesOpen) "Masquer les prochains passages ▴" else "Prochains passages et heures d'arrivée ▾",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Forest,
                            modifier = Modifier.clickable { ridesOpen = !ridesOpen }.padding(vertical = 2.dp),
                        )
                        if (ridesOpen) NextRides(leg, s, vm)
                    }
                    CrowdRow(leg, vm)
                    line?.let { LineAlerts(it, s) }
                    if (s.navigoKnown && to != null && !to.navigo) NavigoBadge()
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        line?.let { l -> StepButton(if (isTer(l) || l.mode == MODE_TGV) "Éviter cette ligne" else "Éviter ${badgeText(l)}") { vm.avoidLineAndReplan(l.idx) } }
                    }
                }
                LegType.WALK -> {
                    Text(from?.label ?: if (index == 0) endpointName(s.from) else "", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Ink)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(CarboIcons.Walk, null, tint = Muted, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Hint("Marcher ${formatDuration((leg.arrive - leg.depart).toInt())}" + (to?.let { " jusqu'à ${it.name}" } ?: ""))
                    }
                    if (leg.distanceM >= 60u) {
                        val street = walkKey(leg)?.let { s.streetPaths[it] } != null
                        Hint(if (street) "Chemin dans les rues sur la carte" else "Chemin dans les rues : en attente de réseau (ligne droite)")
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
            list == null -> Hint("Recherche des prochains passages…")
            list.isEmpty() -> Hint("Aucun autre passage dans les 2 heures.")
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
        }
        if (!list.isNullOrEmpty()) Hint("Horaires prévus ; le temps réel du prochain départ est affiché plus haut.")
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
                    append("Affluence estimée")
                    board?.let { append(" : $it au départ") }
                    if (peakAt != null && peak != null) append(if (board != null) ", $peak à $peakAt" else " : $peak à $peakAt")
                },
            )
        }
    }
    io.github.chatcarbo.carbogo.Crowd.placement(leg)?.let { where ->
        Tip("Pour la correspondance, monte plutôt $where")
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
    Tip("Le train peut être complet." + if (search != null) " Le bouton copie le trajet : collez-le dans la recherche." else "")
    StepButton("Réserver sur SNCF Connect") {
        if (search != null) {
            context.getSystemService(android.content.ClipboardManager::class.java)
                ?.setPrimaryClip(android.content.ClipData.newPlainText("Trajet", search))
            android.widget.Toast.makeText(context, "Trajet copié : collez-le dans la recherche", android.widget.Toast.LENGTH_LONG).show()
        }
        runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(SNCF_CONNECT))) }
    }
}
