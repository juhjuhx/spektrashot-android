package com.spektrashoot.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R9.9-A — 完整響應式矩陣：320/360/393/411/600/840dp × 字級 × 方向。
 *
 * 這是 AdaptiveLayoutPolicy 的決策真值表測試（純 Kotlin，JVM 可跑），
 * 確保 CameraScreen / DarkroomScreen 在常見裝置寬度、大字級與直/橫向
 * 下的收合、權重、觸控目標與面板比例決策不會被重構悄悄改壞。
 * 真正的 screenshot / 操作測試需 instrumentation + 實機（DEVICE_PENDING）。
 */
class ResponsiveLayoutMatrixTest {

    private val phoneWidths = listOf(320f, 360f, 393f, 411f)
    private val wideWidths = listOf(600f, 840f)

    @Test
    fun allCompactPhoneWidthsStayStackedAndTallByDefault() {
        for (w in phoneWidths) {
            assertFalse("width $w must stay stacked", AdaptiveLayoutPolicy.isSideBySide(w))
            assertEquals(
                "width $w portrait should be COMPACT_TALL",
                AdaptiveLayoutPolicy.CameraLayoutMode.COMPACT_TALL,
                AdaptiveLayoutPolicy.determineLayoutMode(w, 800f)
            )
            assertFalse("width $w tall should not collapse controls",
                AdaptiveLayoutPolicy.shouldCollapseSecondaryControls(w, 800f))
        }
    }

    @Test
    fun compactPhoneLandscapeBecomesShortAndCollapsesControls() {
        for (w in phoneWidths) {
            assertEquals(
                "width $w landscape should be COMPACT_SHORT",
                AdaptiveLayoutPolicy.CameraLayoutMode.COMPACT_SHORT,
                AdaptiveLayoutPolicy.determineLayoutMode(w, 380f)
            )
            assertTrue("width $w short should collapse controls",
                AdaptiveLayoutPolicy.shouldCollapseSecondaryControls(w, 380f))
        }
    }

    @Test
    fun wideWidthsAreExpandedAndNeverCollapseEvenWhenShort() {
        for (w in wideWidths) {
            assertTrue("width $w must be side-by-side", AdaptiveLayoutPolicy.isSideBySide(w))
            assertEquals(
                "width $w must be MEDIUM_EXPANDED regardless of height",
                AdaptiveLayoutPolicy.CameraLayoutMode.MEDIUM_EXPANDED,
                AdaptiveLayoutPolicy.determineLayoutMode(w, 380f)
            )
            assertFalse("width $w must not collapse controls even when short",
                AdaptiveLayoutPolicy.shouldCollapseSecondaryControls(w, 380f))
        }
    }

    @Test
    fun largeFontScaleCollapsesSecondaryControlsOnCompactWidths() {
        for (w in phoneWidths) {
            assertFalse("1.0 font scale must not collapse at $w",
                AdaptiveLayoutPolicy.shouldCollapseSecondaryControls(w, 800f, 1.0f))
            assertTrue("1.3 font scale must collapse at $w",
                AdaptiveLayoutPolicy.shouldCollapseSecondaryControls(w, 800f, 1.3f))
            assertTrue("2.0 font scale must collapse at $w",
                AdaptiveLayoutPolicy.shouldCollapseSecondaryControls(w, 800f, 2.0f))
        }
        // Even a large font must not collapse a wide (tablet) layout.
        assertFalse(AdaptiveLayoutPolicy.shouldCollapseSecondaryControls(840f, 800f, 2.0f))
    }

    @Test
    fun sliderTouchTargetGrowsWithFontScaleAndNeverBelowMaterial3Minimum() {
        assertEquals(48f, AdaptiveLayoutPolicy.sliderMinimumTouchHeightDp(1.0f))
        assertEquals(52f, AdaptiveLayoutPolicy.sliderMinimumTouchHeightDp(1.25f))
        assertEquals(52f, AdaptiveLayoutPolicy.sliderMinimumTouchHeightDp(1.5f))
        assertEquals(64f, AdaptiveLayoutPolicy.sliderMinimumTouchHeightDp(1.8f))
        assertEquals(64f, AdaptiveLayoutPolicy.sliderMinimumTouchHeightDp(2.0f))
        for (scale in listOf(1.0f, 1.3f, 2.0f)) {
            assertTrue("touch target must be >= 48dp at scale $scale",
                AdaptiveLayoutPolicy.sliderMinimumTouchHeightDp(scale) >= 48f)
        }
    }

    @Test
    fun darkroomPanelRatioKeepsPreviewVisibleAcrossHeights() {
        assertEquals(0.70f, AdaptiveLayoutPolicy.darkroomPanelMaxHeightRatio(480f))
        assertEquals(0.55f, AdaptiveLayoutPolicy.darkroomPanelMaxHeightRatio(640f))
        assertEquals(0.45f, AdaptiveLayoutPolicy.darkroomPanelMaxHeightRatio(900f))
        for (h in listOf(380f, 480f, 640f, 900f)) {
            val ratio = AdaptiveLayoutPolicy.darkroomPanelMaxHeightRatio(h)
            assertTrue("panel ratio $ratio at $h must leave >= 30% for preview", ratio <= 0.70f)
        }
    }

    @Test
    fun sideBySideWeightsStayBalancedAtBreakpoint() {
        val (preview, controls) = AdaptiveLayoutPolicy.sideBySideWeights()
        assertEquals(1f, preview + controls, 0.0001f)
        assertEquals(0.6f, preview, 0.0001f)
        assertEquals(0.4f, controls, 0.0001f)
        // Breackpoint itself is inclusive.
        assertTrue(AdaptiveLayoutPolicy.isSideBySide(600f))
        assertFalse(AdaptiveLayoutPolicy.isSideBySide(599f))
    }
}
