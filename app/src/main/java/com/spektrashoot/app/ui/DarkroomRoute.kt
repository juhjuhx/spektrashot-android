package com.spektrashoot.app.ui

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import com.spektrashoot.app.camera.CameraManager
import com.spektrashoot.app.ui.state.ShareSelectionPolicy
import com.spektrashoot.app.ui.state.ShareSource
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

/**
 * Share the current darkroom photo.
 *
 * B02 rework: source selection is delegated to the pure JVM [ShareSelectionPolicy].
 * Only a durable MediaStore export whose immutable [SavedExportRef] still matches
 * the current photo/sourceKey/rendition/recipe may be shared; otherwise fall back
 * to the current preview bitmap or the current original/processed file. The legacy
 * global `lastSavedMediaUri` is never an unconditional fallback (stale A must not be
 * shared after switching to B).
 */
private fun shareCurrentPhoto(context: android.content.Context, viewModel: SpektraShotViewModel) {
    val photo = viewModel.resultPhoto ?: return
    val ref = viewModel.currentShareRef
    val decision = ShareSelectionPolicy.selectShareSource(
        ref = ref,
        hasUri = ref?.uri != null,
        photoId = photo.id,
        sourceKey = photo.sourceKey,
        showOriginal = viewModel.showOriginal,
        currentRecipeDigest = viewModel.currentCanonicalRecipeDigest,
        hasPreview = viewModel.previewBitmap != null,
        hasOriginal = (photo.processedFile ?: photo.originalFile) != null,
    )
    when (decision) {
        is ShareSource.SavedExport -> {
            val uri = decision.ref.uri ?: return
            try {
                shareMediaUri(context, uri, decision.ref.mime)
            } catch (e: Exception) {
                Toast.makeText(context, "分享失敗: ${e.message}", Toast.LENGTH_SHORT).show()
            }
            return
        }
        ShareSource.OriginalFile, ShareSource.None -> {
            shareExistingFile(context, photo.processedFile ?: photo.originalFile)
            return
        }
        ShareSource.PreviewBitmap -> Unit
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
