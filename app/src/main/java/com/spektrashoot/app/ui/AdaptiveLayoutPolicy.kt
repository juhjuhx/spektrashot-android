package com.spektrashoot.app.ui

/**
 * Material 3 Adaptive UI 決策集中處（純 Kotlin、無 Android 依賴、可 JVM 測）。
 *
 * 涵蓋寬度（320/360/393/411/600/840 dp）、高度（直向/橫向/短視窗）與字型縮放（1.0/1.3/2.0）：
 *  - 寬度 >= [SIDE_BY_SIDE_WIDTH_DP] (600dp) 時改為雙欄並排（平板、展開摺疊、橫向）。
 *  - 高度 < [SHORT_HEIGHT_BREAKPOINT_DP] (640dp) 時歸入 COMPACT_SHORT，將比例與變焦滑桿
 *    收入底片控制抽屜／BottomSheet，避免覆蓋或擠壓取景器。
 *  - 統一滑桿高度與觸控區域，依字型縮放動態擴展，嚴守 Material 3 無障礙規範（>= 48dp）。
 */
object AdaptiveLayoutPolicy {

    /** 與 WindowWidthSizeClass.Medium 對齊的寬度斷點（dp）。 */
    const val SIDE_BY_SIDE_WIDTH_DP = 600f

    /** 短視窗高度斷點（dp），低於此值視為 COMPACT_SHORT。 */
    const val SHORT_HEIGHT_BREAKPOINT_DP = 640f

    /** 寬版面時預覽與控制面板的 weight，總和固定為 1。 */
    const val PREVIEW_WEIGHT = 0.6f
    const val CONTROLS_WEIGHT = 0.4f

    enum class CameraLayoutMode {
        COMPACT_SHORT,
        COMPACT_TALL,
        MEDIUM_EXPANDED
    }

    fun isSideBySide(widthDp: Float): Boolean = widthDp >= SIDE_BY_SIDE_WIDTH_DP

    fun sideBySideWeights(): Pair<Float, Float> = PREVIEW_WEIGHT to CONTROLS_WEIGHT

    fun determineLayoutMode(widthDp: Float, heightDp: Float): CameraLayoutMode = when {
        widthDp >= SIDE_BY_SIDE_WIDTH_DP -> CameraLayoutMode.MEDIUM_EXPANDED
        heightDp < SHORT_HEIGHT_BREAKPOINT_DP -> CameraLayoutMode.COMPACT_SHORT
        else -> CameraLayoutMode.COMPACT_TALL
    }

    /**
     * 是否應將次要控制項（比例列、Zoom/EV 滑桿）收納入 BottomSheet，
     * 避免取景器被壓縮或遮擋（如 1000034530.jpg 之擠壓現象）。
     */
    fun shouldCollapseSecondaryControls(
        widthDp: Float,
        heightDp: Float,
        fontScale: Float = 1.0f
    ): Boolean {
        if (widthDp >= SIDE_BY_SIDE_WIDTH_DP) return false
        // 高度不足或大字級（>= 1.3）時收合
        return heightDp < SHORT_HEIGHT_BREAKPOINT_DP || fontScale >= 1.3f
    }

    fun horizontalPaddingDp(compact: Boolean, expanded: Boolean): Int = when {
        expanded -> 28
        compact -> 12
        else -> 20
    }

    fun verticalPaddingDp(compactHeight: Boolean, compactWidth: Boolean): Int = when {
        compactHeight -> 2
        compactWidth -> 4
        else -> 8
    }

    /**
     * 無障礙最小點擊目標：Material 3 規範最小 48dp。
     * 大字級時依比例提升，確保文字與數值不截斷。
     */
    fun sliderMinimumTouchHeightDp(fontScale: Float = 1.0f): Float = when {
        fontScale >= 1.8f -> 64f
        fontScale >= 1.25f -> 52f
        else -> 48f
    }

    /**
     * 暗房控制面板高度上限比例。短視窗給 65%，長視窗給 45%，確保預覽永遠可見。
     */
    fun darkroomPanelMaxHeightRatio(heightDp: Float): Float = when {
        heightDp < 500f -> 0.70f
        heightDp < 700f -> 0.55f
        else -> 0.45f
    }
}
