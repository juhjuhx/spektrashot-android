package com.spektrashoot.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.spektrashoot.app.ui.AdaptiveLayoutPolicy

/**
 * Material 3 Adaptive UI truth table across widths (320, 360, 393, 411, 600, 840 dp),
 * heights (480, 640, 800, 900 dp), and font scales (1.0, 1.3, 2.0).
 */
class AdaptiveLayoutPolicyTest {

    @Test
    fun `phone width stays stacked`() {
        assertFalse(AdaptiveLayoutPolicy.isSideBySide(320f))
        assertFalse(AdaptiveLayoutPolicy.isSideBySide(360f))
        assertFalse(AdaptiveLayoutPolicy.isSideBySide(393f))
        assertFalse(AdaptiveLayoutPolicy.isSideBySide(411f))
        assertFalse(AdaptiveLayoutPolicy.isSideBySide(599f))
    }

    @Test
    fun `exactly 600dp switches to side by side`() {
        assertTrue(AdaptiveLayoutPolicy.isSideBySide(600f))
    }

    @Test
    fun `tablet unfolded and foldable widths are side by side`() {
        assertTrue(AdaptiveLayoutPolicy.isSideBySide(840f))
        assertTrue(AdaptiveLayoutPolicy.isSideBySide(1280f))
        assertTrue(AdaptiveLayoutPolicy.isSideBySide(2560f))
    }

    @Test
    fun `landscape phone 640dp is side by side`() {
        assertTrue(AdaptiveLayoutPolicy.isSideBySide(640f))
    }

    @Test
    fun `determineLayoutMode maps phone and tablet dimensions properly`() {
        // Compact short: short height phone (e.g. landscape or small screen)
        assertEquals(
            AdaptiveLayoutPolicy.CameraLayoutMode.COMPACT_SHORT,
            AdaptiveLayoutPolicy.determineLayoutMode(360f, 480f)
        )
        assertEquals(
            AdaptiveLayoutPolicy.CameraLayoutMode.COMPACT_SHORT,
            AdaptiveLayoutPolicy.determineLayoutMode(393f, 600f)
        )

        // Compact tall: standard modern phone portrait
        assertEquals(
            AdaptiveLayoutPolicy.CameraLayoutMode.COMPACT_TALL,
            AdaptiveLayoutPolicy.determineLayoutMode(360f, 800f)
        )
        assertEquals(
            AdaptiveLayoutPolicy.CameraLayoutMode.COMPACT_TALL,
            AdaptiveLayoutPolicy.determineLayoutMode(393f, 852f)
        )
        assertEquals(
            AdaptiveLayoutPolicy.CameraLayoutMode.COMPACT_TALL,
            AdaptiveLayoutPolicy.determineLayoutMode(411f, 915f)
        )

        // Medium expanded: tablet or landscape unfolded
        assertEquals(
            AdaptiveLayoutPolicy.CameraLayoutMode.MEDIUM_EXPANDED,
            AdaptiveLayoutPolicy.determineLayoutMode(600f, 900f)
        )
        assertEquals(
            AdaptiveLayoutPolicy.CameraLayoutMode.MEDIUM_EXPANDED,
            AdaptiveLayoutPolicy.determineLayoutMode(840f, 1200f)
        )
    }

    @Test
    fun `secondary controls collapse in short height or high font scale`() {
        // Standard phone normal font -> don't force collapse
        assertFalse(AdaptiveLayoutPolicy.shouldCollapseSecondaryControls(393f, 800f, 1.0f))

        // Short screen phone -> collapse to avoid squeezing viewfinder
        assertTrue(AdaptiveLayoutPolicy.shouldCollapseSecondaryControls(393f, 600f, 1.0f))

        // Large accessibility font scale (1.3, 2.0) -> collapse to avoid label overlaps
        assertTrue(AdaptiveLayoutPolicy.shouldCollapseSecondaryControls(393f, 800f, 1.3f))
        assertTrue(AdaptiveLayoutPolicy.shouldCollapseSecondaryControls(393f, 800f, 2.0f))

        // Tablets have ample width and two columns -> no need to collapse secondary controls
        assertFalse(AdaptiveLayoutPolicy.shouldCollapseSecondaryControls(840f, 1200f, 1.3f))
    }

    @Test
    fun `slider touch height respects accessibility at least 48dp`() {
        assertTrue(AdaptiveLayoutPolicy.sliderMinimumTouchHeightDp(1.0f) >= 48f)
        assertEquals(48f, AdaptiveLayoutPolicy.sliderMinimumTouchHeightDp(1.0f), 0.001f)
        assertEquals(52f, AdaptiveLayoutPolicy.sliderMinimumTouchHeightDp(1.3f), 0.001f)
        assertEquals(64f, AdaptiveLayoutPolicy.sliderMinimumTouchHeightDp(2.0f), 0.001f)
    }

    @Test
    fun `horizontal padding scales with width class`() {
        assertEquals(12, AdaptiveLayoutPolicy.horizontalPaddingDp(compact = true, expanded = false))
        assertEquals(20, AdaptiveLayoutPolicy.horizontalPaddingDp(compact = false, expanded = false))
        assertEquals(28, AdaptiveLayoutPolicy.horizontalPaddingDp(compact = false, expanded = true))
    }

    @Test
    fun `compact height always wins for vertical padding`() {
        assertEquals(2, AdaptiveLayoutPolicy.verticalPaddingDp(compactHeight = true, compactWidth = true))
        assertEquals(2, AdaptiveLayoutPolicy.verticalPaddingDp(compactHeight = true, compactWidth = false))
        assertEquals(4, AdaptiveLayoutPolicy.verticalPaddingDp(compactHeight = false, compactWidth = true))
        assertEquals(8, AdaptiveLayoutPolicy.verticalPaddingDp(compactHeight = false, compactWidth = false))
    }

    @Test
    fun `side by side split weights sum to one`() {
        val (preview, controls) = AdaptiveLayoutPolicy.sideBySideWeights()
        assertEquals(1f, preview + controls, 0.0001f)
        assertTrue(preview > controls)
    }

    @Test
    fun `darkroom panel max height ratio gives enough room for preview across heights`() {
        assertEquals(0.70f, AdaptiveLayoutPolicy.darkroomPanelMaxHeightRatio(480f), 0.001f)
        assertEquals(0.55f, AdaptiveLayoutPolicy.darkroomPanelMaxHeightRatio(640f), 0.001f)
        assertEquals(0.45f, AdaptiveLayoutPolicy.darkroomPanelMaxHeightRatio(900f), 0.001f)
    }
}
