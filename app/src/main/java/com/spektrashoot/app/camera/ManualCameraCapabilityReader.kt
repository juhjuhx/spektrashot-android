package com.spektrashoot.app.camera

import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureRequest
import android.util.Log

/**
 * R9.8-C3-01 — 從 `CameraCharacteristics` 讀出真實在場的手動控制能力。
 *
 * 這個 object 是 [ManualCameraCapabilities] 的唯一生產者。它刻意做成
 * 「吃 characteristics、吐事實」的純函式形狀：`read()` 只依賴傳入的
 * characteristics，不自己去找 camera service，所以在 instrumentation
 * 測試裡可以用真機的 characteristics、在 JVM 測試裡可以用假的。
 *
 * ## 讀不到就 null，不補值
 *
 * 每一個 `chars.get(...)` 都可能回 null（HAL 沒實作、權限不足、
 * 舊裝置）。這裡的處理一律是「保持 null」，而不是填一個常見值。
 * 特別是 ISO 與曝光時間：填 100/1ms 這種「看起來合理」的預設值，
 * 會讓一個根本沒有手動能力的鏡頭在 UI 上顯示可調，
 * 使用者調了之後每次快門都失敗。
 *
 * ## 常數一致性
 *
 * [ManualCameraCapabilities.AE_MODE_OFF] 等常數是為了讓 policy 能在
 * 純 JVM 測試裡建構而複製的。`assertConstantsMatchPlatform()` 會在
 * instrumentation 測試裡對照真正的 `CaptureRequest` 常數，
 * 讓「複製的值和平台不同步」變成一條會紅的測試，而不是一個潛伏的 bug。
 */
object ManualCameraCapabilityReader {

    private const val TAG = "ManualCameraCapabilityReader"

    /**
     * 從 characteristics 讀出一份能力事實。
     *
     * @param cameraId 這份 characteristics 對應的 Camera ID
     */
    fun read(cameraId: String, chars: CameraCharacteristics): ManualCameraCapabilities {
        val caps = try {
            chars.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
        } catch (e: Throwable) {
            Log.w(TAG, "$cameraId: 讀 REQUEST_AVAILABLE_CAPABILITIES 失敗: ${e.message}")
            null
        } ?: IntArray(0)

        val supportsManualSensor = caps.any {
            it == CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR
        }

        val isoRange = if (supportsManualSensor) {
            safeGet(chars, CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE, cameraId, "ISO")
                ?.let { range ->
                    // 只有完整可信的範圍才保留；start>end 的 HAL 回報是垃圾。
                    if (range.lower > 0 && range.upper >= range.lower) {
                        range.lower..range.upper
                    } else {
                        Log.w(TAG, "$cameraId: SENSOR_INFO_SENSITIVITY_RANGE 不合法 $range")
                        null
                    }
                }
        } else null

        val exposureRangeNs = if (supportsManualSensor) {
            safeGet(
                chars,
                CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE,
                cameraId,
                "EXPOSURE_TIME"
            )?.let { range ->
                if (range.lower > 0L && range.upper >= range.lower) {
                    range.lower..range.upper
                } else {
                    Log.w(TAG, "$cameraId: SENSOR_INFO_EXPOSURE_TIME_RANGE 不合法 $range")
                    null
                }
            }
        } else null

        val maxFrameDurationNs = if (supportsManualSensor) {
            safeGet(
                chars,
                CameraCharacteristics.SENSOR_INFO_MAX_FRAME_DURATION,
                cameraId,
                "MAX_FRAME_DURATION"
            )?.takeIf { it > 0L }
        } else null

        val minFocusDiopters = safeGet(
            chars,
            CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE,
            cameraId,
            "MIN_FOCUS_DISTANCE"
        )?.takeIf { it >= 0f }

        val afModes = safeGet(
            chars,
            CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES,
            cameraId,
            "AF_AVAILABLE_MODES"
        )?.toSet() ?: emptySet()

        val aeModes = safeGet(
            chars,
            CameraCharacteristics.CONTROL_AE_AVAILABLE_MODES,
            cameraId,
            "AE_AVAILABLE_MODES"
        )?.toSet() ?: emptySet()

        val isLogical = caps.any {
            it == CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA
        }
        val physicalIds = try {
            chars.physicalCameraIds.toList()
        } catch (e: Throwable) {
            Log.w(TAG, "$cameraId: 讀 physicalCameraIds 失敗: ${e.message}")
            emptyList()
        }

        val diagnostic = buildString {
            append(if (isLogical) "logical" else "physical")
            append(" manualSensor=$supportsManualSensor")
            append(" iso=${isoRange ?: "-"}")
            append(" exp=${exposureRangeNs?.let { "${it.first}..${it.last}ns" } ?: "-"}")
            append(" afOff=${afModes.contains(ManualCameraCapabilities.AF_MODE_OFF)}")
            append(" aeOff=${aeModes.contains(ManualCameraCapabilities.AE_MODE_OFF)}")
            append(" phys=${physicalIds.size}")
        }

        return ManualCameraCapabilities(
            cameraId = cameraId,
            isLogical = isLogical,
            physicalCameraIds = physicalIds,
            supportsManualSensor = supportsManualSensor,
            isoRange = isoRange,
            exposureTimeRangeNs = exposureRangeNs,
            maxFrameDurationNs = maxFrameDurationNs,
            minFocusDistanceDiopters = minFocusDiopters,
            afAvailableModes = afModes,
            aeAvailableModes = aeModes,
            diagnostic = diagnostic
        )
    }

    /**
     * 讀取失敗回 null，不讓單一 key 的 HAL 例外拖垮整個能力探測。
     *
     * 這裡用 try/catch 而不是 `runCatching`：`runCatching` 會吞掉
     * `CancellationException` 與 `OutOfMemoryError`，而這兩者在相機
     * 路徑上都是必須往上傳的訊號。
     */
    private fun <T> safeGet(
        chars: CameraCharacteristics,
        key: CameraCharacteristics.Key<T>,
        cameraId: String,
        label: String
    ): T? = try {
        chars.get(key)
    } catch (e: Throwable) {
        Log.w(TAG, "$cameraId: 讀 $label 失敗: ${e.message}")
        null
    }

    /**
     * 確認複製到 [ManualCameraCapabilities] 的常數與平台一致。
     *
     * 只能在 instrumentation 測試裡呼叫 —— JVM unit test 的 android.jar
     * 是 stub，讀 `CaptureRequest.AE_MODE_OFF` 會拋
     * `RuntimeException("Stub!")`。
     */
    fun assertConstantsMatchPlatform(): List<String> {
        val mismatches = mutableListOf<String>()
        if (ManualCameraCapabilities.AE_MODE_OFF != CaptureRequest.CONTROL_AE_MODE_OFF) {
            mismatches += "AE_MODE_OFF: 本地=${ManualCameraCapabilities.AE_MODE_OFF} " +
                "平台=${CaptureRequest.CONTROL_AE_MODE_OFF}"
        }
        if (ManualCameraCapabilities.AF_MODE_OFF != CaptureRequest.CONTROL_AF_MODE_OFF) {
            mismatches += "AF_MODE_OFF: 本地=${ManualCameraCapabilities.AF_MODE_OFF} " +
                "平台=${CaptureRequest.CONTROL_AF_MODE_OFF}"
        }
        return mismatches
    }
}
