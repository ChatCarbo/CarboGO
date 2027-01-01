package io.github.chatcarbo.carbogo.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.chatcarbo.carbogo.tr

/** Carte blanche : réglages, « À propos », premier lancement et trajets proposés. */
@Composable
internal fun PlainCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Column(modifier.fillMaxWidth().clip(shape).background(Color.White).border(1.dp, Hairline, shape), content = content)
}

@Composable
private fun CardTitle(title: String, summary: String, icon: ImageVector, summaryColor: Color, modifier: Modifier, end: @Composable () -> Unit) {
    Row(
        modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(icon, null, Modifier.size(22.dp), tint = Forest)
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Navy)
            Text(summary, fontSize = 13.sp, color = summaryColor)
        }
        end()
    }
}

/**
 * Thème fermé au départ : on touche son titre pour l'ouvrir ou le refermer. [summary] dit l'essentiel
 * sans l'ouvrir. [padded] : marges et espaces autour du contenu, quand il ne les a pas lui-même.
 */
@Composable
internal fun FoldCard(
    title: String,
    summary: String,
    icon: ImageVector,
    summaryColor: Color = Muted,
    padded: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    var open by rememberSaveable(title) { mutableStateOf(false) }
    PlainCard {
        CardTitle(
            title, summary, icon, summaryColor,
            Modifier.clickable(role = Role.Button) { open = !open }.semantics { stateDescription = if (open) tr("Ouvert", "Open") else tr("Fermé", "Closed") },
        ) { Arrow(open) }
        if (!open) return@PlainCard
        HorizontalDivider(color = Hairline)
        if (padded) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
        } else {
            content()
        }
    }
}

/** Même carte, qui mène à un autre écran. */
@Composable
internal fun LinkCard(title: String, summary: String, icon: ImageVector, onClick: () -> Unit) {
    PlainCard {
        CardTitle(title, summary, icon, Muted, Modifier.clickable(role = Role.Button, onClick = onClick)) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = Muted)
        }
    }
}

@Composable
internal fun Arrow(open: Boolean) {
    Icon(if (open) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, null, tint = Muted)
}
