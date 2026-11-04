package com.spektrashoot.app

import com.spektrashoot.app.camera.RawInputModule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.FileOutputStream

/**
 * RawInputModule 真相表測試 — 特別验证 M4 的端序修复。
 *
 * Android DngCreator 写出的是 little-endian ("II") TIFF；旧版 probe() 用
 * RandomAccessFile.readInt()（固定大端）会把真 DNG 误判为 NOT_TIFF_MAGIC。
 * 这里同时构造 II 与 MM 两种 TIFF，确保两者都能被识别。
 */
class RawInputModuleTest {

    private fun temp(name: String): File =
        File.createTempFile("rawinput_$name", ".dng").also { it.deleteOnExit() }

    /**
     * 构造最小可辨识的 DNG/TIFF：
     *  header(8) + IFD entryCount(2) + 4 个 12-byte entries
     *  entries: DNGVersion(0xC612) / ImageWidth(0x0100) / ImageLength(0x0101) / BitsPerSample(0x0102)
     */
    private fun buildTiff(littleEndian: Boolean, width: Int, height: Int, bitDepth: Int, withDngVersion: Boolean): ByteArray {
        val b = java.io.ByteArrayOutputStream()
        fun u16(v: Int) {
            if (littleEndian) {
                b.write(v and 0xFF); b.write((v shr 8) and 0xFF)
            } else {
                b.write((v shr 8) and 0xFF); b.write(v and 0xFF)
            }
        }
        fun u32(v: Long) {
            if (littleEndian) {
                b.write((v and 0xFF).toInt()); b.write(((v shr 8) and 0xFF).toInt())
                b.write(((v shr 16) and 0xFF).toInt()); b.write(((v shr 24) and 0xFF).toInt())
            } else {
                b.write(((v shr 24) and 0xFF).toInt()); b.write(((v shr 16) and 0xFF).toInt())
                b.write(((v shr 8) and 0xFF).toInt()); b.write((v and 0xFF).toInt())
            }
        }
        fun entry(tag: Int, type: Int, count: Long, inline: ByteArray) {
            u16(tag); u16(type); u32(count); b.write(inline)
        }
        fun shortInline(v: Int, little: Boolean): ByteArray {
            val lo = v and 0xFF
            val hi = (v shr 8) and 0xFF
            return byteArrayOf(
                (if (little) lo else hi).toByte(),
                (if (little) hi else lo).toByte(),
                0, 0
            )
        }
        // byte-order marker 是对称位元组，与端序无关
        if (littleEndian) { b.write('I'.code); b.write('I'.code) } else { b.write('M'.code); b.write('M'.code) }
        u16(42)              // TIFF magic
        u32(8L)              // IFD0 offset
        u16(4)               // entry count
        entry(0xC612, 1, 4, byteArrayOf(1, 4, 0, 0))  // DNGVersion (存在与否由参数控制 tag 值)
        entry(0x0100, 3, 1, shortInline(width, littleEndian))
        entry(0x0101, 3, 1, shortInline(height, littleEndian))
        entry(0x0102, 3, 1, shortInline(bitDepth, littleEndian))
        val bytes = b.toByteArray()
        if (!withDngVersion) {
            // 把第一个 entry 的 tag 改成无关 tag (0x010F = Make)
            val tagOff = 10 // 8 header + 2 count
            if (littleEndian) {
                bytes[tagOff] = 0x0F; bytes[tagOff + 1] = 0x01
            } else {
                bytes[tagOff] = 0x01; bytes[tagOff + 1] = 0x0F
            }
        }
        return bytes
    }

    private fun write(bytes: ByteArray, name: String): File {
        val f = temp(name)
        FileOutputStream(f).use { it.write(bytes) }
        return f
    }

    @Test
    fun littleEndianDngIsRecognized() {
        val f = write(buildTiff(true, 4032, 3024, 12, true), "le_valid")
        val r = RawInputModule.probe(f)
        assertTrue("little-endian DNG 必须被识别，实际=$r", r is RawInputModule.ProbeResult.ValidDng)
        r as RawInputModule.ProbeResult.ValidDng
        assertEquals(4032, r.width)
        assertEquals(3024, r.height)
        assertEquals(12, r.bitDepth)
        assertTrue(r.isRaw)
    }

    @Test
    fun bigEndianDngIsRecognized() {
        val f = write(buildTiff(false, 4000, 3000, 16, true), "be_valid")
        val r = RawInputModule.probe(f)
        assertTrue("big-endian DNG 也必须被识别，实际=$r", r is RawInputModule.ProbeResult.ValidDng)
        r as RawInputModule.ProbeResult.ValidDng
        assertEquals(4000, r.width)
        assertEquals(3000, r.height)
        assertEquals(16, r.bitDepth)
    }

    @Test
    fun jpegHeaderIsRejected() {
        val f = write(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0), "jpeg")
        val r = RawInputModule.probe(f)
        assertTrue("JPEG 必须被拒绝，实际=$r", r is RawInputModule.ProbeResult.NotDng)
        assertEquals("NOT_TIFF_HEADER", (r as RawInputModule.ProbeResult.NotDng).reason)
    }

    @Test
    fun tiffWithoutDngVersionIsRejected() {
        val f = write(buildTiff(true, 100, 100, 8, false), "tiff_nodng")
        val r = RawInputModule.probe(f)
        assertTrue("一般 TIFF 不是 DNG，实际=$r", r is RawInputModule.ProbeResult.NotDng)
        assertEquals("TIFF_WITHOUT_DNG_VERSION", (r as RawInputModule.ProbeResult.NotDng).reason)
    }

    @Test
    fun tooSmallFileIsRejected() {
        val f = write(ByteArray(8), "small")
        val r = RawInputModule.probe(f)
        assertTrue(r is RawInputModule.ProbeResult.NotDng)
        assertEquals("TOO_SMALL", (r as RawInputModule.ProbeResult.NotDng).reason)
    }

    @Test
    fun missingFileIsRejected() {
        val f = File("/definitely/not/here/missing.dng")
        val r = RawInputModule.probe(f)
        assertTrue(r is RawInputModule.ProbeResult.NotDng)
        assertEquals("FILE_MISSING", (r as RawInputModule.ProbeResult.NotDng).reason)
    }

    @Test
    fun pipelineStageIsHonest() {
        val valid = RawInputModule.ProbeResult.ValidDng(4032, 3024, 12, true, null, null)
        val lowBit = RawInputModule.ProbeResult.ValidDng(4032, 3024, 8, true, null, null)
        assertEquals("RAW_STAGE_SRGB_DECODE", RawInputModule.describePipelineStage(valid))
        assertEquals("RAW_STAGE_LOW_BITDEPTH", RawInputModule.describePipelineStage(lowBit))
        assertEquals("REJECTED_NOT_RAW", RawInputModule.describePipelineStage(RawInputModule.ProbeResult.NotDng("X")))
        assertEquals("UNREADABLE", RawInputModule.describePipelineStage(RawInputModule.ProbeResult.Unreadable("X")))
    }

    @Test
    fun isValidDngMatchesProbe() {
        val f = write(buildTiff(true, 200, 100, 10, true), "valid_flag")
        assertTrue(RawInputModule.isValidDng(f))
        val bad = write(buildTiff(true, 200, 100, 10, false), "invalid_flag")
        assertFalse(RawInputModule.isValidDng(bad))
    }

    @Test
    fun badIfdOffsetIsRejected() {
        val bytes = buildTiff(true, 100, 100, 8, true)
        // 把 IFD offset (bytes 4..7, little-endian) 改成超出档案长度
        bytes[4] = 0x00; bytes[5] = 0x01; bytes[6] = 0x00; bytes[7] = 0x00 // 256 > file length
        val r = RawInputModule.probe(write(bytes, "badoffset"))
        assertTrue("越界 IFD offset 必须被拒绝，实际=$r", r is RawInputModule.ProbeResult.NotDng)
        assertEquals("BAD_IFD_OFFSET", (r as RawInputModule.ProbeResult.NotDng).reason)
    }
}
