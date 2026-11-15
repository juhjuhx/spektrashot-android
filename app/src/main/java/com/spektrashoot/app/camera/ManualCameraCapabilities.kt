package com.spektrashoot.app.camera

/**
 * R9.8-C3-01 — 單一 Camera ID 的手動控制能力事實。
 *
 * 這個型別只裝「從 CameraCharacteristics 讀到的事實」，不裝任何推測。
 * 它刻意不 import `android.hardware.camera2.*`，所以可以在純 JVM 測試裡
 * 用任意數值建構與驗證；真正的讀取在 [ManualCameraCapabilityReader]。
 *
 * ## 為什麼要這個型別
 *
 * 專案原本只把 `MANUAL_SENSOR` 當成一個布林旗標塞進 `description` 字串
 * （CameraCapabilityScanner.kt:98-100, :201），從來沒有把 ISO 範圍、
 * 曝光時間範圍、對焦距離上限讀出來過。於是「這台相機能不能手動」與
 * 「手動的合法區間是多少」是兩個都沒答案的問題。
 *
 * ## 不變式（用 init 強制，不是靠註解）
 *
 * `supportsManualSensor == false` ⇒ `isoRange == null && exposureTimeRangeNs == null`。
 *
 * 這條規則存在的理由是它會擋掉一個很自然的錯誤：為了讓 UI 有東西顯示，
 * 給不支援的鏡頭填入「看起來合理」的 ISO 100-3200。那樣填出來的數字
 * 沒有任何硬體依據，而且會讓 UI 顯示可調、實際送出必然失敗的手動請求。
 * 寧可 null，也不要假值。
 *
 * 反方向**不**強制：支援 MANUAL_SENSOR 但 HAL 沒回報範圍時，
 * 對應的 range 保持 null，policy 會把該控制判為 UNSUPPORTED。
 * 對一個有問題的 HAL 直接丟例外會讓整個相機打不開，那是更糟的失敗。
 */
data class ManualCameraCapabilities(
    /** 這份能力所屬的 Camera ID（logical 或 physical，依實際讀取對象）。 */
    val cameraId: String,
    /** 是否為 logical multi-camera。 */
    val isLogical: Boolean,
    /** logical camera 底下的 physical camera IDs；非 logical 時為空。 */
    val physicalCameraIds: List<String>,
    /** `REQUEST_AVAILABLE_CAPABILITIES` 含 MANUAL_SENSOR。 */
    val supportsManualSensor: Boolean,
    /** `SENSOR_INFO_SENSITIVITY_RANGE`（ISO）。null = 沒有可信範圍。 */
    val isoRange: IntRange?,
    /** `SENSOR_INFO_EXPOSURE_TIME_RANGE`（奈秒）。null = 沒有可信範圍。 */
    val exposureTimeRangeNs: LongRange?,
    /** `SENSOR_INFO_MAX_FRAME_DURATION`（奈秒）。null = 未回報。 */
    val maxFrameDurationNs: Long?,
    /**
     * `LENS_INFO_MINIMUM_FOCUS_DISTANCE`（屈光度）。
     * 0 表示固定對焦（只能對無限遠）；null 表示未回報。
     */
    val minFocusDistanceDiopters: Float?,
    /** `CONTROL_AF_AVAILABLE_MODES` 的原始值集合。 */
    val afAvailableModes: Set<Int>,
    /** `CONTROL_AE_AVAILABLE_MODES` 的原始值集合。 */
    val aeAvailableModes: Set<Int>,
    /** 給診斷用的簡短說明；不參與任何判斷。 */
    val diagnostic: String = ""
) {

    init {
        require(!(!supportsManualSensor && (isoRange != null || exposureTimeRangeNs != null))) {
            "ManualCameraCapabilities($cameraId): 不支援 MANUAL_SENSOR 的鏡頭不得帶 ISO/曝光範圍 " +
                "(isoRange=$isoRange, exposureTimeRangeNs=$exposureTimeRangeNs)。" +
                "填入沒有硬體依據的數字會讓 UI 顯示一個必然失敗的可調區間。"
        }
        isoRange?.let {
            require(it.first > 0 && it.last >= it.first) {
                "ManualCameraCapabilities($cameraId): isoRange 不合法 $it"
            }
        }
        exposureTimeRangeNs?.let {
            require(it.first > 0L && it.last >= it.first) {
                "ManualCameraCapabilities($cameraId): exposureTimeRangeNs 不合法 $it"
            }
        }
        maxFrameDurationNs?.let {
            require(it > 0L) { "ManualCameraCapabilities($cameraId): maxFrameDurationNs 必須為正，得到 $it" }
        }
        minFocusDistanceDiopters?.let {
            require(it >= 0f) {
                "ManualCameraCapabilities($cameraId): minFocusDistanceDiopters 不得為負，得到 $it"
            }
        }
    }

    /**
     * 手動曝光是否**真的**可用。
     *
     * 只有 MANUAL_SENSOR 是不夠的：請求時要送 `CONTROL_AE_MODE_OFF`，
     * 而那是 `CONTROL_AE_AVAILABLE_MODES` 的事。兩者都成立才算可用。
     */
    val canControlExposure: Boolean
        get() = supportsManualSensor &&
            isoRange != null &&
            exposureTimeRangeNs != null &&
            aeAvailableModes.contains(AE_MODE_OFF)

    /**
     * 手動對焦是否**真的**可用。
     *
     * 同樣要兩個條件：`CONTROL_AF_MODE_OFF` 必須在可用清單裡，
     * 而且鏡頭要有可變對焦距離（固定對焦鏡頭的 minFocusDistance 是 0，
     * 送 LENS_FOCUS_DISTANCE 沒有意義）。
     */
    val canControlFocus: Boolean
        get() = afAvailableModes.contains(AF_MODE_OFF) &&
            minFocusDistanceDiopters != null &&
            minFocusDistanceDiopters > 0f

    /** 最短對焦距離（公尺）。屈光度 0 或 null 時為 null。 */
    val nearestFocusDistanceM: Float?
        get() = minFocusDistanceDiopters?.takeIf { it > 0f }?.let { 1f / it }

    companion object {
        // 這些常數刻意複製自 android.hardware.camera2.CaptureRequest，
        // 而不是直接引用。理由：這個檔案要在純 JVM 測試裡被建構，
        // 而 unit test 的 android.jar 是 stub —— 常數讀得到，但任何
        // 依賴 Android 執行期的呼叫都不行。用 const 讓它與執行期解耦，
        // 同時由 ManualCameraCapabilityReaderTest 對照真常數確保一致。
        const val AE_MODE_OFF: Int = 0
        const val AF_MODE_OFF: Int = 0

        /** 完全沒有能力資訊時的誠實值。 */
        fun unsupported(cameraId: String, diagnostic: String): ManualCameraCapabilities =
            ManualCameraCapabilities(
                cameraId = cameraId,
                isLogical = false,
                physicalCameraIds = emptyList(),
                supportsManualSensor = false,
                isoRange = null,
                exposureTimeRangeNs = null,
                maxFrameDurationNs = null,
                minFocusDistanceDiopters = null,
                afAvailableModes = emptySet(),
                aeAvailableModes = emptySet(),
                diagnostic = diagnostic
            )
    }
}
