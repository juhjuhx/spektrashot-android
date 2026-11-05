package com.spektrashoot.app.library

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID

/**
 * 保存可從 Room 引用的原始照片。
 *
 * 永久副本先寫入目的目錄的暫存檔，flush + fsync、核對位元組數與 SHA-256，
 * 再以同目錄 rename 發布。任何失敗都保留來源，且不回傳 cache 檔作為成功結果。
 * 外部 Pictures 不可用時改寫入 app 內部 filesDir。
 */
class DurableAssetStore(
    private val cacheRoot: File,
    private val externalPicturesRoot: File?,
    private val appFilesRoot: File,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val idGenerator: () -> String = { UUID.randomUUID().toString() }
) {
    sealed interface Result {
        data class Stored(val file: File) : Result
        data class Failed(val source: File?, val reason: String) : Result
    }

    private val durableRoots: List<File>
        get() = listOfNotNull(
            externalPicturesRoot?.let(CaptureAssetPolicy::persistentDir),
            File(appFilesRoot, CaptureAssetPolicy.ORIGINALS_SUBDIR)
        ).distinctBy { canonicalOrAbsolute(it).path }

    fun persist(source: File?, role: String = "orig"): Result {
        if (source == null) {
            return Result.Failed(null, "找不到拍攝原始檔，未加入底片卷。")
        }
        if (!source.isFile || !source.canRead()) {
            return Result.Failed(source, "無法讀取拍攝原始檔；來源檔已保留，請重試。")
        }
        val sourceFile = canonicalOrAbsolute(source)
        val cache = canonicalOrAbsolute(cacheRoot)
        if (isUnder(sourceFile, cache)) {
            // cache 檔必須先複製，絕不以 cache 路徑回報永久成功。
        } else if (durableRoots.any { isUnder(sourceFile, canonicalOrAbsolute(it)) }) {
            return Result.Stored(sourceFile)
        }

        val failures = mutableListOf<Exception>()
        for (root in durableRoots) {
            var reservedTarget: File? = null
            var tempFile: File? = null
            try {
                if (!root.exists() && !root.mkdirs()) {
                    throw IOException("無法建立永久儲存目錄")
                }
                if (!root.isDirectory || !root.canWrite()) {
                    throw IOException("永久儲存目錄不可寫入")
                }

                reservedTarget = reserveTarget(root, sourceFile, role)
                tempFile = File.createTempFile(".spektrashot-", ".partial", root)
                val (copiedBytes, copiedDigest) = copyAndSync(sourceFile, tempFile)
                if (copiedBytes != sourceFile.length()) {
                    throw IOException("複製後檔案長度不符")
                }
                if (!MessageDigest.isEqual(copiedDigest, sha256(tempFile))) {
                    throw IOException("複製後檔案驗證失敗")
                }
                if (!tempFile.renameTo(reservedTarget)) {
                    throw IOException("無法發布永久照片檔")
                }
                tempFile = null
                if (!reservedTarget.isFile || reservedTarget.length() != copiedBytes) {
                    throw IOException("永久照片檔驗證失敗")
                }
                return Result.Stored(reservedTarget)
            } catch (e: Exception) {
                failures += e
                tempFile?.delete()
                // createNewFile() 建立的 0-byte 名稱保留檔只在本次失敗時移除。
                reservedTarget?.takeIf { it.isFile && it.length() == 0L }?.delete()
            }
        }

        // 具體路徑與例外內容不回報，避免診斷／UI 訊息洩漏私人路徑。
        val detail = failures.lastOrNull()?.javaClass?.simpleName
        val reason = if (detail.isNullOrBlank()) {
            "無法安全保存原始照片；原始檔仍保留，請釋出儲存空間後重試。"
        } else {
            "無法安全保存原始照片（$detail）；原始檔仍保留，請釋出儲存空間後重試。"
        }
        return Result.Failed(sourceFile, reason)
    }

    private fun reserveTarget(root: File, source: File, role: String): File {
        val safeRole = role.replace(Regex("[^A-Za-z0-9_-]"), "_").ifBlank { "asset" }
        val generatedId = idGenerator().replace(Regex("[^A-Za-z0-9_-]"), "_")
            .ifBlank { UUID.randomUUID().toString() }
        val base = CaptureAssetPolicy.persistentName(source, clock(), "${safeRole}_${generatedId}")
        val extension = source.extension
        val stem = if (extension.isEmpty()) base else base.removeSuffix(".$extension")
        for (attempt in 0..99) {
            val name = when {
                attempt == 0 -> base
                extension.isEmpty() -> "${stem}_$attempt"
                else -> "${stem}_$attempt.$extension"
            }
            val candidate = File(root, name)
            if (candidate.createNewFile()) return candidate
        }
        throw IOException("永久照片檔名衝突")
    }

    private fun copyAndSync(source: File, destination: File): Pair<Long, ByteArray> {
        val expectedLength = source.length()
        val digest = MessageDigest.getInstance("SHA-256")
        var total = 0L
        val buffer = ByteArray(128 * 1024)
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
        if (source.length() != expectedLength) {
            throw IOException("來源照片在複製期間改變")
        }
        return total to digest.digest()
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

    private fun canonicalOrAbsolute(file: File): File =
        try {
            file.canonicalFile
        } catch (_: IOException) {
            file.absoluteFile
        }

    private fun isUnder(file: File, directory: File): Boolean {
        val path = file.path
        val root = directory.path.trimEnd(File.separatorChar)
        return path == root || path.startsWith(root + File.separatorChar)
    }
}
