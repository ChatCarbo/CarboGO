package io.github.chatcarbo.carbogo.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import io.github.chatcarbo.carbogo.Lang
import io.github.chatcarbo.carbogo.shortDate
import io.github.chatcarbo.carbogo.tr
import java.time.LocalDate

/** Carte de l'accueil : semaine, mois, depuis le début ; un appui ouvre « Mon CO₂ ». */
@Composable
fun Co2HomeCard(s: PlannerState, vm: PlannerViewModel) {
    val st = s.co2
    Surface(onClick = vm::openCo2, shape = RoundedCornerShape(18.dp), color = Co2Soft, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tr("CO₂ économisé", "CO₂ saved"), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Co2Green, modifier = Modifier.weight(1f))
                Text(tr("Voir le bilan ›", "See details ›"), fontSize = 13.sp, color = Co2Green)
            }
            if (st == null && s.loading) {
                Text("", fontSize = 13.sp, minLines = 2)
            } else if (st == null || st.isEmpty) {
                Text(tr("Suivez un trajet avec « Y aller » : le CO₂ économisé par rapport à la voiture s'ajoutera ici.", "Follow a trip with “Go”: the CO₂ saved compared with driving will be added here."), fontSize = 13.sp, color = Co2Green)
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Co2Figure(tr("Cette semaine", "This week"), st.week, s, Modifier.weight(1f))
                    Co2Figure(tr("Ce mois", "This month"), st.month, s, Modifier.weight(1f))
                    Co2Figure(tr("Depuis le début", "All time"), st.total, s, Modifier.weight(1f))
                }
                if (st.month > 0) Text(tr("Ce mois-ci : ${Co2Equivalent.forTrip(st.month)}", "This month: ${Co2Equivalent.forTrip(st.month)}"), fontSize = 13.sp, color = Co2Green)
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
                IconButton(onClick = { vm.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("Retour", "Back"), tint = Navy) }
                Text(tr("Mon CO₂", "My CO₂"), fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Navy)
            }
            // Compteur du jour et succès : seulement avec l'unité ludique (retour du 25/12).
            if (s.cowUnit) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    LinkTile(tr("Compteur de prout", "Fart counter"), tr("Bilan du jour", "Today's summary"), Modifier.weight(1f), { CowIcon(30.dp) }, vm::openPets)
                    LinkTile(
                        tr("Succès", "Achievements"),
                        tr("${s.achievements.count { it.unlocked != null }} sur ${s.achievements.size.coerceAtLeast(6)}", "${s.achievements.count { it.unlocked != null }} of ${s.achievements.size.coerceAtLeast(6)}"),
                        Modifier.weight(1f),
                        { Icon(CarboIcons.Trophy, null, tint = Forest, modifier = Modifier.size(22.dp)) },
                        vm::openAchievements,
                    )
                }
            }
            PeriodToggle(s.co2YearView, vm::setCo2YearView)
            if (st == null || st.isEmpty) {
                Hint(tr("Aucun trajet suivi pour l'instant. Choisissez un trajet puis « Y aller » : à l'arrivée, le CO₂ économisé par rapport à la voiture s'ajoute ici.", "No trip followed yet. Choose a trip, then “Go”: when you arrive, the CO₂ saved compared with driving is added here."))
            } else if (!s.co2YearView) {
                Co2Total(tr("Économisé en ${monthName(today.monthValue)} ${today.year}", "Saved in ${monthName(today.monthValue)} ${today.year}"), st.month, s)
                SavedChart(tr("par mois", "per month"), st.last12.map { it.grams }, st.last12.map { monthName(it.month).take(1).uppercase() }, st.last12.map { "${monthName(it.month)} ${it.year}" })
                if (s.cowUnit) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StatTile(tr("Meilleur mois", "Best month"), st.bestMonth?.let { "${monthName(it.month).replaceFirstChar { c -> c.uppercase() }} · ${formatCo2(it.grams)}" } ?: "—", Modifier.weight(1f))
                    StatTile(tr("Régularité", "Streak"), tr("${st.streakWeeks} semaine${if (st.streakWeeks > 1) "s" else ""}", "${st.streakWeeks} week${if (st.streakWeeks == 1) "" else "s"}"), Modifier.weight(1f))
                }
                if (s.cowUnit && st.ranking.isNotEmpty()) {
                    SectionTitle(tr("Classement des mois", "Best months"))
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
                Co2Total(tr("Économisé en ${today.year}", "Saved in ${today.year}"), current, s) {
                    if (previous != null && previous > 0) {
                        val pct = ((current - previous) * 100.0 / previous).toInt()
                        Text(tr("${if (pct >= 0) "+" else "−"} ${kotlin.math.abs(pct)} % par rapport à ${today.year - 1}", "${if (pct >= 0) "+" else "−"} ${kotlin.math.abs(pct)}% compared with ${today.year - 1}"), fontSize = 13.sp, color = Ink)
                    }
                }
                val years = st.years.takeLast(8)
                SavedChart(tr("par an", "per year"), years.map { it.second }, years.map { it.first.toString() }, years.map { it.first.toString() })
                if (s.cowUnit) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StatTile(tr("Depuis le début", "All time"), formatCo2(st.total), Modifier.weight(1f))
                    StatTile(tr("Équivalent", "Equivalent"), Co2Equivalent.forTrip(st.total), Modifier.weight(1f))
                }
            }
            Hint(tr("Tout est calculé et gardé sur ce téléphone, rien n'est envoyé. Seuls les trajets suivis jusqu'à l'arrivée sont comptés. Estimations : facteurs ADEME (Base Empreinte, via Impact CO₂).", "Everything is calculated and kept on this phone, nothing is sent. Only trips followed to the end are counted. Estimates: ADEME factors (Base Empreinte, via Impact CO₂)."))
            if (st != null && !st.isEmpty) {
                TextButton(onClick = { confirmReset = true }) { Text(tr("Remettre à zéro", "Reset"), color = Color(0xFFB3261E)) }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            title = { Text(tr("Remettre le compteur à zéro ?", "Reset the counter?")) },
            text = { Text(tr("Tout l'historique du CO₂ économisé sera effacé de ce téléphone.", "The whole history of CO₂ saved will be deleted from this phone.")) },
            confirmButton = { TextButton(onClick = { vm.resetCo2(); confirmReset = false }) { Text(tr("Effacer", "Delete")) } },
            dismissButton = { TextButton(onClick = { confirmReset = false }) { Text(tr("Annuler", "Cancel")) } },
        )
    }
}

/** Choix « Mois » ou « Année », en une seule barre. */
@Composable
private fun PeriodToggle(year: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().background(Mist, RoundedCornerShape(12.dp)).padding(4.dp).selectableGroup()) {
        listOf(tr("Mois", "Month") to false, tr("Année", "Year") to true).forEach { (label, value) ->
            val on = year == value
            Box(
                Modifier.weight(1f)
                    .background(if (on) Color.White else Color.Transparent, RoundedCornerShape(9.dp))
                    .selectable(selected = on, role = Role.Tab) { onChange(value) }
                    .heightIn(min = 40.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(label, fontSize = 14.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium, color = if (on) Co2Green else Muted)
            }
        }
    }
}

/** Haut de l'échelle du graphe : 1, 2 ou 5 fois une puissance de dix, au-dessus de la plus grande valeur. */
internal fun chartTop(max: Int): Int {
    var unit = 10
    while (true) {
        for (k in listOf(1, 2, 5)) if (k * unit >= max) return k * unit
        unit *= 10
    }
}

/**
 * CO₂ économisé par période : une barre chacune, la période en cours en vert foncé. Seules la
 * période en cours et la meilleure portent leur valeur ; l'échelle donne les autres.
 */
@Composable
private fun SavedChart(per: String, values: List<Int>, labels: List<String>, names: List<String>) {
    val measurer = rememberTextMeasurer()
    val top = chartTop(values.maxOrNull() ?: 0)
    val kg = top >= 1000
    fun num(g: Int): String {
        val v = if (kg) g / 1000.0 else g.toDouble()
        return (if (kg && v < 100) "%.1f".format(Lang.numbers, v).removeSuffix(tr(",0", ".0")) else "%.0f".format(Lang.numbers, v))
    }
    val read = names.indices.filter { values[it] > 0 }.joinToString(", ") { "${names[it]} ${formatCo2(values[it])}" }
    Column(
        Modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(18.dp)).border(1.dp, Hairline, RoundedCornerShape(18.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(tr("CO₂ économisé $per, en ${if (kg) "kg" else "g"}", "CO₂ saved $per, in ${if (kg) "kg" else "g"}"), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Ink)
        Canvas(Modifier.fillMaxWidth().height(190.dp).semantics { contentDescription = tr("Graphique : $read", "Chart: $read") }) {
            fun text(t: String, strong: Boolean = false) = measurer.measure(
                t,
                TextStyle(fontSize = 12.sp, color = if (strong) Ink else Muted, fontWeight = if (strong) FontWeight.Bold else FontWeight.Normal),
                softWrap = false,
                maxLines = 1,
            )
            val ticks = listOf(0, top / 2, top).map { it to text(num(it)) }
            val left = ticks.maxOf { it.second.size.width } + 8.dp.toPx()
            val line = ticks[0].second.size.height.toFloat()
            val high = line + 6.dp.toPx()
            val base = size.height - line - 6.dp.toPx()
            fun y(g: Int) = base - (base - high) * g / top
            ticks.forEach { (g, t) ->
                drawLine(Hairline, Offset(left, y(g)), Offset(size.width, y(g)), strokeWidth = 1.dp.toPx())
                drawText(t, topLeft = Offset(left - 8.dp.toPx() - t.size.width, y(g) - t.size.height / 2f))
            }
            val slot = (size.width - left) / values.size
            val w = minOf(18.dp.toPx(), slot * 0.66f)
            val last = values.lastIndex
            val best = values.indices.maxByOrNull { values[it] } ?: last
            values.forEachIndexed { i, v ->
                val x = left + slot * i + (slot - w) / 2f
                if (v > 0) {
                    val h = maxOf(base - y(v), 3.dp.toPx())
                    val r = CornerRadius(minOf(4.dp.toPx(), h))
                    val bar = Path().apply {
                        addRoundRect(RoundRect(Rect(x, base - h, x + w, base), topLeft = r, topRight = r))
                    }
                    drawPath(bar, if (i == last) Co2Green else Color(0xFFA9D3B1))
                }
                val name = text(labels[i], i == last)
                drawText(name, topLeft = Offset(x + w / 2f - name.size.width / 2f, base + 6.dp.toPx()))
            }
            val now = text(num(values[last]), true)
            val record = text(num(values[best]), true)
            fun tag(i: Int, t: TextLayoutResult) {
                val cx = left + slot * i + slot / 2f
                val at = Offset((cx - t.size.width / 2f).coerceAtMost(size.width - t.size.width), y(values[i]) - t.size.height - 3.dp.toPx())
                drawRect(Color.White, at, Size(t.size.width.toFloat(), t.size.height.toFloat()))
                drawText(t, topLeft = at)
            }
            // La meilleure période se tait si les deux valeurs se toucheraient.
            if (best != last && (last - best) * slot > (now.size.width + record.size.width) / 2f + 4.dp.toPx()) tag(best, record)
            if (values[last] > 0) tag(last, now)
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
        IconButton(onClick = { vm.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("Retour", "Back"), tint = Navy) }
        Text(title, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Navy)
    }
}

/** Écran « Compteur de prout » : le bilan du jour, ouvert seulement avec l'unité ludique. */
@Composable
fun PetsScreen(s: PlannerState, vm: PlannerViewModel) {
    val day = s.today
    Surface(color = Meadow, modifier = Modifier.fillMaxSize()) {
        Column(
            Modifier.statusBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            ScreenHeader(tr("Compteur de prout", "Fart counter"), vm)
            ProutHero(day?.savedG ?: 0, s)
            if (day == null || day.trips.isEmpty()) {
                Hint(tr("Aucun trajet suivi aujourd'hui. Choisissez un trajet puis « Y aller » : à l'arrivée, il s'ajoute à ce bilan.", "No trip followed today. Choose a trip, then “Go”: when you arrive, it is added to this summary."))
            } else {
                Text(tr("Aujourd'hui · ${day.trips.size} trajet${if (day.trips.size > 1) "s" else ""} suivi${if (day.trips.size > 1) "s" else ""}", "Today · ${day.trips.size} trip${if (day.trips.size > 1) "s" else ""} followed"), fontSize = 13.sp, color = Muted)
                Column(
                    Modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(16.dp)).border(1.dp, Hairline, RoundedCornerShape(16.dp)).padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    val max = maxOf(day.tripG, day.carG)
                    Co2Bar(tr("Vous", "You"), day.tripG, max, Forest, s)
                    Co2Bar(tr("En voiture", "By car"), day.carG, max, Muted, s)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CowIcon(22.dp)
                        Spacer(Modifier.width(6.dp))
                        Text(tr("${formatPets(day.savedG, s.fartLitre)} évités aujourd'hui", "${formatPets(day.savedG, s.fartLitre)} avoided today"), fontSize = 17.sp, fontWeight = FontWeight.Bold, color = Co2Green)
                    }
                    Text(tr("soit environ ${formatCo2(day.savedG)} de CO₂ · ${Co2Equivalent.forTrip(day.savedG)}", "about ${formatCo2(day.savedG)} of CO₂ · ${Co2Equivalent.forTrip(day.savedG)}"), fontSize = 13.sp, color = Muted)
                }
                SectionTitle(tr("Trajets du jour", "Today's trips"))
                day.trips.forEach { t ->
                    Row(
                        Modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(12.dp)).border(1.dp, Hairline, RoundedCornerShape(12.dp)).padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(if (t.lines.isEmpty()) tr("À pied", "On foot") else t.lines.joinToString(" · "), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Navy, maxLines = 1)
                            Text(t.label, fontSize = 13.sp, color = Ink, maxLines = 1)
                        }
                        Spacer(Modifier.width(8.dp))
                        Text("− ${formatLitres(t.savedG, s.fartLitre)}", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Co2Green)
                        Spacer(Modifier.width(4.dp))
                        CowIcon(16.dp)
                    }
                }
            }
            s.justUnlocked.forEach { a -> AchievementBanner(a, vm) }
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
            ScreenHeader(tr("Succès", "Achievements"), vm)
            Text(tr("${list.count { it.unlocked != null }} sur ${list.size}", "${list.count { it.unlocked != null }} of ${list.size}"), fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Co2Green)
            list.forEach { AchievementRow(it) }
            Hint(tr("Les succès sont calculés et gardés sur ce téléphone, sans classement entre utilisateurs. Les seuils sont des choix de jeu.", "Achievements are calculated and kept on this phone, with no ranking between users. The thresholds are rules of the game."))
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun AchievementRow(a: AchievementState) {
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
            if (done) CowIcon(32.dp) else Icon(CarboIcons.Trophy, null, tint = Muted, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(a.achievement.title, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = if (done) Ink else Muted)
            Text(a.achievement.condition, fontSize = 12.sp, color = Muted)
            if (done) {
                val d = a.unlocked!!
                Text(
                    if (d == today) tr("Débloqué aujourd'hui", "Unlocked today") else tr("Débloqué le %02d/%02d/%d".format(d.dayOfMonth, d.monthValue, d.year), "Unlocked on ${shortDate(d)} ${d.year}"),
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

/**
 * Le total en grand. Sans l'unité ludique : le nuage « CO₂ » et « par rapport à la voiture » ;
 * avec : l'équivalence et les litres de prout.
 */
@Composable
private fun Co2Total(label: String, grams: Int, s: PlannerState, more: @Composable () -> Unit = {}) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (!s.cowUnit) {
            Co2Icon(64.dp)
            Spacer(Modifier.width(14.dp))
        }
        Column {
            Text(label, fontSize = 14.sp, color = Muted)
            Text(formatCo2(grams), fontSize = 36.sp, fontWeight = FontWeight.Bold, color = Co2Green)
            if (!s.cowUnit) {
                Text(tr("par rapport à la voiture", "compared with driving"), fontSize = 14.sp, color = Muted)
            } else if (grams > 0) {
                Text(tr("soit ${Co2Equivalent.forTotal(grams)}", "that's ${Co2Equivalent.forTotal(grams)}"), fontSize = 13.sp, color = Muted)
                CowLine(grams, s)
            }
            more()
        }
    }
}

@Composable
private fun CowLine(grams: Int, s: PlannerState) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        CowIcon(16.dp)
        Spacer(Modifier.width(4.dp))
        Text(tr("${formatPets(grams, s.fartLitre)} évités", "${formatPets(grams, s.fartLitre)} avoided"), fontSize = 13.sp, color = Co2Green)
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
            contentDescription = tr("Vache qui pète", "Farting cow"),
            modifier = Modifier.width(150.dp).graphicsLayer {
                rotationZ = tilt
                transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 1f)
            },
        )
        Spacer(Modifier.width(10.dp))
        Column {
            Text(formatLitres(savedG, s.fartLitre), fontSize = 34.sp, fontWeight = FontWeight.ExtraBold, color = Co2Green)
            Text(tr("de prout évités aujourd'hui", "of cow fart avoided today"), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Ink)
            Text(tr("La vache garde ses gaz quand vous laissez la voiture.", "The cow keeps its gas when you leave the car at home."), fontSize = 12.sp, color = Muted)
        }
    }
}
