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
 */
object RawInputModule {

    /** DNG 的識別碼，對應 TIFF IFD0 的 NewSubfileType 與 DNGVersion。 */
    private const val MAGIC_MM = 0x4D4D  // "MM" 大端
    private const val MAGIC_II = 0x4949  // "II" 小端
    private val DNG_VERSION_TAG = 0xC612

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
                val byteOrder = raf.readUnsignedShort()
                if (byteOrder != MAGIC_MM && byteOrder != MAGIC_II) {
                    return ProbeResult.NotDng("NOT_TIFF_HEADER")
                }
                // 42 是標準 TIFF 魔術數字；DNG 必須先是合法 TIFF。
                val magic = raf.readUnsignedShort()
                if (magic != 42) {
                    return ProbeResult.NotDng("NOT_TIFF_MAGIC_$magic")
                }
                // 檢查第一段 IFD 是否含 DNGVersion (0xC612)。
                val ifdOffset = raf.readInt().toLong() and 0xFFFFFFFFL
                if (ifdOffset <= 0 || ifdOffset >= file.length()) {
                    return ProbeResult.NotDng("BAD_IFD_OFFSET")
                }
                raf.seek(ifdOffset)
                val count = raf.readUnsignedShort()
                var hasDngVersion = false
                var width = 0
                var height = 0
                var bitDepth = 0
                repeat(count) {
                    val tag = raf.readUnsignedShort()
                    val type = raf.readUnsignedShort()
                    raf.readInt() // count
                    val valueBytes = ByteArray(4)
                    raf.readFully(valueBytes)
                    val value = when (byteOrder) {
                        MAGIC_II -> (valueBytes[0].toInt() and 0xFF) or
                            ((valueBytes[1].toInt() and 0xFF) shl 8) or
                            ((valueBytes[2].toInt() and 0xFF) shl 16) or
                            ((valueBytes[3].toInt() and 0xFF) shl 24)
                        else -> ((valueBytes[0].toInt() and 0xFF) shl 24) or
                            ((valueBytes[1].toInt() and 0xFF) shl 16) or
                            ((valueBytes[2].toInt() and 0xFF) shl 8) or
                            (valueBytes[3].toInt() and 0xFF)
                    }
                    when (tag) {
                        DNG_VERSION_TAG -> hasDngVersion = true
                        0x0100 -> width = decodeShortValue(type, valueBytes, byteOrder)
                        0x0101 -> height = decodeShortValue(type, valueBytes, byteOrder)
                        0x0102 -> if (type == 3) bitDepth = value and 0xFFFF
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

    private fun decodeShortValue(type: Int, bytes: ByteArray, order: Int): Int {
        if (type != 3 || bytes.size < 2) return 0
        return if (order == MAGIC_II) {
            (bytes[0].toInt() and 0xFF) or ((bytes[1].toInt() and 0xFF) shl 8)
        } else {
            ((bytes[0].toInt() and 0xFF) shl 8) or (bytes[1].toInt() and 0xFF)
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
