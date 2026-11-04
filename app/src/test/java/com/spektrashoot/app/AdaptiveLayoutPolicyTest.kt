package com.spektrashoot.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.spektrashoot.app.ui.AdaptiveLayoutPolicy

/**
 * M5 Adaptive UI truth table.
 *
 * Pure-Kotlin mirror of the width thresholds used by DarkroomScreen
 * (BoxWithConstraints.maxWidth >= 600.dp) and the padding decisions in
 * CameraScreen (WindowWidthSizeClass / WindowHeightSizeClass). Keeping this
 * logic JVM-testable means a future refactor cannot silently break the
 * tablet / landscape path without a failing test.
 */
class AdaptiveLayoutPolicyTest {

    // 600.dp is Material3's Medium breakpoint; Compact phones are < 600.
    @Test
    fun `phone width stays stacked`() {
        assertFalse(AdaptiveLayoutPolicy.isSideBySide(360f))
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
        // A 640dp-wide landscape phone has a short height but enough width
        // for the panes; height is handled by verticalPadding, not the split.
        assertTrue(AdaptiveLayoutPolicy.isSideBySide(640f))
    }

    @Test
    fun `horizontal padding scales with width class`() {
        assertEquals(12, AdaptiveLayoutPolicy.horizontalPaddingDp(compact = true, expanded = false))
        assertEquals(20, AdaptiveLayoutPolicy.horizontalPaddingDp(compact = false, expanded = false))
        assertEquals(28, AdaptiveLayoutPolicy.horizontalPaddingDp(compact = false, expanded = true))
    }

    @Test
    fun `compact height always wins for vertical padding`() {
        // Landscape / short window keeps only 2dp so the viewfinder stays tall.
        assertEquals(2, AdaptiveLayoutPolicy.verticalPaddingDp(compactHeight = true, compactWidth = true))
        assertEquals(2, AdaptiveLayoutPolicy.verticalPaddingDp(compactHeight = true, compactWidth = false))
        assertEquals(4, AdaptiveLayoutPolicy.verticalPaddingDp(compactHeight = false, compactWidth = true))
        assertEquals(8, AdaptiveLayoutPolicy.verticalPaddingDp(compactHeight = false, compactWidth = false))
    }

    @Test
    fun `side by side split weights sum to one`() {
        val (preview, controls) = AdaptiveLayoutPolicy.sideBySideWeights()
        assertEquals(1f, preview + controls, 0.0001f)
        assertTrue(preview > controls) // preview gets the larger share
    }
}
