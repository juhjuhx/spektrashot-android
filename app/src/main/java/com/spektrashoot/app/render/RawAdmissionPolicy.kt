package com.spektrashoot.app.render

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.ArrayDeque
import java.util.concurrent.atomic.AtomicLong

/**
 * RAW 解碼前的幾何與記憶體准入（#43 8179431539 acceptance 項目 b、8183898749）。
 *
 * 幾何來源（依序）：
 *  1. **LibRaw metadata-only open**（`nativeProbeGeometry`）：`libraw_open_file` 只解析
 *     中繼資料、不解拜耳、不配置像素緩衝；回傳 `raw_width × raw_height`（若為 0 才退回
 *     `width × height`），open 後立即 `libraw_close`。這是與後續真正解碼相同來源的幾何，
 *     不會把 DNG IFD0 的嵌入小預覽當成 full RAW。
 *  2. 只有在 native 函式不存在時（JVM 單元測試／未連結 LibRaw 的建置）才退回嚴格
 *     有界的 TIFF/DNG IFD 樹解析：走訪 IFD0 → SubIFD(330/0x014A) → Exif(0x8769) →
 *     next IFD 鏈，深度/數量/位移/型別/cycle 全部檢查，**取所有 IFD 中面積最大的**
 *     (width, height)，因此「IFD0 小預覽 + SubIFD 大 RAW」會以 full RAW 面積准入。
 *     若 native 已連結但 LibRaw metadata open 失敗，直接拒絕（不回退猜測）。
 *
 * 記憶體語意（誠實界線）：
 *  - [estimatePeakBytes] 是 **ingress 下界**（LibRaw demosaic image 8 B/px + packed
 *    linear float RGB 12 B/px），不是 whole-pipeline 峰值；native session copy、
 *    bitmap、driver、既有快取與其他並行工作不在內。[ESTIMATE_SEMANTICS] 明確標示。
 *  - [RawReservation] 追蹤「目前所有仍存活的 RAW 產物」的 sustained packed buffer
 *    （12 B/px）與解碼瞬間的 ingress 保留，依 ceiling 做 CAS 式保留/釋放；解碼完成
 *    後由 caller 保留 sustained、釋放時歸還。真正的 12/50MP 實測與係數校正仍為
 *    DEVICE_PENDING（不得以本估算宣稱實測峰值）。
 *  - 所有算術使用 checked/saturating 運算：溢位一律視為超過 ceiling（拒絕），
 *    位移/計數以 Long 檢查後才轉 Int。
 *
 *   - preview 拒絕 → 不解碼 RAW，直接走既有 FAST 退路（誠實標示 RAW_ADMISSION 原因）
 *   - export 拒絕 → 不解碼、不靜默降級；回報可見失敗並保留原檔
 */
object RawAdmissionPolicy {

    /** LibRaw demosaic 後 image：16-bit × 4 通道。 */
    const val RAW_IMAGE_BYTES_PER_PIXEL: Long = 8L

    /** nativeCopyLinearRgb 的 packed float RGB：3 × float32。 */
    const val PACKED_RGB_BYTES_PER_PIXEL: Long = 12L

    const val REASON_CANCELLED = "RAW_ADMISSION:CANCELLED"
    const val REASON_BAD_GEOMETRY = "RAW_ADMISSION:BAD_GEOMETRY"
    const val REASON_METADATA_UNAVAILABLE = "RAW_ADMISSION:METADATA_UNAVAILABLE"
    const val REASON_RESERVATION_DENIED = "RAW_ADMISSION:RESERVATION_DENIED"
    const val REASON_LOAD_FAILED = "RAW_ADMISSION:LOAD_FAILED"
    const val REASON_GEOMETRY_MISMATCH = "RAW_ADMISSION:GEOMETRY_MISMATCH"

    /** 明確標示：這個估算不是 whole-pipeline 峰值（實測校正前不可對外宣稱）。 */
    const val ESTIMATE_SEMANTICS = "INGRESS_LOWER_BOUND_NOT_PIPELINE_PEAK"

    /** 單邊合法上限；TIFF LONG 可到 2^32-1，但超過此值的幾何視為損毀。 */
    const val MAX_DIMENSION = 100_000

    private const val MAX_IFD_ENTRIES = 2048
    private const val MAX_IFDS = 32
    private const val MAX_IFD_DEPTH = 8
    private const val MAX_SUBIFD_ARRAY = 16

    /** 嚴格解析最多讀取的位元組數（避免把 50MP 整個檔讀進 heap）。 */
    private const val MAX_HEADER_BYTES = 8L * 1024L * 1024L

    data class Size(val width: Int, val height: Int)

    data class Decision(
        val admitted: Boolean,
        val estimatedBytes: Long,
        val reason: String?
    )

    /**
     * 解碼瞬間的 ingress 保留（LibRaw image + packed buffer 同時存在）下界，saturating。
     * 幾何不合法回傳 0。
     */
    fun estimatePeakBytes(width: Int, height: Int): Long {
        if (!validDimension(width) || !validDimension(height)) return 0L
        val pixels = try {
            Math.multiplyExact(width.toLong(), height.toLong())
        } catch (_: ArithmeticException) {
            return Long.MAX_VALUE
        }
        val perPixel = RAW_IMAGE_BYTES_PER_PIXEL + PACKED_RGB_BYTES_PER_PIXEL
        return try {
            Math.multiplyExact(pixels, perPixel)
        } catch (_: ArithmeticException) {
            Long.MAX_VALUE
        }
    }

    /** 解碼完成後 caller 仍持有的 packed float RGB buffer（12 B/px）sustained 下界。 */
    fun estimateSustainedPackedBytes(width: Int, height: Int): Long {
        if (!validDimension(width) || !validDimension(height)) return 0L
        val pixels = try {
            Math.multiplyExact(width.toLong(), height.toLong())
        } catch (_: ArithmeticException) {
            return Long.MAX_VALUE
        }
        return try {
            Math.multiplyExact(pixels, PACKED_RGB_BYTES_PER_PIXEL)
        } catch (_: ArithmeticException) {
            Long.MAX_VALUE
        }
    }

    fun validDimension(value: Int): Boolean = value in 1..MAX_DIMENSION

    /**
     * M01：RAW ingress 的單一 [AllocationPlan]（與 process-wide ledger 共用）。
     *
     * - nativeBytes = LibRaw demosaic image 8 B/px（decode/copy 期間的尖峰，完成後釋放）。
     * - retainedBytes = packed float RGB 12 B/px（copy 後仍持續持有）。
     * - javaBytes = 0（direct buffer 不在 JVM heap）。
     * - gpuBytesOrUnknown = null（沒有可觀測 GPU 記憶體 API，不冒充已知）。
     *
     * 兩項合計 20 B/px 恰為 ingress 下界（不是 whole-pipeline 峰值）；任何溢位回 null 拒絕。
     */
    fun allocationPlan(
        width: Int,
        height: Int,
        stage: String = "raw_ingress",
        qualityTier: MemoryQualityTier = MemoryQualityTier.FULL
    ): AllocationPlan? {
        if (!validDimension(width) || !validDimension(height)) return null
        val pixels = try {
            Math.multiplyExact(width.toLong(), height.toLong())
        } catch (_: ArithmeticException) {
            return null
        }
        val native = try {
            Math.multiplyExact(pixels, RAW_IMAGE_BYTES_PER_PIXEL)
        } catch (_: ArithmeticException) {
            return null
        }
        val retained = try {
            Math.multiplyExact(pixels, PACKED_RGB_BYTES_PER_PIXEL)
        } catch (_: ArithmeticException) {
            return null
        }
        return AllocationPlan(
            stage = stage,
            width = width,
            height = height,
            javaBytes = 0L,
            nativeBytes = native,
            gpuBytesOrUnknown = null,
            retainedBytes = retained,
            qualityTier = qualityTier
        )
    }

    /**
     * @param cancelled 呼叫端是否已取消（拒絕且不解碼）
     * @param ceilingBytes 當次可用於單次 RAW ingress 的預算（裝置 effective ceiling）
     * @param reservedBytes 已經由 [RawReservation] 保留中的位元組（其他存活 RAW 產物）
     */
    fun decide(
        width: Int,
        height: Int,
        ceilingBytes: Long,
        cancelled: Boolean = false,
        reservedBytes: Long = 0L
    ): Decision {
        val estimate = estimatePeakBytes(width, height)
        if (cancelled) return Decision(false, estimate, REASON_CANCELLED)
        if (!validDimension(width) || !validDimension(height) || ceilingBytes <= 0L) {
            return Decision(false, estimate, REASON_BAD_GEOMETRY)
        }
        if (estimate == 0L) return Decision(false, 0L, REASON_BAD_GEOMETRY)
        val reserved = if (reservedBytes > 0L) reservedBytes else 0L
        val available = if (reserved >= ceilingBytes) 0L else ceilingBytes - reserved
        if (estimate == Long.MAX_VALUE || available <= 0L) {
            return Decision(false, estimate, "RAW_ADMISSION:OVER_CEILING_${ceilingBytes}")
        }
        if (estimate > available) {
            return Decision(false, estimate, "RAW_ADMISSION:OVER_CEILING_${ceilingBytes}")
        }
        return Decision(true, estimate, null)
    }

    /**
     * 從 DNG/TIFF 讀 full RAW 幾何，不 decode 像素。
     *
     * 有 LibRaw 時以 metadata-only open 為權威（失敗即拒絕，回 null）。
     * 無 native 函式時（JVM 測試）才退回有界、strict 的 IFD 樹解析。
     * 任何不確定、損毀、超界、cycle 都回 null（呼叫端拒絕解碼、保留原檔）。
     */
    fun readGeometry(file: File): Size? {
        if (!file.isFile || file.length() < 8L) return null
        var nativeUnavailable = false
        val probed: Size? = try {
            val out = IntArray(2)
            val ok = nativeProbeGeometry(file.absolutePath, out)
            if (ok == 1 && validDimension(out[0]) && validDimension(out[1])) {
                Size(out[0], out[1])
            } else {
                null
            }
        } catch (_: UnsatisfiedLinkError) {
            nativeUnavailable = true
            null
        } catch (_: Throwable) {
            return null
        }
        if (!nativeUnavailable) return probed
        return readGeometryStrict(file)
    }

    /** 嚴格有界 TIFF 解析（只在 native metadata probe 不可用時使用）。 */
    private fun readGeometryStrict(file: File): Size? {
        if (!file.isFile || file.length() < 8L) return null
        val toRead = minOf(file.length(), MAX_HEADER_BYTES).toInt()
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

    /**
     * 純位元組解析（JVM 單元測試可直接餵合成 TIFF）。
     *
     * 走訪完整 IFD 樹（IFD0、next 鏈、SubIFD 330/0x014A、Exif 0x8769），
     * 選出**面積最大**的 width×height。任何越界、型別錯誤、計數/位移溢位、
     * 重複 offset（cycle）都回 null（strict，不猜測）。
     */
    fun parseGeometry(bytes: ByteArray, length: Int = bytes.size): Size? {
        if (length < 8 || length > bytes.size) return null
        val byteOrder = when {
            bytes[0] == 'I'.code.toByte() && bytes[1] == 'I'.code.toByte() -> ByteOrder.LITTLE_ENDIAN
            bytes[0] == 'M'.code.toByte() && bytes[1] == 'M'.code.toByte() -> ByteOrder.BIG_ENDIAN
            else -> return null
        }
        val buf = ByteBuffer.wrap(bytes, 0, length).order(byteOrder)
        // TIFF header: bytes 0..1 = II/MM, bytes 2..3 = 42.
        if (u16(buf, 2) != 42) return null
        val ifd0 = u32(buf, 4)
        if (ifd0 < 8L || ifd0 + 2L > length) return null

        val queue = ArrayDeque<Pair<Long, Int>>()
        val visited = HashSet<Long>()
        queue.add(ifd0 to 0)
        var best: Size? = null
        var bestArea = 0L

        while (queue.isNotEmpty()) {
            val (offL, depth) = queue.removeFirst()
            if (depth > MAX_IFD_DEPTH) return null
            if (offL < 8L || offL + 2L > length) return null
            if (!visited.add(offL)) return null
            if (visited.size > MAX_IFDS) return null
            val off = offL.toInt()
            val count = u16(buf, off)
            if (count > MAX_IFD_ENTRIES) return null
            val entriesEnd = offL + 2L + count.toLong() * 12L
            if (entriesEnd + 4L > length) return null

            var width = 0
            var height = 0
            for (i in 0 until count) {
                val pos = (offL + 2L + i.toLong() * 12L).toInt()
                val tag = u16(buf, pos)
                val type = u16(buf, pos + 2)
                val cnt = u32(buf, pos + 4)
                when (tag) {
                    256, 257 -> {
                        if (cnt != 1L) return null
                        val value = when (type) {
                            3 -> u16(buf, pos + 8)                     // SHORT
                            4 -> {
                                val v = u32(buf, pos + 8)             // LONG
                                if (v > MAX_DIMENSION.toLong()) return null
                                v.toInt()
                            }
                            else -> return null
                        }
                        if (tag == 256) width = value else height = value
                    }
                    330, 0x014A, 0x8769 -> {
                        // SubIFDs / Exif IFD: type LONG(4) or IFD(13), 1..MAX entries.
                        if (type != 4 && type != 13) return null
                        if (cnt <= 0L || cnt > MAX_SUBIFD_ARRAY.toLong()) return null
                        val valueOrOffset = u32(buf, pos + 8)
                        if (cnt == 1L) {
                            if (valueOrOffset < 8L || valueOrOffset + 2L > length) return null
                            queue.add(valueOrOffset to depth + 1)
                        } else {
                            val bytesNeeded = cnt * 4L
                            if (valueOrOffset < 8L || valueOrOffset + bytesNeeded > length) return null
                            for (k in 0 until cnt.toInt()) {
                                val childOff = (valueOrOffset + k.toLong() * 4L).toInt()
                                val child = u32(buf, childOff)
                                if (child < 8L || child + 2L > length) return null
                                queue.add(child to depth + 1)
                            }
                        }
                    }
                }
            }
            if (validDimension(width) && validDimension(height)) {
                val area = width.toLong() * height.toLong()
                if (area > bestArea) {
                    bestArea = area
                    best = Size(width, height)
                }
            }
            val next = u32(buf, entriesEnd.toInt())
            if (next != 0L) {
                if (next < 8L || next + 2L > length) return null
                queue.add(next to depth)
            }
        }
        return best
    }

    private fun u16(buf: ByteBuffer, offset: Int): Int = buf.getShort(offset).toInt() and 0xFFFF

    private fun u32(buf: ByteBuffer, offset: Int): Long = buf.getInt(offset).toLong() and 0xFFFFFFFFL

    /**
     * M01：統一的 process-wide 預算 ledger 取代原本獨立計數的 RawReservation。
     *
     * 此 shim 保留既有 API/source 契約（測試、診斷用），但保留量本體是
     * [MemoryBudgetController.reservedBytes]；新程式碼一律使用
     * [MemoryBudgetController.reserve] 取得 [ReservationLease]。
     */
    object RawReservation {
        fun tryReserve(bytes: Long, ceilingBytes: Long): Boolean =
            MemoryBudgetController.tryReserveLegacy(bytes, ceilingBytes)

        fun release(bytes: Long) {
            MemoryBudgetController.releaseLegacy(bytes)
        }

        fun currentBytes(): Long = MemoryBudgetController.reservedBytes()

        fun reset() {
            MemoryBudgetController.resetReservationsForTesting()
        }
    }

    /** LibRaw metadata-only open：解析 full RAW 幾何後立即 close，不解像素。 */
    @JvmStatic
    external fun nativeProbeGeometry(path: String, outDimensions: IntArray): Int

    init {
        try {
            System.loadLibrary("spektrafilm_engine")
        } catch (_: UnsatisfiedLinkError) {
            // JVM / host without native lib: readGeometry falls back to strict TIFF parse.
        }
    }
}
