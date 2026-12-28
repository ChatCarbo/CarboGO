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
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Réglages : carte gardée sur le téléphone, autour de soi et par régions entières. */
@Composable
private fun OfflineMapPrefs(s: PlannerState, vm: PlannerViewModel) {
    SwitchRow("Garder la carte autour de moi", s.offlineOn, vm::setOfflineMap)
    if (s.offlineOn) {
        Hint(
            "La carte autour de ta position, de tes favoris et des trajets que tu ouvres se télécharge toute seule, " +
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

/** Réglages : allure de marche. */
@Composable
private fun WalkPrefs(s: PlannerState, vm: PlannerViewModel) {
    Row(Modifier.fillMaxWidth().background(Mist, RoundedCornerShape(18.dp)).padding(3.dp)) {
        WalkPace.entries.forEach { p -> Segment(p.label, p == s.walkPace, Modifier.weight(1f)) { vm.setWalkPace(p) } }
    }
    Hint("Pour rejoindre un arrêt, changer de ligne ou aller à pied. Lente te laisse plus de temps dans les correspondances.")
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
        "Guidage",
        if (ignoring) "Alertes reçues même écran éteint" else "Peut s'arrêter écran éteint",
        CarboIcons.Flag,
        if (ignoring) Muted else WarnText,
    ) {
        if (ignoring) {
            Hint("CarboGO n'est pas limité par l'optimisation de batterie : « Descends à la prochaine » arrive aussi téléphone dans la poche.")
        } else {
            Hint("Certains téléphones coupent le guidage quand l'écran est éteint. Il ne tourne que pendant « Y aller ».")
            if (BuildConfig.PLAY) Hint("Dans la liste qui s'ouvre, affiche toutes les applications, puis choisis CarboGO.")
            OutlinedButton(onClick = { Battery.request(context) }) { Text("Ne plus limiter CarboGO", color = Navy) }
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
        "Un fichier avec tes favoris, éléments à éviter, réglages, CO₂, succès et gares visitées, pour changer de téléphone. " +
            "L'import n'efface rien. La clé PRIM n'est jamais exportée, et rien ne quitte le téléphone sans toi.",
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
    if (s.dataStart != null && s.dataLast != null) {
        Text("Du ${frenchDate(s.dataStart)} au ${frenchDate(s.dataLast)}", fontSize = 14.sp, color = Ink)
    }
    Hint("Mis à jour chaque semaine, sans nouvelle version de l'app (quelques Mo).")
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
        val t = java.time.Instant.ofEpochMilli(s.dataCheckedAt).atZone(LOCAL_ZONE)
        "Dernière vérification : " + frenchDate(t.toLocalDate()) + " à " + t.format(java.time.format.DateTimeFormatter.ofPattern("H'h'mm"))
    } else {
        null
    }
    listOfNotNull(s.dataNote, checked).forEach { Hint(it) }
    HorizontalDivider(color = Hairline, modifier = Modifier.padding(vertical = 4.dp))
    Text("Régions", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Ink)
    if (s.regions.isNotEmpty()) Text(s.regions.joinToString(", "), fontSize = 14.sp, color = Ink)
    Hint(
        "Une région s'ajoute toute seule dès qu'un trajet, un favori ou ta position y mène (5 Mo au plus, 11 Mo pour l'Île-de-France). " +
            "GitHub, qui l'héberge, voit laquelle, jamais ta position ni ton trajet. Les trains de toute la France sont toujours là.",
    )
    HorizontalDivider(color = Hairline, modifier = Modifier.padding(vertical = 4.dp))
    Text("Fiabilité", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Ink)
    Hint(
        "Vérifiés par un vrai trajet : " + NetworkTrust.names(NetworkTrust.allVerified(s)).ifEmpty { "aucun réseau pour l'instant" } + "." +
            (s.compared.takeIf { it.isNotEmpty() }?.let { v -> " Comparés au calculateur officiel : ${NetworkTrust.names(NetworkTrust.days(v))}." } ?: "") +
            " Les autres reprennent les horaires publiés par le réseau, sans contrôle à bord. Une erreur ? Ouvre le trajet, puis « Signaler une erreur ».",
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

/** Une carte par thème, fermée, avec son état en une ligne : comme « À propos » (retour du 27/12). */
@Composable
private fun SettingsTab(s: PlannerState, vm: PlannerViewModel) {
    LinkCard("À éviter", avoidSummary(s), CarboIcons.Clear) { vm.open(Screen.SETTINGS) }
    FoldCard("Marche", "${s.walkPace.label}, ${s.walkPace.speed}", CarboIcons.Walk) { WalkPrefs(s, vm) }
    FoldCard("Temps réel", liveSummary(s), CarboIcons.Timer) { RealtimePrefs(s, vm) }
    FoldCard("Météo", if (s.rainOn) "Pluie signalée sur les trajets" else "Coupée", CarboIcons.Rain) {
        SwitchRow("Signaler la pluie probable", s.rainOn, vm::setRain)
        Hint("Pour les parties à pied et à vélo, aujourd'hui et demain. Rien ne s'affiche s'il ne doit pas pleuvoir.")
        Hint("Open-Meteo reçoit le secteur du trajet, à environ 10 km près : ni ta position précise, ni le trajet.")
    }
    FoldCard("Vélib et Vélo'v", bikeSummary(s.bikeKind), CarboIcons.Bike) {
        Row(Modifier.fillMaxWidth().background(Mist, RoundedCornerShape(18.dp)).padding(3.dp)) {
            BikeKind.entries.forEach { k -> Segment(k.label, s.bikeKind == k, Modifier.weight(1f)) { vm.setBikeKind(k) } }
        }
        Hint(
            when (s.bikeKind) {
                BikeKind.ANY -> "Un vélo mécanique s'il en reste, sinon un électrique."
                BikeKind.MECHANICAL -> "Seulement les stations qui ont un vélo mécanique."
                BikeKind.ELECTRIC -> "Seulement les stations qui ont un vélo électrique, un peu plus rapide. Il peut coûter plus cher, selon ton abonnement."
            },
        )
    }
    FoldCard("Horaires", dataSummary(s), CarboIcons.Bus) { DataPrefs(s, vm) }
    FoldCard("Carte hors ligne", mapSummary(s), CarboIcons.Map) { OfflineMapPrefs(s, vm) }
    GuideCard()
    FoldCard("CO₂", if (s.cowUnit) "En litres de prout" else "En grammes et kilos", CarboIcons.Leaf) {
        SwitchRow("Compter en litres de prout (unité ludique)", s.cowUnit, vm::setCowUnit)
        // Les succès vont avec l'unité ludique.
        if (s.cowUnit) SwitchRow("Notification à chaque succès", s.achievementNotif, vm::setAchievementNotif)
    }
    FoldCard("Sauvegarde", "Exporter ou importer tes données", CarboIcons.Share) { BackupPrefs(s, vm) }
    if (BuildConfig.ESSAI) FoldCard("Mesures", "Version d'essai seulement", CarboIcons.Tune) { MeasuresPrefs(s, vm) }
}

internal fun bikeSummary(kind: BikeKind): String = when (kind) {
    BikeKind.ANY -> "Mécanique ou électrique"
    BikeKind.MECHANICAL -> "Vélo mécanique seulement"
    BikeKind.ELECTRIC -> "Vélo électrique seulement"
}

internal fun avoidSummary(s: PlannerState): String = when (s.avoidCount) {
    0 -> "Lignes, gares ou modes : aucun"
    1 -> "1 ligne, gare ou mode évité"
    else -> "${s.avoidCount} lignes, gares ou modes évités"
}

internal fun liveSummary(s: PlannerState): String {
    val idfm = s.personalKey || s.relayConfigured
    return when {
        idfm && s.regionalLive -> "Activé partout"
        idfm -> "Île-de-France seulement"
        s.regionalLive -> "Hors Île-de-France seulement"
        else -> "Coupé"
    } + if (s.personalKey) ", avec ta clé PRIM" else ""
}

internal fun dataSummary(s: PlannerState): String = when {
    s.dataPending -> "Nouveaux horaires à installer"
    s.dataLast != null -> "Valables jusqu'au ${frenchDate(s.dataLast)}"
    else -> "Dates inconnues"
}

internal fun mapSummary(s: PlannerState): String {
    val kept = listOfNotNull(
        "autour de moi".takeIf { s.offlineOn },
        s.mapChosen.size.takeIf { it > 0 }?.let { if (it == 1) "1 région" else "$it régions" },
    )
    val size = s.offlineBytes.takeIf { it > 0 }?.let { " · ${(it + 500_000) / 1_000_000} Mo" } ?: ""
    return if (kept.isEmpty()) "Aucune, carte avec du réseau seulement" else kept.joinToString(" et ").replaceFirstChar { it.uppercase() } + size
}
