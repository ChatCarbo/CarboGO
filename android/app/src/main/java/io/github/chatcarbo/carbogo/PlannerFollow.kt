package io.github.chatcarbo.carbogo

import android.annotation.SuppressLint
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import io.github.chatcarbo.carbogo.PlannerViewModel.Companion.HERE_LABEL
import io.github.chatcarbo.carbogo.PlannerViewModel.Companion.VELIB_SELECTED
import io.github.chatcarbo.carbogo.PlannerViewModel.Companion.WAITING_GPS
import io.github.chatcarbo.carbogo.core.CarboException
import io.github.chatcarbo.carbogo.core.LegInfo
import io.github.chatcarbo.carbogo.core.LegType
import io.github.chatcarbo.carbogo.core.PlaceArg
import io.github.chatcarbo.carbogo.core.PlanInfo
import io.github.chatcarbo.carbogo.ui.isTer
import io.github.chatcarbo.carbogo.ui.lineLabel
import java.time.LocalDate
import java.time.LocalTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Suivi du trajet (« Y aller ») : GPS, boussole, consignes, écarts, recalculs et arrivée. */
internal class FollowPart(ctx: PlannerContext) : PlannerPart(ctx) {
    private val walkRouter = WalkRouter(app.cacheDir)
    private var streetJob: Job? = null

    /**
     * Cherche le chemin réel dans les rues de chaque marche du trajet choisi
     * (plus de 60 m) ; sans réseau, la ligne droite reste affichée.
     */
    fun loadStreetPaths() {
        val plan = state.value.selectedPlan ?: return
        loadRideShapes()
        val todo = plan.legs.filter { leg ->
            (leg.kind == LegType.WALK || leg.kind == LegType.BIKE) && leg.path.size >= 2 && leg.distanceM >= 60u &&
                walkKey(leg)?.let { it !in state.value.streetPaths } == true
        }
        if (todo.isEmpty()) return
        streetJob?.cancel()
        streetJob = scope.launch {
            for (leg in todo) {
                val key = walkKey(leg) ?: continue
                val a = leg.path.first()
                val b = leg.path.last()
                // Suivi, marche qui part d'ici (trajet recalculé) : de préférence devant soi.
                val here = state.value.location?.takeIf { state.value.following && distanceM(it, GeoPoint(a.lat, a.lon)) < 30 }
                val heading = here?.let { walkHeading() }
                val street = withContext(Dispatchers.IO) { forwardRoute(GeoPoint(a.lat, a.lon), GeoPoint(b.lat, b.lon), heading) } ?: continue
                state.update { it.copy(streetPaths = it.streetPaths + (key to street.points), streetSteps = it.streetSteps + (key to street.steps)) }
            }
        }
    }

    /** Tracé de chaque étape en véhicule : dans les horaires du téléphone, donc aussi sans réseau. */
    fun loadRideShapes() {
        val plan = state.value.selectedPlan ?: return
        val c = core ?: return
        val todo = plan.legs.filter { leg -> rideKey(leg)?.let { it !in state.value.rideShapes } == true }
        if (todo.isEmpty()) return
        scope.launch {
            val found = withContext(Dispatchers.Default) {
                todo.mapNotNull { leg ->
                    val key = rideKey(leg) ?: return@mapNotNull null
                    // Sans tracé lisible, la carte garde la ligne droite.
                    runCatching { c.rideShape(leg.line!!, leg.stations) }.getOrNull()?.takeIf { it.size >= 2 }?.let { key to it }
                }
            }
            state.update { it.copy(rideShapes = it.rideShapes + found) }
        }
    }

    private var lastWalkReroute = 0L
    private var offWalkFixes = 0

    /**
     * Écart confirmé pendant une marche ou à vélo (voir [walkOffVerdict]) : vrai
     * recalcul depuis la position. Trajet en transports avec un train ou un bus
     * plus loin : tout le trajet est recalculé (autre gare ou autre arrêt possible).
     * Trajet à pied, à vélo, en Vélib, ou dernière marche : nouveau chemin vers le
     * même point d'arrivée, en partant devant soi.
     */
    private fun recalcFromHere(plan: PlanInfo, legIndex: Int, here: GeoPoint) {
        val s = state.value
        val transit = s.selected in s.plans.indices
        val rideAfter = plan.legs.drop(legIndex + 1).any { it.kind == LegType.RIDE }
        if (transit && rideAfter) reroute() else rerouteWalk(plan.legs[legIndex], here)
    }

    /**
     * Chemin à pied (ou à vélo) depuis `from` : de préférence celui qui part devant
     * soi, par un point à 40 m dans le sens de marche, s'il ne rallonge pas trop
     * ([WalkNavigator.preferForward]) ; jamais de demi-tour imposé sans raison.
     */
    private fun forwardRoute(from: GeoPoint, to: GeoPoint, heading: Float?): StreetPath? {
        val direct = walkRouter.route(from, to)
        heading ?: return direct
        val ahead = WalkNavigator.offset(from, heading.toDouble(), WalkNavigator.AHEAD_M)
        val forward = walkRouter.route(from, to, via = ahead) ?: return direct
        direct ?: return forward
        fun len(p: StreetPath) = p.distanceM.takeIf { it.isFinite() } ?: WalkNavigator.length(p.points)
        return if (WalkNavigator.preferForward(len(direct), len(forward))) forward else direct
    }

    /** Nouveau chemin depuis la position, même point d'arrivée. */
    private fun rerouteWalk(leg: LegInfo, here: GeoPoint) {
        val key = walkKey(leg) ?: return
        val end = leg.path.last()
        val heading = walkHeading()
        state.update { it.copy(rerouting = true) }
        scope.launch {
            try {
                val street = withContext(Dispatchers.IO) { forwardRoute(here, GeoPoint(end.lat, end.lon), heading) }
                // Sans réponse : ligne droite depuis la position actuelle.
                val points = street?.points ?: listOf(here, GeoPoint(end.lat, end.lon))
                state.update {
                    it.copy(
                        streetPaths = it.streetPaths + (key to points),
                        streetSteps = it.streetSteps + (key to street?.steps.orEmpty()),
                        followNote = if (street != null) tr("Chemin recalculé depuis ta position.", "Route recalculated from your location.") else tr("Chemin indisponible : direction en ligne droite.", "Route unavailable: straight-line direction."),
                    )
                }
            } finally {
                state.update { it.copy(rerouting = false) }
                updateNav()
            }
        }
    }

    private var followListener: LocationListener? = null
    /** Le voyageur a été vu près du trajet : on peut alors détecter qu'il s'en écarte. */
    private var onRoute = false
    private var offRouteFixes = 0
    private var lastReroute = 0L
    // Guidage : alertes déjà envoyées, jour de service du trajet suivi, dernière position.
    private val guideFired = HashSet<String>()
    private var guideJob: Job? = null
    private var guideEpoch = LocalDate.now(LOCAL_ZONE).toEpochDay()
    private val guideVisits = HashMap<String, Visit>()
    private var lastFixAt = 0L
    private var guideShown: Pair<String, String>? = null
    // Véhicule : dernière fois qu'on a roulé à plus de 20 km/h, dernière position pour estimer la vitesse.
    private var fastAt = 0L
    private var prevFix: Location? = null
    /** Réglage actuel du GPS : true = précis (2 s), false = économe (30 s), null = arrêté. */
    private var precise: Boolean? = null
    /** « Ignorer » sur le bandeau : pas de nouveau bandeau avant cette heure. */
    private var offRouteMutedUntil = 0L
    /**
     * Cap de marche mesuré (GPS en mouvement, ou déplacement de plus de 12 m),
     * pour dire « Fais demi-tour » : la boussole donne seulement l'orientation du téléphone.
     */
    private var moveHeading: Float? = null
    private var moveHeadingAt = 0L
    private var headingAnchor: Location? = null

    /** Cap de marche s'il date de moins de 15 s. */
    private fun walkHeading(): Float? = moveHeading?.takeIf { System.currentTimeMillis() - moveHeadingAt < 15_000 }

    /** Début du suivi : l'arrivée n'est constatée que sur une position reçue depuis. */
    private var followStartedAt = 0L
    private val arrival = ArrivalWatch()

    /** Gares du trajet vues de près depuis « Y aller » : gardées même si le trajet est recalculé ensuite. */
    private val seenStations = LinkedHashMap<UInt, VisitedStation>()

    /**
     * Distance (m) entre la position connue et l'arrivée du trajet choisi, à
     * « Y aller », s'il est déjà arrivé : l'app demande d'abord (« Tu es déjà à … »).
     */
    fun alreadyThere(): Int? {
        val s = state.value
        val here = s.location ?: return null
        val plan = s.guidedPlan ?: return null
        return ArrivalWatch.distanceToEnd(plan, here)?.takeIf { it < ArrivalWatch.radiusM(plan) }?.toInt()
    }

    /** Nom de l'arrivée du trajet choisi, pour « Tu es déjà à 80 m de … ». */
    fun arrivalName(): String {
        val s = state.value
        val last = s.selectedPlan?.legs?.lastOrNull()
        return last?.toStation?.let { station(it)?.name } ?: s.to?.let { endpointLabel(it, null) } ?: tr("l'arrivée", "your destination")
    }

    /** Dernière position GPS (pas réseau), et dernier cap donné par le GPS. */
    private var lastGpsAt = 0L
    private var gpsHeadingAt = 0L
    private var compass: android.hardware.SensorEventListener? = null
    private var compassAt = 0L

    /**
     * Suit le trajet affiché tant que l'app est ouverte : si le voyageur
     * s'écarte du trajet conseillé, le trajet est recalculé depuis sa
     * position ; à l'arrivée, le CO₂ économisé s'ajoute au compteur.
     */
    @SuppressLint("MissingPermission")
    fun startFollowing() {
        // Sans localisation, GoButton l'explique avant d'arriver ici.
        if (state.value.selectedPlan == null || !position.locationAllowed()) return
        val lm = app.getSystemService(LocationManager::class.java) ?: return
        stopFollowing()
        // Le guidage prend le relais.
        reminders.current()?.let(reminders::remove)
        onRoute = false
        offRouteFixes = 0
        offWalkFixes = 0
        loadStreetPaths()
        fastAt = 0L
        prevFix = null
        offRouteMutedUntil = 0L
        moveHeading = null
        headingAnchor = null
        followListener = FixListener { onFollowFix(it) }
        followStartedAt = System.currentTimeMillis()
        arrival.reset()
        seenStations.clear()
        lastGpsAt = 0L
        gpsHeadingAt = 0L
        state.update { it.copy(following = true, followNote = WAITING_GPS, offRoute = false, arrivedSavedG = null, error = null, guideExpanded = false) }
        startGuide()
        applyGpsMode()
        startCompass()
        state.value.location?.let { onFollowFix(GeoPoint(it.lat, it.lon)) }
    }

    /** Démarre le guidage : service au premier plan, puis consigne mise à jour toutes les 15 s et à chaque position. */
    private fun startGuide() {
        guideFired.clear()
        guideVisits.clear()
        guideShown = null
        guideEpoch = LocalDate.now(LOCAL_ZONE).toEpochDay() + state.value.dayOffset
        val g = computeGuide()
        GuideService.start(app, g?.title ?: tr("Trajet en cours", "Trip in progress"), g?.text.orEmpty())
        guideJob?.cancel()
        guideJob = scope.launch {
            var tick = 0
            while (state.value.following) {
                // Une erreur ponctuelle ne doit pas arrêter le guidage (la boucle s'arrêtait sans bruit).
                try {
                    updateGuide()
                    // À l'arrêt, aucune position n'arrive : l'attente près de l'arrivée est relue ici.
                    val plan = state.value.guidedPlan
                    if (plan != null && arrival.stayed(System.currentTimeMillis())) {
                        arrived(plan)
                        break
                    }
                    // Quai, voie et retard des prochains départs : au plus chaque minute, au rythme de [LivePace].
                    if (tick % 4 == 0) live.refreshLive(onlyDue = true)
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                }
                tick++
                kotlinx.coroutines.delay(15_000)
            }
        }
    }

    /** Heure qu'il est, dans le repère du trajet suivi : dépasse 1440 une fois minuit passé. */
    fun tripMinutes(): Int = minutesSince(guideEpoch)

    /** Jour du trajet suivi. */
    fun tripDay(): UInt = guideEpoch.toUInt()

    private fun computeGuide(): GuideState? {
        val s = state.value
        val plan = s.guidedPlan ?: return null
        val now = tripMinutes()
        val pos = s.location?.takeIf { System.currentTimeMillis() - lastFixAt < 60_000 }
        return Guidance.compute(
            plan,
            now,
            pos,
            name = { idx -> station(idx)?.name ?: "?" },
            line = { idx -> idx?.let { s.lines[it] }?.let(::lineLabel) ?: tr("Ligne", "Line") },
            fired = guideFired,
            // Dernier passage connu de chaque étape : gardé après le départ, quand la gare ne
            // l'affiche plus, pour que le retard décale encore « Descends à la prochaine ».
            visit = { leg ->
                val key = "${leg.line}-${leg.depart}"
                liveVisit(leg, s)?.also { guideVisits[key] = it } ?: guideVisits[key]
            },
        )
    }

    /** Passage en direct qui correspond au départ prévu de l'étape (voir [LiveMatch]). */
    private fun liveVisit(leg: LegInfo, s: PlannerState): Visit? {
        val station = leg.fromStation ?: return null
        val lineId = leg.line?.let { s.lines[it] }?.id ?: return null
        val planned = java.time.LocalDate.ofEpochDay(guideEpoch).atStartOfDay(LOCAL_ZONE).toEpochSecond() + leg.depart.toLong() * 60
        return LiveMatch.match(s.live[station]?.visits.orEmpty(), lineId, planned, this.station(leg.direction)?.name, leg.tripId)
    }

    /**
     * Marche guidée : prochaine manœuvre du chemin piéton (étapes IGN), et
     * position posée sur le chemin quand elle en est à moins de 25 m.
     */
    private fun updateNav() {
        val s = state.value
        val here = s.location
        val g = s.guide
        val plan = s.guidedPlan
        val leg = g?.let { plan?.legs?.getOrNull(it.leg) }
        if (!s.following || here == null || leg == null || (leg.kind != LegType.WALK && leg.kind != LegType.BIKE) || leg.path.size < 2) {
            if (s.nav != null || s.navPoint != null) state.update { it.copy(nav = null, navPoint = null) }
            return
        }
        val original = s.selectedPlan?.legs?.getOrNull(g.leg)
        if (original != null && inStation(original, leg, here)) {
            // La consigne reste « Sortie 4 » tant que le voyageur n'est pas dans la rue.
            if (s.nav != null || s.navPoint != null) state.update { it.copy(nav = null, navPoint = null) }
            return
        }
        val steps = original?.let { walkKey(it) }?.let { s.streetSteps[it] }.orEmpty()
        val path = leg.path.map { GeoPoint(it.lat, it.lon) }
        val velibStop = s.tiles?.velib?.takeIf { s.selected == VELIB_SELECTED }?.let { v ->
            when {
                leg.kind == LegType.BIKE -> tr("station ${v.service.label} ${v.to.name}", "${v.service.label} station ${v.to.name}")
                g.leg == 0 && (plan?.legs?.size ?: 0) > 1 -> tr("station ${v.service.label} ${v.from.name}", "${v.service.label} station ${v.from.name}")
                else -> null
            }
        }
        val dest = velibStop ?: leg.toStation?.let { station(it)?.name } ?: s.to?.let { endpointLabel(it, null) } ?: tr("l'arrivée", "your destination")
        val pace = (leg.arrive.toDouble() - leg.depart.toDouble()).coerceAtLeast(1.0) / leg.distanceM.toDouble().coerceAtLeast(1.0)
        val nav = WalkNavigator.compute(path, steps, here, dest, pace, rerouting = s.rerouting)
        val fix = WalkNavigator.project(here, path)
        val shown = if (fix.offM < WalkNavigator.SNAP_M) fix.point else here
        state.update { it.copy(nav = nav, navPoint = shown) }
    }

    /** Descendu du train, pas encore dans la rue (voir [StationExit.inside]). */
    private fun inStation(original: LegInfo, shown: LegInfo, here: GeoPoint): Boolean {
        val st = station(original.fromStation) ?: return false
        return StationExit.inside(original, GeoPoint(st.lat, st.lon), shown.path.map { GeoPoint(it.lat, it.lon) }, here, tripMinutes())
    }

    fun toggleGuideExpanded() = state.update { it.copy(guideExpanded = !it.guideExpanded) }

    /** Panneau du trajet pendant le suivi : true agrandi, false réduit, null bascule. */
    fun setGuideExpanded(expanded: Boolean?) = state.update { it.copy(guideExpanded = expanded ?: !it.guideExpanded) }

    /**
     * Boussole pendant le suivi : donne le cap quand le GPS n'en donne pas
     * (à l'arrêt ou en marchant lentement). Mise à jour au plus 3 fois par seconde.
     */
    private fun startCompass() {
        stopCompass()
        val sm = app.getSystemService(android.hardware.SensorManager::class.java) ?: return
        val sensor = sm.getDefaultSensor(android.hardware.Sensor.TYPE_ROTATION_VECTOR) ?: return
        val rot = FloatArray(9)
        val ori = FloatArray(3)
        val l = object : android.hardware.SensorEventListener {
            override fun onSensorChanged(e: android.hardware.SensorEvent) {
                val t = System.currentTimeMillis()
                if (t - compassAt < 300 || t - gpsHeadingAt < 5_000) return
                compassAt = t
                android.hardware.SensorManager.getRotationMatrixFromVector(rot, e.values)
                android.hardware.SensorManager.getOrientation(rot, ori)
                val deg = ((Math.toDegrees(ori[0].toDouble()) + 360) % 360).toFloat()
                val old = state.value.heading
                if (old == null || angleDiff(old, deg) > 8f) state.update { it.copy(heading = deg) }
            }
            override fun onAccuracyChanged(s: android.hardware.Sensor?, a: Int) {}
        }
        if (sm.registerListener(l, sensor, android.hardware.SensorManager.SENSOR_DELAY_UI)) compass = l
    }

    private fun stopCompass() {
        compass?.let { app.getSystemService(android.hardware.SensorManager::class.java)?.unregisterListener(it) }
        compass = null
    }

    /**
     * GPS précis (toutes les 2 s) à pied, avant le premier départ et dans les
     * 2 minutes qui précèdent une descente ; économe (toutes les 30 s, sans
     * seuil de distance) le reste du temps passé dans un train, un métro ou un bus.
     * La position ne sert alors qu'à compter les arrêts restants.
     */
    @SuppressLint("MissingPermission")
    private fun applyGpsMode() {
        val listener = followListener ?: return
        val want = !inRideLeg(alightSoon = true)
        if (precise == want) return
        val lm = app.getSystemService(LocationManager::class.java) ?: return
        lm.removeUpdates(listener)
        precise = want
        val (every, meters) = if (want) 2_000L to 3f else 30_000L to 0f
        listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
            .filter { runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) }
            .forEach { runCatching { lm.requestLocationUpdates(it, every, meters, listener, Looper.getMainLooper()) } }
    }

    /**
     * L'étape en cours est un trajet en véhicule. Avec `alightSoon`, répond
     * false dans les 2 minutes qui précèdent la descente (GPS précis à nouveau).
     */
    private fun inRideLeg(alightSoon: Boolean = false): Boolean {
        val s = state.value
        val plan = s.guidedPlan ?: return false
        val g = s.guide ?: return false
        val leg = plan.legs.getOrNull(g.leg) ?: return false
        if (leg.kind != LegType.RIDE) return false
        if (!alightSoon) return true
        val now = tripMinutes()
        return now >= leg.depart.toInt() && leg.arrive.toInt() - now > 2 && (g.stopsLeft ?: 2) > 1
    }

    /** Dans un véhicule : étape en véhicule, ou plus de 20 km/h dans les 3 dernières minutes (train en retard). */
    private fun inVehicle(): Boolean =
        inRideLeg() || System.currentTimeMillis() - fastAt < 3 * 60_000

    fun updateGuide() {
        if (!state.value.following) return
        val g = computeGuide() ?: return
        g.alerts.forEach { a ->
            if (guideFired.add(a.key)) GuideNotes.alert(app, a)
        }
        if (guideShown != g.title to g.text) {
            guideShown = g.title to g.text
            GuideNotes.update(app, g.title, g.text)
        }
        state.update { it.copy(guide = g) }
        applyGpsMode()
        updateNav()
    }

    private fun stopGuide() {
        guideJob?.cancel()
        guideJob = null
        guideShown = null
        GuideService.stop(app)
        if (state.value.guide != null) state.update { it.copy(guide = null) }
    }

    fun stopFollowing() {
        followListener?.let { l ->
            app.getSystemService(LocationManager::class.java)?.removeUpdates(l)
        }
        followListener = null
        precise = null
        stopGuide()
        stopCompass()
        if (state.value.following || state.value.nav != null || state.value.heading != null) {
            state.update { it.copy(following = false, followNote = null, offRoute = false, nav = null, navPoint = null, heading = null) }
        }
    }

    /** Bandeau « Tu t'es écarté du trajet » : recalcul depuis la position actuelle. */
    fun confirmReroute() {
        state.update { it.copy(offRoute = false) }
        lastReroute = System.currentTimeMillis()
        reroute()
    }

    /** Bandeau « Tu t'es écarté du trajet » : on garde le trajet, plus de bandeau pendant 5 minutes. */
    fun dismissOffRoute() {
        offRouteMutedUntil = System.currentTimeMillis() + 5 * 60_000
        offRouteFixes = 0
        state.update { it.copy(offRoute = false) }
    }

    fun dismissArrival() = state.update { it.copy(arrivedSavedG = null, justUnlocked = emptyList()) }

    private fun onFollowFix(loc: Location) {
        val t = System.currentTimeMillis()
        if (loc.provider == LocationManager.GPS_PROVIDER) {
            lastGpsAt = t
        } else if (t - lastGpsAt < 10_000) {
            // Le GPS a répondu il y a moins de 10 s : la position réseau, moins précise, est ignorée.
            return
        }
        // Cap : celui du GPS quand on avance, sinon la boussole prend le relais.
        if (loc.hasBearing() && loc.hasSpeed() && loc.speed > 0.7f) {
            gpsHeadingAt = t
            moveHeading = loc.bearing
            moveHeadingAt = t
            val old = state.value.heading
            if (old == null || angleDiff(old, loc.bearing) > 5f) state.update { it.copy(heading = loc.bearing) }
        }
        lastFixAt = t
        if (state.value.followNote == WAITING_GPS) state.update { it.copy(followNote = null) }
        // Vitesse : celle du GPS, sinon estimée entre deux positions assez précises.
        val prev = prevFix
        val speed = when {
            loc.hasSpeed() -> loc.speed.toDouble()
            prev != null && loc.time - prev.time >= 5_000 && loc.accuracy < 100 && prev.accuracy < 100 ->
                loc.distanceTo(prev) / ((loc.time - prev.time) / 1000.0)
            else -> 0.0
        }
        if (speed > FAST_MS) fastAt = lastFixAt
        prevFix = loc
        // Sans cap GPS : sens du déplacement depuis le dernier point d'ancrage (12 m au moins).
        if (!loc.hasAccuracy() || loc.accuracy <= 30) {
            val anchor = headingAnchor
            if (anchor == null || loc.time - anchor.time > 60_000) {
                headingAnchor = loc
            } else if (loc.distanceTo(anchor) >= 12) {
                if (t - gpsHeadingAt > 5_000) {
                    moveHeading = (anchor.bearingTo(loc) + 360) % 360
                    moveHeadingAt = t
                }
                headingAnchor = loc
            }
        }
        state.update { it.copy(location = GeoPoint(loc.latitude, loc.longitude)) }
        updateGuide()
        // Position trop imprécise : elle sert au guidage, pas à juger un écart ni l'arrivée (100 m).
        // En ville, le GPS d'un piéton annonce souvent 30 à 50 m : à 30 m près seulement, l'écart
        // n'était presque jamais jugé et le chemin était recalculé très tard (retour du 19/12).
        val acc = if (loc.hasAccuracy()) loc.accuracy else 0f
        if (acc > 100) return
        onFollowFix(GeoPoint(loc.latitude, loc.longitude), judge = acc <= 30, accuracy = acc.toDouble())
    }

    private fun onFollowFix(p: GeoPoint, judge: Boolean = true, accuracy: Double = 0.0) {
        val s = state.value
        val original = s.selectedPlan ?: return
        val plan = s.guidedPlan ?: return
        val points = plan.legs.flatMap { it.path }.map { GeoPoint(it.lat, it.lon) }
        if (points.isEmpty()) return
        noteStations(original, p)
        // Arrivée, sur une position reçue depuis « Y aller » (pas sur la dernière position
        // connue avant le départ du suivi).
        val lastLeg = s.guide?.leg == plan.legs.lastIndex
        if (lastFixAt >= followStartedAt && arrival.onFix(plan, p, accuracy, lastLeg, System.currentTimeMillis())) {
            arrived(plan)
            return
        }
        val off = distanceToPath(p, points)
        if (off < 300) onRoute = true
        // Dans un train, un métro ou un bus, le tracé relie les gares en ligne
        // droite : la voie s'en écarte facilement. Jamais d'écart ni de recalcul.
        if (inVehicle()) {
            offWalkFixes = 0
            offRouteFixes = 0
            // Rouler compte comme être en route ; l'heure prévue du train seule, non.
            if (System.currentTimeMillis() - fastAt < 3 * 60_000) onRoute = true
            if (state.value.offRoute) state.update { it.copy(offRoute = false) }
            return
        }
        // Marche ou vélo en cours du guidage : un seul critère d'écart, celui de la consigne
        // affichée (avant : l'étape la plus proche, souvent le train près d'une gare).
        val nearest = state.value.guide?.leg?.takeIf { i ->
            val l = plan.legs.getOrNull(i)
            l != null && (l.kind == LegType.WALK || l.kind == LegType.BIKE) && l.path.size >= 2
        }
        // Trajet consulté de loin (autre départ que « Ma position ») : rien à recalculer d'ici avant de l'avoir rejoint.
        val joined = onRoute || s.from == Endpoint.Here
        val inStation = nearest != null && inStation(original.legs[nearest], plan.legs[nearest], p)
        if (nearest != null && joined && !inStation && !state.value.rerouting) {
            val walkOff = distanceToPath(p, plan.legs[nearest].path.map { GeoPoint(it.lat, it.lon) })
            offWalkFixes = when (walkOffVerdict(walkOff, accuracy)) {
                WalkOff.OFF -> offWalkFixes + 1
                WalkOff.ON -> 0
                WalkOff.UNSURE -> offWalkFixes
            }
            val now = System.currentTimeMillis()
            if (shouldRerouteWalk(offWalkFixes, now - lastWalkReroute)) {
                lastWalkReroute = now
                offWalkFixes = 0
                recalcFromHere(original, nearest, p)
            }
        }
        if (!judge) return
        offRouteFixes = if (onRoute && off > 250) offRouteFixes + 1 else 0
        if (off < 150 && state.value.offRoute) state.update { it.copy(offRoute = false) }
        // Écart confirmé (3 positions) : on propose de recalculer, sans rien imposer.
        if (offRouteFixes >= 3 && !state.value.offRoute && System.currentTimeMillis() > offRouteMutedUntil) {
            state.update { it.copy(offRoute = true) }
            if (guideFired.add("ecart-${System.currentTimeMillis() / 600_000}")) {
                GuideNotes.alert(app, GuideAlert("ecart", tr("Tu t'es écarté du trajet", "You have left the route"), tr("Ouvre CarboGO pour recalculer depuis ta position.", "Open CarboGO to recalculate from your location.")))
            }
        }
    }

    /**
     * Collection : retient les gares du trajet proches de la position, et les ajoute dès qu'on a
     * roulé. Être passé devant la gare de départ sans prendre le train ne compte pas. Sous terre,
     * sans GPS, c'est l'arrivée qui les ajoute.
     */
    private fun noteStations(plan: PlanInfo, p: GeoPoint) {
        for (idx in VisitedLog.stationsOf(plan, state.value.lines)) {
            if (idx in seenStations) continue
            val st = station(idx) ?: continue
            if (distanceM(p, GeoPoint(st.lat, st.lon)) < ArrivalWatch.RIDE_M) visit(idx)?.let { seenStations[idx] = it }
        }
        if (seenStations.isNotEmpty() && fastAt > 0L) visited.add(seenStations.values.toList())
    }

    private fun visit(idx: UInt): VisitedStation? {
        val st = station(idx) ?: return null
        return VisitedStation(core?.stationAreas(idx).orEmpty(), st.label, st.city, LocalDate.now(LOCAL_ZONE).toEpochDay())
    }

    /** Arrivée : le trajet s'ajoute au compteur, ses gares à la collection, les succès sont vérifiés. */
    private fun arrived(plan: PlanInfo) {
        val s = state.value
        val now = LocalTime.now(LOCAL_ZONE)
        val today = LocalDate.now(LOCAL_ZONE)
        val saved = plan.savedCo2G.toInt()
        val active = plan.legs.none { it.kind == LegType.RIDE }
        val worst = !active && s.plans.size > 1 && plan.co2G >= (s.plans.maxOfOrNull { it.co2G } ?: 0u) &&
            s.plans.any { it.co2G < plan.co2G }
        val record = TripRecord(
            day = today.toEpochDay(),
            minute = now.hour * 60 + now.minute,
            savedG = saved,
            carG = plan.carCo2G.toInt(),
            tripG = plan.co2G.toInt(),
            // Écolo : trajet de l'onglet Écolo, ou trajet à la feuille (le moins de CO₂).
            eco = s.sort == SortMode.ECOLO || s.selected < 0 || s.selected == search.tabs(s).greenest,
            active = active,
            worst = worst,
            label = "${endpointLabel(s.from, plan.legs.firstOrNull()?.fromStation)} → ${endpointLabel(s.to, plan.legs.lastOrNull()?.toStation)}",
            lines = plan.legs.mapNotNull { leg -> leg.line?.let { s.lines[it] }?.let { if (isTer(it)) "TER" else it.shortName } },
        )
        val unlocked = ledger.add(record)
        visited.add(seenStations.values + VisitedLog.stationsOf(plan, s.lines).mapNotNull(::visit))
        stopFollowing()
        // Les chemins de ce trajet ne servent plus (ils restent dans le cache local).
        state.update { it.copy(streetPaths = emptyMap(), streetSteps = emptyMap()) }
        if (prefs.cowUnit && prefs.achievementNotif) unlocked.forEach { Notifier.achievement(app, it) }
        state.update {
            it.copy(
                arrivedSavedG = saved,
                justUnlocked = unlocked,
                co2 = ledger.stats(today),
                today = ledger.day(today),
                achievements = ledger.achievements(today),
            )
        }
    }

    /** Recalcule depuis la position actuelle, même destination, et suit le meilleur trajet. */
    private fun reroute() {
        val c = core ?: return
        val s = state.value
        val here = s.location ?: return
        val to = s.to?.let { search.place(it, s.toStations) } ?: return
        val from = PlaceArg.Point(here.lat, here.lon)
        state.update { it.copy(rerouting = true) }
        scope.launch {
            try {
                val minutes = nowMinutes()
                // En route, pas de TGV sans billet : seulement les lignes à réservation déjà prévues.
                val req = search.request(from, to, minutes, s)
                val booked = s.selectedPlan?.legs?.mapNotNull { it.line }.orEmpty().toSet()
                val plans = withContext(Dispatchers.Default) { c.suggest(search.withoutBooking(req, s, booked)).ifEmpty { c.suggest(req) } }
                if (plans.isEmpty()) return@launch
                val best = sortPlans(plans, SortMode.RAPIDE, at = minutes, blocked = search::isBlocked).first().index
                state.update {
                    it.copy(
                        from = Endpoint.Here,
                        fromText = HERE_LABEL,
                        fromStations = emptySet(),
                        minutes = null,
                        arriveBy = false,
                        plans = plans,
                        selected = best,
                        tiles = search.tiles(from, to, minutes),
                        followNote = tr("Nouveau trajet depuis ta position.", "New trip from your location."),
                    )
                }
                // Nouveau trajet : nouvelles alertes, partant d'aujourd'hui.
                guideFired.clear()
                guideEpoch = LocalDate.now(LOCAL_ZONE).toEpochDay()
                updateGuide()
                loadStreetPaths()
            } catch (e: CarboException) {
                state.update { it.copy(followNote = tr("Recalcul impossible : ${e.message}", "Could not recalculate the trip.")) }
            } finally {
                state.update { it.copy(rerouting = false) }
                updateNav()
            }
        }
    }

    /** Au premier « Y aller » : proposer d'exclure l'app de l'optimisation de batterie (une seule fois). */
    fun shouldAskBattery(): Boolean {
        // Version Google Play : seulement le bouton des réglages, pas de liste ouverte en plein départ.
        if (BuildConfig.PLAY) return false
        if (Battery.ignoring(app) || prefs.batteryAsked) return false
        prefs.batteryAsked = true
        return true
    }
}

/** Au-delà de 20 km/h (5,6 m/s), on considère que le voyageur est dans un véhicule. */
private const val FAST_MS = 5.6

/** Écart (°) entre deux caps, de 0 à 180. */
internal fun angleDiff(a: Float, b: Float): Float {
    val d = kotlin.math.abs(a - b) % 360
    return if (d > 180) 360 - d else d
}

/** Distance (m) d'un point au tracé, en projection locale équirectangulaire. */
internal fun distanceToPath(p: GeoPoint, path: List<GeoPoint>): Double {
    if (path.size == 1) return distanceM(p, path[0])
    val k = kotlin.math.cos(Math.toRadians(p.lat))
    fun xy(g: GeoPoint) = Pair((g.lon - p.lon) * k * 111_320.0, (g.lat - p.lat) * 110_540.0)
    var best = Double.MAX_VALUE
    for (i in 0 until path.size - 1) {
        val (ax, ay) = xy(path[i])
        val (bx, by) = xy(path[i + 1])
        val dx = bx - ax
        val dy = by - ay
        val len = dx * dx + dy * dy
        val t = if (len == 0.0) 0.0 else ((-ax * dx - ay * dy) / len).coerceIn(0.0, 1.0)
        val cx = ax + t * dx
        val cy = ay + t * dy
        best = minOf(best, kotlin.math.sqrt(cx * cx + cy * cy))
    }
    return best
}
