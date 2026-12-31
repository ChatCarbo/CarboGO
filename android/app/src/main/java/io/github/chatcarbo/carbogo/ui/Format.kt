package io.github.chatcarbo.carbogo.ui

import androidx.compose.ui.graphics.Color
import io.github.chatcarbo.carbogo.core.LineInfo
import io.github.chatcarbo.carbogo.Lang
import io.github.chatcarbo.carbogo.tr

/** Heure « 8 h 05 » à partir de minutes depuis minuit (peut dépasser 24 h). */
fun formatTime(minutes: UInt): String {
    val m = minutes.toInt()
    val h = (m / 60) % 24
    val text = "%d:%02d".format(h, m % 60)
    return if (m >= 1440) tr("$text (+1 j)", "$text (+1 day)") else text
}

fun formatDuration(minutes: Int): String =
    if (minutes < 60) "$minutes min" else "%d h %02d".format(minutes / 60, minutes % 60)

private val MODES_FR = listOf("Métro", "RER", "Transilien", "Tram", "Bus", "Téléphérique", "TER")
private val MODES_EN = listOf("Metro", "RER", "Transilien", "Tram", "Bus", "Cable car", "TER")

val MODE_NAMES: List<String> get() = if (Lang.en) MODES_EN else MODES_FR

fun modeName(mode: UInt): String = MODE_NAMES.getOrElse(mode.toInt()) { "?" }

fun lineColor(l: LineInfo): Color = Color(0xFF000000 or l.color.toLong())

fun lineTextColor(l: LineInfo): Color = Color(0xFF000000 or l.textColor.toLong())

/** Libellé court : « Métro 4 », « RER B », « Bus 38 (remplacement) ». */
fun lineLabel(l: LineInfo): String {
    val base = when (l.mode.toInt()) {
        1, 2, 6 -> if (l.shortName.equals("TER", true)) "TER" else "${modeName(l.mode)} ${l.shortName}"
        else -> "${modeName(l.mode)} ${l.shortName}"
    }
    return if (l.replacement) tr("$base (bus de remplacement)", "$base (replacement bus)") else base
}

fun hexColor(c: UInt): String = "#%06X".format(c.toInt() and 0xFFFFFF)

/** Texte d'une pastille de ligne : « 9 », « RER A », « Bus 56 », « P », « T3a », « TER ». */
fun badgeText(l: LineInfo): String = when (l.mode.toInt()) {
    1 -> "RER ${l.shortName}"
    4 -> "Bus ${l.shortName}"
    6 -> if (l.shortName.isBlank()) "TER" else l.shortName
    else -> l.shortName
}

/** « dans 3 min », « 14:32 » au-delà d'une heure. */
fun formatWait(minutesUntil: Int, depart: UInt): String = when {
    minutesUntil <= 0 -> tr("à quai", "now")
    minutesUntil < 60 -> "$minutesUntil min"
    else -> formatTime(depart)
}

fun formatDistance(m: Double): String =
    if (m < 1000) "${(m / 10).toInt() * 10} m" else "%.1f km".format(Lang.numbers, m / 1000)
