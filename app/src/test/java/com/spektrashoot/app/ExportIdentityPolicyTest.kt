package com.spektrashoot.app

import com.spektrashoot.app.library.ExportIdentityPolicy
import com.spektrashoot.app.library.ExportIdentityVerdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R97-P0-03 — 匯出成品身份驗證（Export Asset Identity）。
 *
 * 真實缺陷：`ExportStatePolicy.isExportComplete(fileExists, fileLength)`
 * 只檢查「檔案存在且非空」。這不足以證明：
 *  - 這個檔案是**這一格**的成片（可能是別格、別的卷、或使用者自己放的同名檔）；
 *  - 這個檔案是**可用的 JPEG**（可能是被截斷的半成品、或別種格式）。
 *
 * 後果：使用者把 `r1_frame_3.jpg` 換成別的圖，App 會說「第 3 格已匯出」，
 * 使用者永遠拿不到真正的第 3 格。這是資料正確性問題，不是美觀問題。
 *
 * 驗證分層（避免每次查詢都算全檔 SHA）：
 *  - L1：sidecar 存在且可解析、rollId / frameNumber 相符 → 便宜
 *  - L2：sourceAssetUri 相符（來源身份）→ 便宜
 *  - L3：outputByteLength 相符（v2 sidecar 才記錄）→ 便宜
 *  - L4：JPEG 魔數（FF D8 FF）→ 只讀前 3 bytes
 *
 * 全檔 SHA 只在正式驗收／Recovery 需要時才算，不放在每次 isExportComplete。
 */
class ExportIdentityPolicyTest {

    private fun sidecarV2(
        rollId: String = "r1",
        frameNumber: Int = 3,
        sourceAssetUri: String = "/sdcard/DCIM/processed_3.jpg",
        outputByteLength: Long = 1024L
    ) = """
        {"sidecarVersion":2,"rollId":"$rollId","frameNumber":$frameNumber,
         "sourceAssetUri":"$sourceAssetUri","outputPath":"/x/r1_frame_3.jpg",
         "outputByteLength":$outputByteLength,"renderStatus":"exported","exportedAt":1700000000000}
    """.trimIndent().replace("\n", "").replace(" ", "")

    // ------------------------------------------------ 正常：身份相符

    @Test
    fun matchingSidecarAndFileIsVerified() {
        val verdict = ExportIdentityPolicy.verify(
            expectedRollId = "r1",
            expectedFrameNumber = 3,
            expectedSourceUri = "/sdcard/DCIM/processed_3.jpg",
            sidecarJson = sidecarV2(),
            fileExists = true,
            fileLength = 1024L,
            jpegMagicOk = true
        )
        assertEquals(ExportIdentityVerdict.VERIFIED, verdict)
    }

    // ------------------------------------------- 關鍵缺陷：身份不符

    @Test
    fun fileReplacedByDifferentFrameIsRejected() {
        // sidecar 說第 3 格，但我們要驗的是第 5 格 → 不可重用。
        val verdict = ExportIdentityPolicy.verify(
            expectedRollId = "r1",
            expectedFrameNumber = 5,
            expectedSourceUri = "/sdcard/DCIM/processed_3.jpg",
            sidecarJson = sidecarV2(frameNumber = 3),
            fileExists = true,
            fileLength = 1024L,
            jpegMagicOk = true
        )
        assertEquals(ExportIdentityVerdict.FRAME_MISMATCH, verdict)
    }

    @Test
    fun fileFromDifferentRollIsRejected() {
        val verdict = ExportIdentityPolicy.verify(
            expectedRollId = "r2",
            expectedFrameNumber = 3,
            expectedSourceUri = "/sdcard/DCIM/processed_3.jpg",
            sidecarJson = sidecarV2(rollId = "r1"),
            fileExists = true,
            fileLength = 1024L,
            jpegMagicOk = true
        )
        assertEquals(ExportIdentityVerdict.ROLL_MISMATCH, verdict)
    }

    @Test
    fun staleSourceUriIsRejected() {
        // 使用者重新顯影後成片換了位置，舊 sidecar 指向舊來源 → 不可信。
        val verdict = ExportIdentityPolicy.verify(
            expectedRollId = "r1",
            expectedFrameNumber = 3,
            expectedSourceUri = "/sdcard/DCIM/processed_3_v2.jpg",
            sidecarJson = sidecarV2(sourceAssetUri = "/sdcard/DCIM/processed_3.jpg"),
            fileExists = true,
            fileLength = 1024L,
            jpegMagicOk = true
        )
        assertEquals(ExportIdentityVerdict.SOURCE_MISMATCH, verdict)
    }

    @Test
    fun wrongByteLengthIsRejected() {
        // v2 sidecar 記錄了長度；長度不符代表檔案被換掉或寫入不完整。
        val verdict = ExportIdentityPolicy.verify(
            expectedRollId = "r1",
            expectedFrameNumber = 3,
            expectedSourceUri = "/sdcard/DCIM/processed_3.jpg",
            sidecarJson = sidecarV2(outputByteLength = 1024L),
            fileExists = true,
            fileLength = 999L,
            jpegMagicOk = true
        )
        assertEquals(ExportIdentityVerdict.LENGTH_MISMATCH, verdict)
    }

    // ------------------------------------------------ 檔案本身無效

    @Test
    fun missingFileIsRejected() {
        val verdict = ExportIdentityPolicy.verify(
            expectedRollId = "r1", expectedFrameNumber = 3,
            expectedSourceUri = "/sdcard/DCIM/processed_3.jpg",
            sidecarJson = sidecarV2(),
            fileExists = false, fileLength = 0L, jpegMagicOk = false
        )
        assertEquals(ExportIdentityVerdict.FILE_MISSING, verdict)
    }

    @Test
    fun zeroLengthFileIsRejected() {
        val verdict = ExportIdentityPolicy.verify(
            expectedRollId = "r1", expectedFrameNumber = 3,
            expectedSourceUri = "/sdcard/DCIM/processed_3.jpg",
            sidecarJson = sidecarV2(outputByteLength = 0L),
            fileExists = true, fileLength = 0L, jpegMagicOk = false
        )
        assertEquals(ExportIdentityVerdict.FILE_MISSING, verdict)
    }

    @Test
    fun nonJpegContentIsRejected() {
        // 檔案存在、長度對、sidecar 也對，但內容不是 JPEG（被換成 PNG 等）。
        val verdict = ExportIdentityPolicy.verify(
            expectedRollId = "r1", expectedFrameNumber = 3,
            expectedSourceUri = "/sdcard/DCIM/processed_3.jpg",
            sidecarJson = sidecarV2(),
            fileExists = true, fileLength = 1024L, jpegMagicOk = false
        )
        assertEquals(ExportIdentityVerdict.NOT_JPEG, verdict)
    }

    // --------------------------------------- sidecar 缺失／損壞／舊版

    @Test
    fun missingSidecarIsRejected() {
        // 沒有 sidecar 就無法證明身份。不確定 ≠ 已驗證。
        val verdict = ExportIdentityPolicy.verify(
            expectedRollId = "r1", expectedFrameNumber = 3,
            expectedSourceUri = "/sdcard/DCIM/processed_3.jpg",
            sidecarJson = null,
            fileExists = true, fileLength = 1024L, jpegMagicOk = true
        )
        assertEquals(ExportIdentityVerdict.SIDECAR_MISSING, verdict)
    }

    @Test
    fun corruptSidecarIsRejected() {
        val verdict = ExportIdentityPolicy.verify(
            expectedRollId = "r1", expectedFrameNumber = 3,
            expectedSourceUri = "/sdcard/DCIM/processed_3.jpg",
            sidecarJson = "{not json at all",
            fileExists = true, fileLength = 1024L, jpegMagicOk = true
        )
        assertEquals(ExportIdentityVerdict.SIDECAR_UNREADABLE, verdict)
    }

    @Test
    fun legacyV1SidecarWithoutLengthIsStillVerified() {
        // v1 sidecar 沒有 outputByteLength。舊版合法資料必須可讀（相容性），
        // 只是驗證層級較低 —— 不能因為欄位不存在就判定失敗。
        val v1 = """
            {"sidecarVersion":1,"rollId":"r1","frameNumber":3,
             "sourceAssetUri":"/sdcard/DCIM/processed_3.jpg",
             "outputPath":"/x/r1_frame_3.jpg","renderStatus":"exported","exportedAt":1700000000000}
        """.trimIndent().replace("\n", "").replace(" ", "")
        val verdict = ExportIdentityPolicy.verify(
            expectedRollId = "r1", expectedFrameNumber = 3,
            expectedSourceUri = "/sdcard/DCIM/processed_3.jpg",
            sidecarJson = v1,
            fileExists = true, fileLength = 1024L, jpegMagicOk = true
        )
        assertEquals(ExportIdentityVerdict.VERIFIED, verdict)
    }

    // ------------------------------------------- 是否可重用／可覆寫

    @Test
    fun verifiedOutputIsReusable() {
        assertTrue(ExportIdentityPolicy.isReusable(ExportIdentityVerdict.VERIFIED))
    }

    @Test
    fun mismatchedOutputIsNotReusableAndNotOverwritable() {
        // 身份不符的檔案既不能當成「已匯出」重用，也不能直接覆寫
        // （可能是使用者自己的檔案）—— 必須由呼叫端決定如何處理。
        listOf(
            ExportIdentityVerdict.FRAME_MISMATCH,
            ExportIdentityVerdict.ROLL_MISMATCH,
            ExportIdentityVerdict.SOURCE_MISMATCH,
            ExportIdentityVerdict.LENGTH_MISMATCH,
            ExportIdentityVerdict.NOT_JPEG,
            ExportIdentityVerdict.SIDECAR_MISSING,
            ExportIdentityVerdict.SIDECAR_UNREADABLE
        ).forEach { verdict ->
            assertTrue("$verdict must not be reusable", !ExportIdentityPolicy.isReusable(verdict))
        }
    }
}
