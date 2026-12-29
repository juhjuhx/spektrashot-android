package com.spektrashoot.app.camera

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager as SystemCameraManager
import android.util.Log
import android.util.Size

/**
 * R8 多鏡頭能力掃描器。
 *
 * 首次取得相機權限後執行一次，列舉所有可用 Camera ID，
 * 對每個 ID 讀取 CameraCharacteristics 並建立 [LensDescriptor]。
 *
 * 硬性規則（任務規格 §5）：
 *  - 焦距用真實鏡頭參數計算，35mm 等效以感測器對角線換算。
 *  - 可列舉不代表可綁定：`bindable` 只反映「CameraX 有合理機會成功
 *    綁定 Preview+ImageCapture」的前置條件（有 JPEG 輸出尺寸、
 *    非 LEGACY、非外接）。真正能否綁定要等 bind 成功，
 *    失敗時由 CameraManager 退回 logical camera。
 *  - 不硬編碼任何品牌 Camera ID。
 *  - 區分「宣告支持／成功綁定／拍攝成功／畫質驗收」四種狀態：
 *    掃描器只產出第一種（declared）。其餘由執行期回報。
 *  - 沒有公開 API 的欄位（光圈、OIS）誠實標 null/false，
 *    不從品牌經驗猜。
 */
object CameraCapabilityScanner {

    private const val TAG = "CameraCapabilityScanner"

    /** 全片幅對角線（mm），36×24 → 43.27。 */
    private const val FULL_FRAME_DIAGONAL_MM = 43.2666f

    /**
     * 掃描並回傳目錄。此函式是同步阻塞的（讀取 CameraCharacteristics），
     * 必須在背景執行緒呼叫，不可在 main thread 使用。
     */
    fun scan(context: Context): CameraCatalog {
        val manager = context.getSystemService(Context.CAMERA_SERVICE) as? SystemCameraManager
            ?: return CameraCatalog.empty("NO_CAMERA_SERVICE")

        val ids = try {
            manager.cameraIdList
        } catch (e: Throwable) {
            Log.w(TAG, "cameraIdList 失敗: ${e.message}")
            return CameraCatalog.empty("CAMERA_ID_LIST_FAILED")
        }

        val descriptors = ids.mapNotNull { id ->
            try {
                describe(manager, id)
            } catch (e: Throwable) {
                Log.w(TAG, "characterize $id 失敗: ${e.message}")
                null
            }
        }

        Log.i(TAG, "掃描完成：${descriptors.size} 個鏡頭（${ids.size} 個 ID）")
        return CameraCatalog(descriptors, diagnostic = "OK(${ids.size} ids)")
    }

    private fun describe(
        manager: SystemCameraManager,
        cameraId: String
    ): LensDescriptor {
        val chars = manager.getCameraCharacteristics(cameraId)

        val facing = chars.get(CameraCharacteristics.LENS_FACING)
            ?: CameraCharacteristics.LENS_FACING_BACK
        val focalLengths = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)
        val mainFocalMm = focalLengths?.firstOrNull()

        // 感測器物理尺寸 → 35mm 等效焦距（以對角線比例換算）
        val sensorSize = chars.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
        val sensorDiagonalMm = sensorSize?.let {
            kotlin.math.sqrt(it.width * it.width + it.height * it.height)
        }
        val equivalentMm = if (mainFocalMm != null && sensorDiagonalMm != null &&
            sensorDiagonalMm > 0.1f
        ) {
            mainFocalMm * (FULL_FRAME_DIAGONAL_MM / sensorDiagonalMm)
        } else {
            null
        }

        // Logical multi-camera 的子鏡頭清單
        val physicalIds = try {
            chars.physicalCameraIds.toList()
        } catch (_: Throwable) {
            emptyList()
        }

        // R5 C1a2：實體子鏡頭的等效焦距（best effort，只讀公開 Camera2 特性）。
        // 若 HAL 不讓 physical id 取得 characteristics，map 留空 → 站點倍率改由
        // 可綁定鏡頭真實焦距產生，不猜 OEM 隱藏鏡頭。
        val physicalChildEq = mutableMapOf<String, Float>()
        if (physicalIds.isNotEmpty()) {
            for (pid in physicalIds) {
                try {
                    val pChars = manager.getCameraCharacteristics(pid)
                    val pFocal = pChars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)
                        ?.firstOrNull()
                    val pSensor = pChars.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
                    val pDiag = pSensor?.let {
                        kotlin.math.sqrt(it.width * it.width + it.height * it.height)
                    }
                    if (pFocal != null && pDiag != null && pDiag > 0.1f) {
                        physicalChildEq[pid] = pFocal * (FULL_FRAME_DIAGONAL_MM / pDiag)
                    }
                } catch (_: Throwable) {
                    // 取不到就誠實留空。
                }
            }
        }

        val caps = chars.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
            ?: IntArray(0)
        val hasRaw = caps.any {
            it == CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_RAW
        }
        val hasManualSensor = caps.any {
            it == CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR
        }
        val isLogical = caps.any {
            it == CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA
        }

        val hardwareLevel = when (
            chars.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)
                ?: CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY
        ) {
            CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY -> "LEGACY"
            CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED -> "LIMITED"
            CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> "FULL"
            CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_3 -> "LEVEL_3"
            else -> "EXTERNAL_OR_UNKNOWN"
        }

        val configMap = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        val jpegSizes: List<Size> = try {
            configMap?.getOutputSizes(android.graphics.ImageFormat.JPEG)?.toList()
                ?: emptyList()
        } catch (_: Throwable) {
            emptyList()
        }
        // R9.3: ULTRA_HIGH_RESOLUTION_SENSOR + maximum-resolution stream map.
        // SDK>=31 guarded; a HAL throwing on an unknown key stays honest (false).
        var hasUltraHigh = false
        var maxResRawSizes: List<String> = emptyList()
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            try {
                hasUltraHigh = caps.any {
                    it == CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_ULTRA_HIGH_RESOLUTION_SENSOR
                }
                val maxMap = chars.get(
                    CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP_MAXIMUM_RESOLUTION
                )
                maxResRawSizes = try {
                    maxMap?.getOutputSizes(android.graphics.ImageFormat.RAW_SENSOR)
                        ?.map { "${it.width}x${it.height}" } ?: emptyList()
                } catch (_: Throwable) { emptyList() }
            } catch (_: Throwable) {
                hasUltraHigh = false
                maxResRawSizes = emptyList()
            }
        }

        val rawSizes: List<String> = try {
            configMap?.getOutputSizes(android.graphics.ImageFormat.RAW_SENSOR)
                ?.map { "${it.width}x${it.height}" } ?: emptyList()
        } catch (_: Throwable) {
            emptyList()
        }

        val zoomRange = try {
            chars.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)?.let {
                "%.1f-%.1f".format(it.lower, it.upper)
            }
        } catch (_: Throwable) {
            null
        }

        val hasFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        val afModes = chars.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES) ?: IntArray(0)
        val hasAf = afModes.any { it == CameraCharacteristics.CONTROL_AF_MODE_AUTO }
        // 最小對焦距離是屈光力（diopter）；0 表示無限遠可對焦
        val minFocusD = chars.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE)

        // 綁定前提：有 JPEG 輸出尺寸且硬體等級不是 LEGACY。
        // LEGACY 裝置上 CameraX 多數 use case 仍可跑，但 RAW 不可靠，
        // 這裡標 LEGACY 為不可直開，交由 logical 退回路徑處理。
        val bindable = jpegSizes.isNotEmpty() &&
            hardwareLevel != "LEGACY" &&
            facing != CameraCharacteristics.LENS_FACING_EXTERNAL

        return LensDescriptor(
            cameraId = cameraId,
            isLogicalCamera = isLogical,
            physicalCameraIds = physicalIds,
            physicalChildEquivalentMm = physicalChildEq,
            lensFacing = facing,
            focalLengthMm = mainFocalMm,
            equivalentFocalLengthMm = equivalentMm,
            sensorSizeMm = sensorSize?.let { "%.2fx%.2f".format(it.width, it.height) },
            // 光圈與 OIS 沒有公開 Camera2 特性（僅 vendor tag），
            // 誠實標 null / false，不从品牌經驗猜。
            aperture = null,
            minFocusDistanceM = minFocusD?.let { if (it > 0f) 1f / it else null },
            supportedOutputSizes = jpegSizes.take(24).map { "${it.width}x${it.height}" },
            supportedRawFormats = if (hasRaw) listOf("RAW_SENSOR") + rawSizes else emptyList(),
            hasFlash = hasFlash,
            hasOis = false,
            hasAf = hasAf,
            zoomRatioRange = zoomRange,
            hardwareLevel = hardwareLevel,
            extensionsAvailable = false, // 由 CameraX Extensions 初始化後回報
            displayName = displayNameFor(facing, equivalentMm),
            bindable = bindable,
            supportsUltraHighRes = hasUltraHigh,
            maximumResolutionRawSizes = maxResRawSizes,
            description = buildString {
                append(if (isLogical) "logical" else "physical")
                focalLengths?.let { append(" fl=${it.joinToString(",")}") } ?: append(" fl=?")
                append(" eq=${equivalentMm?.let { "%.1fmm".format(it) } ?: "?"}")
                append(" raw=$hasRaw manual=$hasManualSensor hw=$hardwareLevel")
                append(" phys=${physicalIds.size}")
                append(" ultra=$hasUltraHigh maxRes=${maxResRawSizes.size}")
            }
        )
    }

    private fun displayNameFor(facing: Int, equivalentMm: Float?): String? {
        if (facing == CameraCharacteristics.LENS_FACING_FRONT) return "前置"
        if (facing == CameraCharacteristics.LENS_FACING_EXTERNAL) return "外接"
        val eq = equivalentMm ?: return null
        return when {
            eq < 24.0f -> "超廣角 ${eq.toInt()}mm"
            eq < 35.0f -> "廣角 ${eq.toInt()}mm"
            eq < 70.0f -> "主鏡 ${eq.toInt()}mm"
            eq < 150.0f -> "長焦 ${eq.toInt()}mm"
            else -> "潛望 ${eq.toInt()}mm"
        }
    }
}
