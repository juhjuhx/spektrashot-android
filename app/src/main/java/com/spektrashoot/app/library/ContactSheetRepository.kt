package com.spektrashoot.app.library

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import java.io.File

fun encodePageList(values: List<String?>): String {
    val arr = JSONArray()
    values.forEach { arr.put(it) } // JSONArray.put(null) stores JSON null
    return arr.toString()
}

fun decodePageList(json: String?): List<String?> {
    if (json.isNullOrBlank()) return emptyList()
    val trimmed = json.trim()
    if (trimmed.startsWith("[") && trimmed.endsWith("]")) {
        // JSON 陣列格式（支援 null）
        return try {
            val arr = JSONArray(trimmed)
            (0 until arr.length()).map { i ->
                if (arr.isNull(i)) null else arr.getString(i)
            }
        } catch (e: JSONException) {
            // 損毀資料：回退為空清單，避免寫入損毀 JSON 導致整頁丟失
            emptyList()
        }
    }
    if (trimmed.startsWith("[") || trimmed.endsWith("]")) {
        // 形似 JSON 陣列但不完整：視為損毀，不嘗試逗號拆分
        return emptyList()
    }
    if (trimmed.contains(",")) {
        // 向下相容：舊版逗號串接格式（非 JSON，直接拆分）
        return trimmed.split(",").map { if (it.isNotBlank()) it else null }
    }
    // 沒有逗號、非 JSON 陣列：視為垃圾資料，回退空清單
    return emptyList()
}

/**
 * R8.2 Contact Sheet warehouse。
 *
 * 責任邊界：
 *  - 這一層只負責「資料怎麼來、輸出放到哪、DB 狀態怎麼記」。
 *  - 真正的像素排版在 [ContactSheetCompositor]（純 Bitmap 操作，可單獨測試）。
 *  - [ContactSheetSourcePolicy] 決定哪些照片要印、如何分頁（無 Android 依賴，可 JVM 測）。
 *  - 全程不碰 JNI / SpektraLab，避免排版操作意外觸發全光譜顯影。
 *
 * F-03 修正（2026-11-06 稽核 T-03）：舊版 `getSheetPhotos(rollId, limit)` 用
 * `.take(columns * rows)` 截斷照片，導致 36/72/12 格卷只能輸出部分照片。
 * 現在：
 *   1. `getSheetPhotos(rollId)` 回傳該卷**全部照片**，不再截斷；
 *   2. `exportContactSheet` 以 [ContactSheetSourcePolicy.planPages] 分頁，
 *    每頁輸出一個獨立檔案（sheet_1.jpg, sheet_2.jpg, …），避免單檔像素上限
 *    與多頁輸出需求。
 *   3. DB 只記錄第一張檔案的 outputUri 與其餘頁碼於 sheetName（或可擴充）。
 */
data class ContactSheetPageResult(
    val uri: String?,       // 輸出檔案絕對路徑；失敗頁面為 null
    val status: String,     // "exported" / "failed"
    val error: String?      // 成功頁面為 null；失敗頁面有錯誤訊息
)

internal data class ContactSheetPageMergeResult(
    val pageUris: List<String?>,
    val pageStatuses: List<String>,
    val pageErrors: List<String?>
)

internal fun mergePageResults(
    existingUris: List<String?>,
    existingStatuses: List<String>,
    existingErrors: List<String?>,
    incomingResults: List<ContactSheetPageResult>
): ContactSheetPageMergeResult {
    val maxSize = maxOf(existingUris.size, incomingResults.size)
    val mergedUris = mutableListOf<String?>()
    val mergedStatuses = mutableListOf<String>()
    val mergedErrors = mutableListOf<String?>()

    for (i in 0 until maxSize) {
        val existingUri = if (i < existingUris.size) existingUris[i] else null
        val existingStatus = if (i < existingStatuses.size) existingStatuses[i] else "pending"
        val existingError = if (i < existingErrors.size) existingErrors[i] else null
        val incoming = if (i < incomingResults.size) incomingResults[i] else null

        if (existingUri != null) {
            // 已成功頁面保留，不覆寫（原子：uri+status+error 全部保留）
            mergedUris.add(existingUri)
            mergedStatuses.add(existingStatus)
            mergedErrors.add(existingError)
        } else {
            // 失敗或缺頁：用本次結果原子替換
            if (incoming != null) {
                if (incoming.status == "exported") {
                    // 失敗→成功原子恢復：uri+status+error 一起替換，error 清為 null
                    mergedUris.add(incoming.uri)
                    mergedStatuses.add("exported")
                    mergedErrors.add(null)
                } else if (incoming.uri == null) {
                    // 同頁面仍失敗，且傳入 uri 為 null：更新錯誤訊息
                    mergedUris.add(null)
                    mergedStatuses.add("failed")
                    mergedErrors.add(incoming.error)
                } else {
                    // 傳入失敗頁面且 uri 不為 null：不可信，保留現狀
                    mergedUris.add(null)
                    mergedStatuses.add(existingStatus)
                    mergedErrors.add(existingError)
                }
            } else {
                // 沒有本次結果，保持現狀（失敗/缺）
                mergedUris.add(null)
                mergedStatuses.add(existingStatus)
                mergedErrors.add(existingError)
            }
        }
    }

    return ContactSheetPageMergeResult(
        pageUris = mergedUris,
        pageStatuses = mergedStatuses,
        pageErrors = mergedErrors
    )
}

class ContactSheetRepository(
    private val context: Context,
    private val database: FilmRollDatabase
) {

    companion object {
        private const val TAG = "SpektraContactSheetRepo"
    }

    private val dao = database.filmRollDao()
    private val compositor = ContactSheetCompositor(context)
    private val policy = ContactSheetSourcePolicy

    /** 取得單張 Contact Sheet 紀錄（Fix B：多頁頁面 URI 回復用）。 */
    suspend fun getContactSheet(sheetId: String): ContactSheetEntity? =
        dao.getContactSheet(sheetId)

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

    /**
     * 取得該卷全部照片，依 frameNumber ASC 排序。
     *
     * F-03 修正：舊版用 `limit = columns * rows` 做 `.take(limit)` 截斷，
     * 導致超過版面格數的照片永遠不會出現在接觸印相上。本方法不再截斷，
     * 資料量由實際照片決定，由 [ContactSheetSourcePolicy.planPages] 負責分頁。
     */
    suspend fun getSheetPhotos(rollId: String): List<PhotoEntity> =
        policy.selectPhotos(dao.getPhotosByRoll(rollId))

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
    ): ContactSheetExportResult = withContext(Dispatchers.IO) {
        val roll = dao.getRoll(rollId)
        if (roll == null) {
            Log.w(TAG, "找不到底片卷 $rollId")
            return@withContext ContactSheetExportResult(
                success = false,
                pageUris = emptyList(),
                pageStatuses = emptyList(),
                pageErrors = emptyList(),
                pageCount = 0,
                totalPages = 0,
                overallStatus = "failed",
                reason = "ROLL_NOT_FOUND"
            )
        }

        onProgress(10)
        // F-03 修正：不再以 columns * rows 截斷，而是取全部照片並以 policy 分頁。
        val allPhotos = policy.selectPhotos(dao.getPhotosByRoll(rollId))
        val layout = ContactSheetSourcePolicy.Layout(config.columns, config.rows)
        val pages = policy.planPages(allPhotos, layout)

        val outDir = File(context.getExternalFilesDir("contact_sheets") ?: context.filesDir, rollId)
            .apply { mkdirs() }

        // R97-02 C3: Read existing state BEFORE compositing to avoid duplicate output.
        val existing = dao.getContactSheet(sheetId)
        val existingUris = if (existing != null) existing.pageUris.splitToListOrEmptyIfNull() else emptyList()
        val existingStatuses = if (existing != null) existing.pageStatuses.splitToListOrEmptyIfNull() else emptyList()
        val existingErrors = if (existing != null) existing.pageErrors.splitToListOrEmptyIfNull() else emptyList()

        val pageUris = mutableListOf<String?>()   // nullable per page: index aligned
        val pageStatuses = mutableListOf<String>() // one entry per page, always aligned
        val pageErrors = mutableListOf<String?>()  // nullable per page
        var anySuccess = false
        var allSuccess = true
        var pageIndex = 0

        for (page in pages) {
            pageIndex++
            val existingIndex = pageIndex - 1

            // C3: Reuse existing successful page if the file is still there and usable.
            // R97-C05: 狀態一律記 exported —— 舊版直接沿用資料庫裡的 status，
            // 若那筆是 failed 卻有 URI，就會出現「狀態 failed 但計入成功」的矛盾。
            // R97-OCR-02 / F1：重用條件不能再只看「存在且非空」。斷電、滿盤或
            // process 被殺會留下檔頭正確但內容截斷的頁面；那時舊條件成立，
            // 頁面被記為 exported 並永久跳過重試，使用者每次重開都拿到同一張
            // 殘缺頁面 —— 與 R97-P1-02 修掉的成片缺陷是同一類，只是發生在
            // Contact Sheet 這條路徑上。改由 ContactSheetPageReusePolicy 判定，
            // 它會讀檔頭與尾端視窗確認是完整 JPEG。
            if (existingIndex < existingUris.size && existingUris[existingIndex] != null) {
                val existingFile = File(existingUris[existingIndex]!!)
                if (ContactSheetPageReusePolicy.isReusablePage(existingFile)) {
                    pageUris.add(existingUris[existingIndex])
                    pageStatuses.add("exported")
                    pageErrors.add(null)
                    anySuccess = true
                    onProgress(30 + (pageIndex * 60 / pages.size).coerceAtMost(90))
                    continue
                }
            }

            val frames = page.slots.mapIndexed { idx, slot ->
                // R97-OCR-02 / F2：舊版是 `processedAssetUri ?: originalAssetUri`，
                // 未顯影的幀會拿原圖頂替 —— JPEG 原圖看起來像「沒有底片模擬的成片」，
                // DNG 原圖則解碼失敗變成空格，看起來像「這格沒拍到」。
                // 兩種都與事實不符。Contact Sheet 是整卷的成品目錄，只放成片；
                // 沒有成片就畫成缺片。判定沿用匯出那邊的權威定義。
                val sourcePath = resolveLocalPath(
                    ContactSheetSourceSelection.sourceUriFor(
                        slot.photo?.renderStatus,
                        slot.photo?.processedAssetUri
                    )
                )
                ContactSheetFrame(
                    frameNumber = slot.expectedFrameNumber,
                    sourcePath = sourcePath,
                    capturedAt = slot.photo?.captureTimestamp ?: 0L
                )
            }

            // R97-C05: 確定性檔名 —— 重試落在同一路徑，不再每次產生孤兒檔。
            val outFile = File(outDir, ContactSheetOutputNaming.pageFileName(rollId, pageIndex))
            onProgress(30 + (pageIndex * 60 / pages.size).coerceAtMost(90))
            val result = compositor.compose(
                frames = frames,
                config = config,
                sheetTitle = sheetTitle,
                filmLabel = filmLabel,
                outputFile = outFile
            )
            if (result.success) {
                pageUris.add(outFile.absolutePath)
                pageStatuses.add("exported")
                pageErrors.add(null)
                anySuccess = true
            } else {
                pageUris.add(null)
                pageStatuses.add("failed")
                pageErrors.add("ENCODE_FAILED")
                allSuccess = false
            }
        }

        // C1: Calculate overallStatus from actual results (independent of existing != null).
        val overallStatus = recalcOverallStatus(pageStatuses, pageErrors)

        if (existing != null) {
            // Retry protection (R97-01): URI+status+error 原子性更新。
            // 避免頁面出現「URI=/a/p2.jpg 但 status=failed、error=ENCODE_FAILED」這類不一致狀態。
            val incomingResults = pageUris.indices.map { i ->
                ContactSheetPageResult(
                    uri = pageUris[i],
                    status = pageStatuses[i],
                    error = pageErrors[i]
                )
            }
            val merged = mergePageResults(existingUris, existingStatuses.map { it ?: "pending" }, existingErrors, incomingResults)

            // C2: Return merged results so UI Result == Room Stored State.
            dao.updateContactSheet(
                existing.copy(
                    outputUri = merged.pageUris.filterNotNull().lastOrNull(),
                    pageUris = if (merged.pageUris.all { it == null }) null else encodePageList(merged.pageUris),
                    pageStatuses = encodePageList(merged.pageStatuses),
                    pageErrors = if (merged.pageErrors.all { it == null }) null else encodePageList(merged.pageErrors),
                    totalPages = pages.size,
                    status = recalcOverallStatus(merged.pageStatuses, merged.pageErrors)
                )
            )
            onProgress(100)
            // R97-P1-01：回傳結果必須由**同一份最終狀態**推導。
            // 舊版把合併後的狀態寫進 Room，卻用本輪的 allSuccess/anySuccess 決定
            // success/reason，於是「本輪全成功 + 舊頁仍失敗」會回報 success=true
            // 而 overallStatus="partial"，UI 與 Room 直接矛盾。
            return@withContext deriveExportResult(
                pageUris = merged.pageUris,
                pageStatuses = merged.pageStatuses,
                pageErrors = merged.pageErrors,
                totalPages = pages.size
            )
        } else {
            dao.insertContactSheet(
                ContactSheetEntity(
                    sheetId = sheetId,
                    rollId = rollId,
                    sheetName = config.sheetName,
                    columns = config.columns,
                    rows = config.rows,
                    thumbnailSizePx = config.thumbnailSizePx,
                    outputUri = pageUris.filterNotNull().lastOrNull(),
                    createdAt = System.currentTimeMillis(),
                    status = overallStatus ?: "failed",
                    pageUris = if (pageUris.all { it == null }) null else encodePageList(pageUris),
                    pageStatuses = encodePageList(pageStatuses),
                    pageErrors = if (pageErrors.all { it == null }) null else encodePageList(pageErrors),
                    totalPages = pages.size
                )
            )
        }
        onProgress(100)
        // R97-P1-01：與重試分支走同一條推導路徑，避免兩份語意分岔。
        deriveExportResult(
            pageUris = pageUris,
            pageStatuses = pageStatuses,
            pageErrors = pageErrors,
            totalPages = pages.size
        )
    }

    /** Contact Sheet 輸出結果：每頁 URI（nullable）與狀態，供 UI 分頁瀏覽與重開。 */
    data class ContactSheetExportResult(
        val success: Boolean,              // 所有頁面是否都成功
        val pageUris: List<String?>,       // 各頁輸出檔案絕對路徑；失敗頁面為 null（index 對齊）
        val pageStatuses: List<String>,    // 各頁狀態：exported / failed（index 對齊）
        val pageErrors: List<String?>,     // 各頁錯誤訊息；成功頁面為 null（index 對齊）
        val pageCount: Int,                // 實際輸出頁數
        val totalPages: Int,               // 規劃總頁數
        val overallStatus: String,         // exported / partial / failed
        val reason: String? = null
    )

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

    /** Room ColumnInfo 字符串可能舊格式（逗號串接）或新格式（JSON 陣列，支援 null）→ 轉成 List。 */
    private fun String?.splitToListOrEmptyIfNull(): List<String?> = decodePageList(this)

    /** 舊版逗號串接清單轉 List（保留向下相容，不再用於 JSON 編解碼）。 */
    private fun String?.splitToStringListOrEmpty(): List<String> {
        val nullable = decodePageList(this)
        return nullable.filterNotNull()
    }
}

/** 頁面級合併（retry/restart 保護）：以 pageIndex 對齊合併結果。
 *
 * 保護規則：
 *  1. 已成功導出的頁面（existing URI 不為 null）保留，不被覆寫。
 *  2. 失敗頁面（existing URI 為 null 或狀態 "failed"）用本次結果填補。
 *  3. 缺頁（existing 清單較短）用本次頁面填充。
 *  4. 合併後重新計算 overallStatus。
 */
internal fun <T : Any?> mergeByPageIndex(
    existing: List<T?>,
    incoming: List<T?>,
    onMerged: (List<T?>) -> Unit
): List<T?> {
    val maxSize = maxOf(existing.size, incoming.size)
    val result = mutableListOf<T?>()
    for (i in 0 until maxSize) {
        val existingVal = if (i < existing.size) existing[i] else null
        val incomingVal = if (i < incoming.size) incoming[i] else null
        // 已成功頁面保留，不覆寫；否則用新結果
        result.add(if (existingVal != null) existingVal else incomingVal)
    }
    onMerged(result)
    return result
}

/** Recalculate overall status after merge: exported if all pages success, partial if any, failed otherwise. */
/**
 * R97-P1-01 — 由最終頁面狀態推導匯出結果（唯一真相來源）。
 *
 * 缺陷背景：重試分支把**合併後**的 pageUris/pageStatuses/pageErrors 寫進 Room，
 * 卻用**本輪**的 allSuccess/anySuccess 決定回傳的 success 與 reason。兩個來源
 * 不同，UI 顯示與 Room 儲存就會分歧。
 *
 * 現在 success / reason / overallStatus / pageCount / totalPages 全部由同一份
 * 正規化後的頁面狀態推導，呼叫端不得自行組合。
 *
 * 正規化規則：
 *  1. 三個清單對齊到 statuses 的長度；缺的 URI 補 null、缺的錯誤補 null。
 *  2. `status == "exported"` 但 URI 為 null 是矛盾狀態（UI 無法開啟該頁），
 *     降級為 failed 並補上原因。寧可讓使用者重試，也不回報無法使用的成功。
 */
internal fun deriveExportResult(
    pageUris: List<String?>,
    pageStatuses: List<String>,
    pageErrors: List<String?>,
    totalPages: Int
): ContactSheetRepository.ContactSheetExportResult {
    val count = pageStatuses.size

    val normalisedUris = (0 until count).map { i -> pageUris.getOrNull(i) }
    val normalisedErrors = (0 until count).map { i -> pageErrors.getOrNull(i) }
    val normalisedStatuses = (0 until count).map { i ->
        val status = pageStatuses[i]
        val uri = normalisedUris[i]
        if (status == "exported" && uri.isNullOrBlank()) "failed" else status
    }
    val fixedErrors = (0 until count).map { i ->
        if (normalisedStatuses[i] == "failed" && normalisedErrors[i] == null) {
            if (pageStatuses[i] == "exported") "MISSING_OUTPUT_URI" else "UNKNOWN_FAILURE"
        } else {
            normalisedErrors[i]
        }
    }

    val overallStatus = recalcOverallStatus(normalisedStatuses, fixedErrors)
    val success = overallStatus == "exported"

    val reason = when {
        success -> null
        normalisedStatuses.isEmpty() -> "NO_PAGES"
        overallStatus == "partial" -> "PARTIAL_FAILURE"
        else -> "ALL_FAILED"
    }

    return ContactSheetRepository.ContactSheetExportResult(
        success = success,
        pageUris = normalisedUris,
        pageStatuses = normalisedStatuses,
        pageErrors = fixedErrors,
        pageCount = count,
        totalPages = totalPages,
        overallStatus = overallStatus,
        reason = reason
    )
}

internal fun recalcOverallStatus(statuses: List<String?>, errors: List<String?>): String {
    val nonNullStatuses = statuses.filterNotNull()
    if (nonNullStatuses.isEmpty()) return "empty"
    val allSuccess = nonNullStatuses.all { it == "exported" }
    val anySuccess = nonNullStatuses.any { it == "exported" }
    return when {
        allSuccess -> "exported"
        anySuccess -> "partial"
        else -> "failed"
    }
}
