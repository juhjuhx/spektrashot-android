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
 */
enum class QualityMode {
    AUTO,
    MAX_QUALITY,
    RAW,
    RAW_PLUS_JPEG,
    MANUAL
}

data class CaptureQualityDecision(
    val mode: QualityMode,
    /** ImageCapture.CAPTURE_MODE_* 之一 */
    val captureMode: Int,
    /** 實際要求的輸出格式標籤（供 UI 顯示與 Frame 中繼資料） */
    val outputFormatLabel: String,
    /** 使用者要求的模式被降級時的原因；null = 未降級 */
    val downgradeReason: String? = null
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
                    outputFormatLabel = "dng"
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
                CaptureQualityDecision(
                    mode = QualityMode.RAW_PLUS_JPEG,
                    captureMode = ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY,
                    outputFormatLabel = "dng+jpeg"
                )
            } else {
                CaptureQualityDecision(
                    mode = QualityMode.MAX_QUALITY,
                    captureMode = ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY,
                    outputFormatLabel = "jpeg(max)",
                    downgradeReason = "RAW+JPEG 需要鏡頭宣告 RAW；已退回最大品質 JPEG"
                )
            }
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
    }
}
