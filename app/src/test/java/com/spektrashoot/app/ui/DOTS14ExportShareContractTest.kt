package com.spektrashoot.app.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * DOTS-14/15/16 (owner #43 comment 8188353258): export completion + durable MediaStore share.
 *
 * JVM structural contract only (Compose/Android UI behaviour is covered by compile +
 * instrumented journeys on a real device, which stays DEVICE_PENDING until hardware exists).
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
    }

    @Test
    fun sharePrefersDurableMediaStoreUriBeforePreviewCacheReencode() {
        val durableIdx = route.indexOf("viewModel.lastSavedMediaUri?.let")
        val previewIdx = route.indexOf("val preview = viewModel.previewBitmap")
        assertTrue("durable URI branch missing", durableIdx >= 0)
        assertTrue("preview fallback missing", previewIdx >= 0)
        assertTrue("durable URI must be tried before cache re-encode", durableIdx < previewIdx)
        assertTrue(route.contains("shareMediaUri(context, savedUri, viewModel.lastSavedMediaMimeType ?: \"image/jpeg\")"))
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
        val durableIdx = route.indexOf("viewModel.lastSavedMediaUri?.let")
        val durableBlock = route.substring(durableIdx, minOf(route.length, durableIdx + 700))
        assertTrue(durableBlock.contains("分享失敗"))
    }
}
