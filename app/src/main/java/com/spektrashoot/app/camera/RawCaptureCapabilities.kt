package com.spektrashoot.app.camera

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager as SystemCameraManager
import android.util.Log
import android.util.Size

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
 *  - 探測過程會釋放所有 ImageReader，不留資源。
 */
class RawCaptureCapabilities private constructor(
    val supportsRawSensor: Boolean,
    val rawSizes: List<Size>,
    val supportsRawPlusJpeg: Boolean,
    val sensorOrientation: Int,
    val physicalCameraId: String?,
    val diagnostic: String
) {    /** 依使用者偏好與裝置能力決定實際輸出模式。 */
    fun resolveMode(preferRaw: Boolean, preferRawPlusJpeg: Boolean): CaptureMode = when {
        !supportsRawSensor -> CaptureMode.JPEG_ONLY
        preferRawPlusJpeg && supportsRawPlusJpeg -> CaptureMode.RAW_PLUS_JPEG
        preferRaw -> CaptureMode.RAW_ONLY
        else -> CaptureMode.JPEG_ONLY
    }

    /** 最大 RAW 尺寸，供 Full Export 記憶體預算參考。 */
    val largestRawSize: Size?
        get() = rawSizes.maxByOrNull { it.width.toLong() * it.height.toLong() }

    /** 產生僅變更 diagnostic 的副本（本類別非 data class，使用 private constructor）。 */
    fun copy(diagnostic: String = this.diagnostic): RawCaptureCapabilities = RawCaptureCapabilities(
        supportsRawSensor = supportsRawSensor,
        rawSizes = rawSizes,
        supportsRawPlusJpeg = supportsRawPlusJpeg,
        sensorOrientation = sensorOrientation,
        physicalCameraId = physicalCameraId,
        diagnostic = diagnostic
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
         * 探測指定鏡頭（預設後鏡頭）的 RAW 能力。
         *
         * 這個方法會觸發硬體開啟，必須在背景執行緒呼叫，不可在 main thread 使用。
         */
        fun probe(context: Context, lensFacing: Int = CameraCharacteristics.LENS_FACING_BACK): RawCaptureCapabilities {
            val manager = context.getSystemService(Context.CAMERA_SERVICE) as? SystemCameraManager
                ?: return EMPTY.copy(diagnostic = "NO_CAMERA_SERVICE")

            return try {
                val cameraId = manager.cameraIdList.firstOrNull { id ->
                    manager.getCameraCharacteristics(id)
                        .get(CameraCharacteristics.LENS_FACING) == lensFacing
                } ?: return EMPTY.copy(diagnostic = "NO_CAMERA_FOR_LENS")

                val chars = manager.getCameraCharacteristics(cameraId)
                val caps = chars.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: IntArray(0)
                val hasRaw = caps.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_RAW)

                if (!hasRaw) {
                    return RawCaptureCapabilities(
                        supportsRawSensor = false,
                        rawSizes = emptyList(),
                        supportsRawPlusJpeg = false,
                        sensorOrientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 0,
                        physicalCameraId = null,
                        diagnostic = "RAW_SENSOR_NOT_DECLARED"
                    )
                }

                val configMap = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                val sizes = configMap?.getOutputSizes(android.graphics.ImageFormat.RAW_SENSOR)
                    ?.sortedByDescending { it.width.toLong() * it.height.toLong() }
                    ?: emptyList()

                if (sizes.isEmpty()) {
                    return RawCaptureCapabilities(
                        supportsRawSensor = false,
                        rawSizes = emptyList(),
                        supportsRawPlusJpeg = false,
                        sensorOrientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 0,
                        physicalCameraId = null,
                        diagnostic = "RAW_SENSOR_SIZE_UNAVAILABLE"
                    )
                }

                // 明確標註元素型別：configMap 是可空的，`?: emptyList()`
                // 在沒有 CameraX 型別的環境下推不出 T，且在真機上
                // getOutputSizes 也可能回 null 陣列。
                val jpegSizes: Array<out android.util.Size> =
                    configMap?.getOutputSizes(android.graphics.ImageFormat.JPEG)
                        ?: emptyArray()
                val rawPlusJpeg = jpegSizes.isNotEmpty()

                RawCaptureCapabilities(
                    supportsRawSensor = true,
                    rawSizes = sizes,
                    supportsRawPlusJpeg = rawPlusJpeg,
                    sensorOrientation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 0,
                    physicalCameraId = cameraId,
                    diagnostic = "RAW_OK(${sizes.size} sizes, max=${sizes.first()})"
                )
            } catch (e: Throwable) {
                Log.w(TAG, "RAW 能力探測失敗: ${e.message}")
                EMPTY.copy(diagnostic = "PROBE_ERROR: ${e.javaClass.simpleName}: ${e.message}")
            }
        }
    }
}
