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
import io.github.chatcarbo.carbogo.tr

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
                Text(tr("Cartes et temps réel", "Maps and real time"), fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Navy, modifier = Modifier.semantics { heading() })
                Hint(tr("Modifiable à tout moment dans Réglages.", "You can change this at any time in Settings."))
                Spacer(Modifier.height(4.dp))
                ChoiceCard {
                    SwitchRow(tr("Garder la carte autour de moi", "Keep the map around me"), auto) { auto = it }
                    Hint(tr("Pour la voir sans réseau : quartier, favoris et trajets. En général 10 à 25 Mo, en Wi-Fi ou sur réseau mobile.", "To see it without a connection: neighbourhood, favourites and trips. Usually 10 to 25 MB, on Wi-Fi or mobile data."))
                }
                ChoiceCard { RegionalLiveSwitch(live) { live = it } }
                // Fermé : un choix rare ne doit pas remplir l'écran.
                FoldCard(
                    tr("Garder une région entière", "Keep a whole region"),
                    if (picked.isEmpty()) tr("Facultatif, avec ses bus et ses cars", "Optional, with its buses and coaches") else tr("${picked.size} choisie${if (picked.size > 1) "s" else ""}", "${picked.size} chosen"),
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
                        picked.size > 1 -> tr("${picked.size} régions entières : environ $total Mo, téléchargés en Wi-Fi.", "${picked.size} whole regions: about $total MB, downloaded on Wi-Fi.")
                        picked.size == 1 -> tr("1 région entière : environ $total Mo, téléchargés en Wi-Fi.", "1 whole region: about $total MB, downloaded on Wi-Fi.")
                        auto -> tr("La carte se remplit au fil de tes déplacements.", "The map fills in as you travel.")
                        else -> tr("Aucune carte gardée : elle s'affichera seulement avec du réseau.", "No map kept: it will only show with a connection.")
                    },
                    fontSize = 14.sp, color = Ink,
                )
                if (auto || picked.isNotEmpty()) Hint(MAP_NOTICE)
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = { onChoose(auto, picked.toSet(), live) },
                    colors = ButtonDefaults.buttonColors(containerColor = Forest),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) { Text(if (picked.isEmpty()) tr("Continuer", "Continue") else tr("Télécharger et continuer", "Download and continue")) }
            }
        }
    }
}

@Composable
private fun ChoiceCard(content: @Composable ColumnScope.() -> Unit) {
    PlainCard { Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), content = content) }
}

private val REGION_NOTICE: String
    get() = tr("Ses horaires de bus et de cars viennent avec. Les trains de toute la France sont toujours là.", "Its bus and coach timetables come with it. Trains for the whole of France are always there.")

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
                    cover?.complete == true -> tr("Sur le téléphone", "On the phone")
                    cover?.available == false -> tr("Carte pas encore disponible ; ses horaires, eux, s'ajoutent", "Map not available yet; its timetables are added")
                    busy -> tr("${r.sizeLabel}, en cours", "${r.sizeLabel}, in progress")
                    cover != null && cover.held > 0.01 -> tr("${(cover.held * 100).toInt()} % sur le téléphone, la suite en Wi-Fi", "${(cover.held * 100).toInt()}% on the phone, the rest on Wi-Fi")
                    else -> tr("${r.sizeLabel}, au prochain Wi-Fi", "${r.sizeLabel}, on next Wi-Fi")
                },
                if (!kept) tr("Ajouter", "Add") else if (busy) tr("Arrêter", "Stop") else tr("Retirer", "Remove"),
                kept,
            ) { if (kept) onRemove(r.id) else onAdd(r.id) }
        }
    }
    if (open || s.mapRegions.any { it.id !in s.mapChosen }) {
        TextButton(onClick = { open = !open }) { Text(if (open) tr("Masquer les autres régions", "Hide the other regions") else tr("Garder une région entière…", "Keep a whole region…"), color = Forest) }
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
