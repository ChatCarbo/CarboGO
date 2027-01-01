package io.github.chatcarbo.carbogo

import io.github.chatcarbo.carbogo.core.ExitInfo
import io.github.chatcarbo.carbogo.core.LegInfo

/** Sortie à prendre dans la gare où l'on descend, quand les horaires la connaissent. */
object StationExit {
    /** À cette distance de la sortie, on est dehors. */
    private const val OUT_M = 30.0

    /** Temps laissé pour remonter à la rue, en minutes après l'heure de descente. */
    private const val CLIMB_MIN = 5

    /** « Sortie 4, boulevard Voltaire », « Sortie 4 » ou « Sortie place de la Gare ». */
    fun label(e: ExitInfo): String = short(e) + if (e.code.isNotEmpty() && e.name.isNotEmpty()) ", ${e.name}" else ""

    /** Le même au milieu d'une phrase : « sortie 4, boulevard Voltaire ». */
    fun inline(e: ExitInfo): String = label(e).replaceFirstChar(Char::lowercase)

    /** Le numéro seul s'il existe, sinon le nom. */
    fun short(e: ExitInfo): String = e.code.ifEmpty { e.name }.let { tr("Sortie $it", "Exit $it") }

    /**
     * Encore dans la gare, d'où la position est imprécise : on montre la sortie, sans suivre le
     * chemin dans les rues ni juger un écart. `walk` est la marche d'origine, qui part de la
     * sortie, et `path` le chemin affiché, recalculé ou non.
     */
    fun inside(walk: LegInfo, station: GeoPoint, path: List<GeoPoint>, here: GeoPoint, now: Int): Boolean {
        walk.exit ?: return false
        val exit = walk.path.firstOrNull()?.let { GeoPoint(it.lat, it.lon) } ?: return false
        if (now > walk.depart.toInt() + CLIMB_MIN || distanceM(here, exit) <= OUT_M) return false
        // Chemin recalculé depuis une autre position : le voyageur est dehors.
        if (path.size >= 2) {
            if (distanceM(path.first(), exit) > OUT_M) return false
            val fix = WalkNavigator.project(here, path)
            if (fix.along > OUT_M && fix.offM <= WalkNavigator.OFF_M) return false
        }
        return distanceM(here, station) <= distanceM(exit, station) + OUT_M
    }
}
