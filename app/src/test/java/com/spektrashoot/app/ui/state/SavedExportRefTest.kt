package com.spektrashoot.app.ui.state

import com.spektrashoot.app.model.FilmRecipe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R9.9-B / R06 / B02 rework — SavedExportRef 與 canonical digest 行為測試。
 *
 * 純 JVM 測試，不涉及 Android UI，避免使用 android.net.Uri（純 JVM 執行
 * 環境中不可用）。
 */
class SavedExportRefTest {

    private fun rendered(
        photoId: String = "p1",
        sourceKey: String = "s1",
        digest: String = "digest1",
        exportId: Long = 1L,
        mime: String = "image/jpeg",
    ) = SavedExportRef(
        exportId = exportId,
        photoId = photoId,
        sourceKey = sourceKey,
        frozenRecipeDigest = digest,
        rendition = Rendition.RENDERED,
        uri = null,
        mime = mime,
    )

    private fun original(
        photoId: String = "p1",
        sourceKey: String = "s1",
        exportId: Long = 2L,
        mime: String = "image/x-adobe-dng",
    ) = SavedExportRef(
        exportId = exportId,
        photoId = photoId,
        sourceKey = sourceKey,
        frozenRecipeDigest = "",
        rendition = Rendition.ORIGINAL,
        uri = null,
        mime = mime,
    )

    @Test
    fun sameRefIsEqual() {
        assertEquals("同欄位的 SavedExportRef 應相等", rendered(), rendered())
        assertEquals("hashCode 應相同", rendered().hashCode(), rendered().hashCode())
    }

    @Test
    fun differentExportIdIsNotEqual() {
        assertNotEquals("不同 exportId 應不相等", rendered(exportId = 1L), rendered(exportId = 2L))
    }

    @Test
    fun matchesCurrentRequiresPhotoIdAndSourceKey() {
        val ref = rendered(photoId = "photo-42", sourceKey = "src-42", digest = "d")
        assertTrue(
            ref.matchesCurrent(
                photoId = "photo-42", sourceKey = "src-42",
                showOriginal = false, currentRecipeDigest = "d"
            )
        )
        assertFalse(
            "photoId 不同應不匹配",
            ref.matchesCurrent("photo-99", "src-42", showOriginal = false, currentRecipeDigest = "d")
        )
        assertFalse(
            "sourceKey 不同應不匹配（同 photoId 也一樣）",
            ref.matchesCurrent("photo-42", "src-other", showOriginal = false, currentRecipeDigest = "d")
        )
        assertFalse(
            "photoId 為 null 應不匹配",
            ref.matchesCurrent(null, "src-42", showOriginal = false, currentRecipeDigest = "d")
        )
    }

    @Test
    fun renderedRenditionRequiresShowOriginalFalseAndDigestMatch() {
        val ref = rendered(digest = "abc123")
        assertTrue(ref.matchesCurrent("p1", "s1", showOriginal = false, currentRecipeDigest = "abc123"))
        assertFalse(
            "RENDERED ref 在 showOriginal=true 時不匹配",
            ref.matchesCurrent("p1", "s1", showOriginal = true, currentRecipeDigest = "abc123")
        )
        assertFalse(
            "recipe digest 漂移應不匹配",
            ref.matchesCurrent("p1", "s1", showOriginal = false, currentRecipeDigest = "def456")
        )
    }

    @Test
    fun originalRenditionRequiresShowOriginalTrueAndIgnoresRecipeDigest() {
        val ref = original()
        assertTrue(
            "ORIGINAL ref 在 showOriginal=true 時匹配，且不依賴 recipe digest",
            ref.matchesCurrent("p1", "s1", showOriginal = true, currentRecipeDigest = "any-digest")
        )
        assertFalse(
            "ORIGINAL ref 在 showOriginal=false 時不匹配",
            ref.matchesCurrent("p1", "s1", showOriginal = false, currentRecipeDigest = "")
        )
        assertFalse(
            "ORIGINAL ref 仍要求 sourceKey 相符",
            ref.matchesCurrent("p1", "s-other", showOriginal = true, currentRecipeDigest = "")
        )
    }

    @Test
    fun renditionDistinguishesOriginalAndRenderedMime() {
        assertEquals(Rendition.ORIGINAL, original().rendition)
        assertEquals(Rendition.RENDERED, rendered().rendition)
        assertEquals("image/x-adobe-dng", original().mime)
        assertEquals("image/jpeg", rendered().mime)
        assertNotEquals(original().rendition, rendered().rendition)
    }

    @Test
    fun canonicalDigestIsStableAcrossJsonFieldOrder() {
        val json1 = "{\"engineType\":\"SPECTRAL\",\"filmProfileId\":\"kodak_portra_400\"}"
        val json2 = "{\"filmProfileId\":\"kodak_portra_400\",\"engineType\":\"SPECTRAL\"}"
        assertEquals(
            "欄位順序不同但內容相同應產生相同 digest",
            frozenRecipeDigest(json1),
            frozenRecipeDigest(json2)
        )
        val json3 = "{\"engineType\":\"FAST\",\"filmProfileId\":\"kodak_portra_400\"}"
        assertNotEquals(
            "光學欄位不同應產生不同 digest",
            frozenRecipeDigest(json1),
            frozenRecipeDigest(json3)
        )
    }

    @Test
    fun canonicalDigestIgnoresNonOpticalIdentityFields() {
        val base = "{\"filmProfileId\":\"kodak_portra_400\",\"printExposure\":1.0}"
        val withIdentity = "{\"recipeId\":\"id-1\",\"recipeName\":\"Portra\",\"schemaVersion\":3," +
            "\"engineVersion\":\"1.0.0\",\"filmProfileId\":\"kodak_portra_400\",\"printExposure\":1.0}"
        assertEquals(
            "recipeId/recipeName/schemaVersion/engineVersion 不應造成 digest 漂移",
            frozenRecipeDigest(base),
            frozenRecipeDigest(withIdentity)
        )
        val changed = "{\"recipeId\":\"id-1\",\"recipeName\":\"Portra\",\"filmProfileId\":\"kodak_portra_400\",\"printExposure\":2.0}"
        assertNotEquals(
            "printExposure 變更必須改變 digest",
            frozenRecipeDigest(withIdentity),
            frozenRecipeDigest(changed)
        )
    }

    @Test
    fun canonicalRecipeDigestUsesSameFunctionAsFrozenRecipeDigest() {
        val recipe = FilmRecipe(
            recipeId = "r1",
            recipeName = "Portra",
            filmProfileId = "kodak_portra_400",
            printExposure = 1.25f,
        )
        assertEquals(
            "canonicalRecipeDigest(recipe) 必須等於 frozenRecipeDigest(recipe.toJsonString())",
            frozenRecipeDigest(recipe.toJsonString()),
            canonicalRecipeDigest(recipe)
        )
    }

    @Test
    fun canonicalRecipeDigestIgnoresRecipeIdAndNameButDetectsOpticalChange() {
        val r1 = FilmRecipe(
            recipeId = "id-1",
            recipeName = "Name A",
            filmProfileId = "kodak_portra_400",
            printExposure = 1.0f,
        )
        val renamed = r1.copy(recipeId = "id-2", recipeName = "Name B")
        assertEquals(
            "改名/改 id 不應改變 canonical digest",
            canonicalRecipeDigest(r1),
            canonicalRecipeDigest(renamed)
        )
        val r2 = r1.copy(printExposure = 2.0f)
        assertNotEquals(
            "曝光參數變更必須改變 canonical digest（r1→r2 不得重用）",
            canonicalRecipeDigest(r1),
            canonicalRecipeDigest(r2)
        )
        val toneChanged = r1.copy(postPrintToneJson = "{\"brightness\":0.2}")
        assertNotEquals(
            "Post-Print Tone 變更必須改變 rendered 輸出身份",
            canonicalRecipeDigest(r1),
            canonicalRecipeDigest(toneChanged)
        )
    }

    @Test
    fun frozenRecipeDigestIs64HexChars() {
        val digest = frozenRecipeDigest("{\"filmProfileId\":\"kodak_portra_400\"}")
        assertEquals("SHA-256 摘要應為 64 個十六進位字元", 64, digest.length)
        assertTrue("應僅包含十六進位字元", digest.all { it in '0'..'9' || it in 'a'..'f' })
    }

    @Test
    fun canonicalRecipeJsonExcludesIdentityKeysFromRealRecipe() {
        val recipe = FilmRecipe(recipeId = "secret-id", recipeName = "secret-name")
        val canonical = canonicalRecipeJson(recipe.toJsonString())
        assertFalse("canonical JSON 不得含 recipeId", canonical.contains("\"recipeId\""))
        assertFalse("canonical JSON 不得含 recipeName", canonical.contains("\"recipeName\""))
        assertTrue("canonical JSON 必須仍含光學欄位", canonical.contains("\"filmProfileId\""))
        assertTrue("canonical JSON 必須仍含輸出合成欄位", canonical.contains("\"borderStyle\""))
    }

    @Test
    fun publishedShareIdentityIgnoresTransientShowOriginalForBothRenditions() {
        val renderedRef = rendered(photoId = "p1", sourceKey = "s1", digest = "d1")
        val originalRef = original(photoId = "p1", sourceKey = "s1")

        // compareOriginal/showOriginal 是暫態顯示旗標，不參與 published ref 分享判定。
        assertTrue(renderedRef.matchesPublishedShare("p1", "s1", "d1"))
        assertFalse("rendered recipe digest 漂移不得分享舊成片", renderedRef.matchesPublishedShare("p1", "s1", "d2"))
        assertFalse("rendered 換圖不得沿用", renderedRef.matchesPublishedShare("p2", "s1", "d1"))
        assertFalse("rendered sourceKey 不符不得沿用", renderedRef.matchesPublishedShare("p1", "s2", "d1"))

        // ORIGINAL published ref 不依賴 recipe digest，供 exportOriginal=true 原片分享。
        assertTrue(originalRef.matchesPublishedShare("p1", "s1", "any-digest"))
        assertFalse(originalRef.matchesPublishedShare("p2", "s1", "any-digest"))
        assertFalse(originalRef.matchesPublishedShare("p1", "s2", "any-digest"))
        assertFalse(originalRef.matchesPublishedShare(null, "s1", "any-digest"))
        assertFalse(originalRef.matchesPublishedShare("p1", null, "any-digest"))
    }
}
