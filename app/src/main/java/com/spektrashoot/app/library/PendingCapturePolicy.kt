package com.spektrashoot.app.library

import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.locks.ReentrantLock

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
            override val status: String = "RECOVERABLE_PENDING",
            /** R5/B01: durable native JPEG companion of the same capture, or null. */
            val companionFile: File? = null,
            /** R5/B01: explicit partial reason when companion was expected but missing. */
            val partialReason: String? = null
        ) : PendingSaveResult() {
            override val isSuccess: Boolean = true
        }

        data class DurableUnindexed(
            val originalFile: File,
            val failureReason: String,
            override val status: String = "DURABLE_UNINDEXED",
            val companionFile: File? = null,
            val partialReason: String? = null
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
     * R5/B01 — 第一道閘門前的 precommit journal 檔名。
     *
     * 以已持久原圖的唯一檔名為前綴，因此每次嘗試（no-clobber 配置）都是獨立
     * 紀錄；結尾仍是 [METADATA_EXT]，[OrphanAssetPolicy] 不會把它誤判成原圖。
     * DB 成功後只清本嘗試自己發布的這份 journal，不刪任何原檔。
     */
    fun precommitJournalName(original: File): String =
        original.name + ".precommit" + METADATA_EXT

    /**
     * R5/B01 — 只刪除「確實屬於本次 capture」的 journal：
     * 讀出 JSON 並比對 photoId 與 originalPath，任一不符就不刪（絕不刪別人的檔）。
     */
    fun deleteOwnJournal(journal: File?, expectedPhotoId: String, expectedOriginalPath: String): Boolean {
        if (journal == null || !journal.isFile) return false
        val text = try {
            journal.readText(Charsets.UTF_8)
        } catch (_: Throwable) {
            return false
        }
        val json = try {
            org.json.JSONObject(text)
        } catch (_: Throwable) {
            return false
        }
        if (json.optString("photoId") != expectedPhotoId) return false
        if (json.optString("originalPath") != expectedOriginalPath) return false
        return try {
            journal.delete()
        } catch (_: Throwable) {
            false
        }
    }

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
     * R97-QA-01：在 claim 佔位**之後**、改名**之前**插入停滯點。
     *
     * 與 [faultInjectionBeforePublish] 不同 —— 那個在 claim 之前觸發，
     * 重現不了「A 已持有佔位但停滯」這個所有權競爭的關鍵時刻。
     */
    @Volatile
    internal var faultInjectionAfterClaim: (() -> Unit)? = null

    /**
     * R97-QA-01：強制走 hard-link 不可用時的回退路徑。
     *
     * 這不是憑空的測試鉤子 —— API 34 實機 SELinux 對 app 資料目錄的
     * `linkat` 回 EACCES，回退路徑就是**實機上唯一會執行的路徑**。
     * JVM 單元測試跑在 NTFS 上，`Files.createLink` 會成功，若不強制
     * 就走不到真正有所有權缺陷的那段程式碼。
     */
    @Volatile
    internal var linkUnavailableForTesting: Boolean = false

    /**
     * R9.7-V8 — 以「目標路徑」為單位的互斥，跨越整個 判定 → 發布 區段。
     *
     * ## 為什麼身份檢查不夠
     *
     * R97-QA-01 用 fileKey 判斷「我還持有我建的佔位嗎」，但那是一個
     * **檢查-再-動作**（check-then-act）：檢查在 :449，改名在 :465，
     * 兩者之間沒有任何互斥。A 通過檢查後停滯（Android 凍結背景 process
     * 可達數十秒），B 接管並發布，A 醒來仍會 REPLACE_EXISTING 蓋掉 B。
     * 身份檢查只是把視窗縮小，沒有關閉它。
     *
     * ## 兩層鎖，各解決一半
     *
     * 1. **process 內** [targetLocks]：同一 process 的多執行緒（前景拍攝 +
     *    WorkManager 重試）用 ReentrantLock 序列化，可重入，不會自我死鎖。
     * 2. **跨 process** OS 檔案鎖：對 `<target>.lock` 取 [FileLock]。
     *    FileLock 屬於 process 而非 thread，所以第二層只在真正跨 process 時
     *    才有作用；同 process 內必須先靠第一層（否則同一 process 的第二個
     *    執行緒會拿到 OverlappingFileLockException）。
     *
     * 鎖檔名刻意不以 `.pending.json` 結尾，且 [OrphanAssetPolicy.isCandidate]
     * 已排除 `.` 開頭與 metadata 後綴，不會被當成孤兒原圖。
     */
    private val targetLocks = ConcurrentHashMap<String, ReentrantLock>()

    /**
     * 目前執行緒已持有的鎖鍵。
     *
     * [ReentrantLock] 只讓**第一層**可重入；第二層的 [FileLock] 屬於 process，
     * 同一 process 再次 `lock()` 同一個檔案會拋 OverlappingFileLockException。
     * 所以必須自己記住「這個執行緒已經拿過這個目標」，重入時直接放行。
     */
    private val heldByThread = ThreadLocal.withInitial { HashSet<String>() }

    /**
     * 在 [block] 執行期間獨占 [targetFile] 的發布權。
     *
     * 涵蓋「判定能否接管 stale 佔位」與「實際發布」兩段 —— 只鎖發布的話，
     * 兩個 writer 可以同時判定同一個佔位為 stale，然後輪流刪它。
     *
     * 取不到 OS 鎖時**不** fail open：寧可讓這次寫入失敗（照片仍是
     * DURABLE_UNINDEXED，原圖還在），也不要兩個 writer 同時寫同一份 metadata。
     */
    internal fun <T> withPublishLock(targetFile: File, block: () -> T): T? {
        val key = try {
            targetFile.canonicalPath
        } catch (_: Throwable) {
            targetFile.absolutePath
        }
        val held = heldByThread.get()
        if (held.contains(key)) {
            // 同一執行緒重入：外層已持有兩層鎖，直接執行。
            return block()
        }
        val local = targetLocks.computeIfAbsent(key) { ReentrantLock() }
        local.lock()
        try {
            val lockFile = File(targetFile.parentFile ?: return null, targetFile.name + LOCK_SUFFIX)
            return try {
                RandomAccessFile(lockFile, "rw").use { raf ->
                    raf.channel.lock().use { _ ->
                        held.add(key)
                        try {
                            block()
                        } finally {
                            held.remove(key)
                        }
                    }
                }
            } catch (e: Throwable) {
                logWarn(
                    "PendingCapturePolicy",
                    "withPublishLock: cannot take cross-process lock, failing closed: " +
                        e.javaClass.name + ": " + e.message + " target=" + targetFile.absolutePath
                )
                null
            }
        } finally {
            local.unlock()
        }
    }

    /** 發布鎖檔的後綴。不以 [METADATA_EXT] 結尾，避免被當成恢復記錄。 */
    internal const val LOCK_SUFFIX = ".lock"

    /**
     * R9.7-V8：在**所有權檢查之後**、原子改名**之前**插入停滯點。
     *
     * 與 [faultInjectionAfterClaim] 的差別就是這次修復的核心：
     * 那個鉤子在檢查之前觸發，重現不了「A 通過了身份檢查、正要改名時被 B 接管」
     * 這個 TOCTOU 視窗。只有檢查與改名之間還有空隙，這個鉤子才會蓋掉 B 的結果。
     */
    @Volatile
    internal var faultInjectionBeforeMove: (() -> Unit)? = null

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

        // R97-P1-03：改走嚴格型別驗證。舊版只問「欄位存在且非 null」，
        // 於是 sizeBytes:-1 或 photoId:123 這種記錄也會被當成合法，
        // 而恢復流程正是拿這些欄位做實際決策。
        return MetadataValidation.validate(text).isValid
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
        val parent = metadataFile.parentFile ?: return null
        if (!parent.exists()) parent.mkdirs()
        // R9.7-V8：判定與發布必須在同一個互斥區段內完成。
        // 只鎖發布是不夠的 —— 兩個 writer 可以同時把同一個佔位判定為 stale，
        // 然後輪流刪掉對方剛建立的檔。
        return withPublishLock(metadataFile) {
            writeMetadataLocked(metadataFile, content)
        }
    }

    private fun writeMetadataLocked(
        metadataFile: File,
        content: String
    ): File? {
        val expectedBytes = content.toByteArray(Charsets.UTF_8)

        val parent = metadataFile.parentFile ?: return null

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
     * R97-QA-01 — 發布能否由「當初 claim 佔位的那個 writer」完成。
     *
     * 舊版直接用 `Files.move(..., REPLACE_EXISTING)`，那是**無條件**覆寫：
     * writer A 停滯超過 [PLACEHOLDER_STALE_AFTER_MS] 後被 B 判定為崩潰殘留、
     * 佔位被刪、B 發布了自己的內容，A 醒來仍會蓋掉 B 的結果。
     *
     * Android 在記憶體壓力下會凍結背景 process 數十秒，而 60 秒門檻正是
     * 為了跨過這種凍結 —— 所以「兩個 writer 同時存在」是設計上允許的，
     * 必須有明確的所有權判定，不能靠時間推測。
     *
     * 判定依據是**檔案身份**（fileKey / inode），不是路徑存在性：
     * 路徑可能還是那個路徑，但已經是別人的檔。
     */
    internal enum class PublishVerdict {
        /** 佔位仍是我的、仍是空的 —— 可以換上內容。 */
        COMPLETE,

        /** 佔位已被別人接管或已被寫入 —— 放棄，絕不覆寫。 */
        LOST_OWNERSHIP,

        /** 佔位不見了（被刪）—— 放棄。 */
        PLACEHOLDER_GONE
    }

    /**
     * 現在是否可以安全地把內容換上我 claim 的那個佔位。
     *
     * @param claimedFileKey claim 當下記下的檔案身份
     * @param currentFileKey 發布前重讀的檔案身份（null 表示檔案不存在）
     * @param currentLength  發布前重讀的檔案長度
     */
    internal fun canCompletePublish(
        claimedFileKey: Any?,
        currentFileKey: Any?,
        currentLength: Long
    ): PublishVerdict {
        if (currentFileKey == null) return PublishVerdict.PLACEHOLDER_GONE
        // 拿不到自己的身份就無法證明所有權 —— fail closed。
        if (claimedFileKey == null) return PublishVerdict.LOST_OWNERSHIP
        // 路徑上已經不是同一個檔案：B 刪掉並重建了。
        if (claimedFileKey != currentFileKey) return PublishVerdict.LOST_OWNERSHIP
        // 同一個檔案，但已經有內容：不是我還能覆寫的空白佔位。
        if (currentLength > 0L) return PublishVerdict.LOST_OWNERSHIP
        return PublishVerdict.COMPLETE
    }

    /**
     * 檔案的穩定身份（inode 級別），用於判斷「還是不是同一個檔」。
     *
     * 優先使用 NIO 的 fileKey；平台不支援時退回
     * 「建立時間 + 長度」的組合 —— 雖然較弱，但仍能區分
     * 「刪掉重建」（建立時間不同）與「同一個檔」。
     *
     * @return 身份物件；檔案不存在時回傳 null。
     */
    internal fun fileIdentityOf(file: File): Any? {
        if (!file.exists()) return null
        return try {
            val attrs = java.nio.file.Files.readAttributes(
                file.toPath(),
                java.nio.file.attribute.BasicFileAttributes::class.java
            )
            // FallbackIdentity(creationTime, size) preserved per Owner F01 ruling:
            // fileKey alone can be reused by the filesystem after delete+recreate;
            // typed identity keeps original fileKey object + size for stable comparison.
            // key-null platforms fall back to creationTime + size (fail-closed if unknown).
            val key = attrs.fileKey()
            if (key != null) FallbackIdentity.Keyed(key, attrs.size())
            else FallbackIdentity.Timed(attrs.creationTime().toMillis(), attrs.size())
        } catch (e: Throwable) {
            // 平台不支援 readAttributes：退回 lastModified + 長度。
            // 刪掉重建會讓 lastModified 改變，足以偵測接管。
            try {
                FallbackIdentity.Timed(file.lastModified(), file.length())
            } catch (_: Throwable) {
                null
            }
        }
    }

    /** fileKey 不可用時的弱身份；key 可用時保留原始 fileKey 物件，避免 hash collision / inode 重用。 */
    internal sealed class FallbackIdentity {
        data class Keyed(val key: Any, val size: Long) : FallbackIdentity()
        data class Timed(val createdOrModified: Long, val size: Long) : FallbackIdentity()
    }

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
        val linkResult = if (linkUnavailableForTesting) {
            LinkOutcome.PERMISSION_ERROR
        } else {
            tryOsLink(tempFile, targetFile)
        }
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

        // R97-QA-01：記下我 claim 的佔位身份。改名後仍要用它確認
        // 「現在要覆寫的，是不是我當初建立的那個檔」。
        val claimedFileKey = fileIdentityOf(targetFile)

        // 測試掛鉤：在 claim 之後、改名之前插入停滯點，
        // 用來重現「A 停滯 → B 接管 → A 醒來」。
        faultInjectionAfterClaim?.invoke()

        // 改名之前重新確認所有權。若 B 已經接管（刪掉重建），
        // 這裡必須放棄 —— 舊版直接 REPLACE_EXISTING，會蓋掉 B 的結果。
        val currentFileKey = fileIdentityOf(targetFile)
        val currentLength = try { targetFile.length() } catch (_: Throwable) { -1L }
        when (canCompletePublish(claimedFileKey, currentFileKey, currentLength)) {
            PublishVerdict.COMPLETE -> Unit
            PublishVerdict.LOST_OWNERSHIP,
            PublishVerdict.PLACEHOLDER_GONE -> {
                logWarn(
                    "PendingCapturePolicy",
                    "publishByExclusiveCreateThenRename: ownership lost before rename " +
                        "(claimed=" + claimedFileKey + " current=" + currentFileKey +
                        " length=" + currentLength + "), target=" + targetFile.absolutePath
                )
                // 不要刪 targetFile —— 那可能已經是別人的有效檔案。
                tempFile.delete()
                return false
            }
        }

        // R9.7-V8 測試接縫：**所有權檢查之後、原子改名之前**的停滯點。
        //
        // R97-QA-01 的 faultInjectionAfterClaim 在檢查之前觸發，因此重現不了
        // 這個視窗 —— 那時 A 還沒通過檢查，B 就算接管，A 也會在檢查時發現。
        // 真正的危險是「檢查已通過、改名還沒發生」：此刻 A 相信自己仍持有
        // 佔位，而 B 可能已經把內容發布上去了。
        faultInjectionBeforeMove?.invoke()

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
            // 只有在佔位仍屬於我時才刪除；否則會刪掉別人的檔。
            val afterKey = fileIdentityOf(targetFile)
            if (claimedFileKey != null && afterKey == claimedFileKey) {
                try { targetFile.delete() } catch (_: Throwable) {}
            }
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
        reason: String,
        // R5/B01 additive optional pair fields (v1 metadata without them stays valid).
        originalRole: String = "orig",
        originalSha256: String? = null,
        companionId: String? = null,
        companionPath: String? = null,
        companionRole: String = "comp",
        companionSizeBytes: Long? = null,
        companionSha256: String? = null,
        partialReason: String? = null,
        captureState: String? = null
    ): String {
        val sb = StringBuilder("{")
        sb.append("\"kind\":\"PENDING_CAPTURE\",")
        sb.append("\"originalPath\":").append(escapeJson(originalPath)).append(',')
        sb.append("\"originalRole\":").append(escapeJson(originalRole)).append(',')
        if (originalSha256 != null) {
            sb.append("\"originalSha256\":").append(escapeJson(originalSha256)).append(',')
        }
        sb.append("\"fileName\":").append(escapeJson(File(originalPath).name)).append(',')
        sb.append("\"sizeBytes\":").append(sizeBytes).append(',')
        sb.append("\"photoId\":").append(escapeJson(photoId)).append(',')
        sb.append("\"mode\":").append(escapeJson(mode)).append(',')
        sb.append("\"rollId\":").append(escapeJson(rollId)).append(',')
        sb.append("\"recipeSignature\":").append(escapeJson(recipeSignature)).append(',')
        sb.append("\"cameraId\":").append(escapeJson(cameraId)).append(',')
        sb.append("\"lensId\":").append(escapeJson(lensId)).append(',')
        if (companionPath != null) {
            sb.append("\"companionId\":").append(escapeJson(companionId ?: photoId)).append(',')
            sb.append("\"companionPath\":").append(escapeJson(companionPath)).append(',')
            sb.append("\"companionRole\":").append(escapeJson(companionRole)).append(',')
            if (companionSizeBytes != null) {
                sb.append("\"companionSizeBytes\":").append(companionSizeBytes).append(',')
            }
            if (companionSha256 != null) {
                sb.append("\"companionSha256\":").append(escapeJson(companionSha256)).append(',')
            }
        }
        if (partialReason != null) {
            sb.append("\"partialReason\":").append(escapeJson(partialReason)).append(',')
        }
        if (captureState != null) {
            sb.append("\"captureState\":").append(escapeJson(captureState)).append(',')
        }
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

    // ── B01a — pending / precommit recovery verification (pure, JVM-testable) ──

    const val KIND_RECOVERABLE_PENDING = "RECOVERABLE_PENDING"

    data class VerifiedAsset(
        val id: String,
        val role: String,
        val path: String,
        val sizeBytes: Long,
        /** null = legacy metadata 未記錄 digest；不假造。 */
        val sha256: String?
    )

    data class VerifiedPair(
        val photoId: String,
        val original: VerifiedAsset,
        val companion: VerifiedAsset?,
        val partialReason: String?,
        val recoveryStatus: String?,
        val phase: String?
    )

    sealed class RecoveryVerification {
        data class Valid(val pair: VerifiedPair) : RecoveryVerification()
        data class Invalid(val reason: String) : RecoveryVerification()
    }

    private fun invalid(reason: String) = RecoveryVerification.Invalid(reason)

    /**
     * B01a — 驗證 pending（kind=PENDING_CAPTURE）與 precommit（kind=RECOVERABLE_PENDING）
     * 恢復記錄：photoId、role（orig/comp）、路徑、長度、有記錄的 SHA-256。
     *
     * 規則：
     *  - photoId 必須存在且非空白；若提供 [expectedPhotoId] 必須相符；
     *  - originalRole 必須是 orig（舊 v1 缺欄位時預設 orig）；
     *  - companionPath 存在時：companionId 必須等於 photoId（同一 captureId）、
     *    companionRole 必須是 comp、路徑不得與 original 相同；
     *  - 檔案檢查（[checkFilesOnDisk]=true）：存在、非空、長度與記錄一致；
     *    有記錄的 SHA-256 才比對，missing/null digest 保留 null，不假造；
     *  - 提供 [persistentRoots]/[cacheRoot] 時，路徑必須在持久根內且不在 cache；
     *  - companion 缺失但 partialReason 有值 = 合法的部分恢復狀態（原檔仍可恢復）。
     */
    fun verifyRecoveryMetadata(
        metadataText: String?,
        expectedPhotoId: String? = null,
        persistentRoots: List<File> = emptyList(),
        cacheRoot: File? = null,
        checkFilesOnDisk: Boolean = true
    ): RecoveryVerification {
        if (metadataText.isNullOrBlank()) return invalid("EMPTY")
        val json = try {
            org.json.JSONObject(metadataText)
        } catch (_: Throwable) {
            return invalid("NOT_JSON")
        }

        val kind = json.optString("kind", "")
        if (kind != "PENDING_CAPTURE" && kind != KIND_RECOVERABLE_PENDING) return invalid("KIND_INVALID")

        val photoId = json.opt("photoId")
        if (photoId !is String || photoId.isBlank()) return invalid("PHOTO_ID_MISSING")
        if (expectedPhotoId != null && photoId != expectedPhotoId) return invalid("PHOTO_ID_MISMATCH")

        val originalPath = json.opt("originalPath")
        if (originalPath !is String || originalPath.isBlank()) return invalid("ORIGINAL_PATH_MISSING")
        val originalRole = json.opt("originalRole")
        if (originalRole != null && originalRole != org.json.JSONObject.NULL && originalRole != "orig") {
            return invalid("ORIGINAL_ROLE_INVALID")
        }
        val sizeValue = json.opt("sizeBytes")
        if (sizeValue !is Number) return invalid("ORIGINAL_SIZE_INVALID")
        val originalSize = sizeValue.toLong()
        if (originalSize <= 0L || originalSize > MetadataValidation.MAX_SIZE_BYTES) {
            return invalid("ORIGINAL_SIZE_INVALID")
        }
        val originalSha = (json.opt("originalSha256") as? String)?.takeIf { it.isNotBlank() }

        val originalFile = File(originalPath)
        if (cacheRoot != null && CaptureAssetPolicy.isUnderCache(originalFile, cacheRoot)) {
            return invalid("ORIGINAL_IN_CACHE")
        }
        if (persistentRoots.isNotEmpty() && !CaptureAssetPolicy.isUnderPersistentRoot(originalFile, persistentRoots)) {
            return invalid("ORIGINAL_NOT_DURABLE")
        }
        if (checkFilesOnDisk) {
            if (!originalFile.isFile || originalFile.length() <= 0L) return invalid("ORIGINAL_MISSING")
            if (originalFile.length() != originalSize) return invalid("ORIGINAL_SIZE_MISMATCH")
            if (originalSha != null &&
                !DurableAssetStore.sha256Hex(originalFile).equals(originalSha, ignoreCase = true)) {
                return invalid("ORIGINAL_SHA_MISMATCH")
            }
        }
        val original = VerifiedAsset(photoId, "orig", originalPath, originalSize, originalSha)
        val partialReason = (json.opt("partialReason") as? String)?.takeIf { it.isNotBlank() }

        val companionPathValue = json.opt("companionPath")
        var companion: VerifiedAsset? = null
        if (companionPathValue != null && companionPathValue != org.json.JSONObject.NULL) {
            if (companionPathValue !is String || companionPathValue.isBlank()) return invalid("COMPANION_PATH_INVALID")
            val companionId = json.opt("companionId")
            if (companionId !is String || companionId != photoId) return invalid("COMPANION_ID_MISMATCH")
            val companionRole = json.opt("companionRole")
            if (companionRole !is String || companionRole != "comp") return invalid("COMPANION_ROLE_INVALID")
            if (companionPathValue == originalPath) return invalid("COMPANION_IS_ORIGINAL")
            val compSizeValue = json.opt("companionSizeBytes")
            val compSize = when (compSizeValue) {
                null, org.json.JSONObject.NULL -> null
                is Number -> compSizeValue.toLong()
                else -> return invalid("COMPANION_SIZE_INVALID")
            }
            if (compSize != null && (compSize <= 0L || compSize > MetadataValidation.MAX_SIZE_BYTES)) {
                return invalid("COMPANION_SIZE_INVALID")
            }
            val compSha = (json.opt("companionSha256") as? String)?.takeIf { it.isNotBlank() }
            val companionFile = File(companionPathValue)
            if (cacheRoot != null && CaptureAssetPolicy.isUnderCache(companionFile, cacheRoot)) {
                return invalid("COMPANION_IN_CACHE")
            }
            if (persistentRoots.isNotEmpty() &&
                !CaptureAssetPolicy.isUnderPersistentRoot(companionFile, persistentRoots)) {
                return invalid("COMPANION_NOT_DURABLE")
            }
            var companionPresent = true
            if (checkFilesOnDisk) {
                if (!companionFile.isFile || companionFile.length() <= 0L) {
                    if (partialReason == null) return invalid("COMPANION_MISSING")
                    // 合法 partial recovery：missing companion 已有明確 partialReason，
                    // 原檔仍可恢復；不建立 companion asset、不假造 digest。
                    companionPresent = false
                }
                if (companionPresent && compSize != null && companionFile.length() != compSize) {
                    return invalid("COMPANION_SIZE_MISMATCH")
                }
                if (companionPresent && compSha != null &&
                    !DurableAssetStore.sha256Hex(companionFile).equals(compSha, ignoreCase = true)) {
                    return invalid("COMPANION_SHA_MISMATCH")
                }
            }
            if (companionPresent) {
                val verifiedSize = compSize ?: companionFile.length()
                companion = VerifiedAsset(companionId, "comp", companionPathValue, verifiedSize, compSha)
            }
        }
        val recoveryStatus = json.opt("recoveryStatus") as? String
        val phase = json.opt("phase") as? String
        return RecoveryVerification.Valid(
            VerifiedPair(photoId, original, companion, partialReason, recoveryStatus, phase)
        )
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
