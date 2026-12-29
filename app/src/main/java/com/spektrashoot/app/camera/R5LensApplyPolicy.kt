package com.spektrashoot.app.camera

/**
 * R5 C1a2：鏡頭站點選取 → 真正送出的動作。
 *
 * 選 LogicalZoom 站點時，若目前綁定的相機不是該 logical id，必須先
 * selectLens，等新綁定完成（confirmedCameraId 回讀、epoch 更新）後才送
 * zoom ratio；不能對「上一個綁定」立刻 requestZoomRatio。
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
}

sealed interface PendingZoomAction {
    data class Apply(val cameraId: String, val ratio: Float) : PendingZoomAction
    data object Keep : PendingZoomAction
    data object Clear : PendingZoomAction
}

object R5LensApplyPolicy {
    fun onSelect(
        route: R5LensRoute,
        confirmedCameraId: String?,
        currentEpoch: Long
    ): LensSelectOutcome = when (route) {
        is R5LensRoute.DirectExposed -> LensSelectOutcome.Direct(route.id)
        is R5LensRoute.LogicalZoom ->
            if (confirmedCameraId == route.id) {
                LensSelectOutcome.ZoomOnly(route.ratio)
            } else {
                LensSelectOutcome.RebindThenZoom(
                    route.id,
                    PendingLensZoom(route.id, route.ratio, currentEpoch)
                )
            }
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
