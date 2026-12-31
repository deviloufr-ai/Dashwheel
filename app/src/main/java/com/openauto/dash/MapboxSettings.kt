package com.openauto.dash

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Slider
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.AltRoute
import androidx.compose.material.icons.filled.Apartment
import androidx.compose.material.icons.filled.BorderColor
import androidx.compose.material.icons.filled.Directions
import androidx.compose.material.icons.filled.DirectionsBus
import androidx.compose.material.icons.filled.DirectionsWalk
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Landscape
import androidx.compose.material.icons.filled.Terrain
import androidx.compose.material.icons.filled.LocationCity
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.MeetingRoom
import androidx.compose.material.icons.filled.Park
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Satellite
import androidx.compose.material.icons.filled.Storefront
import androidx.compose.material.icons.filled.Straighten
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.Traffic
import androidx.compose.material.icons.filled.Window
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * How the map of a driver with a Mapbox token looks (Settings, Driving, Mapbox map): which engine draws
 * it, its view, its light, its weather and what it shows. The map follows each change at once.
 *
 * shortcut: Mapbox Standard's density of places by kind (food, medical, sport…) is not here. To add when asked for.
 */
object MapboxLook {
    /**
     * One thing on or off. With a [config], it is that setting of Mapbox Standard's; the others are the
     * map's own ([MapboxMap]). [byDefault] is Standard's own default where it has one.
     */
    enum class Flag(@StringRes val label: Int, val icon: ImageVector, val byDefault: Boolean, val config: String? = null, @StringRes val detail: Int? = null) {
        /** Mapbox's own Maps SDK draws the map; off, MapLibre does, with Mapbox's streets. */
        ENGINE(R.string.mapbox_engine, Icons.Filled.Map, true, detail = R.string.mapbox_engine_detail),
        TRAFFIC(R.string.mapbox_traffic, Icons.Filled.Traffic, true, detail = R.string.mapbox_traffic_detail),
        /** Routes from Mapbox, worked out with the traffic ([drivingRoute]). */
        ROUTES(R.string.mapbox_routes, Icons.Filled.Directions, true, detail = R.string.mapbox_routes_detail),
        TILTED(R.string.mapbox_tilted, Icons.Filled.Landscape, true, detail = R.string.mapbox_tilted_detail),
        /** The ground's own hills and valleys (Mapbox's terrain): off unless asked for, a weak GPU pays for it. */
        RELIEF(R.string.mapbox_relief, Icons.Filled.Terrain, false, detail = R.string.mapbox_relief_detail),
        GLOBE(R.string.mapbox_globe, Icons.Filled.Public, false),
        COMPASS(R.string.mapbox_compass, Icons.Filled.Explore, false),
        SCALE(R.string.mapbox_scale, Icons.Filled.Straighten, false),
        BUILDINGS(R.string.mapbox_buildings, Icons.Filled.Apartment, true, "show3dObjects"),
        LANDMARKS(R.string.mapbox_landmarks, Icons.Filled.AccountBalance, true, "show3dLandmarks"),
        TREES(R.string.mapbox_trees, Icons.Filled.Park, true, "show3dTrees"),
        FACADES(R.string.mapbox_facades, Icons.Filled.Window, false, "show3dFacades"),
        LANDMARK_ICONS(R.string.mapbox_landmark_icons, Icons.Filled.Place, false, "showLandmarkIcons"),
        INDOOR(R.string.mapbox_indoor, Icons.Filled.MeetingRoom, false, "showIndoor"),
        HD_ROADS(R.string.mapbox_hd_roads, Icons.Filled.AltRoute, false, "showHdRoads"),
        PEDESTRIAN(R.string.mapbox_pedestrian, Icons.Filled.DirectionsWalk, true, "showPedestrianRoads"),
        /** Standard Satellite's alone: the roads drawn over the pictures. */
        SATELLITE_ROADS(R.string.mapbox_satellite_roads, Icons.Filled.Satellite, true, "showRoadsAndTransit"),
        ROAD_LABELS(R.string.mapbox_road_labels, Icons.Filled.TextFields, true, "showRoadLabels"),
        PLACE_LABELS(R.string.mapbox_place_labels, Icons.Filled.LocationCity, true, "showPlaceLabels"),
        PLACES(R.string.mapbox_places, Icons.Filled.Storefront, true, "showPointOfInterestLabels"),
        TRANSIT(R.string.mapbox_transit, Icons.Filled.DirectionsBus, true, "showTransitLabels"),
        BOUNDARIES(R.string.mapbox_boundaries, Icons.Filled.Flag, true, "showAdminBoundaries")
    }

    /** Mapbox Standard's light presets; [AUTO] is day or night as the dashboard is light or dark. */
    enum class Light(@StringRes val label: Int, val preset: String?) {
        AUTO(R.string.mapbox_light_auto, null),
        DAWN(R.string.mapbox_light_dawn, "dawn"),
        DAY(R.string.mapbox_light_day, "day"),
        DUSK(R.string.map_colours_dusk, "dusk"),
        NIGHT(R.string.mapbox_light_night, "night")
    }

    /** Mapbox Standard's colour themes. */
    enum class Theme(@StringRes val label: Int, val id: String) {
        ORIGINAL(R.string.map_colours_original, "default"),
        FADED(R.string.mapbox_theme_faded, "faded"),
        MONOCHROME(R.string.mapbox_theme_monochrome, "monochrome")
    }

    /** One part of Mapbox Standard the driver can give a colour of their own ([Look.colours]). */
    enum class Tint(@StringRes val label: Int, val config: String) {
        LAND(R.string.mapbox_colour_land, "colorLand"),
        WATER(R.string.mapbox_colour_water, "colorWater"),
        GREEN(R.string.mapbox_colour_green, "colorGreenspace"),
        MOTORWAYS(R.string.mapbox_colour_motorways, "colorMotorways"),
        TRUNKS(R.string.mapbox_colour_trunks, "colorTrunks"),
        ROADS(R.string.mapbox_colour_roads, "colorRoads"),
        BUILDINGS(R.string.mapbox_colour_buildings, "colorBuildings"),
        COMMERCIAL(R.string.mapbox_colour_commercial, "colorCommercial"),
        EDUCATION(R.string.mapbox_colour_education, "colorEducation"),
        MEDICAL(R.string.mapbox_colour_medical, "colorMedical"),
        INDUSTRIAL(R.string.mapbox_colour_industrial, "colorIndustrial"),
        ROAD_LABELS(R.string.mapbox_road_labels, "colorRoadLabels"),
        PLACE_LABELS(R.string.mapbox_place_labels, "colorPlaceLabels"),
        BOUNDARIES(R.string.mapbox_boundaries, "colorAdminBoundaries")
    }

    /**
     * How the map's camera stands behind the car: how far, in metres, and its tilt, for each band of speed ([speedBand]).
     * Near is as low and close as Road watch's 3D road up to town speeds; each rises and backs off as the car goes faster.
     */
    enum class Camera(@StringRes val label: Int, val views: List<Pair<Double, Double>>) {
        NEAR(R.string.mapbox_camera_near, listOf(20.0 to 75.0, 150.0 to 64.0, 350.0 to 52.0)),
        MIDDLE(R.string.mapbox_camera_middle, listOf(70.0 to 64.0, 220.0 to 57.0, 450.0 to 48.0)),
        FAR(R.string.mapbox_camera_far, listOf(180.0 to 52.0, 400.0 to 46.0, 700.0 to 40.0))
    }

    /** How wide the route's line is, against its usual width. */
    enum class RouteWidth(@StringRes val label: Int, val scale: Double) {
        THIN(R.string.mapbox_route_thin, 0.6), NORMAL(R.string.mapbox_route_normal, 1.0), WIDE(R.string.mapbox_route_wide, 1.6)
    }

    /** The route's line where the driver gave it no colour of their own. */
    const val ROUTE_COLOUR = 0xFF8AB4F8.toInt()

    /** What falls over the map. */
    enum class Weather(@StringRes val label: Int) {
        NONE(R.string.mapbox_weather_none), RAIN(R.string.mapbox_weather_rain), SNOW(R.string.mapbox_weather_snow)
    }

    /** Fonts Mapbox recommends for Standard, its own first. */
    val FONTS = listOf("DIN Pro", "Inter", "Roboto", "Montserrat", "Poppins", "Raleway", "Rubik", "Ubuntu", "Lato", "Open Sans")

    data class Look(
        val flags: Set<Flag> = Flag.entries.filterTo(HashSet()) { it.byDefault },
        val satellite: Boolean = false,
        val light: Light = Light.AUTO,
        val theme: Theme = Theme.ORIGINAL,
        val weather: Weather = Weather.NONE,
        val camera: Camera = Camera.NEAR,
        val font: String = FONTS.first(),
        /** How many shops and places are named, 1 (few) to 5; Standard's own is 3. */
        val density: Int = 3,
        /** The parts given a colour of the driver's own (ARGB); the others keep Mapbox's. */
        val colours: Map<Tint, Int> = emptyMap(),
        /** The route's line: a colour of the driver's own (ARGB) or null for [ROUTE_COLOUR], its width, an outline around it. */
        val routeColour: Int? = null,
        val routeWidth: RouteWidth = RouteWidth.NORMAL,
        val routeOutline: Boolean = false
    ) {
        operator fun contains(flag: Flag) = flag in flags
        fun with(flag: Flag, on: Boolean) = copy(flags = if (on) flags + flag else flags - flag)
    }

    private const val PREFS = "mapbox_look"
    private val _current = MutableStateFlow(Look())
    val current: StateFlow<Look> = _current
    private var loaded = false

    @Synchronized
    fun load(context: Context) {
        if (loaded) return
        loaded = true
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val d = Look()
        _current.value = Look(
            flags = Flag.entries.filterTo(HashSet()) { p.getBoolean(it.name, it.byDefault) },
            satellite = p.getBoolean("satellite", d.satellite),
            light = Light.entries.firstOrNull { it.name == p.getString("light", null) } ?: d.light,
            theme = Theme.entries.firstOrNull { it.name == p.getString("theme", null) } ?: d.theme,
            weather = Weather.entries.firstOrNull { it.name == p.getString("weather", null) } ?: d.weather,
            camera = Camera.entries.firstOrNull { it.name == p.getString("camera", null) } ?: d.camera,
            font = p.getString("font", null)?.takeIf { it in FONTS } ?: d.font,
            density = p.getInt("density", d.density).coerceIn(1, 5),
            colours = Tint.entries.filter { p.contains("colour_" + it.name) }.associateWith { p.getInt("colour_" + it.name, 0) },
            routeColour = if (p.contains("route_colour")) p.getInt("route_colour", ROUTE_COLOUR) else null,
            routeWidth = RouteWidth.entries.firstOrNull { it.name == p.getString("route_width", null) } ?: d.routeWidth,
            routeOutline = p.getBoolean("route_outline", d.routeOutline)
        )
    }

    fun save(context: Context, look: Look) {
        _current.value = look
        val e = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
        Flag.entries.forEach { e.putBoolean(it.name, it in look) }
        Tint.entries.forEach { t -> look.colours[t]?.let { e.putInt("colour_" + t.name, it) } ?: e.remove("colour_" + t.name) }
        look.routeColour?.let { e.putInt("route_colour", it) } ?: e.remove("route_colour")
        e.putString("route_width", look.routeWidth.name).putBoolean("route_outline", look.routeOutline)
        e.putBoolean("satellite", look.satellite)
            .putString("light", look.light.name).putString("theme", look.theme.name).putString("weather", look.weather.name).putString("camera", look.camera.name)
            .putString("font", look.font).putInt("density", look.density)
            .apply()
    }
}

/** Settings → Driving → Mapbox map. */
@Composable
internal fun MapboxSheet(onDismiss: () -> Unit) {
    val context = LocalContext.current
    MapboxLook.load(context)
    val look by MapboxLook.current.collectAsState()
    fun set(l: MapboxLook.Look) = MapboxLook.save(context, l)
    @Composable
    fun Toggle(flag: MapboxLook.Flag) =
        SettingsToggle(flag.icon, stringResource(flag.label), flag.detail?.let { stringResource(it) }.orEmpty(), flag in look) { set(look.with(flag, it)) }
    SettingsSheet(
        title = stringResource(R.string.mapbox_title),
        onDismiss = onDismiss,
        actions = { SheetButton(stringResource(R.string.ai_done), onClick = onDismiss) }
    ) {
        Toggle(MapboxLook.Flag.ENGINE)
        Toggle(MapboxLook.Flag.TRAFFIC)
        Toggle(MapboxLook.Flag.ROUTES)
        // The rest is Mapbox's own map's: MapLibre's keeps its style and the map colours of Settings, Driving.
        if (MapboxLook.Flag.ENGINE !in look) return@SettingsSheet
        Chips(
            stringResource(R.string.mapbox_view),
            listOf(false to stringResource(R.string.mapbox_view_standard), true to stringResource(R.string.mapbox_view_satellite)),
            look.satellite
        ) { set(look.copy(satellite = it)) }
        Chips(stringResource(R.string.mapbox_camera), MapboxLook.Camera.entries.map { it to stringResource(it.label) }, look.camera) { set(look.copy(camera = it)) }
        var routeOpen by remember { mutableStateOf(false) }
        val routeDefault = stringResource(R.string.mapbox_route_default)
        TintRow(
            stringResource(R.string.mapbox_route_colour), look.routeColour, MapboxLook.ROUTE_COLOUR, routeDefault, routeDefault, routeOpen,
            onOpen = { routeOpen = !routeOpen },
            onPick = { set(look.copy(routeColour = it)) }
        )
        Chips(stringResource(R.string.mapbox_route_width), MapboxLook.RouteWidth.entries.map { it to stringResource(it.label) }, look.routeWidth) { set(look.copy(routeWidth = it)) }
        SettingsToggle(Icons.Filled.BorderColor, stringResource(R.string.mapbox_route_outline), "", look.routeOutline) { set(look.copy(routeOutline = it)) }
        Chips(stringResource(R.string.mapbox_light), MapboxLook.Light.entries.map { it to stringResource(it.label) }, look.light) { set(look.copy(light = it)) }
        if (!look.satellite) {
            Chips(stringResource(R.string.mapbox_theme), MapboxLook.Theme.entries.map { it to stringResource(it.label) }, look.theme) { set(look.copy(theme = it)) }
        }
        Chips(stringResource(R.string.mapbox_weather), MapboxLook.Weather.entries.map { it to stringResource(it.label) }, look.weather) { set(look.copy(weather = it)) }
        Chips(stringResource(R.string.mapbox_font), MapboxLook.FONTS.map { it to it }, look.font) { set(look.copy(font = it)) }
        Chips(stringResource(R.string.mapbox_density), (1..5).map { it to it.toString() }, look.density) { set(look.copy(density = it)) }
        MapboxLook.Flag.entries.drop(3).forEach { flag ->
            // Each view has its own: the 3D and the indoor plans are Standard's, the drawn roads Satellite's.
            val satelliteOnly = flag == MapboxLook.Flag.SATELLITE_ROADS
            val standardOnly = flag.config != null && (flag.config.startsWith("show3d") || flag in setOf(MapboxLook.Flag.LANDMARK_ICONS, MapboxLook.Flag.INDOOR, MapboxLook.Flag.HD_ROADS))
            if (if (look.satellite) !standardOnly else !satelliteOnly) Toggle(flag)
        }
        if (!look.satellite) {
            Text(
                stringResource(R.string.mapbox_colours_own), color = DashColors.TextPrimary, style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.padding(start = 12.dp, top = 12.dp)
            )
            var open by remember { mutableStateOf<MapboxLook.Tint?>(null) }
            MapboxLook.Tint.entries.forEach { tint ->
                TintRow(
                    stringResource(tint.label), look.colours[tint], 0xFF4A7FB5.toInt(),
                    stringResource(R.string.mapbox_colour_own), stringResource(R.string.mapbox_colour_reset), open == tint,
                    onOpen = { open = if (open == tint) null else tint },
                    onPick = { c -> set(look.copy(colours = if (c == null) look.colours - tint else look.colours + (tint to c))) }
                )
            }
        }
    }
}

/**
 * One part of the map ([name]) and its [colour]: a swatch (empty with none of the driver's own, said by [unset]),
 * and when [open] the selector under it, a slider each for the hue, how strong and how bright, set off from
 * [start], and the button [reset] to have the map's own colour back.
 */
@Composable
private fun TintRow(name: String, colour: Int?, start: Int, unset: String, reset: String, open: Boolean, onOpen: () -> Unit, onPick: (Int?) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = DashSize.Touch).clip(DashShape.Medium).clickable(onClickLabel = name, onClick = onOpen).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier.size(28.dp).clip(CircleShape).border(1.dp, DashColors.Line, CircleShape)
                    .background(colour?.let { Color(it) } ?: Color.Transparent)
            )
            Spacer(Modifier.width(14.dp))
            Text(name, color = DashColors.TextPrimary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            if (colour == null) Text(unset, color = DashColors.TextSecondary, style = MaterialTheme.typography.bodySmall)
        }
        if (!open) return@Column
        // Hue 0 to 360, the two others 0 to 1.
        val hsv = remember(name) { FloatArray(3).also { android.graphics.Color.colorToHSV(colour ?: start, it) } }
        listOf(R.string.mapbox_colour_hue to 360f, R.string.mapbox_colour_strength to 1f, R.string.mapbox_colour_brightness to 1f).forEachIndexed { i, (label, max) ->
            val what = stringResource(label)
            var value by remember(name) { mutableFloatStateOf(hsv[i]) }
            Row(Modifier.padding(start = 54.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(what, color = DashColors.TextSecondary, style = MaterialTheme.typography.bodySmall, modifier = Modifier.width(96.dp))
                Slider(
                    value = value,
                    onValueChange = { value = it; hsv[i] = it; onPick(android.graphics.Color.HSVToColor(hsv)) },
                    valueRange = 0f..max,
                    modifier = Modifier.weight(1f).semantics { contentDescription = what }
                )
            }
        }
        if (colour != null) Row(Modifier.fillMaxWidth().padding(end = 12.dp), horizontalArrangement = Arrangement.End) {
            SheetButton(reset, primary = false) { onPick(null) }
        }
    }
}

/** One choice among a few, a chip each, under its [title]. */
@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun <T> Chips(title: String, options: List<Pair<T, String>>, chosen: T, onPick: (T) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
        Text(title, color = DashColors.TextPrimary, style = MaterialTheme.typography.bodyLarge)
        FlowRow(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { (value, label) ->
                FilterChip(
                    selected = value == chosen,
                    onClick = { onPick(value) },
                    label = { Text(label) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = DashColors.Accent.copy(alpha = 0.3f),
                        labelColor = DashColors.TextSecondary,
                        selectedLabelColor = DashColors.TextPrimary
                    )
                )
            }
        }
    }
}
