package com.spektrashoot.app.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * DOTS-14/15/16 (owner #43 comment 8188353258): export completion + durable MediaStore share.
 *
 * B02 rework: share contract updated from the legacy unconditional `lastSavedMediaUri`
 * fallback to the identity-gated immutable [com.spektrashoot.app.ui.state.SavedExportRef]
 * + [com.spektrashoot.app.ui.state.ShareSelectionPolicy]. Behaviour is covered by real JVM
 * policy tests (ShareSelectionPolicyTest / ExportCallbackPolicyTest / SavedExportRefTest);
 * this file keeps the structural wiring contract only.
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
        // B02: legacy unconditional lastSavedMediaUri fallback must be gone.
        assertFalse(
            "legacy unconditional lastSavedMediaUri share fallback must not exist in route",
            route.contains("viewModel.lastSavedMediaUri")
        )
        val durableIdx = route.indexOf("ShareSelectionPolicy.selectShareSource(")
        val savedBranchIdx = route.indexOf("is ShareSource.SavedExport")
        val previewIdx = route.indexOf("val preview = viewModel.previewBitmap")
        assertTrue("policy-driven share selection missing", durableIdx >= 0)
        assertTrue("identity-gated durable branch missing", savedBranchIdx >= 0)
        assertTrue("preview fallback missing", previewIdx >= 0)
        assertTrue("durable URI branch must be decided before cache re-encode", durableIdx < previewIdx)
        assertTrue("durable branch must use ref MIME", route.contains("shareMediaUri(context, uri, decision.ref.mime)"))
        assertTrue("route must pass current recipe digest into policy", route.contains("currentRecipeDigest = viewModel.currentCanonicalRecipeDigest"))
        assertTrue("route must pass showOriginal rendition into policy", route.contains("showOriginal = viewModel.showOriginal"))
        assertTrue("route must gate on durable uri presence", route.contains("hasUri = ref?.uri != null"))
        assertTrue(route.contains("private fun shareMediaUri("))
        assertTrue(route.contains("type = mime"))
        assertTrue(route.contains("putExtra(Intent.EXTRA_STREAM, uri)"))
        assertTrue(route.contains("FLAG_GRANT_READ_URI_PERMISSION"))
        assertTrue(route.contains("\"分享失敗: \${e.message}\""))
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
        val durableIdx = route.indexOf("is ShareSource.SavedExport")
        assertTrue(durableIdx >= 0)
        val durableBlock = route.substring(durableIdx, minOf(route.length, durableIdx + 700))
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

        for (sig in listOf(
            "fun updateRecipe(recipe: FilmRecipe) {",
            "fun updatePostPrintTone(tone: com.spektrashoot.app.finish.PostPrintTone) {",
            "fun selectFilmStock(stock: FilmStock) {",
            "fun selectPreset(preset: FilmPreset) {",
            "fun reprocessCurrentPhoto() {",
        )) {
            val body = bodyOf(sig, 400)
            assertTrue("$sig must invalidate saved export", body.contains("invalidateSavedExport()"))
            assertTrue("$sig must detach in-flight export", body.contains("detachActiveExport()"))
        }
        val showOriginalIdx = viewModel.indexOf("var showOriginal: Boolean")
        assertTrue(showOriginalIdx >= 0)
        val showOriginalBlock = viewModel.substring(showOriginalIdx, minOf(viewModel.length, showOriginalIdx + 600))
        assertTrue("showOriginal switch must invalidate saved export", showOriginalBlock.contains("invalidateSavedExport()"))
        assertTrue("showOriginal switch must detach in-flight export", showOriginalBlock.contains("detachActiveExport()"))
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
}
