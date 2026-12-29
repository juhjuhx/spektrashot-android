package com.spektrashoot.app.render

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import com.spektrashoot.app.model.FilmPreset

/**
 * 底片渲染引擎：
 * 使用硬體加速色彩矩陣變換，即時套用底片風格轉換與強度混合。
 * 若記憶體不足或處理失敗，具備安全後備機制，絕不崩潰或產生全黑畫面。
 */
object GlesFilmRenderer {

    /**
     * 型別化結果版本（R5 C1b）：只有真的把色彩矩陣畫到新 bitmap 才回傳非 null。
     * 強度 0 或任何渲染失敗都回傳 null（呼叫端據此標示 NativeOnly，不宣稱已套用效果）。
     */
    fun applyFilmOrNull(bitmap: Bitmap, preset: FilmPreset, customStrength: Float? = null): Bitmap? {
        val strength = (customStrength ?: preset.strength).coerceIn(0f, 1f)
        if (strength <= 0.001f) return null
        return try {
            val output = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(output)
            val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)

            val m = preset.matrix
            val s = strength
            val invS = 1f - s

            // 4x5 ColorMatrix 色彩矩陣，線性插值原色與風格矩陣
            val cmArray = floatArrayOf(
                invS + s * m[0], s * m[1], s * m[2], 0f, 0f,
                s * m[3], invS + s * m[4], s * m[5], 0f, 0f,
                s * m[6], s * m[7], invS + s * m[8], 0f, 0f,
                0f, 0f, 0f, 1f, 0f
            )

            val colorMatrix = ColorMatrix(cmArray)
            paint.colorFilter = ColorMatrixColorFilter(colorMatrix)
            canvas.drawBitmap(bitmap, 0f, 0f, paint)
            output
        } catch (_: Throwable) {
            null
        }
    }

    fun applyFilm(bitmap: Bitmap, preset: FilmPreset, customStrength: Float? = null): Bitmap {
        applyFilmOrNull(bitmap, preset, customStrength)?.let { return it }
        // 安全退回：保證回傳原始影像（絕不崩潰或產生全黑畫面）
        return try {
            bitmap.copy(bitmap.config ?: Bitmap.Config.ARGB_8888, true)
        } catch (_: Throwable) {
            bitmap
        }
    }
}
