package com.openauto.dash

import android.content.Context
import android.graphics.Bitmap
import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.BlurOn
import androidx.compose.material.icons.filled.Circle
import androidx.compose.material.icons.filled.CropSquare
import androidx.compose.material.icons.filled.Flip
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sqrt

/*
 * Settings, My car, 3D: how the 3D car is staged ([Car3D]). Its size in the
 * view, what it stands on and what is behind it, as in-car screens show the
 * car (a dark studio with a glossy floor, a gradient, a soft shadow alone).
 * The backdrop is drawn behind the 3D view (the view is see-through); the
 * floor is in the 3D scene, so it turns and tilts with the car.
 */

/** What the 3D car stands on. */
internal enum class Car3DFloor(@StringRes val titleRes: Int, @StringRes val hintRes: Int) {
    /** In the air, as before. */
    NONE(R.string.car3d_floor_none, R.string.car3d_floor_none_hint),
    /** A soft shadow under the car and nothing else. */
    SHADOW(R.string.car3d_floor_shadow, R.string.car3d_floor_shadow_hint),
    /** A floor in the backdrop's floor colour, fading out, with the shadow. */
    MATTE(R.string.car3d_floor_matte, R.string.car3d_floor_matte_hint),
    /** The matte floor made glossy: the car is mirrored in it. */
    MIRROR(R.string.car3d_floor_mirror, R.string.car3d_floor_mirror_hint);
}

/**
 * What is behind the 3D car: [top] to [bottom] down the view, a [glow] behind
 * the car, and the [floor] colour the floor fades into it with (sRGB).
 */
internal enum class Car3DBackdrop(
    @StringRes val titleRes: Int,
    val top: Long,
    val bottom: Long,
    val glow: Long,
    val floor: Long
) {
    /** The soft spot the car always had, in the theme's card colour. */
    CLASSIC(R.string.car3d_backdrop_classic, 0x00000000, 0x00000000, 0x00000000, 0xFF1A1C20),
    STUDIO(R.string.car3d_backdrop_studio, 0xFF15171B, 0xFF050506, 0xFF3A3F48, 0xFF0B0C0E),
    NIGHT(R.string.car3d_backdrop_night, 0xFF0B1A33, 0xFF03060C, 0xFF1E4D8C, 0xFF050A14),
    DUSK(R.string.car3d_backdrop_dusk, 0xFF3A1F3D, 0xFF0A0710, 0xFFB0603A, 0xFF0D0A10),
    HORIZON(R.string.car3d_backdrop_horizon, 0xFF0E2238, 0xFF0A0C10, 0xFF4E7A9E, 0xFF111418),
    LIGHT(R.string.car3d_backdrop_light, 0xFFE9ECF0, 0xFFC9CED6, 0xFFFFFFFF, 0xFFD4D8DE);
}

/** The 3D car's staging, kept per unit. */
internal object Car3DLook {
    private val FILE = PrefFile("car3d_look")
    private val SCALE = FILE.float("scale", 1f)
    private val TURN = FILE.float("turn", 0f)
    private val FLOOR = FILE.text("floor", Car3DFloor.NONE.name)
    private val BACKDROP = FILE.text("backdrop", Car3DBackdrop.CLASSIC.name)

    const val MIN_SCALE = 0.8f
    const val MAX_SCALE = 1.8f
    const val MAX_TURN = 4f

    private var loaded = false
    private val _scale = MutableStateFlow(1f)
    private val _turn = MutableStateFlow(0f)
    private val _floor = MutableStateFlow(Car3DFloor.NONE)
    private val _backdrop = MutableStateFlow(Car3DBackdrop.CLASSIC)

    /** How much bigger than fitted the whole car is drawn (1: its box just fits the view). */
    val scale: StateFlow<Float> = _scale.asStateFlow()
    /** How fast the car turns on itself when nothing is shown on it (#251): 0 not at all, 1 once round in 30 s. */
    val turn: StateFlow<Float> = _turn.asStateFlow()
    val floor: StateFlow<Car3DFloor> = _floor.asStateFlow()
    val backdrop: StateFlow<Car3DBackdrop> = _backdrop.asStateFlow()

    fun load(context: Context) {
        if (loaded) return
        loaded = true
        _scale.value = FILE[context, SCALE].coerceIn(MIN_SCALE, MAX_SCALE)
        _turn.value = FILE[context, TURN].coerceIn(0f, MAX_TURN)
        _floor.value = Car3DFloor.entries.firstOrNull { it.name == FILE[context, FLOOR] } ?: Car3DFloor.NONE
        _backdrop.value = Car3DBackdrop.entries.firstOrNull { it.name == FILE[context, BACKDROP] } ?: Car3DBackdrop.CLASSIC
    }

    fun setScale(context: Context, v: Float) {
        _scale.value = v.coerceIn(MIN_SCALE, MAX_SCALE)
        FILE[context, SCALE] = _scale.value
    }

    fun setTurn(context: Context, v: Float) {
        _turn.value = v.coerceIn(0f, MAX_TURN)
        FILE[context, TURN] = _turn.value
    }

    fun setFloor(context: Context, v: Car3DFloor) {
        _floor.value = v
        FILE[context, FLOOR] = v.name
    }

    fun setBackdrop(context: Context, v: Car3DBackdrop) {
        _backdrop.value = v
        FILE[context, BACKDROP] = v.name
    }
}

/** The backdrop behind the 3D view; [CLASSIC] is the soft spot in [classic], the card's colour. */
@Composable
internal fun Car3DBackdropLayer(backdrop: Car3DBackdrop, classic: Color, modifier: Modifier) {
    Canvas(modifier) {
        if (backdrop == Car3DBackdrop.CLASSIC) {
            drawRect(Brush.radialGradient(listOf(classic.copy(alpha = 0.9f), Color.Transparent), Offset(size.width / 2, size.height * 0.4f), size.maxDimension * 0.6f))
            return@Canvas
        }
        drawRect(Brush.verticalGradient(listOf(Color(backdrop.top), Color(backdrop.bottom))))
        if (backdrop == Car3DBackdrop.HORIZON) {
            // A pale band where the sky meets the ground, a little above the car's middle.
            val y = size.height * 0.52f
            drawRect(Brush.verticalGradient(
                0f to Color.Transparent, 0.5f to Color(backdrop.glow).copy(alpha = 0.55f), 1f to Color.Transparent,
                startY = y - size.height * 0.16f, endY = y + size.height * 0.16f
            ))
        }
        drawRect(Brush.radialGradient(
            listOf(Color(backdrop.glow).copy(alpha = 0.55f), Color.Transparent),
            Offset(size.width / 2, size.height * 0.45f), size.maxDimension * 0.5f
        ))
    }
}

/**
 * The floor as a small glTF of its own: one square of [half] metres round the
 * car's middle, unlit, its picture a [floor]-kind fade in [colour] (sRGB
 * 0xAARRGGBB) with the car's shadow, [length] by [width] metres, in it.
 */
internal object Car3DFloorModel {
    private const val PX = 256

    fun glb(kind: Car3DFloor, colour: Long, length: Float, width: Float, half: Float): ByteBuffer {
        val png = picture(kind, colour, length, width, half)
        // Four corners round (0, 0, 0): x along the car, z across it, y up.
        val pos = floatArrayOf(-half, 0f, -half, half, 0f, -half, half, 0f, half, -half, 0f, half)
        val uv = floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f)
        val idx = shortArrayOf(0, 2, 1, 0, 3, 2)
        val bin = ByteBuffer.allocate(pad(pos.size * 4) + pad(uv.size * 4) + pad(idx.size * 2) + pad(png.size)).order(ByteOrder.LITTLE_ENDIAN)
        val posAt = bin.position(); pos.forEach { bin.putFloat(it) }; align(bin)
        val uvAt = bin.position(); uv.forEach { bin.putFloat(it) }; align(bin)
        val idxAt = bin.position(); idx.forEach { bin.putShort(it) }; align(bin)
        val pngAt = bin.position(); bin.put(png); align(bin)
        val binLen = bin.position()

        fun view(at: Int, len: Int, target: Int? = null) = JSONObject().put("buffer", 0).put("byteOffset", at).put("byteLength", len)
            .also { if (target != null) it.put("target", target) }
        val json = JSONObject()
            .put("asset", JSONObject().put("version", "2.0"))
            .put("extensionsUsed", JSONArray().put("KHR_materials_unlit"))
            .put("scene", 0)
            .put("scenes", JSONArray().put(JSONObject().put("nodes", JSONArray().put(0))))
            .put("nodes", JSONArray().put(JSONObject().put("name", "Floor").put("mesh", 0)))
            .put("meshes", JSONArray().put(JSONObject().put("primitives", JSONArray().put(
                JSONObject().put("attributes", JSONObject().put("POSITION", 0).put("TEXCOORD_0", 1)).put("indices", 2).put("material", 0)
            ))))
            .put("materials", JSONArray().put(JSONObject()
                .put("name", "Floor")
                .put("alphaMode", "BLEND")
                .put("doubleSided", true)
                .put("pbrMetallicRoughness", JSONObject().put("baseColorTexture", JSONObject().put("index", 0)).put("metallicFactor", 0).put("roughnessFactor", 1))
                .put("extensions", JSONObject().put("KHR_materials_unlit", JSONObject()))))
            .put("textures", JSONArray().put(JSONObject().put("source", 0).put("sampler", 0)))
            .put("samplers", JSONArray().put(JSONObject().put("magFilter", 9729).put("minFilter", 9729).put("wrapS", 33071).put("wrapT", 33071)))
            .put("images", JSONArray().put(JSONObject().put("bufferView", 3).put("mimeType", "image/png")))
            .put("buffers", JSONArray().put(JSONObject().put("byteLength", binLen)))
            .put("bufferViews", JSONArray()
                .put(view(posAt, pos.size * 4, 34962)).put(view(uvAt, uv.size * 4, 34962))
                .put(view(idxAt, idx.size * 2, 34963)).put(view(pngAt, png.size)))
            .put("accessors", JSONArray()
                .put(JSONObject().put("bufferView", 0).put("componentType", 5126).put("count", 4).put("type", "VEC3")
                    .put("min", JSONArray().put(-half).put(0).put(-half)).put("max", JSONArray().put(half).put(0).put(half)))
                .put(JSONObject().put("bufferView", 1).put("componentType", 5126).put("count", 4).put("type", "VEC2"))
                .put(JSONObject().put("bufferView", 2).put("componentType", 5123).put("count", 6).put("type", "SCALAR")))
        // org.json writes "/" as "\/"; gltfio then misses the "image/png" type.
        var js = json.toString().replace("\\/", "/").toByteArray()
        js += ByteArray(pad(js.size) - js.size) { ' '.code.toByte() }
        val out = ByteBuffer.allocateDirect(12 + 8 + js.size + 8 + binLen).order(ByteOrder.LITTLE_ENDIAN)
        out.putInt(0x46546C67).putInt(2).putInt(out.capacity())
        out.putInt(js.size).putInt(0x4E4F534A).put(js)
        out.putInt(binLen).putInt(0x004E4942).put(bin.array(), 0, binLen)
        out.rewind()
        return out
    }

    /**
     * The floor's picture. The floor fades from [Car3DFloor]'s strength in the
     * middle to nothing at the edges; the shadow is darkest under the car and
     * soft past its sides.
     */
    private fun picture(kind: Car3DFloor, colour: Long, length: Float, width: Float, half: Float): ByteArray {
        val floorAlpha = when (kind) {
            Car3DFloor.MATTE -> 1f
            Car3DFloor.MIRROR -> 0.74f
            else -> 0f
        }
        val shadow = if (kind == Car3DFloor.MIRROR) 0.55f else 0.72f
        val fr = ((colour shr 16) and 0xFF).toFloat()
        val fg = ((colour shr 8) and 0xFF).toFloat()
        val fb = (colour and 0xFF).toFloat()
        val px = IntArray(PX * PX)
        val a = length / 2 * 1.04f
        val b = width / 2 * 1.12f
        for (j in 0 until PX) for (i in 0 until PX) {
            val x = ((i + 0.5f) / PX * 2 - 1) * half
            val z = ((j + 0.5f) / PX * 2 - 1) * half
            val r = sqrt(x * x + z * z) / half
            // Solid to 40% of the way out, gone at the edge.
            val fa = floorAlpha * (1 - smoothstep(0.4f, 1f, r))
            val e = sqrt((x / a) * (x / a) + (z / b) * (z / b))
            val sh = shadow * (1 - smoothstep(0.6f, 1.3f, e)) + 0.18f * exp(-e * e * 1.6f) * (if (kind == Car3DFloor.NONE) 0f else 1f)
            val s = sh.coerceIn(0f, 0.9f)
            val outA = s + fa * (1 - s)
            val k = if (outA > 0f) fa * (1 - s) / outA else 0f
            val ai = (outA * 255).toInt().coerceIn(0, 255)
            px[j * PX + i] = (ai shl 24) or ((fr * k).toInt() shl 16) or ((fg * k).toInt() shl 8) or (fb * k).toInt()
        }
        val bmp = Bitmap.createBitmap(px, PX, PX, Bitmap.Config.ARGB_8888)
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        bmp.recycle()
        return out.toByteArray()
    }

    private fun smoothstep(e0: Float, e1: Float, x: Float): Float {
        val t = ((x - e0) / (e1 - e0)).coerceIn(0f, 1f)
        return t * t * (3 - 2 * t)
    }

    private fun pad(n: Int) = (n + 3) / 4 * 4
    private fun align(b: ByteBuffer) { while (b.position() % 4 != 0) b.put(0) }
}

/** Settings, My car: the 3D car's size, floor and background, under the doors' choice. */
@androidx.compose.runtime.Composable
internal fun Car3DLookSettings() {
    val context = androidx.compose.ui.platform.LocalContext.current
    androidx.compose.runtime.remember(context) { Car3DLook.load(context.applicationContext); 0 }
    val scale by Car3DLook.scale.collectAsState()
    val floor by Car3DLook.floor.collectAsState()
    val backdrop by Car3DLook.backdrop.collectAsState()
    var size by androidx.compose.runtime.remember(scale) { androidx.compose.runtime.mutableFloatStateOf(scale) }
    val turn by Car3DLook.turn.collectAsState()
    var speed by androidx.compose.runtime.remember(turn) { androidx.compose.runtime.mutableFloatStateOf(turn) }

    SettingsSection(androidx.compose.ui.res.stringResource(R.string.car3d_look_title))
    androidx.compose.foundation.layout.Row(
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
        modifier = Modifier.padding(horizontal = 12.dp)
    ) {
        androidx.compose.material3.Text(
            androidx.compose.ui.res.stringResource(R.string.car3d_size, (size * 100).roundToInt()),
            color = DashColors.TextPrimary,
            style = androidx.compose.material3.MaterialTheme.typography.bodyLarge,
            modifier = Modifier.widthIn(min = 130.dp)
        )
        androidx.compose.material3.Slider(
            value = size,
            onValueChange = { size = (it * 20).roundToInt() / 20f },
            onValueChangeFinished = { Car3DLook.setScale(context, size) },
            valueRange = Car3DLook.MIN_SCALE..Car3DLook.MAX_SCALE,
            colors = androidx.compose.material3.SliderDefaults.colors(
                thumbColor = if (DashColors.Light) DashColors.Accent else Color.White,
                activeTrackColor = DashColors.Accent,
                inactiveTrackColor = DashColors.CardHi
            ),
            modifier = Modifier.weight(1f)
        )
    }

    androidx.compose.foundation.layout.Row(
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
        modifier = Modifier.padding(horizontal = 12.dp)
    ) {
        androidx.compose.material3.Text(
            if (speed == 0f) androidx.compose.ui.res.stringResource(R.string.car3d_turn_off)
            else androidx.compose.ui.res.stringResource(R.string.car3d_turn, (speed * 100).roundToInt()),
            color = DashColors.TextPrimary,
            style = androidx.compose.material3.MaterialTheme.typography.bodyLarge,
            modifier = Modifier.widthIn(min = 130.dp)
        )
        androidx.compose.material3.Slider(
            value = speed,
            onValueChange = { speed = (it * 4).roundToInt() / 4f },
            onValueChangeFinished = { Car3DLook.setTurn(context, speed) },
            valueRange = 0f..Car3DLook.MAX_TURN,
            colors = androidx.compose.material3.SliderDefaults.colors(
                thumbColor = if (DashColors.Light) DashColors.Accent else Color.White,
                activeTrackColor = DashColors.Accent,
                inactiveTrackColor = DashColors.CardHi
            ),
            modifier = Modifier.weight(1f)
        )
    }

    SettingsSection(androidx.compose.ui.res.stringResource(R.string.car3d_floor_title))
    SegmentedSwitch(
        options = Car3DFloor.entries,
        chosen = floor,
        icon = {
            when (it) {
                Car3DFloor.NONE -> Icons.Filled.Block
                Car3DFloor.SHADOW -> Icons.Filled.BlurOn
                Car3DFloor.MATTE -> Icons.Filled.CropSquare
                Car3DFloor.MIRROR -> Icons.Filled.Flip
            }
        },
        title = { androidx.compose.ui.res.stringResource(it.titleRes) },
        onChoose = { Car3DLook.setFloor(context, it) }
    )
    SwitchHint(androidx.compose.ui.res.stringResource(floor.hintRes))

    SettingsSection(androidx.compose.ui.res.stringResource(R.string.car3d_backdrop_title))
    // Six are too many for one row on a narrow sheet: two rows of three.
    for (row in Car3DBackdrop.entries.chunked(3)) {
        SegmentedSwitch(
            options = row,
            chosen = backdrop,
            icon = { Icons.Filled.Circle },
            title = { androidx.compose.ui.res.stringResource(it.titleRes) },
            onChoose = { Car3DLook.setBackdrop(context, it) },
            modifier = Modifier.padding(bottom = 6.dp)
        )
    }
}
