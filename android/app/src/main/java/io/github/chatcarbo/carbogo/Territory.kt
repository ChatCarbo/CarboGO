package io.github.chatcarbo.carbogo

import java.time.ZoneId

/**
 * Heure du trajet. Les horaires d'un réseau sont en heure locale ; l'app calcule donc
 * dans l'heure du territoire où l'on part : à La Réunion, « maintenant » n'est pas
 * l'heure de Paris. Aucun trajet ne relie deux territoires.
 */
object Territory {
    private class Place(val area: MapBox, val zone: ZoneId)

    /** Larges rectangles autour des îles et de la Guyane. */
    private val overseas = listOf(
        Place(MapBox(south = 15.7, west = -62.0, north = 16.7, east = -60.8), ZoneId.of("America/Guadeloupe")),
        Place(MapBox(south = 14.2, west = -61.5, north = 15.1, east = -60.6), ZoneId.of("America/Martinique")),
        Place(MapBox(south = 2.0, west = -54.8, north = 6.0, east = -51.4), ZoneId.of("America/Cayenne")),
        Place(MapBox(south = -21.6, west = 55.0, north = -20.6, east = 56.0), ZoneId.of("Indian/Reunion")),
        Place(MapBox(south = -13.2, west = 44.8, north = -12.4, east = 45.5), ZoneId.of("Indian/Mayotte")),
        Place(MapBox(south = -23.0, west = 163.5, north = -19.5, east = 168.2), ZoneId.of("Pacific/Noumea")),
    )

    @Volatile
    private var current: ZoneId = PARIS

    /** Heure du dernier lieu de départ connu. */
    val zone: ZoneId get() = current

    fun zoneAt(p: GeoPoint): ZoneId =
        overseas.firstOrNull { p.lat in it.area.south..it.area.north && p.lon in it.area.west..it.area.east }?.zone ?: PARIS

    /** Le départ est en [p] : vrai si l'heure de l'app change. */
    fun follow(p: GeoPoint): Boolean {
        val next = zoneAt(p)
        if (next == current) return false
        current = next
        return true
    }

    /** Au lancement : l'heure du dernier usage, avant même de connaître la position. */
    fun restore(id: String?) {
        current = overseas.map { it.zone }.firstOrNull { it.id == id } ?: PARIS
    }
}

/** Heure et jour des trajets : ceux du lieu de départ. */
internal val LOCAL_ZONE: ZoneId get() = Territory.zone
