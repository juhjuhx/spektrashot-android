package com.spektrashoot.app.ui.state

import org.junit.Assert.*
import org.junit.Test

class FilmBodyControlsTest {
    private val wheel = EvState(lowerIndex = -3, upperIndex = 6, step = 1f / 3f)

    @Test fun dragAndButtonsShareHardwareStops() {
        assertEquals(-1f, wheel.offsetForStop(-20f))
        assertEquals(-1f / 3f, wheel.offsetForStop(-0.8f))
        assertEquals(1f, wheel.offsetForStop(3.2f))
        assertEquals(2f, wheel.offsetForStop(7f))
        assertEquals(0, wheel.confirmedIndex)
    }

    @Test fun invalidMetadataCannotRequestExposure() {
        assertNull(EvState().offsetForStop(1f))
        assertNull(wheel.copy(lowerIndex = 7).offsetForStop(0f))
        assertNull(wheel.copy(step = Float.NaN).offsetForStop(0f))
        assertNull(wheel.copy(step = 0f).offsetForStop(0f))
        assertNull(wheel.offsetForStop(Float.POSITIVE_INFINITY))
    }

    @Test fun rotationAndStockFallback() {
        for (ratio in listOf(1f, 1.5f, 4f / 3f, 16f / 9f)) {
            assertEquals(ratio, finderRatio(ratio, false), 0.0001f)
            assertEquals(1f, finderRatio(ratio, true) * ratio, 0.0001f)
        }
        assertEquals(0.75f, finderRatio(null, true), 0.0001f)
    }
}
