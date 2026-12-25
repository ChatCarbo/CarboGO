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
import io.github.chatcarbo.carbogo.LOCAL_ZONE
import io.github.chatcarbo.carbogo.Measures
import io.github.chatcarbo.carbogo.PlannerState
import io.github.chatcarbo.carbogo.PlannerViewModel
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Réglages : carte gardée sur le téléphone, autour de soi et par régions entières. */
@Composable
private fun OfflineMapPrefs(s: PlannerState, vm: PlannerViewModel) {
    Text("Carte hors ligne", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Navy)
    SwitchRow("Garder la carte autour de moi", s.offlineOn, vm::setOfflineMap)
    if (s.offlineOn) {
        Hint(
            "La carte autour de votre position, de vos favoris et des trajets que vous ouvrez se télécharge toute seule, " +
                (if (s.dataMobile) "en Wi-Fi ou en réseau mobile." else "en Wi-Fi.") + " Ailleurs, elle s'affiche avec du réseau.",
        )
        Hint(MAP_SIZE)
        Hint(MAP_NOTICE)
    }
    MapRegionPrefs(s, vm::addMapRegion, vm::removeMapRegion)
    if (!s.offlineOn && s.mapChosen.isEmpty()) Hint("Sans réseau, la carte ne s'affiche pas. Le calcul des trajets fonctionne toujours.")
    listOfNotNull(
        s.offlineBytes.takeIf { it > 0 }?.let { "${(it + 500_000) / 1_000_000} Mo sur le téléphone" },
        s.offlineVersion?.takeIf { it.length == 8 }?.let { v -> "carte du ${v.substring(6, 8)}/${v.substring(4, 6)}/${v.substring(0, 4)}" },
    ).takeIf { it.isNotEmpty() }?.let { Hint(it.joinToString(" · ")) }
    s.offlineProgress?.let { pct ->
        Hint("Téléchargement : $pct %")
        androidx.compose.material3.LinearProgressIndicator(progress = { pct / 100f }, color = Forest, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp))
    }
    s.offlineNote?.let { Hint(it) }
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
    Text("Guidage", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Navy)
    if (ignoring) {
        Hint("CarboGO n'est pas limité par l'optimisation de batterie : les alertes « Descends à la prochaine » partent aussi téléphone dans la poche.")
    } else {
        Hint("Certains téléphones coupent le guidage quand l'écran est éteint. Excluez CarboGO de l'optimisation de batterie pour recevoir « Descends à la prochaine » téléphone dans la poche. Le guidage ne tourne que pendant « Y aller ».")
        if (io.github.chatcarbo.carbogo.BuildConfig.PLAY) Hint("Dans la liste qui s'ouvre, affichez toutes les applications, puis choisissez CarboGO.")
        OutlinedButton(onClick = { io.github.chatcarbo.carbogo.Battery.request(context) }) { Text("Ne plus limiter CarboGO", color = Navy) }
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
    Text("Sauvegarde", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Navy)
    Hint(
        "La sauvegarde Android est désactivée : rien ne quitte le téléphone sans vous. " +
            "Exportez favoris, éléments à éviter, réglages, compteur de CO₂ et succès dans un fichier JSON, " +
            "puis importez-le sur un autre téléphone. L'import ajoute aux données présentes sans rien effacer. " +
            "La clé PRIM personnelle n'est jamais exportée.",
    )
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedButton(
            onClick = { exporter.launch(io.github.chatcarbo.carbogo.Backup.fileName(java.time.LocalDate.now(io.github.chatcarbo.carbogo.LOCAL_ZONE))) },
            enabled = !s.loading,
        ) { Text("Exporter", color = Navy) }
        OutlinedButton(
            onClick = { importer.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) },
            enabled = !s.loading,
        ) { Text("Importer", color = Navy) }
    }
    s.backupNote?.let { Hint(it) }
}

@Composable
private fun DataPrefs(s: PlannerState, vm: PlannerViewModel) {
    Text("Horaires", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Navy)
    val range = if (s.dataStart != null && s.dataLast != null) {
        "Horaires du ${frenchDate(s.dataStart)} au ${frenchDate(s.dataLast)}"
    } else {
        "Horaires : dates inconnues"
    }
    Text(range, fontSize = 14.sp, color = Ink)
    Hint("Mis à jour automatiquement chaque semaine, sans nouvelle version de l'app : un nouveau paquet est publié le lundi et le téléphone le télécharge (quelques Mo). Les trains, TGV et OUIGO compris, sont toujours là.")
    Hint(
        "Les horaires d'une région (5 Mo au plus, 11 Mo pour l'Île-de-France) s'ajoutent tout seuls dès qu'un trajet, un favori ou votre position y mène. " +
            "GitHub, qui les héberge, voit alors quelle région est téléchargée, jamais votre position ni votre trajet." +
            if (s.regions.isEmpty()) "" else " Déjà ajoutées : ${s.regions.joinToString(", ")}.",
    )
    Hint(
        "Réseaux vérifiés par un vrai trajet : " +
            (s.verified.takeIf { it.isNotEmpty() }?.let { v -> io.github.chatcarbo.carbogo.NetworkTrust.names(v) } ?: "aucun pour l'instant") +
            ". Les autres sont « au mieux » : l'app reprend les horaires publiés par le réseau, sans les avoir contrôlés à bord. " +
            "Une erreur ? Ouvrez le trajet, puis « Signaler une erreur ».",
    )
    SwitchRow("Télécharger aussi sur réseau mobile", s.dataMobile, vm::setDataMobile)
    if (!s.dataMobile) Hint("Sinon en Wi-Fi seulement, sauf si les horaires expirent dans moins de 3 jours.")
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedButton(onClick = { vm.checkData(force = true) }, enabled = !s.dataBusy) {
            Text(if (s.dataBusy) "Vérification…" else "Vérifier maintenant", color = Navy)
        }
        if (s.dataPending) {
            OutlinedButton(onClick = vm::applyDataUpdate) { Text("Installer", color = Forest) }
        }
    }
    val checked = if (s.dataCheckedAt > 0) {
        val t = java.time.Instant.ofEpochMilli(s.dataCheckedAt).atZone(io.github.chatcarbo.carbogo.LOCAL_ZONE)
        "Dernière vérification : " + frenchDate(t.toLocalDate()) + " à " + t.format(java.time.format.DateTimeFormatter.ofPattern("H'h'mm"))
    } else {
        null
    }
    listOfNotNull(s.dataNote, checked).forEach { Hint(it) }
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
    Text("Mesures (version d'essai)", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Navy)
    Text(text, fontSize = 14.sp, color = Ink)
    RegionBanner(s.regionAdd, vm::addRegions)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedButton(onClick = {
            context.getSystemService(android.content.ClipboardManager::class.java)
                .setPrimaryClip(android.content.ClipData.newPlainText("Mesures CarboGO", text))
        }) { Text("Copier", color = Navy) }
        OutlinedButton(onClick = vm::addAllRegions) { Text("Ajouter toutes les régions", color = Navy) }
        OutlinedButton(onClick = vm::clearRegions) { Text("Retirer les régions", color = Navy) }
    }
}

/** Écran « Réglages », avec un onglet « À propos » à part (retour du 17/12). */
@Composable
fun PrefsScreen(s: PlannerState, vm: PlannerViewModel) {
    var tab by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableIntStateOf(0) }
    Surface(color = Meadow, modifier = Modifier.fillMaxSize()) {
        Column(Modifier.statusBarsPadding()) {
            Row(Modifier.padding(horizontal = 18.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { vm.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Retour", tint = Navy) }
                Text(if (tab == 0) "Réglages" else "À propos", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Navy)
            }
            Row(Modifier.padding(horizontal = 18.dp).fillMaxWidth().background(Mist, RoundedCornerShape(18.dp)).padding(3.dp)) {
                Segment("Réglages", tab == 0, Modifier.weight(1f)) { tab = 0 }
                Segment("À propos", tab == 1, Modifier.weight(1f)) { tab = 1 }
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

@Composable
private fun SettingsTab(s: PlannerState, vm: PlannerViewModel) {
    if (io.github.chatcarbo.carbogo.BuildConfig.ESSAI) {
        MeasuresPrefs(s, vm)
        HorizontalDivider(color = Hairline, modifier = Modifier.padding(vertical = 8.dp))
    }
    OutlinedButton(onClick = { vm.open(io.github.chatcarbo.carbogo.Screen.SETTINGS) }, modifier = Modifier.fillMaxWidth()) {
        Text(if (s.avoidCount > 0) "Lignes, gares et modes à éviter (${s.avoidCount})" else "Lignes, gares et modes à éviter", color = Navy)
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
    Text("CO₂ et succès", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Navy)
    SwitchRow("Compter en litres de prout (unité ludique)", s.cowUnit, vm::setCowUnit)
    SwitchRow("Notification à chaque succès", s.achievementNotif, vm::setAchievementNotif)
    SwitchRow("Bilan du soir en notification", s.evening, vm::setEvening)
    if (s.evening) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(19, 20, 21, 22).forEach { h ->
                FilterChip(selected = s.eveningHour == h, onClick = { vm.setEveningHour(h) }, label = { Text("$h h") })
            }
        }
    }
}
