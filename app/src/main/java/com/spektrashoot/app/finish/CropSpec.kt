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

    /**
     * C1-LIVE-PREVIEW — 把 normalizedCropRect 投影到「目前顯示方向」的座標系。
     *
     * normalizedCropRect 一直是以感測器輸出的未旋轉座標（寬 > 高）表示；
     * 直握時 PreviewView 與 ViewfinderOverlay 都看到旋轉 90° 後的畫面，
     * 因此裁切矩形必須跟著同一個座標變換：
     *   (left, top, w, h) → (1 - top - h, left, h, w)。
     * 取景器 overlay、即時底片預覽與最後輸出共用這個投影，不各自重算。
     */
    fun displayNormalizedRect(portrait: Boolean): NormalizedRect =
        if (!portrait) {
            normalizedCropRect
        } else {
            NormalizedRect(
                left = (1f - normalizedCropRect.top - normalizedCropRect.height).coerceIn(0f, 1f),
                top = normalizedCropRect.left.coerceIn(0f, 1f),
                width = normalizedCropRect.height.coerceIn(0f, 1f),
                height = normalizedCropRect.width.coerceIn(0f, 1f)
            )
        }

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
            isMirrored: Boolean = false,
            filmFormatAspectW: Float = 0f,
            filmFormatAspectH: Float = 0f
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
            //
            // C1-LIVE-PREVIEW：管線與 [OutputComposition.compose] 一樣，先底片片幅
            // （filmFormatAspect，物理構圖）再輸出比例（targetOption，最終決定），
            // 兩步都委派 AspectRatioPolicy 的唯一幾何，因此取景器 overlay、
            // 即時預覽視窗與最後 JPEG 是同一份裁切。/ 同一份 cropRect。
            var rect = AspectRatioPolicy.CropRect(0, 0, sourceWidth, sourceHeight)
            if (filmFormatAspectW > 0f && filmFormatAspectH > 0f) {
                val format = AspectRatioPolicy.centerCropForAspect(
                    sourceWidth, sourceHeight, filmFormatAspectW, filmFormatAspectH
                )
                if (format.width > 0 && format.height > 0 &&
                    (format.width != sourceWidth || format.height != sourceHeight)
                ) {
                    rect = format
                }
            }
            val inner = AspectRatioPolicy.centerCrop(rect.width, rect.height, targetOption)
            if (inner.width > 0 && inner.height > 0 &&
                (inner.width != rect.width || inner.height != rect.height || inner.left != 0 || inner.top != 0)
            ) {
                rect = AspectRatioPolicy.CropRect(
                    left = rect.left + inner.left,
                    top = rect.top + inner.top,
                    width = inner.width,
                    height = inner.height
                )
            }
            val cropRect = rect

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
