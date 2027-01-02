package com.spektrashoot.app.ui

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import com.spektrashoot.app.camera.CameraManager
import com.spektrashoot.app.ui.state.ShareSourceType
import java.io.File

/**
 * R9.9-B / R04 — the darkroom *route*: everything that needs an Activity
 * context (FileProvider URI, ACTION_SEND chooser, cacheDir preview file) lives
 * here so [MainActivity] stays an App Shell and [DarkroomScreen] remains a pure
 * screen receiving callbacks. Behaviour-preserving extraction of the old
 * `MainActivity.shareCurrentPhoto()` + darkroom branch.
 *
 * R9.9-G0: share only this export's published SavedExportRef (URI/MIME/
 * rendition/photoId/exportId) for both RENDERED (exportOriginal=false) and
 * ORIGINAL (exportOriginal=true). compareOriginal/showOriginal live toggles do
 * not affect the published ref; frozen ShareSnapshot is revalidated before
 * launching the chooser.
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
            // R9.9-G0：分享不再由 live preview 重新編碼；只分享 published SavedExportRef。
            Toast.makeText(context, "沒有可分享的影像", Toast.LENGTH_SHORT).show()
        }
        ShareSourceType.ORIGINAL_FILE -> {
            if (!viewModel.shareSnapshotStillValid(snapshot)) {
                Toast.makeText(context, "沒有可分享的影像", Toast.LENGTH_SHORT).show()
                return
            }
            val ref = snapshot.savedExport
            if (ref?.uri != null) {
                try {
                    shareMediaUri(context, ref.uri, ref.mime)
                } catch (e: Exception) {
                    Toast.makeText(context, "分享失敗: ${e.message}", Toast.LENGTH_SHORT).show()
                }
                return
            }
            shareExistingFile(context, photo.originalFile)
        }
        ShareSourceType.NONE -> {
            Toast.makeText(context, "沒有可分享的影像", Toast.LENGTH_SHORT).show()
        }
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
