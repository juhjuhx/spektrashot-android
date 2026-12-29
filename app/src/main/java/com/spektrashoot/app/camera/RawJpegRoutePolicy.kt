package com.spektrashoot.app.camera

/**
 * R5 / B3(i) — CameraX 公開 RAW / RAW+JPEG 路由策略（純 Kotlin，JVM 可測）。
 *
 * 背景：在 vc42 之前，RAW 與 RAW+JPEG 模式一律走 `captureRawDng`（Camera2
 * `DngCaptureSession`），該路徑必須先 `unbindAll()` 再獨佔開相機，屬於 fallback。
 * CameraX 1.6.2 的公開 `ImageCapture` 已支援：
 *   - `OUTPUT_FORMAT_RAW`      → 只輸出 RAW_SENSOR（DNG）
 *   - `OUTPUT_FORMAT_RAW_JPEG` → 同時輸出 RAW_SENSOR + JPEG（雙 callback、任意順序）
 * 但「只有廣告的能力才能設」：`ImageCapture.Builder.setOutputFormat` 只接受
 * `ImageCapture.getImageCaptureCapabilities(cameraInfo).supportedOutputFormats`
 * 宣告的值，否則 `bindToLifecycle` 會拋例外。
 *
 * 本策略只決定「該走哪條路由」與「builder 要設哪個 outputFormat」；不觸碰
 * Android 類別，方便逐條驗證真值表。任何降級都會帶非 null 的 `downgradeReason`，
 * 絕不把 JPEG 標成 RAW、也不在沒宣告時假裝 CameraX RAW 可用。
 */
object RawJpegRoutePolicy {

    enum class Route {
        /** CameraX 同一次 takePicture 同時交付 RAW_SENSOR + JPEG（OUTPUT_FORMAT_RAW_JPEG）。 */
        CAMERAX_RAW_JPEG,

        /** CameraX 只交付 RAW_SENSOR（OUTPUT_FORMAT_RAW）。 */
        CAMERAX_RAW,

        /** 既有 Camera2 + DngCaptureSession 獨佔路徑（需 unbindAll，僅產 DNG）。 */
        CAMERA2_DNG_FALLBACK,

        /** 維持標準 JPEG（未要求 RAW，或鏡頭沒有 RAW 能力而被降級）。 */
        JPEG_ONLY
    }

    data class Plan(
        val route: Route,
        /** 傳給 `ImageCapture.Builder.setOutputFormat` 的值；null = 不設定（預設 JPEG）。 */
        val outputFormat: Int?,
        val label: String,
        /** 非 null 表示此決策相對使用者要求有所降級／改道，內容為誠實原因。 */
        val downgradeReason: String? = null,
        val requestsRaw: Boolean = false,
        /** true = 預期同時取得 JPEG 伴生檔（CameraX RAW_JPEG 或 RAW 模式下的替代路由）。 */
        val requestsJpegCompanion: Boolean = false
    )

    const val REASON_NO_RAW_CAPABILITY = "目前鏡頭未宣告 RAW_SENSOR 能力；維持 JPEG"
    const val REASON_RAW_NOT_ADVERTISED =
        "CameraX 未宣告 OUTPUT_FORMAT_RAW；RAW 路徑退回 Camera2 + DngCreator"
    const val REASON_RAW_JPEG_NOT_ADVERTISED =
        "CameraX 未宣告 OUTPUT_FORMAT_RAW_JPEG；沿用 Camera2 + DngCreator 單獨交付 DNG（JPEG 伴生檔 DEVICE_PENDING）"
    const val REASON_RAW_JPEG_FALLBACK_TO_RAW =
        "CameraX 未宣告 OUTPUT_FORMAT_RAW_JPEG；改以 OUTPUT_FORMAT_RAW 只交付 DNG（JPEG 伴生檔 DEVICE_PENDING）"
    const val REASON_QUERY_FAILED =
        "QUERY_FAILED: 無法取得 ImageCaptureCapabilities，不假設 CameraX RAW 可用；退回 Camera2 + DngCreator"
    const val REASON_RAW_ONLY_MODE_USES_RAW_JPEG =
        "CameraX 未宣告 OUTPUT_FORMAT_RAW；改用 OUTPUT_FORMAT_RAW_JPEG（同時取得 JPEG 伴生檔）"

    /**
     * @param mode 已經過 [CaptureQualityPolicy] 降級後的有效模式（`decision.mode`）
     * @param supportsRawSensor 目前鏡頭是否宣告 RAW_SENSOR（`lens.supportedRawFormats` 非空）
     * @param advertisedFormats `ImageCaptureCapabilities.supportedOutputFormats`；null = 查詢失敗
     * @param queryFailed 能力查詢是否失敗（與 advertisedFormats == null 對應，但明示區分）
     */
    @Suppress("UNUSED_PARAMETER")
    fun decide(
        mode: QualityMode,
        supportsRawSensor: Boolean,
        advertisedFormats: Set<Int>?,
        queryFailed: Boolean = false
    ): Plan {
        if (mode != QualityMode.RAW && mode != QualityMode.RAW_PLUS_JPEG &&
            mode != QualityMode.MAX_RESOLUTION
        ) {
            return Plan(Route.JPEG_ONLY, null, "jpeg")
        }
        if (!supportsRawSensor) {
            return Plan(
                route = Route.JPEG_ONLY,
                outputFormat = null,
                label = "jpeg",
                downgradeReason = REASON_NO_RAW_CAPABILITY
            )
        }
        if (mode == QualityMode.MAX_RESOLUTION) {
            // MAX_RESOLUTION 走 Camera2 DNG（SENSOR_PIXEL_MODE_MAXIMUM_RESOLUTION），維持既有路徑。
            return Plan(
                route = Route.CAMERA2_DNG_FALLBACK,
                outputFormat = null,
                label = "dng(camera2-max-res)",
                requestsRaw = true
            )
        }
        val formats = advertisedFormats
        if (queryFailed || formats == null) {
            return Plan(
                route = Route.CAMERA2_DNG_FALLBACK,
                outputFormat = null,
                label = "dng(camera2)",
                downgradeReason = REASON_QUERY_FAILED,
                requestsRaw = true
            )
        }
        val advertisesRaw = formats.contains(OutputFormatPolicy.OUTPUT_FORMAT_RAW)
        val advertisesRawJpeg = formats.contains(OutputFormatPolicy.OUTPUT_FORMAT_RAW_JPEG)

        return when (mode) {
            QualityMode.RAW -> when {
                advertisesRaw -> Plan(
                    route = Route.CAMERAX_RAW,
                    outputFormat = OutputFormatPolicy.OUTPUT_FORMAT_RAW,
                    label = "dng(camerax-raw)",
                    requestsRaw = true
                )
                advertisesRawJpeg -> Plan(
                    route = Route.CAMERAX_RAW_JPEG,
                    outputFormat = OutputFormatPolicy.OUTPUT_FORMAT_RAW_JPEG,
                    label = "dng(camerax-raw-jpeg)",
                    downgradeReason = REASON_RAW_ONLY_MODE_USES_RAW_JPEG,
                    requestsRaw = true,
                    requestsJpegCompanion = true
                )
                else -> Plan(
                    route = Route.CAMERA2_DNG_FALLBACK,
                    outputFormat = null,
                    label = "dng(camera2)",
                    downgradeReason = REASON_RAW_NOT_ADVERTISED,
                    requestsRaw = true
                )
            }
            QualityMode.RAW_PLUS_JPEG -> when {
                advertisesRawJpeg -> Plan(
                    route = Route.CAMERAX_RAW_JPEG,
                    outputFormat = OutputFormatPolicy.OUTPUT_FORMAT_RAW_JPEG,
                    label = "dng+jpeg(camerax)",
                    requestsRaw = true,
                    requestsJpegCompanion = true
                )
                advertisesRaw -> Plan(
                    route = Route.CAMERAX_RAW,
                    outputFormat = OutputFormatPolicy.OUTPUT_FORMAT_RAW,
                    label = "dng(camerax-raw)",
                    downgradeReason = REASON_RAW_JPEG_FALLBACK_TO_RAW,
                    requestsRaw = true
                )
                else -> Plan(
                    route = Route.CAMERA2_DNG_FALLBACK,
                    outputFormat = null,
                    label = "dng(camera2)",
                    downgradeReason = REASON_RAW_JPEG_NOT_ADVERTISED,
                    requestsRaw = true
                )
            }
            else -> Plan(Route.JPEG_ONLY, null, "jpeg")
        }
    }

    /** 是否為「走 CameraX ImageCapture」的 RAW 路由（需要套用 outputFormat）。 */
    fun isCameraXRaw(plan: Plan): Boolean =
        plan.route == Route.CAMERAX_RAW || plan.route == Route.CAMERAX_RAW_JPEG

    /** 是否必須使用既有 Camera2 + DngCaptureSession 路徑。 */
    fun requiresCamera2Dng(plan: Plan): Boolean = plan.route == Route.CAMERA2_DNG_FALLBACK
}
