package com.spektrashoot.app.ui.state

import com.spektrashoot.app.camera.Camera2ControlPolicy

/**
 * C2：把 CameraManager 手動曝光回讀同步進 UI 狀態。
 *
 * 規則：
 * - requested 與目前 UI 要求不一致時不採信（避免舊回讀覆蓋新請求）；
 * - CONFIRMED 才能寫 confirmed 值；
 * - FAILED / UNSUPPORTED 帶原原因，不能只改狀態而吞訊息；
 * - PENDING 也要帶 reason（PREVIEW_BUDGET_EXCEEDED / READBACK_MISSING…），
 *   但不得蓋掉拍照結果已確認或已失敗的狀態。
 */
object ManualExposureSyncPolicy {

    fun sync(
        current: ManualExposureUi,
        readback: Camera2ControlPolicy.ExposureReadback
    ): ManualExposureUi {
        val matchesRequest = readback.requestedIso == current.requestedIso &&
            readback.requestedExposureTimeNs == current.requestedExposureTimeNs
        if (!matchesRequest) return current
        return when (readback.status) {
            ControlStatus.CONFIRMED -> current.copy(
                confirmedIso = readback.confirmedIso,
                confirmedExposureTimeNs = readback.confirmedExposureTimeNs,
                status = ControlStatus.CONFIRMED,
                message = null
            )
            ControlStatus.FAILED -> current.copy(
                status = ControlStatus.FAILED,
                message = readback.reason
            )
            ControlStatus.UNSUPPORTED -> current.copy(
                status = ControlStatus.UNSUPPORTED,
                message = readback.reason
            )
            ControlStatus.PENDING -> {
                if (current.status == ControlStatus.CONFIRMED ||
                    current.status == ControlStatus.FAILED
                ) {
                    current
                } else {
                    current.copy(
                        confirmedIso = null,
                        confirmedExposureTimeNs = null,
                        status = ControlStatus.PENDING,
                        message = readback.reason
                    )
                }
            }
            else -> current
        }
    }
}
