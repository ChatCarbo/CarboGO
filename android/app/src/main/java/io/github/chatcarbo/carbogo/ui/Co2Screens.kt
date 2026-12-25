package io.github.chatcarbo.carbogo.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.chatcarbo.carbogo.Co2Equivalent
import io.github.chatcarbo.carbogo.PARIS
import io.github.chatcarbo.carbogo.PlannerState
import io.github.chatcarbo.carbogo.PlannerViewModel
import io.github.chatcarbo.carbogo.formatCo2
import io.github.chatcarbo.carbogo.formatPets
import io.github.chatcarbo.carbogo.formatLitres
import io.github.chatcarbo.carbogo.AchievementState
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.animation.core.animateFloat
import androidx.compose.ui.graphics.graphicsLayer
import io.github.chatcarbo.carbogo.monthName
import io.github.chatcarbo.carbogo.monthShort
import java.time.LocalDate

/** Carte de l'accueil : semaine, mois, depuis le début ; un appui ouvre « Mon CO₂ ». */
@Composable
fun Co2HomeCard(s: PlannerState, vm: PlannerViewModel) {
    val st = s.co2
    Surface(onClick = vm::openCo2, shape = RoundedCornerShape(18.dp), color = Co2Soft, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("CO₂ économisé", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Co2Green, modifier = Modifier.weight(1f))
                Text("Voir le bilan ›", fontSize = 13.sp, color = Co2Green)
            }
            if (st == null || st.isEmpty) {
                Text("Suivez un trajet avec « Y aller » : le CO₂ économisé par rapport à la voiture s'ajoutera ici.", fontSize = 13.sp, color = Co2Green)
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Co2Figure("Cette semaine", st.week, s, Modifier.weight(1f))
                    Co2Figure("Ce mois", st.month, s, Modifier.weight(1f))
                    Co2Figure("Depuis le début", st.total, s, Modifier.weight(1f))
                }
                if (st.month > 0) Text("Ce mois-ci : ${Co2Equivalent.forTrip(st.month)}", fontSize = 13.sp, color = Co2Green)
            }
        }
    }
}

@Composable
private fun Co2Figure(label: String, grams: Int, s: PlannerState, modifier: Modifier) {
    Column(modifier) {
        Text(label, fontSize = 12.sp, color = Co2Green, maxLines = 1)
        if (s.cowUnit) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CowIcon(16.dp)
                Spacer(Modifier.width(3.dp))
                Text(formatPets(grams, s.fartLitre), fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Ink, maxLines = 1)
            }
        } else {
            Text(formatCo2(grams), fontSize = 19.sp, fontWeight = FontWeight.Bold, color = Ink, maxLines = 1)
        }
    }
}

/** Écran « Mon CO₂ » : bilan par mois et par an, tout calculé sur le téléphone. */
@Composable
fun Co2Screen(s: PlannerState, vm: PlannerViewModel) {
    val st = s.co2
    var confirmReset by remember { mutableStateOf(false) }
    val today = LocalDate.now(PARIS)
    Surface(color = Meadow, modifier = Modifier.fillMaxSize()) {
        Column(
            Modifier.statusBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { vm.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Retour", tint = Navy) }
                Text("Mon CO₂", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Navy)
            }
            // Accès au compteur du jour et aux succès.
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                LinkTile(
                    if (s.cowUnit) "Compteur de prout" else "Bilan du jour",
                    if (s.cowUnit) "Bilan du jour" else "CO₂ évité",
                    Modifier.weight(1f),
                    { UnitIcon(s.cowUnit, 30.dp) },
                    vm::openPets,
                )
                LinkTile(
                    "Succès",
                    "${s.achievements.count { it.unlocked != null }} sur ${s.achievements.size.coerceAtLeast(6)}",
                    Modifier.weight(1f),
                    { Icon(CarboIcons.Trophy, null, tint = Forest, modifier = Modifier.size(22.dp)) },
                    vm::openAchievements,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = !s.co2YearView, onClick = { vm.setCo2YearView(false) }, label = { Text("Mois") })
                FilterChip(selected = s.co2YearView, onClick = { vm.setCo2YearView(true) }, label = { Text("Année") })
            }
            if (st == null || st.isEmpty) {
                Hint("Aucun trajet suivi pour l'instant. Choisissez un trajet puis « Y aller » : à l'arrivée, le CO₂ économisé par rapport à la voiture s'ajoute ici.")
            } else if (!s.co2YearView) {
                Column {
                    Text("${monthName(today.monthValue).replaceFirstChar { it.uppercase() }} ${today.year}", fontSize = 13.sp, color = Muted)
                    Text(formatCo2(st.month), fontSize = 32.sp, fontWeight = FontWeight.Bold, color = Co2Green)
                    if (st.month > 0) Text("soit ${Co2Equivalent.forTotal(st.month)}", fontSize = 13.sp, color = Muted)
                    if (s.cowUnit && st.month > 0) CowLine(st.month, s)
                }
                MonthChart(st.last12.map { it.grams }, st.last12.map { monthShort(it.month) })
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StatTile("Meilleur mois", st.bestMonth?.let { "${monthName(it.month).replaceFirstChar { c -> c.uppercase() }} · ${formatCo2(it.grams)}" } ?: "—", Modifier.weight(1f))
                    StatTile("Régularité", "${st.streakWeeks} semaine${if (st.streakWeeks > 1) "s" else ""}", Modifier.weight(1f))
                }
                if (st.ranking.isNotEmpty()) {
                    SectionTitle("Classement des mois")
                    st.ranking.forEachIndexed { i, m ->
                        Row {
                            Text("${i + 1}. ${monthName(m.month).replaceFirstChar { it.uppercase() }} ${m.year}", fontSize = 14.sp, color = Ink, modifier = Modifier.weight(1f))
                            Text(formatCo2(m.grams), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Ink)
                        }
                    }
                }
            } else {
                val current = st.years.firstOrNull { it.first == today.year }?.second ?: 0
                val previous = st.years.firstOrNull { it.first == today.year - 1 }?.second
                Column {
                    Text("Année ${today.year}", fontSize = 13.sp, color = Muted)
                    Text(formatCo2(current), fontSize = 32.sp, fontWeight = FontWeight.Bold, color = Co2Green)
                    if (current > 0) Text("soit ${Co2Equivalent.forTotal(current)}", fontSize = 13.sp, color = Muted)
                    if (s.cowUnit && current > 0) CowLine(current, s)
                    if (previous != null && previous > 0) {
                        val pct = ((current - previous) * 100.0 / previous).toInt()
                        Text("${if (pct >= 0) "+" else "−"} ${kotlin.math.abs(pct)} % par rapport à ${today.year - 1}", fontSize = 13.sp, color = Ink)
                    }
                }
                MonthChart(st.years.map { it.second }, st.years.map { it.first.toString() })
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StatTile("Depuis le début", formatCo2(st.total), Modifier.weight(1f))
                    StatTile("Équivalent", Co2Equivalent.forTrip(st.total), Modifier.weight(1f))
                }
            }
            Hint("Tout est calculé et gardé sur ce téléphone, rien n'est envoyé. Seuls les trajets suivis jusqu'à l'arrivée sont comptés. Estimations : facteurs ADEME (Base Empreinte, via Impact CO₂).")
            if (st != null && !st.isEmpty) {
                TextButton(onClick = { confirmReset = true }) { Text("Remettre à zéro", color = Color(0xFFB3261E)) }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            title = { Text("Remettre le compteur à zéro ?") },
            text = { Text("Tout l'historique du CO₂ économisé sera effacé de ce téléphone.") },
            confirmButton = { TextButton(onClick = { vm.resetCo2(); confirmReset = false }) { Text("Effacer") } },
            dismissButton = { TextButton(onClick = { confirmReset = false }) { Text("Annuler") } },
        )
    }
}

/** Histogramme simple : la dernière barre (période en cours) est mise en avant. */
@Composable
private fun MonthChart(values: List<Int>, labels: List<String>) {
    val max = (values.maxOrNull() ?: 0).coerceAtLeast(1)
    Column {
        Row(
            Modifier.fillMaxWidth().height(150.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            values.forEachIndexed { i, v ->
                Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.BottomCenter) {
                    val f = (v.toFloat() / max).coerceAtLeast(if (v > 0) 0.03f else 0f)
                    if (f > 0f) {
                        Box(
                            Modifier.fillMaxWidth().fillMaxHeight(f)
                                .background(if (i == values.lastIndex) Co2Green else Color(0xFFB9DEC0), RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp)),
                        )
                    }
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Hairline))
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            labels.forEachIndexed { i, l ->
                // Une étiquette sur deux quand il y a beaucoup de barres.
                Text(
                    if (labels.size > 6 && i % 2 == 1) "" else l,
                    fontSize = 10.sp,
                    color = Muted,
                    maxLines = 1,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun StatTile(label: String, value: String, modifier: Modifier) {
    Column(modifier.background(Color.White, RoundedCornerShape(14.dp)).border(1.dp, Hairline, RoundedCornerShape(14.dp)).padding(12.dp)) {
        Text(label, fontSize = 12.sp, color = Muted)
        Spacer(Modifier.size(2.dp))
        Text(value, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Ink)
    }
}

@Composable
private fun LinkTile(title: String, sub: String, modifier: Modifier, icon: @Composable () -> Unit, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = Color.White,
        modifier = modifier.border(1.dp, Hairline, RoundedCornerShape(14.dp)),
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            icon()
            Spacer(Modifier.width(8.dp))
            Column {
                Text(title, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Ink, maxLines = 1)
                Text(sub, fontSize = 12.sp, color = Muted, maxLines = 1)
            }
        }
    }
}

@Composable
private fun ScreenHeader(title: String, vm: PlannerViewModel) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { vm.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Retour", tint = Navy) }
        Text(title, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Navy)
    }
}

/** Écran « Compteur de prout » : le bilan du jour, en litres de prout ou en kg selon le réglage. */
@Composable
fun PetsScreen(s: PlannerState, vm: PlannerViewModel) {
    val day = s.today
    Surface(color = Meadow, modifier = Modifier.fillMaxSize()) {
        Column(
            Modifier.statusBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            ScreenHeader(if (s.cowUnit) "Compteur de prout" else "Bilan du jour", vm)
            if (s.cowUnit) ProutHero(day?.savedG ?: 0, s)
            if (day == null || day.trips.isEmpty()) {
                Hint("Aucun trajet suivi aujourd'hui. Choisissez un trajet puis « Y aller » : à l'arrivée, il s'ajoute à ce bilan.")
            } else {
                Text("Aujourd'hui · ${day.trips.size} trajet${if (day.trips.size > 1) "s" else ""} suivi${if (day.trips.size > 1) "s" else ""}", fontSize = 13.sp, color = Muted)
                Column(
                    Modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(16.dp)).border(1.dp, Hairline, RoundedCornerShape(16.dp)).padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    val max = maxOf(day.tripG, day.carG)
                    Co2Bar("Vous", day.tripG, max, Forest, s)
                    Co2Bar("En voiture", day.carG, max, Muted, s)
                    if (s.cowUnit) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CowIcon(22.dp)
                            Spacer(Modifier.width(6.dp))
                            Text("${formatPets(day.savedG, s.fartLitre)} évités aujourd'hui", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = Co2Green)
                        }
                        Text("soit environ ${formatCo2(day.savedG)} de CO₂ · ${Co2Equivalent.forTrip(day.savedG)}", fontSize = 13.sp, color = Muted)
                    } else {
                        Text("${formatCo2(day.savedG)} de CO₂ évités aujourd'hui", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = Co2Green)
                        Text("soit ${Co2Equivalent.forTrip(day.savedG)}", fontSize = 13.sp, color = Muted)
                    }
                }
                SectionTitle("Trajets du jour")
                day.trips.forEach { t ->
                    Row(
                        Modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(12.dp)).border(1.dp, Hairline, RoundedCornerShape(12.dp)).padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(if (t.lines.isEmpty()) "À pied" else t.lines.joinToString(" · "), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Navy, maxLines = 1)
                            Text(t.label, fontSize = 13.sp, color = Ink, maxLines = 1)
                        }
                        Spacer(Modifier.width(8.dp))
                        if (s.cowUnit) {
                            Text("− ${formatLitres(t.savedG, s.fartLitre)}", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Co2Green)
                            Spacer(Modifier.width(4.dp))
                            CowIcon(16.dp)
                        } else {
                            Text("− ${formatCo2(t.savedG)}", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Co2Green)
                        }
                    }
                }
            }
            s.justUnlocked.forEach { a -> AchievementBanner(a, vm) }
            Hint(
                if (s.evening) "Le bilan s'affiche aussi le soir à ${s.eveningHour} h, dans une notification (désactivable dans les réglages)."
                else "Bilan du soir désactivé (réglages).",
            )
            Spacer(Modifier.height(24.dp))
        }
    }
}

/** Écran « Succès » : nombre obtenu, succès débloqués avec leur date, les autres grisés avec leur avancement. */
@Composable
fun AchievementsScreen(s: PlannerState, vm: PlannerViewModel) {
    val list = s.achievements
    Surface(color = Meadow, modifier = Modifier.fillMaxSize()) {
        Column(
            Modifier.statusBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ScreenHeader("Succès", vm)
            Text("${list.count { it.unlocked != null }} sur ${list.size}", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Co2Green)
            list.forEach { AchievementRow(it, s.cowUnit) }
            Hint("Les succès sont calculés et gardés sur ce téléphone, sans classement entre utilisateurs. Les seuils sont des choix de jeu.")
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun AchievementRow(a: AchievementState, cowUnit: Boolean) {
    val done = a.unlocked != null
    val today = LocalDate.now(PARIS)
    Row(
        Modifier.fillMaxWidth()
            .background(if (done) Color.White else Color(0xFFF1F3F1), RoundedCornerShape(14.dp))
            .border(1.dp, if (done) Forest else Hairline, RoundedCornerShape(14.dp))
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(40.dp).background(if (done) Co2Soft else Color(0xFFE4E7E4), RoundedCornerShape(20.dp)),
            contentAlignment = Alignment.Center,
        ) {
            if (done) UnitIcon(cowUnit, 32.dp) else Icon(CarboIcons.Trophy, null, tint = Muted, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(a.achievement.title, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = if (done) Ink else Muted)
            Text(a.achievement.condition, fontSize = 12.sp, color = Muted)
            if (done) {
                val d = a.unlocked!!
                Text(
                    if (d == today) "Débloqué aujourd'hui" else "Débloqué le %02d/%02d/%d".format(d.dayOfMonth, d.monthValue, d.year),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Co2Green,
                )
            } else {
                LinearProgressIndicator(
                    progress = { a.progress },
                    color = Forest,
                    trackColor = Hairline,
                    modifier = Modifier.fillMaxWidth().height(6.dp),
                )
                Text(a.progressText, fontSize = 12.sp, color = Muted)
            }
        }
    }
}

@Composable
private fun CowLine(grams: Int, s: PlannerState) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        CowIcon(16.dp)
        Spacer(Modifier.width(4.dp))
        Text("${formatPets(grams, s.fartLitre)} évités", fontSize = 13.sp, color = Co2Green)
    }
}

/**
 * En-tête « funky » du compteur : la vache de ChatCarbo lâche son nuage
 * (« Prout ! »), avec un petit balancement, et le volume évité du jour en grand.
 */
@Composable
private fun ProutHero(savedG: Int, s: PlannerState) {
    val t = androidx.compose.animation.core.rememberInfiniteTransition(label = "prout")
    val tilt = t.animateFloat(
        initialValue = -3f,
        targetValue = 3f,
        animationSpec = androidx.compose.animation.core.infiniteRepeatable(
            androidx.compose.animation.core.tween(900),
            androidx.compose.animation.core.RepeatMode.Reverse,
        ),
        label = "vache",
    ).value
    Row(
        Modifier.fillMaxWidth()
            .background(androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(Co2Soft, Color(0xFFFFF4E0))), RoundedCornerShape(22.dp))
            .border(1.dp, Hairline, RoundedCornerShape(22.dp))
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        androidx.compose.foundation.Image(
            painter = androidx.compose.ui.res.painterResource(io.github.chatcarbo.carbogo.R.drawable.vache_prout),
            contentDescription = "Vache qui pète",
            modifier = Modifier.width(150.dp).graphicsLayer {
                rotationZ = tilt
                transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 1f)
            },
        )
        Spacer(Modifier.width(10.dp))
        Column {
            Text(formatLitres(savedG, s.fartLitre), fontSize = 34.sp, fontWeight = FontWeight.ExtraBold, color = Co2Green)
            Text("de prout évités aujourd'hui", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Ink)
            Text("La vache garde ses gaz quand vous laissez la voiture.", fontSize = 12.sp, color = Muted)
        }
    }
}
