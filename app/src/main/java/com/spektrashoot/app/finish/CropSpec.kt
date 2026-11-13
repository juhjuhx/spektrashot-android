package com.spektrashoot.app.finish

import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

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

            val targetRatio = AspectRatioPolicy.ratio(targetOption)
            val cropRect: AspectRatioPolicy.CropRect = if (targetRatio == null) {
                // STOCK: no cropping
                AspectRatioPolicy.CropRect(0, 0, sourceWidth, sourceHeight)
            } else {
                val curRatio = sourceWidth.toFloat() / sourceHeight.toFloat()
                if (abs(curRatio - targetRatio) < 0.001f) {
                    AspectRatioPolicy.CropRect(0, 0, sourceWidth, sourceHeight)
                } else if (curRatio > targetRatio) {
                    // Source is wider than target -> crop left and right
                    val targetW = min(sourceWidth, (sourceHeight * targetRatio).roundToInt().coerceAtLeast(1))
                    val x = (sourceWidth - targetW) / 2
                    AspectRatioPolicy.CropRect(x, 0, targetW, sourceHeight)
                } else {
                    // Source is taller than target -> crop top and bottom
                    val targetH = min(sourceHeight, (sourceWidth / targetRatio).roundToInt().coerceAtLeast(1))
                    val y = (sourceHeight - targetH) / 2
                    AspectRatioPolicy.CropRect(0, y, sourceWidth, targetH)
                }
            }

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
