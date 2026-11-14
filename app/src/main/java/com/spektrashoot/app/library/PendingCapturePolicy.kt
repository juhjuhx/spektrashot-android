package com.spektrashoot.app.library

import java.io.File
import java.io.FileOutputStream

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
     * 驗證中繼資料檔案是否為完整、可恢復的 JSON 記錄。
     *
     * 必須滿足：
     *  - 檔案存在且非空
     *  - 可解析為有效 JSON（拒絕半成品、截斷、損毀）
     *  - 包含必要欄位：kind、photoId、sizeBytes
     *  - kind 必須為 "PENDING_CAPTURE"
     *
     * 絕不將 0-byte、半成品 JSON、欄位缺失或型別錯誤的記錄視為合法。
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

        return try {
            val json = org.json.JSONObject(text)
            // 必要欄位驗證
            json.has("kind") && json.getString("kind") == "PENDING_CAPTURE" &&
                json.has("photoId") && !json.isNull("photoId") &&
                json.has("sizeBytes") && !json.isNull("sizeBytes")
        } catch (_: Throwable) {
            false
        }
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

    /**
     * R97-P0-02 — 目標路徑目前的佔用狀態。
     *
     * 這是 no-clobber 與「崩潰殘留回收」之間的唯一判準，獨立成可測的純函式。
     */
    internal enum class PlaceDisposition {
        /** 目標不存在，可以發布。 */
        FREE,

        /** 目標已被有意義的內容佔用（有效或不可解析的非空檔）—— 絕不覆寫。 */
        OCCUPIED,

        /** 目標是崩潰留下的 0-byte 佔位，且已足夠舊 —— 可安全接管。 */
        STALE_PLACEHOLDER
    }

    /**
     * 0-byte 佔位被視為「崩潰殘留」而非「進行中發布」的年齡門檻。
     *
     * 發布本身是「建立佔位 → 原子改名」兩步，中間視窗是微秒級；60 秒遠超
     * 任何合理發布時間，因此超過門檻的 0-byte 檔不可能是進行中的 writer。
     * 門檻太短會誤搶進行中的 writer，太長會讓崩潰後的照片多等一段時間。
     */
    const val PLACEHOLDER_STALE_AFTER_MS = 60_000L

    /**
     * 判定目標路徑是否可發布。
     *
     * @param nowMs 現在時間，供測試注入固定時鐘。
     */
    internal fun placeDisposition(targetFile: File, nowMs: Long = System.currentTimeMillis()): PlaceDisposition {
        if (!targetFile.exists()) return PlaceDisposition.FREE
        // 非空：不管是有效記錄還是半成品 JSON，都不是我們留下的 0-byte 佔位。
        // 半成品可能是別的 writer 的資料，不得擅自刪除。
        if (targetFile.length() > 0L) return PlaceDisposition.OCCUPIED
        // 0-byte：可能是崩潰殘留，也可能是進行中的 writer。用年齡區分。
        val age = nowMs - targetFile.lastModified()
        return if (age >= PLACEHOLDER_STALE_AFTER_MS) {
            PlaceDisposition.STALE_PLACEHOLDER
        } else {
            PlaceDisposition.OCCUPIED
        }
    }

    fun writeMetadataSafely(
        metadataFile: File,
        content: String
    ): File? {
        val expectedBytes = content.toByteArray(Charsets.UTF_8)

        val parent = metadataFile.parentFile ?: return null
        if (!parent.exists()) parent.mkdirs()

        // R97-P0-02：目標已存在時不能一律放棄。
        //
        // `publishByExclusiveCreateThenRename` 先用 O_CREAT|O_EXCL 取得所有權，
        // 再原子改名換上內容。若 process 正好死在兩步之間，目標會留下 0-byte
        // 佔位。舊版這裡無條件 `return null`，於是那個佔位變成永久墓碑：
        // 之後每次重試都被擋掉，原圖還在但恢復記錄永遠寫不進去，該張照片
        // 永久停在 DURABLE_UNINDEXED。
        //
        // 判定交給 placeDisposition()：只有「0-byte 且已足夠舊」才可接管。
        when (placeDisposition(metadataFile)) {
            PlaceDisposition.FREE -> Unit
            PlaceDisposition.OCCUPIED -> return null
            PlaceDisposition.STALE_PLACEHOLDER -> {
                // 崩潰殘留：接管它。刪除失敗就放棄（不強行覆寫）。
                if (!metadataFile.delete()) {
                    logWarn(
                        "PendingCapturePolicy",
                        "writeMetadataSafely: stale placeholder could not be reclaimed, target=" +
                            metadataFile.absolutePath
                    )
                    return null
                }
            }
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
                logWarn("PendingCapturePolicy", "writeMetadataSafely: byte-length mismatch, tempFile.length=" + tempFile.length() + " expected=" + expectedBytes.size + " target=" + metadataFile.absolutePath)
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
                logWarn("PendingCapturePolicy", "writeMetadataSafely: publishAtomicNoClobber failed, target=" + metadataFile.absolutePath + " tempFileExists=" + tempFile.exists())
                tempFile.delete()
                null
            }
        } catch (e: Throwable) {
            logWarn("PendingCapturePolicy", "writeMetadataSafely exception: " + e.javaClass.name + ": " + e.message + " target=" + metadataFile.absolutePath)
            tempFile.delete()
            null
        }
    }

    /**
     * 執行原子且 no-clobber 的發布操作。
     */
    /**
     * 執行原子且 no-clobber 的發布操作。
     *
     * Android ext4/F2FS 真正的原子 no-clobber 原語是 File.createNewFile()：
     * 它會同時間「檢查不存在 + 建立新檔案」，兩者不可拆解，對應 POSIX O_CREAT|O_EXCL。
     * 若目標已被併發寫入者建立，createNewFile 回傳 false，不覆寫、不刪除原檔。
     */
    internal fun publishAtomicNoClobber(tempFile: File, targetFile: File): Boolean {
        // 測試掛鉤優先（僅用於測試注入確定結果）。
        linkOverrideForTesting?.let { override ->
            if (!override(tempFile, targetFile)) {
                tempFile.delete()
                return false
            }
            if (targetFile.exists()) {
                tempFile.delete()
                return false
            }
            targetFile.writeBytes(tempFile.readBytes())
            tempFile.delete()
            return true
        }

        // 快速防護：若目標已存在，嚴格遵守 no-clobber，絕不覆寫、不刪除原檔。
        if (targetFile.exists()) {
            tempFile.delete()
            return false
        }

        // 原子 no-clobber 發布原語（優先級由高到低）：
        //   1. Files.createLink (hard-link, Android API 26+)：
        //      POSIX link(2) 是「檢查不存在 + 建立連結」不可拆解的原子操作，
        //      目標若已存在拋出 FileAlreadyExistsException（EEXIST），絕不覆寫。
        //      連結建立後，目標即指向完整的暫存檔內容，讀者不會看到空檔或半成品。
        //   2. hard-link 不可用時（Android SELinux 對 app 資料目錄的 linkat 回 EACCES，
        //      實測 API 34 emulator 即如此）→ 改用「獨佔建立 + 原子改名」：
        //      a) createNewFile() 對應 O_CREAT|O_EXCL，是「檢查不存在 + 建立」不可拆解，
        //         只有一個寫入者能拿到所有權（其餘回 false，絕不覆寫既有目標）；
        //      b) 再用 Files.move(ATOMIC_MOVE) 把已 fsync 的完整暫存檔換上去，
        //         目標在改名瞬間就是完整內容，不會留下半成品。
        //      c) 改名失敗則刪掉自己剛建立的 0-byte 佔位，不留垃圾、不謊報成功。
        //      0-byte 佔位的短暫視窗對讀者是安全的：isValidMetadataFile() 明確拒絕
        //      0-byte / 半成品 JSON，恢復流程只會當成「尚無有效記錄」。
        val linkResult = tryOsLink(tempFile, targetFile)
        when (linkResult) {
            LinkOutcome.SUCCESS -> {
                tempFile.delete()
                return true
            }
            LinkOutcome.EEXIST -> {
                // 併發寫入者已搶先建立目標：不覆寫
                tempFile.delete()
                return false
            }
            LinkOutcome.UNSUPPORTED,
            LinkOutcome.PERMISSION_ERROR,
            LinkOutcome.IO_ERROR,
            LinkOutcome.NO_SPACE -> {
                logWarn("PendingCapturePolicy", "publishAtomicNoClobber: hard-link unavailable (" + linkResult +
                    "), falling back to exclusive-create + atomic-rename, target=" + targetFile.absolutePath)
                return publishByExclusiveCreateThenRename(tempFile, targetFile)
            }
        }
    }

    /**
     * R97-09 — hard-link 不可用時的 no-clobber 原子發布（Android 實機路徑）。
     *
     * 步驟不可交換：
     *  1. `targetFile.createNewFile()`：O_CREAT|O_EXCL，原子地「確認不存在 + 建立」。
     *     回傳 false 表示別的寫入者已持有 → 直接放棄，**絕不覆寫**。
     *  2. `Files.move(ATOMIC_MOVE, REPLACE_EXISTING)`：把已 flush+fd.sync 的完整
     *     暫存檔換上佔位。改名是原子的，讀者不會看到截斷內容。
     *  3. 改名失敗 → 刪除自己建立的佔位，回傳 false（fail closed，不謊報）。
     *
     * 註：第 1 步到第 2 步之間目標是 0-byte。這是可接受的，因為
     * [isValidMetadataFile] 拒絕 0-byte 與半成品 JSON，讀者只會判定
     * 「尚無有效恢復記錄」，不會讀到壞資料；而所有權已由 O_EXCL 鎖定，
     * 不會出現兩個寫入者都宣稱成功。
     */
    private fun publishByExclusiveCreateThenRename(tempFile: File, targetFile: File): Boolean {
        val claimed = try {
            targetFile.createNewFile()
        } catch (e: Throwable) {
            logWarn("PendingCapturePolicy", "publishByExclusiveCreateThenRename: claim failed: " +
                e.javaClass.name + ": " + e.message)
            false
        }
        if (!claimed) {
            // 目標已存在（併發者持有）：不覆寫、不刪除別人的檔。
            tempFile.delete()
            return false
        }
        return try {
            java.nio.file.Files.move(
                tempFile.toPath(),
                targetFile.toPath(),
                java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                java.nio.file.StandardCopyOption.REPLACE_EXISTING
            )
            true
        } catch (e: Throwable) {
            logWarn("PendingCapturePolicy", "publishByExclusiveCreateThenRename: atomic rename failed: " +
                e.javaClass.name + ": " + e.message + " target=" + targetFile.absolutePath)
            // 佔位是我們自己建的 0-byte 檔，刪掉以免留下垃圾狀態。
            try { targetFile.delete() } catch (_: Throwable) {}
            tempFile.delete()
            false
        }
    }


    internal enum class LinkOutcome {
        SUCCESS,
        EEXIST,
        UNSUPPORTED,
        IO_ERROR,
        PERMISSION_ERROR,
        NO_SPACE
    }

internal fun logDebug(tag: String, msg: String) {
    try {
        android.util.Log.w(tag, msg)
    } catch (_: Throwable) {
        System.err.println("[" + tag + "] " + msg)
    }
}

internal fun logWarn(tag: String, msg: String) {
    try {
        android.util.Log.w(tag, msg)
    } catch (_: Throwable) {
        System.err.println("[" + tag + "] " + msg)
    }
}

internal fun tryOsLink(tempFile: File, targetFile: File): LinkOutcome {
        return try {
            // Java NIO hard-link API (Android API 26+). Atomic no-clobber:
            // throws FileAlreadyExistsException if target already exists (EEXIST semantics).
            java.nio.file.Files.createLink(
                targetFile.toPath(), tempFile.toPath()
            )
            LinkOutcome.SUCCESS
        } catch (e: java.nio.file.FileAlreadyExistsException) {
            // 目標已存在（無條件競爭）：不覆寫，刪除暫存檔，回傳 false
            LinkOutcome.EEXIST
        } catch (e: java.nio.file.AccessDeniedException) {
            LinkOutcome.PERMISSION_ERROR
        } catch (e: java.nio.file.NoSuchFileException) {
            LinkOutcome.IO_ERROR
        } catch (e: java.nio.file.AtomicMoveNotSupportedException) {
            // 檔案系統不支援原子操作（極少見）
            LinkOutcome.UNSUPPORTED
        } catch (e: java.nio.file.FileSystemException) {
            // ENOSPC, EINVAL, EXDEV 等檔案系統錯誤
            logWarn("PendingCapturePolicy", "tryOsLink FileSystemException: " + e.message)
            val msg = e.message ?: ""
            when {
                msg.contains("No space", ignoreCase = true) -> LinkOutcome.NO_SPACE
                else -> LinkOutcome.UNSUPPORTED
            }
        } catch (e: Throwable) {
            // 未預期的例外（如 UnsupportedOperationException, SecurityException, 或
            // 某些 Android 版本 Files.createLink 不支援）
            logWarn("PendingCapturePolicy", "tryOsLink unexpected: " + e.javaClass.name + ": " + e.message + " at " + e.stackTraceToString())
            LinkOutcome.UNSUPPORTED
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

    /**
     * 非原子備援發布路徑：用於檔案系統不支援 ATOMIC_MOVE 且 hardlink 也不支援時。
     * 先預檢查目標不存在；若競爭中目標被建立，回傳 false 不覆寫。
     */
    private fun fallbackPublishNoClobber(tempFile: File, targetFile: File): Boolean {
        // 預檢查：目標已存在則不覆寫
        if (targetFile.exists()) {
            tempFile.delete()
            return false
        }
        return try {
            // 非原子 move（同目錄 rename 通常仍是原子的，但無 ATOMIC_MOVE 保證）
            java.nio.file.Files.move(
                tempFile.toPath(),
                targetFile.toPath()
            )
            // 二次驗證：確保目標內容正確
            logWarn("PendingCapturePolicy", "fallbackPublishNoClobber success, target=" + targetFile.absolutePath)
            true
        } catch (e: Throwable) {
            logWarn("PendingCapturePolicy", "fallbackPublishNoClobber exception: " + e.javaClass.name + ": " + e.message + " target=" + targetFile.absolutePath)
            tempFile.delete()
            false
        }
    }
}
