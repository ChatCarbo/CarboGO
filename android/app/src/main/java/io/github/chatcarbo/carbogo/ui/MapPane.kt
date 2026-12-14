package io.github.chatcarbo.carbogo.ui

import android.annotation.SuppressLint
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import io.github.chatcarbo.carbogo.GeoPoint
import io.github.chatcarbo.carbogo.MapLine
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
    /** Change à chaque appui sur « Me localiser » : recentrage immédiat sur la position connue. */
    recenterKey: Int = 0,
    /** Suivi du trajet (« Y aller ») : la carte suit la position en temps réel. */
    follow: Boolean = false,
) {
    val tap by rememberUpdatedState(onMarkerTap)
    val longPress by rememberUpdatedState(onLongPress)
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val mapView = remember {
        MapLibre.getInstance(context)
        MapView(context).apply { onCreate(null) }
    }
    var map by remember { mutableStateOf<MapLibreMap?>(null) }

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
            m.cameraPosition = CameraPosition.Builder().target(LatLng(48.8566, 2.3522)).zoom(10.5).build()
            m.setStyle(Style.Builder().fromUri(STYLE_URL)) { style ->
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
                    ),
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
    }

    LaunchedEffect(map, shapes) {
        val style = map?.style ?: return@LaunchedEffect
        val features = shapes.filter { it.points.size >= 2 }.map { l ->
            Feature.fromGeometry(LineString.fromLngLats(l.points.map { Point.fromLngLat(it.lon, it.lat) })).apply {
                addStringProperty("couleur", l.color)
            }
        }
        style.getSourceAs<GeoJsonSource>(SHAPES)?.setGeoJson(FeatureCollection.fromFeatures(features))
    }

    LaunchedEffect(map, markers, selected) {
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

    LaunchedEffect(map, focus, bottomPaddingPx) {
        val m = map ?: return@LaunchedEffect
        val style = m.style ?: return@LaunchedEffect
        val features = listOfNotNull(focus?.let { Feature.fromGeometry(Point.fromLngLat(it.lon, it.lat)) })
        style.getSourceAs<GeoJsonSource>(CENTER)?.setGeoJson(FeatureCollection.fromFeatures(features))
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

    LaunchedEffect(map, location) {
        val m = map ?: return@LaunchedEffect
        val style = m.style ?: return@LaunchedEffect
        val features = listOfNotNull(location?.let { Feature.fromGeometry(Point.fromLngLat(it.lon, it.lat)) })
        style.getSourceAs<GeoJsonSource>(ME)?.setGeoJson(FeatureCollection.fromFeatures(features))
        if (location != null && follow) {
            // Suivi : la carte reste centrée sur la position, au moins au zoom des rues.
            val zoom = maxOf(m.cameraPosition.zoom, 16.5)
            m.easeCamera(CameraUpdateFactory.newLatLngZoom(LatLng(location.lat, location.lon), zoom), 600)
        } else if (location != null && plan == null && focus == null) {
            m.easeCamera(CameraUpdateFactory.newLatLngZoom(LatLng(location.lat, location.lon), 15.0))
        }
    }

    // Cadrage seulement quand le trajet change, pas quand un chemin piéton arrive.
    val fitKey = plan?.let { p -> listOf(p.depart, p.arrive, p.legs.size, p.legs.firstOrNull()?.path?.firstOrNull()) }
    LaunchedEffect(map, plan) {
        val m = map ?: return@LaunchedEffect
        val style = m.style ?: return@LaunchedEffect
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

    AndroidView(factory = { mapView }, modifier = modifier)
}
