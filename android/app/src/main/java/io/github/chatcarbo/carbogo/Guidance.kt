package io.github.chatcarbo.carbogo

import io.github.chatcarbo.carbogo.core.LegInfo
import io.github.chatcarbo.carbogo.core.LegType
import io.github.chatcarbo.carbogo.core.PlanInfo
import io.github.chatcarbo.carbogo.ui.formatTime

/** Alerte du guidage (notification qui sonne), émise une seule fois par clé. */
data class GuideAlert(val key: String, val title: String, val text: String)

/**
 * Où en est le voyageur : étape en cours et consigne, pour la carte en haut du
 * détail et la notification permanente pendant « Y aller ».
 */
data class GuideState(
    val leg: Int,
    val title: String,
    val text: String,
    /** En véhicule : arrêts restant avant la descente (null hors véhicule). */
    val stopsLeft: Int? = null,
    val alerts: List<GuideAlert> = emptyList(),
)

/**
 * Guidage pas à pas, calculé hors ligne à partir des horaires du trajet :
 * heures de passage à chaque gare (`LegInfo.times`) et, quand le GPS capte
 * (en surface), la gare la plus proche du tracé. Sous terre, sans GPS, la
 * progression suit l'horaire.
 *
 * Alertes : « Départ dans 2 min » avant chaque montée, « Descends à la
 * prochaine » une gare avant la descente, avec la correspondance suivante.
 */
object Guidance {
    /** Avance de l'alerte de départ, en minutes. */
    private const val DEPART_WARN = 2

    fun compute(
        plan: PlanInfo,
        now: Int,
        position: GeoPoint?,
        name: (UInt?) -> String,
        line: (UInt?) -> String,
        fired: Set<String>,
        /** Passage en direct correspondant au départ de l'étape, s'il est connu. */
        visit: (LegInfo) -> Visit? = { null },
    ): GuideState {
        val legs = plan.legs
        val alerts = ArrayList<GuideAlert>()
        val dir = { l: LegInfo -> l.direction?.let { "direction ${name(it)}" } ?: "" }
        // « · voie 2 · train long », d'après les passages en direct.
        val quay = { l: LegInfo -> visit(l)?.let(::quayText).orEmpty() }
        // « · monte en queue de rame » pour la correspondance suivante.
        val place = { l: LegInfo -> Crowd.placement(l)?.let { " · monte $it" }.orEmpty() }

        // Alertes de départ : la prochaine montée, deux minutes avant.
        legs.forEachIndexed { i, l ->
            if (l.kind != LegType.RIDE) return@forEachIndexed
            val dep = l.depart.toInt()
            val key = "depart-$i"
            if (key !in fired && now in (dep - DEPART_WARN)..dep && current(legs, now, position) <= i) {
                alerts += GuideAlert(key, "${line(l.line)} dans ${(dep - now).coerceAtLeast(0)} min", "${dir(l)} · départ de ${name(l.fromStation)} à ${formatTime(l.depart)}${quay(l)}${place(l)}")
            }
        }

        val i = current(legs, now, position)
        if (i >= legs.size) {
            return GuideState(legs.lastIndex, "Arrivée", "Vous êtes arrivé à ${formatTime(plan.arrive)}.", alerts = alerts)
        }
        val leg = legs[i]
        val nextRide = legs.drop(i + 1).firstOrNull { it.kind == LegType.RIDE }
        val thenRide = nextRide?.let { "puis ${line(it.line)} ${dir(it)} à ${formatTime(it.depart)}${quay(it)}" }
        return when (leg.kind) {
            LegType.RIDE -> {
                val dep = leg.depart.toInt()
                if (now < dep) {
                    val wait = dep - now
                    GuideState(
                        i,
                        "${line(leg.line)} ${dir(leg)}",
                        "Départ de ${name(leg.fromStation)} à ${formatTime(leg.depart)}" + (if (wait > 0) " (dans $wait min)" else " (maintenant)") + quay(leg) + place(leg),
                        alerts = alerts,
                    )
                } else {
                    val at = position(leg, now, position)
                    val left = (leg.stations.size - 1 - at).coerceAtLeast(1)
                    val to = name(leg.toStation)
                    val text = if (left <= 1) {
                        "Descends à la prochaine : $to (${formatTime(leg.arrive)})"
                    } else {
                        "Descends à $to dans $left arrêts (${formatTime(leg.arrive)}) · prochain arrêt : ${name(leg.stations.getOrNull(at + 1))}"
                    }
                    val key = "prochaine-$i"
                    if (left <= 1 && key !in fired && now <= leg.arrive.toInt() + 1) {
                        alerts += GuideAlert(key, "Descends à la prochaine", to + (thenRide?.let { " · $it" } ?: ""))
                    }
                    GuideState(i, "${line(leg.line)} ${dir(leg)}", text, stopsLeft = left, alerts = alerts)
                }
            }
            LegType.TRANSFER -> GuideState(
                i,
                "Correspondance à ${name(leg.fromStation)}",
                thenRide?.replaceFirstChar { it.uppercase() } ?: "Suivez la signalétique.",
                alerts = alerts,
            )
            LegType.BIKE -> GuideState(
                i,
                "À vélo",
                "Environ ${(leg.arrive.toInt() - now).coerceAtLeast(1)} min" + (thenRide?.let { " · $it" } ?: " · arrivée prévue à ${formatTime(plan.arrive)}"),
                alerts = alerts,
            )
            LegType.WALK -> {
                val dest = leg.toStation?.let { name(it) } ?: "l'arrivée"
                val minutes = (leg.arrive.toInt() - now).coerceAtLeast(1)
                GuideState(
                    i,
                    "À pied jusqu'à $dest",
                    "Environ $minutes min" + (thenRide?.let { " · $it" } ?: " · arrivée prévue à ${formatTime(plan.arrive)}"),
                    alerts = alerts,
                )
            }
        }
    }

    /** « · voie 2 · train long » ; le mot « quai » ou « voie » quand PRIM le donne déjà. */
    fun quayText(v: Visit): String {
        val parts = ArrayList<String>()
        v.platform?.trim()?.takeIf { it.isNotEmpty() }?.let { q ->
            parts += if (q.first().isLetter() && q.length > 3) q else "voie $q"
        }
        v.length?.let { parts += "train $it" }
        return parts.joinToString("") { " · $it" }
    }

    /**
     * Étape en cours : la première qui n'est pas terminée à l'heure dite.
     * En véhicule, le GPS peut avancer l'horaire (train en avance, ou gare déjà
     * atteinte), jamais le reculer.
     */
    private fun current(legs: List<LegInfo>, now: Int, p: GeoPoint?): Int {
        for ((i, l) in legs.withIndex()) {
            if (now < l.arrive.toInt()) {
                if (l.kind == LegType.RIDE && p != null && now >= l.depart.toInt() && l.stations.size >= 2) {
                    // Descendu à la gare d'arrivée et déjà ailleurs : étape suivante.
                    val end = l.path.last()
                    if (distanceM(p, GeoPoint(end.lat, end.lon)) < 120 && position(l, now, p) >= l.stations.size - 1) continue
                }
                return i
            }
        }
        return legs.size
    }

    /** Indice de la dernière gare atteinte dans l'étape en véhicule. */
    private fun position(leg: LegInfo, now: Int, p: GeoPoint?): Int {
        val byTime = leg.times.indexOfLast { it.toInt() <= now }.coerceAtLeast(0)
        if (p == null || leg.path.size != leg.stations.size) return byTime
        // En surface : la gare la plus proche, à moins de 250 m, si elle est plus loin que l'horaire.
        val near = leg.path.indices.minByOrNull { distanceM(p, GeoPoint(leg.path[it].lat, leg.path[it].lon)) } ?: return byTime
        val d = distanceM(p, GeoPoint(leg.path[near].lat, leg.path[near].lon))
        return if (d < 250 && near > byTime) near else byTime
    }
}

/** Distance (m) à vol d'oiseau entre deux points (haversine). */
fun distanceM(a: GeoPoint, b: GeoPoint): Double {
    val r = 6_371_000.0
    val dLat = Math.toRadians(b.lat - a.lat)
    val dLon = Math.toRadians(b.lon - a.lon)
    val h = kotlin.math.sin(dLat / 2).let { it * it } +
        kotlin.math.cos(Math.toRadians(a.lat)) * kotlin.math.cos(Math.toRadians(b.lat)) * kotlin.math.sin(dLon / 2).let { it * it }
    return 2 * r * kotlin.math.asin(kotlin.math.sqrt(h))
}
