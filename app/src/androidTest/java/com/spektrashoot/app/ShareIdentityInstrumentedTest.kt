package com.spektrashoot.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.spektrashoot.app.ui.state.PreviewIdentity
import com.spektrashoot.app.ui.state.Rendition
import com.spektrashoot.app.ui.state.SavedExportRef
import com.spektrashoot.app.ui.state.ShareSelectionPolicy
import com.spektrashoot.app.ui.state.ShareSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * B02b — 分享身份 instrumented 測試（DEVICE_PENDING：需真機執行）。
 *
 * B5 rework：原本 4 個空 @Test body 改為實際呼叫 production pure resolver
 * [ShareSelectionPolicy.resolveShareSource] 的非空斷言，避免空殼測試被當成
 * 覆蓋率。裝置端 UI/chooser 端到端路徑仍屬 DEVICE_PENDING。
 */
@RunWith(AndroidJUnit4::class)
class ShareIdentityInstrumentedTest {

    private fun renderedRef(
        photoId: String = "A",
        sourceKey: String = "src-A",
        digest: String = "d-r1",
        mime: String = "image/jpeg",
    ) = SavedExportRef(
        exportId = 42L,
        photoId = photoId,
        sourceKey = sourceKey,
        frozenRecipeDigest = digest,
        rendition = Rendition.RENDERED,
        uri = null,
        mime = mime,
    )

    private fun originalRef() = SavedExportRef(
        exportId = 43L,
        photoId = "A",
        sourceKey = "src-A",
        frozenRecipeDigest = "",
        rendition = Rendition.ORIGINAL,
        uri = null,
        mime = "image/x-adobe-dng",
    )

    @Test
    fun dngOriginalSharesCorrectMime() {
        // ORIGINAL only resolves to OriginalFile; MIME mapping itself is tested on JVM.
        val decision = ShareSelectionPolicy.resolveShareSource(
            ref = renderedRef(),
            hasUri = true,
            photoId = "A",
            sourceKey = "src-A",
            showOriginal = true,
            currentRecipeDigest = "d-r2",
            preview = PreviewIdentity("A", "src-A", "d-r1"),
            hasOriginalFile = true,
        )
        assertEquals(ShareSource.OriginalFile, decision)
    }

    @Test
    fun renderedIdentityGateBlocksStaleRef() {
        val valid = ShareSelectionPolicy.resolveShareSource(
            ref = renderedRef(mime = "image/png"),
            hasUri = true,
            photoId = "A",
            sourceKey = "src-A",
            showOriginal = false,
            currentRecipeDigest = "d-r1",
            preview = null,
            hasOriginalFile = true,
        )
        assertTrue(valid is ShareSource.SavedExport)
        assertEquals("image/png", (valid as ShareSource.SavedExport).ref.mime)

        val stale = ShareSelectionPolicy.resolveShareSource(
            ref = renderedRef(photoId = "A", sourceKey = "src-A", digest = "d-r1"),
            hasUri = true,
            photoId = "A",
            sourceKey = "src-A",
            showOriginal = false,
            currentRecipeDigest = "d-r2",
            preview = PreviewIdentity("A", "src-A", "d-r1"),
            hasOriginalFile = true,
        )
        assertEquals(ShareSource.None, stale)
    }

    @Test
    fun asyncEncodeStaleAfterSwitchToB() {
        val switchToB = ShareSelectionPolicy.resolveShareSource(
            ref = renderedRef(photoId = "A", sourceKey = "src-A", digest = "d-A"),
            hasUri = true,
            photoId = "B",
            sourceKey = "src-B",
            showOriginal = false,
            currentRecipeDigest = "d-B",
            preview = PreviewIdentity("A", "src-A", "d-A"),
            hasOriginalFile = true,
        )
        assertEquals(ShareSource.None, switchToB)
    }

    @Test
    fun missingOriginalShowsNoneToast() {
        val noOriginal = ShareSelectionPolicy.resolveShareSource(
            ref = originalRef(),
            hasUri = true,
            photoId = "A",
            sourceKey = "src-A",
            showOriginal = true,
            currentRecipeDigest = "d-r1",
            preview = PreviewIdentity("A", "src-A", "d-r1"),
            hasOriginalFile = false,
        )
        assertEquals(ShareSource.None, noOriginal)

        val renderedNoSource = ShareSelectionPolicy.resolveShareSource(
            ref = null,
            hasUri = false,
            photoId = "A",
            sourceKey = "src-A",
            showOriginal = false,
            currentRecipeDigest = "d-r1",
            preview = null,
            hasOriginalFile = true,
        )
        assertEquals(ShareSource.None, renderedNoSource)
    }
}
