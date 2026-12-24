package io.github.chatcarbo.carbogo

import kotlin.math.PI
import kotlin.math.asinh
import kotlin.math.floor
import kotlin.math.tan

/**
 * Un morceau de la carte publiée (.github/scripts/decouper-carte.py), désigné par sa
 * tuile de repère : [BASE] (vue d'ensemble), un carré d'environ 50 km ([zoom] = [AREA],
 * tuiles des zooms 9 à 12) ou un carré d'environ 6 km ([STREETS], zooms 13 et 14).
 */
data class MapCell(val zoom: Int, val x: Int, val y: Int) {
    companion object {
        const val AREA = 9
        const val STREETS = 12
        val BASE = MapCell(0, 0, 0)

        fun inside(b: MapBox, zoom: Int): List<MapCell> {
            val xs = floor(tileX(b.west, zoom)).toInt()..floor(tileX(b.east, zoom)).toInt()
            val ys = floor(tileY(b.north, zoom)).toInt()..floor(tileY(b.south, zoom)).toInt()
            return ys.flatMap { y -> xs.map { x -> MapCell(zoom, x, y) } }
        }

        private fun tileX(lon: Double, zoom: Int): Double = (lon + 180) / 360 * (1 shl zoom)

        private fun tileY(lat: Double, zoom: Int): Double =
            (1 - asinh(tan(lat.coerceIn(-85.0, 85.0) * PI / 180)) / PI) / 2 * (1 shl zoom)
    }
}

/** Rectangle de carte, en degrés. */
data class MapBox(val south: Double, val west: Double, val north: Double, val east: Double) {
    /** Tous les morceaux qui couvrent ce rectangle. */
    fun cells(): List<MapCell> = listOf(MapCell.BASE) + MapCell.inside(this, MapCell.AREA) + MapCell.inside(this, MapCell.STREETS)

    companion object {
        /** Île-de-France et gares desservies au-delà, avec environ 5 km de marge (emprise de carte-idf.zip). */
        val IDF = MapBox(south = 47.915, west = 1.079, north = 49.505, east = 3.631)
    }
}
