package com.openauto.dash

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Test

class GridDeltaTest {
    @Test fun leftToRightKeepsTheFingersMove() =
        assertEquals(Offset(12f, -5f), gridDelta(Offset(12f, -5f), rtl = false))

    /** The grid is mirrored in Persian: a finger going right goes towards column 0. */
    @Test fun rightToLeftTurnsOnlyTheColumnsRound() =
        assertEquals(Offset(-12f, -5f), gridDelta(Offset(12f, -5f), rtl = true))
}
