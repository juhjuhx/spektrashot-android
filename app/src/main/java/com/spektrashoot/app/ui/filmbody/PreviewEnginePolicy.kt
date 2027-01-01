package com.spektrashoot.app.ui.filmbody

import com.spektrashoot.app.model.EngineType

/**
 * R11 C：取景預覽的單一狀態規則。
 *
 * 使用者要求的引擎（requestedEngine，可能是 FULL/SPECTRAL）與實際套用在
 * 取景器上的效果引擎是兩件事：
 *  - 即時預覽（CPU 分析幀或 GPU CameraEffect）只套用 FAST 色彩矩陣；
 *  - FULL 成片引擎只在正式輸出時走完整光譜路徑，不可拿來宣稱預覽是光譜；
 *  - 預覽開關關閉時，GPU film preset 必須是 identity（null / 0f），
 *    且 effectiveEngine 必須是 null（原生預覽）。
 */
object PreviewEnginePolicy {

    data class State(
        val previewEnabled: Boolean,
        val requestedEngine: EngineType,
        val gpuActive: Boolean,
        val liveFrameApplied: Boolean,
        val livePreviewActive: Boolean
    )

    /** 真的套用中的預覽效果引擎；null 代表 identity / 原生預覽。 */
    fun effectiveEngine(state: State): EngineType? =
        if (state.previewEnabled && (state.gpuActive || state.liveFrameApplied)) {
            EngineType.FAST
        } else {
            null
        }

    fun effectiveEngine(
        previewEnabled: Boolean,
        gpuActive: Boolean,
        liveFrameApplied: Boolean
    ): EngineType? = effectiveEngine(
        State(
            previewEnabled = previewEnabled,
            requestedEngine = EngineType.FAST,
            gpuActive = gpuActive,
            liveFrameApplied = liveFrameApplied,
            livePreviewActive = true
        )
    )

    /** UI 顯示用引擎：有實際效果時是 FAST；沒有時退回 requested（但 effectApplied=false 不宣稱即時）。 */
    fun reportedEngine(state: State): EngineType = effectiveEngine(state) ?: state.requestedEngine

    /** 只有預覽開啟時才把底片矩陣送進 GPU effect；關閉時必須送 identity。 */
    fun gpuFilmEnabled(state: State): Boolean = state.previewEnabled

    fun gpuPreset(state: State, preset: com.spektrashoot.app.model.FilmPreset?): com.spektrashoot.app.model.FilmPreset? =
        if (gpuFilmEnabled(state)) preset else null

    fun gpuStrength(state: State, strength: Float): Float =
        if (gpuFilmEnabled(state)) strength else 0f

    fun claimsLivePreview(state: State): Boolean =
        state.previewEnabled && state.livePreviewActive &&
            (state.gpuActive || state.liveFrameApplied)
}
