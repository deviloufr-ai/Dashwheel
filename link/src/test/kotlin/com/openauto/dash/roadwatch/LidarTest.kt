package com.openauto.dash.roadwatch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

class LidarTest {
    @Test
    fun theColouredHeightMapReadsBackToMetres() {
        fun rgb(r: Int, g: Int, b: Int) = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        // Pixels of IGN's map against the survey's own heights at the same place.
        assertEquals(0.38f, Lidar.height(rgb(151, 255, 66)), 0.1f)
        assertEquals(7.14f, Lidar.height(rgb(223, 255, 127)), 0.1f)
        assertEquals(19.85f, Lidar.height(rgb(255, 171, 64)), 0.1f)
        assertEquals(40f, Lidar.height(rgb(255, 56, 0)), 0.3f)
        assertEquals(70f, Lidar.height(rgb(255, 63, 63)), 0.2f)
        assertTrue(Lidar.height(0).isNaN())
        assertEquals(Lidar.LEAFY, Lidar.cls(rgb(70, 150, 60)))
        assertEquals(Lidar.BUILT, Lidar.cls(rgb(180, 20, 20)))
        assertEquals(Lidar.OTHER, Lidar.cls(rgb(207, 150, 70)))
    }

    @Test
    fun aHouseIsAsTallAsMostOfItsRoofNotItsChimney() {
        val size = 32
        val h = FloatArray(size * size); val c = ByteArray(size * size)
        // A 6 m house over the first square, a 9 m chimney on it; a wall brushing the next; grass beyond.
        for (y in 0 until 8) for (x in 0 until 8) { h[y * size + x] = 6f; c[y * size + x] = Lidar.BUILT }
        h[3 * size + 3] = 9f
        for (y in 0 until 3) { h[y * size + 8] = 6f; c[y * size + 8] = Lidar.BUILT }
        h[20 * size + 20] = 12f
        val roofs = Lidar.roofs(h, c, size)
        assertEquals(16, roofs.size)
        assertEquals(12, roofs[0].toInt())
        assertEquals(0, roofs[1].toInt())
        assertEquals(0, roofs[10].toInt())
    }

    @Test
    fun aSquareOfSurveyReadsAsAPoleATreeANeedleTreeAndAHedge() {
        val size = 200; val res = 0.5f
        val h = FloatArray(size * size); val c = ByteArray(size * size)
        fun at(e: Float, n: Float) = (-n / res).toInt() * size + (e / res).toInt()
        // A 9 m pole at (20, -20): one cell, read as ground.
        h[at(20f, -20f)] = 9f
        // A 14 m tree at (50, -50), a crown 8 m across, highest in the middle.
        // A 18 m needle tree at (80, -50), 4 m across.
        for ((e0, n0, top, r) in listOf(listOf(50f, -50f, 14f, 4f), listOf(80f, -50f, 18f, 2f))) {
            for (i in h.indices) {
                val e = (i % size + 0.5f) * res; val n = -(i / size + 0.5f) * res
                val d = hypot(e - e0, n - n0)
                if (d < r) { h[i] = top - d * 0.5f; c[i] = Lidar.LEAFY }
            }
        }
        // A 2 m hedge, a metre thick, running east along n = -80 from e = 10 to 60.
        for (i in h.indices) {
            val e = (i % size + 0.5f) * res; val n = -(i / size + 0.5f) * res
            if (e in 10f..60f && n in -80.5f..-79.5f) { h[i] = 2f; c[i] = Lidar.LEAFY }
        }
        val found = Lidar.find(h, c, size, res)
        fun one(kind: String, e: Float, n: Float) = found.filter { it.kind == kind && hypot(it.east - e, it.north - n) < 1.5f }
        assertEquals(9f, one(Props.UTILITY_POLE, 20f, -20f).single().heightM, 0.01f)
        val tree = one(Props.TREE, 50f, -50f).single()
        assertEquals(14f, tree.heightM, 0.3f)
        assertEquals(8f, tree.lenM, 1f)
        assertEquals(18f, one(Props.CONIFER, 80f, -50f).single().heightM, 0.3f)
        val hedges = found.filter { it.kind == Props.HEDGE }
        assertTrue(hedges.size >= 10)
        assertTrue(hedges.all { it.north in -81f..-79f && kotlin.math.abs(it.heightM - 2f) < 0.01f })
        // It runs east: facing north or south.
        assertTrue(hedges.all { kotlin.math.abs(kotlin.math.abs(it.turnDeg) % 180f) < 5f || kotlin.math.abs(kotlin.math.abs(it.turnDeg) % 180f - 180f) < 5f })
        assertEquals(found.size, 1 + 1 + 1 + hedges.size)
    }
}
