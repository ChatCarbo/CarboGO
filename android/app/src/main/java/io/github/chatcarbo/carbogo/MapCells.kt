package io.github.chatcarbo.carbogo

import kotlin.math.PI
import kotlin.math.asinh
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.tan

/**
 * Un morceau de la carte hors ligne (.github/scripts/decouper-carte.py), désigné par sa
 * tuile de repère : [BASE] (vue d'ensemble), un carré d'environ 50 km ([zoom] = [AREA],
 * tuiles des zooms 9 à 12) ou un carré d'environ 6 km ([STREETS], zoom 13).
 */
data class MapCell(val zoom: Int, val x: Int, val y: Int) {
    /** Le carré de zoom [at], plus grand, qui contient celui-ci. */
    fun parent(at: Int) = MapCell(at, x shr (zoom - at), y shr (zoom - at))

    companion object {
        const val AREA = 9
        const val STREETS = 12
        val BASE = MapCell(0, 0, 0)

        fun at(p: GeoPoint, zoom: Int) = MapCell(zoom, floor(tileX(p.lon, zoom)).toInt(), floor(tileY(p.lat, zoom)).toInt())

        /** Morceaux qui touchent le carré de [margin] mètres autour de [p]. */
        fun around(p: GeoPoint, zoom: Int, margin: Double): List<MapCell> {
            val dLat = margin / 111_320.0
            val dLon = dLat / cos(p.lat * PI / 180)
            return inside(MapBox(p.lat - dLat, p.lon - dLon, p.lat + dLat, p.lon + dLon), zoom)
        }

        fun inside(b: MapBox, zoom: Int): List<MapCell> {
            val xs = floor(tileX(b.west, zoom)).toInt()..floor(tileX(b.east, zoom)).toInt()
            val ys = floor(tileY(b.north, zoom)).toInt()..floor(tileY(b.south, zoom)).toInt()
            return ys.flatMap { y -> xs.map { x -> MapCell(zoom, x, y) } }
        }

        /** Morceaux traversés par une ligne brisée. */
        fun along(path: List<GeoPoint>, zoom: Int): Set<MapCell> {
            val out = LinkedHashSet<MapCell>()
            path.singleOrNull()?.let { out += at(it, zoom) }
            path.zipWithNext { a, b ->
                val (ax, ay) = tileX(a.lon, zoom) to tileY(a.lat, zoom)
                val (bx, by) = tileX(b.lon, zoom) to tileY(b.lat, zoom)
                // Un point tous les dixièmes de carré : aucun carré vraiment traversé n'est sauté.
                val steps = max(1, ceil(hypot(bx - ax, by - ay) * 10).toInt())
                for (i in 0..steps) {
                    val f = i.toDouble() / steps
                    out += MapCell(zoom, floor(ax + (bx - ax) * f).toInt(), floor(ay + (by - ay) * f).toInt())
                }
            }
            return out
        }

        private fun tileX(lon: Double, zoom: Int): Double = (lon + 180) / 360 * (1 shl zoom)

        private fun tileY(lat: Double, zoom: Int): Double =
            (1 - asinh(tan(lat.coerceIn(-85.0, 85.0) * PI / 180)) / PI) / 2 * (1 shl zoom)
    }
}

/** Partie visible de la carte. */
data class MapBox(val south: Double, val west: Double, val north: Double, val east: Double)

/** Autour de la position, assez pour marcher et pour les gares voisines. */
private const val HERE_M = 3_000.0

/** Autour des gares et des marches d'un trajet. */
private const val STOP_M = 1_000.0

/**
 * Au-delà, un trajet ne garde ses rues qu'autour des gares où l'on monte et descend : le
 * reste du parcours (long trajet en train) se contente de la carte des environs.
 */
private const val MAX_RIDE_CELLS = 60

/** Trajet régional : au plus ce nombre de carrés de 50 km. */
private const val MAX_AREAS = 9

/** Ce que la carte doit couvrir : la position, le trajet ouvert, puis les favoris et les régions choisies. */
data class MapNeed(
    val here: GeoPoint? = null,
    /** Étapes du trajet ouvert : tracé, et vrai pour une marche ou un vélo. */
    val legs: List<Pair<List<GeoPoint>, Boolean>> = emptyList(),
    /** Gares et lieux favoris. */
    val places: List<GeoPoint> = emptyList(),
    /** Trajets favoris : départ et arrivée. */
    val trips: List<Pair<GeoPoint, GeoPoint>> = emptyList(),
    /** Régions choisies en entier : après tout le reste. */
    val regions: List<MapRegion> = emptyList(),
) {
    /** Morceaux à garder, les plus utiles d'abord. */
    fun cells(): List<MapCell> {
        val out = LinkedHashSet<MapCell>()
        out += MapCell.BASE
        fun streets(p: GeoPoint, margin: Double) {
            out += MapCell.around(p, MapCell.AREA, margin)
            out += MapCell.around(p, MapCell.STREETS, margin)
        }
        here?.let { streets(it, HERE_M) }
        legs.forEach { (path, slow) ->
            listOfNotNull(path.firstOrNull(), path.lastOrNull()).forEach { streets(it, STOP_M) }
            out += MapCell.along(path, MapCell.AREA)
            if (slow) out += MapCell.along(path, MapCell.STREETS)
        }
        // Tout le trajet à l'écran : les environs aussi, si l'ensemble reste régional.
        legs.flatMap { it.first }.takeIf { it.isNotEmpty() }?.let { all ->
            val box = MapBox(all.minOf { it.lat }, all.minOf { it.lon }, all.maxOf { it.lat }, all.maxOf { it.lon })
            MapCell.inside(box, MapCell.AREA).takeIf { it.size <= MAX_AREAS }?.let(out::addAll)
        }
        val rides = legs.filter { !it.second }.flatMap { MapCell.along(it.first, MapCell.STREETS) }.toSet()
        if (rides.size <= MAX_RIDE_CELLS) out += rides
        places.forEach { streets(it, STOP_M) }
        trips.forEach { (a, b) ->
            streets(a, STOP_M)
            streets(b, STOP_M)
            out += MapCell.along(listOf(a, b), MapCell.AREA)
        }
        regions.forEach { out += it.cells }
        return out.toList()
    }
}

/**
 * La carte présente sur le téléphone : son style, les morceaux qu'elle contient et le zoom
 * de ses tuiles les plus détaillées ([top]).
 */
class OfflineView(private val template: String, private val cells: Set<MapCell>, private val top: Int = STREET_ZOOM) {
    /** Style MapLibre. Au-delà de [maxZoom], les tuiles sont agrandies au lieu de manquer. */
    fun style(maxZoom: Int): String = template.replace("\"{ZOOM}\"", min(maxZoom, top).toString())

    /** Zoom jusqu'où la carte est complète au point [p]. */
    fun depth(p: GeoPoint): Int = when {
        MapCell.at(p, MapCell.AREA) !in cells -> BASE_ZOOM
        MapCell.at(p, MapCell.STREETS) !in cells -> AREA_ZOOM
        else -> FULL_ZOOM
    }

    /** Vrai si rien ne manque pour afficher [box] à ce [zoom]. */
    fun covers(box: MapBox, zoom: Double): Boolean {
        val need = when {
            zoom < BASE_ZOOM + 1 -> return MapCell.BASE in cells
            zoom < AREA_ZOOM + 1 -> MapCell.AREA
            else -> MapCell.STREETS
        }
        return MapCell.inside(box, need).all { it in cells }
    }

    companion object {
        const val BASE_ZOOM = 8
        const val AREA_ZOOM = 12

        /** Tuiles des rues : elles contiennent tout, MapLibre les agrandit au-delà. */
        const val STREET_ZOOM = 13

        /** Toutes les rues sont là. */
        const val FULL_ZOOM = 14
    }
}

/** Fond de carte affiché : celui du téléphone ([view]) jusqu'à [maxZoom], ou celui en ligne ([view] nul). */
data class MapGround(val view: OfflineView?, val maxZoom: Int = OfflineView.FULL_ZOOM) {
    companion object {
        val ONLINE = MapGround(null)

        /**
         * Choisit le fond pour la vue [box]. La carte du téléphone sert dès qu'elle couvre
         * tout ; sinon la carte en ligne s'il y a du réseau ; sinon la carte du téléphone,
         * agrandie là où les rues manquent.
         *
         * [shown] : fond déjà affiché, gardé tant qu'il convient, pour ne pas recharger la
         * carte sous les doigts. [follow] : pendant « Y aller », la position suffit à garder
         * la carte du téléphone, même si un bord de l'écran dépasse.
         */
        fun pick(shown: MapGround?, latest: OfflineView?, box: MapBox, zoom: Double, online: Boolean, follow: Boolean): MapGround {
            val center = GeoPoint((box.south + box.north) / 2, (box.west + box.east) / 2)
            fun fits(v: OfflineView) = v.covers(box, zoom) || follow && v.depth(center) == OfflineView.FULL_ZOOM
            // La carte vient d'être supprimée du téléphone : ne plus s'en servir.
            val kept = shown?.takeIf { latest != null || it.view == null }
            if (online && kept == ONLINE && !follow) return ONLINE
            kept?.view?.let { if (kept.maxZoom == OfflineView.FULL_ZOOM && fits(it)) return kept }
            if (latest == null) return ONLINE
            if (fits(latest)) return MapGround(latest)
            if (online) return ONLINE
            return MapGround(latest, latest.depth(center))
        }
    }
}
