package io.github.chatcarbo.carbogo.ui

import androidx.compose.ui.graphics.Color
import io.github.chatcarbo.carbogo.MODE_TGV
import io.github.chatcarbo.carbogo.Lang
import io.github.chatcarbo.carbogo.tr
import io.github.chatcarbo.carbogo.core.LineInfo

/** « dans 12 min », jusqu'à [at], quand il est [now] dans le même repère ; rien une fois l'heure passée. */
fun timeLeft(at: Int, now: Int): String? = (at - now).takeIf { it in 1..<1440 }?.let { tr("dans ${formatDuration(it)}", "in ${formatDuration(it)}") }

/** Heure « 8 h 05 » à partir de minutes depuis minuit (peut dépasser 24 h). */
fun formatTime(minutes: UInt): String {
    val m = minutes.toInt()
    val h = (m / 60) % 24
    val text = "%d:%02d".format(h, m % 60)
    return if (m >= 1440) tr("$text (+1 j)", "$text (+1 day)") else text
}

fun formatDuration(minutes: Int): String =
    if (minutes < 60) "$minutes min" else "%d h %02d".format(minutes / 60, minutes % 60)

private val MODES_FR = listOf("Métro", "RER", "Transilien", "Tram", "Bus", "Téléphérique", "TER", "Intercités", "Car", "TGV", "Bateau")
private val MODES_EN = listOf("Metro", "RER", "Transilien", "Tram", "Bus", "Cable car", "TER", "Intercités", "Coach", "TGV", "Ferry")

val MODE_NAMES: List<String> get() = if (Lang.en) MODES_EN else MODES_FR

fun modeName(mode: UInt): String = MODE_NAMES.getOrElse(mode.toInt()) { "?" }

fun lineColor(l: LineInfo): Color = Color(0xFF000000 or l.color.toLong())

fun lineTextColor(l: LineInfo): Color = Color(0xFF000000 or l.textColor.toLong())

/** Libellé court : « Métro 4 », « RER B », « Bus 38 (remplacement) ». */
fun lineLabel(l: LineInfo): String {
    val base = when (l.mode.toInt()) {
        1, 2 -> "${modeName(l.mode)} ${l.shortName}"
        6 -> "TER"
        7 -> "Intercités"
        8 -> coachName(l)
        // « TGV INOUI », « OUIGO » ou « Trenitalia ».
        9 -> l.shortName
        10 -> boatName(l)
        else -> "${modeName(l.mode)} ${l.shortName}"
    }
    return if (l.replacement) tr("$base (bus de remplacement)", "$base (replacement bus)") else base
}

/**
 * Train ou car TER. Son code SNCF (« P13 » : Proxi 13, « C » : Citi, « K » : Krono) n'est pas
 * affiché comme un nom de ligne : il parle peu aux voyageurs, et le même sert à plusieurs
 * lignes de régions différentes.
 */
fun isTer(l: LineInfo): Boolean = l.mode == 6u || l.network == "TER"

/** Réseau d'une ligne hors Île-de-France (« Réseau Rémi »), sauf si son nom le dit déjà. */
fun networkLabel(l: LineInfo): String? =
    l.network.takeIf { it.isNotBlank() && !isTer(l) && l.mode != MODE_TGV }?.let { tr("Réseau $it", "$it network") }

/** Parcours d'une ligne TER (« Paris - Chartres - Nogent le Rotrou ») ; null s'il n'est pas connu. */
fun terRoute(l: LineInfo): String? {
    // Lignes TER d'Île-de-France Mobilités : « TER Normandie », sans parcours.
    if (!isTer(l) || l.longName.isBlank() || l.longName.startsWith("TER", true)) return null
    return l.longName.trim()
        .replace(Regex("^\\d+\\. "), "")
        .replace(Regex("\\s+-\\s*|\\s*-\\s+"), " - ")
        .replace(Regex("\\p{Lu}{2,}")) { m ->
            when (val w = m.value) {
                "TGV", "CA" -> w
                "LE", "LA", "LES", "DE", "DU", "DES" -> if (m.range.first == 0) w.lowercase().replaceFirstChar(Char::uppercase) else w.lowercase()
                else -> w.lowercase().replaceFirstChar(Char::uppercase)
            }
        }
}

/** Libellé qui distingue deux lignes TER ou TGV, hors d'un trajet : « TER Paris - Chartres ». */
fun lineTitle(l: LineInfo): String = listOfNotNull(badgeText(l), terRoute(l) ?: tgvRoute(l)).joinToString(" ")

/** Parcours d'une ligne de TGV (« Paris - Metz ») ; null pour les autres lignes. */
fun tgvRoute(l: LineInfo): String? =
    l.longName.takeIf { l.mode == MODE_TGV }?.removeSuffix(" TGV")?.replace(Regex("\\s+"), " ")?.trim()?.takeIf { it.isNotEmpty() }

fun hexColor(c: UInt): String = "#%06X".format(c.toInt() and 0xFFFFFF)

/** Texte d'une pastille de ligne : « 9 », « RER A », « Bus 56 », « P », « T3a », « TER ». */
fun badgeText(l: LineInfo): String = when (l.mode.toInt()) {
    1 -> "RER ${l.shortName}"
    4 -> "Bus ${l.shortName}"
    8 -> coachName(l)
    6 -> "TER"
    10 -> boatName(l)
    else -> l.shortName
}

/** « Car 410 », « Car TER » ; « FlixBus 710 » dit déjà que c'est un car. */
private fun coachName(l: LineInfo): String = when {
    isTer(l) -> tr("Car TER", "TER coach")
    l.shortName.startsWith("FlixBus") -> l.shortName
    else -> tr("Car ${l.shortName}", "Coach ${l.shortName}")
}

private const val SNCF_CONNECT = "https://www.sncf-connect.com/"

/** Où réserver : nom et adresse du site ; null pour un réseau à appeler. */
fun bookingSite(l: LineInfo): Pair<String, String>? = when (l.network) {
    "Trenitalia" -> "Trenitalia" to "https://www.trenitalia.com/"
    "FlixBus" -> "FlixBus" to "https://www.flixbus.fr/"
    "Corsica Linea" -> "Corsica Linea" to "https://www.corsicalinea.com/"
    "Yeu Continent" -> "Yeu Continent" to "https://www.yeu-continent.fr/"
    else -> if (l.mode == 7u || l.mode == MODE_TGV) "SNCF Connect" to SNCF_CONNECT else null
}

/**
 * « Bateau N1 » ; « Le Passeur » si le nom court n'est pas un numéro (« PASSEUR », « BUSDEMER »).
 * Un nom long trop long pour une pastille est laissé de côté : « Calypso ».
 */
private fun boatName(l: LineInfo): String = when {
    l.shortName.length <= 4 -> tr("Bateau ${l.shortName}", "Ferry ${l.shortName}")
    l.longName.length in 1..14 -> l.longName
    else -> l.shortName
}

/** Pastilles d'une gare : une seule « TER », « Car TER », « TGV INOUI » ou « OUIGO », quel que soit le nombre de lignes. */
fun badgeLines(lines: List<LineInfo>): List<LineInfo> = lines.distinctBy { if (isTer(it) || it.mode == MODE_TGV) badgeText(it) else it.idx }

/** « dans 3 min », « 14:32 » au-delà d'une heure. */
fun formatWait(minutesUntil: Int, depart: UInt): String = when {
    minutesUntil <= 0 -> tr("à quai", "now")
    minutesUntil < 60 -> "$minutesUntil min"
    else -> formatTime(depart)
}

fun formatDistance(m: Double): String =
    if (m < 1000) "${(m / 10).toInt() * 10} m" else "%.1f km".format(Lang.numbers, m / 1000)
