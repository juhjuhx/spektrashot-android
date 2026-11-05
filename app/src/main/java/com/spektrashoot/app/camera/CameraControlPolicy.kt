package com.spektrashoot.app.camera

import kotlin.math.roundToInt

/**
 * R9.1 / P1 — 相機控制的「誠實狀態」政策（純 Kotlin，無 Android 依賴，可 JVM 測）。
 *
 * 上游依據（見 docs/R9_UPSTREAM_LEDGER.md）：
 *  - A1 google/jetpack-camera-app FocusMetering.kt：`isFocusMeteringSupported()`
 *    與 `startFocusAndMetering()` 的 ListenableFuture 結果；不收集結果就等於
 *    永遠不知道對焦到底成功或失敗。
 *  - A2 ZoomStateManager.kt：連續 `setZoomRatio()`、真實 `ZoomState.min/max`、
 *    pinch scale 合併；倍率不可硬編 0.5/1/2/3×。
 *  - B1 android/camera-samples CameraXExposureController.kt：EV 由
 *    `ExposureState.range` + `step` 回報，slider 不可捏造 step。
 *
 * 不變式：不支援就是 UNSUPPORTED、查詢失敗不謊報硬體不支援、倍率必夾在
 * 裝置回報的 min/max、EV step 為 0/非法時該控制不可用。
 */
object CameraControlPolicy {

    // ---------------------------------------------------------------- AF
    enum class FocusStatus { IDLE, RUNNING, SUCCESS, FAILURE, CANCELLED, UNSUPPORTED }

    /**
     * 把「能力探測 + Future 狀態 + FocusMeteringResult」轉成單一誠實狀態。
     * [running] 優先，避免過期結果蓋掉進行中的對焦。
     */
    fun focusStatus(
        supported: Boolean,
        running: Boolean,
        focusSuccessful: Boolean?,
        cancelled: Boolean
    ): FocusStatus {
        if (!supported) return FocusStatus.UNSUPPORTED
        if (running) return FocusStatus.RUNNING
        if (cancelled) return FocusStatus.CANCELLED
        return when (focusSuccessful) {
            true -> FocusStatus.SUCCESS
            false -> FocusStatus.FAILURE
            null -> FocusStatus.IDLE
        }
    }

    fun focusLabel(status: FocusStatus): String = when (status) {
        FocusStatus.IDLE -> "對焦就緒"
        FocusStatus.RUNNING -> "對焦中…"
        FocusStatus.SUCCESS -> "對焦成功"
        FocusStatus.FAILURE -> "對焦失敗"
        FocusStatus.CANCELLED -> "對焦取消"
        FocusStatus.UNSUPPORTED -> "本鏡頭不支援對焦"
    }

    // -------------------------------------------------------------- Zoom
    /** 夾到真實 min/max；非法/倒置範圍退回 1.0x（不閃退、不謊報倍率）。 */
    fun clampZoom(requested: Float, min: Float, max: Float): Float {
        if (requested.isNaN() || requested.isInfinite() || min.isNaN() || max.isNaN() ||
            min <= 0f || max <= min
        ) return 1.0f
        return requested.coerceIn(min, max)
    }

    /** pinch 縮放：scale<=0 / NaN / 無限 一律忽略，維持目前倍率。 */
    fun pinchZoom(current: Float, scale: Float, min: Float, max: Float): Float {
        if (scale <= 0f || scale.isNaN() || scale.isInfinite()) return clampZoom(current, min, max)
        return clampZoom(current * scale, min, max)
    }

    fun zoomLabel(ratio: Float): String = "%.1fx".format(ratio)

    // ---------------------------------------------------------------- EV
    data class EvState(
        val lower: Int,
        val upper: Int,
        val step: Float,
        val supported: Boolean
    )

    /** Rational(num, den) → Float；den=0 防呆回 0（不可用）。 */
    fun normalizeStep(num: Int, den: Int): Float =
        if (den == 0) 0f else num.toFloat() / den.toFloat()

    fun isEvUsable(state: EvState): Boolean =
        state.supported && state.step > 0f && state.upper > state.lower

    /** 把 EV 偏移（例如 +1.5）換成相機的補償 index（套用真實 step）。 */
    fun offsetToEvIndex(offset: Float, step: Float, lower: Int, upper: Int): Int {
        if (step <= 0f || offset.isNaN() || offset.isInfinite()) return 0
        return (offset / step).roundToInt().coerceIn(lower, upper)
    }

    fun evIndexToOffset(index: Int, step: Float): Float = index * step

    fun evLabel(index: Int, step: Float): String {
        val ev = evIndexToOffset(index, step)
        // index == 0 用空格對齊正負號欄位，避免 slider 拖動時文字左右跳動。
        return if (index == 0) " 0.0 EV" else "%+.1f EV".format(ev)
    }
}
