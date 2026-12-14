package io.github.chatcarbo.carbogo.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** Couleurs du logo. */
val Navy = Color(0xFF1E3A66)
val Teal = Color(0xFF13897E)
val Orange = Color(0xFFE9A23B)

/** Encre, texte secondaire, fonds clairs (maquette B « Carte d'abord »). */
val Ink = Color(0xFF14223A)
val Muted = Color(0xFF5A6780)
val Mist = Color(0xFFEEF3F8)
val Hairline = Color(0xFFDCE2EA)
val TealSoft = Color(0xFFE1F2EF)
/** Vert du CO₂ économisé (texte 7:1 sur Co2Soft). */
val Co2Green = Color(0xFF1F6B35)
val Co2Soft = Color(0xFFE3F3E6)

private val Light = lightColorScheme(
    primary = Navy,
    onPrimary = Color.White,
    secondary = Teal,
    onSecondary = Color.White,
    tertiary = Orange,
    onTertiary = Color.Black,
    background = Color.White,
    surface = Color.White,
    onSurface = Ink,
    onSurfaceVariant = Muted,
    surfaceVariant = Mist,
    outline = Hairline,
    secondaryContainer = TealSoft,
    onSecondaryContainer = Color(0xFF0E6B62),
)


@Composable
fun CarboGoTheme(content: @Composable () -> Unit) {
    // Toujours clair : texte bleu marine sur fond blanc, lisible (le thème sombre ne l'était pas).
    MaterialTheme(colorScheme = Light, content = content)
}
