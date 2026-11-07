package com.spektrashoot.app.library

import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * B-05 — Pending Capture 持久區政策（純 Kotlin，可 JVM 測）。
 *
 * 缺陷：CameraManager 把 JPEG 寫進 `cacheDir/camera_captures`。當 Frame Commit
 * 被拒（目標卷滿 / 封存 / 消失 / SQLite rollback）或 process death 時，原圖
 * 只剩可清除的 cache → 使用者永久失去這張照片。
 *
 * 修復：Frame Commit **之前**，先用既有 [DurableAssetStore] 把原圖搬到
 * `PENDING_SUBDIR`（持久根目錄之下，不覆寫既有檔），並寫一份 `.pending.json`
 * metadata（frozen capture context、原因、可認領/可匯出）。之後：
 *  - Frame Commit 成功 → 該持久檔直接成為 Photo 的 originalAssetUri；
 *  - Frame Commit 失敗 / process death → 檔案與 metadata 仍在持久區；
 *  - [OrphanAssetPolicy.reconcile] 會掃到 Pending Capture → 標記為可恢復孤兒；
 *  - **不自動改投其他底片卷、不自動刪除未關聯原圖**。
 *
 * 本物件只做「檔名/子目錄/metadata 內容」決策，不碰 Context / Room / JNI。
 */
object PendingCapturePolicy {

    /** 相對於持久根目錄（getExternalFilesDir(PICTURES) 或 filesDir）的子目錄。 */
    const val PENDING_SUBDIR = "SpektraShot/pending_captures"
    const val METADATA_EXT = ".pending.json"

    /**
     * C1-C：Pending Capture 持久化與中繼資料寫入的明確結果型別。
     *
     * 至少區分：
     *  - [DurableWithMetadata]：原圖已持久化且成功寫入 metadata（完整的 RECOVERABLE_PENDING）。
     *  - [DurableUnindexed]：原圖已持久化但 metadata 寫入失敗（DURABLE_UNINDEXED，
     *    不得回報為完整的 RECOVERABLE_PENDING，靠後續 Orphan Reconciler 重新發現）。
     *  - [DurableSaveFailed]：原圖持久化本身失敗（絕不得謊報已安全保存）。
     */
    sealed class PendingSaveResult {
        abstract val isSuccess: Boolean
        abstract val status: String

        data class DurableWithMetadata(
            val originalFile: File,
            val metadataFile: File,
            override val status: String = "RECOVERABLE_PENDING"
        ) : PendingSaveResult() {
            override val isSuccess: Boolean = true
        }

        data class DurableUnindexed(
            val originalFile: File,
            val failureReason: String,
            override val status: String = "DURABLE_UNINDEXED"
        ) : PendingSaveResult() {
            override val isSuccess: Boolean = false
        }

        data class DurableSaveFailed(
            val failureReason: String,
            override val status: String = "DURABLE_SAVE_FAILED"
        ) : PendingSaveResult() {
            override val isSuccess: Boolean = false
        }
    }

    fun metadataName(original: File): String = original.name + METADATA_EXT

    /**
     * C1-C：以 temp + flush + 驗證 + 安全發布（atomic rename）寫入 metadata。
     * 若目標檔案已存在，絕不直接覆寫既有恢復記錄。
     *
     * @return 寫入並驗證發布成功時回傳 File；若寫入或發布失敗回傳 null。
     */
    fun writeMetadataSafely(
        metadataFile: File,
        content: String
    ): File? {
        val expectedBytes = content.toByteArray(Charsets.UTF_8)

        val parent = metadataFile.parentFile ?: return null
        if (!parent.exists()) parent.mkdirs()

        val tempFile = File(parent, "${metadataFile.name}.tmp_${System.nanoTime()}")
        return try {
            FileOutputStream(tempFile).use { fos ->
                fos.write(expectedBytes)
                fos.flush()
                try {
                    fos.fd.sync()
                } catch (_: Throwable) {
                    // fd.sync 失敗：視為未確認狀態，清理 temp 並回傳 null
                    tempFile.delete()
                    return null
                }
            }
            // 驗證寫入完整性：長度必須與內容位元組完全一致
            if (!tempFile.exists() || tempFile.length() != expectedBytes.size.toLong()) {
                tempFile.delete()
                return null
            }
            // 安全發布（無覆寫）：Files.move 不使用 REPLACE_EXISTING，
            // 目標檔若已存在會拋出 FileAlreadyExistsException，絕不覆寫既有恢復記錄
            try {
                Files.move(tempFile.toPath(), metadataFile.toPath())
            } catch (e: java.nio.file.FileAlreadyExistsException) {
                // 目標檔案已存在，不覆寫；清理 temp 並回傳 null（最多一位發布者成功）
                tempFile.delete()
                return null
            }
            // 發布後驗證目標檔案確實存在且內容正確
            if (!metadataFile.exists() || metadataFile.length() != expectedBytes.size.toLong()) {
                // 發布失敗，嘗試清理殘留 temp
                tempFile.delete()
                null
            } else {
                metadataFile
            }
        } catch (_: Throwable) {
            if (tempFile.exists()) tempFile.delete()
            null
        }
    }

    /**
     * C1-C：可靠的 JSON 字串編碼，支援跳脫反斜線、引號、換行、控制字元、Unicode 及異常檔名。
     */
    fun escapeJson(s: String?): String {
        if (s == null) return "null"
        val sb = StringBuilder("\"")
        for (c in s) {
            when (c) {
                '\\' -> sb.append("\\\\")
                '"' -> sb.append("\\\"")
                '\b' -> sb.append("\\b")
                '\u000c' -> sb.append("\\f")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> {
                    if (c.code in 0x00..0x1F) {
                        sb.append(String.format(java.util.Locale.US, "\\u%04x", c.code))
                    } else {
                        sb.append(c)
                    }
                }
            }
        }
        sb.append("\"")
        return sb.toString()
    }

    /**
     * Metadata 內容：足夠讓使用者後續認領（re-associate）或匯出，
     * 且明確標記「不得刪除」。所有字串都做可靠的 JSON escaping。
     */
    fun metadata(
        originalPath: String,
        sizeBytes: Long,
        photoId: String,
        mode: String,
        rollId: String?,
        recipeSignature: String,
        cameraId: String?,
        lensId: String?,
        capturedAtMs: Long,
        reason: String
    ): String {
        val sb = StringBuilder("{")
        sb.append("\"kind\":\"PENDING_CAPTURE\",")
        sb.append("\"originalPath\":").append(escapeJson(originalPath)).append(',')
        sb.append("\"fileName\":").append(escapeJson(File(originalPath).name)).append(',')
        sb.append("\"sizeBytes\":").append(sizeBytes).append(',')
        sb.append("\"photoId\":").append(escapeJson(photoId)).append(',')
        sb.append("\"mode\":").append(escapeJson(mode)).append(',')
        sb.append("\"rollId\":").append(escapeJson(rollId)).append(',')
        sb.append("\"recipeSignature\":").append(escapeJson(recipeSignature)).append(',')
        sb.append("\"cameraId\":").append(escapeJson(cameraId)).append(',')
        sb.append("\"lensId\":").append(escapeJson(lensId)).append(',')
        sb.append("\"capturedAtMs\":").append(capturedAtMs).append(',')
        sb.append("\"reason\":").append(escapeJson(reason)).append(',')
        sb.append("\"action\":\"MARK_ONLY_NO_DELETE\",")
        sb.append("\"claimable\":true,")
        sb.append("\"reassociateable\":true,")
        sb.append("\"exportable\":true,")
        sb.append("\"recoveryHint\":\"CLAIM_TO_ROLL_OR_EXPORT;DO_NOT_DELETE\",")
        sb.append("\"detectedAt\":").append(System.currentTimeMillis())
        sb.append('}')
        return sb.toString()
    }

    private fun js(s: String): String = escapeJson(s)
}
