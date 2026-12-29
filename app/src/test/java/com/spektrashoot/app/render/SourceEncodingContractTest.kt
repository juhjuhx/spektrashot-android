package com.spektrashoot.app.render

import com.spektrashoot.app.model.FilmRecipe
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * #43 8186776593 P0（RAW native colour encoding contract）JVM 單元測試：
 *  - SourceEncoding 是 ingress/session 的身份，不因配方而變
 *  - toSpektraLabParamsJson 依 sourceEncoding 寫 input_color_space / input_cctf_decoding
 *  - bitmap session = sRGB encoded；RAW linear session = ProPhoto RGB / linear
 *  - session reuse identity 包含 sourceEncoding
 *  - RAW ingress 固定 demosaic quality（2+!fuji_width）並記錄 as-shot/fallback WB
 */
class SourceEncodingContractTest {

    // ── SourceEncoding enum 合約 ────────────────────────────────────────

    @Test
    fun sourceEncodingHasExactNativeContractStrings() {
        assertEquals("sRGB", SourceEncoding.SRGB_ENCODED.colorSpace)
        assertEquals(true, SourceEncoding.SRGB_ENCODED.cctfDecoding)
        assertEquals("ProPhoto RGB", SourceEncoding.PROPHOTO_LINEAR.colorSpace)
        assertEquals(false, SourceEncoding.PROPHOTO_LINEAR.cctfDecoding)
        assertSame(SourceEncoding.SRGB_ENCODED, SourceEncoding.DEFAULT)
    }

    // ── 配方 JSON 依 ingress 編碼，不硬編碼 sRGB ─────────────────────────

    @Test
    fun defaultParamsJsonLabelsBitmapInputAsEncodedSrgb() {
        val json = JSONObject(FilmRecipe().toSpektraLabParamsJson())
        assertEquals("sRGB", json.getString("input_color_space"))
        assertTrue(json.getBoolean("input_cctf_decoding"))
        assertEquals(SourceEncoding.DEFAULT.colorSpace, json.getString("input_color_space"))
    }

    @Test
    fun proPhotoLinearParamsJsonNeverClaimsSrgbOrEncodedTransfer() {
        val json = JSONObject(FilmRecipe().toSpektraLabParamsJson(SourceEncoding.PROPHOTO_LINEAR))
        assertEquals("ProPhoto RGB", json.getString("input_color_space"))
        assertFalse(json.getBoolean("input_cctf_decoding"))
    }

    @Test
    fun recipeParamsJsonEncodingFollowsArgumentNotRecipeFields() {
        val a = JSONObject(FilmRecipe(filmExposureEV = 1.0f).toSpektraLabParamsJson(SourceEncoding.PROPHOTO_LINEAR))
        val b = JSONObject(FilmRecipe(filmExposureEV = -1.0f).toSpektraLabParamsJson(SourceEncoding.PROPHOTO_LINEAR))
        assertEquals("ProPhoto RGB", a.getString("input_color_space"))
        assertEquals("ProPhoto RGB", b.getString("input_color_space"))
        assertFalse(a.getBoolean("input_cctf_decoding"))
        assertFalse(b.getBoolean("input_cctf_decoding"))
    }

    // ── 結構契約：session / engine / coordinator 都把 encoding 帶上 ───────

    @Test
    fun spectralSessionCarriesSourceEncodingIntoBothApplyPaths() {
        val kt = readRepoFile("java/com/spektrashoot/app/render/SpectralSession.kt")
        assertTrue(kt.contains("val sourceEncoding: SourceEncoding"))
        val calls = Regex("recipe\\.toSpektraLabParamsJson\\(sourceEncoding\\)").findAll(kt).count()
        assertEquals("applyRecipe 與 applyRecipeWithInvalidation 都要用 session encoding", 2, calls)
        assertFalse("不得再無參數呼叫（會落回 sRGB）", kt.contains("recipe.toSpektraLabParamsJson()"))
    }

    @Test
    fun spectralEngineBindsBitmapToSrgbAndRawLinearToProPhoto() {
        val kt = readRepoFile("java/com/spektrashoot/app/render/SpectralEngine.kt")
        assertTrue(kt.contains("SpectralSession(nativeSession, w, h, SourceEncoding.SRGB_ENCODED)"))
        assertTrue(kt.contains("SpectralSession(nativeSession, width, height, SourceEncoding.PROPHOTO_LINEAR)"))
        // 不得留下未帶 encoding 的 3-arg 建構（會落回預設 sRGB）
        assertFalse(Regex("SpectralSession\\(nativeSession, (w, h|width, height)\\)").containsMatchIn(kt))
    }

    @Test
    fun renderCoordinatorSessionReuseRequiresSameSourceEncoding() {
        val kt = readRepoFile("java/com/spektrashoot/app/render/RenderCoordinator.kt")
        assertTrue(kt.contains("encoding: SourceEncoding"))
        assertTrue(kt.contains("existing.sourceEncoding == encoding"))
        assertTrue(kt.contains("SourceEncoding.SRGB_ENCODED"))
        assertTrue(kt.contains("SourceEncoding.PROPHOTO_LINEAR"))
        // 兩種 ingress 各自帶對應 encoding 進入 getOrCreateSessionLocked
        assertTrue(Regex("getOrCreateSessionLocked\\(sourceKey, recipe, SourceEncoding\\.SRGB_ENCODED\\)").containsMatchIn(kt))
        assertTrue(Regex("getOrCreateSessionLocked\\(sourceKey, recipe, SourceEncoding\\.PROPHOTO_LINEAR\\)").containsMatchIn(kt))
    }

    // ── 結構契約：Native RAW ingress WB/CFA/quality ─────────────────────

    @Test
    fun nativeRawIngressPinsDemosaicQualityAndRecordsRealWbSource() {
        val cpp = readRepoFile("cpp/spektrashot_raw_ingress.cpp")
        assertTrue("2 + !fuji_width：Bayer→3(AHD)、Fuji→2(PPG)", cpp.contains("is_fuji_rotated() != 0) ? 2 : 3"))
        assertTrue(cpp.contains("lrClass->is_fuji_rotated()"))
        assertTrue(cpp.contains("lr->params.user_qual = demosaicQual"))
        assertTrue(cpp.contains("lr->params.use_camera_wb = hasAsShotWb ? 1 : 0"))
        assertTrue(cpp.contains("\"as_shot\""))
        assertTrue(cpp.contains("\"fallback_daylight\""))
        assertTrue(cpp.contains("putString(env, outWbSource, wbSource)"))
        assertTrue(cpp.contains("putInt(env, outQual, static_cast<jint>(demosaicQual))"))
        assertTrue(cpp.contains("lr->params.use_auto_wb = 0"))
        assertFalse("不得留 LibRaw 預設 user_qual=-1", cpp.contains("lr->params.user_qual = -1"))
    }

    @Test
    fun nativeIngressOutputsEncodingMetadataToKotlinFields() {
        val cpp = readRepoFile("cpp/spektrashot_raw_ingress.cpp")
        val kt = readRepoFile("java/com/spektrashoot/app/render/RawLinearInput.kt")
        assertTrue(cpp.contains("jintArray outQual"))
        assertTrue(cpp.contains("jobjectArray outWbSource"))
        assertTrue(kt.contains("outQual: IntArray"))
        assertTrue(kt.contains("outWbSource: Array<String?>"))
        assertTrue(kt.contains("val demosaicQuality: Int"))
        assertTrue(kt.contains("val wbSource: String"))
        assertTrue(kt.contains("demosaicQuality = qual[0]"))
        assertTrue(kt.contains("wbSource = wbSource[0] ?: \"unknown\""))
        assertTrue(kt.contains("LibRaw flip"))
        assertFalse("orientation 不是 EXIF 1..8", kt.contains("@param orientation EXIF/DNG 方向（1..8）"))
    }

    @Test
    fun nativeEngineNoFilmPathStillRequiresProPhotoLinear() {
        val engine = readRepoFile("cpp/spektralab/pipeline/engine.cpp")
        assertTrue(engine.contains("input_color_space != \"ProPhoto RGB\""))
        assertTrue(engine.contains("input_cctf_decoding"))
        val paramsCpp = readRepoFile("cpp/spektralab/core/params.cpp")
        assertTrue(paramsCpp.contains("\"input_color_space\""))
        assertTrue(paramsCpp.contains("\"input_cctf_decoding\""))
    }

    // ── helper ─────────────────────────────────────────────────────────

    private fun readRepoFile(rel: String): String {
        val candidates = listOf("app/src/main/$rel", "../app/src/main/$rel", "../../app/src/main/$rel")
        val file = candidates.map { File(it) }.firstOrNull { it.isFile }
            ?: error("找不到原始檔 $rel (cwd=${File(".").absolutePath})")
        return file.readText()
    }
}
