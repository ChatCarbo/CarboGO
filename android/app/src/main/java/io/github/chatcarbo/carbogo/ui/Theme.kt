package io.github.chatcarbo.carbogo.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/**
 * Palette harmonisée validée le 14/12/2026 : bleu marine pour le texte et
 * les titres, vert forêt pour les actions et le CO₂, orange pour les
 * alertes ; le vert canard reste dans le logo seulement.
 */
val Navy = Color(0xFF1E3A66)
/** Vert forêt : boutons, éléments actifs, CO₂ (texte 7:1 sur blanc). */
val Forest = Color(0xFF1F6B35)
val Orange = Color(0xFFE9A23B)
/** Avertissements : texte et fond (7:1). */
val WarnText = Color(0xFF7A4200)
val WarnSoft = Color(0xFFFDF1DD)

/** Encre, texte secondaire, fonds clairs : ambiance écolo mais sobre. */
val Ink = Color(0xFF14223A)
val Muted = Color(0xFF55665C)
/** Fond vert très pâle des panneaux. */
val Meadow = Color(0xFFF6FAF4)
/** Puces et tuiles. */
val Mist = Color(0xFFEAF3E8)
/** Bordures vert clair des cartes. */
val Hairline = Color(0xFFD5E8D4)
val GreenSoft = Color(0xFFE3F3E6)
/** Vert du CO₂ économisé (texte 7:1 sur Co2Soft). */
val Co2Green = Forest
val Co2Soft = GreenSoft
/** Rose du museau de la petite vache. */
val CowPink = Color(0xFFF4B6C2)

private val Light = lightColorScheme(
    primary = Navy,
    onPrimary = Color.White,
    secondary = Forest,
    onSecondary = Color.White,
    tertiary = Orange,
    onTertiary = Color.Black,
    background = Meadow,
    surface = Meadow,
    onSurface = Ink,
    onSurfaceVariant = Muted,
    surfaceVariant = Mist,
    outline = Hairline,
    secondaryContainer = GreenSoft,
    onSecondaryContainer = Forest,
)


@Composable
fun CarboGoTheme(content: @Composable () -> Unit) {
    // Toujours clair : texte bleu marine sur fond vert très pâle, lisible (le thème sombre ne l'était pas).
    MaterialTheme(colorScheme = Light, content = content)
}
