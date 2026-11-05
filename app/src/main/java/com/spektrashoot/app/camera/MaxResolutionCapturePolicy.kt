package com.spektrashoot.app.camera

/**
 * R9.3 slice 2 — honest SENSOR_PIXEL_MODE capture policy.
 *
 * Pure Kotlin (no Android classes) so the truth table is JVM-testable. The
 * Android side (DngCaptureSession / CameraManager) supplies real
 * CameraCharacteristics facts and reads the real CaptureResult; this object
 * only decides what MAY be requested and whether the result CONFIRMS it.
 *
 * Never claim a full-resolution capture when the HAL stayed in the default
 * binned mode — that would be a "50MP" label on a 12MP interpolated frame.
 */
object MaxResolutionCapturePolicy {

    // Verified with javap on android-36: CameraMetadata
    const val SENSOR_PIXEL_MODE_DEFAULT = 0
    const val SENSOR_PIXEL_MODE_MAXIMUM_RESOLUTION = 1
    const val MODE_DEFAULT = "DEFAULT"
    const val MODE_MAXIMUM_RESOLUTION = "MAXIMUM_RESOLUTION"

    data class Request(
        val useMaximumResolution: Boolean,
        val captureRequestValue: Int?,
        val label: String,
        /** Non-null when the request was refused — the honest reason, not a silent fallback. */
        val reason: String? = null
    )

    data class Verification(val verified: Boolean, val reason: String? = null)

    fun request(
        pixelMode: String,
        capabilityDeclared: Boolean = false,
        maxResRawSizes: List<String> = emptyList()
    ): Request {
        if (pixelMode != MODE_MAXIMUM_RESOLUTION) {
            return Request(useMaximumResolution = false, captureRequestValue = null, label = MODE_DEFAULT)
        }
        if (!capabilityDeclared) {
            return Request(
                useMaximumResolution = false,
                captureRequestValue = null,
                label = MODE_DEFAULT,
                reason = "ULTRA_HIGH_RESOLUTION_SENSOR capability not declared"
            )
        }
        if (largestMaxResRawSize(maxResRawSizes) == null) {
            return Request(
                useMaximumResolution = false,
                captureRequestValue = null,
                label = MODE_DEFAULT,
                reason = "MAX_RES_RAW_SIZE unavailable in maximum-resolution stream map"
            )
        }
        return Request(
            useMaximumResolution = true,
            captureRequestValue = SENSOR_PIXEL_MODE_MAXIMUM_RESOLUTION,
            label = MODE_MAXIMUM_RESOLUTION
        )
    }

    /**
     * The CaptureResult's SENSOR_PIXEL_MODE is the ONLY authority on what the
     * sensor actually did. An absent key (older HAL) or a DEFAULT value while
     * MAXIMUM was requested means the frame must NOT be labeled max-res.
     */
    fun verifyCaptureResult(requestedMax: Boolean, resultPixelMode: Int?): Verification {
        if (!requestedMax) return Verification(verified = true)
        if (resultPixelMode == null) {
            return Verification(false, "PIXEL_MODE_ABSENT: CaptureResult has no SENSOR_PIXEL_MODE")
        }
        if (resultPixelMode != SENSOR_PIXEL_MODE_MAXIMUM_RESOLUTION) {
            return Verification(false, "PIXEL_MODE_MISMATCH: requested MAXIMUM, HAL reported $resultPixelMode")
        }
        return Verification(verified = true)
    }

    /** Largest "WxH" string by pixel count; malformed/null entries are ignored. */
    fun largestMaxResRawSize(sizes: List<String?>): String? = sizes
        .mapNotNull { raw ->
            val s = raw ?: return@mapNotNull null
            val parts = s.split('x')
            if (parts.size != 2) return@mapNotNull null
            val w = parts[0].toLongOrNull() ?: return@mapNotNull null
            val h = parts[1].toLongOrNull() ?: return@mapNotNull null
            if (w <= 0L || h <= 0L) return@mapNotNull null
            Triple(s, w, h)
        }
        .maxByOrNull { it.second * it.third }
        ?.first
}
