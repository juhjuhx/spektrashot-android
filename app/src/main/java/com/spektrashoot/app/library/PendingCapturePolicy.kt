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
     * C1-C：以完整暫存檔寫入 + 完整驗證 + 原子 no-clobber 發布寫入 metadata。
     * 若目標檔案已存在，絕不直接覆寫既有恢復記錄。
     *
     * @return 寫入並驗證發布成功時回傳 File；若寫入或發布失敗回傳 null。
     */
    @Volatile
    internal var linkOverrideForTesting: ((File, File) -> Boolean)? = null

    @Volatile
    internal var faultInjectionBeforePublish: (() -> Unit)? = null

    @Volatile
    internal var faultInjectionDuringWrite: (() -> Unit)? = null

    /**
     * 驗證中繼資料檔案是否完整有效（絕不將 0-byte、半成品或損毀 JSON 視為合法記錄）。
     */
    fun isValidMetadataFile(metadataFile: File): Boolean {
        if (!metadataFile.exists() || !metadataFile.isFile) return false
        val len = metadataFile.length()
        if (len <= 0L || len > 10 * 1024 * 1024) return false
        val text = try {
            metadataFile.readText(Charsets.UTF_8)
        } catch (_: Throwable) {
            return false
        }
        if (text.isBlank()) return false
        return text.contains("\"kind\":\"PENDING_CAPTURE\"") &&
            text.contains("\"photoId\":") &&
            text.trimEnd().endsWith("}")
    }

    /**
     * 安全讀取有效中繼資料內容；若為半成品或無效記錄則回傳 null。
     */
    fun readMetadataSafely(metadataFile: File): String? {
        if (!isValidMetadataFile(metadataFile)) return null
        return try {
            metadataFile.readText(Charsets.UTF_8)
        } catch (_: Throwable) {
            null
        }
    }

    fun writeMetadataSafely(
        metadataFile: File,
        content: String
    ): File? {
        val expectedBytes = content.toByteArray(Charsets.UTF_8)

        val parent = metadataFile.parentFile ?: return null
        if (!parent.exists()) parent.mkdirs()

        // 快速防護：若目標已存在，嚴格遵守 no-clobber，絕不覆寫
        if (metadataFile.exists()) {
            return null
        }

        // 1. 寫入同目錄下的獨立暫存檔（保證相同檔案系統）
        val tempFile = File(parent, "${metadataFile.name}.tmp_${System.nanoTime()}_${java.util.UUID.randomUUID()}")

        return try {
            FileOutputStream(tempFile).use { fos ->
                fos.write(expectedBytes)
                fos.flush()
                faultInjectionDuringWrite?.invoke()
                fos.fd.sync()
            }

            // 2. 寫入驗證：位元組長度與內容必須與預期完全一致
            if (tempFile.length() != expectedBytes.size.toLong() ||
                !tempFile.readBytes().contentEquals(expectedBytes)
            ) {
                tempFile.delete()
                return null
            }

            faultInjectionBeforePublish?.invoke()

            // 3. 原子 no-clobber 發布
            val published = publishAtomicNoClobber(tempFile, metadataFile)
            if (published) {
                syncDirectory(parent)
                metadataFile
            } else {
                tempFile.delete()
                null
            }
        } catch (_: Throwable) {
            tempFile.delete()
            null
        }
    }

    /**
     * 執行原子且 no-clobber 的發布操作。
     */
    internal fun publishAtomicNoClobber(tempFile: File, targetFile: File): Boolean {
        // 測試掛鉤優先
        linkOverrideForTesting?.let { override ->
            return override(tempFile, targetFile)
        }

        // 優先嘗試 Android Os.link()（相同檔案系統硬連結 + EEXIST 邊界）
        val linkOutcome = tryOsLink(tempFile, targetFile)
        when (linkOutcome) {
            LinkOutcome.SUCCESS -> {
                tempFile.delete()
                return true
            }
            LinkOutcome.ALREADY_EXISTS -> {
                tempFile.delete()
                return false
            }
            LinkOutcome.NOT_SUPPORTED -> {
                // 不支援 hard link 時（如 FAT/exFAT/部分 FUSE 或 JVM 環境），走安全備援路徑
                return fallbackPublishNoClobber(tempFile, targetFile)
            }
        }
    }

    internal enum class LinkOutcome {
        SUCCESS,
        ALREADY_EXISTS,
        NOT_SUPPORTED
    }

    private fun tryOsLink(tempFile: File, targetFile: File): LinkOutcome {
        return try {
            val osClass = Class.forName("android.system.Os")
            val linkMethod = osClass.getMethod("link", String::class.java, String::class.java)
            linkMethod.invoke(null, tempFile.absolutePath, targetFile.absolutePath)
            LinkOutcome.SUCCESS
        } catch (e: java.lang.reflect.InvocationTargetException) {
            val cause = e.cause
            if (cause != null && cause.javaClass.name == "android.system.ErrnoException") {
                try {
                    val errnoField = cause.javaClass.getField("errno")
                    val errno = errnoField.getInt(cause)
                    val osConstantsClass = Class.forName("android.system.OsConstants")
                    val eexist = osConstantsClass.getField("EEXIST").getInt(null)
                    if (errno == eexist) {
                        return LinkOutcome.ALREADY_EXISTS
                    }
                } catch (_: Throwable) {}
            }
            LinkOutcome.NOT_SUPPORTED
        } catch (_: Throwable) {
            LinkOutcome.NOT_SUPPORTED
        }
    }

    private fun fallbackPublishNoClobber(tempFile: File, targetFile: File): Boolean {
        // 備援：以 createNewFile() 原子取得獨佔所有權，失敗代表已存在
        if (!targetFile.createNewFile()) {
            return false
        }

        return try {
            Files.move(
                tempFile.toPath(),
                targetFile.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE
            )
            true
        } catch (_: Throwable) {
            try {
                if (tempFile.renameTo(targetFile)) {
                    true
                } else {
                    if (targetFile.length() == 0L) targetFile.delete()
                    false
                }
            } catch (_: Throwable) {
                if (targetFile.length() == 0L) targetFile.delete()
                false
            }
        }
    }

    private fun syncDirectory(dir: File) {
        try {
            val osClass = Class.forName("android.system.Os")
            val osConstantsClass = Class.forName("android.system.OsConstants")
            val oRdOnly = osConstantsClass.getField("O_RDONLY").getInt(null)
            val openMethod = osClass.getMethod("open", String::class.java, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
            val fsyncMethod = osClass.getMethod("fsync", java.io.FileDescriptor::class.java)
            val closeMethod = osClass.getMethod("close", java.io.FileDescriptor::class.java)

            val fd = openMethod.invoke(null, dir.absolutePath, oRdOnly, 0) as java.io.FileDescriptor
            try {
                fsyncMethod.invoke(null, fd)
            } finally {
                closeMethod.invoke(null, fd)
            }
        } catch (_: Throwable) {}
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
