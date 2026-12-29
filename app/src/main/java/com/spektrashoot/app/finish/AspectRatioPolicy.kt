package com.spektrashoot.app.finish

import kotlin.math.min
import kotlin.math.roundToInt

/**
 * R9.1 / 實際畫幅切換（純 Kotlin，無 Android 依賴，可 JVM 測）。
 *
 * 與既有 OutputComposition.FilmFormatPreset 的職責分工：
 *  - FilmFormatPreset：由 [com.spektrashoot.app.model.FilmRecipe.filmFormatMm]
 *    推導的「底片物理片幅構圖」（Half Frame / 35mm / 6x6 …），屬於光學模型。
 *  - [Option]：使用者在相機頁選的「拍攝 / 輸出畫面比例」，獨立於底片容量與片幅。
 *    兩者刻意分離；顯式比例覆寫輸出構圖，但不改 filmFormatMm。
 *
 * 誠實不變式：CameraX 1.6.2 的 `setTargetAspectRatio(int)` 只接受
 * RATIO_4_3(0) / RATIO_16_9(1)。3:2、1:1 無法由該 API 原生輸出，必須在
 * 輸出端做「可重現的中心裁切」——不得假裝感測器直接吐出該比例。
 * STOCK 代表不裁切（沿用來源比例）。
 */
object AspectRatioPolicy {

    enum class Option(val id: String, val label: String, val w: Float, val h: Float) {
        STOCK("stock", "原始", 0f, 0f),
        FOUR_THREE("4:3", "4:3", 4f, 3f),
        THREE_TWO("3:2", "3:2", 3f, 2f),
        SQUARE("1:1", "1:1", 1f, 1f),
        SIXTEEN_NINE("16:9", "16:9", 16f, 9f);

        companion object
    }

    /** 可重現的中心裁切矩形（皆為整數像素，邊界必在來源內）。 */
    data class CropRect(val left: Int, val top: Int, val width: Int, val height: Int) {
        val right: Int get() = left + width
        val bottom: Int get() = top + height
    }

    fun fromId(id: String?): Option =
        Option.values().firstOrNull { it.id == id } ?: Option.STOCK

    /** 輸出比例的 target = w/h；STOCK 回 null（不裁）。 */
    fun ratio(option: Option): Float? =
        if (option == Option.STOCK || option.w <= 0f) null else option.w / option.h

    /**
     * CameraX 原生支援的比例常數（androidx.camera.core.AspectRatio）。
     * 回 null 表示該比例必須走輸出裁切，不呼叫 setTargetAspectRatio。
     */
    fun cameraXAspectRatio(option: Option): Int? = when (option) {
        Option.FOUR_THREE -> 0   // AspectRatio.RATIO_4_3
        Option.SIXTEEN_NINE -> 1 // AspectRatio.RATIO_16_9
        else -> null
    }

    /**
     * 是否需要輸出端裁切（3:2 / 1:1 以及任何無法由 CameraX 原生給出的比例）。
     *
     * C1-LIVE-PREVIEW 註記：成片 compose 現在一律以 [CropSpec] 為權威（見
     * OutputComposition.cropSpecFor），依片幅 + 輸出比例合成裁切，4:3 / 16:9
     * 若來源比例相同即為 identity。本函式保留其「CameraX 原生比例」語意供
     * 既有呼叫端/測試使用，不再是 compose 是否裁切的唯一判準。
     */
    fun needsOutputCrop(option: Option): Boolean = when (option) {
        Option.STOCK -> false
        Option.FOUR_THREE, Option.SIXTEEN_NINE -> false // 交給 CameraX 原生
        Option.THREE_TWO, Option.SQUARE -> true
    }

    /**
     * 由來源尺寸算出「中心裁切」矩形。相同輸入必得相同輸出（可重現）。
     * 不變形、不放大；目標比來源寬時裁上下，目標比來源高時裁左右。
     */
    /**
     * 比例判定容差 —— 全專案唯一的裁切容差。
     *
     * [centerCrop] 與 [OutputComposition.centerCropForAspect] 都讀這個值。
     * 兩處各寫一份字面量正是 R97-V8-T3 修掉的缺陷成因：0.01f 與 0.0001f
     * 的差距讓 4030×4000 在取景器判定要裁、在成片卻原樣輸出。
     */
    const val CROP_EPSILON = 0.0001f

    /**
     * C1-LIVE-PREVIEW — 以浮點比例做中心裁切的唯一幾何。
     *
     * [centerCrop]（枚舉比例）、[CropSpec]（片幅 + 輸出比例的合成裁切）與
     * [OutputComposition.centerCropForAspect]（片幅預設比例）都必須走這一個函式。
     * 回傳矩形恆落在 [0..srcW]×[0..srcH] 內，相同輸入必得相同輸出。
     */
    fun centerCropForAspect(srcW: Int, srcH: Int, aspectW: Float, aspectH: Float): CropRect {
        if (srcW <= 0 || srcH <= 0) return CropRect(0, 0, 0, 0)
        if (aspectW <= 0f || aspectH <= 0f) return CropRect(0, 0, srcW, srcH)
        val target = aspectW / aspectH
        val cur = srcW.toFloat() / srcH.toFloat()
        if (kotlin.math.abs(cur - target) < CROP_EPSILON) return CropRect(0, 0, srcW, srcH)

        return if (cur > target) {
            // 來源較寬 → 目標較高 → 裁左右
            val w = min(srcW, (srcH * target).roundToInt().coerceAtLeast(1))
            val x = (srcW - w) / 2
            CropRect(x, 0, w, srcH)
        } else {
            // 來源較高 → 目標較寬 → 裁上下
            val h = min(srcH, (srcW / target).roundToInt().coerceAtLeast(1))
            val y = (srcH - h) / 2
            CropRect(0, y, srcW, h)
        }
    }

    fun centerCrop(srcW: Int, srcH: Int, option: Option): CropRect {
        if (srcW <= 0 || srcH <= 0) return CropRect(0, 0, 0, 0)
        val targetW = option.w
        val targetH = option.h
        if (targetW <= 0f || targetH <= 0f) return CropRect(0, 0, srcW, srcH)
        return centerCropForAspect(srcW, srcH, targetW, targetH)
    }
}
