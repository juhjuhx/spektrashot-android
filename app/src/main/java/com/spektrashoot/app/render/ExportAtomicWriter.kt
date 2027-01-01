package com.spektrashoot.app.render

import java.io.File
import java.io.RandomAccessFile
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * R11 B-3：JPEG 輸出結構驗證（純 JVM，不依賴 Android 或 ImageIO）。
 * 驗證 SOI、SOF 尺寸、SOS 與檔尾 EOI；可選比對預期輸出尺寸。
 * 這是「可解碼」的最低結構保證；測試端另以真實解碼器回讀驗證。
 */
object JpegOutputValidator {
    fun validate(file: File, expectedWidth: Int = 0, expectedHeight: Int = 0): String? {
        if (!file.exists() || !file.isFile) return "FILE_MISSING"
        if (file.length() < 4L) return "FILE_TOO_SMALL"
        try {
            RandomAccessFile(file, "r").use { raf ->
                val len = raf.length()
                fun readU16(): Int {
                    val hi = raf.read()
                    val lo = raf.read()
                    if (hi < 0 || lo < 0) return -1
                    return (hi shl 8) or lo
                }

                val soi = readU16()
                if (soi != 0xFFD8) return "JPEG_BAD_SOI"

                var width = 0
                var height = 0
                var foundSof = false
                var foundSos = false

                loop@ while (raf.filePointer < len) {
                    val prefix = raf.read()
                    if (prefix < 0) break
                    if (prefix != 0xFF) return "JPEG_BAD_MARKER"
                    var marker = raf.read()
                    while (marker == 0xFF) marker = raf.read()
                    if (marker < 0) break
                    when {
                        marker == 0xD9 -> break@loop
                        marker == 0xD8 || marker == 0x01 || marker in 0xD0..0xD7 -> continue@loop
                        marker == 0x00 -> return "JPEG_BAD_MARKER"
                        else -> {
                            val segLen = readU16()
                            if (segLen < 2) return "JPEG_BAD_SEGMENT_LENGTH"
                            val payloadStart = raf.filePointer
                            val payloadRemaining = segLen - 2
                            if (payloadStart + payloadRemaining > len) return "JPEG_TRUNCATED_SEGMENT"
                            if (isSof(marker)) {
                                if (payloadRemaining < 5) return "JPEG_BAD_SOF"
                                raf.read() // precision
                                val h = readU16()
                                val w = readU16()
                                if (w <= 0 || h <= 0) return "JPEG_BAD_SOF_DIMENSIONS"
                                width = w
                                height = h
                                foundSof = true
                                raf.seek(payloadStart + payloadRemaining)
                            } else if (marker == 0xDA) {
                                foundSos = true
                                break@loop
                            } else {
                                raf.seek(payloadStart + payloadRemaining)
                            }
                        }
                    }
                }

                if (!foundSof) return "JPEG_NO_SOF"
                if (!foundSos) return "JPEG_NO_SOS"
                if (len < 2L) return "JPEG_TRUNCATED"
                raf.seek(len - 2L)
                val e0 = raf.read()
                val e1 = raf.read()
                if (e0 != 0xFF || e1 != 0xD9) return "JPEG_NO_EOI"
                if (expectedWidth > 0 && expectedHeight > 0 &&
                    (width != expectedWidth || height != expectedHeight)
                ) {
                    return "JPEG_DIMENSION_MISMATCH:${width}x${height}!=${expectedWidth}x${expectedHeight}"
                }
                return null
            }
        } catch (t: Throwable) {
            return "JPEG_VALIDATE_EXCEPTION:" + t.javaClass.simpleName
        }
    }

    private fun isSof(marker: Int): Boolean =
        marker in 0xC0..0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC
}

data class ExportWriteOutcome(
    val success: Boolean,
    val committed: Boolean = false,
    val bytesWritten: Long = 0L,
    val error: String? = null
)

/**
 * R11 B-3：同目錄暫存 → encode 成功 → 驗證可解碼/尺寸 → 取消檢查 → 原子提交。
 * 任何失敗或取消都只刪除自己建立的暫存檔，保留原片與既有成片。
 */
object ExportAtomicWriter {
    fun writeAtomically(
        target: File,
        cancelled: () -> Boolean = { false },
        expectedWidth: Int = 0,
        expectedHeight: Int = 0,
        postProcess: (File) -> Unit = {},
        validate: (File) -> String? = { f ->
            JpegOutputValidator.validate(f, expectedWidth, expectedHeight)
        },
        encode: (File) -> Boolean
    ): ExportWriteOutcome {
        if (cancelled()) return ExportWriteOutcome(false, error = "CANCELLED")
        val dest = target.absoluteFile
        if (dest.exists() && dest.isDirectory) return ExportWriteOutcome(false, error = "TARGET_IS_DIRECTORY")
        val temp = createTempFile(dest) ?: return ExportWriteOutcome(false, error = "TEMP_CREATE_FAILED")
        try {
            val encoded = try {
                encode(temp)
            } catch (t: Throwable) {
                return ExportWriteOutcome(false, error = "ENCODE_THROW:" + t.javaClass.simpleName)
            }
            if (!encoded) return ExportWriteOutcome(false, error = "ENCODE_FALSE")
            if (cancelled()) return ExportWriteOutcome(false, error = "CANCELLED")
            if (!temp.exists() || temp.length() <= 0L) return ExportWriteOutcome(false, error = "EMPTY_OUTPUT")
            try {
                postProcess(temp)
            } catch (t: Throwable) {
                return ExportWriteOutcome(false, error = "POST_PROCESS_THROW:" + t.javaClass.simpleName)
            }
            if (cancelled()) return ExportWriteOutcome(false, error = "CANCELLED")
            if (!temp.exists() || temp.length() <= 0L) return ExportWriteOutcome(false, error = "EMPTY_OUTPUT")
            val validationError = try {
                validate(temp)
            } catch (t: Throwable) {
                "VALIDATE_THROW:" + t.javaClass.simpleName
            }
            if (validationError != null) {
                return ExportWriteOutcome(false, error = "VALIDATION_FAILED:$validationError")
            }
            if (cancelled()) return ExportWriteOutcome(false, error = "CANCELLED")
            return commitTemp(temp, dest)
        } finally {
            if (temp.exists()) {
                try {
                    temp.delete()
                } catch (_: Throwable) {
                }
            }
        }
    }

    /** 供原生 exportJpeg 先寫入暫存後，共用驗證＋取消＋原子提交。 */
    fun commitExistingTemp(
        target: File,
        temp: File,
        expectedWidth: Int = 0,
        expectedHeight: Int = 0,
        cancelled: () -> Boolean = { false },
        postProcess: (File) -> Unit = {},
        validate: (File) -> String? = { f ->
            JpegOutputValidator.validate(f, expectedWidth, expectedHeight)
        }
    ): ExportWriteOutcome {
        val dest = target.absoluteFile
        try {
            if (cancelled()) return ExportWriteOutcome(false, error = "CANCELLED")
            if (dest.exists() && dest.isDirectory) return ExportWriteOutcome(false, error = "TARGET_IS_DIRECTORY")
            if (!temp.exists() || temp.length() <= 0L) return ExportWriteOutcome(false, error = "EMPTY_OUTPUT")
            try {
                postProcess(temp)
            } catch (t: Throwable) {
                return ExportWriteOutcome(false, error = "POST_PROCESS_THROW:" + t.javaClass.simpleName)
            }
            if (cancelled()) return ExportWriteOutcome(false, error = "CANCELLED")
            if (!temp.exists() || temp.length() <= 0L) return ExportWriteOutcome(false, error = "EMPTY_OUTPUT")
            val validationError = try {
                validate(temp)
            } catch (t: Throwable) {
                "VALIDATE_THROW:" + t.javaClass.simpleName
            }
            if (validationError != null) {
                return ExportWriteOutcome(false, error = "VALIDATION_FAILED:$validationError")
            }
            if (cancelled()) return ExportWriteOutcome(false, error = "CANCELLED")
            return commitTemp(temp, dest)
        } finally {
            if (temp.exists()) {
                try {
                    temp.delete()
                } catch (_: Throwable) {
                }
            }
        }
    }

    fun createTempFile(target: File): File? {
        return try {
            val dest = target.absoluteFile
            val parent = dest.parentFile ?: return null
            if (!parent.exists() && !parent.mkdirs() && !parent.exists()) return null
            File.createTempFile(".${dest.name}.", ".tmp", parent)
        } catch (_: Throwable) {
            null
        }
    }

    private fun commitTemp(temp: File, dest: File): ExportWriteOutcome {
        val size = try {
            temp.length()
        } catch (_: Throwable) {
            0L
        }
        return try {
            try {
                Files.move(
                    temp.toPath(),
                    dest.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temp.toPath(), dest.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            ExportWriteOutcome(true, committed = true, bytesWritten = size)
        } catch (t: Throwable) {
            ExportWriteOutcome(false, error = "COMMIT_FAILED:" + t.javaClass.simpleName)
        }
    }
}
