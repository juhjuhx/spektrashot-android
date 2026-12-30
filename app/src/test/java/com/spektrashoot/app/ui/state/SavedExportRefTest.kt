package com.spektrashoot.app.ui.state

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R9.9-B / R06 — SavedExportRef 行為測試。
 *
 * 驗證不可變匯出身份的等號、digest 穩定性、rendition 正確性、以及
 * matches/recipeMatches 的閘門語意。這是純 JVM 測試，不涉及 Android UI，
 * 避免使用 android.net.Uri（純 JVM 執行環境中不可用）。
 */
class SavedExportRefTest {

    @Test
    fun sameRefIsEqual() {
        val a = SavedExportRef(
            exportId = 1L, photoId = "p1", sourceKey = "s1",
            frozenRecipeDigest = "digest1", rendition = Rendition.RENDERED,
            uri = null, mime = "image/jpeg"
        )
        val b = SavedExportRef(
            exportId = 1L, photoId = "p1", sourceKey = "s1",
            frozenRecipeDigest = "digest1", rendition = Rendition.RENDERED,
            uri = null, mime = "image/jpeg"
        )
        assertEquals("同欄位的 SavedExportRef 應相等", a, b)
        assertEquals("hashCode 應相同", a.hashCode(), b.hashCode())
    }

    @Test
    fun differentExportIdIsNotEqual() {
        val a = SavedExportRef(
            exportId = 1L, photoId = "p1", sourceKey = "s1",
            frozenRecipeDigest = "d", rendition = Rendition.RENDERED,
            uri = null, mime = "image/jpeg"
        )
        val b = SavedExportRef(
            exportId = 2L, photoId = "p1", sourceKey = "s1",
            frozenRecipeDigest = "d", rendition = Rendition.RENDERED,
            uri = null, mime = "image/jpeg"
        )
        assertNotEquals("不同 exportId 應不相等", a, b)
    }

    @Test
    fun matchesRequiresBothExportIdAndPhotoId() {
        val ref = SavedExportRef(
            exportId = 7L, photoId = "photo-42", sourceKey = "s",
            frozenRecipeDigest = "d", rendition = Rendition.ORIGINAL,
            uri = null, mime = "image/jpeg"
        )
        assertTrue("同 exportId 與 photoId 應匹配", ref.matches(exportId = 7L, photoId = "photo-42"))
        assertFalse("exportId 不同應不匹配", ref.matches(exportId = 8L, photoId = "photo-42"))
        assertFalse("photoId 不同應不匹配", ref.matches(exportId = 7L, photoId = "photo-99"))
        assertFalse("兩者皆不同應不匹配", ref.matches(exportId = 8L, photoId = "photo-99"))
    }

    @Test
    fun recipeMatchesDetectsDigestChange() {
        val ref = SavedExportRef(
            exportId = 1L, photoId = "p1", sourceKey = "s1",
            frozenRecipeDigest = "abc123", rendition = Rendition.RENDERED,
            uri = null, mime = "image/jpeg"
        )
        assertTrue("相同 digest 應匹配", ref.recipeMatches("abc123"))
        assertFalse("不同 digest 應不匹配（配方已漂移）", ref.recipeMatches("def456"))
    }

    @Test
    fun renditionDistinguishesOriginalAndRendered() {
        val original = SavedExportRef(
            exportId = 1L, photoId = "p1", sourceKey = "s1",
            frozenRecipeDigest = "", rendition = Rendition.ORIGINAL,
            uri = null, mime = "image/x-adobe-dng"
        )
        val rendered = SavedExportRef(
            exportId = 2L, photoId = "p1", sourceKey = "s1",
            frozenRecipeDigest = "digest", rendition = Rendition.RENDERED,
            uri = null, mime = "image/jpeg"
        )
        assertEquals("原片 rendition 應為 ORIGINAL", Rendition.ORIGINAL, original.rendition)
        assertEquals("成片 rendition 應為 RENDERED", Rendition.RENDERED, rendered.rendition)
        assertNotEquals("ORIGINAL 與 RENDERED 應不同", original.rendition, rendered.rendition)
    }

    @Test
    fun frozenRecipeDigestIsStableForSameJson() {
        val json1 = "{\"engineType\":\"SPECTRAL\",\"filmProfileId\":\"kodak_portra_400\"}"
        val json2 = "{\"engineType\":\"SPECTRAL\",\"filmProfileId\":\"kodak_portra_400\"}"
        val json3 = "{\"engineType\":\"FAST\",\"filmProfileId\":\"kodak_portra_400\"}"
        assertEquals("相同 JSON 應產生相同 digest",
            frozenRecipeDigest(json1), frozenRecipeDigest(json2))
        assertNotEquals("不同 JSON 應產生不同 digest",
            frozenRecipeDigest(json1), frozenRecipeDigest(json3))
    }

    @Test
    fun frozenRecipeDigestIs64HexChars() {
        val digest = frozenRecipeDigest("any recipe json")
        assertEquals("SHA-256 摘要應為 64 個十六進位字元", 64, digest.length)
        assertTrue("應僅包含十六進位字元", digest.all { it in '0'..'9' || it in 'a'..'f' })
    }
}
