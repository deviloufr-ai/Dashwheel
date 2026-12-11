package com.openauto.dash.roadwatch

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * The 3D road painted in depth (experimental, the "3D" style): [RoadPainter]'s shapes ([RoadPainter.paint] with
 * `solid`) into a picture of pixels, each pixel the nearest surface there, a rounded body lit pixel by pixel from the
 * way it faces (soft shading, a gleam). The flat style paints the same shapes whole, the farthest first, each face one
 * colour.
 */
// shortcut: painted on the processor, so the picture is kept small (see the screens) and upgrade to the graphics chip once it can be tried on a phone and a head unit.
class RoadRaster(val w: Int, val h: Int) {
    val pixels = IntArray(w * h)
    /** One over how far the nearest surface painted at each pixel is; 0 where none is. */
    private val near = FloatArray(w * h)

    fun render(shapes: List<RoadShape>): IntArray {
        near.fill(0f)
        pixels.fill(0)
        for (s in shapes) when (s) {
            is RoadShape.Poly -> poly(s)
            is RoadShape.Disc -> disc(s)
            else -> Unit
        }
        return pixels
    }

    private fun put(i: Int, argb: Int, inv: Float) {
        // (A little nearer than what is there counts as on it: a line on the road, a lamp on a tail.)
        if (inv > 0f && inv < near[i] * BEHIND) return
        val a = argb ushr 24
        if (a >= 250) {
            pixels[i] = argb or (0xFF shl 24)
            if (inv > near[i]) near[i] = inv
        } else if (a > 0) {
            val o = pixels[i]
            val k = a / 255f
            val r = ((argb shr 16 and 255) * k + (o shr 16 and 255) * (1 - k)).toInt()
            val g = ((argb shr 8 and 255) * k + (o shr 8 and 255) * (1 - k)).toInt()
            val b = ((argb and 255) * k + (o and 255) * (1 - k)).toInt()
            pixels[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
    }

    private fun poly(s: RoadShape.Poly) {
        val p = s.points
        val n = p.size / 2
        if (n < 3) return
        var top = p[1]
        var bottom = p[1]
        for (i in 1 until n) { top = min(top, p[i * 2 + 1]); bottom = max(bottom, p[i * 2 + 1]) }
        val span = (bottom - top).coerceAtLeast(1e-3f)
        val two = s.argb != s.argbBelow
        val clear = s.argb ushr 24 < 250 || s.argbBelow ushr 24 < 250
        for (t in 1 until n - 1) {
            val ax = p[0]; val ay = p[1]
            val bx = p[t * 2]; val by = p[t * 2 + 1]
            val cx = p[t * 2 + 2]; val cy = p[t * 2 + 3]
            val area = (bx - ax) * (cy - ay) - (cx - ax) * (by - ay)
            if (area == 0f) continue
            val x0 = max(0, min(ax, min(bx, cx)).toInt()); val x1 = min(w - 1, max(ax, max(bx, cx)).toInt() + 1)
            val y0 = max(0, min(ay, min(by, cy)).toInt()); val y1 = min(h - 1, max(ay, max(by, cy)).toInt() + 1)
            if (x0 > x1 || y0 > y1) continue
            val d = s.depth
            val ia = if (d == null) 0f else 1f / d[0].coerceAtLeast(0.01f)
            val ib = if (d == null) 0f else 1f / d[t].coerceAtLeast(0.01f)
            val ic = if (d == null) 0f else 1f / d[t + 1].coerceAtLeast(0.01f)
            val nm = s.normals
            // Each share along a row is a start and a step: where one falls under what counts as inside, the row's
            // pixels beyond are not looked at. (A long thin triangle fills little of the box around it: looking at every
            // pixel of the box was nine tenths of the painting.)
            val least = (if (clear) 0f else -EDGE) - SLACK
            val stepB = (cy - ay) / area
            val stepC = -(by - ay) / area
            val stepA = -(stepB + stepC)
            val perArea = 1f / area
            val dcy = cy - ay
            val dby = by - ay
            for (y in y0..y1) {
                val fy = y + 0.5f
                val startB = (-ax * (cy - ay) - (cx - ax) * (fy - ay)) / area
                val startC = ((bx - ax) * (fy - ay) + ax * (by - ay)) / area
                var from = x0
                var to = x1
                for (k in 0..2) {
                    val start = if (k == 0) startB else if (k == 1) startC else 1f - startB - startC
                    val step = if (k == 0) stepB else if (k == 1) stepC else stepA
                    if (step == 0f) { if (start < least) to = from - 1 }
                    else {
                        // The pixel whose middle is where the share is [least], and one more for the rounding.
                        val at = (least - start) / step - 0.5f
                        if (step > 0f) { if (at > from) from = if (at > to + 2f) to + 1 else at.toInt() - 1 }
                        else if (at < to) to = if (at < from - 2f) from - 1 else at.toInt() + 2
                    }
                }
                from = max(from, x0)
                to = min(to, x1)
                if (from > to) continue
                val rowB = (cx - ax) * (fy - ay)
                val rowC = (bx - ax) * (fy - ay)
                val col = if (two) blend(s.argb, s.argbBelow, ((fy - top) / span).coerceIn(0f, 1f)) else s.argb
                for (x in from..to) {
                    val fx = x + 0.5f
                    // Where in the triangle: its three corners' shares.
                    val wb = ((fx - ax) * dcy - rowB) * perArea
                    val wc = (rowC - (fx - ax) * dby) * perArea
                    val wa = 1f - wb - wc
                    // (A see-through shape's triangles must not overlap, or the seam between two shows twice as strong.)
                    if (if (clear) wa < 0f || wb < 0f || wc <= 0f else wa < -EDGE || wb < -EDGE || wc < -EDGE) continue
                    val inv = wa * ia + wb * ib + wc * ic
                    val i = y * w + x
                    if (nm == null) put(i, col, inv)
                    // Behind what is painted there, it is not lit either: the gleam's power is the costly part of a pixel.
                    else if (!(inv > 0f && inv < near[i] * BEHIND)) put(i, lit(col, wa * nm[0] + wb * nm[t * 3] + wc * nm[t * 3 + 3], wa * nm[1] + wb * nm[t * 3 + 1] + wc * nm[t * 3 + 4], wa * nm[2] + wb * nm[t * 3 + 2] + wc * nm[t * 3 + 5], s.gloss), inv)
                }
            }
        }
    }

    /** [argb] on a surface facing ([nx], [ny], [nz]), lit from above and behind the eye, with a gleam where it mirrors the sky's light. */
    private fun lit(argb: Int, nx: Float, ny: Float, nz: Float, gloss: Float): Int {
        val len = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-6f)
        val x = nx / len; val y = ny / len; val z = nz / len
        val diffuse = max(x * LX + y * LY + z * LZ, 0f)
        // The sky lights what faces up, the road what faces down a little.
        val sky = 0.5f + 0.5f * y
        val shade = 0.36f + 0.16f * sky + 0.5f * diffuse
        val gleam = if (gloss == 0f) 0f else gloss * max(x * HX + y * HY + z * HZ, 0f).pow(if (gloss > 0.9f) 60f else 24f) * (if (gloss > 0.9f) 0.75f else 0.4f)
        val r = min(255f, (argb shr 16 and 255) * shade + 255f * gleam).toInt()
        val g = min(255f, (argb shr 8 and 255) * shade + 255f * gleam).toInt()
        val b = min(255f, (argb and 255) * shade + 255f * gleam).toInt()
        return (argb and (0xFF shl 24)) or (r shl 16) or (g shl 8) or b
    }

    private fun disc(s: RoadShape.Disc) {
        val inv = if (s.depth > 0f) 1f / s.depth else 0f
        val r = s.r
        val outer = r + if (s.ringArgb != 0) s.ringWidth / 2 else 0f
        val x0 = max(0, (s.x - outer).toInt()); val x1 = min(w - 1, (s.x + outer).toInt() + 1)
        val y0 = max(0, (s.y - outer).toInt()); val y1 = min(h - 1, (s.y + outer).toInt() + 1)
        for (y in y0..y1) for (x in x0..x1) {
            val dx = x + 0.5f - s.x; val dy = y + 0.5f - s.y
            val q = sqrt(dx * dx + dy * dy)
            if (s.ringArgb != 0 && q in r - s.ringWidth / 2..r + s.ringWidth / 2) put(y * w + x, s.ringArgb, inv)
            else if (q <= r && s.argb ushr 24 != 0) put(y * w + x, s.argb, inv)
        }
    }

    private fun blend(a: Int, b: Int, t: Float): Int {
        fun ch(shift: Int) = (((a ushr shift and 255) * (1 - t) + (b ushr shift and 255) * t).toInt() and 255) shl shift
        return ch(24) or ch(16) or ch(8) or ch(0)
    }

    private companion object {
        /** Whence the light comes, and halfway between it and the eye (where a surface gleams): unit vectors. */
        const val LX = -0.3f
        const val LY = 0.82f
        const val LZ = -0.49f
        const val HX = -0.17f
        const val HY = 0.66f
        const val HZ = -0.73f
        /** What is this share as near as the surface already painted is still on it. */
        const val BEHIND = 0.985f
        /** A pixel this far outside a triangle's edge is still its own: no hairline between two faces. */
        const val EDGE = 0.02f
        /** A share this much under what counts as inside is surely outside, whatever the rounding. */
        const val SLACK = 1e-3f
    }
}
