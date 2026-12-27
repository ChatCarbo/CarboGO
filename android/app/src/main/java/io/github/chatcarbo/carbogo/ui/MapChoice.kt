package io.github.chatcarbo.carbogo.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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

/** Premier lancement, plein écran : rien n'est téléchargé avant ce choix. */
@Composable
internal fun MapChoiceDialog(regions: List<MapRegion>, onDismiss: () -> Unit, onChoose: (Boolean, Set<String>, Boolean) -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)) {
        MapChoice(regions, onChoose)
    }
}

/** Carte automatique autour de soi, temps réel des régions, et régions entières à cocher. */
@Composable
internal fun MapChoice(regions: List<MapRegion>, onChoose: (Boolean, Set<String>, Boolean) -> Unit) {
    var auto by rememberSaveable { mutableStateOf(true) }
    var live by rememberSaveable { mutableStateOf(true) }
    var picked by rememberSaveable { mutableStateOf(emptyList<String>()) }
    Surface(color = Meadow, modifier = Modifier.fillMaxSize()) {
        Column(Modifier.statusBarsPadding().navigationBarsPadding()) {
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("Cartes et temps réel", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Navy, modifier = Modifier.semantics { heading() })
                Hint("Modifiable à tout moment dans Réglages.")
                Spacer(Modifier.height(4.dp))
                ChoiceCard {
                    SwitchRow("Garder la carte autour de moi", auto) { auto = it }
                    Hint("Pour la voir sans réseau : quartier, favoris et trajets. En général 10 à 25 Mo.")
                }
                ChoiceCard { RegionalLiveSwitch(live) { live = it } }
                // Fermé : un choix rare ne doit pas remplir l'écran.
                FoldCard(
                    "Garder une région entière",
                    if (picked.isEmpty()) "Facultatif, avec ses bus et ses cars" else "${picked.size} choisie${if (picked.size > 1) "s" else ""}",
                    CarboIcons.Map,
                ) {
                    for (r in regions) {
                        val on = r.id in picked
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                .toggleable(on, role = Role.Checkbox) { picked = if (it) picked + r.id else picked - r.id },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked = on, onCheckedChange = null, colors = CheckboxDefaults.colors(checkedColor = Forest), modifier = Modifier.padding(end = 12.dp))
                            Text(r.name, fontSize = 15.sp, color = Ink, modifier = Modifier.weight(1f))
                            Text(r.sizeLabel, fontSize = 14.sp, color = Muted)
                        }
                    }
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
                    onClick = { onChoose(auto, picked.toSet(), live) },
                    colors = ButtonDefaults.buttonColors(containerColor = Forest),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) { Text(if (picked.isEmpty()) "Continuer" else "Télécharger et continuer") }
            }
        }
    }
}

@Composable
private fun ChoiceCard(content: @Composable ColumnScope.() -> Unit) {
    PlainCard { Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), content = content) }
}

private const val REGION_NOTICE =
    "Ses horaires de bus et de cars viennent avec. Les trains de toute la France sont toujours là."

/**
 * Réglages : régions entières gardées ; liste ouverte, toutes les régions, chacune à sa place.
 * Une région ajoutée ou retirée ne bouge pas : sinon le bouton touché passe sous une autre.
 */
@Composable
internal fun MapRegionPrefs(s: PlannerState, onAdd: (String) -> Unit, onRemove: (String) -> Unit) {
    if (s.mapRegions.isEmpty()) return
    var open by rememberSaveable { mutableStateOf(false) }
    if (open) Hint(REGION_NOTICE)
    for (r in s.mapRegions) {
        val kept = r.id in s.mapChosen
        if (!kept && !open) continue
        key(r.id) {
            val cover = s.mapCover[r.id]
            val busy = kept && s.offlineProgress != null && cover?.complete != true
            RegionRow(
                r.name,
                when {
                    !kept -> r.sizeLabel
                    cover?.complete == true -> "Sur le téléphone"
                    cover?.available == false -> "Carte pas encore disponible ; ses horaires, eux, s'ajoutent"
                    busy -> "${r.sizeLabel}, en cours"
                    cover != null && cover.held > 0.01 -> "${(cover.held * 100).toInt()} % sur le téléphone, la suite en Wi-Fi"
                    else -> "${r.sizeLabel}, au prochain Wi-Fi"
                },
                if (!kept) "Ajouter" else if (busy) "Arrêter" else "Retirer",
                kept,
            ) { if (kept) onRemove(r.id) else onAdd(r.id) }
        }
    }
    if (open || s.mapRegions.any { it.id !in s.mapChosen }) {
        TextButton(onClick = { open = !open }) { Text(if (open) "Masquer les autres régions" else "Garder une région entière…", color = Forest) }
    }
}

@Composable
private fun RegionRow(name: String, note: String, action: String, kept: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(name, fontSize = 15.sp, color = Ink, fontWeight = if (kept) FontWeight.Bold else FontWeight.Normal)
            Hint(note)
        }
        TextButton(onClick = onClick, modifier = Modifier.semantics { contentDescription = "$action $name" }) { Text(action, color = Forest) }
    }
}
