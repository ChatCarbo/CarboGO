@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package io.github.chatcarbo.carbogo.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.border
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.chatcarbo.carbogo.Endpoint
import io.github.chatcarbo.carbogo.FavPlace
import io.github.chatcarbo.carbogo.FavTrip
import io.github.chatcarbo.carbogo.Field
import io.github.chatcarbo.carbogo.FieldStatus
import io.github.chatcarbo.carbogo.LOCAL_ZONE
import io.github.chatcarbo.carbogo.LocationIssue
import io.github.chatcarbo.carbogo.NearbyDeparture
import io.github.chatcarbo.carbogo.canSearch
import io.github.chatcarbo.carbogo.endedNote
import io.github.chatcarbo.carbogo.fieldStatus
import io.github.chatcarbo.carbogo.PlannerState
import io.github.chatcarbo.carbogo.PlannerViewModel
import io.github.chatcarbo.carbogo.Screen
import io.github.chatcarbo.carbogo.core.LegType
import io.github.chatcarbo.carbogo.core.LineInfo
import io.github.chatcarbo.carbogo.core.PlanInfo
import io.github.chatcarbo.carbogo.core.StationInfo
import java.time.LocalDate

internal val LOCATION_PERMISSIONS = arrayOf(
    Manifest.permission.ACCESS_FINE_LOCATION,
    Manifest.permission.ACCESS_COARSE_LOCATION,
)

/** Doit rester d'accord avec docs/CONFIDENTIALITE.md. */
private const val LOCATION_NOTICE =
    "CarboGO utilise ta position pour montrer les départs autour de toi, partir de là où tu es et te guider pendant « Y aller », " +
        "même écran éteint ou app en arrière-plan, jusqu'à l'arrivée ou « Arrêter ».\n\n" +
        "Pour tracer un chemin à pied, le point de départ, donc parfois ta position, est envoyé au service d'itinéraire de l'IGN. " +
        "CarboGO n'a ni compte, ni publicité, ni pistage."

/** Hauteur du panneau du bas, en part de l'écran, selon l'écran affiché. */
private fun sheetFraction(screen: Screen): Float? = when (screen) {
    Screen.HOME -> null
    Screen.SEARCH -> 1f
    Screen.RESULTS -> 0.66f
    Screen.DETAIL -> 0.64f
    Screen.PICK -> 0.5f
    Screen.SETTINGS -> 0.86f
    Screen.CO2, Screen.PETS, Screen.ACHIEVEMENTS, Screen.PREFS, Screen.TRAFFIC, Screen.BOARD, Screen.VISITED -> 1f
}

@Composable
fun CarboApp(vm: PlannerViewModel = viewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        vm.onLocationPermission(res.values.any { it })
    }
    var explainLocation by remember { mutableStateOf(false) }
    val askLocation = {
        if (LOCATION_PERMISSIONS.any { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }) {
            vm.onLocationPermission(true)
        } else {
            explainLocation = true
        }
    }
    // Usage de la position expliqué avant la demande d'Android (règle « User Data » de Google Play).
    if (explainLocation) {
        AlertDialog(
            onDismissRequest = { explainLocation = false },
            title = { Text("Ta position") },
            text = { Text(LOCATION_NOTICE) },
            confirmButton = {
                TextButton(onClick = {
                    explainLocation = false
                    launcher.launch(LOCATION_PERMISSIONS)
                }) { Text("Continuer") }
            },
            dismissButton = { TextButton(onClick = { explainLocation = false }) { Text("Pas maintenant") } },
        )
    }
    // Carte hors ligne : ce que GitHub en voit est dit avant le premier téléchargement.
    if (s.offlineAsk && !s.loading && !s.noData && s.screen == Screen.HOME && !explainLocation) {
        MapChoiceDialog(s.mapRegions, onDismiss = vm::postponeOfflineMap, onChoose = vm::chooseMaps)
    }
    LaunchedEffect(Unit) {
        // Aucune demande au lancement : on utilise la position seulement si elle a déjà été accordée.
        if (LOCATION_PERMISSIONS.any { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }) {
            vm.onLocationPermission(true)
        }
    }
    BackHandler(enabled = s.screen != Screen.HOME) { vm.back() }

    when {
        s.loading && !(s.opensFast && (s.screen == Screen.HOME || s.screen == Screen.SEARCH)) -> Splash {
            CircularProgressIndicator(color = Forest)
            // Une ouverture ordinaire est finie avant : le message ne concerne que la préparation.
            var slow by remember { mutableStateOf(false) }
            LaunchedEffect(Unit) {
                kotlinx.coroutines.delay(2_000)
                slow = true
            }
            if (slow) {
                Text(
                    "Préparation des horaires…\nCela peut prendre quelques secondes au premier démarrage.",
                    fontSize = 15.sp, color = Ink, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 32.dp, vertical = 16.dp),
                )
            }
        }
        s.noData -> Splash {
            // Version sans horaires embarqués (F-Droid) : rien n'est téléchargé sans accord.
            Text(
                "Pour calculer les trajets sur le téléphone, CarboGO a besoin des horaires des trains " +
                    "(environ 1 Mo). Ceux de ta région (11 Mo en Île-de-France, 2 à 4 Mo ailleurs) s'ajouteront " +
                    "dès qu'un trajet ou ta position y mène. Tout est ensuite mis à jour chaque semaine.",
                fontSize = 15.sp, color = Ink, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 32.dp),
            )
            Spacer(Modifier.height(16.dp))
            if (s.dataBusy) {
                CircularProgressIndicator(color = Forest)
            } else {
                Button(onClick = vm::downloadFirstData) { Text("Télécharger les horaires") }
            }
            s.dataNote?.let {
                Text(it, fontSize = 14.sp, color = AlertRed, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 32.dp, vertical = 12.dp))
            }
        }
        else -> androidx.compose.runtime.CompositionLocalProvider(LocalLineAlerts provides s.lineAlerts) { BoxWithConstraints(Modifier.fillMaxSize()) {
            // Pendant le suivi, le panneau du détail se réduit pour laisser voir la carte centrée.
            val fraction = when {
                s.screen == Screen.DETAIL && s.following && !s.guideExpanded -> 0.36f
                // Résultats agrandis : la carte s'efface derrière la liste (INS-09).
                s.screen == Screen.RESULTS && s.resultsExpanded -> 0.94f
                else -> sheetFraction(s.screen)
            }
            val navShown = s.screen == Screen.DETAIL && s.following && (s.nav != null || s.guide != null)
            val density = LocalDensity.current
            val sheetPx = with(density) { (maxHeight * (fraction ?: 0.4f)).roundToPx() }
            val mapPlan = when (s.screen) {
                Screen.RESULTS, Screen.DETAIL -> s.mapPlan
                else -> null
            }
            val picking = s.screen == Screen.PICK
            // Créer la carte occupe l'app un moment : l'accueil s'affiche d'abord, la carte juste après.
            var showMap by remember { mutableStateOf(false) }
            LaunchedEffect(Unit) {
                repeat(2) { withFrameNanos { } }
                showMap = true
            }
            if (showMap) {
                MapPane(
                    mapPlan,
                    s.lines,
                    if (s.following) s.navPoint ?: s.location else s.location,
                    sheetPx,
                    Modifier.fillMaxSize(),
                    markers = if (picking) s.pickNearby else emptyList(),
                    selected = if (s.pickField == Field.FROM) s.fromStations else s.toStations,
                    shapes = if (picking) s.pickShapes else emptyList(),
                    focus = if (picking) s.pickCenter else null,
                    onMarkerTap = vm::togglePickStation,
                    onLongPress = if (s.screen == Screen.HOME) vm::pickPoint else null,
                    // Pendant « Y aller » : double tapotement = carte en grand ou trajet en grand.
                    onDoubleTap = if (s.screen == Screen.DETAIL && s.following) ({ vm.setGuideExpanded(null) }) else null,
                    recenterKey = s.recenter,
                    follow = s.following,
                    heading = s.heading,
                    vehicle = s.guide?.let { g -> s.guidedPlan?.legs?.getOrNull(g.leg)?.kind } == io.github.chatcarbo.carbogo.core.LegType.RIDE,
                    topPaddingPx = with(density) { (if (navShown) 200.dp else 72.dp).roundToPx() },
                    offline = s.offlineView,
                    online = s.online,
                )
            }

            when (s.screen) {
                Screen.HOME -> {
                    HomeOverlay(s, vm, askLocation, Modifier.align(Alignment.TopCenter))
                    Sheet(null) { HomeSheet(s, vm, askLocation) }
                }
                Screen.SEARCH -> SearchScreen(s, vm, askLocation)
                Screen.RESULTS -> {
                    MapBack(vm, Modifier.align(Alignment.TopStart))
                    Sheet(fraction, onResize = vm::setResultsExpanded) { ResultsSheet(s, vm) }
                }
                Screen.DETAIL -> {
                    // Pendant « Y aller », la consigne prend tout le haut ; « Arrêter » est dans le panneau.
                    val nav = s.nav
                    val guide = s.guide
                    when {
                        !s.following -> MapBack(vm, Modifier.align(Alignment.TopStart))
                        nav != null -> NavBanner(nav, Modifier.align(Alignment.TopCenter))
                        guide != null -> GuideBanner(guide, s, Modifier.align(Alignment.TopCenter))
                    }
                    Sheet(fraction, onResize = if (s.following) vm::setGuideExpanded else null, header = { DetailHeader(s, vm) }) { DetailSheet(s, vm, askLocation) }
                }
                Screen.PICK -> {
                    MapBack(vm, Modifier.align(Alignment.TopStart))
                    Sheet(fraction) { PickSheet(s, vm) }
                }
                Screen.SETTINGS -> {
                    MapBack(vm, Modifier.align(Alignment.TopStart))
                    Sheet(fraction) { SettingsSheet(s, vm) }
                }
                Screen.CO2 -> Co2Screen(s, vm)
                Screen.PETS -> PetsScreen(s, vm)
                Screen.PREFS -> PrefsScreen(s, vm)
                Screen.ACHIEVEMENTS -> AchievementsScreen(s, vm)
                Screen.TRAFFIC -> TrafficScreen(s, vm)
                Screen.BOARD -> BoardScreen(s, vm)
                Screen.VISITED -> VisitedScreen(s, vm)
            }
        } }
    }
}

/**
 * Accueil : alerte quand les horaires du téléphone expirent (dernier jour couvert
 * aujourd'hui ou passé), par exemple après une semaine sans Wi-Fi.
 */
@Composable
private fun DataWarning(s: PlannerState, vm: PlannerViewModel) {
    val last = s.dataLast ?: return
    val today = java.time.LocalDate.now(io.github.chatcarbo.carbogo.LOCAL_ZONE)
    if (last.isAfter(today)) return
    val expired = last.isBefore(today)
    Surface(
        onClick = { vm.checkData(force = true) },
        shape = RoundedCornerShape(14.dp),
        color = Color.White,
        modifier = Modifier.fillMaxWidth().border(1.dp, if (expired) AlertRed else AlertOrange, RoundedCornerShape(14.dp)),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text(
                if (expired) "Horaires expirés depuis le ${frenchDate(last)}" else "Les horaires du téléphone s'arrêtent ce soir",
                fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = if (expired) AlertRed else Ink,
            )
            Text(
                when {
                    s.dataBusy -> "Téléchargement des nouveaux horaires…"
                    s.dataNote != null && s.dataNote.startsWith("Vérification impossible") -> s.dataNote + ". Touche pour réessayer."
                    else -> "Touche pour télécharger les horaires de la semaine (environ 16 Mo)."
                },
                fontSize = 13.sp, color = Muted,
            )
        }
    }
    Spacer(Modifier.height(10.dp))
}

/** « 15 déc. » */
fun frenchDate(d: java.time.LocalDate): String =
    d.format(java.time.format.DateTimeFormatter.ofPattern("d MMM", java.util.Locale.FRENCH))

/** Titre de l'accueil et état du trafic : deux mots quand tout va bien, les lignes touchées sinon. */
@Composable
private fun NearbyTitle(s: PlannerState, vm: PlannerViewModel) {
    val alerts = s.lineAlerts.filterKeys { s.lines[it]?.mode != 4u }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        SectionTitle("Autour de toi")
        if (s.locating) CircularProgressIndicator(Modifier.padding(start = 10.dp).size(16.dp), strokeWidth = 2.dp, color = Forest)
        Spacer(Modifier.weight(1f))
        if (s.realtime && alerts.isEmpty()) {
            // En panne, pas de « Trafic normal » d'après une info ancienne.
            val (text, color) = when {
                s.trafficError != null -> "Info trafic indisponible" to AlertRed
                s.traffic == null -> "Trafic" to Forest
                else -> "Trafic normal" to Forest
            }
            TextButton(onClick = vm::openTraffic, contentPadding = PaddingValues(horizontal = 4.dp)) {
                Text(text, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = color)
            }
        }
    }
    if (s.realtime && alerts.isNotEmpty()) {
        val blocking = alerts.any { it.value == io.github.chatcarbo.carbogo.Severity.BLOCKING }
        val lines = alerts.keys.mapNotNull { s.lines[it] }.sortedWith(compareBy({ it.mode }, { it.shortName })).take(6)
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClick = vm::openTraffic), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (blocking) "Trafic interrompu" else "Trafic perturbé",
                fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = if (blocking) AlertRed else WarnText,
            )
            Spacer(Modifier.width(10.dp))
            AlertedLines(lines, alerts.size, Modifier.weight(1f))
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Voir le trafic", tint = Muted)
        }
    }
}

@Composable
private fun Splash(content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxSize().background(Color.White),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        LogoMark(72.dp)
        Spacer(Modifier.height(16.dp))
        Text("CarboGO", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Navy)
        Spacer(Modifier.height(24.dp))
        content()
    }
}

/**
 * Marche guidée : bandeau vert en haut de la carte, façon navigation. Flèche
 * de la prochaine manœuvre, distance, consigne et rue, puis le reste du chemin.
 */
@Composable
private fun NavBanner(n: io.github.chatcarbo.carbogo.WalkNav, modifier: Modifier) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = Forest,
        shadowElevation = 8.dp,
        modifier = modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 12.dp).padding(top = 12.dp),
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            TurnArrow(n.turn, Modifier.size(44.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(if (n.distanceM == 0 && n.action.startsWith("Recalcul")) "…" else formatMeters(n.distanceM), fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Color.White)
                Text(n.action, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 1)
                n.street?.let { Text(it, fontSize = 15.sp, color = Color.White, maxLines = 1) }
                Text(
                    "Encore ${formatMeters(n.remainingM)} · ${n.minutes} min",
                    fontSize = 13.sp,
                    color = Color.White.copy(alpha = 0.85f),
                )
            }
        }
    }
}

/** Flèche blanche tournée selon la manœuvre (0 = tout droit) ; drapeau à l'arrivée. */
@Composable
private fun TurnArrow(turn: Int?, modifier: Modifier) {
    androidx.compose.foundation.Canvas(modifier) {
        val w = size.width
        val h = size.height
        val stroke = androidx.compose.ui.graphics.drawscope.Stroke(width = w * 0.12f, cap = androidx.compose.ui.graphics.StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round)
        if (turn == null) {
            // Arrivée : point d'arrivée cerclé.
            drawCircle(Color.White, radius = w * 0.32f, style = stroke)
            drawCircle(Color.White, radius = w * 0.12f)
            return@Canvas
        }
        val path = androidx.compose.ui.graphics.Path().apply {
            // Tige depuis le bas, puis coude dans la direction de la manœuvre.
            moveTo(w / 2, h * 0.95f)
            lineTo(w / 2, h * 0.55f)
            val a = Math.toRadians(turn.toDouble())
            val len = h * 0.38f
            lineTo(w / 2 + (len * kotlin.math.sin(a)).toFloat(), h * 0.55f - (len * kotlin.math.cos(a)).toFloat())
        }
        drawPath(path, Color.White, style = stroke)
        // Pointe de flèche au bout du coude.
        val a = Math.toRadians(turn.toDouble())
        val tipX = w / 2 + (h * 0.38f * kotlin.math.sin(a)).toFloat()
        val tipY = h * 0.55f - (h * 0.38f * kotlin.math.cos(a)).toFloat()
        val head = androidx.compose.ui.graphics.Path().apply {
            val l = h * 0.2f
            moveTo(tipX + (l * kotlin.math.sin(a + 2.5)).toFloat(), tipY - (l * kotlin.math.cos(a + 2.5)).toFloat())
            lineTo(tipX, tipY)
            lineTo(tipX + (l * kotlin.math.sin(a - 2.5)).toFloat(), tipY - (l * kotlin.math.cos(a - 2.5)).toFloat())
        }
        drawPath(head, Color.White, style = stroke)
    }
}

/** « 80 m », « 1,2 km ». */
private fun formatMeters(m: Int): String = when {
    m < 1000 -> "${(m / 10) * 10} m"
    else -> String.format(java.util.Locale.FRENCH, "%.1f km", m / 1000.0)
}

/** Retour, flottant sur la carte. */
@Composable
private fun MapBack(vm: PlannerViewModel, modifier: Modifier) {
    FloatingRound("Retour", { vm.back() }, modifier.statusBarsPadding().padding(16.dp)) {
        Icon(Icons.AutoMirrored.Filled.ArrowBack, null, tint = Navy)
    }
}

// ------------------------------------------------------------------ accueil

@Composable
private fun HomeOverlay(s: PlannerState, vm: PlannerViewModel, askLocation: () -> Unit, modifier: Modifier) {
    Column(modifier.fillMaxWidth().statusBarsPadding().padding(16.dp)) {
        Surface(
            onClick = { if (s.to != null) vm.reopenSearch() else vm.startSearch() },
            shape = RoundedCornerShape(28.dp),
            color = Color.White,
            shadowElevation = 8.dp,
            modifier = Modifier.fillMaxWidth().height(56.dp),
        ) {
            Row(Modifier.padding(start = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(42.dp).background(Mist, CircleShape), contentAlignment = Alignment.Center) {
                    LogoMark(25.dp, description = "CarboGO")
                }
                Spacer(Modifier.width(12.dp))
                val dest = s.to?.let { endpointName(it) }
                Text(
                    dest?.let { "Vers $it" } ?: "Où vas-tu ?",
                    fontSize = 16.sp,
                    color = if (dest != null) Ink else Muted,
                    fontWeight = if (dest != null) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = { vm.open(Screen.PREFS) }) {
                    Icon(CarboIcons.Tune, "Réglages", tint = Navy)
                }
            }
        }
        if (s.places.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                s.places.take(4).forEach { p ->
                    Surface(
                        onClick = { vm.goTo(p) },
                        shape = RoundedCornerShape(18.dp),
                        color = Color.White,
                        shadowElevation = 3.dp,
                    ) {
                        Row(Modifier.height(36.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(if (p.label == "Maison") Icons.Filled.Home else Icons.Filled.Star, null, tint = Forest, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(p.label, fontSize = 13.sp, color = Ink, maxLines = 1)
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        FloatingRound("Me localiser", askLocation, Modifier.align(Alignment.End)) {
            Icon(CarboIcons.Locate, null, tint = Forest)
        }
    }
}

@Composable
private fun HomeSheet(s: PlannerState, vm: PlannerViewModel, askLocation: () -> Unit) {
    var allNearby by remember { mutableStateOf(false) }
    LazyColumn(Modifier.heightIn(max = 380.dp)) {
        item {
            DataWarning(s, vm)
            RegionBanner(s.regionAdd, vm::addRegions, Modifier.padding(bottom = 10.dp))
            NearbyTitle(s, vm)
        }
        when {
            s.loading -> item { Hint("Préparation des horaires…", Modifier.padding(vertical = 12.dp)) }
            !s.hasLocationPermission -> item {
                Column(Modifier.padding(vertical = 8.dp)) {
                    Text("Active la localisation pour voir les prochains départs autour de toi. Elle sert app ouverte et pendant « Y aller ».", fontSize = 14.sp, color = Ink)
                    Spacer(Modifier.height(10.dp))
                    Button(onClick = askLocation) { Text("Activer la localisation") }
                }
            }
            s.location == null -> item { NoLocation(s.locationIssue, askLocation) }
            s.nearby.isEmpty() -> item {
                Hint(endedNote(s.endedNearby, LocalDate.now(LOCAL_ZONE)) ?: "Aucun départ dans l'heure et demie autour de toi.", Modifier.padding(vertical = 12.dp))
            }
            else -> {
                items(if (allNearby) s.nearby else s.nearby.take(NEARBY_ROWS)) { n -> NearbyRow(n, s, vm) }
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Hint("Horaires théoriques", Modifier.weight(1f))
                        if (s.nearby.size > NEARBY_ROWS) {
                            TextButton(onClick = { allNearby = !allNearby }, contentPadding = PaddingValues(horizontal = 4.dp)) {
                                Text(if (allNearby) "Voir moins" else "Voir plus", color = Forest)
                            }
                        }
                    }
                }
            }
        }
        // Leurs gares n'ont pas de nom tant que les horaires ne sont pas ouverts.
        if (s.trips.isNotEmpty() && !s.loading) {
            item { SectionTitle("Trajets favoris", Modifier.padding(top = 10.dp, bottom = 2.dp)) }
            items(s.trips) { t -> TripRow(t, vm) }
        }
    }
    // Toujours visible, sous la liste qui défile.
    Co2HomeLine(s, vm)
}

/** Départs montrés d'abord ; les autres derrière « Voir plus ». */
private const val NEARBY_ROWS = 4

/** Un départ proche : ligne, direction et gare, puis l'attente et celle du suivant. */
@Composable
private fun NearbyRow(n: NearbyDeparture, s: PlannerState, vm: PlannerViewModel) {
    Row(
        Modifier.fillMaxWidth().clickable { vm.goTo(n.station) }.padding(vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        s.lines[n.line]?.let { LineBadge(it, large = true) }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text("vers ${vm.station(n.direction)?.name ?: "?"}", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${n.station.name} · ${formatDistance(n.distanceM)}", fontSize = 13.sp, color = Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End) {
            Text(formatWait(vm.minutesUntil(n.depart), n.depart.toUInt()), fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Forest)
            n.then?.let { Text(formatWait(vm.minutesUntil(it), it.toUInt()), fontSize = 13.sp, color = Muted) }
        }
    }
    HorizontalDivider(color = Hairline)
}

/** Position pas encore connue : ce qui se passe, et quoi faire. */
@Composable
private fun NoLocation(issue: LocationIssue?, retry: () -> Unit) {
    val context = LocalContext.current
    Column(Modifier.padding(vertical = 8.dp)) {
        Hint(
            when (issue) {
                LocationIssue.OFF -> "La localisation est coupée dans les réglages du téléphone."
                LocationIssue.GPS_ONLY -> "Recherche de ta position par GPS seul. Près d'une fenêtre ou dehors, cela peut prendre une à trois minutes."
                LocationIssue.NOT_FOUND -> "Position introuvable. Réessaie dehors ou près d'une fenêtre."
                null -> "Recherche de ta position…"
            },
        )
        when (issue) {
            LocationIssue.OFF -> TextButton(onClick = {
                runCatching { context.startActivity(android.content.Intent(android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }
            }) { Text("Ouvrir les réglages", color = Forest) }
            LocationIssue.NOT_FOUND -> TextButton(onClick = retry) { Text("Réessayer", color = Forest) }
            else -> {}
        }
    }
}

@Composable
private fun TripRow(t: FavTrip, vm: PlannerViewModel) {
    val from = t.from?.let { vm.station(it)?.label } ?: PlannerViewModel.HERE_LABEL
    val to = vm.station(t.to)?.label ?: "?"
    Row(
        Modifier.fillMaxWidth().clickable { vm.openTrip(t) }.padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.Star, null, tint = Orange, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(10.dp))
        Text("$from → $to", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Ink, modifier = Modifier.weight(1f), maxLines = 2)
        IconButton(onClick = { vm.removeTrip(t) }) { Icon(CarboIcons.Clear, "Retirer des favoris", tint = Muted, modifier = Modifier.size(16.dp)) }
    }
}

// ------------------------------------------------------------------ recherche

@Composable
private fun SearchScreen(s: PlannerState, vm: PlannerViewModel, askLocation: () -> Unit) {
    var favDialog by remember { mutableStateOf<StationInfo?>(null) }
    Surface(color = Meadow, modifier = Modifier.fillMaxSize()) {
        Column(Modifier.statusBarsPadding().imePadding().padding(horizontal = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 8.dp)) {
                IconButton(onClick = { vm.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Retour", tint = Navy) }
                LogoMark(26.dp)
                Spacer(Modifier.width(8.dp))
                Text("Itinéraire", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Navy)
            }
            Surface(shape = RoundedCornerShape(18.dp), color = Color.White, shadowElevation = 4.dp) {
                Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.size(10.dp).background(Forest, CircleShape))
                        Box(Modifier.size(width = 2.dp, height = 28.dp).background(Hairline))
                        Box(Modifier.size(11.dp).background(Orange, RoundedCornerShape(3.dp)))
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        EndpointField("Départ", s.fromText, s.from?.let(::endpointName), endpointCity(s.from), s.editing == Field.FROM, { vm.focus(Field.FROM) }) { vm.edit(Field.FROM, it) }
                        HorizontalDivider(color = Mist)
                        EndpointField("Arrivée", s.toText, s.to?.let(::endpointName), endpointCity(s.to), s.editing == Field.TO, { vm.focus(Field.TO) }) { vm.edit(Field.TO, it) }
                    }
                    IconButton(onClick = vm::swap) { Icon(CarboIcons.Swap, "Inverser départ et arrivée", tint = Navy) }
                }
            }
            s.error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp)) }
            if (s.error != null && !s.hasLocationPermission && (s.from == Endpoint.Here || s.to == Endpoint.Here)) {
                TextButton(onClick = askLocation) { Text("Activer la localisation", color = Forest, fontWeight = FontWeight.SemiBold) }
            }
            if (canSearch(fieldStatus(s.fromText, s.from?.let(::endpointName)), fieldStatus(s.toText, s.to?.let(::endpointName)))) {
                Button(
                    onClick = vm::plan,
                    colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = Forest),
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp).height(52.dp),
                ) { Text("Voir les itinéraires", fontSize = 16.sp) }
            }
            var options by remember { mutableStateOf(false) }
            val chosen = s.avoidCount + s.fromStations.size + s.toStations.size
            Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                TextButton(onClick = { options = !options }, contentPadding = PaddingValues(horizontal = 4.dp)) {
                    Text("Options" + (if (chosen > 0) " ($chosen)" else "") + if (options) " ▴" else " ▾", color = Forest)
                }
                Spacer(Modifier.weight(1f))
                if (s.from != null || s.to != null || s.fromText.isNotEmpty() || s.toText.isNotEmpty()) {
                    TextButton(onClick = vm::clearAll, contentPadding = PaddingValues(horizontal = 4.dp)) { Text("Tout effacer", color = Forest) }
                }
            }
            if (options) {
                if (s.from != null || s.to != null) {
                    Column(Modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (s.from != null) {
                            AssistChip(
                                onClick = { vm.startPick(Field.FROM) },
                                label = { Text(pickLabel("Stations de départ", s.fromStations.size)) },
                                leadingIcon = { Icon(Icons.Filled.LocationOn, null, tint = Forest, modifier = Modifier.size(16.dp)) },
                            )
                        }
                        if (s.to != null) {
                            AssistChip(
                                onClick = { vm.startPick(Field.TO) },
                                label = { Text(pickLabel("Stations d'arrivée", s.toStations.size)) },
                                leadingIcon = { Icon(Icons.Filled.LocationOn, null, tint = Orange, modifier = Modifier.size(16.dp)) },
                            )
                        }
                    }
                }
                Row(Modifier.padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AssistChip(onClick = { vm.open(Screen.SETTINGS) }, label = { Text(if (s.avoidCount > 0) "Éviter (${s.avoidCount})" else "Éviter…") })
                }
            }
            LazyColumn(Modifier.fillMaxWidth()) {
                if (s.editing != null && s.location != null) {
                    item {
                        Row(
                            Modifier.fillMaxWidth().clickable { vm.chooseHere(s.editing) }.padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(CarboIcons.Locate, null, tint = Forest)
                            Spacer(Modifier.width(12.dp))
                            Text(PlannerViewModel.HERE_LABEL, fontWeight = FontWeight.SemiBold, color = Ink)
                        }
                        HorizontalDivider(color = Mist)
                    }
                }
                if (s.loading) {
                    item { Hint("Préparation des horaires…", Modifier.padding(vertical = 12.dp)) }
                } else if (s.suggestions.isEmpty()) {
                    items(s.places) { p -> PlaceRow(p, vm) }
                }
                if (s.regionStopsFirst) {
                    regionStops(s, vm)
                    if (s.suggestions.isNotEmpty()) item { Hint("Autres arrêts", Modifier.padding(top = 12.dp, bottom = 4.dp)) }
                }
                items(s.suggestions, key = { it.idx.toLong() }) { st ->
                    SuggestionRow(st, s.lines, s.navigoKnown, starred = vm.isFavorite(st.idx), onStar = { favDialog = st }, onBoard = { vm.openBoard(st) }) { vm.choose(st) }
                    HorizontalDivider(color = Mist)
                }
                if (!s.regionStopsFirst) regionStops(s, vm)
                if (s.addresses.isNotEmpty()) {
                    item { Hint("Adresses", Modifier.padding(top = 12.dp, bottom = 4.dp)) }
                    items(s.addresses) { a ->
                        Row(
                            Modifier.fillMaxWidth().clickable { vm.chooseAddress(a) }.padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Filled.Home, null, tint = Muted)
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(a.label, fontWeight = FontWeight.SemiBold, color = Ink)
                                Hint(cityContext(a))
                            }
                        }
                        HorizontalDivider(color = Mist)
                    }
                }
            }
        }
    }
    favDialog?.let { st -> FavoriteDialog(st, onDismiss = { favDialog = null }) { label -> vm.addPlace(label, st.idx); favDialog = null } }
}

private fun pickLabel(base: String, n: Int) = when (n) {
    0 -> "$base : sur la carte"
    1 -> "$base : 1 choisie"
    else -> "$base : $n choisies"
}

/**
 * Champ départ ou arrivée. Lieu reconnu : fond vert, coche et nom exact du lieu.
 * Texte qui ne correspond à rien : champ neutre et « Choisis dans la liste ».
 */
@Composable
private fun EndpointField(label: String, text: String, chosenName: String?, city: String, focused: Boolean, onFocus: () -> Unit, onChange: (String) -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(focused) { if (focused) focus.requestFocus() }
    val status = fieldStatus(text, chosenName)
    val recognized = status is FieldStatus.Recognized
    Column(
        Modifier.padding(vertical = 4.dp)
            .then(if (recognized) Modifier.background(GreenSoft, RoundedCornerShape(10.dp)) else Modifier)
            .padding(horizontal = 8.dp, vertical = 2.dp),
    ) {
        Text(label, fontSize = 12.sp, color = if (recognized) Forest else Muted)
        Row(verticalAlignment = Alignment.CenterVertically) {
            BasicTextField(
                // Lieu reconnu : son nom exact, tel qu'il sera cherché.
                value = (status as? FieldStatus.Recognized)?.name ?: text,
                onValueChange = onChange,
                singleLine = true,
                textStyle = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = if (recognized) Forest else Ink),
                cursorBrush = SolidColor(Forest),
                visualTransformation = if (recognized) cityTransformation(city) else VisualTransformation.None,
                decorationBox = { inner ->
                    if (text.isEmpty() && !recognized) Text("Gare, station, adresse…", fontSize = 16.sp, color = Muted)
                    inner()
                },
                modifier = Modifier.weight(1f).padding(vertical = 2.dp).focusRequester(focus).onFocusChanged { if (it.isFocused && !focused) onFocus() },
            )
            if (recognized) Icon(Icons.Filled.Check, "Lieu reconnu", tint = Forest, modifier = Modifier.size(18.dp))
        }
        if (status == FieldStatus.Unmatched) Text("Choisis dans la liste", fontSize = 12.sp, color = Muted)
    }
}

/** Arrêts des régions pas encore installées, qui s'ajoutent quand on les choisit. */
private fun LazyListScope.regionStops(s: PlannerState, vm: PlannerViewModel) {
    if (s.regionStops.isEmpty()) return
    item { Hint("Dans d'autres régions (horaires ajoutés si tu choisis)", Modifier.padding(top = 12.dp, bottom = 4.dp)) }
    items(s.regionStops, key = { it.area }) { r ->
        Row(
            Modifier.fillMaxWidth().clickable { vm.chooseRegionStop(r) }.padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.LocationOn, null, tint = Muted)
            Spacer(Modifier.width(12.dp))
            Column {
                Text(cityLabel(r.label, r.city), fontWeight = FontWeight.SemiBold, color = Ink)
                Hint(if (r.network.isBlank()) r.region else "Réseau ${r.network} · ${r.region}")
            }
        }
        HorizontalDivider(color = Mist)
    }
}

@Composable
private fun PlaceRow(p: FavPlace, vm: PlannerViewModel) {
    Row(
        Modifier.fillMaxWidth().clickable { vm.station(p.station)?.let(vm::choose) }.padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(if (p.label == "Maison") Icons.Filled.Home else Icons.Filled.Star, null, tint = Forest)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(p.label, fontWeight = FontWeight.SemiBold, color = Ink)
            vm.station(p.station)?.let { Hint(cityLabel(it)) }
        }
        vm.station(p.station)?.let { st ->
            IconButton(onClick = { vm.openBoard(st) }) { Icon(CarboIcons.Clock, "Horaires de ${st.name}", tint = Forest) }
        }
        TextButton(onClick = { vm.removePlace(p) }) { Text("Retirer", color = Muted, fontSize = 13.sp) }
    }
    HorizontalDivider(color = Mist)
}

@Composable
fun SuggestionRow(st: StationInfo, lines: Map<UInt, LineInfo>, navigo: Boolean, starred: Boolean, onStar: (() -> Unit)?, onBoard: (() -> Unit)? = null, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Filled.LocationOn, null, tint = Muted)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(cityLabel(st), fontWeight = FontWeight.SemiBold, color = Ink)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(top = 4.dp)) {
                badgeLines(st.lines.mapNotNull { lines[it] }.filter { it.mode != 4u }).take(8).forEach { LineBadge(it) }
                val bus = st.lines.count { lines[it]?.mode == 4u }
                if (bus > 0) Hint("+ $bus bus")
                if (navigo && !st.navigo) NavigoBadge()
            }
        }
        if (onBoard != null) {
            IconButton(onClick = onBoard) { Icon(CarboIcons.Clock, "Horaires de ${st.name}", tint = Forest) }
        }
        if (onStar != null) {
            IconButton(onClick = onStar) {
                Icon(if (starred) Icons.Filled.Star else CarboIcons.StarOutline, if (starred) "Favori" else "Ajouter aux favoris", tint = Orange)
            }
        }
    }
}

@Composable
private fun FavoriteDialog(st: StationInfo, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var label by remember { mutableStateOf(st.name) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Ajouter aux favoris") },
        text = {
            Column {
                Hint(st.label)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AssistChip(onClick = { label = "Maison" }, label = { Text("Maison") })
                    AssistChip(onClick = { label = "Travail" }, label = { Text("Travail") })
                }
                OutlinedTextField(value = label, onValueChange = { label = it }, singleLine = true, label = { Text("Nom") })
            }
        },
        confirmButton = { TextButton(onClick = { if (label.isNotBlank()) onSave(label.trim()) }) { Text("Enregistrer") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annuler") } },
    )
}

/** Mesuré le 24/12 : de 11 Mo à Épernon à 33 Mo pour un trajet Meaux-Rambouillet, style et polices compris. */
internal const val MAP_SIZE =
    "En général 10 à 25 Mo à télécharger. La carte prend plus de place sur le téléphone, car elle y est décompressée."

/** Ce que voit l'hébergeur de la carte (docs/CONFIDENTIALITE.md). */
internal const val MAP_NOTICE =
    "GitHub, qui l'héberge, voit ton adresse IP et les carrés téléchargés, d'environ 6 km, jamais ta position précise."

/** Libellé d'une extrémité pour les en-têtes. */
fun endpointName(e: Endpoint?): String = when (e) {
    null -> "?"
    Endpoint.Here -> PlannerViewModel.HERE_LABEL
    is Endpoint.At -> e.station.label
    is Endpoint.Place -> e.address.label
}

/** Lignes utilisées par un trajet, dans l'ordre. */
fun rideLines(plan: PlanInfo, lines: Map<UInt, LineInfo>): List<LineInfo> =
    plan.legs.filter { it.kind == LegType.RIDE }.mapNotNull { it.line?.let(lines::get) }
