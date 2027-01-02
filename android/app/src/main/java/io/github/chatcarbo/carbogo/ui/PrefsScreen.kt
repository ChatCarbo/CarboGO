@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
package io.github.chatcarbo.carbogo.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.chatcarbo.carbogo.Battery
import io.github.chatcarbo.carbogo.BikeKind
import io.github.chatcarbo.carbogo.BuildConfig
import io.github.chatcarbo.carbogo.LOCAL_ZONE
import io.github.chatcarbo.carbogo.Measures
import io.github.chatcarbo.carbogo.NetworkTrust
import io.github.chatcarbo.carbogo.PlannerState
import io.github.chatcarbo.carbogo.PlannerViewModel
import io.github.chatcarbo.carbogo.Screen
import io.github.chatcarbo.carbogo.WalkPace
import io.github.chatcarbo.carbogo.LangChoice
import io.github.chatcarbo.carbogo.tr
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Réglages : carte gardée sur le téléphone, autour de soi et par régions entières. */
@Composable
private fun OfflineMapPrefs(s: PlannerState, vm: PlannerViewModel) {
    SwitchRow(tr("Garder la carte autour de moi", "Keep the map around me"), s.offlineOn, vm::setOfflineMap)
    if (s.offlineOn) {
        Hint(
            tr("La carte autour de ta position, de tes favoris et des trajets que tu ouvres se télécharge toute seule, ", "The map around your location, your favourites and the trips you open downloads by itself, ") +
                (if (s.dataMobile) tr("en Wi-Fi ou en réseau mobile.", "on Wi-Fi or mobile data.") else tr("en Wi-Fi.", "on Wi-Fi.")) + tr(" Ailleurs, elle s'affiche avec du réseau.", " Elsewhere, it shows with a connection."),
        )
        Hint(MAP_SIZE)
        Hint(MAP_NOTICE)
    }
    MapRegionPrefs(s, vm::addMapRegion, vm::removeMapRegion)
    if (!s.offlineOn && s.mapChosen.isEmpty()) Hint(tr("Sans réseau, la carte ne s'affiche pas. Le calcul des trajets fonctionne toujours.", "Without a connection, the map does not show. Trip planning always works."))
    listOfNotNull(
        s.offlineBytes.takeIf { it > 0 }?.let { tr("${(it + 500_000) / 1_000_000} Mo sur le téléphone", "${(it + 500_000) / 1_000_000} MB on the phone") },
        s.offlineVersion?.takeIf { it.length == 8 }?.let { v -> tr("carte du ${v.substring(6, 8)}/${v.substring(4, 6)}/${v.substring(0, 4)}", "map from ${v.substring(0, 4)}-${v.substring(4, 6)}-${v.substring(6, 8)}") },
    ).takeIf { it.isNotEmpty() }?.let { Hint(it.joinToString(" · ")) }
    s.offlineProgress?.let { pct ->
        Hint(tr("Téléchargement : $pct %", "Download: $pct%"))
        androidx.compose.material3.LinearProgressIndicator(progress = { pct / 100f }, color = Forest, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp))
    }
    s.offlineNote?.let { Hint(it) }
}

/** Réglages : allure de marche. */
@Composable
private fun WalkPrefs(s: PlannerState, vm: PlannerViewModel) {
    Row(Modifier.fillMaxWidth().background(Mist, RoundedCornerShape(18.dp)).padding(3.dp)) {
        WalkPace.entries.forEach { p -> Segment(p.label, p == s.walkPace, Modifier.weight(1f)) { vm.setWalkPace(p) } }
    }
    Hint(tr("Pour rejoindre un arrêt, changer de ligne ou aller à pied. Lente te laisse plus de temps dans les correspondances.", "To reach a stop, change lines or walk. Slow gives you more time to change."))
}

/** Réglages : guidage écran éteint (optimisation de batterie). */
@Composable
private fun GuideCard() {
    val context = LocalContext.current
    // Relu au retour sur l'écran (après la fenêtre du système).
    var ignoring by remember { mutableStateOf(Battery.ignoring(context)) }
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    androidx.compose.runtime.DisposableEffect(lifecycle) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) ignoring = Battery.ignoring(context)
        }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs) }
    }
    FoldCard(
        tr("Guidage", "Guidance"),
        if (ignoring) tr("Alertes reçues même écran éteint", "Alerts received even with the screen off") else tr("Peut s'arrêter écran éteint", "May stop when the screen is off"),
        CarboIcons.Flag,
        if (ignoring) Muted else WarnText,
    ) {
        if (ignoring) {
            Hint(tr("CarboGO n'est pas limité par l'optimisation de batterie : « Descends à la prochaine » arrive aussi téléphone dans la poche.", "CarboGO is not limited by battery optimisation: “Get off at the next stop” also reaches you with the phone in your pocket."))
        } else {
            Hint(tr("Certains téléphones coupent le guidage quand l'écran est éteint. Il ne tourne que pendant « Y aller ».", "Some phones stop guidance when the screen is off. It only runs during “Go”."))
            if (BuildConfig.PLAY) Hint(tr("Dans la liste qui s'ouvre, affiche toutes les applications, puis choisis CarboGO.", "In the list that opens, show all apps, then choose CarboGO."))
            OutlinedButton(onClick = { Battery.request(context) }) { Text(tr("Ne plus limiter CarboGO", "Stop limiting CarboGO"), color = Navy) }
        }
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
    Hint(
        tr("Un fichier avec tes favoris, éléments à éviter, réglages, CO₂, succès et gares visitées, pour changer de téléphone. ", "A file with your favourites, items to avoid, settings, CO₂, achievements and stations visited, for when you change phones. ") +
            tr("L'import n'efface rien. La clé PRIM n'est jamais exportée, et rien ne quitte le téléphone sans toi.", "Importing deletes nothing. The PRIM key is never exported, and nothing leaves the phone without you."),
    )
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedButton(
            onClick = { exporter.launch(io.github.chatcarbo.carbogo.Backup.fileName(java.time.LocalDate.now(io.github.chatcarbo.carbogo.LOCAL_ZONE))) },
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
    if (s.dataStart != null && s.dataLast != null) {
        Text(tr("Du ${frenchDate(s.dataStart)} au ${frenchDate(s.dataLast)}", "From ${frenchDate(s.dataStart)} to ${frenchDate(s.dataLast)}"), fontSize = 14.sp, color = Ink)
    }
    Hint(tr("Mis à jour chaque semaine, sans nouvelle version de l'app (quelques Mo).", "Updated every week, without a new version of the app (a few MB)."))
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
        val t = java.time.Instant.ofEpochMilli(s.dataCheckedAt).atZone(LOCAL_ZONE)
        tr("Dernière vérification : ", "Last checked: ") + frenchDate(t.toLocalDate()) + tr(" à ", " at ") + t.format(java.time.format.DateTimeFormatter.ofPattern(tr("H'h'mm", "H:mm")))
    } else {
        null
    }
    listOfNotNull(s.dataNote.takeIf { dataStep(s) == null }, checked).forEach { Hint(it) }
    HorizontalDivider(color = Hairline, modifier = Modifier.padding(vertical = 4.dp))
    Text(tr("Régions", "Regions"), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Ink)
    if (s.regions.isNotEmpty()) Text(s.regions.joinToString(", "), fontSize = 14.sp, color = Ink)
    Hint(
        tr("Une région s'ajoute toute seule dès qu'un trajet, un favori ou ta position y mène (5 Mo au plus, 11 Mo pour l'Île-de-France). ", "A region is added by itself as soon as a trip, a favourite or your location leads there (5 MB at most, 11 MB for the Paris region). ") +
            tr("GitHub, qui l'héberge, voit laquelle, jamais ta position ni ton trajet. Les trains de toute la France sont toujours là.", "GitHub, which hosts it, sees which one, never your location or your trip. Trains for the whole of France are always there."),
    )
    HorizontalDivider(color = Hairline, modifier = Modifier.padding(vertical = 4.dp))
    Text(tr("Fiabilité", "Reliability"), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Ink)
    Hint(
        tr("Vérifiés par un vrai trajet : ", "Checked on a real trip: ") + NetworkTrust.names(NetworkTrust.allVerified(s)).ifEmpty { tr("aucun réseau pour l'instant", "no network yet") } + "." +
            (s.compared.takeIf { it.isNotEmpty() }?.let { v -> tr(" Comparés au calculateur officiel : ${NetworkTrust.names(NetworkTrust.days(v))}.", " Compared with the official planner: ${NetworkTrust.names(NetworkTrust.days(v))}.") } ?: "") +
            tr(" Les autres reprennent les horaires publiés par le réseau, sans contrôle à bord. Une erreur ? Ouvre le trajet, puis « Signaler une erreur ».", " The others use the timetables published by the network, not checked on board. An error? Open the trip, then “Report an error”."),
    )
}

/** APK d'essai : mémoire et durées à relever sur un vrai téléphone. */
@Composable
private fun MeasuresPrefs(s: PlannerState, vm: PlannerViewModel) {
    val context = LocalContext.current
    var text by remember { mutableStateOf("") }
    LaunchedEffect(s.regions, s.dataBusy) {
        while (true) {
            text = withContext(Dispatchers.IO) { Measures.read(context).text(s.regions) }
            delay(2000)
        }
    }
    Text(text, fontSize = 14.sp, color = Ink)
    RegionBanner(s.regionAdd, vm::addRegions)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedButton(onClick = {
            context.getSystemService(android.content.ClipboardManager::class.java)
                .setPrimaryClip(android.content.ClipData.newPlainText(tr("Mesures CarboGO", "CarboGO measurements"), text))
        }) { Text(tr("Copier", "Copy"), color = Navy) }
        OutlinedButton(onClick = vm::addAllRegions) { Text(tr("Ajouter toutes les régions", "Add all regions"), color = Navy) }
        OutlinedButton(onClick = vm::clearRegions) { Text(tr("Retirer les régions", "Remove the regions"), color = Navy) }
    }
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

/** Une carte par thème, fermée, avec son état en une ligne : comme « À propos » (retour du 27/12). */
@Composable
private fun SettingsTab(s: PlannerState, vm: PlannerViewModel) {
    FoldCard("Langue · Language", langName(s.lang), CarboIcons.Globe) { LanguagePrefs(s, vm) }
    LinkCard(tr("À éviter", "To avoid"), avoidSummary(s), CarboIcons.Clear) { vm.open(Screen.SETTINGS) }
    FoldCard(tr("Marche", "Walking"), "${s.walkPace.label}, ${s.walkPace.speed}", CarboIcons.Walk) { WalkPrefs(s, vm) }
    FoldCard(tr("Temps réel", "Real time"), liveSummary(s), CarboIcons.Timer) { RealtimePrefs(s, vm) }
    FoldCard(tr("Météo", "Weather"), if (s.rainOn) tr("Pluie signalée sur les trajets", "Rain shown on trips") else tr("Coupée", "Off"), CarboIcons.Rain) {
        SwitchRow(tr("Signaler la pluie probable", "Show likely rain"), s.rainOn, vm::setRain)
        Hint(tr("Pour les parties à pied et à vélo, aujourd'hui et demain. Rien ne s'affiche s'il ne doit pas pleuvoir.", "For the walking and cycling parts, today and tomorrow. Nothing is shown if no rain is expected."))
        Hint(tr("Open-Meteo reçoit le secteur du trajet, à environ 10 km près : ni ta position précise, ni le trajet.", "Open-Meteo receives the area of the trip, to within about 10 km: neither your precise location nor the trip."))
    }
    FoldCard(tr("Vélib et Vélo'v", "Vélib and Vélo'v"), bikeSummary(s.bikeKind), CarboIcons.Bike) {
        Row(Modifier.fillMaxWidth().background(Mist, RoundedCornerShape(18.dp)).padding(3.dp)) {
            BikeKind.entries.forEach { k -> Segment(k.label, s.bikeKind == k, Modifier.weight(1f)) { vm.setBikeKind(k) } }
        }
        Hint(
            when (s.bikeKind) {
                BikeKind.ANY -> tr("Un vélo mécanique s'il en reste, sinon un électrique.", "A mechanical bike if there is one left, otherwise an electric one.")
                BikeKind.MECHANICAL -> tr("Seulement les stations qui ont un vélo mécanique.", "Only stations that have a mechanical bike.")
                BikeKind.ELECTRIC -> tr("Seulement les stations qui ont un vélo électrique, un peu plus rapide. Il peut coûter plus cher, selon ton abonnement.", "Only stations that have an electric bike, which is a little faster. It may cost more, depending on your subscription.")
            },
        )
    }
    FoldCard(tr("Horaires", "Timetables"), dataSummary(s), CarboIcons.Bus) { DataPrefs(s, vm) }
    FoldCard(tr("Carte hors ligne", "Offline map"), mapSummary(s), CarboIcons.Map) { OfflineMapPrefs(s, vm) }
    GuideCard()
    FoldCard("CO₂", if (s.cowUnit) tr("En litres de prout", "In litres of cow fart") else tr("En grammes et kilos", "In grams and kilos"), CarboIcons.Leaf) {
        SwitchRow(tr("Compter en litres de prout (unité ludique)", "Count in litres of cow fart (fun unit)"), s.cowUnit, vm::setCowUnit)
        // Les succès vont avec l'unité ludique.
        if (s.cowUnit) SwitchRow(tr("Notification à chaque succès", "Notification for each achievement"), s.achievementNotif, vm::setAchievementNotif)
    }
    FoldCard(tr("Sauvegarde", "Backup"), tr("Exporter ou importer tes données", "Export or import your data"), CarboIcons.Share) { BackupPrefs(s, vm) }
    if (BuildConfig.ESSAI) FoldCard(tr("Mesures", "Measurements"), tr("Version d'essai seulement", "Test version only"), CarboIcons.Tune) { MeasuresPrefs(s, vm) }
}

private fun langName(c: LangChoice): String = when (c) {
    LangChoice.AUTO -> tr("Automatique", "Automatic")
    LangChoice.FR -> "Français"
    LangChoice.EN -> "English"
}

/** Langue de l'app, en tête des réglages : le titre se lit dans les deux langues. */
@Composable
private fun LanguagePrefs(s: PlannerState, vm: PlannerViewModel) {
    val activity = androidx.activity.compose.LocalActivity.current
    Row(Modifier.fillMaxWidth().background(Mist, RoundedCornerShape(18.dp)).padding(3.dp)) {
        LangChoice.entries.forEach { c ->
            Segment(langName(c), s.lang == c, Modifier.weight(1f)) {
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

internal fun bikeSummary(kind: BikeKind): String = when (kind) {
    BikeKind.ANY -> tr("Mécanique ou électrique", "Mechanical or electric")
    BikeKind.MECHANICAL -> tr("Vélo mécanique seulement", "Mechanical bikes only")
    BikeKind.ELECTRIC -> tr("Vélo électrique seulement", "Electric bikes only")
}

internal fun avoidSummary(s: PlannerState): String = when (s.avoidCount) {
    0 -> tr("Lignes, gares ou modes : aucun", "Lines, stations or modes: none")
    1 -> tr("1 ligne, gare ou mode évité", "1 line, station or mode avoided")
    else -> tr("${s.avoidCount} lignes, gares ou modes évités", "${s.avoidCount} lines, stations or modes avoided")
}

internal fun liveSummary(s: PlannerState): String {
    val idfm = s.personalKey || s.relayConfigured
    return when {
        idfm && s.regionalLive -> tr("Activé partout", "On everywhere")
        idfm -> tr("Île-de-France seulement", "Paris region only")
        s.regionalLive -> tr("Hors Île-de-France seulement", "Outside the Paris region only")
        else -> tr("Coupé", "Off")
    } + if (s.personalKey) tr(", avec ta clé PRIM", ", with your PRIM key") else ""
}

/** Où en est la mise à jour des horaires ; null si rien n'est en cours. */
internal fun dataStep(s: PlannerState): String? = when {
    s.dataInstalling -> tr("Installation…", "Installing…")
    s.dataProgress != null -> tr("Téléchargement : ${s.dataProgress} %", "Download: ${s.dataProgress}%")
    s.dataBusy -> tr("Vérification…", "Checking…")
    else -> null
}

internal fun dataSummary(s: PlannerState): String = when {
    s.dataPending -> tr("Nouveaux horaires à installer", "New timetables to install")
    s.dataLast != null -> tr("Valables jusqu'au ${frenchDate(s.dataLast)}", "Valid until ${frenchDate(s.dataLast)}")
    else -> tr("Dates inconnues", "Unknown dates")
}

internal fun mapSummary(s: PlannerState): String {
    val kept = listOfNotNull(
        tr("autour de moi", "around me").takeIf { s.offlineOn },
        s.mapChosen.size.takeIf { it > 0 }?.let { if (it == 1) tr("1 région", "1 region") else tr("$it régions", "$it regions") },
    )
    val size = s.offlineBytes.takeIf { it > 0 }?.let { tr(" · ${(it + 500_000) / 1_000_000} Mo", " · ${(it + 500_000) / 1_000_000} MB") } ?: ""
    return if (kept.isEmpty()) tr("Aucune, carte avec du réseau seulement", "None, map only with a connection") else kept.joinToString(tr(" et ", " and ")).replaceFirstChar { it.uppercase() } + size
}
