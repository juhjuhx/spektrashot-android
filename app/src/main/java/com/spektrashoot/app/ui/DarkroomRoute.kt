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
            // RG-R99-02: single entry expires stale preview callbacks, cancels
            // preview-only work and clears darkroom state; persistent export
            // is not affected.
            viewModel.onRetake()
            viewModel.renderCoordinator.releaseSession()
        },
        onShare = { shareCurrentPhoto(context, viewModel) }
    )
}

/** Share the newest darkroom preview (processedFile may be stale after a slider change). */
private fun shareCurrentPhoto(context: android.content.Context, viewModel: SpektraShotViewModel) {
    val photo = viewModel.resultPhoto ?: return
    val preview = viewModel.previewBitmap
    val file: File? = if (preview != null) {
        try {
            val dir = File(context.cacheDir, "share").apply { mkdirs() }
            val f = File(dir, "share_${System.currentTimeMillis()}.jpg")
            java.io.FileOutputStream(f).use { out ->
                preview.compress(Bitmap.CompressFormat.JPEG, 95, out)
            }
            f
        } catch (_: Throwable) {
            photo.processedFile ?: photo.originalFile
        }
    } else {
        photo.processedFile ?: photo.originalFile
    }
    if (file == null) {
        Toast.makeText(context, "沒有可分享的影像", Toast.LENGTH_SHORT).show()
        return
    }
    try {
        val uri: Uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "image/jpeg"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            putExtra(Intent.EXTRA_SUBJECT, "SpektraShot 底片相片")
        }
        context.startActivity(Intent.createChooser(intent, "分享相片"))
    } catch (e: Exception) {
        Toast.makeText(context, "分享失敗: ${e.message}", Toast.LENGTH_SHORT).show()
    }
}
