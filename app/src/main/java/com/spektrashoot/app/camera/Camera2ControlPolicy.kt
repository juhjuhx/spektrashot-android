package com.spektrashoot.app.camera

import com.spektrashoot.app.ui.state.ControlStatus
import kotlin.math.abs

/**
 * C2 #107 — 把 Camera2 手動控制（ISO／曝光時間／AE_MODE_OFF）、EV 互斥、
 * 變焦回讀、補光請求與確認、以及過期回呼閘門集中成一個純 Kotlin policy。
 *
 * 這個檔案刻意不碰 `CaptureRequest.Key`（JVM 單元測試的 android.jar 是 stub）。
 * 決定「該送什麼」與「回讀算不算確認」在此；真正寫進 Camera2 在
 * [CameraManager] 用 `Camera2CameraControl.setCaptureRequestOptions` 執行。
 */
object Camera2ControlPolicy {

    const val EV_BLOCKED_BY_AE_OFF = "EV 未套用：手動曝光模式（AE 關閉）"
    const val NO_CAPABILITIES = "NO_CAPABILITIES"
    const val EXPOSURE_UNSUPPORTED = "EXPOSURE_UNSUPPORTED"
    const val INCOMPLETE_EXPOSURE_REQUEST = "INCOMPLETE_EXPOSURE_REQUEST"
    const val EXPOSURE_REJECTED = "EXPOSURE_REJECTED"
    const val REQUEST_FAILED = "REQUEST_FAILED"
    const val CLEAR_FAILED = "CLEAR_FAILED"
    const val READBACK_MISSING = "READBACK_MISSING"
    const val READBACK_DIVERGED = "READBACK_DIVERGED"
    const val READBACK_PENDING = "READBACK_PENDING"
    const val PREVIEW_BUDGET_EXCEEDED = "PREVIEW_BUDGET_EXCEEDED"
    const val TORCH_FAILED = "TORCH_FAILED"
    const val TORCH_NO_FLASH = "TORCH_NO_FLASH"
    const val ZOOM_INVALID_READBACK = "ZOOM_INVALID_READBACK"
    const val EV_NOT_SUPPORTED = "EV_NOT_SUPPORTED"

    /** 曝光時間容忍度分母：HAL 會對齊到自己的時鐘刻度（與 verifier 一致）。 */
    const val EXPOSURE_TOLERANCE_DIVISOR = 100L

    /** 連續多少次預覽讀回不一致才宣告 FAILED，避免單一過渡影格誤判。 */
    const val DIVERGENCE_LIMIT = 3

    const val ZOOM_EPSILON = 0.01f

    // ------------------------------------------------------------- Exposure

    sealed class ExposureCommand {
        /** 送 CONTROL_AE_MODE_OFF + ISO + SENSOR_EXPOSURE_TIME + SENSOR_FRAME_DURATION。 */
        data class Apply(
            val iso: Int,
            val exposureTimeNs: Long,
            val frameDurationNs: Long
        ) : ExposureCommand()

        /** 自動曝光：清掉手動 request options。 */
        data object Clear : ExposureCommand()

        /** 裝置／能力不支援（保留 requested 標成 UNSUPPORTED，不假裝已套用）。 */
        data class Unsupported(val reason: String) : ExposureCommand()

        /** 要求本身不完整或被 planner 拒絕（標成 FAILED，不送 options）。 */
        data class Rejected(val reason: String) : ExposureCommand()
    }

    data class ExposureReadback(
        val requestedIso: Int? = null,
        val confirmedIso: Int? = null,
        val requestedExposureTimeNs: Long? = null,
        val confirmedExposureTimeNs: Long? = null,
        val status: ControlStatus = ControlStatus.IDLE,
        val reason: String? = null
    )

    data class ExposureReadbackResult(
        val state: ExposureReadback,
        val divergences: Int
    )

    /**
     * 依裝置能力與使用者要求決定曝光命令。
     *
     * - 沒有手動曝光要求、也沒有半套欄位 → Clear；
     * - 只給 ISO 或只給曝光時間 → Rejected(INCOMPLETE)；
     * - 尚未探測能力 → Unsupported(NO_CAPABILITIES)；
     * - 能力不支援手動感測器 → Unsupported(EXPOSURE_UNSUPPORTED)；
     * - 兩者都有且 planner 接受 → Apply（值為 planner 夾限後的結果）。
     */
    fun decideExposure(
        capabilities: ManualCameraCapabilities?,
        request: ManualCaptureRequest,
        requestedFrameDurationNs: Long? = null
    ): ExposureCommand {
        if (!request.wantsManualExposure) {
            return if (request.iso != null || request.exposureTimeNs != null) {
                ExposureCommand.Rejected(INCOMPLETE_EXPOSURE_REQUEST)
            } else {
                ExposureCommand.Clear
            }
        }
        if (capabilities == null) {
            return ExposureCommand.Unsupported(NO_CAPABILITIES)
        }
        if (!capabilities.canControlExposure) {
            return ExposureCommand.Unsupported(EXPOSURE_UNSUPPORTED)
        }
        val plan = ManualCapturePlanner.plan(capabilities, request, requestedFrameDurationNs)
        val iso = plan.iso
        val exposureNs = plan.exposureTimeNs
        if (plan.useManualExposure && iso != null && exposureNs != null) {
            return ExposureCommand.Apply(
                iso = iso,
                exposureTimeNs = exposureNs,
                frameDurationNs = plan.frameDurationNs ?: exposureNs
            )
        }
        return ExposureCommand.Rejected(plan.downgradeReason ?: EXPOSURE_REJECTED)
    }

    /** 新建一筆「要求已送出、等待硬體回讀」的狀態；確認值一定是 null。 */
    fun pendingExposure(
        iso: Int,
        exposureTimeNs: Long,
        reason: String? = null
    ): ExposureReadback = ExposureReadback(
        requestedIso = iso,
        confirmedIso = null,
        requestedExposureTimeNs = exposureTimeNs,
        confirmedExposureTimeNs = null,
        status = ControlStatus.PENDING,
        reason = reason
    )

    fun unsupportedExposure(
        requestedIso: Int?,
        requestedExposureTimeNs: Long?,
        reason: String
    ): ExposureReadback = ExposureReadback(
        requestedIso = requestedIso,
        confirmedIso = null,
        requestedExposureTimeNs = requestedExposureTimeNs,
        confirmedExposureTimeNs = null,
        status = ControlStatus.UNSUPPORTED,
        reason = reason
    )

    fun failedExposure(
        requestedIso: Int?,
        requestedExposureTimeNs: Long?,
        confirmedIso: Int?,
        confirmedExposureTimeNs: Long?,
        reason: String
    ): ExposureReadback = ExposureReadback(
        requestedIso = requestedIso,
        confirmedIso = confirmedIso,
        requestedExposureTimeNs = requestedExposureTimeNs,
        confirmedExposureTimeNs = confirmedExposureTimeNs,
        status = ControlStatus.FAILED,
        reason = reason
    )

    /** 已送到 Camera2 但 future 失敗：標成 FAILED，保留 requested，不覆寫 confirmed。 */
    fun failRequestedExposure(current: ExposureReadback, reason: String = REQUEST_FAILED): ExposureReadback =
        current.copy(status = ControlStatus.FAILED, reason = reason)

    /**
     * 清除手動曝光選項失敗：硬體可能仍停在 AE_MODE_OFF。
     * 狀態必須留在 FAILED(CLEAR_FAILED)，不能假裝已回到自動。
     */
    fun clearFailedExposure(current: ExposureReadback): ExposureReadback = ExposureReadback(
        requestedIso = current.requestedIso,
        confirmedIso = current.confirmedIso,
        requestedExposureTimeNs = current.requestedExposureTimeNs,
        confirmedExposureTimeNs = current.confirmedExposureTimeNs,
        status = ControlStatus.FAILED,
        reason = CLEAR_FAILED
    )

    /**
     * 手動曝光回讀是否該評估這一幀。
     *
     * 預覽套得下曝光時每幀都評估（不能在數值不變時跳過，否則分歧永遠累積不到
     * 門檻、CONFIRMED 也不會穩定）；長快門預覽維持自動曝光，只接受 still
     * capture 的結果，避免把預覽的 AE 值誤判為分歧。
     */
    fun shouldEvaluateManualReadback(
        manualExposureActive: Boolean,
        previewAppliesExposure: Boolean,
        isStillCapture: Boolean
    ): Boolean = manualExposureActive && (previewAppliesExposure || isStillCapture)

    /**
     * 用預覽 `TotalCaptureResult` 的實際值更新手動曝光狀態。
     *
     * - 缺少 AE_MODE / ISO / 曝光時間 → PENDING(READBACK_MISSING)；
     * - AE_MODE 不是 OFF → PENDING(READBACK_PENDING)，不算確認；
     * - AE_MODE==OFF、ISO 完全相同、曝光時間在 1% 容忍內 → CONFIRMED；
     * - 其餘 → 累積 divergences，達到 [DIVERGENCE_LIMIT] 才 FAILED。
     *
     * 已 UNSUPPORTED / FAILED 的狀態不因後續影格自行翻回 CONFIRMED。
     */
    fun applyExposureReadback(
        current: ExposureReadback,
        observedAeMode: Int?,
        observedIso: Int?,
        observedExposureTimeNs: Long?,
        divergences: Int = 0
    ): ExposureReadbackResult {
        val requestedIso = current.requestedIso
        val requestedNs = current.requestedExposureTimeNs
        if (requestedIso == null || requestedNs == null) {
            return ExposureReadbackResult(
                current.copy(status = ControlStatus.IDLE, reason = null),
                0
            )
        }
        if (current.status == ControlStatus.UNSUPPORTED) {
            return ExposureReadbackResult(current, 0)
        }
        if (current.status == ControlStatus.FAILED) {
            return ExposureReadbackResult(current, divergences)
        }
        if (observedAeMode == null || observedIso == null || observedExposureTimeNs == null) {
            return ExposureReadbackResult(
                current.copy(status = ControlStatus.PENDING, reason = READBACK_MISSING),
                0
            )
        }
        val tolerance = (requestedNs / EXPOSURE_TOLERANCE_DIVISOR).coerceAtLeast(1L)
        val matches = observedAeMode == ManualCapturePlanner.AE_MODE_OFF &&
            observedIso == requestedIso &&
            abs(observedExposureTimeNs - requestedNs) <= tolerance
        if (matches) {
            return ExposureReadbackResult(
                current.copy(
                    confirmedIso = observedIso,
                    confirmedExposureTimeNs = observedExposureTimeNs,
                    status = ControlStatus.CONFIRMED,
                    reason = null
                ),
                0
            )
        }
        val next = divergences + 1
        return if (next >= DIVERGENCE_LIMIT) {
            ExposureReadbackResult(
                current.copy(
                    confirmedIso = observedIso,
                    confirmedExposureTimeNs = observedExposureTimeNs,
                    status = ControlStatus.FAILED,
                    reason = READBACK_DIVERGED
                ),
                next
            )
        } else {
            ExposureReadbackResult(
                current.copy(
                    status = ControlStatus.PENDING,
                    reason = READBACK_PENDING
                ),
                next
            )
        }
    }

    // ------------------------------------------------------------------- EV

    /**
     * AE 關閉（手動曝光）時 EV 是互斥的：回傳拒絕原因；null 表示可送 EV。
     */
    fun evBlockedReason(manualExposureActive: Boolean): String? =
        if (manualExposureActive) EV_BLOCKED_BY_AE_OFF else null

    // ----------------------------------------------------------------- Zoom

    /**
     * 只接受真實硬體回讀的倍率（ZoomState.zoomRatio）。
     *
     * 非法（null / NaN / Infinite / <=0）或硬體範圍退化 → null，呼叫端不得更新
     * confirmed 值，更不得拿 requested 值補上。
     */
    fun confirmZoom(hardwareReadback: Float?, minRatio: Float, maxRatio: Float): Float? {
        val ratio = hardwareReadback ?: return null
        if (ratio.isNaN() || ratio.isInfinite() || ratio <= 0f) return null
        if (!(maxRatio > minRatio) || minRatio <= 0f || minRatio.isNaN() || maxRatio.isNaN()) {
            return null
        }
        return ratio.coerceIn(minRatio, maxRatio)
    }

    fun zoomMatches(requested: Float, confirmed: Float): Boolean =
        !requested.isNaN() && !confirmed.isNaN() && abs(requested - confirmed) <= ZOOM_EPSILON

    // ----------------------------------------------------------------- Torch

    data class TorchReadback(
        val requestedOn: Boolean = false,
        val confirmedOn: Boolean = false,
        val status: ControlStatus = ControlStatus.IDLE,
        val reason: String? = null
    )

    /**
     * 區分「使用者要求開補光」與「硬體回讀真的開了」。
     *
     * - 無閃光燈 → UNSUPPORTED(requested 歸 false)；
     * - 送出的 future 失敗 → FAILED；
     * - 仍在飛 or requested != confirmed → PENDING；
     * - 否則 requested==confirmed 且 on → CONFIRMED、off → IDLE。
     */
    fun torchReadback(
        hasFlash: Boolean,
        requestedOn: Boolean,
        confirmedOn: Boolean,
        inFlight: Boolean = false,
        failed: Boolean = false,
        reason: String? = null
    ): TorchReadback {
        if (!hasFlash) {
            return TorchReadback(
                requestedOn = false,
                confirmedOn = confirmedOn,
                status = ControlStatus.UNSUPPORTED,
                reason = reason ?: TORCH_NO_FLASH
            )
        }
        if (failed) {
            return TorchReadback(
                requestedOn = requestedOn,
                confirmedOn = confirmedOn,
                status = ControlStatus.FAILED,
                reason = reason ?: TORCH_FAILED
            )
        }
        if (inFlight || requestedOn != confirmedOn) {
            return TorchReadback(
                requestedOn = requestedOn,
                confirmedOn = confirmedOn,
                status = ControlStatus.PENDING,
                reason = null
            )
        }
        return TorchReadback(
            requestedOn = requestedOn,
            confirmedOn = confirmedOn,
            status = if (confirmedOn) ControlStatus.CONFIRMED else ControlStatus.IDLE,
            reason = null
        )
    }

    // -------------------------------------------------------- Callback gate

    /**
     * 控制回呼閘門：epoch（重綁）與 serial（快速切換／取消）都必須等於目前值。
     *
     * 舊請求的 future/listener 即使晚到，也會在檢查時被丟棄，不能寫入新狀態。
     */
    fun acceptCallback(
        callbackEpoch: Long,
        activeEpoch: Long,
        callbackSerial: Long,
        activeSerial: Long
    ): Boolean = callbackEpoch == activeEpoch && callbackSerial == activeSerial
}
