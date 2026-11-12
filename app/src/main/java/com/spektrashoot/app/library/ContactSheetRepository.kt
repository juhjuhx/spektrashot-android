package com.spektrashoot.app.library

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.ceil
import kotlin.math.roundToInt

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

    /** 返回該卷的 ALL photos（不再截斷於 columns×rows）。R9.5 F-03 修復：之前 .take(columns×rows) 會丟失超出格數的照片，導致 Contact Sheet 不完整。 */
    suspend fun getSheetPhotos(rollId: String): List<PhotoEntity> =
        dao.getPhotosByRoll(rollId)

    /**
     * 合成並輸出 Contact Sheet（多頁：R9.5 F-03）。
     *
     * 取圖優先序：processedAssetUri（已顯影成片）→ originalAssetUri（原始檔）。
     * 兩者都沒有就畫成缺片格，讓使用者一眼看出哪一格沒拍到。
     *
     * 多頁：若照片數超過 columns×rows，自動分頁，每頁獨立輸出一張 JPG，
     * 並把 pageUris / pageStatuses / totalPages 寫入 ContactSheetEntity。
     *
     * @return 主輸出檔（第一頁）；失敗回 null（DB 狀態記為 failed，UI 可重試）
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
        val photos = getSheetPhotos(rollId) // F-03: 不再 .take(columns×rows)

        val slotsPerPage = config.columns * config.rows
        val totalPages = ceil(photos.size / slotsPerPage.toDouble()).roundToInt().coerceAtLeast(1)

        // F-03 multi-page：frames [1,3,5] on 2×2 → photos sorted by frameNumber,
        // page 1 = [1,2,3,4] (frame 5 missing → empty slot), page 2 = [5] + 3 empty slots.
        val byFrame = photos.associateBy { it.frameNumber }
        val allFrameNumbers = photos.map { it.frameNumber }.sorted()
        val allFrames = allFrameNumbers.map { frameNo: Int ->
            val p = byFrame[frameNo]
            ContactSheetFrame(
                frameNumber = frameNo,
                sourcePath = resolveLocalPath(p?.processedAssetUri) ?: resolveLocalPath(p?.originalAssetUri),
                capturedAt = p?.captureTimestamp ?: 0L
            )
        }

        val pageUris = mutableListOf<String?>()
        val pageStatuses = mutableListOf<String>()
        var firstSuccessFile: File? = null

        for (pageIndex in 0 until totalPages) {
            val from = pageIndex * slotsPerPage
            val until = if (from + slotsPerPage > allFrames.size) allFrames.size else from + slotsPerPage
            val pageFrames = allFrames.subList(from, until)

            // 每頁獨立輸出檔，避免單檔覆蓋
            val outDir = File(context.getExternalFilesDir("contact_sheets") ?: context.filesDir, rollId)
                .apply { mkdirs() }
            val outFile = File(outDir, "sheet_p${pageIndex + 1}_${System.currentTimeMillis()}.jpg")

            onProgress(30 + (pageIndex * 65 / totalPages))
            val result = compositor.compose(
                frames = pageFrames,
                config = config,
                sheetTitle = "$sheetTitle (p${pageIndex + 1}/$totalPages)",
                filmLabel = filmLabel,
                outputFile = outFile
            )

            if (result.success) {
                pageUris.add(result.toUri().toString())
                pageStatuses.add("exported")
                if (firstSuccessFile == null) firstSuccessFile = result.file
            } else {
                pageUris.add(null)
                pageStatuses.add("failed")
            }
        }

        onProgress(95)
        val existing = dao.getContactSheet(sheetId)
        if (existing != null) {
            dao.updateContactSheet(
                existing.copy(
                    outputUri = firstSuccessFile?.absolutePath,
                    status = if (pageStatuses.all { it == "exported" }) "exported" else "failed",
                    pageUris = pageUris.toJsonNullable(),
                    pageStatuses = pageStatuses.toJsonPlain(),
                    totalPages = if (totalPages > 1) totalPages else null
                )
            )
        }
        onProgress(100)
        return@withContext firstSuccessFile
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
     *
     * R9-30：這個目錄以前只增不減，每個不同 URI 留下一份副本直到 App 卸載。
     * 現在每次具現化後用 [ThumbnailCachePolicy] 計算有界淘汰計畫，刪除最舊的
     * 快取檔，讓總數 ≤ [ThumbnailCachePolicy.DEFAULT_MAX_ENTRIES] 且總位元組
     * ≤ [ThumbnailCachePolicy.DEFAULT_MAX_BYTES]。淘汰純屬快取管理，不影響
     * 原圖/成片（那些由 CaptureAssetPolicy 放在另一個持久化目錄）。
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
            val result = dest.takeIf { it.exists() && it.length() > 0 }?.absolutePath
            pruneThumbnailCache(dir)
            result
        } catch (e: Throwable) {
            Log.w(TAG, "無法具現化 content URI: $uri (${e.message})")
            null
        }
    }

    /** 依 [ThumbnailCachePolicy] 的確定性計畫刪除過舊/過大的快取副本。 */
    private fun pruneThumbnailCache(dir: File) {
        try {
            val files = dir.listFiles()?.filter { it.isFile } ?: return
            val entries = files.map { f ->
                object : ThumbnailCachePolicy.CacheEntry {
                    override val name: String = f.name
                    override val sizeBytes: Long = f.length()
                    override val lastModified: Long = f.lastModified()
                }
            }
            val deleteNames = ThumbnailCachePolicy.prunePlan(entries).delete.toSet()
            if (deleteNames.isEmpty()) return
            var deleted = 0
            files.forEach { f ->
                if (f.name in deleteNames && f.delete()) deleted++
            }
            if (deleted > 0) {
                Log.i(TAG, "pruneThumbnailCache: 釋放 $deleted 個舊縮圖來源檔")
            }
        } catch (e: Throwable) {
            // 快取清理失敗不應影響 Contact Sheet 合成；只記錄，不拋出。
            Log.w(TAG, "pruneThumbnailCache 失敗（略過）: ${e.message}")
        }
    }

    /** List<String?> → JSON array string（nullable element 記為 null）。 */
    private fun List<String?>.toJsonNullable(): String =
        "[" + joinToString(",") { if (it == null) "null" else "\"${it.replace("\"", "\\\"")}\"" } + "]"

    /** List<String> → JSON array string。 */
    private fun List<String>.toJsonPlain(): String =
        "[" + joinToString(",") { "\"${it.replace("\"", "\\\"")}\"" } + "]"
}
