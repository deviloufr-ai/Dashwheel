package com.openauto.dash

import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.CacheDrawScope
import androidx.compose.ui.draw.DrawResult
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.PaintingStyle
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/*
 * The three Christmas looks (mockups: docs/mockups/2026-12-25/christmas-look.html).
 * Colour-only looks: the standard tiles on a palette, plus a festive page drawn
 * behind them ([festiveBackground]) and a trim on each card ([festiveCard]).
 *
 *  - Snowy Night: a village on Christmas Eve, snow falling, the sleigh crossing
 *    the moon; Santa red cards with snow lying on their top edge.
 *  - Fairy Lights: Santa's red velvet, pine green cards with a gold edge, a fir
 *    garland of bulbs along the top.
 *  - Christmas Jumper: knitted wool, a jacquard band scrolling along the top,
 *    cards stitched on.
 *
 * Santa red is the page or the cards by night, so the alert red there is a pale
 * red that still reads on it. By day the red is only decoration and the live
 * ink is pine green, so a red figure stays an alert.
 */

/** The festive page and card trim a palette asks for. */
enum class DashFestive { SNOW_NIGHT, GARLAND, KNIT }

private val SantaRed = Color(0xFFB3121D)
private val Pine = Color(0xFF1F6B45)
private val Gold = Color(0xFFFFD98A)
private val Cream = Color(0xFFF3EAD8)
private val Navy = Color(0xFF1B2740)
/** Red that reads on Santa red: the alert colour of the two looks that are red at night. */
private val PaleRed = Color(0xFFFFB3AD)

internal val SnowNightPalette = DashPalette(
    Background = Color(0xFF0A1230), Bar = Color(0xFF0E1838), Card = SantaRed, CardHi = Color(0xFFC42A33),
    Accent = Gold, Secondary = Color(0xFFDDEBFF), Critical = PaleRed,
    Good = Color(0xFF8FF0B0), Muted = Color(0xFFE3C3C0), TextPrimary = Color.White, TextSecondary = Color(0xFFFFDCD6),
    Accent2 = Color(0xFFFFF3D6), Line = Color.White.copy(alpha = 0.22f), Glow = 0.3f,
    BackgroundStops = listOf(Color(0xFF070D26), Color(0xFF132250), Color(0xFF2C4173)),
    HeroWeight = FontWeight.Light, Festive = DashFestive.SNOW_NIGHT
)
// A snowy morning: white cards on a pale sky, pine green ink.
internal val SnowNightLightPalette = DashPalette(
    Background = Color(0xFFEAF1FB), Bar = Color.White, Card = Color.White, CardHi = Color(0xFFE3EAF5),
    Accent = Pine, Secondary = SantaRed, Critical = Color(0xFFD93025),
    Good = Color(0xFF188038), Muted = Color(0xFF5F6B80), TextPrimary = Color(0xFF14203A), TextSecondary = Color(0xFF4A5670),
    Accent2 = Color(0xFF2F8A5C), Line = Color.Black.copy(alpha = 0.08f),
    BackgroundStops = listOf(Color(0xFFCFE3F5), Color(0xFFEAF1FB), Color(0xFFF7FAFE)), Light = true,
    HeroWeight = FontWeight.Light, Festive = DashFestive.SNOW_NIGHT
)
internal val GarlandPalette = DashPalette(
    Background = Color(0xFF8E0F18), Bar = Color(0xFF6E0A12), Card = Color(0xFF0F2A1E), CardHi = Color(0xFF1B4030),
    Accent = Color(0xFFF7DEAA), Secondary = Color(0xFF8FF0B0), Critical = PaleRed,
    Good = Color(0xFF8FF0B0), Muted = Color(0xFFC9B8A0), TextPrimary = Color(0xFFFBF3E4), TextSecondary = Color(0xFFE6D5BE),
    Accent2 = Color(0xFFE3B96C), Line = Color(0x73E3B96C), Glow = 0.35f,
    BackgroundStops = listOf(Color(0xFFB3141F), Color(0xFF8E0F18), Color(0xFF5C0810)),
    Font = DashFont.SERIF, HeroWeight = FontWeight.Normal, Festive = DashFestive.GARLAND
)
// A greetings card: cream paper, white cards with a gold edge, pine green ink.
internal val GarlandLightPalette = DashPalette(
    Background = Color(0xFFFBF3E4), Bar = Color.White, Card = Color.White, CardHi = Color(0xFFF1E6D2),
    Accent = Pine, Secondary = SantaRed, Critical = Color(0xFFC62828),
    Good = Color(0xFF1E7F4F), Muted = Color(0xFF6E6A62), TextPrimary = Color(0xFF2A1A12), TextSecondary = Color(0xFF5C4E40),
    Accent2 = Color(0xFF2F8A5C), Line = Color(0x66946415),
    BackgroundStops = listOf(Color(0xFFFFF9EE), Color(0xFFFBF3E4), Color(0xFFF3E6CF)), Light = true,
    Font = DashFont.SERIF, HeroWeight = FontWeight.Normal, Festive = DashFestive.GARLAND
)
internal val KnitPalette = DashPalette(
    Background = Navy, Bar = Color(0xFF24345A), Card = Color(0xFF24345A), CardHi = Color(0xFF2E4170),
    Accent = Cream, Secondary = Color(0xFF6FBF8C), Critical = Color(0xFFFF6B6B),
    Good = Color(0xFF6FBF8C), Muted = Color(0xFFA9B0C2), TextPrimary = Cream, TextSecondary = Color(0xFFC9C2B2),
    Accent2 = Color.White, Line = Cream.copy(alpha = 0.6f),
    Font = DashFont.MONO, HeroWeight = FontWeight.Bold, Festive = DashFestive.KNIT
)
// The same jumper in cream wool with navy thread.
internal val KnitLightPalette = DashPalette(
    Background = Cream, Bar = Color(0xFFE8DCC4), Card = Color(0xFFFBF6EC), CardHi = Color(0xFFE8DCC4),
    Accent = Color(0xFF1F4A3A), Secondary = Color(0xFFA3222A), Critical = Color(0xFFC62828),
    Good = Color(0xFF1E7F4F), Muted = Color(0xFF6E6757), TextPrimary = Navy, TextSecondary = Color(0xFF4A5268),
    Accent2 = Color(0xFF2F6B55), Line = Navy.copy(alpha = 0.5f), Light = true,
    Font = DashFont.MONO, HeroWeight = FontWeight.Bold, Festive = DashFestive.KNIT
)

// --- Card trim ----------------------------------------------------------------------

/** The festive look's trim on a card, drawn over its edge: settled snow, a gold line, or a row of stitches. */
internal fun Modifier.festiveCard(): Modifier = when (DashColors.Festive) {
    null -> this
    DashFestive.GARLAND -> border(1.dp, DashColors.Line, DashShape.Large)
    DashFestive.SNOW_NIGHT -> {
        // By day the cards are white: the snow takes the shade of the sky to show on them.
        val snow = if (DashColors.Light) Color(0xFFD3E2F5) else Color(0xFFF3F7FF)
        drawWithContent {
            drawContent()
            val u = 1.dp.toPx()
            // Inside the card's corners, where the top edge is straight.
            val left = 26 * u
            val right = size.width - 30 * u
            if (right - left > 40 * u) {
                drawRoundRect(snow, Offset(left, 0f), Size(right - left, 7 * u), CornerRadius(7 * u))
                drawOval(snow, Offset(left + (right - left) * 0.22f, 1 * u), Size(34 * u, 10 * u))
                drawOval(snow, Offset(left + (right - left) * 0.64f, 0f), Size(26 * u, 12 * u))
            }
        }
    }
    DashFestive.KNIT -> {
        val thread = DashColors.Line
        drawWithContent {
            drawContent()
            val u = 1.dp.toPx()
            val inset = 6 * u
            if (size.width > 4 * inset && size.height > 4 * inset) drawRoundRect(
                thread, Offset(inset, inset), Size(size.width - 2 * inset, size.height - 2 * inset), CornerRadius(18 * u),
                style = Stroke(2 * u, pathEffect = PathEffect.dashPathEffect(floatArrayOf(7 * u, 5 * u)))
            )
        }
    }
}

// --- Page ---------------------------------------------------------------------------

/** One turn of every festive motion: snow, twinkles, the sleigh and the jacquard band all loop on it without a seam. */
private const val LOOP_MS = 24_000

private const val TAU = (2 * PI).toFloat()

/**
 * The festive page [kind] draws behind the tiles. Background motion: it steps
 * at the effects setting's rate and holds while the car moves ([rememberLoop]);
 * with effects off the page is the palette's plain gradient.
 */
@Composable
internal fun festiveBackground(kind: DashFestive): Modifier {
    val light = DashColors.Light
    val still = DashColors.Effects == DashEffects.NONE
    val stops = DashColors.BackgroundStops
    val loop = rememberLoop(LOOP_MS)
    return remember(kind, light, still, stops, loop) {
        Modifier.drawWithCache {
            if (still) {
                val page = Brush.linearGradient(stops, Offset.Zero, Offset(size.width, size.height))
                onDrawBehind { drawRect(page) }
            } else when (kind) {
                DashFestive.SNOW_NIGHT -> snowNight(light, stops, loop)
                DashFestive.GARLAND -> garland(light, stops, loop)
                DashFestive.KNIT -> knit(light, stops.first(), loop)
            }
        }
    }
}

/** 0.35..1, [beats] times a loop, from [phase]: a lamp's twinkle. Whole beats, so the loop's end meets its start. */
private fun twinkle(p: Float, beats: Int, phase: Float): Float = 0.35f + 0.65f * abs(sin((p * beats + phase) * PI.toFloat()))

/** Snowflakes: where each starts, its size, and how many times a loop it crosses the page. */
private class Flakes(n: Int) {
    private val rnd = Random(25)
    val x = FloatArray(n) { rnd.nextFloat() }
    val y = FloatArray(n) { rnd.nextFloat() }
    val size = FloatArray(n) { 0.35f + rnd.nextFloat() * 0.65f }
    val falls = IntArray(n) { 1 + rnd.nextInt(3) }
    val sway = FloatArray(n) { rnd.nextFloat() }
}

/** [f] at loop position [p]: round flakes up to [maxR] px, or [grid] px squares on a grid (the jumper's stitched snow). */
private fun DrawScope.drawSnow(f: Flakes, p: Float, color: Color, maxR: Float, grid: Float = 0f) {
    for (i in f.x.indices) {
        val y = ((f.y[i] + p * f.falls[i]) % 1f) * (size.height + 2 * maxR) - maxR
        val x = f.x[i] * size.width + sin((p * f.falls[i] + f.sway[i]) * TAU) * maxR * 5f
        val c = color.copy(alpha = color.alpha * (0.3f + 0.7f * f.size[i]))
        if (grid > 0f) drawRect(c, Offset(floor(x / grid) * grid, floor(y / grid) * grid), Size(grid, grid))
        else drawCircle(c, f.size[i] * maxR, Offset(x, y))
    }
}

private val LampsNight = listOf(Color(0xFFFFF08A), Color(0xFF8FF0B0), Color(0xFF9FD4FF), Color.White, Color(0xFFFF8A8F))
private val LampsDay = listOf(Color(0xFFD9A520), Color(0xFF1F8A5C), Color(0xFF2F7FD0), SantaRed)

/** A ridge of hills from [y] down to the foot of the page, with two-tier firs up to [fir] px tall standing on it. */
private fun hillPath(w: Float, h: Float, y: Float, layer: Int, fir: Float, u: Float): Path = Path().apply {
    val ridge = ArrayList<Offset>()
    var x = 0f
    while (x <= w + 40 * u) {
        ridge += Offset(x, y + sin(x / (170 * u) + layer * 2) * 22 * u + sin(x / (61 * u) + layer) * 7 * u)
        x += 40 * u
    }
    moveTo(0f, h)
    ridge.forEach { lineTo(it.x, it.y) }
    lineTo(w + 40 * u, h)
    close()
    ridge.forEachIndexed { j, at ->
        if ((j * 7 + layer * 3) % 4 > 1) return@forEachIndexed
        val tall = fir * (0.7f + (j * 13 % 7) / 10f)
        val half = tall * 0.42f
        val cx = at.x + (j * 17 % 23) * u
        val foot = at.y + 4 * u
        moveTo(cx, foot - tall)
        lineTo(cx + half, foot - tall * 0.5f)
        lineTo(cx + half * 0.6f, foot - tall * 0.5f)
        lineTo(cx + half * 1.2f, foot)
        lineTo(cx - half * 1.2f, foot)
        lineTo(cx - half * 0.6f, foot - tall * 0.5f)
        lineTo(cx - half, foot - tall * 0.5f)
        close()
    }
}

/** Santa's sleigh and three reindeer, about 150 [u] long, heading right: the filled shapes, then the thin lines. */
private fun sleigh(u: Float): Pair<Path, Path> {
    val solid = Path().apply {
        addRoundRect(RoundRect(-68 * u, -5 * u, -36 * u, 8 * u, CornerRadius(4 * u)))
        addOval(Rect(Offset(-53 * u, -8 * u), 7 * u))
        addOval(Rect(Offset(-50 * u, -17 * u), 4.5f * u))
        for (i in 0..2) {
            val dx = i * 34 * u
            val dy = -i * 3 * u
            addOval(Rect(dx - 11 * u, dy - 5 * u, dx + 11 * u, dy + 5 * u))
            addOval(Rect(Offset(dx + 13 * u, dy - 7 * u), 3.6f * u))
        }
    }
    val lines = Path().apply {
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) { moveTo(x1 * u, y1 * u); lineTo(x2 * u, y2 * u) }
        // The runner and the reins.
        line(-72f, 14f, -36f, 14f); line(-36f, 14f, -27f, 5f); line(-36f, -2f, 80f, -8f)
        for (i in 0..2) {
            val dx = i * 34f
            val dy = -i * 3f
            // Neck, four legs, antlers.
            line(dx + 8, dy - 2, dx + 13, dy - 7)
            line(dx - 7, dy + 3, dx - 13, dy + 13); line(dx + 7, dy + 3, dx + 14, dy + 12)
            line(dx - 3, dy + 4, dx - 4, dy + 14); line(dx + 3, dy + 4, dx + 7, dy + 13)
            line(dx + 14, dy - 10, dx + 16, dy - 18); line(dx + 15, dy - 14, dx + 20, dy - 16); line(dx + 14, dy - 15, dx + 10, dy - 18)
        }
    }
    return solid to lines
}

private fun CacheDrawScope.snowNight(light: Boolean, stops: List<Color>, loop: State<Float>): DrawResult {
    val w = size.width
    val h = size.height
    val u = density
    val sky = Brush.verticalGradient(stops)
    val hillColours = if (light) listOf(Color(0xFFC6D7EE), Color(0xFFB4C8E6), Color(0xFFA0B8DC))
    else listOf(Color(0xFF1C2E5C), Color(0xFF142347), Color(0xFF0C1734))
    val hills = List(3) { i -> hillPath(w, h, h * (0.6f + 0.1f * i), i, (26 + 11 * i) * u, u) }
    val moonAt = Offset(w * 0.5f, h * 0.15f)
    val moonR = h * 0.065f
    val halo = Brush.radialGradient(listOf(Color(0x40FFF8D6), Color.Transparent), moonAt, moonR * 3.2f)
    val rnd = Random(24)
    val stars = FloatArray(60 * 3) { rnd.nextFloat() }
    val (sleighSolid, sleighLines) = sleigh(u * 1.25f)
    val ink = if (light) Color(0xFF5B6E94) else Color(0xFF070B1C)
    val ground = if (light) Color.White else Color(0xFFDCE7F8)
    // The village tree: three tiers, a star, lamps inside the cone.
    val treeX = w * 0.5f
    val treeTall = h * 0.36f
    val treeFoot = h * 0.86f
    val tree = Path().apply {
        listOf(Triple(0.08f, 0.42f, 0.2f), Triple(0.26f, 0.7f, 0.3f), Triple(0.46f, 1f, 0.4f)).forEach { (top, foot, half) ->
            moveTo(treeX, treeFoot - treeTall * (1 - top))
            lineTo(treeX + treeTall * half, treeFoot - treeTall * (1 - foot))
            lineTo(treeX - treeTall * half, treeFoot - treeTall * (1 - foot))
            close()
        }
    }
    val treeGreen = if (light) Pine else Color(0xFF0F3D2A)
    val lamps = if (light) LampsDay else LampsNight
    val lampAt = List(26) {
        val down = 0.22f + rnd.nextFloat() * 0.74f
        Offset(treeX + (rnd.nextFloat() * 2 - 1) * treeTall * 0.36f * down, treeFoot - treeTall * (1 - down))
    }
    val lampPhase = FloatArray(lampAt.size) { rnd.nextFloat() }
    val flakes = Flakes(if (light) 60 else 90)
    val snow = if (light) Color(0xB38FA6C8) else Color.White
    return onDrawBehind {
        val p = loop.value
        drawRect(sky)
        if (!light) {
            for (i in 0 until 60) drawCircle(Color.White.copy(alpha = twinkle(p, 4 + i % 5, stars[i * 3 + 2]) * 0.9f), 1.2f * u, Offset(stars[i * 3] * w, stars[i * 3 + 1] * h * 0.55f))
            drawCircle(halo, moonR * 3.2f, moonAt)
            drawCircle(Color(0xFFFFFDF2), moonR, moonAt)
        }
        // The sleigh climbs across the sky once a loop, passing in front of the moon half way.
        withTransform({
            translate(w * (-0.15f + 1.3f * p), h * (0.33f - 0.36f * p))
            rotate(-8f, Offset.Zero)
        }) {
            drawPath(sleighSolid, ink)
            drawPath(sleighLines, ink, style = Stroke(1.8f * u, cap = StrokeCap.Round))
        }
        hills.forEachIndexed { i, hill -> drawPath(hill, hillColours[i]) }
        drawOval(ground, Offset(-w * 0.2f, h * 0.84f), Size(w * 1.4f, h * 0.5f))
        drawRect(Color(0xFF3A2414), Offset(treeX - 5 * u, treeFoot - 2 * u), Size(10 * u, 16 * u))
        drawPath(tree, treeGreen)
        drawCircle(Gold.copy(alpha = 0.35f), 16 * u, Offset(treeX, treeFoot - treeTall * 0.93f))
        drawCircle(Gold, 7 * u, Offset(treeX, treeFoot - treeTall * 0.93f))
        lampAt.forEachIndexed { i, at ->
            val c = lamps[i % lamps.size]
            val a = twinkle(p, 6 + i % 4, lampPhase[i])
            drawCircle(c.copy(alpha = a * 0.3f), 7 * u, at)
            drawCircle(c.copy(alpha = a), 3 * u, at)
        }
        drawSnow(flakes, p, snow, 3.4f * u)
    }
}

private fun CacheDrawScope.garland(light: Boolean, stops: List<Color>, loop: State<Float>): DrawResult {
    val w = size.width
    val h = size.height
    val u = density
    // Night: velvet lit from the left. Day: the card's cream paper.
    val page = if (light) Brush.linearGradient(stops, Offset.Zero, Offset(w, h))
    else Brush.radialGradient(listOf(stops.first(), stops.last()), Offset(w * 0.3f, h * 0.45f), max(w, h) * 0.9f)
    // The garland hangs in swags of about 320 dp from the top edge.
    val swag = w / max(1, (w / (320 * u)).roundToInt())
    fun wireY(x: Float) = 8 * u + 58 * u * sin(PI.toFloat() * ((x % swag) / swag))
    val wire = Path()
    val needles = Path()
    var x = 0f
    wire.moveTo(0f, wireY(0f))
    var n = 0
    while (x <= w) {
        val y = wireY(x)
        wire.lineTo(x, y)
        val k = n * 7 % 9
        needles.moveTo(x, y); needles.lineTo(x - 9 * u, y - (8 + k) * u)
        needles.moveTo(x, y); needles.lineTo(x - 8 * u, y + (9 + k) * u)
        x += 5 * u
        n++
    }
    val bulbs = ArrayList<Offset>()
    x = 20 * u
    while (x < w) { bulbs += Offset(x, wireY(x) + 9 * u); x += 44 * u }
    val lamps = if (light) LampsDay else listOf(Color(0xFFFFF08A), Color(0xFF8FF0B0), Color(0xFF9FD4FF), Color.White, Color(0xFFFFE9C4))
    val rnd = Random(12)
    val bulbPhase = FloatArray(bulbs.size) { rnd.nextFloat() }
    // Out-of-focus lamps far behind: soft pools that breathe.
    val poolAt = List(12) { Offset(rnd.nextFloat() * w, h * (0.15f + rnd.nextFloat() * 0.8f)) }
    val poolR = FloatArray(poolAt.size) { (50 + rnd.nextFloat() * 80) * u }
    val pools = poolAt.mapIndexed { i, at ->
        Brush.radialGradient(listOf(lamps[i % lamps.size].copy(alpha = if (light) 0.10f else 0.16f), Color.Transparent), at, poolR[i])
    }
    val poolPhase = FloatArray(poolAt.size) { rnd.nextFloat() }
    val flakes = Flakes(40)
    val snow = if (light) Color(0x80B9A98C) else Color.White.copy(alpha = 0.8f)
    val fir = if (light) Color(0xFF2F8A5C) else Color(0xFF1F6B45)
    return onDrawBehind {
        val p = loop.value
        drawRect(page)
        pools.forEachIndexed { i, pool -> drawCircle(pool, poolR[i], poolAt[i], alpha = twinkle(p, 2 + i % 3, poolPhase[i])) }
        drawSnow(flakes, p, snow, 2.2f * u)
        drawPath(needles, fir, style = Stroke(2.2f * u, cap = StrokeCap.Round))
        drawPath(wire, Color(0xFF123524), style = Stroke(4 * u))
        bulbs.forEachIndexed { i, at ->
            val c = lamps[i % lamps.size]
            val a = twinkle(p, 8 + i % 5, bulbPhase[i])
            drawCircle(c.copy(alpha = a * 0.3f), 13 * u, at)
            drawCircle(c.copy(alpha = a), 6 * u, at)
        }
    }
}

/** The jacquard band's motifs, 11 stitches square: a snowflake, a fir, a heart. */
private val Motifs = listOf(
    listOf("00000100000", "01000100010", "00100100100", "00010101000", "00001110000", "11111011111", "00001110000", "00010101000", "00100100100", "01000100010", "00000100000"),
    listOf("00000100000", "00000100000", "00001110000", "00001110000", "00011111000", "00011111000", "00111111100", "00111111100", "01111111110", "00000100000", "00000100000"),
    listOf("00000000000", "00110001100", "01111011110", "11111111111", "11111111111", "11111111111", "01111111110", "00111111100", "00011111000", "00001110000", "00000100000")
)

private fun CacheDrawScope.knit(light: Boolean, wool: Color, loop: State<Float>): DrawResult {
    val w = size.width
    val u = density
    val thread = if (light) Navy else Cream
    // The wool: one V stitch, repeated as a shader so the page costs one rectangle.
    val stitchW = (14 * u).roundToInt().coerceAtLeast(2)
    val stitchH = (12 * u).roundToInt().coerceAtLeast(2)
    val stitch = ImageBitmap(stitchW, stitchH)
    Canvas(stitch).apply {
        val paint = Paint().apply { color = thread.copy(alpha = if (light) 0.09f else 0.06f); strokeWidth = 3 * u; style = PaintingStyle.Stroke; strokeCap = StrokeCap.Round }
        drawLine(Offset(u, u), Offset(stitchW / 2f, stitchH - 2 * u), paint)
        drawLine(Offset(stitchW / 2f, stitchH - 2 * u), Offset(stitchW - u, u), paint)
    }
    val stitches = ShaderBrush(ImageShader(stitch, TileMode.Repeated, TileMode.Repeated))
    // The band: the three motifs once, 16 stitches apart, repeated along the top edge.
    val cell = (6 * u).roundToInt().coerceAtLeast(1)
    val period = 48 * cell
    val motifs = ImageBitmap(period, 11 * cell)
    Canvas(motifs).apply {
        val colours = if (light) listOf(Navy, Pine, Color(0xFFA3222A)) else listOf(Cream, Color(0xFF6FBF8C), Color(0xFFD8635C))
        Motifs.forEachIndexed { m, rows ->
            val paint = Paint().apply { color = colours[m] }
            rows.forEachIndexed { r, row ->
                row.forEachIndexed { c, v ->
                    if (v == '1') drawRect(Rect(Offset((m * 16 + 2 + c) * cell + 0.5f, r * cell + 0.5f), Size(cell - 1f, cell - 1f)), paint)
                }
            }
        }
    }
    val band = ShaderBrush(ImageShader(motifs, TileMode.Repeated, TileMode.Clamp))
    val pad = 6 * u
    val bandH = 11 * cell + 2 * pad
    val bandFill = if (light) Color(0xFFE8DCC4) else Color(0xFF24345A)
    val dashes = PathEffect.dashPathEffect(floatArrayOf(8 * u, 6 * u))
    val flakes = Flakes(45)
    return onDrawBehind {
        val p = loop.value
        drawRect(wool)
        drawRect(stitches)
        drawSnow(flakes, p, thread.copy(alpha = 0.7f), 2 * u, grid = 8 * u)
        drawRect(bandFill, size = Size(w, bandH))
        // Two motif periods a loop; the shader moves with the canvas, so the band slides.
        val slide = (p * 2f % 1f) * period
        translate(left = slide - period, top = pad) { drawRect(band, size = Size(w + period, 11f * cell)) }
        drawLine(thread, Offset(0f, bandH), Offset(w, bandH), 3 * u, pathEffect = dashes)
    }
}
