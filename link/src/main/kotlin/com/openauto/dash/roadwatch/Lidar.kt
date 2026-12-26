package com.openauto.dash.roadwatch

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * What stands beside the road, from France's laser survey (IGN LiDAR HD): its picture of the height above the ground
 * ([height], from the coloured map IGN draws of it, a tenth of the raw grid's weight) and its picture of what each
 * place is ([cls]) read into trees, needle trees, utility poles, hedges, garden walls and shrubs ([find]). The same
 * reading as tools/roadwatch-replay/lidar/lidar_scene.py, for one square of the map at a time.
 */
object Lidar {
    const val OTHER: Byte = 0
    const val LEAFY: Byte = 1
    const val BUILT: Byte = 2

    /**
     * The height in metres the survey's coloured height map (style hypso_mnh) gives a pixel ([argb]), or NaN where it
     * has none. Its ramp runs through knots at 0, 5, 10, 30, 60 and 100 m; read back within 0.35 m (0.1 m mostly).
     */
    fun height(argb: Int): Float {
        if (argb ushr 24 == 0) return Float.NaN
        val r = argb shr 16 and 0xFF; val g = argb shr 8 and 0xFF; val b = argb and 0xFF
        return when {
            r < 255 -> if (b < 127) (b - 61) / 13.2f else 5f + (r - 200) / 11f
            kotlin.math.abs(g - b) <= 2 && g < 255 && b > 0 -> 60f + g / 255f * 40f
            g == 255 && b == 255 -> 100f
            b > 0 || g >= 85 -> 10f + (255 - g) / 8.5f
            else -> 30f + (85 - g) * 30f / 85f
        }.coerceAtLeast(0f)
    }

    /** What a pixel of the survey's class map (style cartes-classes) is: [LEAFY], [BUILT] or [OTHER]. */
    fun cls(argb: Int): Byte {
        val r = argb shr 16 and 0xFF; val g = argb shr 8 and 0xFF; val b = argb and 0xFF
        fun near(cr: Int, cg: Int, cb: Int) = kotlin.math.abs(r - cr) + kotlin.math.abs(g - cg) + kotlin.math.abs(b - cb) < 30
        return when {
            argb ushr 24 == 0 -> OTHER
            near(70, 150, 60) || near(90, 110, 40) -> LEAFY
            near(180, 20, 20) -> BUILT
            else -> OTHER
        }
    }

    /** Cells a side of [roofs]' squares. */
    const val ROOF_BLOCK = 8

    /**
     * How tall the buildings stand, in half metres (0: none there, 255: 127 m or more), over squares of
     * [ROOF_BLOCK] cells a side, rows from the north: the height four fifths of a square's built cells are
     * under, so that a chimney or an aerial does not raise the house. [h] and [c] as [find]'s.
     */
    fun roofs(h: FloatArray, c: ByteArray, size: Int): ByteArray {
        val side = size / ROOF_BLOCK
        val built = ArrayList<Float>(ROOF_BLOCK * ROOF_BLOCK)
        return ByteArray(side * side) { i ->
            built.clear()
            for (dy in 0 until ROOF_BLOCK) for (dx in 0 until ROOF_BLOCK) {
                val cell = (i / side * ROOF_BLOCK + dy) * size + i % side * ROOF_BLOCK + dx
                if (c[cell] == BUILT && !h[cell].isNaN()) built += h[cell]
            }
            // A square the wall only brushes says nothing of the roof.
            if (built.size < ROOF_BLOCK) 0 else { built.sort(); (built[built.size * 4 / 5] * 2).toInt().coerceIn(1, 255).toByte() }
        }
    }

    /** Something found: its [kind] (one of [Props]'), where (metres east and north of the square's top left corner). */
    data class Found(val kind: String, val east: Float, val north: Float, val turnDeg: Float = 0f, val lenM: Float = 0f, val heightM: Float = 0f)

    /**
     * Trees, needle trees, poles, hedges, walls and shrubs in a square of [size] by [size] cells of [res] metres,
     * rows from the north: [h] the height of each cell above the ground (NaN: unknown), [c] what it is ([cls]).
     */
    fun find(h: FloatArray, c: ByteArray, size: Int, res: Float): List<Found> {
        val n = size * size
        fun hi(i: Int) = h[i].let { if (it.isNaN()) 0f else it }
        val out = ArrayList<Found>()
        fun east(col: Float) = (col + 0.5f) * res
        fun north(row: Float) = -(row + 0.5f) * res
        val used = BooleanArray(n)

        // Poles: tall and thin. A tree's crown covers tens of cells; a pole hits one or a few, its cells mostly read as
        // ground in the class map (too few of its points to outvote the ground beneath).
        for (part in parts(BooleanArray(n) { hi(it) > 3f }, size, maxCells = 7)) {
            if (part.size > 6) continue
            val top = part.maxBy { hi(it) }
            val leafy = part.count { c[it] == LEAFY } * 2 > part.size
            val built = part.count { c[it] == BUILT } * 2 > part.size
            if ((!leafy && !built) || (hi(top) >= 5f && part.size <= 3)) {
                out += Found(Props.UTILITY_POLE, east((top % size).toFloat()), north((top / size).toFloat()), heightM = max(hi(top), 7f))
                part.forEach { used[it] = true }
            }
        }

        // Hedges and walls: in 3 m squares, cells of a low band running one way. Squares of tall hedge too: a row of
        // leylandii is a hedge, not a row of trees, when it is under 3 m across.
        val b = (3f / res).toInt()
        val hedged = BooleanArray(n)
        for ((kind, cap) in listOf(Props.HEDGE to 4.5f, Props.WALL to 3.5f)) {
            for (r0 in 0 until size - b step b) for (c0 in 0 until size - b step b) {
                val cells = ArrayList<Int>()
                for (r in r0 until r0 + b) for (col in c0 until c0 + b) {
                    val i = r * size + col; val v = hi(i)
                    if (if (kind == Props.HEDGE) c[i] == LEAFY && v > 0.6f && !used[i] else c[i] == BUILT && v > 0.6f && v < 3.5f) cells += i
                }
                if (cells.size < b) continue
                val hs = cells.map { hi(it) }.sorted()
                val p90 = hs[((hs.size - 1) * 0.9f).toInt()]
                if (kind == Props.HEDGE && p90 > cap) continue
                val es = cells.map { (it % size) * res }; val ns = cells.map { -(it / size) * res }
                val me = es.average().toFloat(); val mn = ns.average().toFloat()
                var see = 0f; var snn = 0f; var sen = 0f
                for (k in cells.indices) { val de = es[k] - me; val dn = ns[k] - mn; see += de * de; snn += dn * dn; sen += de * dn }
                val m = (cells.size - 1).coerceAtLeast(1)
                see /= m; snn /= m; sen /= m
                // The spread along the run and across it (the two eigenvalues), and the way it runs.
                val mid = (see + snn) / 2; val d = sqrt(((see - snn) / 2).let { it * it } + sen * sen)
                val big = mid + d; val small = max(mid - d, 0f)
                // Long one way, thin the other: under 2.8 m across (four standard deviations).
                if (big < 2.5f * max(small, 0.01f) || 4 * sqrt(small) > 2.8f) continue
                val run = 0.5f * atan2(2 * sen, see - snn)
                val ue = cos(run); val un = kotlin.math.sin(run)
                val proj = cells.indices.map { es[it] * ue + ns[it] * un }
                val length = proj.max() - proj.min() + res
                val runDeg = Math.toDegrees(atan2(ue.toDouble(), un.toDouble())).toFloat()
                out += Found(kind, me + res / 2, mn - res / 2, runDeg - 90f, length, p90)
                if (kind == Props.HEDGE) cells.forEach { hedged[it] = true }
            }
        }

        // Trees: the tops of what is leafy and over 3.5 m, not already a hedge; each crown the cells nearest its top.
        val crown = BooleanArray(n) { c[it] == LEAFY && hi(it) > 2.5f && !hedged[it] && !used[it] }
        val half = 3
        val tops = (0 until n).filter { i ->
            if (!crown[i] || hi(i) <= 3.5f) return@filter false
            val r = i / size; val col = i % size
            for (dr in -half..half) for (dc in -half..half) {
                val rr = r + dr; val cc = col + dc
                if (rr in 0 until size && cc in 0 until size && crown[rr * size + cc] && hi(rr * size + cc) > hi(i)) return@filter false
            }
            true
        }.sortedByDescending { hi(it) }
        val kept = ArrayList<Int>()
        for (t in tops) {
            val reach = max(2f, 0.22f * hi(t)) / res
            if (kept.all { k -> sq((k / size - t / size).toFloat()) + sq((k % size - t % size).toFloat()) > reach * reach }) kept += t
        }
        if (kept.isNotEmpty()) {
            // Each crown cell to its nearest top, looked for as far as the tallest crown reaches.
            val best = FloatArray(n) { Float.MAX_VALUE }; val own = IntArray(n) { -1 }
            val far = (0.6f * hi(kept[0]) / res).toInt() + 1
            kept.forEachIndexed { k, t ->
                val tr = t / size; val tc = t % size
                for (r in max(0, tr - far)..min(size - 1, tr + far)) for (col in max(0, tc - far)..min(size - 1, tc + far)) {
                    val i = r * size + col
                    if (!crown[i]) continue
                    val d = sq((r - tr).toFloat()) + sq((col - tc).toFloat())
                    if (d < best[i]) { best[i] = d; own[i] = k }
                }
            }
            val area = FloatArray(kept.size)
            for (i in 0 until n) {
                val k = own[i]
                if (k >= 0 && sqrt(best[i]) * res < 0.6f * hi(kept[k])) area[k] += res * res
            }
            kept.forEachIndexed { k, t ->
                val th = hi(t)
                val e = east((t % size).toFloat()); val no = north((t / size).toFloat())
                // A "crown" of a few cells, 5 m up or more, is a pole wearing ivy or a lamp: no tree is that thin.
                if (area[k] < 2.6f && th >= 5f) { out += Found(Props.UTILITY_POLE, e, no, heightM = max(th, 7f)); return@forEachIndexed }
                val rad = max(sqrt(area[k] / Math.PI.toFloat()), 1f)
                // Needle trees stand slim: a crown under a fifth of the height across its half.
                out += Found(if (th > 6f && rad / th < 0.2f) Props.CONIFER else Props.TREE, e, no, lenM = 2 * rad, heightM = th)
            }
        }

        // A hedge or wall one height along its run, and its stretches overlapping: the median of its neighbours within 5 m.
        for (kind in listOf(Props.HEDGE, Props.WALL)) {
            val idx = out.indices.filter { out[it].kind == kind }
            val heights = idx.map { out[it].heightM }
            for (j in idx) {
                val o = out[j]
                val near = idx.indices.filter { sq(out[idx[it]].east - o.east) + sq(out[idx[it]].north - o.north) < 25f }.map { heights[it] }.sorted()
                out[j] = o.copy(lenM = o.lenM + 0.6f, heightM = median(near))
            }
        }

        // Low leafy blobs left: shrubs.
        for (part in parts(BooleanArray(n) { c[it] == LEAFY && hi(it) > 1f && hi(it) <= 2.5f && !hedged[it] && !used[it] }, size, maxCells = 41)) {
            if (part.size < 6 || part.size > 40) continue
            out += Found(Props.SHRUB, east(part.map { it % size }.average().toFloat()), north(part.map { it / size }.average().toFloat()))
        }
        return out
    }

    private fun sq(v: Float) = v * v

    private fun median(sorted: List<Float>): Float = if (sorted.isEmpty()) 0f else if (sorted.size % 2 == 1) sorted[sorted.size / 2]
        else (sorted[sorted.size / 2 - 1] + sorted[sorted.size / 2]) / 2

    /** The connected parts of [mask] (8 neighbours), each as its cells; one past [maxCells] cells is cut short there. */
    private fun parts(mask: BooleanArray, size: Int, maxCells: Int): List<IntArray> {
        val seen = BooleanArray(mask.size)
        val out = ArrayList<IntArray>()
        val stack = IntArray(mask.size)
        for (s in mask.indices) {
            if (!mask[s] || seen[s]) continue
            val cells = ArrayList<Int>()
            var top = 0; stack[top++] = s; seen[s] = true
            while (top > 0) {
                val i = stack[--top]
                if (cells.size < maxCells) cells += i
                val r = i / size; val col = i % size
                for (dr in -1..1) for (dc in -1..1) {
                    val rr = r + dr; val cc = col + dc
                    if (rr !in 0 until size || cc !in 0 until size) continue
                    val j = rr * size + cc
                    if (mask[j] && !seen[j]) { seen[j] = true; stack[top++] = j }
                }
            }
            // Cut short: too big to be what is looked for, but still one part, all its cells seen.
            out += if (cells.size >= maxCells) IntArray(maxCells) else cells.toIntArray()
        }
        return out
    }
}
