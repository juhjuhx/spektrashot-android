package com.spektrashoot.app.render

import com.spektrashoot.app.model.EngineType
import com.spektrashoot.app.model.FilmPreset
import com.spektrashoot.app.model.ProfileManifestCatalogue

/**
 * 匯出前的純 Kotlin 預檢：在進入 SPECTRAL / FAST 之前先確認配方真的能套用。
 *
 * 為什麼需要：原生 SPECTRAL 的 setParams 對未知 film_stock 可能退回引擎
 * 預設底片（例如 kodak_portra_400），讓「缺表」或「非中性但誤走 identity」
 * 變成看似成功的成片。這裡先以共用 canonical/native profile 解析 +
 * 依 requested engine 分流的判定拒絕，不讓任何後端把原片或錯誤 profile 當成完成品。
 *
 * - SPECTRAL：只驗 native profile/資產存在且支援；不套 FAST matrix/identity
 *   檢查（filmStrength 是 FAST-only，允許 0）。
 * - FAST：用 FilmPresetResolver + FilmMatrixMath 判定矩陣與強度（零強度/恆等明示）。
 */
object FilmExportPreflight {

    data class Decision(
        val allowed: Boolean,
        val preset: FilmPreset?,
        val effectiveStrength: Float,
        val failureReason: String?,
        val canonicalProfileId: String? = null,
        val requestedEngine: EngineType? = null,
        val nativeProfileId: String? = null,
        val applyStatus: FilmApplyStatus? = null
    )

    data class NativeProfileResolution(
        val canonicalId: String?,
        val assetPath: String?,
        val failureReason: String?
    )

    /**
     * canonical/native profile 解析：id 必須是安全 stock name，且存在於打包
     * 的 profile 資產清單並支援 SPECTRAL。Kotlin FAST preset 只有部分支，
     * 但 assets/resources/profiles 有的 native profile（例如 kodak_portra_800、
     * kodak_vision3_500t 等）都要被接受。
     */
    fun canonicalProfileId(raw: String?): String? {
        if (raw == null) return null
        val id = FilmPresetResolver.canonicalId(raw.trim())
        if (id.isEmpty() || id.length > 96) return null
        if (!id.all { c ->
                (c in 'a'..'z') || (c in 'A'..'Z') || (c in '0'..'9') || c == '_' || c == '-'
            }
        ) return null
        return id
    }

    fun resolveNativeProfile(filmProfileId: String?): NativeProfileResolution {
        val canonical = canonicalProfileId(filmProfileId)
            ?: return NativeProfileResolution(
                canonicalId = null,
                assetPath = null,
                failureReason = "NATIVE_PROFILE_INVALID_ID:${filmProfileId ?: "<null>"}"
            )
        val entry = ProfileManifestCatalogue.filmEntry(canonical)
            ?: return NativeProfileResolution(
                canonicalId = canonical,
                assetPath = null,
                failureReason = "NATIVE_PROFILE_UNAVAILABLE:$canonical"
            )
        if (entry.loadStatus != "LOADED_VALID") {
            return NativeProfileResolution(
                canonicalId = canonical,
                assetPath = null,
                failureReason = "NATIVE_PROFILE_EXCLUDED:$canonical:${entry.loadStatus}"
            )
        }
        if (!supportsSpectral(entry.nativeCompatibility)) {
            return NativeProfileResolution(
                canonicalId = canonical,
                assetPath = null,
                failureReason = "NATIVE_PROFILE_UNSUPPORTED:$canonical:${entry.nativeCompatibility}"
            )
        }
        val expectedAsset = "resources/profiles/$canonical.json"
        if (entry.assetPath.isBlank() || entry.assetPath != expectedAsset) {
            return NativeProfileResolution(
                canonicalId = canonical,
                assetPath = null,
                failureReason = "NATIVE_PROFILE_ASSET_MISSING:$canonical"
            )
        }
        return NativeProfileResolution(canonical, entry.assetPath, null)
    }

    private fun supportsSpectral(compatibility: String): Boolean {
        val normalized = compatibility.trim().uppercase()
        return normalized == "BOTH" || normalized == "SPECTRAL" || normalized == "SPECTRAL_ONLY"
    }

    /** 依 requested engine 分流；FAST 才跑矩陣/強度檢查，SPECTRAL 只驗 native profile。 */
    fun evaluateForEngine(
        engineType: EngineType,
        filmProfileId: String,
        customStrength: Float?
    ): Decision = when (engineType) {
        EngineType.SPECTRAL -> evaluateSpectral(filmProfileId, customStrength)
        EngineType.FAST -> evaluateFast(filmProfileId, customStrength)
    }

    /** 既有 FAST 預檢 API（保持向後相容）。 */
    fun evaluate(filmProfileId: String, customStrength: Float?): Decision =
        evaluateFast(filmProfileId, customStrength)

    private fun evaluateSpectral(filmProfileId: String, customStrength: Float?): Decision {
        if (customStrength != null && !customStrength.isFinite()) {
            return Decision(
                allowed = false,
                preset = null,
                effectiveStrength = customStrength,
                failureReason = "NATIVE_PROFILE_INVALID_STRENGTH",
                canonicalProfileId = canonicalProfileId(filmProfileId),
                requestedEngine = EngineType.SPECTRAL,
                nativeProfileId = null,
                applyStatus = FilmApplyStatus.FAILED
            )
        }
        val native = resolveNativeProfile(filmProfileId)
        if (native.failureReason != null) {
            return Decision(
                allowed = false,
                preset = null,
                effectiveStrength = customStrength ?: 0f,
                failureReason = native.failureReason,
                canonicalProfileId = native.canonicalId,
                requestedEngine = EngineType.SPECTRAL,
                nativeProfileId = null,
                applyStatus = FilmApplyStatus.FAILED
            )
        }
        // SPECTRAL 的 filmStrength 是 FAST-only；0 或任何數值都不應被 FAST
        // matrix/identity 擋下，也不要求 Kotlin FAST preset 存在。
        return Decision(
            allowed = true,
            preset = null,
            effectiveStrength = customStrength ?: 0f,
            failureReason = null,
            canonicalProfileId = native.canonicalId,
            requestedEngine = EngineType.SPECTRAL,
            nativeProfileId = native.canonicalId,
            applyStatus = FilmApplyStatus.APPLIED
        )
    }

    private fun evaluateFast(filmProfileId: String, customStrength: Float?): Decision {
        val canonical = canonicalProfileId(filmProfileId)
            ?: return Decision(
                allowed = false,
                preset = null,
                effectiveStrength = 0f,
                failureReason = "FILM_PRESET_UNAVAILABLE:INVALID_PROFILE_ID:$filmProfileId",
                canonicalProfileId = null,
                requestedEngine = EngineType.FAST,
                applyStatus = FilmApplyStatus.FAILED
            )
        val resolution = FilmPresetResolver.resolve(canonical)
        val preset = resolution.preset
            ?: return Decision(
                allowed = false,
                preset = null,
                effectiveStrength = 0f,
                failureReason = "FILM_PRESET_UNAVAILABLE:${resolution.failureReason ?: "UNKNOWN"}",
                canonicalProfileId = canonical,
                requestedEngine = EngineType.FAST,
                applyStatus = FilmApplyStatus.FAILED
            )
        val strength = normaliseStrength(customStrength ?: preset.strength)
        val decision = FilmMatrixMath.classify(preset.matrix, strength)
        return when (decision.status) {
            FilmApplyStatus.APPLIED -> Decision(
                allowed = true,
                preset = preset,
                effectiveStrength = strength,
                failureReason = null,
                canonicalProfileId = canonical,
                requestedEngine = EngineType.FAST,
                applyStatus = FilmApplyStatus.APPLIED
            )
            FilmApplyStatus.IDENTITY -> Decision(
                allowed = false,
                preset = preset,
                effectiveStrength = strength,
                failureReason = "FILM_IDENTITY:${decision.reason ?: "IDENTITY"}",
                canonicalProfileId = canonical,
                requestedEngine = EngineType.FAST,
                applyStatus = FilmApplyStatus.IDENTITY
            )
            FilmApplyStatus.FAILED -> Decision(
                allowed = false,
                preset = preset,
                effectiveStrength = strength,
                failureReason = "FILM_RENDER_FAILED:${decision.reason ?: "FAILED"}",
                canonicalProfileId = canonical,
                requestedEngine = EngineType.FAST,
                applyStatus = FilmApplyStatus.FAILED
            )
        }
    }

    private fun normaliseStrength(raw: Float): Float =
        if (!raw.isFinite()) raw else raw.coerceIn(0f, 1f)
}
