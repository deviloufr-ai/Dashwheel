package com.openauto.dash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** #232: a hosted widget is told the size of its tile, in dp. */
class SystemWidgetSizeTest {

    @Test
    fun theLaidOutSizeIsGivenInDp() {
        assertEquals(Pair(300, 150), widgetSizeDp(600, 300, 2f))
        assertEquals(Pair(267, 133), widgetSizeDp(400, 200, 1.5f))
        assertEquals(Pair(400, 200), widgetSizeDp(400, 200, 1f))
    }

    @Test
    fun noSizeBeforeTheViewIsLaidOut() {
        assertNull(widgetSizeDp(0, 200, 2f))
        assertNull(widgetSizeDp(300, 0, 2f))
        assertNull(widgetSizeDp(300, 200, 0f))
    }
}
