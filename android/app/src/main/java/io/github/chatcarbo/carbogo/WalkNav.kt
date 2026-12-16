package io.github.chatcarbo.carbogo

import kotlin.math.cos

/**
 * Consigne de marche façon navigation : flèche de la prochaine manœuvre, distance
 * jusqu'à elle, rue suivante, et reste du chemin.
 *
 * `turn` : angle de la flèche en degrés (0 = tout droit, -90 = à gauche,
 * 90 = à droite, 180 = demi-tour), null à l'arrivée.
 */
data class WalkNav(
    val turn: Int?,
    val distanceM: Int,
    val action: String,
    val street: String?,
    val remainingM: Int,
    val minutes: Int,
)

/** Projection d'un point sur un chemin : distance parcourue (m), point projeté, écart (m). */
data class PathFix(val along: Double, val point: GeoPoint, val offM: Double)

object WalkNavigator {
    /** Au-delà, la position n'est pas posée sur le chemin (GPS ou vrai écart). */
    const val SNAP_M = 25.0

    fun compute(
        path: List<GeoPoint>,
        steps: List<WalkStep>,
        p: GeoPoint,
        dest: String,
        /** Minutes par mètre, d'après la durée prévue de la marche. */
        pace: Double,
    ): WalkNav? {
        if (path.size < 2) return null
        val fix = project(p, path)
        val total = length(path)
        val remaining = (total - fix.along).coerceAtLeast(0.0)
        val minutes = kotlin.math.ceil(remaining * pace).toInt().coerceAtLeast(1)
        // Prochaine manœuvre : la première étape (hors départ) encore devant.
        val next = steps.drop(1).map { it to project(it.at, path).along }
            .firstOrNull { (_, at) -> at > fix.along + 3 }
        if (next == null || next.first.type == "arrive") {
            return WalkNav(null, remaining.toInt(), "Arrivée : $dest", null, remaining.toInt(), minutes)
        }
        val (step, at) = next
        val (turn, action) = maneuver(step)
        return WalkNav(turn, (at - fix.along).toInt(), action, streetName(step.name), remaining.toInt(), minutes)
    }

    /** Angle de la flèche et consigne en français. */
    fun maneuver(s: WalkStep): Pair<Int, String> {
        val m = s.modifier.lowercase()
        if (s.type == "roundabout" || s.type == "rotary") return 0 to "Au rond-point, continue"
        return when (m) {
            "left" -> -90 to "Tourne à gauche"
            "right" -> 90 to "Tourne à droite"
            "slight left" -> -45 to "Légèrement à gauche"
            "slight right" -> 45 to "Légèrement à droite"
            "sharp left" -> -135 to "Tourne franchement à gauche"
            "sharp right" -> 135 to "Tourne franchement à droite"
            "uturn" -> 180 to "Fais demi-tour"
            else -> 0 to "Continue tout droit"
        }
    }

    private val TYPES = mapOf(
        "R" to "rue", "RUE" to "rue", "AV" to "avenue", "BD" to "boulevard", "PL" to "place",
        "QU" to "quai", "QUAI" to "quai", "ALL" to "allée", "CHE" to "chemin", "IMP" to "impasse",
        "PAS" to "passage", "SQ" to "square", "RTE" to "route", "CRS" to "cours", "SEN" to "sentier",
        "SENT" to "sentier", "VLA" to "villa", "CITE" to "cité", "ESP" to "esplanade", "CHS" to "chaussée",
        "PROM" to "promenade", "RPT" to "rond-point", "PARV" to "parvis", "GAL" to "galerie",
        "PONT" to "pont", "PTE" to "porte", "FG" to "faubourg", "CAR" to "carrefour", "HAM" to "hameau",
        "RES" to "résidence", "SENTE" to "sente", "VOIE" to "voie", "PARC" to "parc", "JARD" to "jardin",
    )
    private val SMALL = setOf("de", "du", "des", "la", "le", "les", "et", "aux", "au", "sur", "en", "sous", "a")

    /** « R DE RIVOLI » -> « rue de Rivoli » ; vide -> null. */
    fun streetName(raw: String): String? {
        val words = raw.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return null
        val out = words.mapIndexed { i, w ->
            val type = if (i == 0) TYPES[w.uppercase()] else null
            type ?: titleWord(w.lowercase(), first = false)
        }
        return out.joinToString(" ")
    }

    private fun titleWord(w: String, first: Boolean): String {
        if (!first && w in SMALL) return w
        // l'église, d'Orléans
        val apo = w.indexOf('\'')
        if (apo in 1..2) return w.substring(0, apo + 1) + titleWord(w.substring(apo + 1), first = true)
        return w.split('-').joinToString("-") { part -> part.replaceFirstChar { it.uppercase() } }
    }

    /** Longueur du chemin (m). */
    fun length(path: List<GeoPoint>): Double = path.zipWithNext { a, b -> distanceM(a, b) }.sum()

    /** Point du chemin le plus proche de `p`, en projection locale équirectangulaire. */
    fun project(p: GeoPoint, path: List<GeoPoint>): PathFix {
        val k = cos(Math.toRadians(p.lat))
        fun x(g: GeoPoint) = (g.lon - p.lon) * k * 111_320.0
        fun y(g: GeoPoint) = (g.lat - p.lat) * 110_540.0
        var best = PathFix(0.0, path.first(), Double.MAX_VALUE)
        var walked = 0.0
        for (i in 0 until path.size - 1) {
            val a = path[i]
            val b = path[i + 1]
            val ax = x(a); val ay = y(a)
            val dx = x(b) - ax; val dy = y(b) - ay
            val len2 = dx * dx + dy * dy
            val t = if (len2 == 0.0) 0.0 else ((-ax * dx - ay * dy) / len2).coerceIn(0.0, 1.0)
            val px = ax + t * dx
            val py = ay + t * dy
            val d = kotlin.math.sqrt(px * px + py * py)
            val seg = kotlin.math.sqrt(len2)
            if (d < best.offM) {
                best = PathFix(walked + t * seg, GeoPoint(a.lat + t * (b.lat - a.lat), a.lon + t * (b.lon - a.lon)), d)
            }
            walked += seg
        }
        return best
    }
}
