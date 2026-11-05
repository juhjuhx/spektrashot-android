package com.spektrashoot.app.camera

/**
 * R9.3 slice 3 — honest CameraX output-format policy.
 *
 * Pure Kotlin (no Android classes) so the truth table is JVM-testable. The real
 * capability query (`ImageCapture.getImageCaptureCapabilities(cameraInfo)
 * .supportedOutputFormats`) happens in CameraManager; this object only decides
 * what MAY be requested. Never label a JPEG as "Ultra HDR" when the pipeline
 * did not advertise OUTPUT_FORMAT_JPEG_ULTRA_HDR, and never conflate
 * "query failed" with "hardware does not support it".
 *
 * Verified with javap on camera-core 1.6.2:
 *   OUTPUT_FORMAT_JPEG=0, OUTPUT_FORMAT_JPEG_ULTRA_HDR=1,
 *   OUTPUT_FORMAT_RAW=2, OUTPUT_FORMAT_RAW_JPEG=3.
 */
object OutputFormatPolicy {

    const val OUTPUT_FORMAT_JPEG = 0
    const val OUTPUT_FORMAT_JPEG_ULTRA_HDR = 1
    const val OUTPUT_FORMAT_RAW = 2
    const val OUTPUT_FORMAT_RAW_JPEG = 3

    enum class Status {
        NOT_REQUESTED,
        APPLIED,
        UNSUPPORTED,
        QUERY_FAILED,
        RAW_PATH_TAKES_PRECEDENCE
    }

    data class Resolution(
        val status: Status,
        /** Value passed to ImageCapture.Builder.setOutputFormat(), or null = leave default JPEG. */
        val builderOutputFormat: Int?,
        val label: String,
        /** Non-null for any non-APPLIED outcome; the honest reason, never a silent fake. */
        val reason: String? = null
    )

    fun resolve(
        requested: Boolean,
        advertisedFormats: Set<Int>?,
        queryFailed: Boolean,
        requiresDngPath: Boolean
    ): Resolution {
        // The real RAW/DNG path (Camera2 + DngCreator) always wins: there is no
        // valid "Ultra HDR DNG" combination in the public API.
        if (requiresDngPath) {
            return Resolution(Status.RAW_PATH_TAKES_PRECEDENCE, null, "dng",
                "真 RAW/DNG 路徑優先，不套用 Ultra HDR JPEG 輸出格式")
        }
        if (!requested) {
            return Resolution(Status.NOT_REQUESTED, null, "jpeg")
        }
        // Distinguish "could not ask" from "asked and got a negative answer".
        if (queryFailed || advertisedFormats == null) {
            return Resolution(Status.QUERY_FAILED, null, "jpeg",
                "QUERY_FAILED: 無法取得 ImageCaptureCapabilities，不假設硬體不支援 (DEVICE_PENDING)")
        }
        if (!advertisedFormats.contains(OUTPUT_FORMAT_JPEG_ULTRA_HDR)) {
            return Resolution(Status.UNSUPPORTED, null, "jpeg",
                "OUTPUT_FORMAT_JPEG_ULTRA_HDR 未由目前 pipeline 宣告 (DEVICE_PENDING)；維持標準 JPEG")
        }
        return Resolution(Status.APPLIED, OUTPUT_FORMAT_JPEG_ULTRA_HDR, "jpeg(ultra-hdr)")
    }

    /** Stable, human-readable list for Diagnostics JSON; null = never queried. */
    fun supportedFormatsLabel(formats: Set<Int>?): String {
        if (formats == null) return "NOT_QUERIED"
        if (formats.isEmpty()) return "EMPTY"
        return formats.sorted().joinToString(", ") { v ->
            when (v) {
                OUTPUT_FORMAT_JPEG -> "JPEG"
                OUTPUT_FORMAT_JPEG_ULTRA_HDR -> "JPEG_ULTRA_HDR"
                OUTPUT_FORMAT_RAW -> "RAW"
                OUTPUT_FORMAT_RAW_JPEG -> "RAW_JPEG"
                else -> "UNKNOWN($v)"
            }
        }
    }
}
