package com.openauto.dash

import android.graphics.Color
import android.location.Location
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.mapbox.bindgen.Value
import com.mapbox.common.MapboxOptions
import com.mapbox.geojson.FeatureCollection
import com.mapbox.geojson.LineString
import com.mapbox.geojson.MultiPoint
import com.mapbox.geojson.MultiPolygon
import com.mapbox.geojson.Point
import com.mapbox.maps.CameraOptions
import com.mapbox.maps.EdgeInsets
import com.mapbox.maps.MapInitOptions
import com.mapbox.maps.MapView
import com.mapbox.maps.Style
import com.mapbox.maps.extension.style.expressions.generated.Expression
import com.mapbox.maps.extension.style.layers.addLayer
import com.mapbox.maps.extension.style.layers.generated.circleLayer
import com.mapbox.maps.extension.style.layers.generated.fillExtrusionLayer
import com.mapbox.maps.extension.style.layers.generated.lineLayer
import com.mapbox.maps.extension.style.layers.properties.generated.LineCap
import com.mapbox.maps.extension.style.layers.properties.generated.LineJoin
import com.mapbox.maps.extension.style.layers.properties.generated.ProjectionName
import com.mapbox.maps.extension.style.precipitations.generated.rain
import com.mapbox.maps.extension.style.precipitations.generated.removeRain
import com.mapbox.maps.extension.style.precipitations.generated.removeSnow
import com.mapbox.maps.extension.style.precipitations.generated.setRain
import com.mapbox.maps.extension.style.precipitations.generated.setSnow
import com.mapbox.maps.extension.style.precipitations.generated.snow
import com.mapbox.maps.extension.style.projection.generated.projection
import com.mapbox.maps.extension.style.projection.generated.setProjection
import com.mapbox.maps.extension.style.sources.addSource
import com.mapbox.maps.extension.style.sources.generated.GeoJsonSource
import com.mapbox.maps.extension.style.sources.generated.geoJsonSource
import com.mapbox.maps.extension.style.sources.generated.rasterDemSource
import com.mapbox.maps.extension.style.sources.generated.vectorSource
import com.mapbox.maps.extension.style.terrain.generated.removeTerrain
import com.mapbox.maps.extension.style.terrain.generated.setTerrain
import com.mapbox.maps.extension.style.terrain.generated.terrain
import com.mapbox.maps.extension.style.sources.getSourceAs
import com.mapbox.maps.plugin.PuckBearing
import com.mapbox.maps.plugin.animation.flyTo
import com.mapbox.maps.plugin.compass.compass
import com.mapbox.maps.plugin.gestures.addOnMapLongClickListener
import com.mapbox.maps.plugin.gestures.gestures
import com.mapbox.maps.plugin.locationcomponent.LocationConsumer
import com.mapbox.maps.plugin.locationcomponent.LocationProvider
import com.mapbox.maps.plugin.locationcomponent.createDefault2DPuck
import com.mapbox.maps.plugin.locationcomponent.location
import com.mapbox.maps.plugin.scalebar.scalebar
import com.mapbox.maps.plugin.viewport.ViewportStatus
import com.mapbox.maps.plugin.viewport.ViewportStatusObserver
import com.mapbox.maps.plugin.viewport.data.FollowPuckViewportStateBearing
import com.mapbox.maps.plugin.viewport.data.FollowPuckViewportStateOptions
import com.mapbox.maps.plugin.viewport.data.ViewportStatusChangeReason
import com.mapbox.maps.plugin.viewport.viewport
import com.openauto.dash.vehicle.speedKmhFlow
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.maplibre.navigation.core.models.DirectionsRoute
import org.maplibre.navigation.core.models.StepManeuver
import java.util.concurrent.CopyOnWriteArraySet

private const val TRAFFIC = "dw-traffic"
private const val ROUTE = "dw-route"
private const val MARKS = "dw-marks"
private const val RELIEF = "dw-relief"
private const val TURNS = "dw-turns"
private const val WALLS = "dw-walls"
private const val WALL_DAY = "dw-wall-day"
private const val WALL_NIGHT = "dw-wall-night"

/**
 * One storey and two bays of a wall, as Road watch's 3D map paints its buildings: by day the wall and its
 * glass, darker; at night a dark wall, one window lit.
 */
private fun wallPattern(night: Boolean): android.graphics.Bitmap {
    val bitmap = android.graphics.Bitmap.createBitmap(64, 64, android.graphics.Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bitmap)
    val paint = android.graphics.Paint()
    canvas.drawColor(if (night) Color.rgb(0x1A, 0x1D, 0x24) else Color.rgb(0xD5, 0xD8, 0xDE))
    paint.color = if (night) Color.rgb(0x12, 0x15, 0x1A) else Color.rgb(0xAA, 0xAD, 0xB2)
    canvas.drawRect(0f, 52f, 64f, 56f, paint)
    listOf(8f, 40f).forEachIndexed { i, x ->
        paint.color = if (!night) Color.rgb(0x3A, 0x46, 0x55) else if (i == 0) Color.rgb(0xFF, 0xD2, 0x7A) else Color.rgb(0x1C, 0x22, 0x2C)
        canvas.drawRect(x, 14f, x + 16f, 46f, paint)
    }
    return bitmap
}

/** The speeds, km/h, where the camera changes its view of the car ([speedBand]). */
private val SPEED_BOUNDS = intArrayOf(50, 90)
/** A change of view waits until the speed is this far past a bound: none at each wobble around it. */
private const val SPEED_MARGIN = 5
/**
 * How far the camera is from the car, in metres, and its tilt, for each band: up to town speeds it is
 * low and close behind the car, as near as Road watch's 3D road is (its MAP_DIST_M and LOW_PITCH_DEG),
 * the 3D buildings standing against the horizon; faster, it rises and backs off to show more road ahead.
 */
private val SPEED_VIEWS = listOf(20.0 to 75.0, 150.0 to 64.0, 350.0 to 52.0)

/**
 * The zoom at which Mapbox's camera stands [distM] metres from the car on a map [heightDp] tall: it
 * stands 1.5 heights away, and a 512-wide tile spans the world at zoom 0 (as the companion's zoomFor).
 */
internal fun zoomAt(distM: Double, lat: Double, heightDp: Double): Double =
    (kotlin.math.ln(40_075_016.686 * kotlin.math.cos(Math.toRadians(lat)) * 1.5 * heightDp / (512.0 * distM)) / kotlin.math.ln(2.0)).coerceIn(3.0, 22.0)

/**
 * The driver's own car ([MyCarLook]'s model) in place of the arrow. Its true size from zoom 21, about
 * the nearest view, then as many pixels at every zoom under it: true to scale it is a dot from further off.
 * The model's nose is +x and Mapbox's north is -z, hence the quarter turn.
 * shortcut: the turn, and the car's height over the road (its origin is above its wheels), are from
 * Mapbox's papers, not yet seen on a unit. To set right from the first photo of it.
 */
@OptIn(com.mapbox.maps.MapboxExperimental::class)
private fun carPuck(model: java.io.File) = com.mapbox.maps.plugin.LocationPuck3D(
    modelUri = model.toURI().toString(),
    modelRotation = listOf(0f, 0f, -90f),
    modelScaleMode = com.mapbox.maps.plugin.ModelScaleMode.MAP,
    modelScaleExpression = "[\"interpolate\",[\"exponential\",0.5],[\"zoom\"],10,[\"literal\",[2048,2048,2048]],21,[\"literal\",[1,1,1]],22,[\"literal\",[1,1,1]]]"
)

/** The band of [SPEED_VIEWS] for [kmh], coming from band [was]. */
internal fun speedBand(kmh: Int, was: Int): Int {
    var band = was.coerceIn(0, SPEED_BOUNDS.size)
    while (band < SPEED_BOUNDS.size && kmh >= SPEED_BOUNDS[band] + SPEED_MARGIN) band++
    while (band > 0 && kmh < SPEED_BOUNDS[band - 1] - SPEED_MARGIN) band--
    return band
}

/**
 * The map drawn by Mapbox's own Maps SDK, for a driver who gave a Mapbox token (Your API keys): Mapbox's
 * Standard style, lit for the day or the night, where the map servers page leaves the defaults, else the
 * mapbox:// style named there ([styleUri]); live traffic over the roads; the car's arrow from Dashwheel's
 * own fixes; the route as one line. Mapbox's mark and its (i) stay on the map, as its terms ask.
 *
 * shortcut: the guided route is one whole line, with no travelled part as MapLibre's has (its turns have
 * their arrows, [turnArrow]); and the dark map's colour sets (Settings, Driving) do not reach it. To add when missed.
 */
@Composable
@OptIn(com.mapbox.maps.MapboxExperimental::class)
internal fun MapboxMap(
    token: String,
    styleUri: String,
    light: Boolean,
    wallpaper: Boolean,
    hasLocation: Boolean,
    guidedRoute: DirectionsRoute?,
    guidedLine: RouteProgress?,
    onEngine: (MapEngine) -> Unit,
    onLongPress: (Double, Double) -> Unit,
    onGuidanceOver: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val onLongPressNow = rememberUpdatedState(onLongPress)
    val guidedLineNow = rememberUpdatedState(guidedLine)
    val mapView = remember {
        MapboxOptions.accessToken = token
        MapView(context, MapInitOptions(context, textureView = true)).apply {
            scalebar.enabled = false
            compass.enabled = false
            // Under the dashboard nothing reaches the map by touch anyway.
            if (wallpaper) gestures.updateSettings {
                scrollEnabled = false; pinchToZoomEnabled = false; rotateEnabled = false; pitchEnabled = false
                doubleTapToZoomInEnabled = false; doubleTouchToZoomOutEnabled = false; quickZoomEnabled = false
            } else keepsItsDrags()
        }
    }
    val map = mapView.mapboxMap
    val drawn = remember { Drawn() }
    // How the driver set it (Settings, Driving, Mapbox map).
    val look by MapboxLook.current.collectAsState()
    // Mapbox Standard where the map servers page leaves the defaults: only it takes a light, a theme and what to show.
    val standard = styleUri == MapServers.MAPBOX_STYLE_DARK || styleUri == MapServers.MAPBOX_STYLE_LIGHT
    val fixes = remember { FeedFixes() }

    // The same paces as MapLibre's map: slow on a page off screen and under a parked car's dashboard.
    val pageActive = LocalPageActive.current
    val parked = !rememberMoving(enabled = true, demo = false).value
    val stillNow by rememberUpdatedState(parked)
    LaunchedEffect(pageActive, wallpaper && parked) {
        mapView.setMaximumFps(if (!pageActive || (wallpaper && parked)) HIDDEN_FPS else if (wallpaper) WALLPAPER_FPS else Int.MAX_VALUE)
        if (pageActive) map.triggerRepaint()
    }

    fun push() {
        val style = map.style ?: return
        style.getSourceAs<GeoJsonSource>(ROUTE)?.let {
            if (drawn.route.size > 1) it.geometry(LineString.fromLngLats(drawn.route)) else it.featureCollection(FeatureCollection.fromFeatures(emptyList()))
        }
        style.getSourceAs<GeoJsonSource>(TURNS)?.geometry(MultiPolygon.fromLngLats(drawn.turns.map { listOf(it) }))
        style.getSourceAs<GeoJsonSource>(MARKS)?.geometry(MultiPoint.fromLngLats(drawn.marks.toList()))
    }

    // The zoom the driver last pinched to: following comes back at it.
    var userZoom by remember { mutableStateOf<Double?>(null) }
    // The map is seen from nearer or further as the car goes slower or faster ([SPEED_VIEWS]).
    // shortcut: always on. A switch when asked for.
    var band by remember { mutableIntStateOf(0) }
    fun followCar() {
        // Read here: the first composition's followCar is the one the map's listeners keep.
        val view = SPEED_VIEWS[band]
        val heightDp = mapView.height / context.resources.displayMetrics.density
        val zoom = if (heightDp > 0f) zoomAt(view.first, fixes.last?.latitude ?: map.cameraState.center.latitude(), heightDp.toDouble()) else 17.0
        val viewport = mapView.viewport
        viewport.transitionTo(
            viewport.makeFollowPuckViewportState(
                FollowPuckViewportStateOptions.Builder()
                    .zoom(userZoom ?: zoom)
                    .pitch(if (MapboxLook.Flag.TILTED !in look) 0.0 else view.second)
                    .bearing(FollowPuckViewportStateBearing.SyncWithLocationPuck)
                    // A wallpaper's car sits in the lower part of the screen, between the panels.
                    .padding(EdgeInsets(if (wallpaper) mapView.height * 0.42 else 0.0, 0.0, 0.0, 0.0))
                    .build()
            )
        )
    }

    DisposableEffect(Unit) {
        // A pan, a pinch or a camera move of ours (a search hit, a route found) stops the following:
        // in a car the map comes back to the vehicle by itself, a few seconds after.
        var resume: Job? = null
        val observer = ViewportStatusObserver { _, to, reason ->
            resume?.cancel()
            if (to is ViewportStatus.Idle) resume = scope.launch {
                delay(TRACKING_RESUME_MS)
                if (reason == ViewportStatusChangeReason.USER_INTERACTION) userZoom = map.cameraState.zoom
                followCar()
            }
        }
        mapView.viewport.addStatusObserver(observer)
        mapView.gestures.addOnMapLongClickListener { point ->
            onLongPressNow.value(point.latitude(), point.longitude())
            true
        }
        onEngine(object : MapEngine {
            override fun lastFix() = fixes.last
            override fun mark(lat: Double, lng: Double) { drawn.marks += Point.fromLngLat(lng, lat); push() }
            override fun show(lat: Double, lng: Double, zoom: Double) {
                mapView.viewport.idle()
                map.flyTo(CameraOptions.Builder().center(Point.fromLngLat(lng, lat)).zoom(zoom).build())
            }
            // shortcut: the first route only, not the other ways there MapLibre's map also draws.
            override fun preview(routes: List<DirectionsRoute>) {
                drawn.route = routes.firstOrNull()?.let(::pointsOf).orEmpty()
                drawn.turns = routes.firstOrNull()?.let { runCatching { turnsOf(it) }.getOrNull() }.orEmpty()
                push()
            }
            override fun clear() { drawn.route = emptyList(); drawn.turns = emptyList(); drawn.marks.clear(); push() }
            override fun follow() = followCar()
        })
        onDispose {
            resume?.cancel()
            // Out of the page for good: the view's own lifecycle only ends with the activity's.
            runCatching { mapView.onStop(); mapView.onDestroy() }
        }
    }

    // What is drawn over the style goes back on each time one loads.
    var styleLoads by remember { mutableIntStateOf(0) }
    // A part given back Mapbox's own colour has no value to set: the style is loaded afresh for it.
    LaunchedEffect(styleUri, look.satellite, look.colours.keys) {
        map.loadStyle(if (!standard) styleUri else if (look.satellite) Style.STANDARD_SATELLITE else Style.STANDARD) { style ->
            addOwnLayers(style)
            styleLoads++
        }
    }
    // The light, the colours and what the map shows: set on the loaded style, without loading it again.
    LaunchedEffect(styleLoads, look, light) {
        val style = map.style ?: return@LaunchedEffect
        if (standard) {
            fun set(name: String, value: Value) = style.setStyleImportConfigProperty("basemap", name, value)
            set("lightPreset", Value.valueOf(look.light.preset ?: if (light) "day" else "night"))
            set("theme", Value.valueOf(look.theme.id))
            set("font", Value.valueOf(look.font))
            set("densityPointOfInterestLabels", Value.valueOf(look.density.toLong()))
            MapboxLook.Flag.entries.forEach { flag -> flag.config?.let { set(it, Value.valueOf(flag in look)) } }
            // Our own walls stand where Mapbox's plain buildings stood.
            set("show3dBuildings", Value.valueOf(MapboxLook.Flag.WINDOWS !in look))
            look.colours.forEach { (tint, argb) -> set(tint.config, Value.valueOf(String.format("#%06X", argb and 0xFFFFFF))) }
        }
        style.setStyleLayerProperty(TRAFFIC, "visibility", Value.valueOf(if (MapboxLook.Flag.TRAFFIC in look) "visible" else "none"))
        val walls = MapboxLook.Flag.WINDOWS in look && MapboxLook.Flag.BUILDINGS in look
        style.setStyleLayerProperty(WALLS, "visibility", Value.valueOf(if (walls) "visible" else "none"))
        val dark = (look.light.preset ?: if (light) "day" else "night").let { it == "night" || it == "dusk" }
        style.setStyleLayerProperty(WALLS, "fill-extrusion-pattern", Value.valueOf(if (dark) WALL_NIGHT else WALL_DAY))
        style.setProjection(projection(if (MapboxLook.Flag.GLOBE in look) ProjectionName.GLOBE else ProjectionName.MERCATOR))
        // The ground's hills and valleys, from Mapbox's own heights of the world.
        runCatching {
            if (MapboxLook.Flag.RELIEF in look) {
                if (!style.styleSourceExists(RELIEF)) style.addSource(rasterDemSource(RELIEF) { url("mapbox://mapbox.mapbox-terrain-dem-v1"); tileSize(514) })
                style.setTerrain(terrain(RELIEF))
            } else style.removeTerrain()
        }
        // Rain or snow over the map: Mapbox's own, still marked experimental in its SDK.
        runCatching {
            if (look.weather == MapboxLook.Weather.RAIN) style.setRain(rain { }) else style.removeRain()
            if (look.weather == MapboxLook.Weather.SNOW) style.setSnow(snow { }) else style.removeSnow()
        }
        mapView.compass.enabled = MapboxLook.Flag.COMPASS in look
        mapView.scalebar.enabled = MapboxLook.Flag.SCALE in look
    }
    val tilted = MapboxLook.Flag.TILTED in look
    // No speed known (a tunnel, no source): the view stays as it was. A new band forgets the driver's own zoom.
    LaunchedEffect(Unit) {
        speedKmhFlow().collect { kmh ->
            val now = speedBand(kmh ?: return@collect, band)
            if (now != band) { userZoom = null; band = now }
        }
    }
    // Not under the driver's finger or over a place just shown: the camera takes the new view when it comes back to the car.
    LaunchedEffect(tilted, band) { if (fixes.last != null && mapView.viewport.status != ViewportStatus.Idle) followCar() }

    var wasGuiding by remember { mutableStateOf(false) }
    LaunchedEffect(guidedRoute, styleLoads) {
        if (guidedRoute != null) {
            drawn.route = pointsOf(guidedRoute)
            drawn.turns = runCatching { turnsOf(guidedRoute) }.getOrDefault(emptyList())
            wasGuiding = true
        } else if (wasGuiding) {
            drawn.turns = emptyList()
            wasGuiding = false
            onGuidanceOver()
        }
        push()
    }

    // The arrow follows Dashwheel's own fixes ([LocationFeed]), as on MapLibre's map: no second GPS listener,
    // and none of a parked car's wander.
    val carModel = rememberCar3DModel()
    LaunchedEffect(hasLocation, carModel) {
        if (!hasLocation) return@LaunchedEffect
        mapView.location.setLocationProvider(fixes)
        mapView.location.updateSettings {
            enabled = true
            locationPuck = carModel?.let(::carPuck) ?: createDefault2DPuck(withBearing = true)
            puckBearingEnabled = true
            puckBearing = PuckBearing.COURSE
        }
        LocationFeed.location.collect { loc ->
            if (loc == null) return@collect
            val last = fixes.last
            if (last != null && isWander(stillNow, loc.distanceTo(last), loc.accuracy)) return@collect
            fixes.put(shownFix(loc, guidedLineNow.value, LocationFeed.headingDeg.value))
            // The first fix: now there is a car to close in on.
            if (last == null) followCar()
        }
    }

    // A layer of its own: each map frame re-records only this view, not the page over it.
    AndroidView(factory = { mapView }, modifier = Modifier.fillMaxSize().graphicsLayer())
}

/** What the panel has asked to see over the map: put back after each style load. */
private class Drawn {
    var route: List<Point> = emptyList()
    /** An arrow over the road at each turn of the guided route ([turnArrow]). */
    var turns: List<List<Point>> = emptyList()
    val marks = ArrayList<Point>()
}

private fun pointsOf(route: DirectionsRoute): List<Point> =
    Polyline.decode(route.geometry, 6).map { (lat, lon) -> Point.fromLngLat(lon, lat) }

/** The arrows of [route]'s turns: none at its start, its end, or where the way goes straight on. */
private fun turnsOf(route: DirectionsRoute): List<List<Point>> {
    val line = Polyline.decode(route.geometry, 6)
    return route.legs.flatMap { it.steps }.mapNotNull { step ->
        val m = step.maneuver
        if (m.type == StepManeuver.Type.DEPART || m.type == StepManeuver.Type.ARRIVE || m.modifier == null || m.modifier?.text == "straight") return@mapNotNull null
        turnArrow(line, m.location.latitude, m.location.longitude)?.map { (lat, lon) -> Point.fromLngLat(lon, lat) }
    }
}

/**
 * An arrow lying along [line] (lat, lon points) through the turn at ([lat], [lon]), as a game paints one on
 * the road: its shaft from [ARROW_BEFORE_M] before the turn to [ARROW_AFTER_M] past it, bent as the road
 * bends, its head beyond. The outline's corners, closed; null where the line is too short for one.
 */
internal fun turnArrow(line: List<Pair<Double, Double>>, lat: Double, lon: Double): List<Pair<Double, Double>>? {
    if (line.size < 2) return null
    val kLat = 111_320.0
    val kLon = 111_320.0 * kotlin.math.cos(Math.toRadians(lat))
    val xs = DoubleArray(line.size) { (line[it].second - lon) * kLon }
    val ys = DoubleArray(line.size) { (line[it].first - lat) * kLat }
    val cum = DoubleArray(line.size)
    for (i in 1 until line.size) cum[i] = cum[i - 1] + Math.hypot(xs[i] - xs[i - 1], ys[i] - ys[i - 1])
    val at = cum[line.indices.minByOrNull { Math.hypot(xs[it], ys[it]) } ?: return null]
    val from = (at - ARROW_BEFORE_M).coerceAtLeast(0.0)
    val to = (at + ARROW_AFTER_M).coerceAtMost(cum.last())
    if (to - from < ARROW_HEAD_M) return null
    fun place(along: Double): DoubleArray {
        val i = (1 until line.size).firstOrNull { cum[it] >= along } ?: line.lastIndex
        val t = if (cum[i] > cum[i - 1]) (along - cum[i - 1]) / (cum[i] - cum[i - 1]) else 0.0
        return doubleArrayOf(xs[i - 1] + (xs[i] - xs[i - 1]) * t, ys[i - 1] + (ys[i] - ys[i - 1]) * t)
    }
    val path = ArrayList<DoubleArray>()
    path += place(from)
    for (i in line.indices) if (cum[i] > from + 0.5 && cum[i] < to - 0.5) path += doubleArrayOf(xs[i], ys[i])
    path += place(to)
    // The way the road goes at each corner of the path: the mean of the stretch before it and the one after.
    fun dir(a: DoubleArray, b: DoubleArray) = Math.hypot(b[0] - a[0], b[1] - a[1]).let { d -> if (d == 0.0) doubleArrayOf(0.0, 0.0) else doubleArrayOf((b[0] - a[0]) / d, (b[1] - a[1]) / d) }
    val dirs = path.indices.map { i ->
        val before = dir(path[maxOf(i - 1, 0)], path[minOf(maxOf(i, 1), path.lastIndex)])
        val after = dir(path[minOf(i, path.lastIndex - 1)], path[minOf(i + 1, path.lastIndex)])
        dir(doubleArrayOf(0.0, 0.0), doubleArrayOf(before[0] + after[0], before[1] + after[1])).takeIf { it[0] != 0.0 || it[1] != 0.0 } ?: after
    }
    // Left of the way is (-dy, dx).
    fun side(i: Int, half: Double) = doubleArrayOf(path[i][0] - dirs[i][1] * half, path[i][1] + dirs[i][0] * half)
    val last = path.lastIndex
    val ring = ArrayList<DoubleArray>()
    for (i in 0..last) ring += side(i, ARROW_SHAFT_M / 2)
    ring += side(last, ARROW_WIDTH_M / 2)
    ring += doubleArrayOf(path[last][0] + dirs[last][0] * ARROW_HEAD_M, path[last][1] + dirs[last][1] * ARROW_HEAD_M)
    ring += side(last, -ARROW_WIDTH_M / 2)
    for (i in last downTo 0) ring += side(i, -ARROW_SHAFT_M / 2)
    ring += ring.first()
    return ring.map { (lat + it[1] / kLat) to (lon + it[0] / kLon) }
}

private const val ARROW_BEFORE_M = 22.0
private const val ARROW_AFTER_M = 10.0
private const val ARROW_HEAD_M = 5.0
private const val ARROW_SHAFT_M = 1.6
private const val ARROW_WIDTH_M = 4.4

/** Dashwheel's fixes handed to the map's arrow. */
private class FeedFixes : LocationProvider {
    private val consumers = CopyOnWriteArraySet<LocationConsumer>()
    var last: Location? = null
        private set

    fun put(loc: Location) {
        last = loc
        consumers.forEach { tell(it, loc) }
    }

    private fun tell(consumer: LocationConsumer, loc: Location) {
        consumer.onLocationUpdated(Point.fromLngLat(loc.longitude, loc.latitude))
        if (loc.hasBearing()) consumer.onBearingUpdated(loc.bearing.toDouble())
    }

    override fun registerLocationConsumer(locationConsumer: LocationConsumer) {
        consumers += locationConsumer
        last?.let { tell(locationConsumer, it) }
    }

    override fun unRegisterLocationConsumer(locationConsumer: LocationConsumer) {
        consumers -= locationConsumer
    }
}

/**
 * Live traffic (green where it flows, to dark red where it stands), the route and the marks. In the middle
 * of Mapbox Standard (over its roads, under its names), and lit by themselves, not by its night.
 */
private fun addOwnLayers(style: Style) {
    runCatching {
        style.addSource(vectorSource(TRAFFIC) { url("mapbox://mapbox.mapbox-traffic-v1") })
        style.addLayer(lineLayer(TRAFFIC, TRAFFIC) {
            sourceLayer("traffic")
            slot("middle")
            lineColor(Expression.fromRaw("""["match",["get","congestion"],"moderate","#F2A33A","heavy","#E5484D","severe","#8E1B23","#3FA66A"]"""))
            lineWidth(Expression.fromRaw("""["interpolate",["exponential",1.5],["zoom"],8,1,14,3,18,10]"""))
            lineOpacity(0.8)
            lineCap(LineCap.ROUND)
            lineEmissiveStrength(1.0)
        })
    }
    runCatching {
        style.addSource(geoJsonSource(ROUTE))
        style.addLayer(lineLayer(ROUTE, ROUTE) {
            slot("middle")
            lineColor(Color.parseColor("#8AB4F8"))
            lineWidth(Expression.fromRaw("""["interpolate",["exponential",1.5],["zoom"],8,3,14,6,18,14]"""))
            lineCap(LineCap.ROUND)
            lineJoin(LineJoin.ROUND)
            lineEmissiveStrength(1.0)
        })
    }
    runCatching {
        // Walls with windows on every building ([MapboxLook.Flag.WINDOWS]): Mapbox's streets' own outlines
        // and heights, hidden until asked for.
        // shortcut: a landmark keeps Mapbox's model with this box inside it, and how big a window comes out
        // on a wall is Mapbox's doing, not yet seen on a unit. To set right from the first photo of it.
        style.addImage(WALL_DAY, wallPattern(false))
        style.addImage(WALL_NIGHT, wallPattern(true))
        style.addSource(vectorSource(WALLS) { url("mapbox://mapbox.mapbox-streets-v8") })
        style.addLayer(fillExtrusionLayer(WALLS, WALLS) {
            sourceLayer("building")
            slot("middle")
            minZoom(15.0)
            filter(Expression.fromRaw("""["all",["==",["get","extrude"],"true"],["!=",["get","underground"],"true"]]"""))
            fillExtrusionPattern(WALL_DAY)
            fillExtrusionHeight(Expression.fromRaw("""["get","height"]"""))
            fillExtrusionBase(Expression.fromRaw("""["get","min_height"]"""))
            fillExtrusionVerticalGradient(true)
            visibility(com.mapbox.maps.extension.style.layers.properties.generated.Visibility.NONE)
        })
    }
    runCatching {
        // The turns' arrows: slabs held a little over the road, lit, as a game's.
        style.addSource(geoJsonSource(TURNS))
        style.addLayer(fillExtrusionLayer(TURNS, TURNS) {
            slot("middle")
            fillExtrusionColor(Color.parseColor("#FFD84D"))
            fillExtrusionBase(0.6)
            fillExtrusionHeight(0.9)
            fillExtrusionEmissiveStrength(1.0)
        })
        style.addSource(geoJsonSource(MARKS))
        style.addLayer(circleLayer(MARKS, MARKS) {
            slot("top")
            circleRadius(8.0)
            circleColor(Color.parseColor("#F28B82"))
            circleStrokeColor(Color.WHITE)
            circleStrokeWidth(2.0)
            circleEmissiveStrength(1.0)
        })
    }
}
