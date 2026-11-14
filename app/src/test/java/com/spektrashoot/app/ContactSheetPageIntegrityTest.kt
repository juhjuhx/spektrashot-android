package com.spektrashoot.app

import com.spektrashoot.app.library.ContactSheetPageReusePolicy
import com.spektrashoot.app.library.JpegIntegrity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * R97-OCR-02 / Finding F1 — Contact Sheet 頁面重用沒有內容完整性檢查。
 *
 * 背景：R97-P1-02 修好了「匯出成片」那條路徑 —— 截斷的 JPEG 不再被當成完成品。
 * 但 Contact Sheet 的頁面重用走的是另一段程式碼
 * （ContactSheetRepository.exportContactSheet 的重用分支），那裡只檢查
 * `exists() && length() > 0`。
 *
 * 後果與 P1-02 完全一樣，而且更難察覺：Contact Sheet 是一整頁的縮圖拼貼，
 * 使用者看到的是「一張圖」，不會逐格檢查。斷電或滿盤留下半張頁面時，
 * 系統記為 exported 並永久跳過重試 —— 使用者每次重開都拿到同一張殘缺頁面。
 *
 * 這裡驗證的是契約：頁面能否重用，必須由「這個檔案是不是完整 JPEG」決定，
 * 不是由「檔案存在而且不是 0 byte」決定。
 */
class ContactSheetPageIntegrityTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun completeJpeg(): ByteArray {
        val out = mutableListOf<Byte>()
        out += 0xFF.toByte(); out += 0xD8.toByte()          // SOI
        out += 0xFF.toByte(); out += 0xE0.toByte()          // APP0
        out += 0x00; out += 0x04; out += 0x00; out += 0x00
        repeat(64) { out += 0x5A }                          // 假的中段資料
        out += 0xFF.toByte(); out += 0xD9.toByte()          // EOI
        return out.toByteArray()
    }

    /** 檔頭正確、內容被截斷 —— 斷電／滿盤／process 被殺的典型殘留。 */
    private fun truncatedJpeg(): ByteArray = completeJpeg().copyOfRange(0, 20)

    private fun page(name: String, bytes: ByteArray): File =
        File(tmp.root, name).apply { writeBytes(bytes) }

    // ------------------------------------------------ 重用決策

    @Test
    fun truncatedPageMustNotBeReused() {
        val f = page("sheet_roll-a_p1.jpg", truncatedJpeg())

        // 檔案存在、長度大於 0 —— 舊邏輯正是在這裡認定「可以重用」。
        assertTrue("precondition: file exists", f.exists())
        assertTrue("precondition: file is non-empty", f.length() > 0L)

        assertFalse(
            "a truncated page must not be reusable",
            ContactSheetPageReusePolicy.isReusablePage(f)
        )
    }

    @Test
    fun completePageIsReusable() {
        val f = page("sheet_roll-a_p2.jpg", completeJpeg())
        assertTrue(ContactSheetPageReusePolicy.isReusablePage(f))
    }

    @Test
    fun missingPageIsNotReusable() {
        val f = File(tmp.root, "sheet_roll-a_p3.jpg")
        assertFalse(ContactSheetPageReusePolicy.isReusablePage(f))
    }

    @Test
    fun zeroBytePageIsNotReusable() {
        val f = File(tmp.root, "sheet_roll-a_p4.jpg").apply { createNewFile() }
        assertFalse(ContactSheetPageReusePolicy.isReusablePage(f))
    }

    @Test
    fun pageWithJpegHeaderButNoEndMarkerIsNotReusable() {
        // 只有檔頭沒有 EOI —— 只驗 magic number 的檢查會通過。
        val f = page("sheet_roll-a_p5.jpg", byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()))
        assertFalse(ContactSheetPageReusePolicy.isReusablePage(f))
    }

    @Test
    fun nonJpegPageIsNotReusable() {
        val f = page("sheet_roll-a_p6.jpg", ByteArray(128) { 0x41 })
        assertFalse(ContactSheetPageReusePolicy.isReusablePage(f))
    }

    // ------------------------------------------------ 與 JpegIntegrity 一致

    @Test
    fun reuseDecisionAgreesWithJpegIntegrityForEveryVerdict() {
        val cases = listOf(
            "valid" to completeJpeg(),
            "truncated" to truncatedJpeg(),
            "empty" to ByteArray(0),
            "garbage" to ByteArray(64) { 0x41 },
            "header-only" to byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())
        )
        cases.forEach { (label, bytes) ->
            val f = page("sheet_roll-a_$label.jpg", bytes)
            val verdict = JpegIntegrity.validate(f.readBytes())
            assertEquals(
                "reuse decision for '$label' must agree with JpegIntegrity($verdict)",
                JpegIntegrity.isReusable(verdict),
                ContactSheetPageReusePolicy.isReusablePage(f)
            )
        }
    }
}
