package com.spektrashoot.app.library

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * R8.2 Contact Sheet warehouse。
 *
 * 責任邊界：
 *  - 這一層只負責「資料怎麼來、輸出放到哪、DB 狀態怎麼記」。
 *  - 真正的像素排版在 [ContactSheetCompositor]（純 Bitmap 操作，可單獨測試）。
 *  - 全程不碰 JNI / SpektraLab，避免排版操作意外觸發全光譜顯影。
 */
class ContactSheetRepository(
    private val context: Context,
    private val database: FilmRollDatabase
) {

    companion object {
        private const val TAG = "SpektraContactSheetRepo"
    }

    private val dao = database.filmRollDao()
    private val compositor = ContactSheetCompositor(context)

    /** 建立一筆 Contact Sheet 紀錄（尚未輸出）。 */
    suspend fun createSheet(config: ContactSheetConfig): String {
        dao.insertContactSheet(
            ContactSheetEntity(
                sheetId = config.sheetId,
                rollId = config.rollId,
                sheetName = config.sheetName,
                columns = config.columns,
                rows = config.rows,
                thumbnailSizePx = config.thumbnailSizePx,
                outputUri = null,
                createdAt = System.currentTimeMillis(),
                status = "pending"
            )
        )
        return config.sheetId
    }

    suspend fun getSheetPhotos(rollId: String, limit: Int): List<PhotoEntity> =
        dao.getPhotosByRoll(rollId).take(limit)

    /**
     * 合成並輸出 Contact Sheet。
     *
     * 取圖優先序：processedAssetUri（已顯影成片）→ originalAssetUri（原始檔）。
     * 兩者都沒有就畫成缺片格，讓使用者一眼看出哪一格沒拍到。
     *
     * @return 輸出檔；失敗回 null（DB 狀態記為 failed，UI 可重試）
     */
    suspend fun exportContactSheet(
        sheetId: String,
        rollId: String,
        config: ContactSheetConfig,
        sheetTitle: String,
        filmLabel: String,
        onProgress: (Int) -> Unit = {}
    ): File? = withContext(Dispatchers.IO) {
        val roll = dao.getRoll(rollId)
        if (roll == null) {
            Log.w(TAG, "找不到底片卷 $rollId")
            return@withContext null
        }

        onProgress(10)
        val photos = getSheetPhotos(rollId, config.columns * config.rows)

        // 依 frameNumber 對齊到格子；缺號會自然變成 null 空格。
        val byFrame = photos.associateBy { it.frameNumber }
        val frames = (1..(config.columns * config.rows)).map { frameNo ->
            val p = byFrame[frameNo]
            ContactSheetFrame(
                frameNumber = frameNo,
                sourcePath = resolveLocalPath(p?.processedAssetUri) ?: resolveLocalPath(p?.originalAssetUri),
                capturedAt = p?.captureTimestamp ?: 0L
            )
        }

        // 放 app 專屬外部目錄：cacheDir 隨時可能被系統清除，成片不能放那裡。
        val outDir = File(context.getExternalFilesDir("contact_sheets") ?: context.filesDir, rollId)
            .apply { mkdirs() }
        val outFile = File(outDir, "sheet_${System.currentTimeMillis()}.jpg")

        onProgress(30)
        val result = compositor.compose(
            frames = frames,
            config = config,
            sheetTitle = sheetTitle,
            filmLabel = filmLabel,
            outputFile = outFile
        )
        onProgress(95)

        val existing = dao.getContactSheet(sheetId)
        if (existing != null) {
            dao.updateContactSheet(
                existing.copy(
                    outputUri = if (result.success) result.toUri().toString() else null,
                    status = if (result.success) "exported" else "failed"
                )
            )
        }
        onProgress(100)
        if (result.success) result.file else null
    }

    private fun resolveLocalPath(uriString: String?): String? {
        if (uriString.isNullOrBlank()) return null
        return try {
            val uri = android.net.Uri.parse(uriString)
            when (uri.scheme) {
                null, "" -> uriString.takeIf { File(it).exists() }
                "file" -> uri.path?.takeIf { File(it).exists() }
                "content" -> materializeContentUri(uri)
                else -> null
            }
        } catch (e: Throwable) {
            Log.w(TAG, "解析素材路徑失敗: $uriString (${e.message})")
            null
        }
    }

    /**
     * MediaStore 的 content:// URI 不能直接交給 BitmapFactory。
     * 匯入一份到 app 專屬目錄，讓 Contact Sheet 合成器能用檔案 API 隨機存取
     * （縮圖解碼需要 inJustDecodeBounds 兩段式讀取，串流做不到）。
     */
    private fun materializeContentUri(uri: android.net.Uri): String? {
        val dir = File(context.filesDir, "sheet_sources").apply { mkdirs() }
        val name = "src_" + uri.toString().hashCode().toUInt().toString(16) + ".jpg"
        val dest = File(dir, name)
        if (dest.exists() && dest.length() > 0) return dest.absolutePath
        return try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                dest.outputStream().use { output -> input.copyTo(output) }
            }
            dest.takeIf { it.exists() && it.length() > 0 }?.absolutePath
        } catch (e: Throwable) {
            Log.w(TAG, "無法具現化 content URI: $uri (${e.message})")
            null
        }
    }
}
