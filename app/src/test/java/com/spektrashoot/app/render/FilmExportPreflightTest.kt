package com.spektrashoot.app.render

import com.spektrashoot.app.model.EngineType
import com.spektrashoot.app.model.FilmRecipe
import com.spektrashoot.app.model.FilmStockCatalogue
import com.spektrashoot.app.model.ProfileManifestCatalogue
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** G0 — 匯出預檢分流：SPECTRAL 驗 native profile，FAST 才跑矩陣/強度判定。 */
class FilmExportPreflightTest {

    private fun repoFile(path: String): File {
        val candidates = listOf(File(path), File("../$path"), File("../../$path"))
        return candidates.firstOrNull { it.isFile }
            ?: throw AssertionError("$path not found from ${File(".").absolutePath}")
    }

    @Test
    fun spectralAcceptsNativeProfilesMissingFromKotlinFastPresets() {
        val nativeOnly = ProfileManifestCatalogue.auditedFilms.filter {
            FilmPresetResolver.resolve(it.profileId).preset == null
        }
        assertTrue("expected native-only film profiles in manifest", nativeOnly.isNotEmpty())
        val ids = nativeOnly.map { it.profileId }.toSet()
        assertTrue("kodak_portra_800 must be accepted as native profile", "kodak_portra_800" in ids)
        assertTrue("kodak_vision3_500t must be accepted as native profile", "kodak_vision3_500t" in ids)

        val loadedValid = ProfileManifestCatalogue.auditedFilms.filter { it.loadStatus == "LOADED_VALID" }
        assertTrue("expected LOADED_VALID films in manifest", loadedValid.isNotEmpty())
        for (entry in loadedValid) {
            val asset = repoFile("app/src/main/assets/${entry.assetPath}")
            assertTrue("manifest asset must exist: ${entry.assetPath}", asset.isFile)
            val decision = FilmExportPreflight.evaluateForEngine(
                EngineType.SPECTRAL, entry.profileId, 1f
            )
            assertTrue(
                "SPECTRAL must accept LOADED_VALID native profile ${entry.profileId}: ${decision.failureReason}",
                decision.allowed
            )
            assertEquals(entry.profileId, decision.canonicalProfileId)
            assertEquals(entry.profileId, decision.nativeProfileId)
        }
        for (id in listOf(
            "kodak_portra_800", "kodak_vision3_500t",
            "kodak_ultramax_400", "kodak_kodachrome_64",
        )) {
            val decision = FilmExportPreflight.evaluateForEngine(EngineType.SPECTRAL, id, 0f)
            assertTrue("SPECTRAL must accept $id: ${decision.failureReason}", decision.allowed)
        }
    }

    @Test
    fun excludedLicensePendingNativeProfilesAreRejectedWithClearReason() {
        val excluded = ProfileManifestCatalogue.auditedFilms.filter {
            it.loadStatus == "EXCLUDED_LICENSE_PENDING"
        }
        assertTrue("expected EXCLUDED_LICENSE_PENDING films in manifest", excluded.size >= 2)
        val names = excluded.map { it.name }.toSet()
        assertTrue("CineStill 800T must be covered as excluded", names.any { it.contains("CineStill 800T") })
        assertTrue("Neopan Acros II must be covered as excluded", names.any { it.contains("Neopan") })

        for (entry in excluded) {
            val decision = FilmExportPreflight.evaluateForEngine(
                EngineType.SPECTRAL, entry.profileId, 1f
            )
            assertFalse(
                "excluded ${entry.profileId} must not be allowed",
                decision.allowed
            )
            assertEquals(
                "NATIVE_PROFILE_EXCLUDED:${entry.profileId}:${entry.loadStatus}",
                decision.failureReason
            )
            assertEquals(entry.profileId, decision.canonicalProfileId)
            assertEquals(null, decision.nativeProfileId)
            assertEquals(EngineType.SPECTRAL, decision.requestedEngine)
            assertEquals(FilmApplyStatus.FAILED, decision.applyStatus)
        }
    }

    @Test
    fun spectralAllowsZeroStrengthAndIgnoresFastIdentityClassification() {
        // 同一個 profile：FAST 在 strength=0 是 IDENTITY 必須拒絕；SPECTRAL 是
        // native profile 且 filmStrength 是 FAST-only，必須接受。
        val fastZero = FilmExportPreflight.evaluateForEngine(
            EngineType.FAST, "ilford_hp5_plus_400", 0f
        )
        assertFalse(fastZero.allowed)
        assertTrue(fastZero.failureReason!!.startsWith("FILM_IDENTITY:"))
        assertEquals(FilmApplyStatus.IDENTITY, fastZero.applyStatus)

        val spectralZero = FilmExportPreflight.evaluateForEngine(
            EngineType.SPECTRAL, "ilford_hp5_plus_400", 0f
        )
        assertTrue("SPECTRAL strength=0 must be allowed: ${spectralZero.failureReason}", spectralZero.allowed)
        assertNotNull(spectralZero.nativeProfileId)

        // FAST identity preset matrix rejected; SPECTRAL same profile accepted (not matrix-gated).
        val identityPreset = FilmPresetResolver.resolve("kodak_gold_200").preset!!.copy(
            matrix = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)
        )
        assertEquals(FilmApplyStatus.IDENTITY, FilmMatrixMath.classify(identityPreset.matrix, 1f).status)
        val spectral = FilmExportPreflight.evaluateForEngine(
            EngineType.SPECTRAL, "kodak_gold_200", 1f
        )
        assertTrue(spectral.allowed)
        assertFalse(spectral.failureReason != null)
    }

    @Test
    fun missingInvalidAndUnsupportedProfilesFailWithSingleClearReason() {
        val spectralMissing = FilmExportPreflight.evaluateForEngine(
            EngineType.SPECTRAL, "no_such_native_stock", 1f
        )
        assertFalse(spectralMissing.allowed)
        assertEquals("NATIVE_PROFILE_UNAVAILABLE:no_such_native_stock", spectralMissing.failureReason)
        assertEquals(EngineType.SPECTRAL, spectralMissing.requestedEngine)

        val fastMissing = FilmExportPreflight.evaluateForEngine(
            EngineType.FAST, "no_such_fast_stock", 1f
        )
        assertFalse(fastMissing.allowed)
        assertTrue(fastMissing.failureReason!!.startsWith("FILM_PRESET_UNAVAILABLE:"))

        val pathTraversal = FilmExportPreflight.evaluateForEngine(
            EngineType.SPECTRAL, "../profiles/kodak_portra_400", 1f
        )
        assertFalse(pathTraversal.allowed)
        assertTrue(pathTraversal.failureReason!!.startsWith("NATIVE_PROFILE_INVALID_ID:"))

        val nanStrength = FilmExportPreflight.evaluateForEngine(
            EngineType.SPECTRAL, "kodak_portra_400", Float.NaN
        )
        assertFalse(nanStrength.allowed)
        assertEquals("NATIVE_PROFILE_INVALID_STRENGTH", nanStrength.failureReason)

        val fastNan = FilmExportPreflight.evaluateForEngine(
            EngineType.FAST, "kodak_portra_400", Float.NaN
        )
        assertFalse(fastNan.allowed)
        assertTrue(fastNan.failureReason!!.startsWith("FILM_RENDER_FAILED:NON_FINITE_STRENGTH"))
    }

    @Test
    fun legacyAliasesResolveThroughCanonicalManifestStatus() {
        val aliases = FilmStockCatalogue.LEGACY_EQUIVALENT_ALIASES
        assertTrue("expected legacy aliases", aliases.isNotEmpty())
        assertTrue("fuji_c200 must be covered", "fuji_c200" in aliases)
        for ((alias, canonical) in aliases) {
            val entry = ProfileManifestCatalogue.filmEntry(canonical)
            val decision = FilmExportPreflight.evaluateForEngine(EngineType.SPECTRAL, alias, 1f)
            assertEquals(canonical, FilmExportPreflight.canonicalProfileId(alias))
            if (entry?.loadStatus == "LOADED_VALID" &&
                entry.assetPath == "resources/profiles/$canonical.json"
            ) {
                assertTrue(
                    "alias $alias -> $canonical must be allowed: ${decision.failureReason}",
                    decision.allowed
                )
                assertEquals(canonical, decision.canonicalProfileId)
                assertEquals(canonical, decision.nativeProfileId)
            } else {
                assertFalse("alias $alias -> $canonical must be rejected", decision.allowed)
            }
        }
        val c200 = FilmExportPreflight.evaluateForEngine(EngineType.SPECTRAL, "fuji_c200", 0f)
        assertTrue("fuji_c200 alias must resolve to LOADED_VALID fujifilm_c200: ${c200.failureReason}", c200.allowed)
        assertEquals("fujifilm_c200", c200.canonicalProfileId)

        val excluded = FilmExportPreflight.evaluateForEngine(
            EngineType.SPECTRAL, "fujifilm_neopan_acros_100_ii", 1f
        )
        assertFalse(excluded.allowed)
        assertTrue(
            excluded.failureReason!!.startsWith("NATIVE_PROFILE_EXCLUDED:fujifilm_neopan_acros_100_ii:")
        )
        val unknownAlias = FilmExportPreflight.evaluateForEngine(EngineType.SPECTRAL, "fuji_unknown_alias", 1f)
        assertFalse(unknownAlias.allowed)
        assertEquals("NATIVE_PROFILE_UNAVAILABLE:fuji_unknown_alias", unknownAlias.failureReason)
    }

    @Test
    fun fastNonZeroPresetIsAllowedAndReturnsPreset() {
        val decision = FilmExportPreflight.evaluateForEngine(
            EngineType.FAST, "kodak_gold_200", 0.85f
        )
        assertTrue(decision.allowed)
        assertNotNull(decision.preset)
        assertEquals(0.85f, decision.effectiveStrength, 0.0001f)
        assertEquals(EngineType.FAST, decision.requestedEngine)
        assertEquals("kodak_gold_200", decision.canonicalProfileId)
        assertEquals(FilmApplyStatus.APPLIED, decision.applyStatus)
    }

    @Test
    fun recipeEngineFieldDoesNotChangePreflightDecisionContract() {
        val recipe = FilmRecipe(filmProfileId = "k", filmStrength = 2f)
        // 預設值是 SPECTRAL；這裡確認 evaluateForEngine 是顯式參數，不從 recipe 猜。
        assertTrue(FilmExportPreflight.evaluateForEngine(EngineType.SPECTRAL, "kodak_gold_200", recipe.filmStrength).allowed)
        assertEquals(1f, FilmExportPreflight.evaluate("kodak_gold_200", recipe.filmStrength).effectiveStrength, 0.0001f)
    }
}
