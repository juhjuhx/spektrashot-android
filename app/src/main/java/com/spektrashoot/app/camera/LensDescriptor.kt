package com.spektrashoot.app.camera

/**
 * 描述單一鏡頭的能力與特性。
 *
 * 區分：
 * - Optical Lens：實體光學鏡頭（可透過 Physical Camera IDs 直開）
 * - Logical Camera Zoom：邏輯相機的數位/光學變焦（非獨立鏡頭）
 * - Digital Crop：純數位裁切，非光學鏡頭
 */
data class LensDescriptor(
    /** 相機 ID，可直接用於 CameraX CameraSelector 或 Camera2 openCamera */
    val cameraId: String,
    /** 是否為 Logical Camera（相機硬體層級） */
    val isLogicalCamera: Boolean,
    /** 實體相機 ID 列表（對 Logical Multi-Camera 有意義；單鏡頭時為空） */
    val physicalCameraIds: List<String> = emptyList(),
    /** 鏡頭朝向 */
    val lensFacing: Int,
    /** 實際焦距（mm），來自 LENS_INFO_AVAILABLE_FOCAL_LENGTHS 的第一個或主要值 */
    val focalLengthMm: Float? = null,
    /** 35mm 等效焦距（mm），以傳感器尺寸與全幅 36mm 為基準計算 */
    val equivalentFocalLengthMm: Float? = null,
    /** 傳感器物理尺寸（寬 x 高，mm） */
    val sensorSizeMm: String? = null,
    /** 光圈（f-number，可為 null 若未知） */
    val aperture: Float? = null,
    /** 最小對焦距離（米） */
    val minFocusDistanceM: Float? = null,
    /** 支援的輸出尺寸列表（寬 x 高，來自 StreamConfigurationMap） */
    val supportedOutputSizes: List<String> = emptyList(),
    /** 支援的 RAW 格式列表（如 RAW_SENSOR） */
    val supportedRawFormats: List<String> = emptyList(),
    /** 是否支援閃光燈 */
    val hasFlash: Boolean = false,
    /** 是否支援 OIS */
    val hasOis: Boolean = false,
    /** 是否支援 AF */
    val hasAf: Boolean = false,
    /** 支援的變焦範圍（min ~ max） */
    val zoomRatioRange: String? = null,
    /** 相機硬體層級（LEGACY / LIMITED / FULL / LEVEL_3 / EXTERNAL） */
    val hardwareLevel: String? = null,
    /** Camera Extensions 是否可用 */
    val extensionsAvailable: Boolean = false,
    /** 人類可讀的鏡頭名稱（如「主鏡 1x」、「超廣角 0.6x」、「潛望式 5x」） */
    val displayName: String? = null,
    /** 是否可直接綁定 Preview + ImageCapture（CameraX 能否成功 bind） */
    val bindable: Boolean = false,
    /** 鏡頭描述（偵測時的備註） */
    val description: String? = null,
    /**
     * R5 C1a2：logical multi-camera 的實體子鏡頭 → 35mm 等效焦距（mm）。
     *
     * 只讀公開 Camera2 特性（LENS_INFO_AVAILABLE_FOCAL_LENGTHS +
     * SENSOR_INFO_PHYSICAL_SIZE）；拿不到就不放進 map，不猜 OEM 隱藏鏡頭。
     */
    val physicalChildEquivalentMm: Map<String, Float> = emptyMap(),
    /** R9.3: ULTRA_HIGH_RESOLUTION_SENSOR capability (CameraMetadata 16). */
    val supportsUltraHighRes: Boolean = false,
    /** R9.3: real max-resolution RAW_SENSOR output sizes from the max-res stream map. */
    val maximumResolutionRawSizes: List<String> = emptyList()
) {

    /** 回傳簡短標籤，用於 UI 顯示 */
    fun shortLabel(): String {
        val eq = equivalentFocalLengthMm?.let { "%.1f×".format(it / 50.0f) } ?: "1×"
        val face = when (lensFacing) {
            android.hardware.camera2.CameraCharacteristics.LENS_FACING_BACK -> "後"
            android.hardware.camera2.CameraCharacteristics.LENS_FACING_FRONT -> "前"
            else -> "?"
        }
        return "${displayName ?: "$face $eq"}"
    }

    /** 是否為多鏡頭邏輯相機的一部分（可直開實體鏡頭） */
    fun isMultiCamera(): Boolean = physicalCameraIds.isNotEmpty()

    /** 計算變焦倍數（相對於 50mm 主鏡參考） */
    fun zoomFactor(): Float {
        val base = equivalentFocalLengthMm ?: focalLengthMm ?: 50.0f
        return base / 50.0f
    }
}

/** 鏡頭類型分類，用於 UI 按鈕群組 */
enum class LensType {
    MAIN,        // 主鏡（通常 1x、約 24-28mm 等效）
    ULTRA_WIDE,  // 超廣角（< 24mm 等效）
    TELEPHOTO,   // 長焦（> 70mm 等效）
    PERISCOPE,   // 潛望式長焦（> 150mm 等效）
    MACRO,       // 微距
    FRONT,       // 前置鏡頭
    UNKNOWN
}

/** 將 LensDescriptor 對應到 UI 顯示的鏡頭類型 */
fun LensDescriptor.lensType(): LensType {
    return when {
        lensFacing == android.hardware.camera2.CameraCharacteristics.LENS_FACING_FRONT -> LensType.FRONT
        equivalentFocalLengthMm != null -> when {
            equivalentFocalLengthMm < 24.0f -> LensType.ULTRA_WIDE
            equivalentFocalLengthMm < 70.0f -> LensType.MAIN
            equivalentFocalLengthMm < 150.0f -> LensType.TELEPHOTO
            else -> LensType.PERISCOPE
        }
        else -> LensType.UNKNOWN
    }
}
