package com.spektrashoot.app.camera

import java.io.File
import java.io.RandomAccessFile

/**
 * RawInput 模組：判斷一個檔案是不是「真的」DNG，並讀出感測器尺寸。
 *
 * 為什麼需要獨立模組（R8.4 硬性要求）：
 *  RAW 管線與 JPEG 管線的資料性質完全不同。JPEG 已經被 OEM ISP 做過
 *  去馬賽克、白平衡、色彩轉換、銳化與壓縮；把它當線性 RAW 再送進
 *  SpektraLab 會得到重複處理的錯誤顏色。這個模組是那道邊界：
 *  只有通過 TIFF/DNG 魔術數字檢查的檔案才會被標記為 RawInput，
 *  其餘（包含被改名成 .dng 的 JPEG）一律拒絕。
 *
 * 這個類別刻意只依賴 java.io，可以在 JVM 單元測試中直接驗證。
 *
 * M4 修正：Android DngCreator 寫出的是 **little-endian ("II") TIFF**。
 * 舊版用 RandomAccessFile.readUnsignedShort()/readInt()（固定 big-endian）
 * 讀 IFD offset 與 magic，會把真實 DNG 誤判為 NOT_TIFF_MAGIC / BAD_IFD_OFFSET。
 * 現在所有多位元組讀取都依檔頭的 byte order 解碼。
 */
object RawInputModule {

    /** DNG 的識別碼，對應 TIFF IFD0 的 NewSubfileType 與 DNGVersion。 */
    private const val MAGIC_MM = 0x4D4D  // "MM" 大端
    private const val MAGIC_II = 0x4949  // "II" 小端
    private const val DNG_VERSION_TAG = 0xC612
    private const val TAG_IMAGE_WIDTH = 0x0100
    private const val TAG_IMAGE_LENGTH = 0x0101
    private const val TAG_BITS_PER_SAMPLE = 0x0102

    sealed class ProbeResult {
        /** 合格的 DNG。 */
        data class ValidDng(
            val width: Int,
            val height: Int,
            val bitDepth: Int,
            val isRaw: Boolean,
            val make: String?,
            val model: String?
        ) : ProbeResult()

        /** 明確不是 DNG，附上原因。 */
        data class NotDng(val reason: String) : ProbeResult()

        /** 檔頭是 DNG 但讀取失敗（截斷、權限、損毀）。 */
        data class Unreadable(val reason: String) : ProbeResult()
    }

    /** 純檔案標頭判斷；不解碼像素，可在任意執行緒呼叫。 */
    fun probe(file: File): ProbeResult {
        if (!file.exists() || !file.isFile) {
            return ProbeResult.NotDng("FILE_MISSING")
        }
        if (file.length() < 16) {
            return ProbeResult.NotDng("TOO_SMALL")
        }
        return try {
            RandomAccessFile(file, "r").use { raf ->
                // Byte-order marker 是兩個對稱位元組（MM / II），與端序無關。
                val b0 = raf.readUnsignedByte()
                val b1 = raf.readUnsignedByte()
                val byteOrder = (b0 shl 8) or b1
                if (byteOrder != MAGIC_MM && byteOrder != MAGIC_II) {
                    return ProbeResult.NotDng("NOT_TIFF_HEADER")
                }
                val littleEndian = byteOrder == MAGIC_II

                // 42 是標準 TIFF 魔術數字；DNG 必須先是合法 TIFF。
                val magic = readU16(raf, littleEndian)
                if (magic != 42) {
                    return ProbeResult.NotDng("NOT_TIFF_MAGIC_$magic")
                }
                // 檢查第一段 IFD 是否含 DNGVersion (0xC612)。
                val ifdOffset = readU32(raf, littleEndian)
                if (ifdOffset <= 0 || ifdOffset >= file.length()) {
                    return ProbeResult.NotDng("BAD_IFD_OFFSET")
                }
                raf.seek(ifdOffset)
                val count = readU16(raf, littleEndian)
                var hasDngVersion = false
                var width = 0
                var height = 0
                var bitDepth = 0
                repeat(count) {
                    val tag = readU16(raf, littleEndian)
                    val type = readU16(raf, littleEndian)
                    readU32(raf, littleEndian) // count of values (unused; inline values only)
                    val valueBytes = ByteArray(4)
                    raf.readFully(valueBytes)
                    when (tag) {
                        DNG_VERSION_TAG -> hasDngVersion = true
                        TAG_IMAGE_WIDTH -> width = inlineValue(type, valueBytes, littleEndian)
                        TAG_IMAGE_LENGTH -> height = inlineValue(type, valueBytes, littleEndian)
                        TAG_BITS_PER_SAMPLE -> bitDepth = inlineValue(type, valueBytes, littleEndian)
                    }
                }
                if (!hasDngVersion) {
                    return ProbeResult.NotDng("TIFF_WITHOUT_DNG_VERSION")
                }
                ProbeResult.ValidDng(
                    width = width,
                    height = height,
                    bitDepth = bitDepth,
                    isRaw = bitDepth >= 8,
                    make = null,
                    model = null
                )
            }
        } catch (e: Throwable) {
            ProbeResult.Unreadable("${e.javaClass.simpleName}: ${e.message}")
        }
    }

    /** 依 byte order 讀 16-bit unsigned。 */
    private fun readU16(raf: RandomAccessFile, littleEndian: Boolean): Int {
        val a = raf.readUnsignedByte()
        val b = raf.readUnsignedByte()
        return if (littleEndian) (a or (b shl 8)) else ((a shl 8) or b)
    }

    /** 依 byte order 讀 32-bit unsigned（回傳 Long 避免符號問題）。 */
    private fun readU32(raf: RandomAccessFile, littleEndian: Boolean): Long {
        val a = raf.readUnsignedByte().toLong()
        val b = raf.readUnsignedByte().toLong()
        val c = raf.readUnsignedByte().toLong()
        val d = raf.readUnsignedByte().toLong()
        return if (littleEndian) {
            a or (b shl 8) or (c shl 16) or (d shl 24)
        } else {
            (a shl 24) or (b shl 16) or (c shl 8) or d
        }
    }

    /**
     * 解讀 TIFF IFD 的 4-byte inline value 欄位。
     * type 3 = SHORT（值在低/高位 2 bytes，依端序），type 4 = LONG（4 bytes）。
     * count > 1 時值會是指向別處的 offset，此處刻意不處理（DNG IFD0 的
     * 寬高/位元深皆為單一 inline 值）。
     */
    private fun inlineValue(type: Int, bytes: ByteArray, littleEndian: Boolean): Int {
        fun u(i: Int) = bytes[i].toInt() and 0xFF
        return when (type) {
            3 -> if (littleEndian) u(0) or (u(1) shl 8) else (u(0) shl 8) or u(1)
            4 -> if (littleEndian) {
                u(0) or (u(1) shl 8) or (u(2) shl 16) or (u(3) shl 24)
            } else {
                (u(0) shl 24) or (u(1) shl 16) or (u(2) shl 8) or u(3)
            }
            else -> 0
        }
    }

    /** 便利判斷，供 UI 決定是否顯示 RAW 標籤。 */
    fun isValidDng(file: File): Boolean = probe(file) is ProbeResult.ValidDng

    /**
     * 把 DNG 轉成可供 SpektraLab 使用的解碼來源檔。
     *
     * 目前階段：DNG 由 Android 的點陣解碼器讀取（Sensor RAW 的黑位與白平衡
     * 已由 DngCreator 寫入 DNG metadata，解碼器會依 metadata 還原成 sRGB）。
     * 這是誠實的「RAW 有被使用、但尚未走線性 RGB 自訂 ISP」狀態，
     * 標記為 RAW_STAGE_SRGB_DECODE，避免被誤認為完整的線性 RAW 管線。
     */
    fun describePipelineStage(probe: ProbeResult): String = when (probe) {
        is ProbeResult.ValidDng -> if (probe.bitDepth >= 10) "RAW_STAGE_SRGB_DECODE" else "RAW_STAGE_LOW_BITDEPTH"
        is ProbeResult.NotDng -> "REJECTED_NOT_RAW"
        is ProbeResult.Unreadable -> "UNREADABLE"
    }
}
