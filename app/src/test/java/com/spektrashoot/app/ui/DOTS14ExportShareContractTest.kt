package com.spektrashoot.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * DOTS-14/15/16 (owner #43 comment 8188353258): export completion + durable MediaStore share.
 *
 * B02b rework: share contract updated from the legacy unconditional `lastSavedMediaUri`
 * fallback to the identity-gated immutable [com.spektrashoot.app.ui.state.SavedExportRef]
 * + single pure resolver [com.spektrashoot.app.ui.state.ShareSelectionPolicy.resolveShareSource].
 * Resolver behaviour is covered by real JVM tests in ShareSelectionPolicyTest; this file keeps
 * the structural wiring contract plus exact MIME mapping behaviour.
 */
class DOTS14ExportShareContractTest {

    private fun repoFile(path: String): String {
        val candidates = listOf(path, "../$path", "../../$path")
        return candidates.firstOrNull { File(it).isFile }?.let { File(it).readText() }
            ?: throw AssertionError("$path not found from ${File(".").absolutePath}")
    }

    private val viewModel by lazy {
        repoFile("app/src/main/java/com/spektrashoot/app/ui/SpektraShotViewModel.kt")
    }
    private val route by lazy {
        repoFile("app/src/main/java/com/spektrashoot/app/ui/DarkroomRoute.kt")
    }
    private val screen by lazy {
        repoFile("app/src/main/java/com/spektrashoot/app/ui/DarkroomScreen.kt")
    }

    @Test
    fun saveFileToMediaStoreReportsDurableContentUriToCaller() {
        assertTrue(viewModel.contains("onDone: (Boolean, Uri?) -> Unit"))
        assertTrue(viewModel.contains("onDone(success, if (success) savedUri else null)"))
        assertTrue(viewModel.contains("onDone(false, null)"))
    }

    @Test
    fun viewModelTracksAndClearsLastSavedMediaUri() {
        assertTrue(
            viewModel.contains("var lastSavedMediaUri: Uri? by mutableStateOf(null)")
        )
        assertTrue(
            viewModel.contains("var lastSavedMediaMimeType: String? by mutableStateOf(null)")
        )
        // VLC: both save paths (original + developed export) record the returned URI.
        assertTrue(viewModel.contains("lastSavedMediaUri = if (success) savedUri else null"))
        assertTrue(viewModel.contains("lastSavedMediaUri = if (saved) savedUri else null"))
        assertTrue(viewModel.contains("lastSavedMediaMimeType = if (success) mime else null"))
        assertTrue(
            viewModel.contains("lastSavedMediaMimeType = if (saved) \"image/jpeg\" else null")
        )
        // A new export clears the previous target before any work starts.
        val admitIdx = viewModel.indexOf("lastSavedMediaUri = null")
        assertTrue(admitIdx > 0)
        // onRetake clears the durable URI alongside resultPhoto/resultRoute.
        val retakeIdx = viewModel.indexOf("fun onRetake(): Boolean")
        val retakeBody = viewModel.substring(retakeIdx, minOf(viewModel.length, retakeIdx + 1200))
        assertTrue(retakeBody.contains("lastSavedMediaUri = null"))
        assertTrue(retakeBody.contains("lastSavedMediaMimeType = null"))
        // R06-R99 / B02: immutable export identity + full identity invalidation.
        assertTrue(viewModel.contains("var lastSavedExportRef: SavedExportRef? by mutableStateOf(null)"))
        assertTrue(viewModel.contains("private fun invalidateSavedExport()"))
        assertTrue(viewModel.contains("private fun detachActiveExport()"))
        assertTrue(viewModel.contains("ShareSelectionPolicy.isCurrentShareRef("))
        assertTrue(viewModel.contains("ExportCallbackPolicy.snapshotFor("))
        assertTrue(viewModel.contains("ExportCallbackPolicy.isStillActive("))
    }

    @Test
    fun sharePrefersIdentityMatchingDurableMediaStoreUriBeforePreviewCacheReencode() {
        // B02b: legacy unconditional lastSavedMediaUri fallback must be gone.
        assertFalse(
            "legacy unconditional lastSavedMediaUri share fallback must not exist in route",
            route.contains("viewModel.lastSavedMediaUri")
        )
        // B02b rework: SAVED_EXPORT must use snapshot.savedExport, not re-read live ref.
        assertFalse(
            "route must not re-read viewModel.lastSavedExportRef",
            route.contains("viewModel.lastSavedExportRef")
        )
        assertTrue(route.contains("snapshot.savedExport"))
        assertTrue(route.contains("freezeShareSnapshot("))
        assertTrue(route.contains("ShareSourceType."))
        // ORIGINAL -> only originalFile + MIME by real file type.
        assertTrue(route.contains("photo.originalFile"))
        assertTrue("MIME by file type (not hardcoded JPEG)", route.contains("mimeForFile("))
        assertTrue(route.contains("shareSnapshotStillValid("))
        // None -> toast, no share.
        assertTrue(route.contains("沒有可分享的影像"))
        assertTrue(route.contains("ShareSourceType.NONE"))
        // G0: share no longer re-encodes preview into a cache temp (share_<opId>);
        // both renditions share the published SavedExportRef content URI/MIME.
        assertFalse(
            "share must not re-encode preview via cache temp",
            route.contains("share_")
        )
        assertFalse(
            "share must not derive source from live preview bitmap",
            route.contains("previewBitmap")
        )
        assertTrue(
            "SAVED_EXPORT branch must share frozen ref URI + MIME",
            route.contains("shareMediaUri(context, uri, ref.mime)")
        )
        // shareMediaUri uses frozen ref.mime, not hardcoded JPEG.
        assertTrue(route.contains("private fun shareMediaUri("))
        assertTrue(route.contains("type = mime"))
        assertTrue(route.contains("putExtra(Intent.EXTRA_STREAM, uri)"))
        assertTrue(route.contains("FLAG_GRANT_READ_URI_PERMISSION"))
        assertTrue(route.contains("分享失敗: "))

        // SAVED_EXPORT: stillValid before chooser, using frozen snapshot ref.
        val savedIdx = route.indexOf("ShareSourceType.SAVED_EXPORT")
        assertTrue(savedIdx >= 0)
        val savedBlock = route.substring(savedIdx, minOf(route.length, savedIdx + 1600))
        val savedValidPos = savedBlock.indexOf("shareSnapshotStillValid(snapshot)")
        val savedMediaPos = savedBlock.indexOf("shareMediaUri(")
        assertTrue("SAVED_EXPORT must revalidate snapshot before chooser", savedValidPos >= 0 && savedMediaPos > savedValidPos)

        // ORIGINAL_FILE: stillValid before shareExistingFile.
        val origIdx = route.indexOf("ShareSourceType.ORIGINAL_FILE")
        assertTrue(origIdx >= 0)
        val origBlock = route.substring(origIdx, minOf(route.length, origIdx + 800))
        val origValidPos = origBlock.indexOf("shareSnapshotStillValid(snapshot)")
        val origSharePos = origBlock.indexOf("shareExistingFile(")
        assertTrue("ORIGINAL_FILE must revalidate snapshot before chooser", origValidPos >= 0 && origSharePos > origValidPos)

        // ViewModel production paths both call the single pure resolver.
        val freezeIdx = viewModel.indexOf("fun freezeShareSnapshot(")
        assertTrue(freezeIdx >= 0)
        val freezeBody = viewModel.substring(freezeIdx, minOf(viewModel.length, freezeIdx + 1600))
        assertTrue("freezeShareSnapshot must call resolveShareSource", freezeBody.contains("ShareSelectionPolicy.resolveShareSource("))
        val validIdx = viewModel.indexOf("fun shareSnapshotStillValid(")
        assertTrue(validIdx >= 0)
        val validBody = viewModel.substring(validIdx, minOf(viewModel.length, validIdx + 2200))
        assertTrue("shareSnapshotStillValid must call resolveShareSource", validBody.contains("ShareSelectionPolicy.resolveShareSource("))
        assertTrue("stale SAVED_EXPORT must compare frozen ref", validBody.contains("snapshot.savedExport"))
    }

    @Test
    fun mimeForFileMapsExactTypesAndDng() {
        assertEquals("image/x-adobe-dng", mimeForFile(File("a.dng")))
        assertEquals("image/x-adobe-dng", mimeForFile(File("A.DNG")))
        assertEquals("image/jpeg", mimeForFile(File("a.jpg")))
        assertEquals("image/jpeg", mimeForFile(File("a.jpeg")))
        assertEquals("image/png", mimeForFile(File("a.png")))
        assertEquals("image/tiff", mimeForFile(File("a.tif")))
        assertEquals("image/tiff", mimeForFile(File("a.tiff")))
        assertEquals("image/webp", mimeForFile(File("a.webp")))
        assertEquals("image/heic", mimeForFile(File("a.heic")))
        assertEquals("image/heic", mimeForFile(File("a.heif")))
        assertEquals("application/octet-stream", mimeForFile(File("a.bin")))
    }

    @Test
    fun exportSuccessShowsCompletionDialogWithShareAction() {
        assertTrue(screen.contains("var exportSavedDialog by remember { mutableStateOf(false) }"))
        assertTrue(screen.contains("onExportSaved = { exportSavedDialog = true }"))
        assertTrue(screen.contains("onExportSaved()"))
        assertTrue(screen.contains("\"已儲存至相簿\""))
        assertTrue(screen.contains("\"相片已匯出至 Pictures/SpektraShot。\""))
        assertTrue(screen.contains("\"分享\""))
        assertTrue(screen.contains("onShare()"))
        assertTrue(screen.contains("\"關閉\""))
        assertFalse(
            "old bare success toast must be replaced by completion dialog",
            screen.contains("已儲存至相簿 (Pictures/SpektraShot)")
        )
    }

    @Test
    fun failurePathsDoNotClaimSuccess() {
        // Screen: success opens the dialog; failure keeps an explicit failure toast.
        val saveIdx = screen.indexOf("viewModel.savePhotoToGallery(context, cameraManager)")
        assertTrue(saveIdx > 0)
        val saveCall = screen.substring(saveIdx, minOf(screen.length, saveIdx + 900))
        assertTrue(saveCall.contains("if (success)"))
        assertTrue(saveCall.contains("onExportSaved()"))
        assertTrue(saveCall.contains("儲存失敗"))
        // Route: durable share failure is reported (no silent success).
        val durableIdx = route.indexOf("ShareSourceType.SAVED_EXPORT")
        assertTrue(durableIdx >= 0)
        val durableBlock = route.substring(durableIdx, minOf(route.length, durableIdx + 1500))
        assertTrue(durableBlock.contains("分享失敗"))
    }

    @Test
    fun identityChangingActionsInvalidateSavedExportAndDetachInFlightExport() {
        fun bodyOf(signature: String, length: Int): String {
            val idx = viewModel.indexOf(signature)
            assertTrue("$signature missing", idx >= 0)
            return viewModel.substring(idx, minOf(viewModel.length, idx + length))
        }
        val openFrame = bodyOf("fun openFrameInDarkroom(photo: PhotoEntity): Boolean {", 500)
        assertTrue("openFrame must invalidate share identity on photo switch", openFrame.contains("invalidateSavedExport()"))
        assertTrue("openFrame must detach in-flight export on photo switch", openFrame.contains("detachActiveExport()"))

        fun fullFunctionBody(signature: String): String {
            val idx = viewModel.indexOf(signature)
            assertTrue("$signature missing", idx >= 0)
            val open = viewModel.indexOf('{', idx)
            assertTrue("$signature body open brace missing", open >= 0)
            var depth = 0
            for (i in open until viewModel.length) {
                when (viewModel[i]) {
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) return viewModel.substring(open, i)
                    }
                }
            }
            throw AssertionError("unterminated $signature")
        }
        for (sig in listOf(
            "fun updateRecipe(recipe: FilmRecipe) {",
            "fun updatePostPrintTone(tone: com.spektrashoot.app.finish.PostPrintTone) {",
            "fun selectFilmStock(stock: FilmStock) {",
            "fun selectPreset(preset: FilmPreset) {",
            "fun reprocessCurrentPhoto() {",
        )) {
            val body = fullFunctionBody(sig)
            assertTrue("$sig must invalidate saved export", body.contains("invalidateSavedExport()"))
            assertTrue("$sig must detach in-flight export", body.contains("detachActiveExport()"))
        }
        val showOriginalIdx = viewModel.indexOf("var showOriginal: Boolean")
        assertTrue(showOriginalIdx >= 0)
        val showOriginalBlock = viewModel.substring(showOriginalIdx, minOf(viewModel.length, showOriginalIdx + 600))
        // R9.9-G0：legacy showOriginal 是顯示旗標，不得清掉 completed ref 或 detach 飛行中匯出。
        assertFalse("G0: showOriginal switch must not invalidate saved export", showOriginalBlock.contains("invalidateSavedExport()"))
        assertFalse("G0: showOriginal switch must not detach in-flight export", showOriginalBlock.contains("detachActiveExport()"))
    }

    @Test
    fun callbacksAreGatedOnFrozenSnapshotBeforeUiStateAndOnDone() {
        val saveIdx = viewModel.indexOf("fun savePhotoToGallery(")
        assertTrue(saveIdx >= 0)
        val saveBody = viewModel.substring(saveIdx, minOf(viewModel.length, saveIdx + 9000))
        assertTrue(saveBody.contains("ExportCallbackPolicy.snapshotFor("))
        val snapshotIdx = saveBody.indexOf("val snapshot = ExportCallbackPolicy.snapshotFor(")
        assertTrue(snapshotIdx >= 0)
        val tail = saveBody.substring(snapshotIdx)
        // original callback + rendered save callback + rendered transform isActive + render failure
        val gateCount = Regex("isExportSnapshotStillActive\\(snapshot\\)").findAll(tail).count()
        assertTrue("expected snapshot gate in original/rendered/failure paths, found $gateCount", gateCount >= 4)
        assertTrue(tail.contains("clearExportBusy(exportId)"))
        val firstGate = tail.indexOf("isExportSnapshotStillActive(snapshot)")
        val firstOnDone = tail.indexOf("onDone(")
        assertTrue("onDone must appear only after snapshot gate", firstGate >= 0 && firstOnDone > firstGate)
        val stillActiveBranches = Regex("if \\(stillActive\\)").findAll(tail).count()
        assertTrue("original/rendered/failure callbacks must branch on stillActive, found $stillActiveBranches", stillActiveBranches >= 3)
    }

    @Test
    fun toneProvenanceSplitIsWiredIntoViewModel() {
        fun bodyOf(signature: String): String {
            val idx = viewModel.indexOf(signature)
            assertTrue("$signature missing", idx >= 0)
            val open = viewModel.indexOf('{', idx)
            assertTrue("$signature body open brace missing", open >= 0)
            var depth = 0
            for (i in open until viewModel.length) {
                when (viewModel[i]) {
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) return viewModel.substring(open, i)
                    }
                }
            }
            throw AssertionError("unterminated $signature")
        }

        val setNative = bodyOf("private fun setNativePreview(")
        assertTrue("setNativePreview must record base provenance", setNative.contains("previewProvenance.onBase("))
        assertTrue(
            "setNativePreview default base digest must exclude tone",
            viewModel.contains("baseDigest: String? = baseRecipeDigest(currentRecipeState)"),
        )
        assertFalse("setNativePreview must not use full digest as base", setNative.contains("currentCanonicalRecipeDigest"))
        assertTrue("setNativePreview mirrors state-machine shareable (null until tone succeeds)", setNative.contains("previewIdentity = previewProvenance.shareable"))
        assertTrue("setNativePreview starts tone application", setNative.contains("applyToneToPreview()"))

        val recipeSetterStart = viewModel.indexOf("var currentRecipe: FilmRecipe")
        assertTrue("currentRecipe setter missing", recipeSetterStart >= 0)
        val recipeSetter = viewModel.substring(recipeSetterStart, minOf(viewModel.length, recipeSetterStart + 1200))
        assertTrue(
            "non-tone recipe change must compare base digest",
            recipeSetter.contains("baseRecipeDigest(currentRecipeState) != baseRecipeDigest(value)"),
        )
        assertTrue(
            "non-tone recipe change must invalidate preview base immediately",
            recipeSetter.contains("previewProvenance.invalidateBase()"),
        )

        val tone = bodyOf("private fun applyToneToPreview()")
        assertTrue("tone request recorded in state machine", tone.contains("previewProvenance.onToneRequested("))
        assertTrue(
            "tone request passes target base digest",
            tone.contains("previewProvenance.onToneRequested(gen, targetFullDigest, targetBaseDigest, tone)"),
        )
        assertTrue("tone request captures current full digest", tone.contains("currentCanonicalRecipeDigest"))
        assertTrue("tone success gated by state machine", tone.contains("previewProvenance.onToneSuccess("))
        assertTrue("tone failure clears state", tone.contains("previewProvenance.onToneFailure("))
        assertFalse("old bug: reusing base identity for toned preview must be gone", tone.contains("previewIdentity = baseIdentity"))

        val update = bodyOf("fun updatePostPrintTone(")
        assertTrue("tone edit revokes shareable synchronously", update.contains("previewProvenance.revokeShareable()"))
        assertTrue("tone edit clears mirrored previewIdentity", update.contains("previewIdentity = null"))
        assertTrue("tone edit invalidates saved export", update.contains("invalidateSavedExport()"))
        assertTrue("tone edit detaches active export", update.contains("detachActiveExport()"))

        val clear = bodyOf("private fun clearPreview()")
        assertTrue("clearPreview clears provenance state", clear.contains("previewProvenance.clear()"))
    }
}
