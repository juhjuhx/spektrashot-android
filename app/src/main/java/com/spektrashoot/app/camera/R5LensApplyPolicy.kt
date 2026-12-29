package com.spektrashoot.app.camera

/**
 * R5 C1a2：鏡頭站點選取 → 真正送出的動作。
 *
 * 選 LogicalZoom 站點時，若目前綁定的相機不是該 logical id，必須先
 * selectLens，等新綁定完成（confirmedCameraId 回讀、epoch 更新）後才送
 * zoom ratio；不能對「上一個綁定」立刻 requestZoomRatio。
 *
 * R5 C1b：DigitalCrop 走同一條「先綁定、後送 ratio」路徑（它是同一個
 * 鏡頭的裁切倍率，不是另一顆鏡頭）；Unavailable 不送任何 bind/zoom。
 */
data class PendingLensZoom(
    val cameraId: String,
    val ratio: Float,
    val requestedEpoch: Long
)

sealed interface LensSelectOutcome {
    data class Direct(val cameraId: String) : LensSelectOutcome
    data class RebindThenZoom(val cameraId: String, val pending: PendingLensZoom) : LensSelectOutcome
    data class ZoomOnly(val ratio: Float) : LensSelectOutcome
    data class Unavailable(val reason: String) : LensSelectOutcome
}

sealed interface PendingZoomAction {
    data class Apply(val cameraId: String, val ratio: Float) : PendingZoomAction
    data object Keep : PendingZoomAction
    data object Clear : PendingZoomAction
}

object R5LensApplyPolicy {
    private fun zoomOutcome(
        cameraId: String,
        ratio: Float,
        confirmedCameraId: String?,
        currentEpoch: Long
    ): LensSelectOutcome =
        if (confirmedCameraId == cameraId) {
            LensSelectOutcome.ZoomOnly(ratio)
        } else {
            LensSelectOutcome.RebindThenZoom(
                cameraId,
                PendingLensZoom(cameraId, ratio, currentEpoch)
            )
        }

    fun onSelect(
        route: R5LensRoute,
        confirmedCameraId: String?,
        currentEpoch: Long
    ): LensSelectOutcome = when (route) {
        is R5LensRoute.Unavailable -> LensSelectOutcome.Unavailable(route.reason)
        is R5LensRoute.DirectExposed -> LensSelectOutcome.Direct(route.id)
        is R5LensRoute.LogicalZoom ->
            zoomOutcome(route.id, route.ratio, confirmedCameraId, currentEpoch)
        is R5LensRoute.DigitalCrop ->
            zoomOutcome(route.id, route.ratio, confirmedCameraId, currentEpoch)
    }

    /**
     * 綁定回讀變化時決定 pending zoom：
     * - 尚未換 epoch → Keep（還是舊綁定，不能送 zoom）
     * - 新 epoch 但 confirmed 為 null（新綁定進行中）→ Keep（等回讀）
     * - 新 epoch 且 confirmed == 目標 → Apply
     * - 新 epoch 且 confirmed 是別的鏡頭（fallback）→ Clear（不亂送）
     */
    fun onBindUpdate(
        pending: PendingLensZoom?,
        confirmedCameraId: String?,
        currentEpoch: Long
    ): PendingZoomAction {
        if (pending == null) return PendingZoomAction.Keep
        if (currentEpoch <= pending.requestedEpoch) return PendingZoomAction.Keep
        if (confirmedCameraId == null) return PendingZoomAction.Keep
        return if (confirmedCameraId == pending.cameraId) {
            PendingZoomAction.Apply(pending.cameraId, pending.ratio)
        } else {
            PendingZoomAction.Clear
        }
    }
}
