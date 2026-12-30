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
    cameraManager: CameraManager,
    onReturn: () -> Unit = {}
) {
    val context = LocalContext.current
    val leave: () -> Unit = {
        if (viewModel.onRetake()) {
            viewModel.renderCoordinator.releaseSession()
            onReturn()
        }
    }
    androidx.activity.compose.BackHandler(onBack = leave)
    DarkroomScreen(
        viewModel = viewModel,
        cameraManager = cameraManager,
        onRetake = leave,
        onShare = { shareCurrentPhoto(context, viewModel) }
    )
}

/** Share the newest darkroom preview (processedFile may be stale after a slider change). */
private fun shareCurrentPhoto(context: android.content.Context, viewModel: SpektraShotViewModel) {
    val photo = viewModel.resultPhoto ?: return
    // R06-R99: 優先分享與當前照片身份相符的不可變匯出 ref（只有同一張照片的匯出才可分享）。
    // 舊輸出有效但不可占新選圖：lastSavedExportRef.photoId 與 resultPhoto 不符時回退。
    viewModel.currentShareRef?.let { ref ->
        ref.uri?.let { uri ->
            try {
                shareMediaUri(context, uri, ref.mime)
            } catch (e: Exception) {
                Toast.makeText(context, "分享失敗: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }
        return
    }
    // DOTS-14: 已成功匯出到 MediaStore → 直接分享相簿那一筆 durable content URI，
    // 不再把預覽 bitmap 重編碼進 cache（cache 可被清除，也不是相簿的正式檔案）。
    viewModel.lastSavedMediaUri?.let { savedUri ->
        try {
            shareMediaUri(context, savedUri, viewModel.lastSavedMediaMimeType ?: "image/jpeg")
        } catch (e: Exception) {
            Toast.makeText(context, "分享失敗: ${e.message}", Toast.LENGTH_SHORT).show()
        }
        return
    }
    val preview = viewModel.previewBitmap
    if (preview != null) {
        // F03: JPEG encode off the UI thread using the lifecycle-owned IO
        // executor (no per-call newSingleThreadExecutor leak). Check the
        // compress result; recycle the frozen bitmap; free partial temp on
        // failure. Success and failure are both posted back to main.
        val dir = File(context.cacheDir, "share").apply { mkdirs() }
        val f = File(dir, "share_${System.currentTimeMillis()}.jpg")
        val frozen = preview.copy(Bitmap.Config.ARGB_8888, true)
        viewModel.ioExecutor.execute {
            val ok = try {
                java.io.FileOutputStream(f).use { out ->
                    frozen.compress(Bitmap.CompressFormat.JPEG, 95, out)
                }
            } catch (_: Throwable) {
                false
            } finally {
                frozen.recycle()
            }
            if (ok) {
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    shareFile(context, f)
                }
            } else {
                // encode failed — delete partial temp, fall back to the
                // processed/original file
                f.delete()
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    shareExistingFile(context, photo.processedFile ?: photo.originalFile)
                }
            }
        }
        return
    }
    shareExistingFile(context, photo.processedFile ?: photo.originalFile)
}

/** DOTS-14: share an already-persisted MediaStore content URI (durable, no cache re-encode). */
private fun shareMediaUri(context: android.content.Context, uri: Uri, mime: String) {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = mime
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        putExtra(Intent.EXTRA_SUBJECT, "SpektraShot 底片相片")
    }
    context.startActivity(Intent.createChooser(intent, "分享相片"))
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
