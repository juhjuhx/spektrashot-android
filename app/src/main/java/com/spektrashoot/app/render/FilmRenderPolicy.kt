package com.spektrashoot.app.render

import android.graphics.Bitmap
import com.spektrashoot.app.model.FilmPreset
import com.spektrashoot.app.model.FilmPresets
import com.spektrashoot.app.model.FilmStockCatalogue
import kotlin.math.roundToInt

/**
 * R11 B-1：底片渲染結果的誠實狀態。
 *
 * APPLIED  = 已實際套用非恆等色彩轉換，且產出影像。
 * IDENTITY = 轉換明確為恆等（強度 0、矩陣本身即 identity）；不得宣稱已渲染。
 * FAILED   = 未知底片、矩陣無效、渲染失敗或 OOM；不得提交成片。
 */
enum class FilmApplyStatus {
    APPLIED,
    IDENTITY,
    FAILED
}

data class FilmApplyOutcome(
    val status: FilmApplyStatus,
    val bitmap: Bitmap?,
    val reason: String?
)

data class FilmRenderDecision(
    val status: FilmApplyStatus,
    val reason: String?
)

/** 純 JVM 的 3x3 色彩矩陣分類與像素套用，不依賴 Android Bitmap（可供真像素測試）。 */
object FilmMatrixMath {
    private const val EPS = 1e-6f

    fun isValidMatrix(matrix: FloatArray): Boolean =
        matrix.size == 9 && matrix.all { it.isFinite() }

    fun isIdentity(matrix: FloatArray): Boolean {
        if (!isValidMatrix(matrix)) return false
        for (i in 0 until 9) {
            val expected = if (i == 0 || i == 4 || i == 8) 1f else 0f
            if (kotlin.math.abs(matrix[i] - expected) > EPS) return false
        }
        return true
    }

    /** 線性插值原色與風格矩陣，回傳 row-major 3x3。 */
    fun interpolated(matrix: FloatArray, strength: Float): FloatArray {
        val s = strength.coerceIn(0f, 1f)
        val invS = 1f - s
        return FloatArray(9) { i ->
            val diag = i == 0 || i == 4 || i == 8
            if (diag) invS + s * matrix[i] else s * matrix[i]
        }
    }

    fun classify(matrix: FloatArray, strength: Float): FilmRenderDecision {
        if (!strength.isFinite()) return FilmRenderDecision(FilmApplyStatus.FAILED, "NON_FINITE_STRENGTH")
        if (!isValidMatrix(matrix)) {
            return FilmRenderDecision(
                FilmApplyStatus.FAILED,
                if (matrix.size != 9) "INVALID_MATRIX_SIZE" else "NON_FINITE_MATRIX"
            )
        }
        if (strength <= 0.001f) return FilmRenderDecision(FilmApplyStatus.IDENTITY, "STRENGTH_ZERO")
        if (isIdentity(matrix)) return FilmRenderDecision(FilmApplyStatus.IDENTITY, "IDENTITY_MATRIX")
        return FilmRenderDecision(FilmApplyStatus.APPLIED, null)
    }

    /**
     * 對 ARGB_8888 IntArray 逐像素套用 3x3 色彩矩陣（與 Canvas ColorMatrix 相同的
     * sRGB 分量線性組合），每個分量 clamp 至 0..255，alpha 保留。
     * 回傳新陣列；未知/無效矩陣回傳 null；明確 identity/強度 0 回傳原像素副本。
     */
    fun applyToArgb(pixels: IntArray, matrix: FloatArray, strength: Float): IntArray? {
        val decision = classify(matrix, strength)
        if (decision.status == FilmApplyStatus.FAILED) return null
        if (decision.status == FilmApplyStatus.IDENTITY) return pixels.copyOf()
        val m = interpolated(matrix, strength)
        val out = IntArray(pixels.size)
        for (i in pixels.indices) {
            val c = pixels[i]
            val a = (c ushr 24) and 0xFF
            val r = ((c shr 16) and 0xFF) / 255f
            val g = ((c shr 8) and 0xFF) / 255f
            val b = (c and 0xFF) / 255f
            val nr = (m[0] * r + m[1] * g + m[2] * b).coerceIn(0f, 1f)
            val ng = (m[3] * r + m[4] * g + m[5] * b).coerceIn(0f, 1f)
            val nb = (m[6] * r + m[7] * g + m[8] * b).coerceIn(0f, 1f)
            out[i] = (a shl 24) or
                ((nr * 255f).roundToInt().coerceIn(0, 255) shl 16) or
                ((ng * 255f).roundToInt().coerceIn(0, 255) shl 8) or
                (nb * 255f).roundToInt().coerceIn(0, 255)
        }
        return out
    }
}

/** 底片 preset 解析：未知底片不得默回 identity。 */
data class FilmPresetResolution(
    val preset: FilmPreset?,
    val failureReason: String?
)

object FilmPresetResolver {
    fun resolve(filmProfileId: String): FilmPresetResolution {
        if (filmProfileId.isBlank()) {
            return FilmPresetResolution(null, "UNKNOWN_FILM_PRESET:<blank>")
        }
        val stock = FilmStockCatalogue.byId(filmProfileId)
        val preset: FilmPreset? = if (stock != null) {
            FilmPreset(
                id = filmProfileId,
                name = stock.displayName,
                matrix = stock.fastMatrix,
                strength = 1.0f,
                iso = stock.boxIso
            )
        } else {
            // 舊配方 id 可能只存在於 FilmPresets（例如 fuji_c200）；仍必須真實存在。
            FilmPresets.byId(filmProfileId)?.let { found ->
                found.copy(strength = 1.0f)
            }
        }
        if (preset == null) {
            return FilmPresetResolution(null, "UNKNOWN_FILM_PRESET:$filmProfileId")
        }
        val decision = FilmMatrixMath.classify(preset.matrix, preset.strength)
        if (decision.status == FilmApplyStatus.FAILED) {
            return FilmPresetResolution(
                null,
                "INVALID_FILM_PRESET:$filmProfileId:${decision.reason}"
            )
        }
        return FilmPresetResolution(preset, null)
    }
}

data class FastFilmResult(
    val status: FilmApplyStatus,
    val pixels: IntArray?,
    val reason: String?
)

/**
 * FAST 匯出的純像素管線。實際 transform 可注入以便測試 null/OOM 失敗，
 * 預設使用 [FilmMatrixMath.applyToArgb] 做真正的逐像素色彩轉換。
 */
object FastFilmProcessor {
    fun process(
        pixels: IntArray,
        width: Int,
        height: Int,
        preset: FilmPreset?,
        customStrength: Float? = null,
        transform: (IntArray, FloatArray, Float) -> IntArray? = { p, m, s ->
            FilmMatrixMath.applyToArgb(p, m, s)
        }
    ): FastFilmResult {
        if (preset == null) {
            return FastFilmResult(FilmApplyStatus.FAILED, null, "UNKNOWN_FILM_PRESET")
        }
        if (width <= 0 || height <= 0) {
            return FastFilmResult(FilmApplyStatus.FAILED, null, "INVALID_DIMENSIONS")
        }
        val expected = width.toLong() * height.toLong()
        if (expected > Int.MAX_VALUE.toLong() || pixels.size < expected.toInt()) {
            return FastFilmResult(FilmApplyStatus.FAILED, null, "INVALID_PIXELS")
        }
        val strength = customStrength ?: preset.strength
        val decision = FilmMatrixMath.classify(preset.matrix, strength)
        if (decision.status == FilmApplyStatus.FAILED) {
            return FastFilmResult(FilmApplyStatus.FAILED, null, decision.reason)
        }
        val source = if (pixels.size == expected.toInt()) pixels.copyOf() else pixels.copyOf(expected.toInt())
        if (decision.status == FilmApplyStatus.IDENTITY) {
            return FastFilmResult(FilmApplyStatus.IDENTITY, source, decision.reason)
        }
        val result = try {
            transform(source, preset.matrix, strength.coerceIn(0f, 1f))
        } catch (_: OutOfMemoryError) {
            return FastFilmResult(FilmApplyStatus.FAILED, null, "OOM")
        } catch (t: Throwable) {
            return FastFilmResult(
                FilmApplyStatus.FAILED,
                null,
                "TRANSFORM_EXCEPTION:" + (t.message ?: t.javaClass.simpleName).replace(' ', '_')
            )
        }
        if (result == null) {
            return FastFilmResult(FilmApplyStatus.FAILED, null, "RENDER_NULL")
        }
        if (result.size != expected.toInt()) {
            return FastFilmResult(FilmApplyStatus.FAILED, null, "BAD_OUTPUT_SIZE")
        }
        return FastFilmResult(FilmApplyStatus.APPLIED, result, null)
    }
}
