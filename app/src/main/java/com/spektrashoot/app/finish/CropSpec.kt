package com.spektrashoot.app.finish

/**
 * Versioned immutable crop contract across CameraX, Viewfinder Preview,
 * RAW capture, Gallery Import, and Output Export.
 *
 * Implements SPK-P1-005: Single crop authority.
 */
data class CropSpec(
    val version: Int = 1,
    val sourceWidth: Int,
    val sourceHeight: Int,
    val targetOption: AspectRatioPolicy.Option,
    val exifOrientation: Int = 1,
    val sensorRotation: Int = 0,
    val isMirrored: Boolean = false,
    val cropRect: AspectRatioPolicy.CropRect,
    val normalizedCropRect: NormalizedRect
) {
    /**
     * Normalized coordinates in [0.0..1.0] for viewfinder overlay projection.
     */
    data class NormalizedRect(
        val left: Float,
        val top: Float,
        val width: Float,
        val height: Float
    ) {
        val right: Float get() = left + width
        val bottom: Float get() = top + height
    }

    val requiresCrop: Boolean
        get() = cropRect.width < sourceWidth || cropRect.height < sourceHeight

    companion object {
        /**
         * Pure function: calculates the authoritative crop specification for any source
         * image dimensions and target aspect ratio.
         */
        fun calculate(
            sourceWidth: Int,
            sourceHeight: Int,
            targetOption: AspectRatioPolicy.Option,
            exifOrientation: Int = 1,
            sensorRotation: Int = 0,
            isMirrored: Boolean = false
        ): CropSpec {
            if (sourceWidth <= 0 || sourceHeight <= 0) {
                val zeroRect = AspectRatioPolicy.CropRect(0, 0, 0, 0)
                val zeroNorm = NormalizedRect(0f, 0f, 0f, 0f)
                return CropSpec(
                    sourceWidth = 0,
                    sourceHeight = 0,
                    targetOption = targetOption,
                    cropRect = zeroRect,
                    normalizedCropRect = zeroNorm
                )
            }

            // R97-08 — 單一裁切權威（SPK-P1-005）。
            //
            // 這裡**不得**再寫一份幾何。過去本檔自己重寫了一份中心裁切，
            // 且 epsilon 用 0.001f，而 AspectRatioPolicy.centerCrop() 用
            // 0.0001f。於是 4001×4000 的來源在目標 1:1 時：
            //   CropSpec 認為「比例已相同、不需裁切」→ 取景器遮罩顯示無裁切
            //   AspectRatioPolicy 認為需裁切 → 匯出 JPEG 實際被裁成 4000×4000
            // 取景器導引與成片因此不一致。現在一律委派，兩者不可能再分岐。
            val cropRect: AspectRatioPolicy.CropRect =
                AspectRatioPolicy.centerCrop(sourceWidth, sourceHeight, targetOption)

            val normRect = NormalizedRect(
                left = cropRect.left.toFloat() / sourceWidth.toFloat(),
                top = cropRect.top.toFloat() / sourceHeight.toFloat(),
                width = cropRect.width.toFloat() / sourceWidth.toFloat(),
                height = cropRect.height.toFloat() / sourceHeight.toFloat()
            )

            return CropSpec(
                sourceWidth = sourceWidth,
                sourceHeight = sourceHeight,
                targetOption = targetOption,
                exifOrientation = exifOrientation,
                sensorRotation = sensorRotation,
                isMirrored = isMirrored,
                cropRect = cropRect,
                normalizedCropRect = normRect
            )
        }
    }
}
