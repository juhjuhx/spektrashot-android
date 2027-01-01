package com.spektrashoot.app.camera

import android.content.Context
import android.util.Log

/**
 * R8.4 拍攝輸出模式。裝置能力不足時一律退回 [JPEG_ONLY]。
 */
enum class CaptureMode {
    JPEG_ONLY,
    RAW_ONLY,
    RAW_PLUS_JPEG
}

/**
 * 裝置 RAW/DNG 能力探測。
 *
 * 設計原則（見 docs/R8_REVIEW_FINDINGS.md R8-F10）：
 *  - 只回報「真的能拿到 RAW_SENSOR 輸出流」的結果，不做樂觀假設。
 *  - ImageReader 建立失敗（HAL 不支援該尺寸）代表裝置在此組態下不可用，
 *    必須誠實回報，讓 UI 退回 JPEG，而不是等使用者按下快門才失敗。
 *  - R11 A：探測必須綁定「同一個實際 camera ID」，不再用 lens facing
 *    取同朝向第一顆鏡頭。指定鏡頭沒有 RAW 就明示不支援，不靜默換鏡。
 *  - logical multi-camera 只回報這個 logical ID 的可觀測能力，
 *    physicalCameraId 保留 null（不保證實際輸出的 physical sensor 身分）。
 */
class RawCaptureCapabilities private constructor(
    val supportsRawSensor: Boolean,
    val rawSizes: List<RawSize>,
    val supportsRawPlusJpeg: Boolean,
    val sensorOrientation: Int,
    val physicalCameraId: String?,
    val diagnostic: String,
    val cameraId: String? = null,
    val isLogical: Boolean = false
) {
    /** 依使用者偏好與裝置能力決定實際輸出模式。 */
    fun resolveMode(preferRaw: Boolean, preferRawPlusJpeg: Boolean): CaptureMode = when {
        !supportsRawSensor -> CaptureMode.JPEG_ONLY
        preferRawPlusJpeg && supportsRawPlusJpeg -> CaptureMode.RAW_PLUS_JPEG
        preferRaw -> CaptureMode.RAW_ONLY
        else -> CaptureMode.JPEG_ONLY
    }

    /** 最大 RAW 尺寸，供 Full Export 記憶體預算參考。 */
    val largestRawSize: RawSize?
        get() = rawSizes.maxByOrNull { it.area }

    /** 產生僅變更 diagnostic 的副本（本類別非 data class，使用 private constructor）。 */
    fun copy(diagnostic: String = this.diagnostic): RawCaptureCapabilities = RawCaptureCapabilities(
        supportsRawSensor = supportsRawSensor,
        rawSizes = rawSizes,
        supportsRawPlusJpeg = supportsRawPlusJpeg,
        sensorOrientation = sensorOrientation,
        physicalCameraId = physicalCameraId,
        diagnostic = diagnostic,
        cameraId = cameraId,
        isLogical = isLogical
    )

    companion object {
        private const val TAG = "SpektraRawCaps"

        private val EMPTY = RawCaptureCapabilities(
            supportsRawSensor = false,
            rawSizes = emptyList(),
            supportsRawPlusJpeg = false,
            sensorOrientation = 0,
            physicalCameraId = null,
            diagnostic = "UNPROBED"
        )

        fun unprobed(): RawCaptureCapabilities = EMPTY

        /**
         * R11 A：純資料探測（JVM 可測）。能力事實必須來自同一個 camera ID。
         */
        fun probe(facts: RawDngCameraFacts): RawCaptureCapabilities {
            val cameraId = facts.cameraId
            val logical = facts.isLogical
            val reportedPhysicalId = if (logical) null else cameraId
            if (!facts.hasRawCapability) {
                return RawCaptureCapabilities(
                    supportsRawSensor = false,
                    rawSizes = emptyList(),
                    supportsRawPlusJpeg = false,
                    sensorOrientation = facts.sensorOrientation,
                    physicalCameraId = null,
                    diagnostic = "RAW_SENSOR_NOT_DECLARED(camera=$cameraId, logical=$logical)",
                    cameraId = cameraId,
                    isLogical = logical
                )
            }
            val sizes = facts.rawSizes.sortedByDescending { it.area }
            if (sizes.isEmpty()) {
                return RawCaptureCapabilities(
                    supportsRawSensor = false,
                    rawSizes = emptyList(),
                    supportsRawPlusJpeg = false,
                    sensorOrientation = facts.sensorOrientation,
                    physicalCameraId = null,
                    diagnostic = "RAW_SENSOR_SIZE_UNAVAILABLE(camera=$cameraId, logical=$logical)",
                    cameraId = cameraId,
                    isLogical = logical
                )
            }
            return RawCaptureCapabilities(
                supportsRawSensor = true,
                rawSizes = sizes,
                supportsRawPlusJpeg = facts.hasJpegSizes,
                sensorOrientation = facts.sensorOrientation,
                physicalCameraId = reportedPhysicalId,
                diagnostic = "RAW_OK(camera=$cameraId, logical=$logical, " +
                    "${sizes.size} sizes, max=${sizes.first().width}x${sizes.first().height})",
                cameraId = cameraId,
                isLogical = logical
            )
        }

        /**
         * R11 A：以「實際綁定／選定的 camera ID」探測 RAW 能力。
         * 純讀 characteristics，不開相機。若該 ID 不存在或沒有 RAW，
         * 明確回報失敗原因，絕不退回同朝向的其他鏡頭。
         */
        fun probe(context: Context, cameraId: String): RawCaptureCapabilities {
            if (cameraId.isBlank()) {
                return EMPTY.copy(diagnostic = "CAMERA_ID_REQUIRED")
            }
            return try {
                val facts = RawCameraControlReader.read(context, cameraId)
                    ?: return EMPTY.copy(
                        diagnostic = "CAMERA_CHARACTERISTICS_UNAVAILABLE(camera=$cameraId)"
                    )
                probe(facts)
            } catch (e: Throwable) {
                Log.w(TAG, "RAW 能力探測失敗($cameraId): ${e.message}")
                EMPTY.copy(diagnostic = "PROBE_ERROR(camera=$cameraId): ${e.javaClass.simpleName}: ${e.message}")
            }
        }
    }
}
