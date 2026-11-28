package com.spektrashoot.app

import com.spektrashoot.app.library.JpegIntegrity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R97-P1-02 — 匯出成品的 JPEG 內容完整性。
 *
 * 缺陷：`ExportIdentityPolicy` 只驗證檔頭三個位元組（FF D8 FF）。這擋得住
 * 「這根本不是 JPEG」，但擋不住**截斷**：寫入中途斷電、磁碟滿、process 被
 * 殺，都會留下一個開頭正確、內容殘缺的檔案。它通過魔數檢查，於是被計入
 * 「已匯出」，使用者開啟時看到灰畫面或半張圖，而且永遠不會被重試。
 *
 * JPEG 的結束標記是 FF D9。合法的 JPEG 必須同時具備 SOI（FF D8）與 EOI
 * （FF D9）；缺 EOI 就是截斷。
 *
 * 為什麼不直接解碼：`BitmapFactory` 是 android.graphics，JVM 單元測試無法
 * 使用，而且全檔解碼對每次「這一格匯出了嗎」的查詢來說太貴。結構檢查
 * 只需讀檔頭與檔尾，成本固定。
 */
class JpegIntegrityTest {

    /** 一個最小但結構完整的 JPEG：SOI + 一個 APP0 段 + EOI。 */
    private fun minimalJpeg(): ByteArray {
        val out = mutableListOf<Byte>()
        // SOI
        out += 0xFF.toByte(); out += 0xD8.toByte()
        // APP0 段：FF E0, length=0x0004 (含 length 自身), payload 2 bytes
        out += 0xFF.toByte(); out += 0xE0.toByte()
        out += 0x00; out += 0x04
        out += 0x00; out += 0x00
        // EOI
        out += 0xFF.toByte(); out += 0xD9.toByte()
        return out.toByteArray()
    }

    // ------------------------------------------------ 合法檔案

    @Test
    fun structurallyCompleteJpegIsValid() {
        assertEquals(
            JpegIntegrity.Verdict.VALID,
            JpegIntegrity.validate(minimalJpeg())
        )
    }

    @Test
    fun jpegWithTrailingBytesAfterEoiIsValid() {
        // 有些編碼器會在 EOI 之後補位元組；仍可解碼，不該判失敗。
        val bytes = minimalJpeg() + byteArrayOf(0x00, 0x00)
        assertEquals(JpegIntegrity.Verdict.VALID, JpegIntegrity.validate(bytes))
    }

    // ------------------------------------------------ 截斷

    @Test
    fun truncatedJpegIsRejected() {
        val full = minimalJpeg()
        // 砍掉 EOI 與部分段資料 —— 開頭仍是合法魔數。
        val truncated = full.copyOfRange(0, full.size - 4)
        val verdict = JpegIntegrity.validate(truncated)
        assertEquals(
            "a file whose header looks right but has no EOI is truncated, not complete",
            JpegIntegrity.Verdict.TRUNCATED,
            verdict
        )
    }

    @Test
    fun headerOnlyJpegIsRejected() {
        val bytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())
        assertEquals(JpegIntegrity.Verdict.TRUNCATED, JpegIntegrity.validate(bytes))
    }

    @Test
    fun emptyFileIsRejected() {
        assertEquals(JpegIntegrity.Verdict.TOO_SHORT, JpegIntegrity.validate(ByteArray(0)))
    }

    @Test
    fun tinyFileIsRejected() {
        assertEquals(
            JpegIntegrity.Verdict.TOO_SHORT,
            JpegIntegrity.validate(byteArrayOf(0xFF.toByte(), 0xD8.toByte()))
        )
    }

    // ------------------------------------------------ 根本不是 JPEG

    @Test
    fun pngIsRejected() {
        val png = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
            0x00, 0x00, 0x00, 0x0D
        )
        assertEquals(JpegIntegrity.Verdict.NOT_JPEG, JpegIntegrity.validate(png))
    }

    @Test
    fun dngRawIsRejected() {
        // TIFF-based RAW（DNG）開頭是 II*\0 或 MM\0*
        val dng = byteArrayOf(0x49, 0x49, 0x2A, 0x00, 0x08, 0x00, 0x00, 0x00)
        assertEquals(JpegIntegrity.Verdict.NOT_JPEG, JpegIntegrity.validate(dng))
    }

    @Test
    fun textFileIsRejected() {
        assertEquals(
            JpegIntegrity.Verdict.NOT_JPEG,
            JpegIntegrity.validate("not a jpeg at all".toByteArray())
        )
    }

    // --------------------------------------- 檔尾檢查（不需讀整檔）

    @Test
    fun endOfImageDetectedInTailBuffer() {
        val tail = byteArrayOf(0x12, 0x34, 0xFF.toByte(), 0xD9.toByte())
        assertTrue(JpegIntegrity.hasEndOfImage(tail))
    }

    @Test
    fun endOfImageAbsentInTailBuffer() {
        val tail = byteArrayOf(0x12, 0x34, 0x56, 0x78)
        assertTrue(!JpegIntegrity.hasEndOfImage(tail))
    }

    @Test
    fun emptyTailHasNoEndOfImage() {
        assertTrue(!JpegIntegrity.hasEndOfImage(ByteArray(0)))
    }

    @Test
    fun singleByteTailHasNoEndOfImage() {
        assertTrue(!JpegIntegrity.hasEndOfImage(byteArrayOf(0xD9.toByte())))
    }

    // ------------------------------------------- 可重用判定

    @Test
    fun onlyValidIsReusable() {
        assertTrue(JpegIntegrity.isReusable(JpegIntegrity.Verdict.VALID))
        assertTrue(!JpegIntegrity.isReusable(JpegIntegrity.Verdict.TRUNCATED))
        assertTrue(!JpegIntegrity.isReusable(JpegIntegrity.Verdict.NOT_JPEG))
        assertTrue(!JpegIntegrity.isReusable(JpegIntegrity.Verdict.TOO_SHORT))
    }
}
