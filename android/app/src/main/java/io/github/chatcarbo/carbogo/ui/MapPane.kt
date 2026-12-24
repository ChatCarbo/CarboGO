package io.github.chatcarbo.carbogo.ui

import android.annotation.SuppressLint
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import io.github.chatcarbo.carbogo.GeoPoint
import io.github.chatcarbo.carbogo.MapBox
import io.github.chatcarbo.carbogo.MapGround
import io.github.chatcarbo.carbogo.MapLine
import io.github.chatcarbo.carbogo.OfflineView
import io.github.chatcarbo.carbogo.PickStation
import io.github.chatcarbo.carbogo.core.LegType
import io.github.chatcarbo.carbogo.core.LineInfo
import io.github.chatcarbo.carbogo.core.PlanInfo
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

/** Fond de carte gratuit et sans clé. */
private const val STYLE_URL = "https://tiles.openfreemap.org/styles/liberty"
private const val SOURCE = "trajet"
private const val ME = "moi"
private const val SHAPES = "lignes"
private const val STATIONS = "gares"
private const val CENTER = "centre"

@Composable
fun MapPane(
    plan: PlanInfo?,
    lines: Map<UInt, LineInfo>,
    location: GeoPoint?,
    /** Hauteur (px) cachée par le panneau du bas, pour centrer le trajet au-dessus. */
    bottomPaddingPx: Int,
    modifier: Modifier = Modifier,
    /** Choix sur la carte : stations proposées autour de [focus]. */
    markers: List<PickStation> = emptyList(),
    selected: Set<UInt> = emptySet(),
    shapes: List<MapLine> = emptyList(),
    focus: GeoPoint? = null,
    onMarkerTap: (UInt) -> Unit = {},
    onLongPress: ((GeoPoint) -> Unit)? = null,
    /** Double tapotement : remplace le zoom de la carte quand il est fourni. */
    onDoubleTap: (() -> Unit)? = null,
    /** Change à chaque appui sur « Me localiser » : recentrage immédiat sur la position connue. */
    recenterKey: Int = 0,
    /** Suivi du trajet (« Y aller ») : la carte suit la position en temps réel. */
    follow: Boolean = false,
    /** Cap du voyageur (degrés) : la carte s'oriente dans son sens de marche pendant le suivi. */
    heading: Float? = null,
    /** En véhicule : zoom plus large pendant le suivi. */
    vehicle: Boolean = false,
    /** Hauteur (px) cachée en haut (bandeau de navigation), pour centrer la position en dessous. */
    topPaddingPx: Int = 0,
    /** Carte gardée sur le téléphone ; null = seulement celle d'OpenFreeMap, en ligne. */
    offline: OfflineView? = null,
    online: Boolean = true,
) {
    // Aperçus et captures d'écran (CapturesTest) : pas de MapLibre natif hors du
    // téléphone ; la zone reste transparente et le fond de carte est ajouté ensuite.
    if (androidx.compose.ui.platform.LocalInspectionMode.current) {
        androidx.compose.foundation.layout.Box(modifier)
        return
    }
    val tap by rememberUpdatedState(onMarkerTap)
    val longPress by rememberUpdatedState(onLongPress)
    val doubleTap by rememberUpdatedState(onDoubleTap)
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val mapView = remember {
        MapLibre.getInstance(context)
        MapView(context).apply {
            onCreate(null)
            // DIAGNOSTIC PROVISOIRE
            addOnTileActionListener { op, x, y, z, _, _, src -> if (z >= 10) Log.i("CarboDiag", "tuile $op $z/$x/$y $src") }
            addOnGlyphsRequestedListener { f, a, b -> Log.i("CarboDiag", "glyphes demandés ${f.joinToString()} $a-$b") }
            addOnGlyphsLoadedListener { f, a, b -> Log.i("CarboDiag", "glyphes reçus ${f.joinToString()} $a-$b") }
            addOnGlyphsErrorListener { f, a, b -> Log.i("CarboDiag", "glyphes erreur ${f.joinToString()} $a-$b") }
            addOnSpriteErrorListener { a, b -> Log.i("CarboDiag", "sprite erreur $a $b") }
            addOnStyleImageMissingListener { Log.i("CarboDiag", "image absente $it") }
            addOnDidBecomeIdleListener { Log.i("CarboDiag", "carte au repos") }
            var fois = 0
            addOnDidFinishRenderingMapListener { full ->
                Log.i("CarboDiag", "rendu complet $full")
                if (full && fois++ < 4) postDelayed({
                    getMapAsync { m ->
                        if (Log.isLoggable("CarboRepeint", Log.DEBUG)) m.triggerRepaint()
                        if (Log.isLoggable("CarboBouge", Log.DEBUG)) m.moveCamera(CameraUpdateFactory.zoomTo(m.cameraPosition.zoom + 0.0005))
                    }
                }, 1_000)
            }
        }
    }
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    /** Pendant le suivi, l'utilisateur a déplacé la carte : plus de recentrage jusqu'à « Recentrer ». */
    var paused by remember { mutableStateOf(false) }
    var recenterTick by remember { mutableStateOf(0) }
    val following by rememberUpdatedState(follow)
    val local by rememberUpdatedState(offline)
    val connected by rememberUpdatedState(online)
    /** Fond de carte affiché, et compteur : à chaque nouveau style, les tracés sont à redessiner. */
    var ground by remember { mutableStateOf<MapGround?>(null) }
    var drawn by remember { mutableStateOf(0) }

    /** Choisit le fond pour ce qui est à l'écran ; [fresh] : sans tenir à celui déjà affiché. */
    fun refreshGround(m: MapLibreMap, fresh: Boolean) {
        val b = m.projection.visibleRegion.latLngBounds
        val box = MapBox(b.latitudeSouth, b.longitudeWest, b.latitudeNorth, b.longitudeEast)
        val next = MapGround.pick(ground.takeUnless { fresh }, local, box, m.cameraPosition.zoom, connected, following)
        if (next == ground) return
        ground = next
        Log.i("CarboGO", "fond de carte : ${if (next.view != null) "téléphone, zoom ${next.maxZoom}" else "en ligne"}")
        val style = next.view?.style(next.maxZoom)
        m.setStyle(if (style != null) Style.Builder().fromJson(style) else Style.Builder().fromUri(STYLE_URL)) {
            addOverlays(context, it)
            drawn++
        }
    }

    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                else -> {}
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            mapView.onDestroy()
        }
    }

    LaunchedEffect(mapView) {
        mapView.getMapAsync { m ->
            m.cameraPosition = CameraPosition.Builder().apply {
                // Dès la position connue : évite un fond de Paris aussitôt remplacé.
                if (location != null) target(LatLng(location.lat, location.lon)).zoom(15.0) else target(LatLng(48.8566, 2.3522)).zoom(10.5)
            }.build()
            refreshGround(m, fresh = true)
            // Sous les doigts, le fond affiché reste s'il convient ; quand l'app se déplace
            // elle-même (position, autre trajet), c'est le moment d'en changer.
            var touched = false
            m.addOnCameraIdleListener { refreshGround(m, fresh = !touched) }
            // Geste de l'utilisateur pendant le suivi : on arrête de recentrer.
            m.addOnCameraMoveStartedListener { reason ->
                touched = reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE
                if (following && touched) paused = true
            }
            m.addOnMapClickListener { at ->
                val px = m.projection.toScreenLocation(at)
                val hit = m.queryRenderedFeatures(
                    android.graphics.RectF(px.x - 24f, px.y - 24f, px.x + 24f, px.y + 24f),
                    "gares-cercle",
                ).firstOrNull()
                val idx = hit?.getNumberProperty("idx")?.toLong()
                if (idx != null) {
                    tap(idx.toUInt())
                    true
                } else {
                    false
                }
            }
            // Appui long : détecté sur la vue elle-même (l'écouteur de MapLibre ne
            // se déclenchait pas toujours sous le panneau Compose), sans consommer
            // le geste pour garder le déplacement de la carte.
            val detector = android.view.GestureDetector(
                mapView.context,
                object : android.view.GestureDetector.SimpleOnGestureListener() {
                    override fun onDoubleTap(e: android.view.MotionEvent): Boolean {
                        val cb = doubleTap ?: return false
                        cb()
                        return true
                    }

                    override fun onLongPress(e: android.view.MotionEvent) {
                        val cb = longPress ?: return
                        val at = m.projection.fromScreenLocation(android.graphics.PointF(e.x, e.y))
                        mapView.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                        cb(GeoPoint(at.latitude, at.longitude))
                    }
                },
            )
            @SuppressLint("ClickableViewAccessibility")
            mapView.setOnTouchListener { _, ev ->
                detector.onTouchEvent(ev)
                false
            }
            map = m
        }
    }

    // Réseau perdu ou retrouvé, morceaux de carte arrivés : le fond affiché reste s'il convient.
    LaunchedEffect(map, offline, online) { map?.let { refreshGround(it, fresh = false) } }

    // Le double tapotement de MapLibre zoome : désactivé quand l'app l'utilise.
    LaunchedEffect(map, onDoubleTap != null) {
        map?.uiSettings?.isDoubleTapGesturesEnabled = onDoubleTap == null
    }

    LaunchedEffect(map, drawn, shapes) {
        val style = map?.style ?: return@LaunchedEffect
        val features = shapes.filter { it.points.size >= 2 }.map { l ->
            Feature.fromGeometry(LineString.fromLngLats(l.points.map { Point.fromLngLat(it.lon, it.lat) })).apply {
                addStringProperty("couleur", l.color)
            }
        }
        style.getSourceAs<GeoJsonSource>(SHAPES)?.setGeoJson(FeatureCollection.fromFeatures(features))
    }

    LaunchedEffect(map, drawn, markers, selected) {
        val style = map?.style ?: return@LaunchedEffect
        val features = markers.map { p ->
            Feature.fromGeometry(Point.fromLngLat(p.station.lon, p.station.lat)).apply {
                addNumberProperty("idx", p.station.idx.toLong())
                addStringProperty("nom", p.station.name)
                addBooleanProperty("choisie", p.station.idx in selected)
            }
        }
        style.getSourceAs<GeoJsonSource>(STATIONS)?.setGeoJson(FeatureCollection.fromFeatures(features))
    }

    LaunchedEffect(map, drawn, focus) {
        val style = map?.style ?: return@LaunchedEffect
        val features = listOfNotNull(focus?.let { Feature.fromGeometry(Point.fromLngLat(it.lon, it.lat)) })
        style.getSourceAs<GeoJsonSource>(CENTER)?.setGeoJson(FeatureCollection.fromFeatures(features))
    }

    LaunchedEffect(map, focus, bottomPaddingPx) {
        val m = map ?: return@LaunchedEffect
        if (focus != null) {
            // Environ 800 m autour du point, au-dessus du panneau du bas.
            val d = 0.0075
            val bounds = LatLngBounds.Builder()
                .include(LatLng(focus.lat + d, focus.lon + d * 1.5))
                .include(LatLng(focus.lat - d, focus.lon - d * 1.5))
                .build()
            m.easeCamera(CameraUpdateFactory.newLatLngBounds(bounds, 40, 160, 40, bottomPaddingPx + 20))
        }
    }

    LaunchedEffect(map, recenterKey) {
        val m = map ?: return@LaunchedEffect
        val here = location ?: return@LaunchedEffect
        if (plan == null && focus == null) {
            m.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(here.lat, here.lon), 15.0), 250)
        }
    }

    LaunchedEffect(map, drawn, location, heading, follow) {
        val style = map?.style ?: return@LaunchedEffect
        val features = listOfNotNull(
            location?.let {
                Feature.fromGeometry(Point.fromLngLat(it.lon, it.lat)).apply {
                    if (follow && heading != null) addNumberProperty("cap", heading)
                }
            },
        )
        style.getSourceAs<GeoJsonSource>(ME)?.setGeoJson(FeatureCollection.fromFeatures(features))
    }

    LaunchedEffect(map, location, follow) {
        val m = map ?: return@LaunchedEffect
        if (location != null && plan == null && focus == null && !follow) {
            m.easeCamera(CameraUpdateFactory.newLatLngZoom(LatLng(location.lat, location.lon), 15.0))
        }
    }

    // Suivi : la carte reste centrée sur la position, dans la partie visible
    // (entre le bandeau du haut et le panneau du bas), orientée dans le sens de marche.
    LaunchedEffect(map, location, heading, follow, paused, recenterTick, bottomPaddingPx, topPaddingPx, vehicle) {
        val m = map ?: return@LaunchedEffect
        if (!follow) {
            paused = false
            if (m.cameraPosition.bearing != 0.0) m.easeCamera(CameraUpdateFactory.bearingTo(0.0), 400)
            return@LaunchedEffect
        }
        if (paused || location == null) return@LaunchedEffect
        val camera = CameraPosition.Builder()
            .target(LatLng(location.lat, location.lon))
            .zoom(if (vehicle) 14.5 else 17.0)
            .bearing(heading?.toDouble() ?: m.cameraPosition.bearing)
            .padding(0.0, topPaddingPx.toDouble(), 0.0, bottomPaddingPx.toDouble())
            .build()
        m.easeCamera(CameraUpdateFactory.newCameraPosition(camera), 600)
    }

    // Cadrage seulement quand le trajet change, pas quand un chemin piéton arrive.
    val fitKey = plan?.let { p -> listOf(p.depart, p.arrive, p.legs.size, p.legs.firstOrNull()?.path?.firstOrNull()) }
    LaunchedEffect(map, drawn, plan) {
        val style = map?.style ?: return@LaunchedEffect
        val features = plan?.legs.orEmpty().filter { it.path.size >= 2 }.map { leg ->
            val line = leg.line?.let { lines[it] }
            Feature.fromGeometry(LineString.fromLngLats(leg.path.map { Point.fromLngLat(it.lon, it.lat) })).apply {
                addStringProperty("couleur", if (leg.kind == LegType.RIDE && line != null) hexColor(line.color) else "#1F6B35")
                addNumberProperty("largeur", if (leg.kind == LegType.RIDE) 5.0 else 3.0)
                addBooleanProperty("marche", leg.kind == LegType.WALK)
            }
        }
        style.getSourceAs<GeoJsonSource>(SOURCE)?.setGeoJson(FeatureCollection.fromFeatures(features))
    }

    LaunchedEffect(map, fitKey, bottomPaddingPx, follow) {
        val m = map ?: return@LaunchedEffect
        if (follow) return@LaunchedEffect
        val points = plan?.legs.orEmpty().flatMap { it.path }
        if (points.size >= 2) {
            val bounds = LatLngBounds.Builder().apply { points.forEach { include(LatLng(it.lat, it.lon)) } }.build()
            m.easeCamera(CameraUpdateFactory.newLatLngBounds(bounds, 80, 160, 80, bottomPaddingPx + 40))
        }
    }

    androidx.compose.foundation.layout.Box(modifier) {
        AndroidView(factory = { mapView }, modifier = Modifier.matchParentSize())
        if (follow && paused) {
            val density = androidx.compose.ui.platform.LocalDensity.current
            FloatingRound(
                "Recentrer",
                { paused = false; recenterTick++ },
                Modifier.align(androidx.compose.ui.Alignment.BottomEnd)
                    .padding(end = 16.dp, bottom = with(density) { bottomPaddingPx.toDp() } + 16.dp),
            ) {
                androidx.compose.material3.Icon(CarboIcons.Locate, null, tint = Forest)
            }
        }
    }
}

/** Tracés, gares et position : dessinés par l'app au-dessus du fond, à remettre à chaque nouveau style. */
private fun addOverlays(context: android.content.Context, style: Style) {
    style.addSource(GeoJsonSource(SOURCE))
    style.addSource(GeoJsonSource(ME))
    style.addSource(GeoJsonSource(SHAPES))
    style.addSource(GeoJsonSource(STATIONS))
    style.addSource(GeoJsonSource(CENTER))
    style.addLayer(
        LineLayer("lignes-trace", SHAPES).withProperties(
            PropertyFactory.lineColor(Expression.get("couleur")),
            PropertyFactory.lineWidth(3.5f),
            PropertyFactory.lineOpacity(0.75f),
            PropertyFactory.lineCap("round"),
            PropertyFactory.lineJoin("round"),
        ),
    )
    style.addLayer(
        LineLayer("trajet-ligne", SOURCE).withProperties(
            PropertyFactory.lineColor(Expression.get("couleur")),
            PropertyFactory.lineWidth(Expression.get("largeur")),
            PropertyFactory.lineCap("round"),
            PropertyFactory.lineJoin("round"),
        ).withFilter(Expression.not(Expression.get("marche"))),
    )
    // Marche : pointillés ronds, comme sur les plans piétons.
    style.addLayer(
        LineLayer("trajet-marche", SOURCE).withProperties(
            PropertyFactory.lineColor(Expression.get("couleur")),
            PropertyFactory.lineWidth(4.5f),
            PropertyFactory.lineCap("round"),
            PropertyFactory.lineJoin("round"),
            PropertyFactory.lineDasharray(arrayOf(0.1f, 1.8f)),
        ).withFilter(Expression.get("marche")),
    )
    style.addLayer(
        CircleLayer("moi-halo", ME).withProperties(
            PropertyFactory.circleRadius(16f),
            PropertyFactory.circleColor("#13897E"),
            PropertyFactory.circleOpacity(0.18f),
        ),
    )
    style.addLayer(
        CircleLayer("moi-point", ME).withProperties(
            PropertyFactory.circleRadius(6f),
            PropertyFactory.circleColor("#13897E"),
            PropertyFactory.circleStrokeColor("#FFFFFF"),
            PropertyFactory.circleStrokeWidth(3f),
        ).withFilter(Expression.not(Expression.has("cap"))),
    )
    // Suivi : flèche verte orientée dans le sens de marche.
    style.addImage("fleche", arrowBitmap(context))
    style.addLayer(
        SymbolLayer("moi-fleche", ME).withProperties(
            PropertyFactory.iconImage("fleche"),
            PropertyFactory.iconRotate(Expression.get("cap")),
            PropertyFactory.iconRotationAlignment("map"),
            PropertyFactory.iconAllowOverlap(true),
            PropertyFactory.iconIgnorePlacement(true),
        ).withFilter(Expression.has("cap")),
    )
    style.addLayer(
        CircleLayer("gares-cercle", STATIONS).withProperties(
            PropertyFactory.circleRadius(Expression.switchCase(Expression.get("choisie"), Expression.literal(10f), Expression.literal(7f))),
            PropertyFactory.circleColor(Expression.switchCase(Expression.get("choisie"), Expression.literal("#F28C28"), Expression.literal("#FFFFFF"))),
            PropertyFactory.circleStrokeColor("#14315C"),
            PropertyFactory.circleStrokeWidth(2.5f),
        ),
    )
    style.addLayer(
        SymbolLayer("gares-nom", STATIONS).withProperties(
            PropertyFactory.textField(Expression.get("nom")),
            PropertyFactory.textSize(12f),
            PropertyFactory.textColor("#14315C"),
            PropertyFactory.textHaloColor("#FFFFFF"),
            PropertyFactory.textHaloWidth(1.5f),
            PropertyFactory.textOffset(arrayOf(0f, 1.3f)),
            PropertyFactory.textAnchor("top"),
            PropertyFactory.textOptional(true),
        ),
    )
    style.addLayer(
        CircleLayer("centre-point", CENTER).withProperties(
            PropertyFactory.circleRadius(7f),
            PropertyFactory.circleColor("#F28C28"),
            PropertyFactory.circleStrokeColor("#FFFFFF"),
            PropertyFactory.circleStrokeWidth(3f),
        ),
    )
}

/** Flèche de navigation : chevron vert bordé de blanc, pointe vers le haut (cap 0). */
private fun arrowBitmap(context: android.content.Context): android.graphics.Bitmap {
    val d = context.resources.displayMetrics.density
    val size = (34 * d).toInt()
    val bmp = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888)
    val c = android.graphics.Canvas(bmp)
    val path = android.graphics.Path().apply {
        moveTo(size / 2f, size * 0.08f)
        lineTo(size * 0.86f, size * 0.9f)
        lineTo(size / 2f, size * 0.7f)
        lineTo(size * 0.14f, size * 0.9f)
        close()
    }
    val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    paint.style = android.graphics.Paint.Style.FILL
    paint.color = android.graphics.Color.parseColor("#1F6B35")
    c.drawPath(path, paint)
    paint.style = android.graphics.Paint.Style.STROKE
    paint.strokeWidth = 2.5f * d
    paint.strokeJoin = android.graphics.Paint.Join.ROUND
    paint.color = android.graphics.Color.WHITE
    c.drawPath(path, paint)
    return bmp
}
