package com.spektrashoot.app.render

import com.spektrashoot.app.model.FilmPreset

/**
 * 匯出前的純 Kotlin 預檢：在進入 SPECTRAL / FAST 之前先確認配方真的能套用。
 *
 * 為什麼需要：原生 SPECTRAL 的 setParams 對未知 film_stock 可能退回引擎
 * 預設底片（例如 kodak_portra_400），讓「缺表」或「非中性但誤走 identity」
 * 變成看似成功的成片。這裡先以 FilmPresetResolver + FilmMatrixMath 判定，
 * 失敗就明確拒絕，不讓任何後端把原片或錯誤 profile 當成完成品。
 */
object FilmExportPreflight {

    data class Decision(
        val allowed: Boolean,
        val preset: FilmPreset?,
        val effectiveStrength: Float,
        val failureReason: String?
    )

    fun evaluate(filmProfileId: String, customStrength: Float?): Decision {
        val resolution = FilmPresetResolver.resolve(filmProfileId)
        val preset = resolution.preset
            ?: return Decision(
                allowed = false,
                preset = null,
                effectiveStrength = 0f,
                failureReason = "FILM_PRESET_UNAVAILABLE:${resolution.failureReason ?: "UNKNOWN"}"
            )
        val strength = normaliseStrength(customStrength ?: preset.strength)
        val decision = FilmMatrixMath.classify(preset.matrix, strength)
        return when (decision.status) {
            FilmApplyStatus.APPLIED -> Decision(true, preset, strength, null)
            FilmApplyStatus.IDENTITY -> Decision(
                allowed = false,
                preset = preset,
                effectiveStrength = strength,
                failureReason = "FILM_IDENTITY:${decision.reason ?: "IDENTITY"}"
            )
            FilmApplyStatus.FAILED -> Decision(
                allowed = false,
                preset = preset,
                effectiveStrength = strength,
                failureReason = "FILM_RENDER_FAILED:${decision.reason ?: "FAILED"}"
            )
        }
    }

    private fun normaliseStrength(raw: Float): Float =
        if (!raw.isFinite()) raw else raw.coerceIn(0f, 1f)
}
