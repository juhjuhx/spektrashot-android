package com.spektrashoot.app.library

import android.content.Context
import android.os.Environment
import android.util.Log
import java.io.File

/**
 * R9.5-C1-S2 — process-death 後的孤兒原圖對帳（Android 端，純標記不刪除）。
 *
 * 由 ViewModel init 觸發一次（非同步、IO 執行緒）。掃描兩個合法持久根目錄
 * （getExternalFilesDir(PICTURES)/SpektraShot/originals 與
 * app filesDir/SpektraShot/originals），比對 Room 中所有 PhotoEntity 的
 * originalAssetUri / processedAssetUri；沒有任何 Room row 的持久原圖
 * 只會被 [OrphanAssetPolicy] 寫入 `.orphans/` 底下的 marker 檔
 * （檔名後綴由 [OrphanAssetPolicy.MARKER_EXT] 定義），
 * **絕不刪除、不更動原檔位元組**（使用者明確要求）。
 *
 * marker 內容含 path / size / reason / recoverable / reassociateable /
 * exportable，可供後續「補登 Room row」或「匯出」；一旦 referencedPaths
 * 補上該路徑，下一次對帳會清除 marker（可恢復）。
 *
 * 誠實邊界：本類別不做自動補登（那需要決定寫入哪一卷、哪一格，屬使用者
 * 決策）；只保證「不丟資料 + 可發現 + 可恢復」。自動補登屬後續切片。
 */
class OrphanAssetReconciler(
    private val context: Context,
    private val repository: FilmRollRepository
) {
    companion object {
        private const val TAG = "OrphanAssetReconciler"
    }

    private fun persistentRoots(): List<File> {
        val roots = mutableListOf<File>()
        context.getExternalFilesDir(Environment.DIRECTORY_PICTURES)?.let { pictures ->
            roots.add(File(pictures, CaptureAssetPolicy.ORIGINALS_SUBDIR))
            // B-05：Pending Capture 區也必須被對帳掃到（可認領 / 可匯出）。
            roots.add(File(pictures, PendingCapturePolicy.PENDING_SUBDIR))
        }
        roots.add(File(context.filesDir, CaptureAssetPolicy.ORIGINALS_SUBDIR))
        roots.add(File(context.filesDir, PendingCapturePolicy.PENDING_SUBDIR))
        return roots.distinctBy { it.absolutePath }
    }

    /** 掃描一次；回傳對帳報告（供 Log / 診斷 UI，不直接改 Room）。 */
    suspend fun reconcile(): OrphanAssetPolicy.Report {
        val roots = persistentRoots()
        val markerDir = File(
            roots.firstOrNull() ?: File(context.filesDir, CaptureAssetPolicy.ORIGINALS_SUBDIR),
            OrphanAssetPolicy.MARKER_SUBDIR
        )
        // B01a：DB 讀取失敗 → 不掃描、不寫 marker（由 gate 統一處理，JVM 可測）。
        val report = reconcileWithRoomGate(
            roots = roots,
            markerDir = markerDir,
            loadReferencedPaths = {
                val rolled = mutableListOf<PhotoEntity>()
                repository.getAllRolls().forEach { roll ->
                    rolled.addAll(repository.getPhotosByRoll(roll.rollId))
                }
                collectReferencedPaths(rolled, repository.getUnassignedPhotos())
            },
            onReadFailure = { e ->
                Log.e(TAG, "讀取 Room 參照失敗，本次跳過對帳（不刪任何檔、不寫 marker）: ${e.message}")
            }
        ) ?: return OrphanAssetPolicy.Report(emptyList())
        Log.i(
            TAG,
            "對帳完成：orphans=${report.orphans.size} clearedMarkers=${report.clearedMarkers} " +
                "deleted=${report.deleted}（deleted 必須永遠為 0）"
        )
        return report
    }
}

/** B01a：一個 PhotoEntity 已參照的所有持久路徑（原檔 / 成片 / 合法 companion）。 */
internal fun photoReferencedPaths(photo: PhotoEntity): List<String> = buildList {
    photo.originalAssetUri?.let(::add)
    photo.processedAssetUri?.let(::add)
    photo.companionJpegAssetUri?.let(::add)
}

/** B01a：分卷 + 未分卷照片的 referencedPaths（companion 也納入，避免被誤判孤兒）。 */
internal fun collectReferencedPaths(
    rolledPhotos: List<PhotoEntity>,
    unassignedPhotos: List<PhotoEntity>
): Set<String> = buildSet {
    rolledPhotos.forEach { addAll(photoReferencedPaths(it)) }
    unassignedPhotos.forEach { addAll(photoReferencedPaths(it)) }
}

/**
 * B01a：先讀 Room 參照，再跑 [OrphanAssetPolicy.reconcile]；讀取失敗回 null 且不掃描、
 * 不寫任何 marker（純函式，JVM 可用 lambda 注入 load / failure，不需 Room）。
 */
internal suspend fun reconcileWithRoomGate(
    roots: List<File>,
    markerDir: File,
    loadReferencedPaths: suspend () -> Set<String>,
    onReadFailure: (Throwable) -> Unit
): OrphanAssetPolicy.Report? {
    val referenced = try {
        loadReferencedPaths()
    } catch (e: Throwable) {
        onReadFailure(e)
        return null
    }
    return OrphanAssetPolicy.reconcile(roots, referenced, markerDir)
}
