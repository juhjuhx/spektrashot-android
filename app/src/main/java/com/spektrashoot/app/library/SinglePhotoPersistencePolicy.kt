package com.spektrashoot.app.library

/**
 * B-2 #107 — 單張直出成片持久化政策（純 Kotlin，可 JVM 測）。
 *
 * 單張照片在 Room 的列是 rollId = null、frameNumber = 0；成片成功後必須
 * 用 photoId 精準回寫 processedAssetUri / renderStatus，重啟後才讀得回，
 * 且兩張照片互不覆蓋。失敗、取消、過期回呼都不得寫入成功狀態。
 */
object SinglePhotoPersistencePolicy {

    const val RAW_ONLY_STATUS = "raw_only"

    /** 模擬 photos 列的最小必要欄位；original 永遠不可被回寫改動。 */
    data class Row(
        val photoId: String,
        val rollId: String?,
        val originalAssetUri: String?,
        val processedAssetUri: String?,
        val renderStatus: String,
        val frameNumber: Int = 0
    )

    /**
     * 只有成功且持久路徑非空、且回呼仍屬於現行請求時才可提交 Room。
     * 失敗（success=false）、取消（tokenAccepted=false）、空路徑一律拒絕。
     */
    fun canCommit(success: Boolean, durablePath: String?, tokenAccepted: Boolean): Boolean =
        success && tokenAccepted && !durablePath.isNullOrBlank()

    /** 成片成功時的 renderStatus；依實際引擎層級區分完整光譜與 FAST 降級。 */
    fun successRenderStatus(
        spectralRequested: Boolean,
        actuallySpectralFull: Boolean
    ): String = DevelopmentStatusPolicy.frameRenderStatus(
        success = true,
        spectralRequested = spectralRequested,
        actuallySpectralFull = actuallySpectralFull
    )

    /**
     * 單列轉移：只接受單張列（rollId == null）與終態已顯影狀態，
     * 且回傳的新列保留原圖與其他欄位，只更新 processedAssetUri / renderStatus。
     */
    fun commitRow(current: Row, processedPath: String, status: String): Row? {
        if (current.photoId.isBlank()) return null
        if (current.rollId != null || current.frameNumber != 0) return null
        if (processedPath.isBlank()) return null
        if (!DevelopmentStatusPolicy.isTerminalDeveloped(status)) return null
        return current.copy(processedAssetUri = processedPath, renderStatus = status)
    }

    /**
     * 在給定的列集合上按 photoId 提交，回傳新集合（null = 拒絕）。
     * 不存在的 id 回 null，其他列原樣保留 → 兩張照片互不干擾。
     */
    fun commit(
        rows: Map<String, Row>,
        photoId: String,
        processedPath: String,
        status: String
    ): Map<String, Row>? {
        val current = rows[photoId] ?: return null
        val next = commitRow(current, processedPath, status) ?: return null
        return rows + (photoId to next)
    }

    /** 重啟後讀回的驗證：列必須是終態且指向非空持久成片；原圖仍在。 */
    fun readBack(row: Row?): Row? {
        if (row == null) return null
        if (!DevelopmentStatusPolicy.isTerminalDeveloped(row.renderStatus)) return null
        if (row.processedAssetUri.isNullOrBlank()) return null
        if (row.originalAssetUri.isNullOrBlank()) return null
        return row
    }

    /**
     * H2：匯入／切換照片後，舊的暗房卷格 ref 只可用於同一個 photoId；
     * 不符就丟棄，避免存回上一張卷格。
     */
    fun frameRefForPhoto(ref: FrameDarkroomPolicy.FrameRef?, photoId: String): FrameDarkroomPolicy.FrameRef? {
        if (ref == null || photoId.isBlank()) return null
        return ref.takeIf { it.photoId == photoId }
    }

    /**
     * M3：成功提交新成片後可安全刪除的舊持久成片。
     * 必須在持久根內、不是新成片本身、也不是原圖；任何不確定就保留（false）。
     */
    fun shouldDeleteOldProcessed(
        oldPath: String?,
        newPath: String,
        originalPath: String?,
        persistentRoots: List<String>
    ): Boolean {
        if (oldPath.isNullOrBlank()) return false
        if (oldPath == newPath) return false
        if (originalPath != null && oldPath == originalPath) return false
        val oldCanonical = runCatching { java.io.File(oldPath).canonicalPath }.getOrNull() ?: return false
        val newCanonical = runCatching { java.io.File(newPath).canonicalPath }.getOrNull() ?: return false
        if (oldCanonical == newCanonical) return false
        if (originalPath != null) {
            val originalCanonical = runCatching { java.io.File(originalPath).canonicalPath }.getOrNull()
            if (originalCanonical != null && oldCanonical == originalCanonical) return false
        }
        val root = persistentRoots.filter { it.isNotBlank() }.mapNotNull { rootPath ->
            runCatching { java.io.File(rootPath).canonicalPath }.getOrNull()
        }
        return root.any { r -> oldCanonical == r || oldCanonical.startsWith(r + java.io.File.separator) }
    }
}
