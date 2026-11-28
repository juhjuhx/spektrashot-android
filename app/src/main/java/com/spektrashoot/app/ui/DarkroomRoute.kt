package com.spektrashoot.app.ui

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import com.spektrashoot.app.camera.CameraManager
import java.io.File

/**
 * R9.9-B / R04 — the darkroom *route*: everything that needs an Activity
 * context (FileProvider URI, ACTION_SEND chooser, cacheDir preview file) lives
 * here so [MainActivity] stays an App Shell and [DarkroomScreen] remains a pure
 * screen receiving callbacks. Behaviour-preserving extraction of the old
 * `MainActivity.shareCurrentPhoto()` + darkroom branch.
 */
@Composable
fun DarkroomRoute(
    viewModel: SpektraShotViewModel,
    cameraManager: CameraManager
) {
    val context = LocalContext.current

    DarkroomScreen(
        viewModel = viewModel,
        cameraManager = cameraManager,
        onRetake = {
            // RG-R99-02 / R07-R99-05: only tear down the render session when the
            // retake was actually admitted (no export in flight). A refused
            // retake leaves the persistent export session intact.
            if (viewModel.onRetake()) {
                viewModel.renderCoordinator.releaseSession()
            }
        },
        onShare = { shareCurrentPhoto(context, viewModel) }
    )
}

/** Share the newest darkroom preview (processedFile may be stale after a slider change). */
private fun shareCurrentPhoto(context: android.content.Context, viewModel: SpektraShotViewModel) {
    val photo = viewModel.resultPhoto ?: return
    val preview = viewModel.previewBitmap
    if (preview != null) {
        // RG-R07-07: JPEG encode must not run on the UI/composer thread.
        // Freeze a stable bitmap identity now, encode off-thread, then share
        // the resulting file back on the UI thread. A slider-driven preview
        // recompute never touches this frozen bitmap.
        val dir = File(context.cacheDir, "share").apply { mkdirs() }
        val f = File(dir, "share_${System.currentTimeMillis()}.jpg")
        val frozen = preview.copy(Bitmap.Config.ARGB_8888, true)
        java.util.concurrent.Executors.newSingleThreadExecutor().execute {
            try {
                java.io.FileOutputStream(f).use { out ->
                    frozen.compress(Bitmap.CompressFormat.JPEG, 95, out)
                }
            } catch (_: Throwable) {
                // encode failed — fall back to the processed/original file
                shareExistingFile(context, photo.processedFile ?: photo.originalFile)
                return@execute
            }
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                shareFile(context, f)
            }
        }
        return
    }
    shareExistingFile(context, photo.processedFile ?: photo.originalFile)
}

/** Publish the share intent for a finished file (runs on the UI thread). */
private fun shareFile(context: android.content.Context, file: File) {
    val uri: Uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "image/jpeg"
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        putExtra(Intent.EXTRA_SUBJECT, "SpektraShot 底片相片")
    }
    context.startActivity(Intent.createChooser(intent, "分享相片"))
}

/** Share an existing file, or show a toast if none exists (runs on the UI thread). */
private fun shareExistingFile(context: android.content.Context, file: File?) {
    if (file == null) {
        Toast.makeText(context, "沒有可分享的影像", Toast.LENGTH_SHORT).show()
        return
    }
    try {
        shareFile(context, file)
    } catch (e: Exception) {
        Toast.makeText(context, "分享失敗: ${e.message}", Toast.LENGTH_SHORT).show()
    }
}
