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
        val outcome = applyFilmOutcome(bitmap, preset, customStrength)
        return if (outcome.status == FilmApplyStatus.APPLIED) outcome.bitmap else null
    }

    /**
     * R11 B-1：回傳可區分 APPLIED / IDENTITY / FAILED 的結果。
     * 只有分類為 APPLIED 才建立新 bitmap 並以 Canvas 套用色彩矩陣；
     * IDENTITY 與 FAILED 不宣稱已渲染，呼叫端須標示 ORIGINAL 且不得提交成片。
     */
    fun applyFilmOutcome(
        bitmap: Bitmap,
        preset: FilmPreset,
        customStrength: Float? = null
    ): FilmApplyOutcome {
        val strength = customStrength ?: preset.strength
        val decision = FilmMatrixMath.classify(preset.matrix, strength)
        if (decision.status != FilmApplyStatus.APPLIED) {
            return FilmApplyOutcome(
                status = decision.status,
                bitmap = safeCopy(bitmap) ?: bitmap,
                reason = decision.reason
            )
        }
        return try {
            if (bitmap.width <= 0 || bitmap.height <= 0) {
                return FilmApplyOutcome(FilmApplyStatus.FAILED, safeCopy(bitmap) ?: bitmap, "INVALID_BITMAP_SIZE")
            }
            val output = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(output)
            val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)

            val m = preset.matrix
            val s = strength.coerceIn(0f, 1f)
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
            FilmApplyOutcome(FilmApplyStatus.APPLIED, output, null)
        } catch (_: OutOfMemoryError) {
            FilmApplyOutcome(FilmApplyStatus.FAILED, safeCopy(bitmap) ?: bitmap, "OOM")
        } catch (t: Throwable) {
            FilmApplyOutcome(
                FilmApplyStatus.FAILED,
                safeCopy(bitmap) ?: bitmap,
                "RENDER_FAILED:" + (t.javaClass.simpleName)
            )
        }
    }

    private fun safeCopy(bitmap: Bitmap): Bitmap? = try {
        bitmap.copy(bitmap.config ?: Bitmap.Config.ARGB_8888, true)
    } catch (_: Throwable) {
        null
    }

    fun applyFilm(bitmap: Bitmap, preset: FilmPreset, customStrength: Float? = null): Bitmap {
        val outcome = applyFilmOutcome(bitmap, preset, customStrength)
        outcome.bitmap?.let { return it }
        // 安全退回：保證回傳原始影像（絕不崩潰或產生全黑畫面）
        return try {
            bitmap.copy(bitmap.config ?: Bitmap.Config.ARGB_8888, true)
        } catch (_: Throwable) {
            bitmap
        }
    }
}
