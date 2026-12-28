package io.github.chatcarbo.carbogo.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.chatcarbo.carbogo.PlannerState
import io.github.chatcarbo.carbogo.PlannerViewModel
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

internal fun visitedSummary(n: Int): String = when (n) {
    0 -> "Aucune pour l'instant"
    1 -> "1 gare ou station"
    else -> "$n gares et stations"
}

private val DAY = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.FRENCH)

/** Gares et stations où l'on est passé avec « Y aller » : une liste cochée, sans objectif ni points. */
@Composable
fun VisitedScreen(s: PlannerState, vm: PlannerViewModel) {
    var confirmClear by remember { mutableStateOf(false) }
    Surface(color = Meadow, modifier = Modifier.fillMaxSize()) {
        Column(Modifier.statusBarsPadding().navigationBarsPadding().padding(horizontal = 18.dp)) {
            Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { vm.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Retour", tint = Navy) }
                Column {
                    Text("Gares visitées", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Navy)
                    if (s.visited.isNotEmpty()) Hint(visitedSummary(s.visited.size))
                }
            }
            LazyColumn(Modifier.fillMaxWidth(), contentPadding = PaddingValues(bottom = 24.dp)) {
                items(s.visited) { v ->
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(Icons.Filled.Check, null, tint = Forest, modifier = Modifier.size(20.dp))
                        Text(
                            cityLabel(v.label, v.city),
                            fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Ink,
                            maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                        )
                        Text(LocalDate.ofEpochDay(v.day).format(DAY), fontSize = 13.sp, color = Muted)
                    }
                    HorizontalDivider(color = Hairline)
                }
                item {
                    Hint(
                        "Les gares et stations de train, métro, tram ou câble où tu montes, changes ou descends pendant « Y aller » se cochent ici, " +
                            "avec la date de ton premier passage. La liste reste sur ce téléphone.",
                        Modifier.padding(top = 14.dp),
                    )
                }
                if (s.visited.isNotEmpty()) {
                    item { TextButton(onClick = { confirmClear = true }, contentPadding = PaddingValues(0.dp)) { Text("Effacer la liste", color = AlertRed) } }
                }
            }
        }
    }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Effacer les gares visitées ?") },
            text = { Text("Toute la liste sera effacée de ce téléphone. Ton CO₂ économisé reste.") },
            confirmButton = { TextButton(onClick = { vm.clearVisited(); confirmClear = false }) { Text("Effacer") } },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Annuler") } },
        )
    }
}
