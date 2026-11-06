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
        val referenced = try {
            val paths = mutableSetOf<String>()
            // F-21-05：分卷 Photo。
            repository.getAllRolls().forEach { roll ->
                repository.getPhotosByRoll(roll.rollId).forEach { photo ->
                    photo.originalAssetUri?.let { paths.add(it) }
                    photo.processedAssetUri?.let { paths.add(it) }
                }
            }
            // F-21-05：未分卷 Photo（rollId IS NULL）也必須視為已參照，
            // 否則會被誤判成孤兒。「單張拍攝」的永久原圖就屬这一类。
            repository.getUnassignedPhotos().forEach { photo ->
                photo.originalAssetUri?.let { paths.add(it) }
                photo.processedAssetUri?.let { paths.add(it) }
            }
            paths
        } catch (e: Throwable) {
            // F-21-05：Room 查詢不完整/失敗 → 直接跳過對帳。
            // 政策本身只標記不刪除，但「用不完整的 referencedPaths 去跑」
            // 仍會產生誤導性 marker，所以這裡選擇不跑，絕不做破壞性清理。
            Log.e(TAG, "讀取 Room 參照失敗，本次跳過對帳（不刪任何檔、不寫 marker）: ${e.message}")
            return OrphanAssetPolicy.Report(emptyList())
        }
        val markerDir = File(
            roots.firstOrNull() ?: File(context.filesDir, CaptureAssetPolicy.ORIGINALS_SUBDIR),
            OrphanAssetPolicy.MARKER_SUBDIR
        )
        val report = OrphanAssetPolicy.reconcile(
            persistentRoots = roots,
            referencedPaths = referenced,
            markerDir = markerDir
        )
        Log.i(
            TAG,
            "對帳完成：orphans=${report.orphans.size} clearedMarkers=${report.clearedMarkers} " +
                "deleted=${report.deleted}（deleted 必須永遠為 0）"
        )
        return report
    }
}
