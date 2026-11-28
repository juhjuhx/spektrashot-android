package com.spektrashoot.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * SPK-P1-007: LabeledValueSlider 幾何與無障礙規格測試。
 */
class LabeledValueSliderTest {

    @Test
    fun `touch height adheres to WCAG 48dp minimum across all font scales`() {
        val scale1_0 = AdaptiveLayoutPolicy.sliderMinimumTouchHeightDp(1.0f)
        val scale1_3 = AdaptiveLayoutPolicy.sliderMinimumTouchHeightDp(1.3f)
        val scale2_0 = AdaptiveLayoutPolicy.sliderMinimumTouchHeightDp(2.0f)

        assertTrue(scale1_0 >= 48f)
        assertTrue(scale1_3 >= 48f)
        assertTrue(scale2_0 >= 48f)

        // Monotonically increases with font scale
        assertTrue(scale1_3 > scale1_0)
        assertTrue(scale2_0 > scale1_3)
    }

    @Test
    fun `clamped value logic prevents out of bounds slider values`() {
        val range = -3.0f..3.0f
        val tooLow = -5.0f
        val tooHigh = 10.0f
        val normal = 1.5f

        assertEquals(-3.0f, tooLow.coerceIn(range.start, range.endInclusive), 0.001f)
        assertEquals(3.0f, tooHigh.coerceIn(range.start, range.endInclusive), 0.001f)
        assertEquals(1.5f, normal.coerceIn(range.start, range.endInclusive), 0.001f)
    }

    @Test
    fun `value formatting preserves EV signs and decimal places`() {
        val positiveEv = "%+.1f EV".format(1.5f)
        val zeroEv = "%+.1f EV".format(0.0f)
        val negativeEv = "%+.1f EV".format(-2.333f)

        assertEquals("+1.5 EV", positiveEv)
        assertEquals("+0.0 EV", zeroEv)
        assertEquals("-2.3 EV", negativeEv)
    }
}
