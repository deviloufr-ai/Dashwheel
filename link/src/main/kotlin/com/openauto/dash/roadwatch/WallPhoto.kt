package com.openauto.dash.roadwatch

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * A building's wall as the camera saw it (issue 179): where the map's wall
 * falls in the camera's picture, and that piece of the picture laid flat as a
 * small square photo for the 3D road to paint on the wall. Rough by nature:
 * the GPS is metres off, so the piece may be part the neighbour's; it is taken
 * only when the wall is whole in the picture and wide enough to be worth it.
 */
object WallPhoto {
    /** The photo is this many pixels square. */
    const val SIZE = 64
    /** The World in 3D's photo of a wall ([texture]), pixels square. */
    const val TEXTURE = 256
    /** The photo covers a wall up to this height: higher, a near building leaves the picture. */
    const val TOP_M = 9f
    /** A wall narrower than this share of the picture's width is too few pixels to stretch over a wall. */
    private const val MIN_WIDTH = 0.06f
    private const val NEAR_M = 8f
    private const val EDGE = 0.02f

    /** The camera: the car's column in its picture, the horizon's row, the tangent of half its angle, its height over its width. */
    class View(val carX: Float, val horizonY: Float, val half: Float, val aspect: Float) {
        fun u(x: Float, z: Float): Float = carX + x / (z * 2 * half)
        fun v(y: Float, z: Float): Float = horizonY - (y - GroundPlace.CAMERA_HEIGHT_M) / (z * 2 * half) / aspect
    }

    /** Wall [wall] of a building (from its ring's corner of that number to the next) and the part of the picture it takes. */
    class Pick(val wall: Int, val left: Float, val right: Float, val top: Float, val bottom: Float) {
        val width: Float get() = right - left
    }

    /** The wall of [b] the camera sees widest, whole in its picture, or null. */
    fun best(b: Block, view: View): Pick? {
        val r = b.ring
        val n = r.size / 2
        if (n < 3) return null
        var area = 0f
        for (i in 0 until n) {
            val j = (i + 1) % n
            area += r[i * 2] * r[j * 2 + 1] - r[j * 2] * r[i * 2 + 1]
        }
        val turn = if (area > 0) 1f else -1f
        val top = minOf(b.height, TOP_M)
        var best: Pick? = null
        for (i in 0 until n) {
            val j = (i + 1) % n
            val ax = r[i * 2]; val az = r[i * 2 + 1]
            val bx = r[j * 2]; val bz = r[j * 2 + 1]
            if (az < NEAR_M || bz < NEAR_M) continue
            val len = hypot(bx - ax, bz - az)
            if (len < 2f) continue
            // Its outward side towards the camera, as the painter tells the walls it draws.
            if ((bz - az) / len * turn * -(ax + bx) / 2 + -(bx - ax) / len * turn * -(az + bz) / 2 <= 0f) continue
            val left = minOf(view.u(ax, az), view.u(bx, bz))
            val right = maxOf(view.u(ax, az), view.u(bx, bz))
            val up = minOf(view.v(top, az), view.v(top, bz))
            val down = maxOf(view.v(0f, az), view.v(0f, bz))
            if (left < EDGE || right > 1 - EDGE || up < EDGE || down > 1f || right - left < MIN_WIDTH) continue
            if (best == null || right - left > best.width) best = Pick(i, left, right, up, down)
        }
        return best
    }

    /**
     * Wall [wall] of [b] as [size] x [size] colours, row by row from its top:
     * across, from the wall's first corner to its second; [pixel] reads the
     * camera's picture at a place in it (0..1 across and down).
     */
    fun sample(b: Block, wall: Int, view: View, size: Int = SIZE, pixel: (Float, Float) -> Int): IntArray {
        val r = b.ring
        val j = (wall + 1) % (r.size / 2)
        val top = minOf(b.height, TOP_M)
        val out = IntArray(size * size)
        for (row in 0 until size) {
            val y = top * (1 - (row + 0.5f) / size)
            for (col in 0 until size) {
                val t = (col + 0.5f) / size
                val x = r[wall * 2] + (r[j * 2] - r[wall * 2]) * t
                val z = r[wall * 2 + 1] + (r[j * 2 + 1] - r[wall * 2 + 1]) * t
                out[row * size + col] = pixel(view.u(x, z), view.v(y, z)) or (0xFF shl 24)
            }
        }
        return out
    }

    /** As [sample], [TEXTURE] pixels square, and always from the wall's left to its right as one stands before it. */
    fun texture(b: Block, wall: Int, view: View, pixel: (Float, Float) -> Int): IntArray {
        val out = sample(b, wall, view, TEXTURE, pixel)
        val r = b.ring
        val j = (wall + 1) % (r.size / 2)
        if (view.u(r[wall * 2], r[wall * 2 + 1]) > view.u(r[j * 2], r[j * 2 + 1])) for (row in 0 until TEXTURE) out.reverse(row * TEXTURE, (row + 1) * TEXTURE)
        return out
    }

    /**
     * Whether another wall of [blocks] stands between the camera and part of wall [wall] of [b]: its photo would show
     * the neighbour's. Tried at five places along it.
     */
    fun hidden(b: Block, wall: Int, blocks: List<Block>): Boolean {
        val r = b.ring
        val next = (wall + 1) % (r.size / 2)
        return floatArrayOf(0.04f, 0.27f, 0.5f, 0.73f, 0.96f).any { t ->
            val x = r[wall * 2] + (r[next * 2] - r[wall * 2]) * t
            val z = r[wall * 2 + 1] + (r[next * 2 + 1] - r[wall * 2 + 1]) * t
            blocks.any { o ->
                val n = o.ring.size / 2
                (0 until n).any { i -> !(o === b && i == wall) && crosses(x, z, o.ring, i, (i + 1) % n) }
            }
        }
    }

    /** Whether the sight line from the camera to ([x], [z]) meets the wall from corner [i] to [j] of [ring] before it gets there. */
    private fun crosses(x: Float, z: Float, ring: List<Float>, i: Int, j: Int): Boolean {
        val ax = ring[i * 2]; val az = ring[i * 2 + 1]
        val dx = ring[j * 2] - ax; val dz = ring[j * 2 + 1] - az
        val q = x * dz - z * dx
        if (abs(q) < 1e-5f) return false
        val along = (ax * dz - az * dx) / q
        val on = (ax * z - az * x) / q
        return along > 0.02f && along < 0.985f && on > 0f && on < 1f
    }

    /** A photo in little, for telling two alike ([alike]): the mean colour of each square of a [GRID] x [GRID] grid, red, green, blue. */
    fun signature(pixels: IntArray, size: Int): ByteArray {
        val sums = IntArray(GRID * GRID * 3)
        val cell = size / GRID
        for (y in 0 until cell * GRID) for (x in 0 until cell * GRID) {
            val p = pixels[y * size + x]
            val i = (y / cell * GRID + x / cell) * 3
            sums[i] += p shr 16 and 255
            sums[i + 1] += p shr 8 and 255
            sums[i + 2] += p and 255
        }
        return ByteArray(sums.size) { (sums[it] / (cell * cell)).toByte() }
    }

    /** How alike two [signature]s are: 1 the same, 0 black against white. */
    fun alike(a: ByteArray, b: ByteArray): Float {
        var d = 0
        for (i in a.indices) d += abs((a[i].toInt() and 255) - (b[i].toInt() and 255))
        return 1f - d / (a.size * 255f)
    }

    const val GRID = 8

    /** Where a wall stands on the Earth: its middle, the way it faces (degrees from north), its width and the height its photo covers. */
    class Place(val lat: Double, val lon: Double, val facingDeg: Float, val widthM: Float, val heightM: Float)

    /** The [Place] of wall [wall] of [b], in a frame that starts at [originLat], [originLon] and heads [frameDeg]. */
    fun place(b: Block, wall: Int, originLat: Double, originLon: Double, frameDeg: Double): Place {
        val r = b.ring
        val n = r.size / 2
        val j = (wall + 1) % n
        var area = 0f
        for (i in 0 until n) {
            val k = (i + 1) % n
            area += r[i * 2] * r[k * 2 + 1] - r[k * 2] * r[i * 2 + 1]
        }
        val turn = if (area > 0) 1.0 else -1.0
        val dx = (r[j * 2] - r[wall * 2]).toDouble()
        val dz = (r[j * 2 + 1] - r[wall * 2 + 1]).toDouble()
        val a = frameDeg * PI / 180
        fun east(x: Double, z: Double) = x * cos(a) + z * sin(a)
        fun north(x: Double, z: Double) = z * cos(a) - x * sin(a)
        val x = (r[wall * 2] + r[j * 2]) / 2.0
        val z = (r[wall * 2 + 1] + r[j * 2 + 1]) / 2.0
        // Its outward side.
        val facing = atan2(east(dz * turn, -dx * turn), north(dz * turn, -dx * turn)) * 180 / PI
        return Place(
            originLat + north(x, z) / M_PER_DEG, originLon + east(x, z) / (M_PER_DEG * cos(originLat * PI / 180)),
            ((facing + 360) % 360).toFloat(), hypot(dx, dz).toFloat(), minOf(b.height, TOP_M)
        )
    }

    private const val M_PER_DEG = 111_320.0
}
