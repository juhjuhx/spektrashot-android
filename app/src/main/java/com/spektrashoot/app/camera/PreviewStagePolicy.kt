package com.spektrashoot.app.camera

/**
 * P0 #107 — 分層取景（staged preview）。
 *
 * 冷啟動先綁最小路徑 `NATIVE_ONLY`：只有 Preview + ImageCapture，不掛 GPU effect、
 * 不掛 ImageAnalysis。串流真的起來後才逐層加上 Analysis（CPU 底片覆蓋層）與 GPU
 * effect；任何一層綁不起來或沒在時限內交出畫面，就停在上一層 —— 原生 Preview
 * 永遠是「可見」的最低條件，不可因為可選功能失敗而變黑。
 */
object PreviewStagePolicy {
    enum class Stage { NATIVE_ONLY, WITH_ANALYSIS, WITH_GPU }

    /** GPU effect 已掛上但時限內沒有完成任何一次 eglSwapBuffers（靜默黑屏）的降級原因。 */
    const val REASON_GPU_FIRST_FRAME_TIMEOUT = "GPU_PREVIEW:FIRST_FRAME_TIMEOUT"

    /** GPU effect 首幀看門狗時限。 */
    const val GPU_FIRST_FRAME_TIMEOUT_MS = 2500L

    fun includesAnalysis(stage: Stage): Boolean = stage != Stage.NATIVE_ONLY

    fun includesGpu(stage: Stage): Boolean = stage == Stage.WITH_GPU

    /** 下一層；已到最上層回 null（不再升級，避免無限重綁）。 */
    fun next(stage: Stage): Stage? = when (stage) {
        Stage.NATIVE_ONLY -> Stage.WITH_ANALYSIS
        Stage.WITH_ANALYSIS -> Stage.WITH_GPU
        Stage.WITH_GPU -> null
    }

    /** GPU 靜默失敗後退到「有分析、無效果」那一層（不再嘗試 GPU）。 */
    fun afterGpuTimeout(): Stage = Stage.WITH_ANALYSIS

    fun from(hasAnalysis: Boolean, hasGpu: Boolean): Stage = when {
        hasGpu -> Stage.WITH_GPU
        hasAnalysis -> Stage.WITH_ANALYSIS
        else -> Stage.NATIVE_ONLY
    }
}
