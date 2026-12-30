package com.spektrashoot.app.ui.state

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * B02b rework — production share resolver 的 JVM 真行為測試（非 grep）。
 *
 * 直接呼叫 [ShareSelectionPolicy.resolveShareSource] 與 [PreviewIdentity]，
 * 覆蓋 B1（ORIGINAL 只走原檔）、B2（RENDERED 永不退回原檔）、B3（preview 身分
 * 綁定 photoId/sourceKey/recipeDigest）、B4（ORIGINAL 忽略 SavedExportRef）。
 */
class ShareSelectionPolicyTest {

    private fun renderedRef(
        exportId: Long = 10L,
        photoId: String = "A",
        sourceKey: String = "src-A",
        digest: String = "d-r1",
        mime: String = "image/jpeg",
    ) = SavedExportRef(
        exportId = exportId,
        photoId = photoId,
        sourceKey = sourceKey,
        frozenRecipeDigest = digest,
        rendition = Rendition.RENDERED,
        uri = null, // pure JVM: caller passes hasUri separately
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

    private fun preview(
        photoId: String = "A",
        sourceKey: String = "src-A",
        digest: String = "d-r1",
    ) = PreviewIdentity(photoId = photoId, sourceKey = sourceKey, recipeDigest = digest)

    private fun resolve(
        ref: SavedExportRef? = null,
        hasUri: Boolean = true,
        photoId: String? = "A",
        sourceKey: String? = "src-A",
        showOriginal: Boolean = false,
        digest: String = "d-r1",
        preview: PreviewIdentity? = null,
        hasOriginalFile: Boolean = false,
    ): ShareSource = ShareSelectionPolicy.resolveShareSource(
        ref = ref,
        hasUri = hasUri,
        photoId = photoId,
        sourceKey = sourceKey,
        showOriginal = showOriginal,
        currentRecipeDigest = digest,
        preview = preview,
        hasOriginalFile = hasOriginalFile,
    )

    @Test
    fun renderedValidRefSelectsSavedExportAndPreservesMime() {
        val ref = renderedRef(mime = "image/png")
        val decision = resolve(ref = ref, preview = preview())
        assertTrue("valid RENDERED ref 應優先回 SavedExport", decision is ShareSource.SavedExport)
        decision as ShareSource.SavedExport
        assertEquals(10L, decision.ref.exportId)
        assertEquals("image/png", decision.ref.mime)
        assertEquals(Rendition.RENDERED, decision.ref.rendition)
    }

    @Test
    fun renderedRefStaleAfterPhotoSwitchUsesMatchingPreviewOrNone() {
        val refA = renderedRef(photoId = "A", sourceKey = "src-A", digest = "d-A")
        val withPreview = resolve(
            ref = refA, photoId = "B", sourceKey = "src-B", digest = "d-B",
            preview = preview(photoId = "B", sourceKey = "src-B", digest = "d-B"),
        )
        assertEquals("A→B 後 A 的 ref 不得被分享；B 的 preview 符合時走 PreviewBitmap",
            ShareSource.PreviewBitmap, withPreview)
        val withoutPreview = resolve(
            ref = refA, photoId = "B", sourceKey = "src-B", digest = "d-B", preview = null,
        )
        assertEquals("A→B 且無 preview 時必須 None", ShareSource.None, withoutPreview)
    }

    @Test
    fun renderedRefStaleAfterRecipeChangeUsesMatchingPreviewOrNone() {
        val refR1 = renderedRef(digest = "d-r1")
        // r1→r2 pending window: current digest is r2 but the only preview is still r1 → None (B3)
        val pending = resolve(
            ref = refR1, digest = "d-r2", preview = preview(digest = "d-r1"),
        )
        assertEquals("r1 preview 不得以 r2 身分分享（pending window → None）",
            ShareSource.None, pending)
        // fresh r2 preview arrived → PreviewBitmap
        val fresh = resolve(
            ref = refR1, digest = "d-r2", preview = preview(digest = "d-r2"),
        )
        assertEquals("r2 preview 到達後走 PreviewBitmap", ShareSource.PreviewBitmap, fresh)
        assertFalse(
            ShareSelectionPolicy.isCurrentShareRef(refR1, "A", "src-A", false, "d-r2")
        )
    }

    @Test
    fun renderedRefStaleOnSourceKeyMismatchUsesMatchingPreviewOrNone() {
        val refOld = renderedRef(photoId = "A", sourceKey = "src-old", digest = "d-r1")
        assertEquals(
            "sourceKey 不符且 preview 符合時走 PreviewBitmap",
            ShareSource.PreviewBitmap,
            resolve(ref = refOld, sourceKey = "src-new", preview = preview(sourceKey = "src-new")),
        )
        assertEquals(
            "sourceKey 不符且無 preview 時必須 None",
            ShareSource.None,
            resolve(ref = refOld, sourceKey = "src-new", preview = null),
        )
        assertFalse(ShareSelectionPolicy.isCurrentShareRef(refOld, "A", null, false, "d-r1"))
    }

    @Test
    fun renderedNeverFallsBackToOriginalFile() {
        // B2: rendered + no ref + no preview + original present → None
        assertEquals(
            "RENDERED 無 ref 無 preview 時不得 fallthrough 到原檔",
            ShareSource.None,
            resolve(ref = null, preview = null, hasOriginalFile = true),
        )
        // stale ref + no preview + original present → still None
        assertEquals(
            "RENDERED ref 過期、無 preview 時即使有原檔也必須 None",
            ShareSource.None,
            resolve(
                ref = renderedRef(digest = "d-r1"), digest = "d-r2",
                preview = null, hasOriginalFile = true,
            ),
        )
    }

    @Test
    fun originalWithPreviewAndOriginalFileReturnsOriginalFile() {
        // B1: ORIGINAL wins over preview
        assertEquals(
            "showOriginal=true 且有原檔時只走 OriginalFile，不得混入 preview",
            ShareSource.OriginalFile,
            resolve(showOriginal = true, preview = preview(), hasOriginalFile = true),
        )
    }

    @Test
    fun originalWithoutOriginalFileReturnsNoneEvenWithPreviewAndRef() {
        assertEquals(
            "ORIGINAL 無原檔時必須 None，即使有 preview/ref",
            ShareSource.None,
            resolve(
                ref = renderedRef(), showOriginal = true, preview = preview(), hasOriginalFile = false,
            ),
        )
    }

    @Test
    fun originalIgnoresOriginalSavedExportRef() {
        // B4: an ORIGINAL SavedExportRef must never win over photo.originalFile
        val ref = originalRef()
        assertEquals(
            "ORIGINAL 有原檔時忽略 ORIGINAL SavedExportRef，走 OriginalFile",
            ShareSource.OriginalFile,
            resolve(
                ref = ref, hasUri = true, showOriginal = true,
                preview = preview(), hasOriginalFile = true,
            ),
        )
        assertEquals(
            "ORIGINAL 無原檔時即使有 ORIGINAL SavedExportRef 也必須 None",
            ShareSource.None,
            resolve(
                ref = ref, hasUri = true, showOriginal = true,
                preview = preview(), hasOriginalFile = false,
            ),
        )
        // Identity predicate alone matches ORIGINAL ref; resolver must gate by rendition first.
        assertTrue(ShareSelectionPolicy.isCurrentShareRef(ref, "A", "src-A", true, "any"))
    }

    @Test
    fun renderedRefWithoutUriIsNotSelected() {
        val ref = renderedRef()
        assertEquals(
            "hasUri=false 不得選 SavedExport",
            ShareSource.None,
            resolve(ref = ref, hasUri = false, preview = null),
        )
        assertEquals(
            "hasUri=false 但 preview 符合時走 PreviewBitmap",
            ShareSource.PreviewBitmap,
            resolve(ref = ref, hasUri = false, preview = preview()),
        )
    }

    @Test
    fun previewIdentityAnyFieldMismatchIsTreatedAsNoPreview() {
        val matching = preview()
        assertTrue(matching.matches("A", "src-A", "d-r1"))
        assertFalse(matching.matches(null, "src-A", "d-r1"))
        assertFalse(matching.matches("A", null, "d-r1"))

        assertEquals(ShareSource.None, resolve(preview = preview(photoId = "B")))
        assertEquals(ShareSource.None, resolve(preview = preview(sourceKey = "src-B")))
        assertEquals(ShareSource.None, resolve(preview = preview(digest = "d-other")))
        assertEquals(ShareSource.None, resolve(preview = preview(), photoId = null))
        assertEquals(ShareSource.None, resolve(preview = preview(), sourceKey = null))
    }

    @Test
    fun renderedRefRequiresShowOriginalFalseAndMatchingDigest() {
        val ref = renderedRef(digest = "d-r1")
        assertTrue(ShareSelectionPolicy.isCurrentShareRef(ref, "A", "src-A", false, "d-r1"))
        assertFalse(ShareSelectionPolicy.isCurrentShareRef(ref, "A", "src-A", false, "d-r2"))
        assertFalse(ShareSelectionPolicy.isCurrentShareRef(ref, "A", "src-A", true, "d-r1"))
        // ORIGINAL ref is not usable while rendered (showOriginal=false)
        assertEquals(
            ShareSource.None,
            resolve(ref = originalRef(), showOriginal = false, preview = null),
        )
    }

    @Test
    fun selectShareSourceThinDelegateFollowsNewContract() {
        val ref = renderedRef()
        assertTrue(
            ShareSelectionPolicy.selectShareSource(
                ref = ref, hasUri = true, photoId = "A", sourceKey = "src-A",
                showOriginal = false, currentRecipeDigest = "d-r1",
                hasPreview = true, hasOriginal = true,
            ) is ShareSource.SavedExport
        )
        assertEquals(
            "delegate 不得再 fallthrough 到原檔",
            ShareSource.None,
            ShareSelectionPolicy.selectShareSource(
                ref = null, hasUri = true, photoId = "A", sourceKey = "src-A",
                showOriginal = false, currentRecipeDigest = "d-r1",
                hasPreview = false, hasOriginal = true,
            ),
        )
        assertEquals(
            ShareSource.OriginalFile,
            ShareSelectionPolicy.selectShareSource(
                ref = originalRef(), hasUri = true, photoId = "A", sourceKey = "src-A",
                showOriginal = true, currentRecipeDigest = "d-r1",
                hasPreview = true, hasOriginal = true,
            ),
        )
    }

    @Test
    fun isCurrentShareRefRejectsNullRefAndNullPhoto() {
        assertFalse(
            ShareSelectionPolicy.isCurrentShareRef(null, "A", "src-A", false, "d")
        )
        val ref = renderedRef()
        assertFalse(
            ShareSelectionPolicy.isCurrentShareRef(ref, null, "src-A", false, "d-r1")
        )
    }

    @Test
    fun photoSwitchKeepsOriginalAndRenderedProvenanceSeparate() {
        // A 的 rendered ref 與 preview，切到 B 後都不得被當成 B 的成片。
        val refA = renderedRef(photoId = "A", sourceKey = "src-A", digest = "d-A-rendered")
        val previewA = preview(photoId = "A", sourceKey = "src-A", digest = "d-A-rendered")
        assertEquals(
            "A→B 後 rendered 模式不得沿用 A 的 ref，且 B 無 preview 時必須 None",
            ShareSource.None,
            resolve(
                ref = refA, photoId = "B", sourceKey = "src-B", showOriginal = false,
                digest = "d-B-rendered", preview = null, hasOriginalFile = true,
            ),
        )
        assertEquals(
            "B 的原檔存在時 original 模式只走 B 的 OriginalFile",
            ShareSource.OriginalFile,
            resolve(
                ref = refA, photoId = "B", sourceKey = "src-B", showOriginal = true,
                digest = "d-B-rendered", preview = previewA, hasOriginalFile = true,
            ),
        )
        assertEquals(
            "B 沒有原檔時即使有 A 的 preview/ref 也必須 None",
            ShareSource.None,
            resolve(
                ref = refA, photoId = "B", sourceKey = "src-B", showOriginal = true,
                digest = "d-B-rendered", preview = previewA, hasOriginalFile = false,
            ),
        )
        assertEquals(
            "A 自身匹配的 preview 仍可分享",
            ShareSource.PreviewBitmap,
            resolve(
                ref = null, photoId = "A", sourceKey = "src-A", showOriginal = false,
                digest = "d-A-rendered", preview = previewA, hasOriginalFile = true,
            ),
        )
    }

    @Test
    fun showOriginalToggleSelectsMatchingRenditionOnly() {
        val ref = renderedRef(digest = "d-r1")
        val preview = preview(digest = "d-r1")
        assertTrue(
            "showOriginal=false + matching ref → SavedExport",
            resolve(ref = ref, preview = preview, showOriginal = false) is ShareSource.SavedExport,
        )
        assertEquals(
            "showOriginal=true + original file → OriginalFile，不混用 rendered preview/ref",
            ShareSource.OriginalFile,
            resolve(ref = ref, preview = preview, showOriginal = true, hasOriginalFile = true),
        )
        assertEquals(
            "showOriginal=true + 無原檔 → None，不得 fallback 到 rendered",
            ShareSource.None,
            resolve(ref = ref, preview = preview, showOriginal = true, hasOriginalFile = false),
        )
        assertEquals(
            "showOriginal=false + ref 失效但 preview 符合 → PreviewBitmap",
            ShareSource.PreviewBitmap,
            resolve(ref = ref, hasUri = false, preview = preview, showOriginal = false),
        )
    }
}
