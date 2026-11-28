package com.spektrashoot.app.library

import java.io.File

/**
 * R9.5-C1-S2 — process-death 後持久原圖與 Room 記錄的對帳政策（純 Kotlin，可 JVM 測）。
 *
 * 情境：DurableAssetStore.save() 已把原圖搬到永久目錄，但 App 在
 * AtomicFrameCommitter 的 Room transaction commit 前被 kill → 永久檔存在、
 * Room 沒有對應 PhotoEntity / RollFrameEntity 列 → 孤兒原檔。
 *
 * 硬性規則（使用者明確要求）：
 *  - **禁止直接刪除**找不到 Room row 的原圖；
 *  - 以 marker 標記（可恢復、可重新關聯、可匯出），不更動原檔位元組；
 *  - 對帳冪等；重複執行不重複標記；
 *  - 一旦 referencedPaths 補上該路徑（Room 補登完成），清除 marker（recoverable）。
 *
 * 真實的 Android 掃描由 [OrphanAssetReconciler] 呼叫本政策，並在
 * ViewModel init 觸發一次；這裡只做決策與檔案標記，不碰 Context / Room。
 */
object OrphanAssetPolicy {

    const val MARKER_SUBDIR = ".orphans"
    const val MARKER_EXT = ".orphan.json"

    data class OrphanEntry(
        val path: String,
        val sizeBytes: Long,
        val reason: String,
        val markerWritten: Boolean
    )

    data class Report(
        val orphans: List<OrphanEntry>,
        val clearedMarkers: Int = 0,
        val deleted: Int = 0 // 永遠為 0：本政策不刪除任何原圖
    )

    /**
     * F-21-05：Internal / External 兩個持久根目錄可能有**同名檔案**。
     * 舊版只用 `original.name` 當 marker 名，會讓兩個不同檔案共用一個
     * marker（第二個被誤判為「已標記」而略過）。這裡加入 absolutePath 的
     * 穩定雜湊，確保每個檔案有獨立 marker；同時保留原檔名方便人工辨識。
     */
    fun markerName(original: File): String {
        val pathHash = Integer.toHexString(original.absolutePath.hashCode())
        return original.name + "_" + pathHash + MARKER_EXT
    }

    /** 只把「真正的持久原圖」視為候選；排除暫存、partial、marker / metadata、子目錄。 */
    private fun isCandidate(file: File): Boolean {
        if (!file.isFile) return false
        val n = file.name
        if (n.endsWith(".partial")) return false
        if (n.endsWith(MARKER_EXT)) return false
        if (n.endsWith(PendingCapturePolicy.METADATA_EXT)) return false // B-05 metadata 不是原圖
        if (n.startsWith(".")) return false
        // B-05：Pending Capture 原圖（role="pending"）也必須是候選。
        return n.contains("_orig.") || n.contains("_pending.") ||
            n.endsWith(".dng") || n.endsWith(".jpg") ||
            n.endsWith(".jpeg") || n.endsWith(".png") || n.endsWith(".webp")
    }

    private fun markerContent(entry: OrphanEntry): String =
        "{" +
            "\"path\":${jsonString(entry.path)}," +
            "\"fileName\":${jsonString(File(entry.path).name)}," +
            "\"sizeBytes\":${entry.sizeBytes}," +
            "\"reason\":\"${entry.reason}\"," +
            "\"detectedAt\":${System.currentTimeMillis()}," +
            "\"action\":\"MARK_ONLY_NO_DELETE\"," +
            "\"recoverable\":true," +
            "\"reassociateable\":true," +
            "\"exportable\":true," +
            "\"recoveryHint\":\"RE_ASSOCIATE_TO_ROLL_OR_EXPORT;DO_NOT_DELETE\"" +
            "}"

    private fun jsonString(s: String): String =
        "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

    /**
     * 對帳一次。
     * @param persistentRoots 允許的持久根目錄（getExternalFilesDir(PICTURES)/SpektraShot/originals、
     *                        app filesDir/SpektraShot/originals），只掃描其直接檔案。
     * @param referencedPaths Room 中所有 PhotoEntity.originalAssetUri（已關聯）。
     * @param markerDir 標記存放目錄（位於持久根之下）。
     */
    fun reconcile(
        persistentRoots: List<File>,
        referencedPaths: Set<String>,
        markerDir: File
    ): Report {
        if (!markerDir.exists()) markerDir.mkdirs()
        val candidates = persistentRoots
            .filter { it.exists() && it.isDirectory }
            .flatMap { root -> (root.listFiles() ?: emptyArray()).filter { isCandidate(it) } }
            .distinctBy { it.absolutePath }

        val orphans = mutableListOf<OrphanEntry>()
        var cleared = 0

        for (file in candidates) {
            val marker = File(markerDir, markerName(file))
            val referenced = referencedPaths.contains(file.absolutePath)
            if (referenced) {
                // Room 補登完成 → 清除標記（可恢復、可重新關聯）。
                if (marker.exists()) {
                    marker.delete()
                    cleared++
                }
                continue
            }
            if (marker.exists()) continue // 冪等：已標記過，不重複寫
            val entry = OrphanEntry(
                path = file.absolutePath,
                sizeBytes = file.length(),
                reason = "NO_ROOM_ROW_AFTER_PROCESS_DEATH",
                markerWritten = false
            )
            val written = try {
                marker.writeText(markerContent(entry))
                true
            } catch (_: Throwable) {
                false
            }
            orphans.add(entry.copy(markerWritten = written))
        }

        return Report(orphans = orphans, clearedMarkers = cleared, deleted = 0)
    }
}
