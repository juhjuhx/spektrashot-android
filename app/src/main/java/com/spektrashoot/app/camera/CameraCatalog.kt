package com.spektrashoot.app.camera

import android.hardware.camera2.CameraCharacteristics

/**
 * 鏡頭目錄 — [CameraCapabilityScanner.scan] 的產品。
 *
 * 這是 UI 與 CameraManager 唯一的鏡頭清單來源：
 * 「0.6× / 1× / 2× / 5×」按鈕群必須由這裡的真實焦距產生，
 * 而不是假設每種倍率都有獨立光學鏡頭。
 */
data class CameraCatalog(
    val lenses: List<LensDescriptor>,
    val diagnostic: String
) {

    /** 後置鏡頭中可綁定的，依等效焦距排序（廣角 → 潛望）。 */
    val backLensOptions: List<LensDescriptor> =
        lenses.filter {
            it.lensFacing == CameraCharacteristics.LENS_FACING_BACK && it.bindable
        }.sortedBy { it.equivalentFocalLengthMm ?: Float.MAX_VALUE }

    /** 前置鏡頭（可綁定優先）。 */
    val frontLensOptions: List<LensDescriptor> =
        lenses.filter { it.lensFacing == CameraCharacteristics.LENS_FACING_FRONT }
            .sortedByDescending { it.bindable }

    /** 主鏡：後置中等效焦距最接近 35mm 但不小於 24mm 者；沒有就取後置第一個。 */
    val mainBackLens: LensDescriptor?
        get() = backLensOptions
            .filter { it.equivalentFocalLengthMm != null && it.equivalentFocalLengthMm >= 24.0f }
            .minByOrNull { kotlin.math.abs(it.equivalentFocalLengthMm!! - 35.0f) }
            ?: backLensOptions.firstOrNull()

    fun byCameraId(cameraId: String): LensDescriptor? =
        lenses.firstOrNull { it.cameraId == cameraId }

    /**
     * 給 UI 的變焦按鈕清單：每個「可直開的實體後置鏡頭」一個檔位，
     * 標籤用 35mm 等效焦距相對主鏡的倍數。
     *
     * 目錄只有宣告層資訊（declared）；是否真的拍得成要等綁定與拍攝回報。
     */
    fun uiZoomStops(): List<LensDescriptor> {
        // 只認可綁定的後置鏡；沒有就誠實回傳空清單，
        // 不退回 lenses（那會把前置鏡冒充成光學變焦檔位）。
        val options = backLensOptions
        if (options.isEmpty()) return emptyList()
        val mainEq = mainBackLens?.equivalentFocalLengthMm
            ?: options.firstNotNullOfOrNull { it.equivalentFocalLengthMm }
        return if (mainEq == null || mainEq <= 0f) {
            options
        } else {
            // 以「相對主鏡倍率」去重，但保留到小數一位：
            // 舊的 round(eq/mainEq).toInt() 會把 0.6× 與 1.0× 都算成 1，
            // 導致超廣角與主鏡被合併成同一個檔位（實機最常见的缺陷）。
            // 無等效焦距的鏡頭各自保留（用 cameraId 當 key），不與別人合併。
            options.distinctBy { lens ->
                val eq = lens.equivalentFocalLengthMm
                    ?: return@distinctBy "id:${lens.cameraId}"
                "%.1f".format(eq / mainEq)
            }
        }
    }

    fun isEmpty(): Boolean = lenses.isEmpty()

    /** 匯出成 org.json 的能力報告（無 gson 依賴，見 R8-F14）。 */
    fun toJson(): org.json.JSONObject = org.json.JSONObject().apply {
        put("diagnostic", diagnostic)
        put("lensCount", lenses.size)
        put(
            "lenses",
            org.json.JSONArray().apply {
                lenses.forEach { l ->
                    put(
                        org.json.JSONObject().apply {
                            put("cameraId", l.cameraId)
                            put("logical", l.isLogicalCamera)
                            put("facing", l.lensFacing)
                            put("physicalIds", org.json.JSONArray(l.physicalCameraIds))
                            put("focalMm", l.focalLengthMm ?: org.json.JSONObject.NULL)
                            put("equivalent35Mm", l.equivalentFocalLengthMm ?: org.json.JSONObject.NULL)
                            put("sensorMm", l.sensorSizeMm ?: org.json.JSONObject.NULL)
                            put("minFocusM", l.minFocusDistanceM ?: org.json.JSONObject.NULL)
                            put("hardwareLevel", l.hardwareLevel ?: org.json.JSONObject.NULL)
                            put("rawFormats", org.json.JSONArray(l.supportedRawFormats))
                            put("zoomRange", l.zoomRatioRange ?: org.json.JSONObject.NULL)
                            put("flash", l.hasFlash)
                            put("af", l.hasAf)
                            put("ois", l.hasOis)
                            put("declaredBindable", l.bindable)
                            put("displayName", l.displayName ?: org.json.JSONObject.NULL)
                        }
                    )
                }
            }
        )
    }

    companion object {
        fun empty(reason: String): CameraCatalog =
            CameraCatalog(lenses = emptyList(), diagnostic = reason)
    }
}
