package com.spektrashoot.app.camera

import com.spektrashoot.app.ui.state.ControlStatus
import com.spektrashoot.app.ui.state.EvState
import com.spektrashoot.app.ui.state.ZoomState

/**
 * R97-07 — 由真實硬體值推導相機控制狀態（純 Kotlin，無 Android 依賴，可 JVM 測）。
 *
 * 缺陷（R9.7 實際源碼）：
 *  `CameraManager.setZoomRatio()` 呼叫 `cameraControl.setZoomRatio()` 之後
 *  直接 `zoomRatio = clamped`；`setEvOffset()` 同樣直接 `evIndex = idx`。
 *  也就是 UI 顯示的倍率與 EV 是**要求值**，不是硬體確認值：
 *  硬體拒絕、夾限或尚未套用時，UI 仍宣稱已達成。
 *
 *  `CameraUiState` 早已定義 requested/confirmed/status 三件套，卻沒有任何
 *  程式碼填充它（`cameraUiState` 從未被賦值、也無讀取者）。
 *
 * 本 policy 補上「真實值 → 狀態」那一段，並嚴守 [CameraControlPolicy] 的不變式：
 *  - 不支援就是 UNSUPPORTED，不顯示假滑桿；
 *  - 要求值與確認值都夾在硬體回報的範圍內，不顯示不可能的倍率；
 *  - 要求 ≠ 確認時是 PENDING，不得提前宣告成功。
 */
object CameraControlStatePolicy {

    private const val ZOOM_EPSILON = 0.01f

    // ---------------------------------------------------------------- Zoom

    /**
     * 由硬體回報的 zoom 值推導 [ZoomState]。
     *
     * @param requestedRatio 使用者要求的倍率。
     * @param confirmedRatio 硬體實際回報的倍率（來自 `ZoomState.zoomRatio`）。
     * @param minRatio 硬體回報的最小倍率。
     * @param maxRatio 硬體回報的最大倍率。
     */
    fun zoomState(
        requestedRatio: Float,
        confirmedRatio: Float,
        minRatio: Float,
        maxRatio: Float,
        failed: Boolean = false
    ): ZoomState {
        // 退化或非法範圍 → UNSUPPORTED，不捏造可用性。
        if (!(maxRatio > minRatio) || minRatio <= 0f || minRatio.isNaN() || maxRatio.isNaN()) {
            return ZoomState(
                requestedRatio = 1.0f,
                confirmedRatio = 1.0f,
                minRatio = 1.0f,
                maxRatio = 1.0f,
                status = ControlStatus.UNSUPPORTED
            )
        }
        // 要求值與確認值都夾在真實範圍：不留下 99x 這種不可能的數字。
        val requested = requestedRatio.coerceIn(minRatio, maxRatio)
        val confirmed = confirmedRatio.coerceIn(minRatio, maxRatio)
        val status = when {
            failed -> ControlStatus.FAILED
            kotlin.math.abs(requested - confirmed) <= ZOOM_EPSILON -> ControlStatus.CONFIRMED
            else -> ControlStatus.PENDING
        }
        return ZoomState(
            requestedRatio = requested,
            confirmedRatio = confirmed,
            minRatio = minRatio,
            maxRatio = maxRatio,
            status = status
        )
    }

    // ------------------------------------------------------------------ EV

    /**
     * 由硬體回報的 exposure 值推導 [EvState]。
     *
     * @param requestedIndex 使用者要求的補償 index。
     * @param confirmedIndex 硬體實際回報的 index（`exposureState.exposureCompensationIndex`）。
     * @param step 硬體回報的補償步進（EV/index）；0 表示不可用。
     * @param lowerIndex 硬體回報的下限 index。
     * @param upperIndex 硬體回報的上限 index。
     * @param supported 硬體是否宣告支援曝光補償。
     */
    fun evState(
        requestedIndex: Int,
        confirmedIndex: Int,
        step: Float,
        lowerIndex: Int,
        upperIndex: Int,
        supported: Boolean,
        failed: Boolean = false,
        reason: String? = null
    ): EvState {
        // 不支援、step 非法、或範圍退化 → UNSUPPORTED（不得顯示假滑桿）。
        if (!supported || step <= 0f || step.isNaN() || upperIndex <= lowerIndex) {
            return EvState(
                requestedIndex = 0,
                confirmedIndex = 0,
                step = if (step > 0f && !step.isNaN()) step else 1.0f,
                lowerIndex = 0,
                upperIndex = 0,
                status = ControlStatus.UNSUPPORTED,
                reason = reason
            )
        }
        val requested = requestedIndex.coerceIn(lowerIndex, upperIndex)
        val confirmed = confirmedIndex.coerceIn(lowerIndex, upperIndex)
        val status = when {
            failed -> ControlStatus.FAILED
            requested == confirmed -> ControlStatus.CONFIRMED
            else -> ControlStatus.PENDING
        }
        return EvState(
            requestedIndex = requested,
            confirmedIndex = confirmed,
            step = step,
            lowerIndex = lowerIndex,
            upperIndex = upperIndex,
            status = status,
            reason = if (status == ControlStatus.CONFIRMED) null else reason
        )
    }

    // ---------------------------------------------------------------- Lens

    /**
     * 鏡頭是否已確認綁定：只有「有要求」且「要求 ID == 實際綁定 ID」才算。
     *
     * 這正是 F-06 的判準：UI 必須用**實際回讀的 cameraId**，
     * 不能用自己送出的要求 ID 冒充診斷事實。
     */
    fun isLensConfirmed(requestedCameraId: String?, confirmedCameraId: String?): Boolean {
        if (requestedCameraId.isNullOrEmpty()) return false
        return requestedCameraId == confirmedCameraId
    }
}
