package com.spektrashoot.app.library

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files

/**
 * R9.1 / P0-02 — 持久化結果（純 Kotlin，可 JVM 單元測試）。
 *
 * 過去 `FilmRollUseCase.persistAsset()` 只回傳 `File?`：外部 Pictures 目錄
 * 不可用、複製失敗、長度不符時「回傳來源」與「成功回傳永久檔」無法區分，
 * 呼叫端因此把 cacheDir 路徑當永久成功寫進 Room。清 cache 後整卷原圖消失。
 *
 * 這裡把結果顯式化：只有 [Success] 可以被 Frame Commit 寫入 DB；
 * [Failure] 一定帶原因與可重試來源，呼叫端必須中止 commit 並顯示錯誤。
 */
sealed class DurableSaveResult {
    /**
     * 已驗證：檔案存在、非空、長度與來源一致、且不在 cacheDir 之下。
     *
     * R5/B01：成功結果同時帶出 role / 位元組長度 / SHA-256，讓呼叫端可把
     * 「同一個 captureId = 原 RAW + 可選原生 JPEG」的兩個持久檔以 path +
     * byte size + SHA-256 + role 記錄進 pending metadata，而不是靠 stamp
     * 猜測配對。三個新欄位都有預設值，相容既有 `Success(file)` 呼叫。
     */
    data class Success(
        val file: File,
        val role: String = "",
        val sizeBytes: Long = 0L,
        val sha256: String = ""
    ) : DurableSaveResult()

    /** 明確失敗。recoverableSource 保留供重試／RecentPhoto 參考，絕不刪除。 */
    data class Failure(
        val reason: String,
        val recoverableSource: File? = null
    ) : DurableSaveResult()
}

/**
 * R5/B01 — 一個持久原檔的完整身分：所屬 capture/photo id、role（orig/comp）、
 * 持久路徑、位元組長度、SHA-256。pending metadata 與備份/還原都以它為準。
 */
data class DurableAssetRef(
    val id: String,
    val role: String,
    val path: String,
    val sizeBytes: Long,
    val sha256: String
)

/**
 * R9.1 / P0-02 — 統一的原圖持久化入口。
 *
 * 不變式（GrapheneOS/Camera ImageSaver 的「durable save THEN Frame Commit」
 * 概念，selective port；見 docs/R9_UPSTREAM_LEDGER.md）：
 *  1. 絕不把 cacheDir 檔案回報成 [DurableSaveResult.Success]；
 *  2. 每一個 [DurableSaveResult.Success] 的檔案都經過存在 / 非空 / 長度 /
 *     非 cache 路徑四項驗證；
 *  3. 任何失敗回 [DurableSaveResult.Failure]，保留來源、刪除半成品；
 *  4. 已經在持久位置（非 cache）的檔案直接通過，不重複複製；
 *  5. .dng 副檔名由 [CaptureAssetPolicy.persistentName] 保留。
 *
 * 純 Kotlin：不碰 [android.content.Context]，由 [FilmRollUseCase] 傳入
 * `cacheDir` 與 `getExternalFilesDir(Environment.DIRECTORY_PICTURES)`。
 */
object DurableAssetStore {

    /** P0-01：序列化發布交易，讓並行拍攝的名稱分配與 atomic move 不交錯。 */
    private val publishLock = Any()

    const val REASON_SOURCE_NULL = "SOURCE_NULL"
    const val REASON_SOURCE_MISSING = "SOURCE_MISSING_OR_EMPTY"
    const val REASON_EXTERNAL_UNAVAILABLE = "EXTERNAL_PICTURES_UNAVAILABLE"
    const val REASON_COPY_FAILED = "DURABLE_COPY_FAILED"
    const val REASON_VERIFY_FAILED = "DURABLE_VERIFY_FAILED"

    /**
     * 將 [source] 持久化到 [externalPicturesRoot] 下的 app 專屬目錄。
     *
     * @param source 拍攝／匯入的來源檔（可能位於 cacheDir）
     * @param cacheRoot 應用 cacheDir，用來判定「可清除」路徑
     * @param externalPicturesRoot getExternalFilesDir(DIRECTORY_PICTURES)，可為 null
     * @param role "orig" / "proc"，避免同一張照片兩者互相覆蓋
     * @param stamp 穩定檔名的時間戳（測試可注入以驗證可重現性）
     */
    fun save(
        source: File?,
        cacheRoot: File,
        externalPicturesRoot: File?,
        role: String = "orig",
        stamp: Long = System.currentTimeMillis(),
        /** R9 INT-01: getExternalFilesDir(PICTURES) 為 null 或失敗時的內部儲存備援。 */
        appFilesRoot: File? = null,
        /** 測試專用：flush+fsync 之後、SHA 驗證之前注入故障；production 永遠是 null。 */
        copyFaultHook: ((File) -> Unit)? = null,
        /**
         * B-05：指定另一個持久目標目錄（Pending Capture 區）。
         * null（預設）時行為完全不變 → 既有 originals 路徑與所有測試不受影響。
         * 非 null 時改用該目錄，仍套用同一套「不覆寫 / 驗證 / 原子發布」政策。
         */
        targetDirOverride: File? = null,
        /**
         * R5/B01：由呼叫端提供確定性的首選檔名（例如 companion JPEG 綁定
         * 同 captureId 的原檔名 `<orig-stem>_comp.jpg`）。null 時沿用既有
         * `persistentName(source, stamp, role)`。no-clobber 配置照常生效。
         */
        preferredNameOverride: String? = null
    ): DurableSaveResult {
        if (source == null) return DurableSaveResult.Failure(REASON_SOURCE_NULL)
        if (!source.exists() || !source.isFile || source.length() <= 0L) {
            return DurableSaveResult.Failure(REASON_SOURCE_MISSING, source)
        }

        // P1-02：明確的持久根目錄白名單（外部 Pictures / app 內部 filesDir）。
        // 只有落在這些根目錄之內的來源才可直接視為已持久化。
        val allowedRoots = listOfNotNull(externalPicturesRoot, appFilesRoot)
            .distinctBy { it.absolutePath }
        if (CaptureAssetPolicy.isUnderPersistentRoot(source, allowedRoots)) {
            // B01：已持久來源仍要帶出真實 bytes / SHA-256，不能用 0 / 空字串冒充。
            val size = source.length()
            val digest = try {
                sha256(source).toHex()
            } catch (_: Throwable) {
                ""
            }
            return DurableSaveResult.Success(source, role, size, digest)
        }

        // R9 INT-01：外部 Pictures 不可用（或寫入失敗）時，退回 app 內部 filesDir。
        // 兩者都不可用才回報 EXTERNAL_PICTURES_UNAVAILABLE，絕不回傳暫存來源。
        val roots = if (targetDirOverride != null) {
            // B-05：Pending Capture 使用專屬持久目錄（單一明確目標）。
            // 仍走下方的 publishLock / 不覆寫 / 長度驗證 / 原子發布流程。
            listOf(targetDirOverride)
        } else buildList {
            externalPicturesRoot?.let { add(CaptureAssetPolicy.persistentDir(it)) }
            appFilesRoot?.let { add(File(it, CaptureAssetPolicy.ORIGINALS_SUBDIR)) }
        }.distinctBy { it.absolutePath }
        if (roots.isEmpty()) {
            return DurableSaveResult.Failure(REASON_EXTERNAL_UNAVAILABLE, source)
        }

        val expectedLength = source.length()
        val preferredName = preferredNameOverride
            ?: CaptureAssetPolicy.persistentName(source, stamp, role)
        var lastFailure: String = REASON_COPY_FAILED

        // P0-01：整段「選名 → 複製 → 驗證 → 原子發布」在同一把鎖內完成，
        // 讓並行拍攝也可以安全重新分配名稱，不會把不同照片寫到同一 URI。
        synchronized(publishLock) {
            for (root in roots) {
                if (!root.exists() && !root.mkdirs()) {
                    lastFailure = "$REASON_COPY_FAILED: cannot create root"
                    continue
                }
                if (!root.isDirectory || !root.canWrite()) {
                    lastFailure = "$REASON_COPY_FAILED: root not writable"
                    continue
                }
                for (attempt in 0 until CaptureAssetPolicy.MAX_NAME_ATTEMPTS) {
                    // root 本身已是 persistentDir，直接取檔名，避免重複套子目錄。
                    val name = if (attempt == 0) preferredName
                    else CaptureAssetPolicy.alternateName(preferredName, attempt)
                    val target = File(root, name)
                    if (target.exists()) continue // 已有成品：換名，絕不覆寫

                    var temp: File? = null
                    try {
                        temp = File.createTempFile(".spektrashot-", ".partial", root)
                        val copiedDigest = copyAndSync(source, temp, expectedLength)
                        // 測試 seam：模擬來源改變、暫存檔毀損、零位元組、寫入中斷等故障。
                        if (copyFaultHook != null) copyFaultHook.invoke(temp)

                        if (temp.length() != expectedLength) {
                            throw IllegalStateException("length mismatch after copy")
                        }
                        if (!MessageDigest.isEqual(copiedDigest, sha256(temp))) {
                            throw IllegalStateException("SHA-256 verification failed")
                        }
                        if (source.length() != expectedLength) {
                            throw IllegalStateException("source changed during copy")
                        }

                        // 複製完成後再查一次：copyFaultHook / 外部寫入者可能在此期間
                        // 建立了同名檔。先換名，避免任何覆寫。
                        if (target.exists()) {
                            temp?.let { deletePartial(it) }
                            temp = null
                            lastFailure = "$REASON_COPY_FAILED: name collision, reallocating"
                            continue
                        }

                        // 原子且不可覆寫的發布：同一目錄下的 rename，且**不帶**
                        // REPLACE_EXISTING / ATOMIC_MOVE（後者在部分平台會覆寫既有目標）。
                        // 目標若被搶先建立，plain move 會拋 FileAlreadyExistsException，
                        // 由 catch 重新分配替代名稱，既有成品絲毫不受影響。
                        Files.move(temp.toPath(), target.toPath())
                        temp = null

                        val verified = target.exists() &&
                            target.length() > 0L &&
                            target.length() == expectedLength &&
                            !CaptureAssetPolicy.isUnderCache(target, cacheRoot)
                        if (verified) {
                            return DurableSaveResult.Success(
                                target, role, expectedLength, copiedDigest.toHex()
                            )
                        }

                        deletePartial(target)
                        throw IllegalStateException("post-publish verification failed")
                    } catch (e: FileAlreadyExistsException) {
                        temp?.let { deletePartial(it) }
                        lastFailure = "$REASON_COPY_FAILED: name collision, reallocating"
                        continue // 換下一個替代名稱
                    } catch (e: Throwable) {
                        temp?.let { deletePartial(it) }
                        // 只清 0-byte 的名稱佔位，不刪既有使用者檔案。
                        target.takeIf { it.isFile && it.length() == 0L }?.let { deletePartial(it) }
                        lastFailure = "$REASON_COPY_FAILED: ${e.javaClass.simpleName}: ${e.message ?: "unknown"}"
                        break // 真實複製／驗證失敗：換下一個持久根目錄
                    }
                }
            }
        }
        return DurableSaveResult.Failure(lastFailure, source)
    }

    /** R9 INT-01 (selective port from Luna PR #12): 128KB 緩衝 + flush + fsync +
     * 複製期間 SHA-256 digest，回傳 digest 供 re-read 比對。 */
    private fun copyAndSync(source: File, destination: File, expectedLength: Long): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(128 * 1024)
        var total = 0L
        FileInputStream(source).use { input ->
            FileOutputStream(destination, false).use { output ->
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    output.write(buffer, 0, count)
                    digest.update(buffer, 0, count)
                    total += count
                }
                output.flush()
                output.fd.sync()
            }
        }
        if (total != expectedLength) {
            throw IllegalStateException("copied byte count mismatch")
        }
        return digest.digest()
    }

    private fun sha256(file: File): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(128 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest()
    }

    /** R5/B01：公開的檔案 SHA-256（小寫 hex），供 pending / backup / restore 回讀驗證。 */
    fun sha256Hex(file: File): String = sha256(file).toHex()

    private fun ByteArray.toHex(): String {
        val sb = StringBuilder(size * 2)
        for (b in this) {
            val v = b.toInt() and 0xFF
            sb.append("0123456789abcdef"[v ushr 4])
            sb.append("0123456789abcdef"[v and 0x0F])
        }
        return sb.toString()
    }

    /**
     * R5/B01：確認檔案存在、非空、長度與 SHA-256 皆符合預期紀錄。
     * 用於 backup/restore 與 copySingle「引用原合法 companion 且 ownership 可驗」。
     */
    fun verifyRecordedAsset(
        file: File?,
        expectedSize: Long,
        expectedSha256: String,
        cacheRoot: File
    ): Boolean {
        if (file == null || !file.exists() || !file.isFile) return false
        if (file.length() <= 0L || file.length() != expectedSize) return false
        if (CaptureAssetPolicy.isUnderCache(file, cacheRoot)) return false
        if (expectedSha256.isBlank()) return false
        return try {
            MessageDigest.isEqual(
                sha256(file),
                hexToBytes(expectedSha256)
            )
        } catch (_: Throwable) {
            false
        }
    }

    private fun hexToBytes(hex: String): ByteArray {
        require(hex.length == 64 && hex.all { it in "0123456789abcdefABCDEF" }) { "invalid sha256 hex" }
        val out = ByteArray(32)
        for (i in 0 until 32) {
            out[i] = ((Character.digit(hex[i * 2], 16) shl 4) or
                Character.digit(hex[i * 2 + 1], 16)).toByte()
        }
        return out
    }

    /** 失敗時清掉可能被誤認成已提交資產的半成品；來源檔永遠不刪。 */
    private fun deletePartial(target: File) {
        try {
            if (target.exists()) target.delete()
        } catch (_: Throwable) {
            // 清理失敗不改變已判定的 Failure 結果。
        }
    }

    /**
     * Frame Commit 前的最後一道閘門：只有通過的檔案才能寫入 Room。
     * FilmRollUseCase 在 addPhotoToRoll 之前呼叫，杜絕「不存在的 URI」。
     */
    fun isValidDurableAsset(file: File?, cacheRoot: File): Boolean =
        file != null &&
            file.exists() &&
            file.length() > 0L &&
            !CaptureAssetPolicy.isUnderCache(file, cacheRoot)

    /**
     * R9.1 / P0-02 的單一決策點：只有 [DurableSaveResult.Success] 且檔案通過
     * [isValidDurableAsset] 才允許 Frame Commit。
     *
     * 這條函式把「不得把 cacheDir / 不完整 / 不存在的 Asset URI 寫入 Room」
     * 變成可 JVM 測試的不變式，而不是散落在 UseCase 各處的隱含假設。
     */
    fun canCommit(result: DurableSaveResult, cacheRoot: File): Boolean =
        result is DurableSaveResult.Success &&
            isValidDurableAsset(result.file, cacheRoot)
}
