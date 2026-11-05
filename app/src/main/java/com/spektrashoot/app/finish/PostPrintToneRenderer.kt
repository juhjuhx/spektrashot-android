package com.spektrashoot.app.finish

import android.graphics.Bitmap

/**
 * R9.2 — Post-Print Tone 的 Android Bitmap 轉接層。
 *
 * 刻意與 [PostPrintTone] / [PostPrintTonePolicy] 分開：
 * 後兩者只依賴 org.json 與 kotlin.math，保有 JVM 單元測試能力；
 * 本檔才碰 android.graphics.Bitmap，由暗房預覽、單張匯出、整卷批次顯影共用，
 * 避免三處各自複製一份色調迴圈。
 *
 * 記憶體策略：以「水平條帶」處理，每次最多 [MAX_PIXELS_PER_STRIPE] 個像素，
 * 讓 50MP (≈8000×6000) 全尺寸匯出也只需一份約 16MB 的 IntArray，
 * 不會一次配置 200MB 的整圖像素陣列造成 OOM。
 */
object PostPrintToneRenderer {

    private const val MAX_PIXELS_PER_STRIPE = 4_000_000

    /** 中性色調時直接回傳原 Bitmap（零配置、零品質損失）。 */
    fun apply(src: Bitmap, tone: PostPrintTone): Bitmap {
        if (PostPrintTonePolicy.isNeutral(tone)) return src
        val w = src.width
        val h = src.height
        if (w <= 0 || h <= 0) return src
        // HARDWARE bitmap 不支援 getPixels / createBitmap(config=HARDWARE)；
        // 來源若為 GPU-only，退回可讀寫的 ARGB_8888 再處理。
        val config = src.config
        val safeConfig = if (config == null || config == Bitmap.Config.HARDWARE) {
            Bitmap.Config.ARGB_8888
        } else {
            config
        }
        val out = Bitmap.createBitmap(w, h, safeConfig)
        val rowsPerStripe = (MAX_PIXELS_PER_STRIPE / w).coerceAtLeast(1)
        var y = 0
        while (y < h) {
            val rows = minOf(rowsPerStripe, h - y)
            val px = IntArray(w * rows)
            src.getPixels(px, 0, w, 0, y, w, rows)
            val toned = PostPrintTonePolicy.applyToPixels(px, tone)
            out.setPixels(toned, 0, w, 0, y, w, rows)
            y += rows
        }
        return out
    }
}
