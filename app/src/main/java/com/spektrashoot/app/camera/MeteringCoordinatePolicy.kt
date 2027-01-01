package com.spektrashoot.app.camera

import com.spektrashoot.app.finish.CropSpec

/**
 * #107 C2 後續：觸控測光座標契約。
 *
 * 取景器上的觸點是 ROI 顯示座標 (nx, ny ∈ [0,1])，不是 PreviewView 的座標。
 * PreviewView 的 MeteringPointFactory 只接受 PreviewView 自己的視圖座標，並在
 * 內部依感測器旋轉／鏡像映射；因此這裡先用同一份 [CropSpec.displayNormalizedRect]
 * 幾何契約把 ROI 觸點轉成 PreviewView 顯示座標（非 GPU 的 layout-crop 子視圖
 * 會放大並負偏移，所以必須乘上 display ROI），幾何未就緒時拒絕送出。
 *
 * GPU 模式時 PreviewView 以 FILL_CENTER 貼滿 ROI 比例框，由 GPU letterbox
 * viewport 顯示 ROI；PreviewView 本身的可見中心裁切正好對應 display ROI，
 * 因此視圖座標就是 ROI 局部座標，由 PreviewView 的 MeteringPointFactory
 * 完成剩下的旋轉／鏡像轉換。
 */
object MeteringCoordinatePolicy {
    data class ViewPoint(val x: Float, val y: Float)

    const val UNREADY_MESSAGE = "測光未套用：預覽幾何尚未確認"

    /**
     * 將 ROI 顯示座標轉成 PreviewView 視圖正規化座標。
     * 幾何未就緒（spec null / 尺寸無效 / 非有限值）時回傳 null，呼叫端不得送出未轉換座標。
     */
    fun viewNormalized(
        spec: CropSpec?,
        roiX: Float,
        roiY: Float,
        rotationDegrees: Int,
        isMirrored: Boolean,
        gpuPreviewActive: Boolean
    ): ViewPoint? {
        if (spec == null) return null
        if (spec.sourceWidth <= 0 || spec.sourceHeight <= 0) return null
        if (!roiX.isFinite() || !roiY.isFinite()) return null
        val x = roiX.coerceIn(0f, 1f)
        val y = roiY.coerceIn(0f, 1f)
        if (gpuPreviewActive) {
            // GPU: PreviewView 貼滿 ROI 比例框，FILL_CENTER 中心裁切後視圖座標＝ROI 局部座標。
            return ViewPoint(x, y)
        }
        // 原生預覽: PreviewView 被放大成顯示全幅尺寸並以負偏移讓 display ROI 落在取景框。
        val roi = spec.displayNormalizedRect(rotationDegrees, isMirrored)
        val viewX = (roi.left + x * roi.width).coerceIn(0f, 1f)
        val viewY = (roi.top + y * roi.height).coerceIn(0f, 1f)
        return ViewPoint(viewX, viewY)
    }
}
