package com.spektrashoot.app.render

import android.graphics.Bitmap
import com.spektrashoot.app.model.EngineType
import com.spektrashoot.app.model.FilmAssetStatus
import com.spektrashoot.app.model.FilmCanonicalResolution
import com.spektrashoot.app.model.FilmPreset
import com.spektrashoot.app.model.FilmRecipe
import com.spektrashoot.app.model.FilmStock
import com.spektrashoot.app.model.FilmStockCatalogue
import com.spektrashoot.app.model.PrintTargetResolution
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

/**
 * 一次選卷事件的純契約：選卷、預設紙、配方、preset 與 preview generation 一起更新，
 * 且不覆寫獨立的機身片幅/畫幅。
 */
data class StockSelectionPlan(
    val accepted: Boolean,
    val resolution: FilmCanonicalResolution,
    val stock: FilmStock?,
    val preset: FilmPreset?,
    val recipe: FilmRecipe,
    val previewGenerationDelta: Int,
    val reason: String?,
    val fallbackReason: String? = null,
)

/**
 * 既有唯一 resolver：canonical ID / availability / print target 都由此查詢。
 * 內部資料在 FilmStockCatalogue（既有 catalog），不建立第二套 catalog/resolver。
 */
object FilmPresetResolver {

    fun resolveCanonical(filmProfileId: String): FilmCanonicalResolution =
        FilmStockCatalogue.resolveCanonical(filmProfileId)

    fun resolvePrintTarget(filmProfileId: String, paperProfileId: String): PrintTargetResolution =
        FilmStockCatalogue.resolvePrintTarget(filmProfileId, paperProfileId)

    fun canonicalId(rawId: String): String = FilmStockCatalogue.canonicalIdOrSelf(rawId)

    fun canonicalRecipeFilmId(rawId: String): String =
        FilmStockCatalogue.canonicalIdForRecipe(rawId)

    fun resolveStoredFilmId(
        rawId: String?,
        defaultId: String = "kodak_portra_400",
    ): com.spektrashoot.app.model.StoredFilmIdResolution =
        FilmStockCatalogue.resolveStoredFilmId(rawId, defaultId)

    fun compatiblePapersFor(filmProfileId: String): Set<String> =
        FilmStockCatalogue.compatiblePapersFor(filmProfileId)

    fun legacyAliasesFor(canonicalId: String): List<String> =
        FilmStockCatalogue.legacyAliasesFor(canonicalId)

    fun resolve(filmProfileId: String): FilmPresetResolution {
        val resolution = FilmStockCatalogue.resolveCanonical(filmProfileId)
        val preset = resolution.preset
        if (preset == null) {
            return FilmPresetResolution(null, failureReason(resolution))
        }
        val decision = FilmMatrixMath.classify(preset.matrix, preset.strength)
        if (decision.status == FilmApplyStatus.FAILED) {
            return FilmPresetResolution(
                null,
                "INVALID_FILM_PRESET:${resolution.canonicalId}:${decision.reason}"
            )
        }
        return FilmPresetResolution(preset, null)
    }

    private fun failureReason(resolution: FilmCanonicalResolution): String {
        val id = resolution.canonicalId
        val raw = resolution.requestedId
        val reason = resolution.reason.orEmpty()
        return when {
            raw.isBlank() -> "UNKNOWN_FILM_PRESET:<blank>"
            resolution.status == FilmAssetStatus.INTERNAL -> "NOT_A_FILM:$id"
            reason.startsWith("LICENSE_PENDING") -> "FILM_UNAVAILABLE_LICENSE:$id"
            reason.startsWith("UNAVAILABLE_LEGACY") -> "FILM_UNAVAILABLE_DISTINCT_STOCK:$id"
            reason.startsWith("PAPER_NOT_FILM") -> "FILM_UNAVAILABLE_PAPER:$id"
            resolution.status == FilmAssetStatus.VERIFIED ->
                "FILM_FAST_UNAVAILABLE:NO_FAST_MATRIX:$id"
            else -> "UNKNOWN_FILM_PRESET:$id"
        }
    }

    /**
     * 純選卷計畫：不可用/未知 id 不更新任何狀態；可用 id 一次更新 canonical id、
     * 預設紙、filmStrength、preset、stock 與 preview generation（delta=1）。
     * filmFormat / filmFormatMm / outputAspectRatio 屬獨立機身與畫幅，不覆寫。
     */
    fun planStockSelection(
        requestedId: String,
        currentRecipe: FilmRecipe,
        activeEngine: EngineType,
        currentStock: FilmStock? = null,
    ): StockSelectionPlan {
        val resolution = FilmStockCatalogue.resolveCanonical(requestedId)
        if (!resolution.isAvailable) {
            return StockSelectionPlan(
                accepted = false,
                resolution = resolution,
                stock = currentStock,
                preset = null,
                recipe = currentRecipe,
                previewGenerationDelta = 0,
                reason = resolution.reason,
            )
        }
        val stock = resolution.stock
        if (stock == null) {
            return StockSelectionPlan(
                accepted = false,
                resolution = resolution,
                stock = currentStock,
                preset = resolution.preset,
                recipe = currentRecipe,
                previewGenerationDelta = 0,
                reason = "NO_STOCK_METADATA:${resolution.canonicalId}",
            )
        }
        val preset = resolution.preset
        val engineFallback = !resolution.supportsFull && activeEngine == EngineType.SPECTRAL
        val engine = if (engineFallback) EngineType.FAST else activeEngine
        val fallbackReason = if (engineFallback) {
            "FAST_ONLY_FALLBACK:${resolution.canonicalId} 無 native profile，SPECTRAL 不可用，已改用 FAST（${resolution.reason ?: "FAST_ONLY"}）"
        } else {
            null
        }
        val keepFormat = FilmRecipe.filmFormats.any { it.first == currentRecipe.filmFormat }
        val nextRecipe = currentRecipe.copy(
            filmProfileId = resolution.canonicalId,
            paperProfileId = stock.defaultPrintMedium.ifBlank { currentRecipe.paperProfileId },
            filmFormat = if (keepFormat) currentRecipe.filmFormat else stock.defaultFilmFormat,
            filmFormatMm = if (keepFormat) {
                currentRecipe.filmFormatMm
            } else {
                FilmRecipe.filmFormats.firstOrNull { it.first == stock.defaultFilmFormat }?.second ?: 35.0f
            },
            outputAspectRatio = currentRecipe.outputAspectRatio,
            engineType = engine,
            filmStrength = preset?.strength ?: currentRecipe.filmStrength,
        )
        return StockSelectionPlan(
            accepted = true,
            resolution = resolution,
            stock = stock,
            preset = preset,
            recipe = nextRecipe,
            previewGenerationDelta = 1,
            reason = fallbackReason,
            fallbackReason = fallbackReason,
        )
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
