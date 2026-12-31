package com.spektrashoot.app.camera

/**
 * P0 急修：CameraX 綁定降級階梯。
 *
 * 一次綁定包含必要 use case（Preview + ImageCapture）與可選功能（GPU 底片效果、
 * 即時分析）。可選功能與裝置／當下鏡頭組合不相容時只能降級它自己，不能讓整組
 * 綁定失敗、把原生預覽也一起黑掉。
 */
object PreviewBindDegradationPolicy {

    /** GPU 預覽效果無法加入綁定 → 降級為 CPU 即時底片預覽（保留即時分析）。 */
    const val REASON_GPU_PREVIEW_BIND_FAILED = "GPU_PREVIEW:BIND_FAILED"

    /** 即時分析也無法加入綁定 → 只留 Preview + ImageCapture 的原生預覽。 */
    const val REASON_LIVE_PREVIEW_BIND_FAILED = "LIVE_PREVIEW:BIND_FAILED"

    enum class Step { DROP_EFFECT, DROP_ANALYSIS }

    /**
     * 全組綁定失敗後的降級順序：
     *  1. 有 GPU 效果 → 先丟掉效果（保留即時分析 → CPU 即時底片預覽）
     *  2. 有即時分析 → 再丟掉分析（只留 Preview + ImageCapture → 原生預覽）
     *
     * 沒有任何可選功能時回傳空清單（呼叫端重拋主綁定的例外）。
     */
    fun steps(hasEffect: Boolean, hasAnalysis: Boolean): List<Step> {
        val steps = ArrayList<Step>(2)
        if (hasEffect) steps.add(Step.DROP_EFFECT)
        if (hasAnalysis) steps.add(Step.DROP_ANALYSIS)
        return steps
    }

    fun reasonFor(step: Step): String = when (step) {
        Step.DROP_EFFECT -> REASON_GPU_PREVIEW_BIND_FAILED
        Step.DROP_ANALYSIS -> REASON_LIVE_PREVIEW_BIND_FAILED
    }
}
