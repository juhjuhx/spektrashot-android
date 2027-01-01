package com.spektrashoot.app.camera

import com.spektrashoot.app.finish.CropSpec

/**
 * #107 C2 後續：觸控測光座標契約。
 *
 * 取景器上的觸點是「已裁切、已轉正／鏡像」的 ROI 顯示座標（x,y ∈ [0,1]）。
 * CameraX FocusMeteringAction 要的是感測器 full-frame 正規化座標；
 * 必須經同一份 [CropSpec.textureMatrix]（與 GPU preview / CPU overlay / export
 * 共用、且與 displayNormalizedRect 互逆）轉換後才能送出，不得把原始螢幕座標
 * 當成感測器座標。
 */
object MeteringCoordinatePolicy {
    data class SensorPoint(val x: Float, val y: Float)

    const val UNREADY_MESSAGE = "測光未套用：預覽幾何尚未確認"

    /**
     * 將 ROI 顯示座標轉成感測器 full-frame 正規化座標。
     * 幾何未就緒（spec null / 尺寸無效 / 非有限值）時回傳 null，呼叫端不得送出未轉換座標。
     */
    fun sensorPoint(
        spec: CropSpec?,
        displayX: Float,
        displayY: Float,
        rotationDegrees: Int,
        isMirrored: Boolean
    ): SensorPoint? {
        if (spec == null) return null
        if (spec.sourceWidth <= 0 || spec.sourceHeight <= 0) return null
        if (!displayX.isFinite() || !displayY.isFinite()) return null
        val x = displayX.coerceIn(0f, 1f)
        val y = displayY.coerceIn(0f, 1f)
        val m = spec.textureMatrix(rotationDegrees, isMirrored)
        val u = (m[0] * x + m[4] * y + m[12]).coerceIn(0f, 1f)
        val v = (m[1] * x + m[5] * y + m[13]).coerceIn(0f, 1f)
        return SensorPoint(u, v)
    }
}
