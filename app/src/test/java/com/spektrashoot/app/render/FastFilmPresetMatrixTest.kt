package com.spektrashoot.app.render

import com.spektrashoot.app.model.EngineType
import com.spektrashoot.app.model.FilmRecipe
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * vc91-C：FAST 矩陣路徑必須真的用選中的底片 + 強度轉出不同像素，
 * 且與即時預覽/最終匯出的尺寸決策分離。全部使用生產像素轉換程式碼
 * （FilmPresetResolver + FastFilmProcessor + FilmMatrixMath）。
 */
class FastFilmPresetMatrixTest {

    private val input = intArrayOf(
        0xFFFF8040.toInt(), // (255,128,64)
        0xFF40C0FF.toInt(), // (64,192,255)
        0xFF808080.toInt(), // gray
        0xFF102030.toInt(), // (16,32,48)
        0xFFE0D0C0.toInt(), // (224,208,192)
        0xFF00FF00.toInt()  // pure green
    )
    private val width = 3
    private val height = 2

    private fun process(profileId: String, strength: Float? = null): FastFilmResult {
        val recipe = if (strength == null) {
            FilmRecipe(filmProfileId = profileId)
        } else {
            FilmRecipe(filmProfileId = profileId, filmStrength = strength)
        }
        val preset = FilmPresetResolver.resolve(recipe.filmProfileId).preset
        assertNotNull("preset must resolve for $profileId", preset)
        return FastFilmProcessor.process(
            pixels = input,
            width = width,
            height = height,
            preset = preset,
            customStrength = recipe.filmStrength
        )
    }

    @Test
    fun threeStocksProduceDistinctNonIdentityPixels() {
        val hp5 = process("ilford_hp5_plus_400", strength = 1.0f)
        val gold = process("kodak_gold_200", strength = 1.0f)
        val portra = process("kodak_portra_400", strength = 1.0f)

        for ((name, result) in listOf("HP5" to hp5, "Gold" to gold, "Portra" to portra)) {
            assertEquals("$name must apply the matrix", FilmApplyStatus.APPLIED, result.status)
            val out = result.pixels
            assertNotNull("$name must output pixels", out)
            assertNotEquals("$name must be non-identity", input.toList(), out!!.toList())
        }
        assertNotEquals("HP5 and Gold must differ", hp5.pixels!!.toList(), gold.pixels!!.toList())
        assertNotEquals("HP5 and Portra must differ", hp5.pixels!!.toList(), portra.pixels!!.toList())
        assertNotEquals("Gold and Portra must differ", gold.pixels!!.toList(), portra.pixels!!.toList())
    }

    @Test
    fun hp5OutputIsMonochromeWithEqualChannels() {
        val hp5 = process("ilford_hp5_plus_400", strength = 1.0f)
        assertEquals(FilmApplyStatus.APPLIED, hp5.status)
        val out = hp5.pixels!!
        for (pixel in out) {
            val r = (pixel shr 16) and 0xFF
            val g = (pixel shr 8) and 0xFF
            val b = pixel and 0xFF
            assertEquals("HP5 R=G", r, g)
            assertEquals("HP5 R=B", r, b)
        }
        // 非灰階輸入仍必須被轉成非恆等灰階
        assertTrue("HP5 output should contain varied luminance", out.toSet().size > 1)
    }

    @Test
    fun strengthZeroIsIdentityAndNative() {
        for (profileId in listOf("ilford_hp5_plus_400", "kodak_gold_200", "kodak_portra_400")) {
            val result = process(profileId, strength = 0.0f)
            assertEquals("$profileId strength 0 must be identity", FilmApplyStatus.IDENTITY, result.status)
            assertEquals("${profileId} identity reason", "STRENGTH_ZERO", result.reason)
            assertArrayEquals("$profileId strength 0 must preserve pixels", input, result.pixels)
        }
    }

    @Test
    fun selectedStrengthChangesFastOutput() {
        val half = process("kodak_portra_400", strength = 0.5f)
        val full = process("kodak_portra_400", strength = 1.0f)
        assertEquals(FilmApplyStatus.APPLIED, half.status)
        assertEquals(FilmApplyStatus.APPLIED, full.status)
        assertNotEquals("strength must alter the FAST transform", half.pixels!!.toList(), full.pixels!!.toList())
    }

    @Test
    fun recipeStrengthPersistsAcrossJsonAndLegacyDefaultsToOne() {
        val recipe = FilmRecipe(filmProfileId = "kodak_portra_400", filmStrength = 0.35f)
        val restored = FilmRecipe.fromJsonString(recipe.toJsonString())
        assertEquals(0.35f, restored.filmStrength, 0f)

        val legacy = org.json.JSONObject()
            .put("schemaVersion", 6)
            .put("filmProfileId", "kodak_portra_400")
        val migrated = FilmRecipe.fromJsonString(legacy.toString())
        assertEquals(1.0f, migrated.filmStrength, 0f)
    }

    @Test
    fun previewScaledTo640WhileExportStaysFullResolution() {
        val preview = LiveFilmPreview.scaledDimensions(4000, 3000, LiveFilmPreview.PREVIEW_MAX_LONG_EDGE)
        assertEquals(640 to 480, preview)
        assertTrue(maxOf(preview.first, preview.second) <= LiveFilmPreview.PREVIEW_MAX_LONG_EDGE)

        val export = ExportSizePolicy.plan(4000, 3000, maxPixels = 0L)
        assertEquals(ExportSizeStatus.FULL, export.status)
        assertEquals(4000, export.outputWidth)
        assertEquals(3000, export.outputHeight)
        assertFalse(export.downsampled)
        assertNotEquals("export must not be capped to preview size", preview, export.outputWidth to export.outputHeight)
    }

    @Test
    fun unavailableVulkanFallsBackHonestlyToFastWithReason() {
        val noNative = ExportBackendRoutePolicy.decide(
            nativeEngineStatus = null,
            vulkanAvailable = false,
            sessionPolicyAllowsFull = true
        )
        assertEquals(ExportBackend.FAST_FALLBACK, noNative.backend)
        assertTrue(noNative.fallbackReason!!.contains("NOT_TESTED"))

        val noVulkan = ExportBackendRoutePolicy.decide(
            nativeEngineStatus = "PASS",
            vulkanAvailable = false,
            sessionPolicyAllowsFull = true
        )
        assertEquals(ExportBackend.FAST_FALLBACK, noVulkan.backend)
        assertEquals("VULKAN_UNAVAILABLE", noVulkan.fallbackReason)
        // FULL 只有在 native PASS + Vulkan 可用 + 准入允許時才可宣稱。
        assertEquals(
            ExportBackend.SPECTRAL_FULL,
            ExportBackendRoutePolicy.decide(
                nativeEngineStatus = "PASS",
                vulkanAvailable = true,
                sessionPolicyAllowsFull = true
            ).backend
        )
    }

    @Test
    fun liveFrameKeyStillChangesWithPresetStrengthButNotRequestedEngine() {
        val preset = com.spektrashoot.app.model.FilmPresets.byId("kodak_portra_400")!!
        val base = LiveFilmPreview.filmGeneration(preset, 0.9f, EngineType.FAST, "roll-a")
        assertNotEquals(base, LiveFilmPreview.filmGeneration(preset, 0.4f, EngineType.FAST, "roll-a"))
        assertNotEquals(base, LiveFilmPreview.filmGeneration(preset, 0.9f, EngineType.FAST, "roll-b"))
    }

    @Test
    fun recipeTokenChangesGenerationKeyAndRejectsOldGenerationDelivery() {
        val preset = com.spektrashoot.app.model.FilmPresets.byId("kodak_portra_400")!!
        val sameWithoutToken = LiveFilmPreview.filmGeneration(preset, 1.0f, EngineType.FAST, "roll-a")
        assertEquals(
            sameWithoutToken,
            LiveFilmPreview.filmGeneration(preset, 1.0f, EngineType.FAST, "roll-a", null)
        )
        val recipeA = LiveFilmPreview.filmGeneration(preset, 1.0f, EngineType.FAST, "roll-a", "recipe-a:digest-1")
        val recipeB = LiveFilmPreview.filmGeneration(preset, 1.0f, EngineType.FAST, "roll-a", "recipe-b:digest-2")
        assertNotEquals("recipe identity must alter the generation", recipeA, recipeB)

        val oldKey = PreviewFrameKey(recipeA, bindEpoch = 7L, rotationDegrees = 0, cropToken = "rot=0;mirror=0;crop=none")
        val newKey = PreviewFrameKey(recipeB, bindEpoch = 7L, rotationDegrees = 0, cropToken = "rot=0;mirror=0;crop=none")
        assertEquals(
            LiveFilmPreview.DeliveryDecision.STALE_GENERATION,
            LiveFilmPreview.deliveryDecision(oldKey, newKey, 7L, cleared = false, previewEnabled = true)
        )
        assertEquals(
            LiveFilmPreview.DeliveryDecision.ACCEPT,
            LiveFilmPreview.deliveryDecision(newKey, newKey, 7L, cleared = false, previewEnabled = true)
        )
        assertEquals(
            LiveFilmPreview.DeliveryDecision.STALE_BIND_EPOCH,
            LiveFilmPreview.deliveryDecision(oldKey, oldKey, 8L, cleared = false, previewEnabled = true)
        )
        assertEquals(
            LiveFilmPreview.DeliveryDecision.CLEARED,
            LiveFilmPreview.deliveryDecision(newKey, newKey, 7L, cleared = true, previewEnabled = true)
        )
        assertEquals(
            LiveFilmPreview.DeliveryDecision.DISABLED,
            LiveFilmPreview.deliveryDecision(newKey, newKey, 7L, cleared = false, previewEnabled = false)
        )
    }

    @Test
    fun staleGenerationFrameCannotOverwriteNewPixelFrame() {
        val preset = com.spektrashoot.app.model.FilmPresets.byId("kodak_portra_400")!!
        val oldResult = process("kodak_portra_400", strength = 1.0f)
        val newResult = FastFilmProcessor.process(
            pixels = input, width = width, height = height,
            preset = com.spektrashoot.app.model.FilmPresets.byId("kodak_gold_200")!!,
            customStrength = 0.75f
        )
        assertEquals(FilmApplyStatus.APPLIED, oldResult.status)
        assertEquals(FilmApplyStatus.APPLIED, newResult.status)
        val oldKey = PreviewFrameKey(
            LiveFilmPreview.filmGeneration(preset, 1.0f, EngineType.FAST, "roll", "recipe-old:1"),
            7L, 0, "rot=0;mirror=0;crop=none"
        )
        val newKey = PreviewFrameKey(
            LiveFilmPreview.filmGeneration(preset, 0.75f, EngineType.FAST, "roll", "recipe-new:2"),
            7L, 0, "rot=0;mirror=0;crop=none"
        )
        var activeFrame: List<Int> = newResult.pixels!!.toList()
        val staleDecision = LiveFilmPreview.deliveryDecision(oldKey, newKey, 7L, cleared = false, previewEnabled = true)
        if (staleDecision == LiveFilmPreview.DeliveryDecision.ACCEPT) {
            activeFrame = oldResult.pixels!!.toList()
        }
        assertEquals(LiveFilmPreview.DeliveryDecision.STALE_GENERATION, staleDecision)
        assertEquals("new frame must stay intact", newResult.pixels!!.toList(), activeFrame)
        assertNotEquals("old and new pixels must really differ", oldResult.pixels!!.toList(), activeFrame)

        val accepted = LiveFilmPreview.deliveryDecision(newKey, newKey, 7L, cleared = false, previewEnabled = true)
        assertEquals(LiveFilmPreview.DeliveryDecision.ACCEPT, accepted)
        activeFrame = newResult.pixels!!.toList()
        assertEquals(newResult.pixels!!.toList(), activeFrame)
    }

    @Test
    fun fastPreviewAndFullResolutionExportProduceRealPixelsAtTheirOwnSizes() {
        val srcW = 800
        val srcH = 600
        val fullInput = IntArray(srcW * srcH) { i ->
            val x = i % srcW
            val y = i / srcW
            val r = (x * 255) / (srcW - 1)
            val g = (y * 255) / (srcH - 1)
            val b = ((x + y) * 127) / (srcW + srcH - 2)
            (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        }
        val (previewW, previewH) = LiveFilmPreview.scaledDimensions(
            srcW, srcH, LiveFilmPreview.PREVIEW_MAX_LONG_EDGE
        )
        assertEquals(640 to 480, previewW to previewH)
        val previewInput = IntArray(previewW * previewH) { i ->
            val x = ((i % previewW) * srcW) / previewW
            val y = ((i / previewW) * srcH) / previewH
            fullInput[y * srcW + x]
        }
        val portra = FilmPresetResolver.resolve("kodak_portra_400").preset!!

        val previewOut = FastFilmProcessor.process(previewInput, previewW, previewH, portra, 1.0f)
        assertEquals(FilmApplyStatus.APPLIED, previewOut.status)
        assertEquals(previewW * previewH, previewOut.pixels!!.size)
        assertNotEquals(previewInput.toList(), previewOut.pixels!!.toList())

        // 匯出向 FULL 請求，但環境無 Vulkan/native PASS → 誠實退回 FAST，仍在全尺寸上做真像素轉換。
        val route = ExportBackendRoutePolicy.decide(
            nativeEngineStatus = "PASS",
            vulkanAvailable = false,
            sessionPolicyAllowsFull = true
        )
        assertEquals(ExportBackend.FAST_FALLBACK, route.backend)
        assertEquals("VULKAN_UNAVAILABLE", route.fallbackReason)
        val plan = ExportSizePolicy.plan(srcW, srcH, maxPixels = 0L)
        assertEquals(ExportSizeStatus.FULL, plan.status)
        assertEquals(srcW to srcH, plan.outputWidth to plan.outputHeight)
        val fullOut = FastFilmProcessor.process(fullInput, srcW, srcH, portra, 1.0f)
        assertEquals(FilmApplyStatus.APPLIED, fullOut.status)
        assertEquals(srcW * srcH, fullOut.pixels!!.size)
        assertNotEquals(fullInput.toList(), fullOut.pixels!!.toList())
        assertNotEquals("preview and export pixel buffers differ in size", previewOut.pixels!!.size, fullOut.pixels!!.size)
    }
}
