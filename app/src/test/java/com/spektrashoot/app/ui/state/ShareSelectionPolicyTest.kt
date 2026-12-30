package com.spektrashoot.app.ui.state

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * B02 rework — 分享來源決策的 JVM 真行為測試（非 grep）。
 *
 * 覆蓋：A 保存→B→share 不拿 A（走 preview/original fallback）；recipe r1→r2
 * 不拿 r1；ORIGINAL/RENDERED 與 showOriginal 相符與不符；sourceKey 不符；
 * digest 漂移；uri null fallback；MIME 帶出正確；失敗/無 ref。
 */
class ShareSelectionPolicyTest {

    private fun renderedRef(
        photoId: String = "A",
        sourceKey: String = "src-A",
        digest: String = "d-r1",
        mime: String = "image/jpeg",
    ) = SavedExportRef(
        exportId = 10L,
        photoId = photoId,
        sourceKey = sourceKey,
        frozenRecipeDigest = digest,
        rendition = Rendition.RENDERED,
        uri = null, // pure JVM has no android.net.Uri; caller passes hasUri explicitly
        mime = mime,
    )

    private fun originalRef(
        photoId: String = "A",
        sourceKey: String = "src-A",
        mime: String = "image/x-adobe-dng",
    ) = SavedExportRef(
        exportId = 11L,
        photoId = photoId,
        sourceKey = sourceKey,
        frozenRecipeDigest = "",
        rendition = Rendition.ORIGINAL,
        uri = null,
        mime = mime,
    )

    private fun select(
        ref: SavedExportRef?,
        hasUri: Boolean = true,
        photoId: String? = "A",
        sourceKey: String? = "src-A",
        showOriginal: Boolean = false,
        digest: String = "d-r1",
        hasPreview: Boolean = true,
        hasOriginal: Boolean = true,
    ) = ShareSelectionPolicy.selectShareSource(
        ref = ref,
        hasUri = hasUri,
        photoId = photoId,
        sourceKey = sourceKey,
        showOriginal = showOriginal,
        currentRecipeDigest = digest,
        hasPreview = hasPreview,
        hasOriginal = hasOriginal,
    )

    @Test
    fun matchingRenderedRefIsSelectedAndCarriesJpegMime() {
        val ref = renderedRef()
        val decision = select(ref)
        assertTrue("identity 相符應優先分享 durable ref", decision is ShareSource.SavedExport)
        decision as ShareSource.SavedExport
        assertEquals(10L, decision.ref.exportId)
        assertEquals("image/jpeg", decision.ref.mime)
        assertEquals(Rendition.RENDERED, decision.ref.rendition)
        assertTrue(
            ShareSelectionPolicy.isCurrentShareRef(
                ref, photoId = "A", sourceKey = "src-A",
                showOriginal = false, currentRecipeDigest = "d-r1"
            )
        )
    }

    @Test
    fun caseA_savedThenSwitchToB_shareDoesNotTakeA() {
        // A 已保存；使用者切到 B。即使舊 ref 仍存在，identity gate 必須拒絕。
        val refA = renderedRef(photoId = "A", sourceKey = "src-A", digest = "d-A")
        val decision = select(ref = refA, photoId = "B", sourceKey = "src-B", digest = "d-B")
        assertEquals("B 有 preview 應走 PreviewBitmap，不得分享 A 的匯出", ShareSource.PreviewBitmap, decision)
        val noPreview = select(
            ref = refA, photoId = "B", sourceKey = "src-B", digest = "d-B",
            hasPreview = false, hasOriginal = true
        )
        assertEquals("無 preview 時走當前原檔流程，不得分享 A", ShareSource.OriginalFile, noPreview)
    }

    @Test
    fun caseRecipeR1ToR2_doesNotShareR1RenderedRef() {
        val refR1 = renderedRef(digest = "d-r1")
        val decision = select(ref = refR1, digest = "d-r2")
        assertEquals("recipe 已改 r2，不得分享 r1 成片（走 preview fallback）", ShareSource.PreviewBitmap, decision)
        val decisionNoPreview = select(ref = refR1, digest = "d-r2", hasPreview = false, hasOriginal = true)
        assertEquals("無 preview 時走原檔 fallback", ShareSource.OriginalFile, decisionNoPreview)
        assertFalse(
            ShareSelectionPolicy.isCurrentShareRef(
                refR1, "A", "src-A", showOriginal = false, currentRecipeDigest = "d-r2"
            )
        )
    }

    @Test
    fun renderedRefRequiresShowOriginalFalseAndMatchingDigest() {
        val ref = renderedRef(digest = "d-r1")
        assertTrue(
            ShareSelectionPolicy.isCurrentShareRef(ref, "A", "src-A", showOriginal = false, currentRecipeDigest = "d-r1")
        )
        assertFalse(
            "showOriginal=true 時 RENDERED ref 不符",
            ShareSelectionPolicy.isCurrentShareRef(ref, "A", "src-A", showOriginal = true, currentRecipeDigest = "d-r1")
        )
        val decision = select(ref = ref, showOriginal = true, digest = "d-r1")
        assertEquals("rendition 不符必須 fallback（有 preview）", ShareSource.PreviewBitmap, decision)
        val fallback = select(
            ref = ref, showOriginal = true, digest = "d-r1",
            hasPreview = false, hasOriginal = true
        )
        assertEquals(ShareSource.OriginalFile, fallback)
    }

    @Test
    fun originalRefMatchesOnlyWhenShowOriginalTrueAndIgnoresRecipeDigest() {
        val ref = originalRef()
        assertTrue(
            "ORIGINAL ref 在 showOriginal=true 時相符，即使 recipe digest 已變",
            ShareSelectionPolicy.isCurrentShareRef(
                ref, "A", "src-A", showOriginal = true, currentRecipeDigest = "different-digest"
            )
        )
        val decision = select(
            ref = ref, showOriginal = true, digest = "different-digest"
        )
        assertTrue(decision is ShareSource.SavedExport)
        decision as ShareSource.SavedExport
        assertEquals("image/x-adobe-dng", decision.ref.mime)
        assertEquals(Rendition.ORIGINAL, decision.ref.rendition)

        assertFalse(
            "showOriginal=false 時 ORIGINAL ref 不符",
            ShareSelectionPolicy.isCurrentShareRef(ref, "A", "src-A", showOriginal = false, currentRecipeDigest = "")
        )
        assertEquals(
            "ORIGINAL ref 在 rendered 檢視時 fallback",
            ShareSource.PreviewBitmap,
            select(ref = ref, showOriginal = false, digest = "d")
        )
    }

    @Test
    fun sourceKeyMismatchFallsBackEvenWhenPhotoIdSame() {
        val ref = renderedRef(photoId = "A", sourceKey = "src-old", digest = "d-r1")
        assertFalse(
            "同 photoId 但 sourceKey 不同（例如重新處理/換來源）不得分享",
            ShareSelectionPolicy.isCurrentShareRef(
                ref, "A", "src-new", showOriginal = false, currentRecipeDigest = "d-r1"
            )
        )
        assertEquals(
            ShareSource.PreviewBitmap,
            select(ref = ref, sourceKey = "src-new", digest = "d-r1")
        )
        // null sourceKey 也不得誤判為相符
        assertFalse(
            ShareSelectionPolicy.isCurrentShareRef(ref, "A", null, showOriginal = false, currentRecipeDigest = "d-r1")
        )
    }

    @Test
    fun digestDriftFallsBackToCurrentRenderedMedia() {
        val ref = renderedRef(digest = "d-old")
        assertFalse(
            ShareSelectionPolicy.isCurrentShareRef(ref, "A", "src-A", showOriginal = false, currentRecipeDigest = "d-new")
        )
        assertEquals(
            ShareSource.PreviewBitmap,
            select(ref = ref, digest = "d-new", hasPreview = true)
        )
    }

    @Test
    fun uriNullFallsBackInsteadOfSilentlyReturning() {
        // identity 完全相符，但 ref 沒有 durable URI（例如尚未取得 uri）→ 走 fallback。
        val ref = renderedRef()
        val withPreview = select(ref = ref, hasUri = false, hasPreview = true, hasOriginal = true)
        assertEquals("uri null 且有 preview 應走 PreviewBitmap", ShareSource.PreviewBitmap, withPreview)
        val noPreview = select(ref = ref, hasUri = false, hasPreview = false, hasOriginal = true)
        assertEquals("uri null 且無 preview 應走 OriginalFile", ShareSource.OriginalFile, noPreview)
    }

    @Test
    fun noRefOrFailedExportFallsBackToCurrentMedia() {
        // 匯出失敗後 lastSavedExportRef 為 null：不得重用任何舊 URI。
        assertEquals(
            "無 ref 且有 preview → PreviewBitmap",
            ShareSource.PreviewBitmap,
            select(ref = null, hasPreview = true, hasOriginal = true)
        )
        assertEquals(
            "無 ref 且無 preview → OriginalFile",
            ShareSource.OriginalFile,
            select(ref = null, hasPreview = false, hasOriginal = true)
        )
        assertEquals(
            "什麼都沒有 → None（不靜默成功）",
            ShareSource.None,
            select(ref = null, hasPreview = false, hasOriginal = false)
        )
    }

    @Test
    fun identityMatchButNoPreviewAndNoOriginalYieldsNone() {
        val ref = renderedRef()
        assertEquals(
            ShareSource.None,
            select(ref = ref, photoId = "B", sourceKey = "src-B", digest = "d-B",
                hasPreview = false, hasOriginal = false)
        )
    }

    @Test
    fun isCurrentShareRefRejectsNullRefAndNullPhoto() {
        assertFalse(
            ShareSelectionPolicy.isCurrentShareRef(null, "A", "src-A", showOriginal = false, currentRecipeDigest = "d")
        )
        val ref = renderedRef()
        assertFalse(
            ShareSelectionPolicy.isCurrentShareRef(ref, null, "src-A", showOriginal = false, currentRecipeDigest = "d-r1")
        )
    }
}
