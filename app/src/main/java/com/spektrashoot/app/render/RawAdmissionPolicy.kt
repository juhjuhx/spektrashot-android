package com.spektrashoot.app.render

import java.io.File
import java.io.RandomAccessFile

/**
 * RAW 解碼前的幾何與記憶體准入（#43 8179431539 acceptance 項目 b）。
 *
 * 在呼叫 LibRaw 之前先讀 DNG/TIFF 標頭（ImageWidth/ImageLength，不 decode pixels），
 * 用幾何估算峰值 native 需求，再對照裝置當次預算決定是否准入：
 *
 *   - preview 拒絕 → 不解碼 RAW，直接走既有 FAST 退路（誠實標示 RAW_ADMISSION 原因）
 *   - export 拒絕 → 不解碼、不靜默降級；回報可見失敗並保留原檔
 *
 * 估算峰值 = LibRaw demosaic 16-bit 4ch image（8 B/px）+ packed linear float RGB
 * direct buffer（12 B/px）同時存在 = 20 B/px。這是下界，不低估。
 */
object RawAdmissionPolicy {

    /** LibRaw demosaic 後 image：16-bit × 4 通道。 */
    const val RAW_IMAGE_BYTES_PER_PIXEL: Long = 8L

    /** nativeCopyLinearRgb 的 packed float RGB：3 × float32。 */
    const val PACKED_RGB_BYTES_PER_PIXEL: Long = 12L

    const val REASON_CANCELLED = "RAW_ADMISSION:CANCELLED"
    const val REASON_BAD_GEOMETRY = "RAW_ADMISSION:BAD_GEOMETRY"

    data class Size(val width: Int, val height: Int)

    data class Decision(
        val admitted: Boolean,
        val estimatedBytes: Long,
        val reason: String?
    )

    fun estimatePeakBytes(width: Int, height: Int): Long {
        if (width <= 0 || height <= 0) return 0L
        val pixels = width.toLong() * height.toLong()
        return pixels * (RAW_IMAGE_BYTES_PER_PIXEL + PACKED_RGB_BYTES_PER_PIXEL)
    }

    /**
     * @param cancelled 呼叫端是否已取消（拒絕且不解碼）
     * @param ceilingBytes 當次可用於單次 RAW ingress 的預算（裝置 effective ceiling）
     */
    fun decide(
        width: Int,
        height: Int,
        ceilingBytes: Long,
        cancelled: Boolean = false
    ): Decision {
        if (cancelled) return Decision(false, estimatePeakBytes(width, height), REASON_CANCELLED)
        if (width <= 0 || height <= 0 || ceilingBytes <= 0L) {
            return Decision(false, estimatePeakBytes(width, height), REASON_BAD_GEOMETRY)
        }
        val estimate = estimatePeakBytes(width, height)
        if (estimate > ceilingBytes) {
            return Decision(false, estimate, "RAW_ADMISSION:OVER_CEILING_${ceilingBytes}")
        }
        return Decision(true, estimate, null)
    }

    /**
     * 從 DNG/TIFF 標頭讀幾何，不 decode 像素。
     * 只讀前 128 KB；找不到、格式不支援或損毀回傳 null（呼叫端視為不可准入）。
     */
    fun readGeometry(file: File): Size? {
        if (!file.isFile || file.length() < 8L) return null
        val toRead = minOf(file.length(), 128L * 1024L).toInt()
        return try {
            val bytes = ByteArray(toRead)
            RandomAccessFile(file, "r").use { raf ->
                var off = 0
                while (off < toRead) {
                    val n = raf.read(bytes, off, toRead - off)
                    if (n <= 0) break
                    off += n
                }
                if (off < 8) return null
                parseGeometry(bytes, off)
            }
        } catch (_: Throwable) {
            null
        }
    }

    /** 純位元組解析（JVM 單元測試可直接餵合成 TIFF）。 */
    fun parseGeometry(bytes: ByteArray, length: Int = bytes.size): Size? {
        if (length < 8) return null
        val byteOrder = when {
            bytes[0] == 'I'.code.toByte() && bytes[1] == 'I'.code.toByte() -> java.nio.ByteOrder.LITTLE_ENDIAN
            bytes[0] == 'M'.code.toByte() && bytes[1] == 'M'.code.toByte() -> java.nio.ByteOrder.BIG_ENDIAN
            else -> return null
        }
        val buf = java.nio.ByteBuffer.wrap(bytes, 0, length).order(byteOrder)
        buf.short // TIFF 位元組順序魔術數（II/MM 已由 byteOrder 確認）
        if (buf.short.toInt() and 0xFFFF != 42) return null
        val ifdOffset = buf.getInt(4)
        if (ifdOffset < 8 || ifdOffset + 2 > length) return null
        val entryCount = buf.getShort(ifdOffset).toInt() and 0xFFFF
        var width = 0
        var height = 0
        for (i in 0 until entryCount) {
            val pos = ifdOffset + 2 + i * 12
            if (pos + 12 > length) break
            val tag = buf.getShort(pos).toInt() and 0xFFFF
            if (tag != 256 && tag != 257) continue
            val type = buf.getShort(pos + 2).toInt() and 0xFFFF
            val value = when (type) {
                3 -> buf.getShort(pos + 8).toInt() and 0xFFFF   // SHORT
                4 -> buf.getInt(pos + 8)                          // LONG
                else -> 0
            }
            if (tag == 256) width = value else height = value
        }
        return if (width > 0 && height > 0) Size(width, height) else null
    }
}
