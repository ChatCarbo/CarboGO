package io.github.chatcarbo.carbogo

import io.github.chatcarbo.carbogo.core.CarboGo
import io.github.chatcarbo.carbogo.core.LineInfo
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** Un réseau concerne un lieu s'il y a un arrêt à moins de cette distance. */
private const val NEAR_M = 800.0

private val DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy")

/** Parmi les réseaux [ended] (dernier jour d'horaires publiés), ceux qui ont un arrêt près de l'un de ces lieux. */
fun endedNear(c: CarboGo, points: List<GeoPoint>, ended: Map<String, LocalDate>, lines: Map<UInt, LineInfo>): Map<String, LocalDate> {
    if (ended.isEmpty()) return emptyMap()
    val here = points.flatMap { p -> c.nearby(p.lat, p.lon, NEAR_M, 50u) }
        .flatMap { it.station.lines }.mapNotNull { lines[it]?.network }.toSet()
    return ended.filterKeys { it in here }
}

/** « DK'Bus : horaires non disponibles après le 31/12/2026. » pour les réseaux arrêtés avant [day] ; null s'il n'y en a pas. */
fun endedNote(near: Map<String, LocalDate>, day: LocalDate): String? {
    val gone = near.filterValues { it.isBefore(day) }
    if (gone.isEmpty()) return null
    return gone.entries.sortedBy { it.key }.groupBy({ it.value }, { it.key }).toSortedMap()
        .map { (last, names) -> "${names.joinToString(", ")} : horaires non disponibles après le ${last.format(DAY)}." }
        .joinToString(" ") + if (gone.size == 1) " Le réseau n'a pas encore publié la suite." else " Ces réseaux n'ont pas encore publié la suite."
}
