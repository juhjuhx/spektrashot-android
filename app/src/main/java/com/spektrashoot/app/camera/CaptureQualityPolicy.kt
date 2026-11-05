package com.spektrashoot.app.camera

import androidx.camera.core.ImageCapture

/**
 * 拍攝品質策略 — 依目前鏡頭能力與使用者模式決定 ImageCapture 的實際設定。
 *
 * 品質模式（任務規格 §6.1）：
 *   AUTO           預設。MINIMIZE_LATENCY，不強制 RAW、不强制 extension。
 *   MAX_QUALITY    最大品質 JPEG（MAXIMIZE_QUALITY）。
 *   RAW / RAW_JPEG 僅在「目前選中鏡頭宣告 RAW」時開放；不支持的裝置
 *                  誠實退回 JPEG，並回報原因。
 *   MANUAL         僅在 LIMITED 以上（非 LEGACY）開放手動曝光；
 *                  LEGACY 裝置上呼叫端必須隱藏此選項。
 *
 * 硬性規則：
 *  - 能力探測針對「目前選中的鏡頭」，不是永遠看第一個後置 ID。
 *  - 不假設所有手機有相同 OEM 功能；Night/HDR extension 只有在
 *    CameraX Extensions loader 回報支持時才開啟（本輪先保留欄位，
 *    實際 loader 查詢屬 DEVICE_PENDING）。
 *  - M4 誠實性修正：RAW/RAW_PLUS_JPEG 過去只把 outputFormatLabel 標成
 *    "dng"，但 CameraX ImageCapture 仍只產 JPEG —— 等於「把 JPEG 說成 RAW」。
 *    現在這類決策帶 [requiresDngPath] = true，CameraManager 必須改走
 *    Camera2 + DngCreator 的真正 RAW_SENSOR 路徑；未走該路徑就不得自稱 DNG。
 */
enum class QualityMode {
    AUTO,
    MAX_QUALITY,
    RAW,
    RAW_PLUS_JPEG,
    MANUAL,
    /** R9.3: SENSOR_PIXEL_MODE_MAXIMUM_RESOLUTION RAW capture, capability-gated. */
    MAX_RESOLUTION,
    /** R9.3 slice 3: CameraX OUTPUT_FORMAT_JPEG_ULTRA_HDR, verified at bind time. */
    ULTRA_HDR
}

data class CaptureQualityDecision(
    val mode: QualityMode,
    /** ImageCapture.CAPTURE_MODE_* 之一（requiresDngPath=true 時不建立 ImageCapture） */
    val captureMode: Int,
    /** 實際要求的輸出格式標籤（供 UI 顯示與 Frame 中繼資料） */
    val outputFormatLabel: String,
    /** 使用者要求的模式被降級時的原因；null = 未降級 */
    val downgradeReason: String? = null,
    /**
     * true = 必須走 Camera2 + DngCaptureSession 的真 RAW_SENSOR → DNG 路徑。
     * CameraManager.takePhoto() 看到此旗標時不得呼叫 CameraX takePicture，
     * 否則就是「JPEG 標成 RAW」的詐欺。
     */
    val requiresDngPath: Boolean = false,
    /** R9.3: request SENSOR_PIXEL_MODE_MAXIMUM_RESOLUTION + verify CaptureResult. */
    val requiresMaxResolution: Boolean = false,
    val maxResRawSize: String? = null,
    /** R9.3 slice 3: request OUTPUT_FORMAT_JPEG_ULTRA_HDR; CameraManager MUST
     *  resolve the real ImageCaptureCapabilities before claiming it applied. */
    val requestsUltraHdr: Boolean = false
)

class CaptureQualityPolicy {

    /**
     * 針對單一鏡頭決定拍攝設定。
     *
     * @param lens 目錄中的鏡頭描述（含 supportedRawFormats / hardwareLevel）
     * @param requested 使用者要求的模式
     */
    fun decide(lens: LensDescriptor?, requested: QualityMode): CaptureQualityDecision {
        val supportsRaw = lens != null && lens.supportedRawFormats.isNotEmpty()
        val supportsManual = lens?.hardwareLevel?.let {
            it != "LEGACY" && it != "EXTERNAL_OR_UNKNOWN"
        } == true

        return when (requested) {
            QualityMode.AUTO -> CaptureQualityDecision(
                mode = QualityMode.AUTO,
                captureMode = ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY,
                outputFormatLabel = "jpeg"
            )
            QualityMode.MAX_QUALITY -> CaptureQualityDecision(
                mode = QualityMode.MAX_QUALITY,
                captureMode = ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY,
                outputFormatLabel = "jpeg(max)"
            )
            QualityMode.RAW -> if (supportsRaw) {
                CaptureQualityDecision(
                    mode = QualityMode.RAW,
                    captureMode = ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY,
                    outputFormatLabel = "dng(camera2)",
                    requiresDngPath = true
                )
            } else {
                CaptureQualityDecision(
                    mode = QualityMode.MAX_QUALITY,
                    captureMode = ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY,
                    outputFormatLabel = "jpeg(max)",
                    downgradeReason = "目前鏡頭未宣告 RAW_SENSOR 能力"
                )
            }
            QualityMode.RAW_PLUS_JPEG -> if (supportsRaw) {
                // RAW+JPEG 的「同步」擷取需要 HAL 同時開 RAW_SENSOR + JPEG 兩條
                // stream，且須同一個 CaptureResult；本輪先誠實交付 DNG，
                // JPEG 伴生檔標記 DEVICE_PENDING，絕不把單張 JPEG 改成 .dng 冒充。
                CaptureQualityDecision(
                    mode = QualityMode.RAW_PLUS_JPEG,
                    captureMode = ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY,
                    outputFormatLabel = "dng(camera2)",
                    downgradeReason = "RAW+JPEG 同步擷取需 HAL 支援（DEVICE_PENDING）；本輪先交付 DNG",
                    requiresDngPath = true
                )
            } else {
                CaptureQualityDecision(
                    mode = QualityMode.MAX_QUALITY,
                    captureMode = ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY,
                    outputFormatLabel = "jpeg(max)",
                    downgradeReason = "RAW+JPEG 需要鏡頭宣告 RAW；已退回最大品質 JPEG"
                )
            }
            QualityMode.MAX_RESOLUTION -> {
                val maxSize = MaxResolutionCapturePolicy.largestMaxResRawSize(
                    lens?.maximumResolutionRawSizes ?: emptyList()
                )
                if (supportsRaw && (lens?.supportsUltraHighRes == true) && maxSize != null) {
                    CaptureQualityDecision(
                        mode = QualityMode.MAX_RESOLUTION,
                        captureMode = ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY,
                        outputFormatLabel = "dng(max-res $maxSize)",
                        requiresDngPath = true,
                        requiresMaxResolution = true,
                        maxResRawSize = maxSize
                    )
                } else {
                    CaptureQualityDecision(
                        mode = QualityMode.MAX_QUALITY,
                        captureMode = ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY,
                        outputFormatLabel = "jpeg(max)",
                        downgradeReason = "MAX_RESOLUTION 需要 ULTRA_HIGH_RESOLUTION_SENSOR + 最大解析度 RAW 尺寸；此鏡頭未同時宣告（DEVICE_PENDING）"
                    )
                }
            }
            // R9.3 slice 3: the mode only REQUESTS Ultra HDR. The real output
            // format capability is verified in CameraManager.bindPreviewAndCapture()
            // via ImageCapture.getImageCaptureCapabilities(); the effective label
            // is overwritten there with the honest result ("jpeg" on downgrade).
            QualityMode.ULTRA_HDR -> CaptureQualityDecision(
                mode = QualityMode.ULTRA_HDR,
                captureMode = ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY,
                outputFormatLabel = "jpeg(ultra-hdr-pending)",
                requestsUltraHdr = true
            )
            QualityMode.MANUAL -> if (supportsManual) {
                CaptureQualityDecision(
                    mode = QualityMode.MANUAL,
                    captureMode = ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY,
                    outputFormatLabel = "jpeg(manual-hint)"
                )
            } else {
                CaptureQualityDecision(
                    mode = QualityMode.AUTO,
                    captureMode = ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY,
                    outputFormatLabel = "jpeg",
                    downgradeReason = "此鏡頭硬體等級不支援 MANUAL_SENSOR"
                )
            }
        }
    }

    /** 該鏡頭在 UI 上可以出示哪些品質模式。 */
    fun availableModes(lens: LensDescriptor?): List<QualityMode> = buildList {
        add(QualityMode.AUTO)
        add(QualityMode.MAX_QUALITY)
        if (lens != null && lens.supportedRawFormats.isNotEmpty()) {
            add(QualityMode.RAW)
            add(QualityMode.RAW_PLUS_JPEG)
        }
        if (lens?.hardwareLevel?.let { it != "LEGACY" && it != "EXTERNAL_OR_UNKNOWN" } == true) {
            add(QualityMode.MANUAL)
        }
        // R9.3: only offer max-res when capability AND real max-res RAW sizes exist.
        if (lens?.supportsUltraHighRes == true &&
            MaxResolutionCapturePolicy.largestMaxResRawSize(lens.maximumResolutionRawSizes) != null
        ) {
            add(QualityMode.MAX_RESOLUTION)
        }
        // Ultra HDR availability is a CameraX pipeline capability (only known
        // after a bind), so CameraManager filters this entry against the cached
        // real supportedOutputFormats. Never offered on an unqueried pipeline.
        add(QualityMode.ULTRA_HDR)
    }
}
