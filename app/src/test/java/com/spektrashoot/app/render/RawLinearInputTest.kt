package com.spektrashoot.app.render

import com.spektrashoot.app.render.RawLinearInput.Companion.sha256
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.FileOutputStream

/**
 * B1-RAW-LINEAR: RawLinearInput 資料結構與輔助函式測試。
 *
 * 驗證：
 *  - 像素尺寸 / stride / 黑白位 / CFA / 方向 欄位正確
 *  - estimatedFloatRgbBytes 與 pixelCount 計算正確
 *  - isValid() 嚴格檢查（尺寸 0、來源檔不存在、SHA 空白均為無效）
 *  - sha256() 對已知內容產生確定雜湊值
 *  - cfaName() 對四種 Bayer 模式與未知值正確
 */
class RawLinearInputTest {

    private val tmpSource = File.createTempFile("rawlinear_source", ".dng").apply { deleteOnExit() }

    private val base = RawLinearInput(
        width = 4032,
        height = 3024,
        stride = 8064,
        white = 16383,
        black = 1024,
        cfa = 0,
        orientation = 1,
        sourceFile = tmpSource,
        sourceSha256 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
    )

    @Test
    fun fieldsAreCorrect() {
        assertEquals(4032, base.width)
        assertEquals(3024, base.height)
        assertEquals(8064, base.stride)
        assertEquals(16383, base.white)
        assertEquals(1024, base.black)
        assertEquals(0, base.cfa)
        assertEquals(1, base.orientation)
        assertEquals("ProPhoto-RGB-linear", base.colorSpace)
        assertEquals("linear", base.transferTag)
    }

    @Test
    fun pixelCountAndFloatRgbBytes() {
        assertEquals(4032L * 3024L, base.pixelCount)
        // 4032*3024 * 3 channels * 4 bytes
        assertEquals(4032L * 3024L * 3L * 4L, base.estimatedFloatRgbBytes)
    }

    @Test
    fun isValidRequiresDimensionsAndSource() {
        assertTrue(base.isValid())
        assertFalse(base.copy(width = 0).isValid())
        assertFalse(base.copy(height = 0).isValid())
        assertFalse(base.copy(sourceFile = File("/nonexistent/empty.dng")).isValid())
        assertFalse(base.copy(sourceSha256 = "").isValid())
    }

    @Test
    fun sha256IsDeterministic() {
        val f = File.createTempFile("rawlinear_sha", ".bin").apply { deleteOnExit() }
        FileOutputStream(f).use { it.write("known-content".toByteArray()) }
        val h1 = sha256(f)
        val h2 = sha256(f)
        assertEquals(h1, h2)
        assertEquals(64, h1.length) // SHA-256 hex = 64 chars
    }

    @Test
    fun cfaNameCoversAllModes() {
        assertEquals("RGGB", RawLinearInput.cfaName(0))
        assertEquals("GRBG", RawLinearInput.cfaName(1))
        assertEquals("GBRG", RawLinearInput.cfaName(2))
        assertEquals("BGGR", RawLinearInput.cfaName(3))
        assertEquals("UNKNOWN(99)", RawLinearInput.cfaName(99))
    }
}
