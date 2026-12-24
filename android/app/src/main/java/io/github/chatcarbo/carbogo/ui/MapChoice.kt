package io.github.chatcarbo.carbogo.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.chatcarbo.carbogo.MapRegion
import io.github.chatcarbo.carbogo.PlannerState
import io.github.chatcarbo.carbogo.PlannerViewModel

/** Premier lancement, plein écran : rien n'est téléchargé avant ce choix. */
@Composable
internal fun MapChoiceDialog(regions: List<MapRegion>, onDismiss: () -> Unit, onChoose: (Boolean, Set<String>) -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)) {
        MapChoice(regions, onChoose)
    }
}

/** Carte automatique autour de soi, et régions entières à cocher. */
@Composable
internal fun MapChoice(regions: List<MapRegion>, onChoose: (Boolean, Set<String>) -> Unit) {
    var auto by rememberSaveable { mutableStateOf(true) }
    var picked by rememberSaveable { mutableStateOf(emptyList<String>()) }
    Surface(color = Meadow, modifier = Modifier.fillMaxSize()) {
        Column(Modifier.statusBarsPadding().navigationBarsPadding()) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 16.dp)) {
                Text("Vos cartes hors ligne", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Navy, modifier = Modifier.semantics { heading() })
                Hint("Pour voir la carte même sans réseau. Modifiable à tout moment dans Réglages.")
                Spacer(Modifier.height(12.dp))
                SwitchRow("Garder la carte autour de moi", auto) { auto = it }
                Hint("Votre quartier, vos favoris et vos trajets. $MAP_SIZE")
                Spacer(Modifier.height(16.dp))
                Text("Garder aussi une région entière", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Navy, modifier = Modifier.semantics { heading() })
                Hint(REGION_NOTICE)
                Spacer(Modifier.height(4.dp))
                for (r in regions) {
                    val on = r.id in picked
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .toggleable(on, role = Role.Checkbox) { picked = if (it) picked + r.id else picked - r.id },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = on, onCheckedChange = null, colors = CheckboxDefaults.colors(checkedColor = Forest), modifier = Modifier.padding(end = 12.dp))
                        Text(r.name, fontSize = 15.sp, color = Ink, modifier = Modifier.weight(1f))
                        Text(r.sizeLabel, fontSize = 14.sp, color = Ink)
                    }
                    HorizontalDivider()
                }
            }
            Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
                val total = regions.filter { it.id in picked }.sumOf { it.megabytes }
                Text(
                    when {
                        picked.size > 1 -> "${picked.size} régions entières : environ $total Mo, téléchargés en Wi-Fi."
                        picked.size == 1 -> "1 région entière : environ $total Mo, téléchargés en Wi-Fi."
                        auto -> "La carte se remplit au fil de vos déplacements."
                        else -> "Aucune carte gardée : elle s'affichera seulement avec du réseau."
                    },
                    fontSize = 14.sp, color = Ink,
                )
                if (auto || picked.isNotEmpty()) Hint(MAP_NOTICE)
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = { onChoose(auto, picked.toSet()) },
                    colors = ButtonDefaults.buttonColors(containerColor = Forest),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) { Text(if (picked.isEmpty()) "Continuer" else "Télécharger et continuer") }
            }
        }
    }
}

private const val REGION_NOTICE =
    "Ses horaires de bus et de cars viennent avec. Les trains de toute la France sont toujours là."

/** Réglages : régions entières gardées, puis celles qu'on peut ajouter. */
@Composable
internal fun MapRegionPrefs(s: PlannerState, vm: PlannerViewModel) {
    if (s.mapRegions.isEmpty()) return
    var open by rememberSaveable { mutableStateOf(false) }
    val (chosen, others) = s.mapRegions.partition { it.id in s.mapChosen }
    for (r in chosen) {
        val cover = s.mapCover[r.id]
        val busy = s.offlineProgress != null && cover?.complete != true
        RegionRow(
            r.name,
            when {
                cover?.complete == true -> "Sur le téléphone"
                cover?.available == false -> "Carte pas encore disponible ; ses horaires, eux, s'ajoutent"
                busy -> "${r.sizeLabel}, en cours"
                cover != null && cover.held > 0.01 -> "${(cover.held * 100).toInt()} % sur le téléphone, la suite en Wi-Fi"
                else -> "${r.sizeLabel}, au prochain Wi-Fi"
            },
            if (busy) "Arrêter" else "Retirer",
        ) { vm.removeMapRegion(r.id) }
    }
    if (others.isNotEmpty()) {
        TextButton(onClick = { open = !open }) { Text(if (open) "Masquer les autres régions" else "Garder une région entière…", color = Forest) }
    }
    if (open) {
        Hint(REGION_NOTICE)
        others.forEach { r -> RegionRow(r.name, r.sizeLabel, "Ajouter") { vm.addMapRegion(r.id) } }
    }
}

@Composable
private fun RegionRow(name: String, note: String, action: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(name, fontSize = 15.sp, color = Ink)
            Hint(note)
        }
        TextButton(onClick = onClick, modifier = Modifier.semantics { contentDescription = "$action $name" }) { Text(action, color = Forest) }
    }
}
