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

    /**
     * Au-delà, le voyageur a quitté le chemin : pendant le recalcul, la consigne
     * dit « Recalcul du chemin… » au lieu de rester figée sur la manœuvre d'avant.
     * Jamais de demi-tour imposé (retours terrain du 19/12).
     */
    const val OFF_M = 30.0

    fun compute(
        path: List<GeoPoint>,
        steps: List<WalkStep>,
        p: GeoPoint,
        dest: String,
        /** Minutes par mètre, d'après la durée prévue de la marche. */
        pace: Double,
        /** Un nouveau chemin est en cours de calcul depuis la position. */
        rerouting: Boolean = false,
    ): WalkNav? {
        if (path.size < 2) return null
        val fix = project(p, path)
        val total = length(path)
        val remaining = (total - fix.along).coerceAtLeast(0.0)
        val minutes = kotlin.math.ceil(remaining * pace).toInt().coerceAtLeast(1)
        // Hors du chemin, nouveau chemin en calcul : pas de flèche vers l'ancien chemin.
        if (fix.offM > OFF_M && rerouting) {
            return WalkNav(0, 0, REROUTING, null, remaining.toInt(), minutes)
        }
        // Prochaine manœuvre : la première étape (hors départ) encore devant.
        val next = steps.drop(1).map { it to project(it.at, path).along }
            .firstOrNull { (_, at) -> at > fix.along + 3 }
        if (next == null || next.first.type == "arrive") {
            return WalkNav(null, remaining.toInt(), tr("Arrivée : $dest", "Arrive at $dest"), null, remaining.toInt(), minutes)
        }
        val (step, at) = next
        val (turn, action) = maneuver(step)
        return WalkNav(turn, (at - fix.along).toInt(), action, streetName(step.name), remaining.toInt(), minutes)
    }

    /** Consigne affichée le temps de calculer un nouveau chemin. */
    val REROUTING: String get() = tr("Recalcul du chemin…", "Recalculating the route…")

    /** Angle de la flèche et consigne en français. */
    fun maneuver(s: WalkStep): Pair<Int, String> {
        val m = s.modifier.lowercase()
        if (s.type == "roundabout" || s.type == "rotary") return 0 to tr("Au rond-point, continue", "At the roundabout, continue")
        return when (m) {
            "left" -> -90 to tr("Tourne à gauche", "Turn left")
            "right" -> 90 to tr("Tourne à droite", "Turn right")
            "slight left" -> -45 to tr("Légèrement à gauche", "Bear left")
            "slight right" -> 45 to tr("Légèrement à droite", "Bear right")
            "sharp left" -> -135 to tr("Tourne franchement à gauche", "Turn sharp left")
            "sharp right" -> 135 to tr("Tourne franchement à droite", "Turn sharp right")
            "uturn" -> 180 to tr("Fais demi-tour", "Turn around")
            else -> 0 to tr("Continue tout droit", "Continue straight ahead")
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

    /** Cap (degrés, 0 = nord, sens horaire) de `a` vers `b`. */
    fun bearing(a: GeoPoint, b: GeoPoint): Double {
        val k = cos(Math.toRadians(a.lat))
        val dx = (b.lon - a.lon) * k * 111_320.0
        val dy = (b.lat - a.lat) * 110_540.0
        return (Math.toDegrees(kotlin.math.atan2(dx, dy)) + 360) % 360
    }

    /** Angle de `target` vu depuis le cap `heading`, entre -180 et 180 (négatif = à gauche). */
    fun relative(heading: Double, target: Double): Int {
        var d = (target - heading) % 360
        if (d > 180) d -= 360
        if (d < -180) d += 360
        return d.toInt()
    }

    /** Point à `meters` mètres de `p`, au cap `bearingDeg` (0 = nord). */
    fun offset(p: GeoPoint, bearingDeg: Double, meters: Double): GeoPoint {
        val a = Math.toRadians(bearingDeg)
        val k = cos(Math.toRadians(p.lat))
        return GeoPoint(p.lat + meters * kotlin.math.cos(a) / 110_540.0, p.lon + meters * kotlin.math.sin(a) / (111_320.0 * k))
    }

    /**
     * Chemin recalculé : on garde celui qui part devant soi (par un point à 40 m
     * dans le sens de marche) s'il ne rallonge pas de plus de 150 m ou 25 %.
     */
    fun preferForward(directM: Double, forwardM: Double): Boolean =
        forwardM <= directM + maxOf(150.0, directM * 0.25)

    /** Distance devant soi du point de passage d'un chemin recalculé. */
    const val AHEAD_M = 40.0

    /** Point du chemin à `along` mètres du début. */
    fun pointAt(path: List<GeoPoint>, along: Double): GeoPoint {
        var walked = 0.0
        for (i in 0 until path.size - 1) {
            val a = path[i]
            val b = path[i + 1]
            val seg = distanceM(a, b)
            if (walked + seg >= along && seg > 0) {
                val t = (along - walked) / seg
                return GeoPoint(a.lat + t * (b.lat - a.lat), a.lon + t * (b.lon - a.lon))
            }
            walked += seg
        }
        return path.last()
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

/** Position par rapport au chemin à pied ou à vélo suivi. */
enum class WalkOff { ON, OFF, UNSURE }

/**
 * Écart au chemin à pied ou à vélo, compte tenu de la précision annoncée par le GPS :
 * hors du chemin au-delà de 30 m quand la position est assez précise pour l'affirmer,
 * sur le chemin à moins de 20 m. Entre les deux (ou position trop floue), on ne
 * conclut pas : le compte d'écarts n'est ni augmenté ni remis à zéro.
 * L'écart est mesuré à la marche (ou au vélo) en cours du guidage, même près
 * d'une gare où le tracé du train passe plus près (retour du 19/12 à Épernon).
 */
fun walkOffVerdict(offM: Double, accuracyM: Double): WalkOff = when {
    offM >= WalkNavigator.OFF_M && offM >= accuracyM -> WalkOff.OFF
    offM < 20 -> WalkOff.ON
    else -> WalkOff.UNSURE
}

/** Recalcul : deux positions de suite hors du chemin, et 8 s au moins depuis le précédent. */
fun shouldRerouteWalk(offFixes: Int, sinceLastMs: Long): Boolean = offFixes >= 2 && sinceLastMs > 8_000
