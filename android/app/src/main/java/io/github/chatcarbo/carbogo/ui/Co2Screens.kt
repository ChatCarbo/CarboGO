package io.github.chatcarbo.carbogo.ui

import androidx.compose.foundation.background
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
                    Co2Figure("Cette semaine", st.week, Modifier.weight(1f))
                    Co2Figure("Ce mois", st.month, Modifier.weight(1f))
                    Co2Figure("Depuis le début", st.total, Modifier.weight(1f))
                }
                if (st.month > 0) Text("Ce mois-ci : ${Co2Equivalent.forTrip(st.month)}", fontSize = 13.sp, color = Co2Green)
            }
        }
    }
}

@Composable
private fun Co2Figure(label: String, grams: Int, modifier: Modifier) {
    Column(modifier) {
        Text(label, fontSize = 12.sp, color = Co2Green, maxLines = 1)
        Text(formatCo2(grams), fontSize = 19.sp, fontWeight = FontWeight.Bold, color = Ink, maxLines = 1)
    }
}

/** Écran « Mon CO₂ » : bilan par mois et par an, tout calculé sur le téléphone. */
@Composable
fun Co2Screen(s: PlannerState, vm: PlannerViewModel) {
    val st = s.co2
    var confirmReset by remember { mutableStateOf(false) }
    val today = LocalDate.now(PARIS)
    Surface(color = Color.White, modifier = Modifier.fillMaxSize()) {
        Column(
            Modifier.statusBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { vm.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Retour", tint = Navy) }
                Text("Mon CO₂", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Navy)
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
    Column(modifier.background(Mist, RoundedCornerShape(14.dp)).padding(12.dp)) {
        Text(label, fontSize = 12.sp, color = Muted)
        Spacer(Modifier.size(2.dp))
        Text(value, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Ink)
    }
}
