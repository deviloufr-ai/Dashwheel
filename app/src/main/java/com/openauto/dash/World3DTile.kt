package com.openauto.dash

import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.material.icons.filled.Tune
import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.location.Location
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Terrain
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import org.maplibre.navigation.core.models.DirectionsRoute
import java.util.Locale

/**
 * The World in 3D tile (experimental, offered while Experimental features are
 * on): the country around the car, its relief, buildings, woods and roads,
 * drawn from open data by a page of ours in a WebView (tools/world3d, built
 * into assets/world3d). The page is given the car's fixes, the guided route
 * and the walls the phone photographed ([WorldWalls]), and nothing else; it
 * asks the map servers for the area itself. It is a view of Dashwheel's own
 * navigation: the route is the in-app guidance's, else the one worked out to
 * where Maps or Waze is going ([ShadowRoute]).
 */
private const val TAG = "World3D"

/** The page is served from the app's own assets under this address: a real origin, which its worker and its map requests need. */
private const val HOST = "appassets.androidplatform.net"
private val LANDMARK = Regex("/world3d/models/(\\d{1,6})\\.glb")
private const val PAGE = "https://$HOST/world3d/index.html#live"

/** A fix older than this says where the car was, not how fast it goes. */
private const val SPEED_FRESH_NS = 4_000_000_000L

/** The page is started again this many times after its process died, then the tile says it can't. */
private const val MAX_RESTARTS = 2

/** The page answers within this long, or it never will (a WebView too old for it). */
private const val ANSWER_MS = 20_000L

/** What the page says of itself (`dashwheel.state()`). */
internal enum class World3DState { LOADING, READY, OFFLINE, CANNOT }

/** The calls the tile makes to the page, as script. */
internal object World3DScript {
    val VIEWS = listOf("close", "high", "bird")

    fun fix(lat: Double, lon: Double, headingDeg: Float?, speedMs: Float): String =
        String.format(Locale.ROOT, "dashwheel.fix(%.7f,%.7f,%s,%.2f)", lat, lon, headingDeg?.let { String.format(Locale.ROOT, "%.1f", it) } ?: "null", speedMs)

    /** [polyline6]: the route's line, encoded with six decimals; null without a route. [traffic]: as [traffic] says it. */
    fun route(polyline6: String?, traffic: String = ""): String =
        if (polyline6 == null) "dashwheel.route(null)" else "dashwheel.route(\"${polyline6.replace("\\", "\\\\").replace("\"", "\\\"")}\",\"$traffic\")"

    /** How the traffic flows on each stretch of [route]'s line, a letter each (l, m, h, s; u not known); empty without word of it. */
    fun traffic(route: DirectionsRoute): String = route.legs.flatMap { it.annotation?.congestion.orEmpty() }.joinToString("") {
        when (it) { "low" -> "l"; "moderate" -> "m"; "heavy" -> "h"; "severe" -> "s"; else -> "u" }
    }

    /** The flat map, or the drive in 3D. */
    fun mode(map: Boolean): String = "dashwheel.mode('${if (map) "map" else "drive"}')"

    const val WALLS = "dashwheel.walls()"
    const val LOOKS = "dashwheel.looks()"
    const val PROPS = "dashwheel.props()"

    /** What the driver chose in the tile's options. */
    fun options(o: World3DOptions): String = "dashwheel.options({q:${o.quality},walls:${o.walls},sharp:${o.sharp},shadows:${o.shadows},car:${o.car},style:${o.style},ground:${o.ground}})"

    /** The driver's own car changed, came or went: the page asks for car.glb again. */
    const val CAR = "dashwheel.car()"

    fun look(light: Boolean): String = "dashwheel.look('${if (light) "Day" else "Night"}')"

    fun view(index: Int): String = "dashwheel.view('${VIEWS[index.mod(VIEWS.size)]}')"

    /** A finger moved over the world, in parts of the tile's width: it turns round the car, and comes back by itself. */
    fun swipe(dx: Float, dy: Float): String = String.format(Locale.US, "dashwheel.swipe(%.4f,%.4f)", dx, dy)

    const val STATE = "window.dashwheel?dashwheel.state():''"

    /** [answer] is evaluateJavascript's: the word in quotes, or "null". Null while the page has not come up. */
    fun state(answer: String?): World3DState? = when (answer?.trim('"')) {
        "ready" -> World3DState.READY
        "loading" -> World3DState.LOADING
        "offline" -> World3DState.OFFLINE
        "nogl" -> World3DState.CANNOT
        else -> null
    }
}

@Composable
internal fun World3DTile(modifier: Modifier = Modifier) {
    val perm = rememberPermission(Manifest.permission.ACCESS_FINE_LOCATION)
    Card(modifier = modifier) {
        if (!perm.granted) {
            Note(stringResource(R.string.widgets_world3d_gps), stringResource(if (perm.blocked) R.string.dash_open_settings else R.string.fuel_allow_location), perm.request)
            return@Card
        }
        UseLocationFeed()
        var restarts by remember { mutableIntStateOf(0) }
        if (!gpuOk || restarts > MAX_RESTARTS) {
            Note(stringResource(R.string.widgets_world3d_cannot))
            return@Card
        }
        // A new page, with a process of its own, after the last one's died.
        key(restarts) { World3DPage(onGone = { restarts++ }) }
    }
}

@Composable
private fun World3DPage(onGone: () -> Unit) {
    var web by remember { mutableStateOf<WebView?>(null) }
    var state by remember { mutableStateOf(World3DState.LOADING) }
    var up by remember { mutableStateOf(false) }
    var view by rememberSaveable { mutableIntStateOf(0) }
    val active = LocalPageActive.current
    val light = DashColors.Light
    val hasFix by LocationFeed.hasFix.collectAsState()
    val guidance by InAppNav.guidance.collectAsState()
    val shadow by ShadowRoute.drawn.collectAsState()
    // The in-app guidance's route, else the one worked out for Maps or Waze: asked for while this tile is up, as the map does.
    val guided = guidance?.route ?: shadow
    val nav by NavDirections.state.collectAsState()
    val walls by WorldWalls.version.collectAsState()
    val looks by WorldLooks.list.version.collectAsState()
    val props by WorldProps.list.version.collectAsState()
    val carModel = MyCarLook.shown.collectAsState().value?.model
    var flat by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    var options by remember { mutableStateOf(World3DOptions.load(context)) }
    var choosing by remember { mutableStateOf(false) }
    DisposableEffect(Unit) {
        ShadowRoute.mapsShown.update { it + 1 }
        onDispose { ShadowRoute.mapsShown.update { it - 1 } }
    }

    // The page stands still while nobody sees it.
    val lifecycleOwner = LocalLifecycleOwner.current
    var resumed by remember { mutableStateOf(true) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) resumed = true
            if (event == Lifecycle.Event.ON_PAUSE) resumed = false
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val running = active && resumed
    LaunchedEffect(web, running) { web?.let { if (running) it.onResume() else it.onPause() } }

    LaunchedEffect(web, running) {
        val page = web ?: return@LaunchedEffect
        val since = SystemClock.elapsedRealtime()
        while (running) {
            page.evaluateJavascript(World3DScript.STATE) { answer ->
                val said = World3DScript.state(answer)
                if (said != null) {
                    up = true
                    state = said
                } else if (!up && SystemClock.elapsedRealtime() - since > ANSWER_MS) {
                    state = World3DState.CANNOT
                }
            }
            delay(1_000)
        }
    }
    LaunchedEffect(web, up, running) {
        val page = web ?: return@LaunchedEffect
        if (!up || !running) return@LaunchedEffect
        LocationFeed.location.collect { fix -> if (fix != null) page.run(script(fix)) }
    }
    LaunchedEffect(web, up, guided) { if (up) web?.run(World3DScript.route(guided?.geometry, guided?.let(World3DScript::traffic).orEmpty())) }
    LaunchedEffect(web, up, walls) { if (up) web?.run(World3DScript.WALLS) }
    LaunchedEffect(web, up, looks) { if (up) web?.run(World3DScript.LOOKS) }
    LaunchedEffect(web, up, props) {
        val page = web ?: return@LaunchedEffect
        if (up) LocationFeed.location.map { fix -> fix?.let { WorldProps.cell(it.latitude, it.longitude) } }.distinctUntilChanged().collect { page.run(World3DScript.PROPS) }
    }
    LaunchedEffect(web, up, options) { if (up) web?.run(World3DScript.options(options)) }
    LaunchedEffect(web, up, carModel) { if (up) web?.run(World3DScript.CAR) }
    // The world is there before its flat map can be: the map centres on the car.
    LaunchedEffect(web, state, flat) { if (state == World3DState.READY) web?.run(World3DScript.mode(flat)) }
    LaunchedEffect(web, up, light) { if (up) web?.run(World3DScript.look(light)) }
    LaunchedEffect(web, up, view) { if (up) web?.run(World3DScript.view(view)) }

    Box(Modifier.fillMaxSize().clipToBounds()) {
        if (state != World3DState.CANNOT) {
            AndroidView(
                factory = { context -> worldView(context, onGone)?.also { web = it } ?: View(context).also { state = World3DState.CANNOT } },
                modifier = Modifier.fillMaxSize(),
                onRelease = { released ->
                    web = null
                    (released as? WebView)?.destroy()
                }
            )
            // Over the page, not in it: a tap changes the view, a swipe turns the world. The dashboard's pages turn from their edges (PageEdgeSwipes).
            Box(Modifier.fillMaxSize().then(if (flat) Modifier else Modifier.pointerInput(web) {
                detectDragGestures { change, drag -> change.consume(); web?.run(World3DScript.swipe(drag.x / size.width, drag.y / size.width)) }
            }).clickable(enabled = !flat, onClickLabel = stringResource(R.string.widgets_world3d_view)) { view = (view + 1) % World3DScript.VIEWS.size })
            if (state == World3DState.READY) {
                if (nav.active && nav.instruction.isNotBlank()) Turn(nav, Modifier.align(Alignment.TopCenter).padding(horizontal = DashSize.TouchPrimary))
                // Above the flat map's credits, which stand in that corner.
                Switch(flat, Modifier.align(Alignment.BottomStart).padding(bottom = 28.dp)) { flat = it }
                if (guided != null || nav.active) Box(
                    Modifier.align(Alignment.TopEnd).padding(8.dp).size(DashSize.TouchPrimary).clip(DashShape.Medium).background(PANEL)
                        .clickable { InAppNav.askToStopAny() },
                    contentAlignment = Alignment.Center
                ) { Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.wheel_action_stop_guidance), tint = SIGN_TEXT) }
                if (!flat) Box(
                    Modifier.align(Alignment.BottomEnd).padding(start = 8.dp, top = 8.dp, end = 8.dp, bottom = 36.dp).size(DashSize.TouchPrimary).clip(DashShape.Medium).background(PANEL)
                        .clickable(onClickLabel = stringResource(R.string.widgets_world3d_options)) { choosing = !choosing },
                    contentAlignment = Alignment.Center
                ) { Icon(Icons.Filled.Tune, contentDescription = stringResource(R.string.widgets_world3d_options), tint = SIGN_TEXT) }
                if (choosing && !flat) Options(options, Modifier.align(Alignment.Center), onClose = { choosing = false }) {
                    options = it
                    World3DOptions.save(context, it)
                }
            }
        }
        when {
            state == World3DState.CANNOT -> Note(stringResource(R.string.widgets_world3d_cannot))
            !hasFix -> Note(stringResource(R.string.widgets_world3d_gps))
            state == World3DState.OFFLINE -> Note(stringResource(R.string.widgets_world3d_offline))
            state == World3DState.LOADING -> Note(stringResource(R.string.widgets_world3d_loading))
        }
    }
}

private fun WebView.run(script: String) = evaluateJavascript("window.dashwheel&&$script", null)

private fun script(fix: Location): String {
    val fresh = SystemClock.elapsedRealtimeNanos() - fix.elapsedRealtimeNanos < SPEED_FRESH_NS
    return World3DScript.fix(fix.latitude, fix.longitude, LocationFeed.headingDeg.value ?: fix.bearing.takeIf { fix.hasBearing() }, if (fresh && fix.hasSpeed()) fix.speed else 0f)
}

/** The page's view; null on a unit without a WebView. */
@SuppressLint("SetJavaScriptEnabled")
private fun worldView(context: Context, onGone: () -> Unit): WebView? = runCatching {
    WebView(context).apply {
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        setBackgroundColor(Color.TRANSPARENT)
        settings.javaScriptEnabled = true
        // The page keeps the quality that suited the unit.
        settings.domStorageEnabled = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                if (request.url.host != HOST) return null
                if (request.url.path == "/world3d/props.json") runCatching { WorldProps.open(context, LocationFeed.location.value?.let { it.latitude to it.longitude }) }.getOrNull()?.let { return WebResourceResponse("application/json", "utf-8", it) }
                if (request.url.path == "/world3d/looks.json") runCatching { WorldLooks.open(context) }.getOrNull()?.let { return WebResourceResponse("application/json", "utf-8", it) }
                request.url.path?.removePrefix("/world3d/walls/")?.takeIf { it != request.url.path }?.let { name ->
                    runCatching { WorldWalls.open(context, name) }.getOrNull()?.let { (type, data) -> return WebResourceResponse(type, "utf-8", data) }
                }
                // The driver's own car in 3D, when a car pack brought one.
                if (request.url.path == "/world3d/car.glb") MyCarLook.shown.value?.model?.let { file ->
                    runCatching { file.inputStream() }.getOrNull()?.let { return WebResourceResponse("model/gltf-binary", null, it) }
                }
                // Landmarks with a model of their own (tools/world3d/make_models.mjs).
                request.url.path?.let { LANDMARK.matchEntire(it) }?.let { m ->
                    runCatching { context.assets.open("world3d/models/${m.groupValues[1]}.glb") }.getOrNull()?.let { return WebResourceResponse("model/gltf-binary", null, it) }
                }
                val page = if (request.url.path == "/world3d/index.html") runCatching { context.assets.open("world3d/index.html") }.getOrNull() else null
                return if (page != null) WebResourceResponse("text/html", "utf-8", page) else WebResourceResponse("text/plain", "utf-8", 404, "Not Found", emptyMap(), null)
            }

            // The page never leaves itself.
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = true

            // Its process ran out of memory or crashed: without this the whole launcher would go with it.
            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                Log.w(TAG, "the page's process is gone, crashed: ${detail.didCrash()}")
                onGone()
                return true
            }
        }
        loadUrl(PAGE)
    }
}.onFailure { Log.w(TAG, "no WebView: ${it.message}") }.getOrNull()

/** The next turn over the world, as on a road sign. */
@Composable
private fun Turn(nav: NavState, modifier: Modifier) {
    Row(
        modifier.padding(8.dp).clip(DashShape.Medium).background(SIGN).padding(horizontal = 14.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically
    ) {
        if (nav.distance.isNotBlank()) Text(nav.distance, color = SIGN_TEXT, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleLarge, maxLines = 1)
        Text(nav.instruction, color = SIGN_TEXT, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** Map or drive, side by side, the one shown filled in. */
@Composable
private fun Switch(flat: Boolean, modifier: Modifier, onPick: (Boolean) -> Unit) {
    Row(modifier.padding(8.dp).clip(DashShape.Medium).background(PANEL)) {
        for ((map, label) in listOf(true to R.string.widgets_world3d_map, false to R.string.widgets_world3d_drive)) {
            Box(
                Modifier.heightIn(min = DashSize.TouchPrimary).clip(DashShape.Medium).background(if (map == flat) SIGN else androidx.compose.ui.graphics.Color.Transparent)
                    .clickable { onPick(map) }.padding(horizontal = 18.dp),
                contentAlignment = Alignment.Center
            ) { Text(stringResource(label), color = SIGN_TEXT, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleSmall) }
        }
    }
}

/** What the driver chose for this tile: the quality ([AUTO] for the page to choose, else 0 the best to 2) and the heavy parts left on. */
internal data class World3DOptions(val quality: Int = AUTO, val walls: Boolean = true, val sharp: Boolean = true, val shadows: Boolean = true, val car: Boolean = true, val style: Int = REAL, val ground: Int = REDRAWN) {
    companion object {
        const val AUTO = -1
        /** How the world is drawn: as it looks, or as a cartoon (flat colours, light in steps). */
        const val REAL = 0
        const val CARTOON = 1
        const val MINIATURE = 2
        /** What the ground is made of: clean materials laid where the aerial photo shows them, or that photo itself. */
        const val REDRAWN = 0
        const val PHOTO = 1
        private val FILE = PrefFile("world3d")
        private val QUALITY = FILE.int("quality", AUTO)
        private val WALLS = FILE.bool("walls", true)
        private val SHARP = FILE.bool("sharp", true)
        private val SHADOWS = FILE.bool("shadows", true)
        private val CAR = FILE.bool("car", true)
        private val STYLE = FILE.int("style", REAL)
        private val GROUND = FILE.int("ground", REDRAWN)

        fun load(context: Context) = FILE.open(context).let { World3DOptions(it[QUALITY], it[WALLS], it[SHARP], it[SHADOWS], it[CAR], it[STYLE], it[GROUND]) }

        fun save(context: Context, o: World3DOptions) = FILE.edit(context) {
            put(QUALITY, o.quality); put(WALLS, o.walls); put(SHARP, o.sharp); put(SHADOWS, o.shadows); put(CAR, o.car); put(STYLE, o.style); put(GROUND, o.ground)
        }
    }
}

/** The tile's options over the world: the quality, then each heavy part, a tap switching it. */
@Composable
private fun Options(o: World3DOptions, modifier: Modifier, onClose: () -> Unit, onChange: (World3DOptions) -> Unit) {
    Column(modifier.padding(8.dp).widthIn(max = 420.dp).clip(DashShape.Medium).background(PANEL).padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.widgets_world3d_quality), color = SIGN_TEXT, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(horizontal = 8.dp))
        Row {
            for ((q, label) in listOf(
                World3DOptions.AUTO to R.string.settings_screen_auto, 0 to R.string.second_screen_mapview_tilt_high,
                1 to R.string.second_screen_mapview_tilt_medium, 2 to R.string.second_screen_mapview_tilt_low
            )) Box(
                Modifier.weight(1f).heightIn(min = DashSize.TouchPrimary).clip(DashShape.Medium)
                    .background(if (q == o.quality) SIGN else androidx.compose.ui.graphics.Color.Transparent).clickable { onChange(o.copy(quality = q)) },
                contentAlignment = Alignment.Center
            ) { Text(stringResource(label), color = SIGN_TEXT, style = MaterialTheme.typography.titleSmall, maxLines = 1) }
        }
        Text(stringResource(R.string.widgets_world3d_style), color = SIGN_TEXT, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(horizontal = 8.dp))
        Row {
            for ((st, label) in listOf(World3DOptions.REAL to R.string.widgets_world3d_style_real, World3DOptions.CARTOON to R.string.widgets_world3d_style_cartoon, World3DOptions.MINIATURE to R.string.widgets_world3d_style_miniature)) Box(
                Modifier.weight(1f).heightIn(min = DashSize.TouchPrimary).clip(DashShape.Medium)
                    .background(if (st == o.style) SIGN else androidx.compose.ui.graphics.Color.Transparent).clickable { onChange(o.copy(style = st)) },
                contentAlignment = Alignment.Center
            ) { Text(stringResource(label), color = SIGN_TEXT, style = MaterialTheme.typography.titleSmall, maxLines = 1) }
        }
        Text(stringResource(R.string.widgets_world3d_ground), color = SIGN_TEXT, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(horizontal = 8.dp))
        Row {
            for ((g, label) in listOf(World3DOptions.REDRAWN to R.string.widgets_world3d_ground_redrawn, World3DOptions.PHOTO to R.string.widgets_world3d_ground_photo)) Box(
                Modifier.weight(1f).heightIn(min = DashSize.TouchPrimary).clip(DashShape.Medium)
                    .background(if (g == o.ground) SIGN else androidx.compose.ui.graphics.Color.Transparent).clickable { onChange(o.copy(ground = g)) },
                contentAlignment = Alignment.Center
            ) { Text(stringResource(label), color = SIGN_TEXT, style = MaterialTheme.typography.titleSmall, maxLines = 1) }
        }
        for ((label, on, flip) in listOf(
            Triple(R.string.widgets_world3d_opt_walls, o.walls) { o.copy(walls = !o.walls) },
            Triple(R.string.widgets_world3d_opt_sharp, o.sharp) { o.copy(sharp = !o.sharp) },
            Triple(R.string.widgets_world3d_opt_shadows, o.shadows) { o.copy(shadows = !o.shadows) },
            Triple(R.string.widgets_world3d_opt_car, o.car) { o.copy(car = !o.car) }
        )) Row(
            Modifier.fillMaxWidth().heightIn(min = DashSize.TouchPrimary).clip(DashShape.Medium).toggleable(on, role = Role.Switch) { onChange(flip()) }.padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(stringResource(label), color = SIGN_TEXT, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            androidx.compose.material3.Switch(checked = on, onCheckedChange = null)
        }
        TextButton(onClick = onClose, modifier = Modifier.align(Alignment.End)) { Text(stringResource(R.string.dash_done), color = SIGN_TEXT) }
    }
}

/** A direction sign's blue: over the landscape, whatever the theme. */
private val SIGN = androidx.compose.ui.graphics.Color(0xFF0B4EA2)
private val SIGN_TEXT = androidx.compose.ui.graphics.Color.White
private val PANEL = androidx.compose.ui.graphics.Color(0xC80E141C)

/** One line in the middle of the tile, with what to do about it. */
@Composable
private fun Note(text: String, action: String? = null, onAction: () -> Unit = {}) {
    Column(
        Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(Icons.Filled.Terrain, contentDescription = null, tint = DashColors.Muted, modifier = Modifier.size(32.dp))
        Text(text, color = DashColors.TextSecondary, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
        if (action != null) TextButton(onClick = onAction) { Text(action, color = DashColors.Accent) }
    }
}
