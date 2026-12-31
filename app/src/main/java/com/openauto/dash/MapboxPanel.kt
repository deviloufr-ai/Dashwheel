package com.openauto.dash

import android.graphics.Color
import android.location.Location
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.mapbox.android.gestures.StandardScaleGestureDetector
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
import com.mapbox.maps.SourceQueryOptions
import com.mapbox.maps.Style
import com.mapbox.maps.extension.style.expressions.generated.Expression
import com.mapbox.maps.extension.style.layers.addLayer
import com.mapbox.maps.extension.style.layers.generated.LineLayer
import com.mapbox.maps.extension.style.layers.generated.circleLayer
import com.mapbox.maps.extension.style.layers.generated.fillExtrusionLayer
import com.mapbox.maps.extension.style.layers.generated.lineLayer
import com.mapbox.maps.extension.style.layers.getLayerAs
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
import com.mapbox.maps.plugin.gestures.OnScaleListener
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.maplibre.navigation.core.models.DirectionsRoute
import org.maplibre.navigation.core.models.StepManeuver
import java.util.concurrent.CopyOnWriteArraySet

private const val TRAFFIC = "dw-traffic"
private const val ROUTE = "dw-route"
private const val ROUTE_EDGE = "dw-route-edge"
private const val MARKS = "dw-marks"
private const val RELIEF = "dw-relief"
private const val TURNS = "dw-turns"
private const val ROADS = "dw-roads"

/** The speeds, km/h, where the camera changes its view of the car ([speedBand]). */
private val SPEED_BOUNDS = intArrayOf(50, 90)
/** A change of view waits until the speed is this far past a bound: none at each wobble around it. */
private const val SPEED_MARGIN = 5

/**
 * The zoom to follow the car at: the driver's own ([own], null when they never pinched), but never so far from
 * the view's [auto] that the car is lost. A pinch over the whole world, before the map had found the car, used to stay.
 */
internal fun followZoom(own: Double?, auto: Double): Double = own?.coerceIn(auto - 5.0, auto + 2.0) ?: auto

/**
 * The zoom at which Mapbox's camera stands [distM] metres from the car on a map [heightDp] tall: it
 * stands 1.5 heights away, and a 512-wide tile spans the world at zoom 0 (as the companion's zoomFor).
 */
internal fun zoomAt(distM: Double, lat: Double, heightDp: Double): Double =
    (kotlin.math.ln(40_075_016.686 * kotlin.math.cos(Math.toRadians(lat)) * 1.5 * heightDp / (512.0 * distM)) / kotlin.math.ln(2.0)).coerceIn(3.0, 22.0)

/** [file]'s address as Mapbox loads it: Java writes `file:/…`, Mapbox's file loader only takes `file:///…`. */
internal fun mapboxFileUrl(file: java.io.File): String = file.toURI().toString().replaceFirst(Regex("^file:/(?!/)"), "file:///")

/**
 * The driver's own car ([MyCarLook]'s model) in place of the arrow. Its true size from zoom 21, about
 * the nearest view, and a little more from further off, where true to scale it is a dot: one and a half times at
 * 150 m, four at zoom 16, not to dwarf the houses. Under that, as many pixels at every zoom.
 * The model's nose is +x and Mapbox's north is -z, hence the quarter turn.
 * shortcut: the turn, and the car's height over the road (its origin is above its wheels), are from
 * Mapbox's papers, not yet seen on a unit. To set right from the first photo of it.
 */
@OptIn(com.mapbox.maps.MapboxExperimental::class)
private fun carPuck(model: java.io.File) = com.mapbox.maps.plugin.LocationPuck3D(
    modelUri = mapboxFileUrl(model),
    modelRotation = listOf(0f, 0f, -90f),
    modelScaleMode = com.mapbox.maps.plugin.ModelScaleMode.MAP,
    modelScaleExpression = "[\"interpolate\",[\"exponential\",0.5],[\"zoom\"],10,[\"literal\",[256,256,256]],16,[\"literal\",[4,4,4]],21,[\"literal\",[1,1,1]],22,[\"literal\",[1,1,1]]]"
)

/**
 * How wide the route's line is drawn at each zoom, as Mapbox reads it: [scale] times its usual width, and
 * [edge] pixels more on each side, for the outline under it.
 */
internal fun routeWidth(scale: Double, edge: Double = 0.0): String {
    fun at(width: Double) = width * scale + 2 * edge
    return """["interpolate",["exponential",1.5],["zoom"],8,${at(3.0)},14,${at(6.0)},18,${at(14.0)}]"""
}

/** The outline that stands out around a line of [argb]: near black around a light colour, white around a dark one. */
internal fun routeEdge(argb: Int): Int {
    val brightness = 0.299 * (argb shr 16 and 0xFF) + 0.587 * (argb shr 8 and 0xFF) + 0.114 * (argb and 0xFF)
    return if (brightness > 140) 0xFF14171C.toInt() else 0xFFFFFFFF.toInt()
}

/** The band of speed ([MapboxLook.Camera.views]) for [kmh], coming from band [was]. */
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
 * The guided route's line ends at the car: what is driven goes, a stretch at a time ([TRIM_STEP_M]).
 *
 * shortcut: the arrows of the turns already driven stay ([turnArrow]); and the dark map's colour sets
 * (Settings, Driving) do not reach it. To add when missed.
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
    // The map is seen from nearer or further as the car goes slower or faster ([MapboxLook.Camera]).
    // shortcut: always on. A switch when asked for.
    var band by remember { mutableIntStateOf(0) }
    // The camera is off the car: the button to go back to it shows.
    var away by remember { mutableStateOf(false) }
    fun followCar() {
        // Read here: the first composition's followCar is the one the map's listeners keep.
        val view = look.camera.views[band]
        val heightDp = mapView.height / context.resources.displayMetrics.density
        val zoom = if (heightDp > 0f) zoomAt(view.first, fixes.last?.latitude ?: map.cameraState.center.latitude(), heightDp.toDouble()) else 17.0
        val viewport = mapView.viewport
        viewport.transitionTo(
            viewport.makeFollowPuckViewportState(
                FollowPuckViewportStateOptions.Builder()
                    .zoom(followZoom(userZoom, zoom))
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
        // Only a pinch sets the driver's own zoom: a pan or a tilt leaves it.
        var pinched = false
        mapView.gestures.addOnScaleListener(object : OnScaleListener {
            override fun onScaleBegin(detector: StandardScaleGestureDetector) { pinched = true }
            override fun onScale(detector: StandardScaleGestureDetector) {}
            override fun onScaleEnd(detector: StandardScaleGestureDetector) {}
        })
        fun backToCarLater(byHand: Boolean) {
            resume?.cancel()
            resume = scope.launch {
                delay(TRACKING_RESUME_MS)
                if (byHand && pinched) userZoom = map.cameraState.zoom
                pinched = false
                followCar()
            }
        }
        val observer = ViewportStatusObserver { _, to, reason ->
            resume?.cancel()
            away = to is ViewportStatus.Idle
            if (to is ViewportStatus.Idle) backToCarLater(reason == ViewportStatusChangeReason.USER_INTERACTION)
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
                // A map the driver had just panned is already idle and tells the observer nothing: without this
                // the pan's own wait ran on, and took the zoom of the place shown for the driver's own.
                backToCarLater(byHand = false)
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
            look.colours.forEach { (tint, argb) -> set(tint.config, Value.valueOf(String.format("#%06X", argb and 0xFFFFFF))) }
        }
        style.setStyleLayerProperty(TRAFFIC, "visibility", Value.valueOf(if (MapboxLook.Flag.TRAFFIC in look) "visible" else "none"))
        // The route's line as the driver wants it, over any style.
        val colour = look.routeColour ?: MapboxLook.ROUTE_COLOUR
        style.getLayerAs<LineLayer>(ROUTE)?.lineColor(colour)?.lineWidth(Expression.fromRaw(routeWidth(look.routeWidth.scale)))
        style.getLayerAs<LineLayer>(ROUTE_EDGE)?.lineColor(routeEdge(colour))
            ?.lineWidth(Expression.fromRaw(routeWidth(look.routeWidth.scale, ROUTE_EDGE_PX)))
            ?.lineOpacity(if (look.routeOutline) 1.0 else 0.0)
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
    LaunchedEffect(tilted, band, look.camera) { if (fixes.last != null && mapView.viewport.status != ViewportStatus.Idle) followCar() }

    // Back on this page: on the car, not where the map was left.
    LaunchedEffect(pageActive) { if (pageActive && fixes.last != null) followCar() }

    var wasGuiding by remember { mutableStateOf(false) }
    LaunchedEffect(guidedRoute, styleLoads) {
        if (guidedRoute != null) {
            drawn.route = pointsOf(guidedRoute)
            drawn.cutM = 0.0
            drawn.turns = runCatching { turnsOf(guidedRoute) }.getOrDefault(emptyList())
            // Guidance starts: on the car at once, whatever the map was showing.
            if (!wasGuiding && fixes.last != null) { userZoom = null; followCar() }
            wasGuiding = true
        } else if (wasGuiding) {
            drawn.turns = emptyList()
            wasGuiding = false
            onGuidanceOver()
        }
        push()
    }

    // With no route to hold the car to, it is held on the road it drives: seen from 15 m, a GPS's few metres off put it on the pavement.
    val roads = remember { RoadsNear() }
    var raw by remember { mutableStateOf<Location?>(null) }
    fun place(loc: Location): Location {
        val heading = LocationFeed.headingDeg.value
        val fix = shownFix(loc, guidedLineNow.value, heading)
        val moved = fix.latitude != loc.latitude || fix.longitude != loc.longitude
        val on = if (moved) null else roads.snap(loc.latitude, loc.longitude, fix.bearing.takeIf { fix.hasBearing() })
        val shown = if (on == null) fix else Location(fix).apply { latitude = on.lat; longitude = on.lon; bearing = on.headingDeg }
        fixes.put(shown)
        return shown
    }
    fun readRoads(loc: Location) {
        if (!roads.wantsReading(loc.latitude, loc.longitude)) return
        roads.reading = true
        map.querySourceFeatures(ROADS, SourceQueryOptions(listOf("road"), DRIVEN)) { answer ->
            val found = answer.value.orEmpty().map { it.queriedFeature.feature }
            scope.launch {
                roads.lines = withContext(Dispatchers.Default) { roadsAround(found, loc.latitude, loc.longitude) }
                roads.read(loc.latitude, loc.longitude)
                // A parked car gets no new fix: the one it has is set right.
                raw?.let(::place)
            }
        }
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
            readRoads(loc)
            // Against the GPS's own last place, not the one on the road.
            if (raw?.let { isWander(stillNow, loc.distanceTo(it), loc.accuracy) } == true) return@collect
            raw = loc
            val shown = place(loc)
            // The guided line behind the car goes. Not with the car off the route, where the nearest place on it says little.
            guidedLineNow.value?.let { line ->
                val at = line.locate(shown.latitude, shown.longitude)
                if (at.offM <= RouteProgress.SNAP_OFF_M && kotlin.math.abs(at.alongM - drawn.cutM) >= TRIM_STEP_M) {
                    drawn.cutM = at.alongM
                    drawn.route = line.ahead(at.alongM).map { (lat, lon) -> Point.fromLngLat(lon, lat) }
                    push()
                }
            }
            // The first fix: now there is a car to close in on.
            if (last == null) followCar()
        }
    }

    // A layer of its own: each map frame re-records only this view, not the page over it.
    Box(Modifier.fillMaxSize()) {
        AndroidView(factory = { mapView }, modifier = Modifier.fillMaxSize().graphicsLayer())
        if (away && !wallpaper && fixes.last != null) IconButton(
            onClick = { userZoom = null; followCar() },
            modifier = Modifier.align(Alignment.CenterEnd).padding(10.dp).size(DashSize.TouchPrimary).background(OverlayBg, CircleShape)
        ) { Icon(Icons.Filled.MyLocation, contentDescription = stringResource(R.string.mapbox_recenter), tint = androidx.compose.ui.graphics.Color.White) }
    }
}

/** What the panel has asked to see over the map: put back after each style load. */
/** The roads a car drives on, of Mapbox Streets' classes: no path, no steps, no rail. */
private val DRIVEN = Expression.fromRaw("""["match",["get","class"],["motorway","motorway_link","trunk","trunk_link","primary","primary_link","secondary","secondary_link","tertiary","tertiary_link","street","street_limited","service"],true,false]""")

/** A road near the car, and whether it is driven only the way it is drawn. */
internal class NearRoad(points: List<Pair<Double, Double>>, val oneWay: Boolean) { val line = RouteProgress(points) }

/** The roads around the car, and where on them it is held when no route is guided. */
internal class RoadsNear {
    var lines: List<NearRoad> = emptyList()
    var reading = false
    private var at: Pair<Double, Double>? = null

    /** The roads are read again every [READ_EVERY_M], and at each fix until some are found: their tiles may still be on the way. */
    fun wantsReading(lat: Double, lon: Double): Boolean =
        !reading && (lines.isEmpty() || at?.let { metres(it.first, it.second, lat, lon) > READ_EVERY_M } != false)

    fun read(lat: Double, lon: Double) { at = lat to lon; reading = false }

    /** The nearest road within [OFF_M] going the car's way; null with none, or with no [headingDeg] to tell the way by. */
    fun snap(lat: Double, lon: Double, headingDeg: Float?): RouteProgress.Snapped? {
        if (headingDeg == null) return null
        return lines.flatMap { road ->
            listOfNotNull(
                road.line.snap(lat, lon, headingDeg),
                if (road.oneWay) null else road.line.snap(lat, lon, (headingDeg + 180f).mod(360f))?.let { it.copy(headingDeg = (it.headingDeg + 180f).mod(360f)) }
            )
        }.map { it to metres(lat, lon, it.lat, it.lon) }.filter { it.second <= OFF_M }.minByOrNull { it.second }?.first
    }

    companion object {
        /** A GPS's usual error. Further off, the car is in a yard or a field, and shows there. */
        const val OFF_M = 15.0
        const val READ_EVERY_M = 40.0
        /** Kept around the car: more than [READ_EVERY_M], for a fix or two while the next ones are read. */
        const val KEEP_M = 120.0

        fun metres(aLat: Double, aLon: Double, bLat: Double, bLon: Double): Double =
            Math.hypot((bLat - aLat) * 111_320.0, (bLon - aLon) * 111_320.0 * kotlin.math.cos(Math.toRadians(aLat)))
    }
}

/** Of the map's [found] roads, those passing within [RoadsNear.KEEP_M] of the car. */
private fun roadsAround(found: List<com.mapbox.geojson.Feature>, lat: Double, lon: Double): List<NearRoad> = found.flatMap { road ->
    val lines = when (val g = road.geometry()) {
        is LineString -> listOf(g.coordinates())
        is com.mapbox.geojson.MultiLineString -> g.coordinates()
        else -> emptyList()
    }
    val oneWay = road.hasProperty("oneway") && road.getStringProperty("oneway") == "true"
    lines.filter { it.size > 1 }.map { line -> NearRoad(line.map { it.latitude() to it.longitude() }, oneWay) }
        .filter { it.line.locate(lat, lon).offM <= RoadsNear.KEEP_M }
}

private class Drawn {
    var route: List<Point> = emptyList()
    /** How far along the guided route its line now starts, in metres. */
    var cutM = 0.0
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

/** The guided line is cut again once the car is this much further: a long route is not written out at every fix. */
private const val TRIM_STEP_M = 10.0

/** How far the route's outline goes past its line, on each side. */
private const val ROUTE_EDGE_PX = 2.0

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
    // The roads' lines, for the car to be held on ([RoadsNear]): Mapbox only reads a source some layer shows, hence one too faint to see.
    runCatching {
        style.addSource(vectorSource(ROADS) { url("mapbox://mapbox.mapbox-streets-v8") })
        style.addLayer(lineLayer(ROADS, ROADS) {
            sourceLayer("road")
            slot("bottom")
            lineWidth(1.0)
            lineOpacity(0.01)
        })
    }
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
        // Its outline, under it: seen only when asked for (Settings, Driving, Mapbox map).
        style.addLayer(lineLayer(ROUTE_EDGE, ROUTE) {
            slot("middle")
            lineWidth(Expression.fromRaw(routeWidth(1.0, ROUTE_EDGE_PX)))
            lineOpacity(0.0)
            lineCap(LineCap.ROUND)
            lineJoin(LineJoin.ROUND)
            lineEmissiveStrength(1.0)
        })
        style.addLayer(lineLayer(ROUTE, ROUTE) {
            slot("middle")
            lineColor(MapboxLook.ROUTE_COLOUR)
            lineWidth(Expression.fromRaw(routeWidth(1.0)))
            lineCap(LineCap.ROUND)
            lineJoin(LineJoin.ROUND)
            lineEmissiveStrength(1.0)
        })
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
