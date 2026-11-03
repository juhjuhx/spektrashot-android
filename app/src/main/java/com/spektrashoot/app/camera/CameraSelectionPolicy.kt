package com.spektrashoot.app.camera

/**
 * 鏡頭選擇策略 — 把「使用者按了哪個倍率」翻譯成「實際該綁哪個鏡頭」。
 *
 * 退階規則（依序嘗試，全部失敗才回傳 null 由呼叫端報錯）：
 *   1. 使用者指定的鏡頭（catalog.byCameraId）
 *   2. 該鏡頭所屬的 logical camera（物理 id 是某 logical 的 children 時）
 *   3. 主鏡（mainBackLens，等效焦距最接近標準的後置鏡）
 *   4. 任何可綁定的後置鏡
 *
 * 「使用者按 5× 就宣稱用了潛望鏡」是不允許的：只有
 * [SelectionResult.fellBack] 為 false 時，才可以對 UI 聲稱光學檔位生效；
 * 否則必須以 fallback 標記呈現。
 */
class CameraSelectionPolicy(private val catalog: CameraCatalog) {

    data class SelectionResult(
        /** 使用者想要的鏡頭（null = 沒特別指定） */
        val requestedLens: LensDescriptor?,
        /** 實際拿去綁定的鏡頭 */
        val boundLens: LensDescriptor,
        /** true = requested 沒有如願，退到了別的鏡頭 */
        val fellBack: Boolean,
        val reason: String
    )

    /**
     * @param cameraId 使用者選定的 Camera ID（來自 UI 的變焦檔位）；
     *                 null 表示用預設主鏡。
     */
    fun select(cameraId: String?): SelectionResult? {
        val requested = cameraId?.let { catalog.byCameraId(it) }
        val candidates: List<LensDescriptor> = buildList {
            if (requested != null) {
                add(requested)
                // 若 requested 是物理子鏡頭，找它的 logical 父相機
                catalog.lenses
                    .filter { it.isLogicalCamera && it.physicalCameraIds.contains(requested.cameraId) }
                    .forEach { add(it) }
            }
            catalog.mainBackLens?.let { add(it) }
            addAll(catalog.backLensOptions)
            addAll(catalog.frontLensOptions)
        }.distinctBy { it.cameraId }

        val bound = candidates.firstOrNull { it.bindable } ?: return null
        val fellBack = requested != null && bound.cameraId != requested.cameraId
        return SelectionResult(
            requestedLens = requested,
            boundLens = bound,
            fellBack = fellBack,
            reason = if (fellBack) {
                "requested ${requested?.displayName ?: cameraId} 不可綁定，退回 " +
                    (bound.displayName ?: bound.cameraId)
            } else {
                "bound ${bound.displayName ?: bound.cameraId}"
            }
        )
    }

    /** 前置鏡頭（selfie）。 */
    fun selectFront(): LensDescriptor? =
        catalog.frontLensOptions.firstOrNull { it.bindable }
            ?: catalog.frontLensOptions.firstOrNull()
}
