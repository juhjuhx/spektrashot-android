package com.spektrashoot.app.finish

import com.spektrashoot.app.library.JpegIntegrity
import java.io.DataInputStream
import java.io.File
import java.io.FileInputStream
import java.io.OutputStream
import java.util.UUID

/**
 * MediaStore 發布的抽象：Android 端用 ContentResolver 實作，JVM 測試用真實
 * 檔案 sink 實作（寫入暫存目錄、重開檔案解碼比對像素）。
 */
interface MediaStoreSink {
    fun insert(displayName: String, mimeType: String, relativePath: String): Any?
    fun openOutputStream(handle: Any): OutputStream?
    fun publish(handle: Any): Boolean
    fun delete(handle: Any)
}

data class PublishResult(
    val success: Boolean,
    val reason: String?,
    val publishedHandle: Any? = null
)

/**
 * 純 Kotlin 的成片發布核心：transform（後製合成）→ 暫存驗證 → MediaStore
 * 寫入 → 發布（IS_PENDING=0）。
 *
 * 關鍵不變量：
 * - transform 回傳 false 或拋例外 → 直接失敗，完全不 insert / 不發布。
 * - 任何階段失敗 → 刪除已建立的 MediaStore entry，不留下半成品。
 * - 原始檔只讀；唯一可能被 transform 原地替換的是呼叫端傳入的「成片」檔。
 */
object MediaStorePublishCore {
    const val RELATIVE_PATH = "Pictures/SpektraShot"

    /** 讀檔頭 3 bytes 與檔尾最多 4096 bytes，套用 JpegIntegrity 完整驗證。 */
    fun validateJpegFile(file: File): Boolean {
        val totalLen = file.length()
        if (totalLen < 3L) return false
        return try {
            val header = ByteArray(3)
            val tailSize = (4096L.coerceAtMost(totalLen - 3)).toInt()
            val tail = ByteArray(if (tailSize > 0) tailSize else 0)
            DataInputStream(FileInputStream(file)).use { dis ->
                dis.readFully(header)
                if (tailSize > 0) {
                    dis.skipBytes(((totalLen - tailSize).coerceAtLeast(3) - 3).toInt())
                    dis.readFully(tail)
                }
            }
            JpegIntegrity.validateHeaderAndTail(header, tail, totalLen) == JpegIntegrity.Verdict.VALID
        } catch (_: Throwable) {
            false
        }
    }

    fun publish(
        sourceFile: File,
        displayName: String,
        mimeType: String,
        cacheDir: File,
        sink: MediaStoreSink,
        transform: (() -> Boolean)? = null,
        isActive: () -> Boolean = { true },
        isDng: Boolean = false,
        supportsPendingPublish: Boolean = false,
        validateJpeg: (File) -> Boolean = { validateJpegFile(it) }
    ): PublishResult {
        if (!isActive()) return PublishResult(false, "INACTIVE", null)
        if (transform != null) {
            val transformed = try {
                transform()
            } catch (_: Throwable) {
                false
            }
            if (!transformed) return PublishResult(false, "TRANSFORM_FAILED", null)
        }
        if (!isActive()) return PublishResult(false, "INACTIVE", null)
        if (!sourceFile.isFile || sourceFile.length() <= 0L) {
            return PublishResult(false, "SOURCE_MISSING", null)
        }

        val tempDir = File(cacheDir, "mediastore_tmp").apply { mkdirs() }
        val suffix = if (isDng) "dng" else "jpg"
        val tempFile = File(tempDir, "tmp_${System.nanoTime()}_${UUID.randomUUID()}.$suffix")
        var handle: Any? = null
        try {
            try {
                sourceFile.inputStream().use { input ->
                    tempFile.outputStream().use { output -> input.copyTo(output) }
                }
            } catch (_: Throwable) {
                return PublishResult(false, "TEMP_COPY_FAILED", null)
            }
            if (!tempFile.isFile || tempFile.length() <= 0L) {
                return PublishResult(false, "TEMP_EMPTY", null)
            }
            if (!isDng && !validateJpeg(tempFile)) {
                return PublishResult(false, "INVALID_OUTPUT", null)
            }
            if (!isActive()) return PublishResult(false, "INACTIVE", null)

            val inserted = try {
                sink.insert(displayName, mimeType, RELATIVE_PATH)
            } catch (_: Throwable) {
                null
            }
            if (inserted == null) return PublishResult(false, "INSERT_FAILED", null)
            handle = inserted

            val stream = try {
                sink.openOutputStream(inserted)
            } catch (_: Throwable) {
                null
            }
            if (stream == null) {
                safeDelete(sink, inserted)
                handle = null
                return PublishResult(false, "STREAM_FAILED", null)
            }
            try {
                stream.use { out ->
                    tempFile.inputStream().use { input -> input.copyTo(out) }
                    out.flush()
                }
            } catch (_: Throwable) {
                safeDelete(sink, inserted)
                handle = null
                return PublishResult(false, "COPY_FAILED", null)
            }

            if (!isActive()) {
                safeDelete(sink, inserted)
                handle = null
                return PublishResult(false, "INACTIVE", null)
            }
            if (supportsPendingPublish) {
                val published = try {
                    sink.publish(inserted)
                } catch (_: Throwable) {
                    false
                }
                if (!published) {
                    safeDelete(sink, inserted)
                    handle = null
                    return PublishResult(false, "PUBLISH_FAILED", null)
                }
            }
            return PublishResult(true, null, handle)
        } finally {
            tempFile.delete()
            // 清掉空的 mediastore_tmp 目錄（若非空 delete 會安全失敗，不影響其他併發）。
            try {
                tempDir.delete()
            } catch (_: Throwable) {
            }
        }
    }

    private fun safeDelete(sink: MediaStoreSink, handle: Any) {
        try {
            sink.delete(handle)
        } catch (_: Throwable) {
            // 清理失敗不改變「不可宣稱成功」的判定。
        }
    }
}
