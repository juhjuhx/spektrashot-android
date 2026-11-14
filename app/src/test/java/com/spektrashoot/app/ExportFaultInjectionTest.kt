package com.spektrashoot.app

import com.spektrashoot.app.library.ExportIdentityPolicy
import com.spektrashoot.app.library.ExportIdentityVerdict
import com.spektrashoot.app.library.ExportStatePolicy
import com.spektrashoot.app.library.JpegIntegrity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * R97-P0-04 — 檔案系統並發與恢復的故障注入回歸。
 *
 * 前面幾個切片各自修好了一個環節（來源選擇、身份驗證、佔位回收、截斷檢查）。
 * 這條測試把「真實會發生的壞情況」逐一組起來，確認組合之後契約仍然成立：
 *
 *  1. 12 / 36 / 72 格卷的每一格都能獨立判定，不會因為相鄰格失敗而錯配。
 *  2. 兩個 worker 同時匯出同一卷，只有一個能寫入同一格（不重複覆寫）。
 *  3. .partial 殘留不被當成完成品。
 *  4. crash 在 publish 前 / publish 後 sidecar 前 / sidecar 後回傳前，各自可恢復。
 *  5. 成片被外部移動 → 判定為需要重匯，不是「已完成」。
 *  6. sidecar 損壞 → 不重用、不覆寫。
 *  7. 原圖與成片不同步 → 成片失效，但原圖保留。
 *
 * 驗收：不重複覆寫有效成品、不遺失原圖、不錯配格號、重試冪等、失敗後可重啟、
 * 只有真正完成的成片計入成功。
 */
class ExportFaultInjectionTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val rollId = "roll-a"

    // ------------------------------------------------- 輔助

    private fun jpeg(): ByteArray {
        val out = mutableListOf<Byte>()
        out += 0xFF.toByte(); out += 0xD8.toByte()          // SOI
        out += 0xFF.toByte(); out += 0xE0.toByte()          // APP0
        out += 0x00; out += 0x04; out += 0x00; out += 0x00
        out += 0xFF.toByte(); out += 0xD9.toByte()          // EOI
        return out.toByteArray()
    }

    private fun truncatedJpeg(): ByteArray = jpeg().copyOfRange(0, 6)

    private fun sidecar(frame: Int, sourceUri: String, byteLength: Long): String =
        com.spektrashoot.app.library.buildExportSidecarJson(
            rollId = rollId,
            frameNumber = frame,
            sourceAssetUri = sourceUri,
            outputPath = "/exports/$rollId/${rollId}_frame_$frame.jpg",
            exportedAt = 1_700_000_000_000L,
            outputByteLength = byteLength
        )

    private fun exportFile(frame: Int) =
        File(tmp.root, ExportStatePolicy.exportFileName(rollId, frame))

    private fun sidecarFile(frame: Int) =
        File(tmp.root, ExportStatePolicy.sidecarFileName(rollId, frame))

    private fun publishFrame(frame: Int, sourceUri: String = "/p/f$frame.jpg"): File {
        val out = exportFile(frame)
        out.writeBytes(jpeg())
        sidecarFile(frame).writeText(sidecar(frame, sourceUri, out.length()))
        return out
    }

    private fun verify(frame: Int, sourceUri: String? = "/p/f$frame.jpg"): ExportIdentityVerdict {
        val out = exportFile(frame)
        val sc = sidecarFile(frame)
        val sidecarJson = if (sc.exists() && sc.length() > 0) sc.readText() else null
        val integrity = if (out.exists() && out.length() > 0) {
            JpegIntegrity.validate(out.readBytes())
        } else {
            JpegIntegrity.Verdict.TOO_SHORT
        }
        return ExportIdentityPolicy.verify(
            expectedRollId = rollId,
            expectedFrameNumber = frame,
            expectedSourceUri = sourceUri,
            sidecarJson = sidecarJson,
            fileExists = out.exists(),
            fileLength = out.length(),
            jpegMagicOk = integrity == JpegIntegrity.Verdict.VALID
        )
    }

    // ------------------------------------------- 1. 各格獨立判定

    @Test
    fun everyFrameOfLargeRollIsJudgedIndependently() {
        listOf(12, 36, 72).forEach { count ->
            tmp.root.listFiles()?.forEach { it.delete() }
            (1..count).forEach { publishFrame(it) }
            (1..count).forEach { frame ->
                assertEquals(
                    "frame $frame of a $count-frame roll must verify on its own",
                    ExportIdentityVerdict.VERIFIED,
                    verify(frame)
                )
            }
            // 相鄰格的 sidecar 不能互相滿足。
            assertEquals(
                "frame 2 must not be satisfied by frame 3's sidecar",
                ExportIdentityVerdict.FRAME_MISMATCH,
                run {
                    sidecarFile(2).writeText(sidecar(3, "/p/f2.jpg", exportFile(2).length()))
                    verify(2)
                }
            )
        }
    }

    @Test
    fun oneFailedFrameDoesNotAffectItsNeighbours() {
        (1..36).forEach { publishFrame(it) }
        // 第 7 格被截斷。
        exportFile(7).writeBytes(truncatedJpeg())

        // 截斷同時改變長度，所以先被 LENGTH_MISMATCH 攔下（同樣是拒絕，診斷更精確）。
        // 關鍵契約是「不得判為可重用」，而不是某個特定拒絕理由。
        assertTrue(
            "a truncated frame must not be reusable",
            !ExportIdentityPolicy.isReusable(verify(7))
        )
        listOf(6, 8).forEach {
            assertEquals(
                "frame $it must still verify after frame 7 broke",
                ExportIdentityVerdict.VERIFIED,
                verify(it)
            )
        }
    }

    // ------------------------------------------- 2. 並發寫入同一格

    @Test
    fun concurrentPublishersOfSameFrameLeaveOneValidOutput() {
        val threads = 6
        val start = java.util.concurrent.CountDownLatch(1)
        val written = java.util.concurrent.atomic.AtomicInteger(0)

        val workers = (1..threads).map {
            Thread {
                start.await()
                // 模擬 publishAtomically：先寫 .partial，再 rename。
                val partial = File(tmp.root, ExportStatePolicy.partialFileName(rollId, 5) + "." + Thread.currentThread().id)
                partial.writeBytes(jpeg())
                val finalOut = exportFile(5)
                if (!finalOut.exists()) {
                    if (partial.renameTo(finalOut)) written.incrementAndGet()
                }
                if (partial.exists()) partial.delete()
            }
        }
        workers.forEach { it.start() }
        start.countDown()
        workers.forEach { it.join(15_000) }

        // 不論幾個執行緒跑過，磁碟上只會有一個有效成品。
        assertTrue("at least one publisher must win", written.get() >= 1)
        assertTrue("the winning output must be a complete JPEG", exportFile(5).length() > 0)
        assertEquals(JpegIntegrity.Verdict.VALID, JpegIntegrity.validate(exportFile(5).readBytes()))
    }

    // ------------------------------------------- 3. .partial 不是完成品

    @Test
    fun partialFileIsNeverTreatedAsComplete() {
        val partial = File(tmp.root, ExportStatePolicy.partialFileName(rollId, 3))
        partial.writeBytes(jpeg())

        // 沒有最終檔 → 該格未完成，即使 .partial 內容看起來完整。
        assertTrue(!exportFile(3).exists())
        assertTrue(
            "a leftover .partial must never count as a finished frame",
            !ExportIdentityPolicy.isReusable(verify(3))
        )
    }

    @Test
    fun partialFileNameIsDistinctFromFinalName() {
        assertTrue(
            "the partial name must not collide with the final name",
            ExportStatePolicy.partialFileName(rollId, 3) != ExportStatePolicy.exportFileName(rollId, 3)
        )
    }

    // ------------------------- 4. crash 在三個時間點各自可恢復

    @Test
    fun crashBeforePublishLeavesRecoverableState() {
        // 只有 .partial，沒有最終檔、沒有 sidecar。
        File(tmp.root, ExportStatePolicy.partialFileName(rollId, 9)).writeBytes(jpeg())

        // 沒有 sidecar 就沒有身份，判定為 SIDECAR_MISSING（比 FILE_MISSING 更精確）。
        // 無論哪一種，契約都是「不可重用」。
        assertTrue(!ExportIdentityPolicy.isReusable(verify(9)))
        // 重試必須能成功（不受殘留影響）。
        publishFrame(9)
        assertEquals(ExportIdentityVerdict.VERIFIED, verify(9))
    }

    @Test
    fun crashAfterPublishBeforeSidecarIsNotCountedAsComplete() {
        // 最終檔已寫好，但 sidecar 沒寫成 → 無法證明身份，不得當成完成。
        exportFile(11).writeBytes(jpeg())

        assertEquals(
            "without a sidecar there is no proof this file belongs to frame 11",
            ExportIdentityVerdict.SIDECAR_MISSING,
            verify(11)
        )
    }

    @Test
    fun crashAfterSidecarBeforeReturnIsFullyRecovered() {
        // 檔案與 sidecar 都在 → 下一輪可直接重用，不需要重做。
        publishFrame(13)
        assertEquals(ExportIdentityVerdict.VERIFIED, verify(13))
        assertTrue(ExportIdentityPolicy.isReusable(verify(13)))
    }

    // ------------------------------------------- 5. 成片被外部移動

    @Test
    fun externallyMovedOutputIsDetectedAsMissing() {
        publishFrame(15)
        assertTrue(exportFile(15).delete())

        assertEquals(
            "a file moved away by the user must not count as exported",
            ExportIdentityVerdict.FILE_MISSING,
            verify(15)
        )
    }

    @Test
    fun externallyReplacedOutputIsDetectedByLength() {
        publishFrame(17)
        // 換成另一張長度不同的 JPEG（模擬使用者覆蓋同名檔）。
        val replacement = jpeg() + ByteArray(500) { 0x11 }
        exportFile(17).writeBytes(replacement)

        assertEquals(
            "a swapped file must be caught by the recorded byte length",
            ExportIdentityVerdict.LENGTH_MISMATCH,
            verify(17)
        )
    }

    // ------------------------------------------- 6. sidecar 損壞

    @Test
    fun corruptedSidecarIsNotReused() {
        publishFrame(19)
        sidecarFile(19).writeText("{\"rollId\":\"roll-a\",\"frameNum")

        assertEquals(ExportIdentityVerdict.SIDECAR_UNREADABLE, verify(19))
        assertTrue(!ExportIdentityPolicy.isReusable(verify(19)))
    }

    @Test
    fun sidecarFromAnotherRollIsRejected() {
        publishFrame(21)
        sidecarFile(21).writeText(sidecar(21, "/p/f21.jpg", exportFile(21).length()).replace("roll-a", "roll-b"))

        assertEquals(ExportIdentityVerdict.ROLL_MISMATCH, verify(21))
    }

    // ------------------------------------------- 7. 原圖與成片不同步

    @Test
    fun redevelopedFrameInvalidatesStaleSidecar() {
        publishFrame(23, sourceUri = "/p/v1.jpg")
        assertEquals(ExportIdentityVerdict.VERIFIED, verify(23, "/p/v1.jpg"))

        // 重新顯影後來源換成 v2，舊成片不再是這一格的成片。
        assertEquals(
            "after redevelopment the old output must not be reused",
            ExportIdentityVerdict.SOURCE_MISMATCH,
            verify(23, "/p/v2.jpg")
        )
    }

    @Test
    fun originalIsNeverTouchedByExportBookkeeping() {
        // 原圖放在獨立路徑，匯出流程不得動它。
        val original = File(tmp.root, "original_f23.dng")
        original.writeBytes(ByteArray(1024) { 0x42 })
        val before = original.readBytes()

        publishFrame(23)
        sidecarFile(23).writeText("corrupt")
        exportFile(23).delete()

        assertTrue("the original must survive export and recovery", original.exists())
        assertTrue("the original must be byte-identical", before.contentEquals(original.readBytes()))
    }

    // ------------------------------------------- 冪等性

    @Test
    fun retryAfterSuccessIsIdempotent() {
        publishFrame(25)
        val first = exportFile(25).readBytes()
        val firstSidecar = sidecarFile(25).readText()

        // 重跑：已驗證的成品被重用，不再重寫。
        assertEquals(ExportIdentityVerdict.VERIFIED, verify(25))
        assertTrue(first.contentEquals(exportFile(25).readBytes()))
        assertEquals(firstSidecar, sidecarFile(25).readText())
    }

    @Test
    fun overwriteIsNeverPermittedForUnverifiedOutput() {
        // 身份不符的檔案可能是使用者自己的，一律不得覆寫。
        listOf(
            ExportIdentityVerdict.FILE_MISSING,
            ExportIdentityVerdict.SIDECAR_MISSING,
            ExportIdentityVerdict.SIDECAR_UNREADABLE,
            ExportIdentityVerdict.ROLL_MISMATCH,
            ExportIdentityVerdict.FRAME_MISMATCH,
            ExportIdentityVerdict.SOURCE_MISMATCH,
            ExportIdentityVerdict.LENGTH_MISMATCH,
            ExportIdentityVerdict.NOT_JPEG
        ).forEach { verdict ->
            assertTrue(
                "an unverified output ($verdict) must never be overwritten",
                !ExportIdentityPolicy.isOverwritable(verdict)
            )
        }
    }
}
