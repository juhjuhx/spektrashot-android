package com.spektrashoot.app.ui

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import com.spektrashoot.app.camera.CameraManager
import com.spektrashoot.app.ui.state.Rendition
import com.spektrashoot.app.ui.state.ShareSelectionPolicy
import com.spektrashoot.app.ui.state.ShareSnapshot
import com.spektrashoot.app.ui.state.ShareSource
import com.spektrashoot.app.ui.state.ShareSourceType
import java.io.File

/**
 * R9.9-B / R04 — the darkroom *route*: everything that needs an Activity
 * context (FileProvider URI, ACTION_SEND chooser, cacheDir preview file) lives
 * here so [MainActivity] stays an App Shell and [DarkroomScreen] remains a pure
 * screen receiving callbacks. Behaviour-preserving extraction of the old
 * `MainActivity.shareCurrentPhoto()` + darkroom branch.
 *
 * B02b: rendition-dispatched share resolver with frozen ShareSnapshot.
 * ORIGINAL → only photo.originalFile + MIME by real file type (.dng →
 * image/x-adobe-dng). RENDERED → only identity-bound SavedExportRef (uri != null
 * + matchesCurrent) or same photo/sourceKey/recipe preview; otherwise None toast,
 * never fallthrough to processedFile/originalFile. None → toast, no share.
 * ShareSnapshot is frozen at button press; async cache encode revalidates against
 * snapshot before chooser, stale cancel cleans only its own temp.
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
 * B02b resolver: freeze ShareSnapshot at button press, dispatch by rendition,
 * async encode with snapshot revalidation before chooser.
 */
private fun shareCurrentPhoto(context: android.content.Context, viewModel: SpektraShotViewModel) {
    val photo = viewModel.resultPhoto
    if (photo == null) {
        Toast.makeText(context, "沒有可分享的影像", Toast.LENGTH_SHORT).show()
        return
    }
    val snapshot = viewModel.freezeShareSnapshot(
        photoId = photo.id,
        sourceKey = photo.sourceKey,
        showOriginal = viewModel.showOriginal,
        currentRecipeDigest = viewModel.currentCanonicalRecipeDigest,
    )
    when (snapshot.sourceType) {
        ShareSourceType.SAVED_EXPORT -> {
            // B02b rework: 使用 snapshot 凍結的 ref，不重讀 live ref。
            val ref = snapshot.savedExport
            if (ref == null) {
                Toast.makeText(context, "沒有可分享的影像", Toast.LENGTH_SHORT).show()
                return
            }
            if (!viewModel.shareSnapshotStillValid(snapshot)) {
                Toast.makeText(context, "沒有可分享的影像", Toast.LENGTH_SHORT).show()
                return
            }
            val uri = ref.uri
            if (uri == null) {
                Toast.makeText(context, "沒有可分享的影像", Toast.LENGTH_SHORT).show()
                return
            }
            try {
                shareMediaUri(context, uri, ref.mime)
            } catch (e: Exception) {
                Toast.makeText(context, "分享失敗: ${e.message}", Toast.LENGTH_SHORT).show()
            }
        }
        ShareSourceType.PREVIEW_BITMAP -> {
            encodePreviewAndShare(context, viewModel, snapshot)
        }
        ShareSourceType.ORIGINAL_FILE -> {
            if (!viewModel.shareSnapshotStillValid(snapshot)) {
                Toast.makeText(context, "沒有可分享的影像", Toast.LENGTH_SHORT).show()
                return
            }
            val originalFile = photo.originalFile
            if (originalFile == null) {
                Toast.makeText(context, "沒有可分享的影像", Toast.LENGTH_SHORT).show()
                return
            }
            shareExistingFile(context, originalFile)
        }
        ShareSourceType.NONE -> {
            Toast.makeText(context, "沒有可分享的影像", Toast.LENGTH_SHORT).show()
        }
    }
}

/**
 * Encode preview bitmap to a cache JPEG on IO executor, then on main thread
 * revalidate against the frozen ShareSnapshot before launching the chooser.
 * Stale (A→B switch, r1→r2 recipe change, showOriginal toggle, preview
 * regeneration) → cancel, delete only this snapshot's temp, no share, no
 * chooser.
 */
private fun encodePreviewAndShare(
    context: android.content.Context,
    viewModel: SpektraShotViewModel,
    snapshot: ShareSnapshot,
) {
    val preview = viewModel.previewBitmap
    if (preview == null) {
        Toast.makeText(context, "沒有可分享的影像", Toast.LENGTH_SHORT).show()
        return
    }
    val dir = File(context.cacheDir, "share").apply { mkdirs() }
    val f = File(dir, "share_${snapshot.opId}.jpg")
    val frozen = preview.copy(Bitmap.Config.ARGB_8888, true)
    if (frozen == null) {
        Toast.makeText(context, "分享失敗", Toast.LENGTH_SHORT).show()
        return
    }
    try {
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
            Handler(Looper.getMainLooper()).post {
                if (!viewModel.shareSnapshotStillValid(snapshot)) {
                    // Stale: A→B 換圖、r1→r2 改配方、showOriginal 切換、preview 被重算。
                    // 只刪本 snapshot 的 temp，不分享、不顯示舊 chooser。
                    f.delete()
                    return@post
                }
                if (!ok) {
                    // encode 失敗：只清自己的 partial temp，不 fallthrough。
                    f.delete()
                    Toast.makeText(context, "分享失敗", Toast.LENGTH_SHORT).show()
                    return@post
                }
                shareFile(context, f, "image/jpeg", snapshot, viewModel, f)
            }
        }
    } catch (e: Throwable) {
        // Executor rejection (shutdown): release bitmap + clean own temp, no leak.
        frozen.recycle()
        f.delete()
        Toast.makeText(context, "分享失敗: ${e.message}", Toast.LENGTH_SHORT).show()
    }
}

/** Publish the share intent for a finished file (runs on the UI thread). */
private fun shareFile(
    context: android.content.Context,
    file: File,
    mime: String,
    snapshot: ShareSnapshot,
    viewModel: SpektraShotViewModel,
    tempFile: File,
) {
    if (!viewModel.shareSnapshotStillValid(snapshot)) {
        // Stale by the time we reach here — clean only this snapshot's temp.
        tempFile.delete()
        return
    }
    try {
        val uri: Uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            putExtra(Intent.EXTRA_SUBJECT, "SpektraShot 底片相片")
        }
        context.startActivity(Intent.createChooser(intent, "分享相片"))
    } catch (e: Exception) {
        tempFile.delete()
        Toast.makeText(context, "分享失敗: ${e.message}", Toast.LENGTH_SHORT).show()
    }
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

/** Share an existing file, or show a toast if none exists (runs on the UI thread). */
private fun shareExistingFile(context: android.content.Context, file: File?) {
    if (file == null) {
        Toast.makeText(context, "沒有可分享的影像", Toast.LENGTH_SHORT).show()
        return
    }
    try {
        val uri: Uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeForFile(file)
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            putExtra(Intent.EXTRA_SUBJECT, "SpektraShot 底片相片")
        }
        context.startActivity(Intent.createChooser(intent, "分享相片"))
    } catch (e: Exception) {
        Toast.makeText(context, "分享失敗: ${e.message}", Toast.LENGTH_SHORT).show()
    }
}

/** MIME by real file extension (NOT hardcoded JPEG). */
internal fun mimeForFile(file: File): String {
    val name = file.name.lowercase()
    return when {
        name.endsWith(".dng") -> "image/x-adobe-dng"
        name.endsWith(".jpg") || name.endsWith(".jpeg") -> "image/jpeg"
        name.endsWith(".png") -> "image/png"
        name.endsWith(".tif") || name.endsWith(".tiff") -> "image/tiff"
        name.endsWith(".webp") -> "image/webp"
        name.endsWith(".heic") || name.endsWith(".heif") -> "image/heic"
        else -> "application/octet-stream"
    }
}
