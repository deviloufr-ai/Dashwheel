package com.openauto.dash.roadwatch

/**
 * The phone's zoom lens beside its main one, for Road watch's far look: its picture is the middle of the main
 * camera's, [share] of its width and height (0.45 on a Galaxy S25 with the main lens zoomed 1.3, the two on one centre), so a far
 * vehicle is that much bigger in it. Places in either picture are fractions of it.
 */
object ZoomLens {
    /**
     * One frame's vehicles from its two looks: all the far look found (its picture has more of each far vehicle), and
     * of the main look's those the far look did not find too. The far look leaves out what its edges cut, so a near
     * vehicle comes from the main look whole.
     */
    fun merge(main: List<Detection>, far: List<Detection>): List<Detection> =
        far + main.filter { m -> far.none { f -> overlap(m.box, f.box) > SAME || m.box.near(f.box) } }

    /** Shared area over both boxes' (over the smaller one's alone, a far car seen inside a near car's box would take the near car away). */
    private fun overlap(a: Box, b: Box): Float {
        val w = minOf(a.right, b.right) - maxOf(a.left, b.left)
        val h = minOf(a.bottom, b.bottom) - maxOf(a.top, b.top)
        if (w <= 0f || h <= 0f) return 0f
        val union = (a.right - a.left) * (a.bottom - a.top) + (b.right - b.left) * (b.bottom - b.top) - w * h
        return if (union > 0f) w * h / union else 0f
    }

    /** A main look's box overlapping a far look's this much is that vehicle's. */
    const val SAME = 0.4f

    /** Where the main picture's [horizonY] lies in the zoom lens's; null when too near its edge for a look around it. */
    fun horizon(horizonY: Float, share: Float): Float? = (0.5f + (horizonY - 0.5f) / share).takeIf { share > 0f && it in 0.15f..0.85f }

    /** A box found in the zoom lens's picture, in the main one. */
    fun toMain(box: Box, share: Float): Box =
        Box(0.5f + (box.left - 0.5f) * share, 0.5f + (box.top - 0.5f) * share, 0.5f + (box.right - 0.5f) * share, 0.5f + (box.bottom - 0.5f) * share)
}
