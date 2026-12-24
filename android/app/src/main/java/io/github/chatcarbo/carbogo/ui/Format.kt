package io.github.chatcarbo.carbogo.ui

import androidx.compose.ui.graphics.Color
import io.github.chatcarbo.carbogo.MODE_TGV
import io.github.chatcarbo.carbogo.LOCAL_ZONE
import io.github.chatcarbo.carbogo.core.LineInfo
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Heure « 8 h 05 » à partir de minutes depuis minuit (peut dépasser 24 h). */
fun formatTime(minutes: UInt): String {
    val m = minutes.toInt()
    val h = (m / 60) % 24
    val text = "%d:%02d".format(h, m % 60)
    return if (m >= 1440) "$text (+1 j)" else text
}

fun formatDuration(minutes: Int): String =
    if (minutes < 60) "$minutes min" else "%d h %02d".format(minutes / 60, minutes % 60)

val MODE_NAMES = listOf("Métro", "RER", "Transilien", "Tram", "Bus", "Téléphérique", "TER", "Intercités", "Car", "TGV")

fun modeName(mode: UInt): String = MODE_NAMES.getOrElse(mode.toInt()) { "?" }

fun lineColor(l: LineInfo): Color = Color(0xFF000000 or l.color.toLong())

fun lineTextColor(l: LineInfo): Color = Color(0xFF000000 or l.textColor.toLong())

/** Libellé court : « Métro 4 », « RER B », « Bus 38 (remplacement) ». */
fun lineLabel(l: LineInfo): String {
    val base = when (l.mode.toInt()) {
        1, 2 -> "${modeName(l.mode)} ${l.shortName}"
        6 -> "TER"
        7 -> "Intercités"
        8 -> if (isTer(l)) "Car TER" else "Car ${l.shortName}"
        // « TGV INOUI » ou « OUIGO ».
        9 -> l.shortName
        else -> "${modeName(l.mode)} ${l.shortName}"
    }
    return if (l.replacement) "$base (bus de remplacement)" else base
}

/**
 * Train ou car TER. Son code SNCF (« P13 » : Proxi 13, « C » : Citi, « K » : Krono) n'est pas
 * affiché comme un nom de ligne : il parle peu aux voyageurs, et le même sert à plusieurs
 * lignes de régions différentes.
 */
fun isTer(l: LineInfo): Boolean = l.mode == 6u || l.network == "TER"

/** Réseau d'une ligne hors Île-de-France (« Réseau Rémi »), sauf si son nom le dit déjà. */
fun networkLabel(l: LineInfo): String? =
    l.network.takeIf { it.isNotBlank() && !isTer(l) && l.mode != MODE_TGV }?.let { "Réseau $it" }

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
    8 -> if (isTer(l)) "Car TER" else "Car ${l.shortName}"
    6 -> "TER"
    else -> l.shortName
}

/** Pastilles d'une gare : une seule « TER », « Car TER », « TGV INOUI » ou « OUIGO », quel que soit le nombre de lignes. */
fun badgeLines(lines: List<LineInfo>): List<LineInfo> = lines.distinctBy { if (isTer(it) || it.mode == MODE_TGV) badgeText(it) else it.idx }

/** « dans 3 min », « 14:32 » au-delà d'une heure. */
fun formatWait(minutesUntil: Int, depart: UInt): String = when {
    minutesUntil <= 0 -> "à quai"
    minutesUntil < 60 -> "$minutesUntil min"
    else -> formatTime(depart)
}

fun formatDistance(m: Double): String =
    if (m < 1000) "${(m / 10).toInt() * 10} m" else "%.1f km".format(m / 1000).replace('.', ',')

/** Gares parisiennes des grandes lignes : leur nom sans « Paris » (« Gare de Lyon ») prêterait à confusion. */
private val PARIS_TERMINI = setOf(
    "Gare de Lyon", "Gare de l'Est", "Gare du Nord", "Gare Montparnasse", "Gare d'Austerlitz", "Gare Saint-Lazare", "Bercy",
)

/**
 * Phrase pour la barre de recherche de SNCF Connect, qui comprend « Lyon Toulouse le 3 mars à 19h »
 * (sncf-connect.com/outils/moteur-de-recherche) : « De Paris à Metz le 28 décembre à 18h40 ».
 */
fun sncfSearch(from: String?, to: String?, dayOffset: Int, depart: Int, today: LocalDate = LocalDate.now(LOCAL_ZONE)): String? {
    if (from == null || to == null) return null
    fun place(name: String) = if (name in PARIS_TERMINI) "Paris" else name
    val day = today.plusDays(dayOffset + (depart / 1440).toLong())
    val date = day.format(DateTimeFormatter.ofPattern("d MMMM", Locale.FRANCE))
    val time = "%dh%02d".format(depart / 60 % 24, depart % 60)
    return "De ${place(from)} à ${place(to)} le $date à $time"
}
