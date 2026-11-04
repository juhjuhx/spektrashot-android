package com.spektrashoot.app.ui

/**
 * M5 Adaptive UI 決策集中處（純 Kotlin、無 Android 依賴、可 JVM 測）。
 *
 * 過去 DarkroomScreen 與 CameraScreen 各自硬編寬度門檻，平板／摺疊／橫向
 * 行為容易不一致。這裡統一：
 *  - 寬度 >= [SIDE_BY_SIDE_WIDTH_DP] 時暗房改為並排（平板、展開摺疊、橫向手機）。
 *  - 間距依 WindowSizeClass 的 compact / expanded 與 compactHeight 決定。
 *
 * 注意：600.dp 是 Material3 的 Medium 斷點；DarkroomScreen 用
 * BoxWithConstraints.maxWidth 直接比較，CameraScreen 用 WindowSizeClass，
 * 兩者都委派到這裡，避免閾值漂移。
 */
object AdaptiveLayoutPolicy {

    /** 與 WindowWidthSizeClass.Medium 對齊的寬度斷點（dp）。 */
    const val SIDE_BY_SIDE_WIDTH_DP = 600f

    /** 寬版面時預覽與控制面板的 weight，總和固定為 1。 */
    const val PREVIEW_WEIGHT = 0.6f
    const val CONTROLS_WEIGHT = 0.4f

    fun isSideBySide(widthDp: Float): Boolean = widthDp >= SIDE_BY_SIDE_WIDTH_DP

    fun sideBySideWeights(): Pair<Float, Float> = PREVIEW_WEIGHT to CONTROLS_WEIGHT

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
}
