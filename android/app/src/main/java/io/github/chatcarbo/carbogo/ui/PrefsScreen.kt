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
import io.github.chatcarbo.carbogo.PARIS
import io.github.chatcarbo.carbogo.PlannerState
import io.github.chatcarbo.carbogo.PlannerViewModel
import kotlin.math.roundToInt

/** Réglages : horaires de la semaine (paquet publié chaque lundi, téléchargé par l'app). */
@Composable
private fun OfflineMapPrefs(s: PlannerState, vm: PlannerViewModel) {
    LaunchedEffect(Unit) { vm.loadOfflineMapSizes() }
    Text("Cartes hors ligne", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Navy)
    Hint("Choisissez les régions dont la carte doit s'afficher sans réseau. Le téléchargement commence tout de suite, en Wi-Fi ou en réseau mobile.")
    s.offlineZones.forEach { z ->
        Row(
            Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable { vm.setOfflineMap(z.zone, !z.on) },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(checked = z.on, onCheckedChange = null, colors = CheckboxDefaults.colors(checkedColor = Forest), modifier = Modifier.padding(horizontal = 10.dp))
            Column(Modifier.weight(1f)) {
                Text(z.zone.label + (z.size?.let { " · ${it / 1_000_000} Mo" } ?: ""), fontSize = 14.sp, color = Ink)
                Hint(z.zone.covers)
                listOfNotNull(
                    z.version?.takeIf { it.length == 8 }?.let { v -> "Carte du ${v.substring(6, 8)}/${v.substring(4, 6)}/${v.substring(0, 4)}" },
                    z.progress?.let { "Téléchargement : $it %" } ?: z.note,
                ).takeIf { it.isNotEmpty() }?.let { Hint(it.joinToString(" · ")) }
                z.progress?.let { pct ->
                    androidx.compose.material3.LinearProgressIndicator(progress = { pct / 100f }, color = Forest, modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp))
                }
            }
        }
    }
    if (s.offlineZones.any { it.on } && s.offlineZones.none { it.busy }) {
        OutlinedButton(onClick = { vm.checkOfflineMaps(force = true) }) { Text("Vérifier maintenant", color = Navy) }
    }
    Hint(
        "Dès qu'une carte est installée, plus aucune tuile n'est demandée en ligne : hors des régions choisies, le fond reste vide. " +
            "Les cartes sont mises à jour une fois par mois (vérifiées chaque semaine, en Wi-Fi sauf si le réseau mobile est autorisé pour les horaires). " +
            "Décocher une région supprime sa carte du téléphone.",
    )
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
            onClick = { exporter.launch(io.github.chatcarbo.carbogo.Backup.fileName(java.time.LocalDate.now(io.github.chatcarbo.carbogo.PARIS))) },
            enabled = !s.loading,
        ) { Text("Exporter", color = Navy) }
        OutlinedButton(
            onClick = { importer.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) },
            enabled = !s.loading,
        ) { Text("Importer", color = Navy) }
    }
    s.backupNote?.let { Hint(it) }
}

/** Réglages : régions ajoutées à l'Île-de-France. */
@Composable
private fun RegionPrefs(s: PlannerState, vm: PlannerViewModel) {
    Text("Régions", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Navy)
    Hint("Ajoutez les trains et les cars autour de l'Île-de-France. Tout reste calculé sur le téléphone, sans réseau.")
    s.regions.forEach { r ->
        val enabled = !r.locked && !s.dataBusy && !s.following
        Row(
            Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(enabled = enabled) { vm.setRegion(r.id, !r.on) },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(checked = r.on, onCheckedChange = null, enabled = enabled, colors = CheckboxDefaults.colors(checkedColor = Forest), modifier = Modifier.padding(horizontal = 10.dp))
            Column(Modifier.weight(1f)) {
                Text(r.name, fontSize = 14.sp, color = Ink)
                val size = if (r.size < 10_000_000) "%.1f".format(java.util.Locale.FRANCE, maxOf(r.size / 1e6, 0.1)) else "${(r.size + 500_000) / 1_000_000}"
                Hint("$size Mo · jusqu'au ${frenchDate(r.lastDay)}")
            }
        }
    }
    if (s.dataBusy) androidx.compose.material3.LinearProgressIndicator(color = Forest, modifier = Modifier.fillMaxWidth())
    if (s.following) Hint("Le choix des régions attend la fin du trajet en cours.")
    if (s.lines.values.any { it.mode == io.github.chatcarbo.carbogo.MODE_TGV }) {
        SwitchRow("Proposer les TGV et OUIGO", s.tgv, vm::setTgv)
        Hint("Dans toute la France, sur réservation : CarboGO ne connaît ni les prix ni les places restantes.")
    }
    if (s.lines.values.any { it.school }) SwitchRow("Proposer les cars scolaires", s.schoolLines, vm::setSchoolLines)
    if (s.regions.any { it.on && !it.locked }) {
        Hint("Retirer une région retire aussi ses gares de vos favoris. Hors Île-de-France, les horaires sont théoriques : ni temps réel ni info trafic.")
    }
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
    Hint("Mis à jour automatiquement chaque semaine, sans nouvelle version de l'app : un nouveau paquet est publié le lundi et le téléphone le télécharge (environ 10 Mo).")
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
        val t = java.time.Instant.ofEpochMilli(s.dataCheckedAt).atZone(io.github.chatcarbo.carbogo.PARIS)
        "Dernière vérification : " + frenchDate(t.toLocalDate()) + " à " + t.format(java.time.format.DateTimeFormatter.ofPattern("H'h'mm"))
    } else {
        null
    }
    listOfNotNull(s.dataNote, checked).forEach { Hint(it) }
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
    OutlinedButton(onClick = { vm.open(io.github.chatcarbo.carbogo.Screen.SETTINGS) }, modifier = Modifier.fillMaxWidth()) {
        Text(if (s.avoidCount > 0) "Lignes, gares et modes à éviter (${s.avoidCount})" else "Lignes, gares et modes à éviter", color = Navy)
    }
    if (s.regions.size > 1) {
        HorizontalDivider(color = Hairline, modifier = Modifier.padding(vertical = 8.dp))
        RegionPrefs(s, vm)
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

/** Onglet « À propos » : contact par GitHub, version, sources et licences. */
@Composable
private fun AboutTab(s: PlannerState) {
    val context = LocalContext.current
    fun open(url: String) {
        runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))) }
    }
    Text("CarboGO", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Navy)
    Hint("Vos trajets en Île-de-France, CO₂ économisé. Version ${io.github.chatcarbo.carbogo.BuildConfig.VERSION_NAME}, logiciel libre (AGPL-3.0), développé par ChatCarbo.")
    Button(onClick = { open(GITHUB_ISSUES) }, colors = ButtonDefaults.buttonColors(containerColor = Forest), modifier = Modifier.fillMaxWidth()) {
        Text("M'écrire / signaler un problème")
    }
    Hint("Ouvre la page des tickets du projet sur GitHub (compte GitHub gratuit nécessaire pour écrire).")
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedButton(onClick = { open(GITHUB_REPO) }) { Text("Code source", color = Navy) }
        OutlinedButton(onClick = { open(GITHUB_PROFILE) }) { Text("ChatCarbo sur GitHub", color = Navy) }
    }
    OutlinedButton(onClick = { open(PRIVACY_POLICY) }) { Text("Règles de confidentialité", color = Navy) }
    HorizontalDivider(color = Hairline, modifier = Modifier.padding(vertical = 8.dp))
    Text("Sources et licences", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Navy)
    Hint("CO₂ : facteurs ADEME (Base Empreinte) et équivalents Impact CO₂ (ADEME, Licence Ouverte Etalab), données du 14/12/2026.")
    Hint(
        "1 litre de prout de vache = ${s.fartLitre.roundToInt()} g de CO₂e, par convention de jeu : le prout compte comme du méthane pur " +
            "(0,668 g de méthane par litre à 20 °C × PRG100 27,0, GIEC AR6). Aucune source ne mesure le volume d'un pet de vache. " +
            "Les seuils des succès sont aussi des choix de jeu.",
    )
    LicenceMobilitesHint("Temps réel et info trafic", "PRIM, Île-de-France Mobilités", IDFM_PRIM)
    LicenceMobilitesHint(
        "Horaires",
        "Réseau urbain et interurbain d'Île-de-France Mobilités",
        IDFM_TIMETABLES,
        s.dataVersion?.let { " · version $it" } ?: "",
    )
    s.attribution.drop(1).takeIf { it.isNotEmpty() }?.let { Hint("Horaires des régions, via transport.data.gouv.fr : ${it.joinToString(" ; ")}.") }
    Hint(
        "Affluence estimée : validations sur le réseau ferré publiées par Île-de-France Mobilités (licences ODbL et ouverte Etalab)" +
            (s.crowdPeriod?.let { p -> " · comptages du ${p.replace("/", " au ")}" } ?: "") +
            ". Ce sont les entrées en gare, moyennées par heure (semaine hors vacances, samedi, dimanche et fêtes), pas l'occupation des trains. " +
            "Le conseil de placement compare la position des quais de la correspondance ; il ne connaît pas les sorties.",
    )
    Hint("Badge « forfait Navigo » : d'après les zones tarifaires du GTFS d'Île-de-France Mobilités. Il ne remplace pas la grille tarifaire officielle.")
    Hint("Fond de carte : OpenFreeMap, © contributeurs OpenStreetMap")
    Hint("Cartes hors ligne : © contributeurs OpenStreetMap (ODbL), schéma OpenMapTiles, tuiles construites avec Planetiler, style Liberty d'OpenFreeMap.")
    Hint("Recherche d'adresses : Géoplateforme de l'IGN (Base Adresse Nationale). Seul le texte saisi est envoyé.")
    Hint("Chemins à pied : service d'itinéraire de la Géoplateforme de l'IGN. Seuls les points de début et de fin de chaque marche sont envoyés ; les 200 derniers chemins restent en cache sur le téléphone.")
    Hint("Aucune statistique, aucun compte : favoris, réglages, compteur de CO₂ et succès restent sur ce téléphone, sauf dans le fichier que vous exportez vous-même.")
}

private const val GITHUB_REPO = "https://github.com/ChatCarbo/CarboGO"
private const val GITHUB_ISSUES = "https://github.com/ChatCarbo/CarboGO/issues"
private const val PRIVACY_POLICY = "$GITHUB_REPO/blob/main/docs/CONFIDENTIALITE.md"
private const val GITHUB_PROFILE = "https://github.com/ChatCarbo"
