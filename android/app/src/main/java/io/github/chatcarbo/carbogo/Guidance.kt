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
    /** Consigne en grand sur la carte (« Descends dans 3 arrêts »), et le lieu en dessous. */
    val headline: String = title,
    val place: String = text,
    /** Correspondances serrées encore à venir. */
    val changes: List<TightChange> = emptyList(),
)

/**
 * Guidage pas à pas, calculé hors ligne à partir des horaires du trajet :
 * heures de passage à chaque gare (`LegInfo.times`) et, quand le GPS capte
 * (en surface), la gare la plus proche du tracé. Sous terre, sans GPS, la
 * progression suit l'horaire.
 *
 * Alertes : « Départ dans 2 min » avant chaque montée, « Descends à la
 * prochaine » une gare avant la descente, avec la correspondance suivante, et
 * une fois par correspondance qu'un retard annoncé menace.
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
        val dir = { l: LegInfo -> l.direction?.let { tr("direction ${name(it)}", "towards ${name(it)}") } ?: "" }
        // « · voie 2 · train long », d'après les passages en direct.
        val quay = { l: LegInfo -> visit(l)?.let(::quayText).orEmpty() }
        // « · monte en queue de rame » pour la correspondance suivante.
        val place = { l: LegInfo -> Crowd.placement(l)?.let { tr(" · monte $it", " · board $it") }.orEmpty() }

        // Retard annoncé en direct au départ de l'étape (min) : les heures théoriques
        // sont décalées d'autant, pour ne pas dire « Descends à la prochaine » trop tôt.
        val delay = { l: LegInfo -> visit(l)?.takeIf { !it.cancelled }?.delayMin?.coerceIn(-3, 60) ?: 0 }

        // Alertes de départ : la prochaine montée, deux minutes avant.
        legs.forEachIndexed { i, l ->
            if (l.kind != LegType.RIDE) return@forEachIndexed
            val dep = l.depart.toInt() + delay(l)
            val key = "depart-$i"
            if (key !in fired && now in (dep - DEPART_WARN)..dep && current(legs, now, position, delay) <= i) {
                alerts += GuideAlert(key, tr("${line(l.line)} dans ${(dep - now).coerceAtLeast(0)} min", "${line(l.line)} in ${(dep - now).coerceAtLeast(0)} min"), tr("${dir(l)} · départ de ${name(l.fromStation)} à ${formatTime(l.depart)}${quay(l)}${place(l)}", "${dir(l)} · leaves ${name(l.fromStation)} at ${formatTime(l.depart)}${quay(l)}${place(l)}"))
            }
        }

        var i = current(legs, now, position, delay)
        // À pied ou à vélo, seule la position dit l'arrivée ([ArrivalWatch]) : plus lent que prévu,
        // le voyageur est encore en chemin à l'heure d'arrivée.
        val overdue = i >= legs.size && ArrivalWatch.endsOnFoot(plan)
        if (overdue) i = legs.lastIndex
        if (i >= legs.size) {
            return GuideState(legs.lastIndex, tr("Arrivée", "To"), tr("Tu es arrivé à ${formatTime(plan.arrive)}.", "You arrived at ${formatTime(plan.arrive)}."), alerts = alerts)
        }
        val changes = Changes.of(legs, delay).filter { it.leg > i }
        changes.filter { it.risk != TightChange.Risk.TIGHT }.forEach { c ->
            val key = "change-${c.leg}-${c.risk}"
            if (key !in fired) alerts += GuideAlert(key, tr("${c.risk.title} à ${name(legs[c.leg].fromStation)}", "${c.risk.title} at ${name(legs[c.leg].fromStation)}"), listOfNotNull(line(legs[c.leg].line), c.detail.takeIf { it.isNotEmpty() }).joinToString(" · "))
        }
        val leg = legs[i]
        val nextRide = legs.drop(i + 1).firstOrNull { it.kind == LegType.RIDE }
        // Descente suivie de la dernière marche : la sortie à prendre.
        val exit = legs.getOrNull(i + 1)?.exit?.takeIf { leg.kind == LegType.RIDE } ?: leg.exit
        // Seulement celle de cette descente, sans répéter l'alerte d'un retard.
        val tight = if (changes.any { legs[it.leg] === nextRide && it.risk == TightChange.Risk.TIGHT }) tr(" · correspondance serrée", " · tight connection") else ""
        val thenRide = nextRide?.let { tr("puis ${line(it.line)} ${dir(it)} à ${formatTime(it.depart)}${quay(it)}", "then ${line(it.line)} ${dir(it)} at ${formatTime(it.depart)}${quay(it)}") }
        val state = when (leg.kind) {
            LegType.RIDE -> {
                val dep = leg.depart.toInt() + delay(leg)
                if (now < dep) {
                    val wait = dep - now
                    GuideState(
                        i,
                        "${line(leg.line)} ${dir(leg)}",
                        tr("Départ de ${name(leg.fromStation)} à ${formatTime(leg.depart)}", "Leaves ${name(leg.fromStation)} at ${formatTime(leg.depart)}") + (if (wait > 0) tr(" (dans $wait min)", " (in $wait min)") else tr(" (maintenant)", " (now)")) + quay(leg) + place(leg),
                        alerts = alerts,
                        headline = when {
                            wait >= 60 -> tr("Monte à ${formatTime(leg.depart)}", "Board at ${formatTime(leg.depart)}")
                            wait > 0 -> tr("Monte dans $wait min", "Board in $wait min")
                            else -> tr("Monte maintenant", "Board now")
                        },
                        place = listOf(name(leg.fromStation), dir(leg)).filter { it.isNotEmpty() }.joinToString(", ") + quay(leg) + place(leg),
                    )
                } else {
                    val late = delay(leg)
                    val at = position(leg, now - late, position)
                    val left = (leg.stations.size - 1 - at).coerceAtLeast(1)
                    val to = name(leg.toStation)
                    val text = if (left <= 1) {
                        tr("Descends à la prochaine : $to (${formatTime(leg.arrive)})", "Get off at the next stop: $to (${formatTime(leg.arrive)})")
                    } else {
                        tr("Descends à $to dans $left arrêts (${formatTime(leg.arrive)}) · prochain arrêt : ${name(leg.stations.getOrNull(at + 1))}", "Get off at $to in $left stops (${formatTime(leg.arrive)}) · next stop: ${name(leg.stations.getOrNull(at + 1))}")
                    }
                    val key = "prochaine-$i"
                    // Une minute avant l'arrivée au plus tard : les horaires à la minute peuvent
                    // donner la même heure à l'avant-dernière gare et au terminus de l'étape.
                    val soon = left <= 1 || now - late >= leg.arrive.toInt() - 1
                    if (soon && key !in fired && now - late <= leg.arrive.toInt() + 1) {
                        alerts += GuideAlert(key, tr("Descends à la prochaine", "Get off at the next stop"), to + (thenRide ?: exit?.let(StationExit::inline))?.let { " · $it" }.orEmpty() + tight)
                    }
                    GuideState(i, "${line(leg.line)} ${dir(leg)}", text, stopsLeft = left, alerts = alerts,
                        headline = if (left <= 1) tr("Descends à la prochaine", "Get off at the next stop") else tr("Descends dans $left arrêts", "Get off in $left stops"),
                        place = if (left <= 1 && exit != null) "$to · ${StationExit.short(exit).replaceFirstChar { it.lowercase() }}" else to,
                    )
                }
            }
            LegType.TRANSFER -> GuideState(
                i,
                tr("Correspondance à ${name(leg.fromStation)}", "Change at ${name(leg.fromStation)}"),
                thenRide?.replaceFirstChar { it.uppercase() } ?: tr("Suis la signalétique.", "Follow the signs."),
                alerts = alerts,
            )
            LegType.BIKE -> GuideState(
                i,
                tr("À vélo", "By bike"),
                if (overdue) tr("Arrivée prévue à ${formatTime(plan.arrive)}", "Arrival expected at ${formatTime(plan.arrive)}") else tr("Environ ${(leg.arrive.toInt() - now).coerceAtLeast(1)} min", "About ${(leg.arrive.toInt() - now).coerceAtLeast(1)} min") + (thenRide?.let { " · $it" } ?: tr(" · arrivée prévue à ${formatTime(plan.arrive)}", " · arrival expected at ${formatTime(plan.arrive)}")),
                alerts = alerts,
            )
            LegType.WALK -> {
                val dest = leg.toStation?.let { name(it) } ?: tr("l'arrivée", "your destination")
                val minutes = (leg.arrive.toInt() - now).coerceAtLeast(1)
                GuideState(
                    i,
                    exit?.let(StationExit::label) ?: tr("À pied jusqu'à $dest", "Walk to $dest"),
                    if (overdue) tr("Arrivée prévue à ${formatTime(plan.arrive)}", "Arrival expected at ${formatTime(plan.arrive)}") else tr("Environ $minutes min", "About $minutes min") + (thenRide?.let { " · $it" } ?: tr(" · arrivée prévue à ${formatTime(plan.arrive)}", " · arrival expected at ${formatTime(plan.arrive)}")),
                    alerts = alerts,
                )
            }
        }
        return state.copy(changes = changes)
    }

    /** « · voie 2 · train long » ; le mot « quai » ou « voie » quand PRIM le donne déjà. */
    fun quayText(v: Visit): String {
        val parts = ArrayList<String>()
        v.platform?.trim()?.takeIf { it.isNotEmpty() }?.let { q ->
            parts += if (q.first().isLetter() && q.length > 3) q else tr("voie $q", "platform $q")
        }
        v.length?.let { parts += if (Lang.en) (if (it == "court") "short train" else "long train") else "train $it" }
        return parts.joinToString("") { " · $it" }
    }

    /**
     * Étape en cours : la première qui n'est pas terminée à l'heure dite.
     * En véhicule, le GPS peut avancer l'horaire (train en avance, ou gare déjà
     * atteinte), jamais le reculer.
     */
    private fun current(legs: List<LegInfo>, now: Int, p: GeoPoint?, delay: (LegInfo) -> Int = { 0 }): Int {
        for ((i, l) in legs.withIndex()) {
            // En véhicule, l'étape dure jusqu'à l'arrivée retardée (+1 min pour laisser partir l'alerte).
            val end = l.arrive.toInt() + if (l.kind == LegType.RIDE) delay(l) + 1 else 0
            if (now < end) {
                // Marche terminée en avance : arrivé à la gare de l'étape suivante (à moins de
                // 60 m de son point de départ), on passe à la consigne du train. Le chemin à
                // pied s'arrête souvent dans la rue, à quelques dizaines de mètres du quai
                // (retour du 19/12 à Épernon : « Rejoins le chemin · Encore 0 m » sur le quai).
                if ((l.kind == LegType.WALK || l.kind == LegType.BIKE) && p != null && atNextStation(legs, i, p)) continue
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

    /** Distance d'arrivée à la gare de l'étape suivante. */
    const val AT_STATION_M = 60.0

    /** La position est à la gare où commence l'étape en véhicule qui suit la marche `i`. */
    fun atNextStation(legs: List<LegInfo>, i: Int, p: GeoPoint): Boolean {
        val next = legs.getOrNull(i + 1) ?: return false
        if (next.kind != LegType.RIDE && next.kind != LegType.TRANSFER) return false
        val start = next.path.firstOrNull() ?: return false
        return distanceM(p, GeoPoint(start.lat, start.lon)) < AT_STATION_M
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
