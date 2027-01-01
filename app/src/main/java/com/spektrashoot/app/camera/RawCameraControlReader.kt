package com.spektrashoot.app.camera

import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager as SystemCameraManager
import android.hardware.camera2.CaptureRequest
import android.os.Build
import android.util.Log

/**
 * R11 A：從「同一個 camera ID」的 CameraCharacteristics 讀出 RAW/DNG
 * 可觀測能力（zoom/crop、EV、手動曝光、torch）。
 *
 * 這裡只讀 HAL 實際宣告的值；任何欄位讀不到就回 null，不填猜測值。
 * logical multi-camera 的 physicalCameraIds 只是參考，回報能力仍以
 * 這個 logical camera ID 的 measurable 值為準，不保證實體感測器身分。
 */
object RawCameraControlReader {
    private const val TAG = "SpektraRawFacts"

    fun read(context: Context, cameraId: String): RawDngCameraFacts? {
        val manager = context.getSystemService(Context.CAMERA_SERVICE) as? SystemCameraManager
            ?: return null
        return try {
            val chars = manager.getCameraCharacteristics(cameraId)
            val physicalIds = if (Build.VERSION.SDK_INT >= 28) {
                try {
                    chars.physicalCameraIds.toList()
                } catch (_: Throwable) {
                    emptyList()
                }
            } else emptyList()
            read(cameraId, chars, physicalIds)
        } catch (e: Throwable) {
            Log.w(TAG, "讀取 $cameraId characteristics 失敗: ${e.message}")
            null
        }
    }

    fun read(
        cameraId: String,
        chars: CameraCharacteristics,
        physicalCameraIds: List<String> = emptyList()
    ): RawDngCameraFacts {
        val capabilities = safe(chars, CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: IntArray(0)
        val hasRaw = capabilities.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_RAW)
        val isLogical = capabilities.contains(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA)
        val map = safe(chars, CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        val rawSizes = try {
            map?.getOutputSizes(ImageFormat.RAW_SENSOR)
                ?.map { RawSize(it.width, it.height) }
                ?.sortedByDescending { it.area }
                ?: emptyList()
        } catch (_: Throwable) {
            emptyList()
        }
        val jpegSizes = try {
            map?.getOutputSizes(ImageFormat.JPEG)?.toList() ?: emptyList()
        } catch (_: Throwable) {
            emptyList()
        }

        val zoomRange = if (Build.VERSION.SDK_INT >= 30) {
            try {
                chars.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)
            } catch (_: Throwable) {
                null
            }
        } else null
        val maxDigitalZoom = safe(chars, CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM)
        val activeArray = safe(chars, CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
        val evRange = safe(chars, CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)
        val evStepRational = safe(chars, CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)
        val evStep = evStepRational?.let { r ->
            if (r.denominator > 0 && r.numerator > 0) {
                r.numerator.toFloat() / r.denominator.toFloat()
            } else null
        }
        val aeModes = safe(chars, CameraCharacteristics.CONTROL_AE_AVAILABLE_MODES)
        val aeOff = aeModes?.contains(CaptureRequest.CONTROL_AE_MODE_OFF) == true
        val isoRange = safe(chars, CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)?.let { r ->
            if (r.lower > 0 && r.upper >= r.lower) r.lower..r.upper else null
        }
        val exposureRange = safe(chars, CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)?.let { r ->
            if (r.lower > 0L && r.upper >= r.lower) r.lower..r.upper else null
        }
        val facing = safe(chars, CameraCharacteristics.LENS_FACING)
        val hasFlash = safe(chars, CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        val sensorOrientation = safe(chars, CameraCharacteristics.SENSOR_ORIENTATION) ?: 0

        val diagnostic = buildString {
            append("camera=").append(cameraId)
            append(",logical=").append(isLogical)
            if (physicalCameraIds.isNotEmpty()) append(",physical=").append(physicalCameraIds.joinToString("/"))
            append(",raw=").append(hasRaw)
            append(",rawSizes=").append(rawSizes.size)
            append(",zoomKey=").append(if (zoomRange != null) "${zoomRange.lower}..${zoomRange.upper}" else "none")
            append(",maxDigitalZoom=").append(maxDigitalZoom)
            append(",activeArray=")
            append(activeArray?.let { "${it.width()}x${it.height()}" } ?: "none")
            append(",ev=")
            append(if (evRange != null) "${evRange.lower}..${evRange.upper}" else "none")
            append(",evStep=").append(evStep)
            append(",aeOff=").append(aeOff)
            append(",flash=").append(hasFlash)
        }

        return RawDngCameraFacts(
            cameraId = cameraId,
            lensFacing = facing,
            isLogical = isLogical,
            physicalCameraIds = physicalCameraIds,
            hasRawCapability = hasRaw,
            rawSizes = rawSizes,
            hasJpegSizes = jpegSizes.isNotEmpty(),
            sensorOrientation = sensorOrientation,
            zoomMinRatio = zoomRange?.lower,
            zoomMaxRatio = zoomRange?.upper,
            zoomRatioKeySupported = zoomRange != null,
            maxDigitalZoom = maxDigitalZoom,
            activeArrayLeft = activeArray?.left ?: 0,
            activeArrayTop = activeArray?.top ?: 0,
            activeArrayWidth = activeArray?.width()?.takeIf { it > 0 },
            activeArrayHeight = activeArray?.height()?.takeIf { it > 0 },
            evLower = evRange?.lower,
            evUpper = evRange?.upper,
            evStep = evStep,
            aeModeOffSupported = aeOff,
            isoRange = isoRange,
            exposureTimeRangeNs = exposureRange,
            hasFlash = hasFlash,
            diagnostic = diagnostic
        )
    }

    private fun <T> safe(chars: CameraCharacteristics, key: CameraCharacteristics.Key<T>): T? =
        try {
            chars.get(key)
        } catch (_: Throwable) {
            null
        }
}
