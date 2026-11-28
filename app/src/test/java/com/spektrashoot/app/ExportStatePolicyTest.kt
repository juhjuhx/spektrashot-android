package com.spektrashoot.app

import com.spektrashoot.app.library.DevelopmentStatusPolicy
import com.spektrashoot.app.library.ExportStatePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R97-C03 — 匯出狀態不得與顯影狀態共用同一個欄位。
 *
 * 歷史缺陷：exportRoll 把 renderStatus 寫成 "exported"，導致
 * (a) recoverRoll 的 `renderStatus == "developed"` 過濾再也看不到已匯出的格；
 * (b) isTerminalDeveloped("exported") 為 false，批次顯影會把已完成的格重跑，
 *     覆寫使用者的成片。
 */
class ExportStatePolicyTest {

    // ── 匯出資格只看顯影狀態，且降級輸出也算完成 ──────────────────────────

    @Test
    fun developedFrameIsExportEligible() {
        assertTrue(ExportStatePolicy.isExportEligible(DevelopmentStatusPolicy.FRAME_DEVELOPED))
    }

    @Test
    fun fastDevelopedFrameIsExportEligible() {
        // developed_fast 是可用的成片，不能因為降級就匯不出去。
        assertTrue(ExportStatePolicy.isExportEligible(DevelopmentStatusPolicy.FRAME_DEVELOPED_FAST))
    }

    @Test
    fun pendingFrameIsNotExportEligible() {
        assertFalse(ExportStatePolicy.isExportEligible(DevelopmentStatusPolicy.FRAME_PENDING))
    }

    @Test
    fun failedFrameIsNotExportEligible() {
        assertFalse(ExportStatePolicy.isExportEligible(DevelopmentStatusPolicy.FRAME_FAILED))
    }

    @Test
    fun developingFrameIsNotExportEligible() {
        assertFalse(ExportStatePolicy.isExportEligible(DevelopmentStatusPolicy.FRAME_DEVELOPING))
    }

    @Test
    fun exportedStatusIsNotADevelopmentStatus() {
        // 這正是缺陷本身：把 "exported" 寫進 renderStatus 會讓它不再是終態。
        assertFalse(ExportStatePolicy.isExportEligible(ExportStatePolicy.STATUS_EXPORTED))
        assertFalse(DevelopmentStatusPolicy.isTerminalDeveloped(ExportStatePolicy.STATUS_EXPORTED))
    }

    // ── 狀態由磁碟事實決定 ────────────────────────────────────────────────

    @Test
    fun writtenFileResolvesToExported() {
        assertEquals(
            ExportStatePolicy.STATUS_EXPORTED,
            ExportStatePolicy.resolveStatus(fileExists = true, fileLength = 10L, writtenByThisRun = true)
        )
    }

    @Test
    fun existingNonEmptyFileResolvesToAlreadyExported() {
        assertEquals(
            ExportStatePolicy.STATUS_ALREADY_EXPORTED,
            ExportStatePolicy.resolveStatus(fileExists = true, fileLength = 10L, writtenByThisRun = false)
        )
    }

    @Test
    fun zeroLengthFileIsNotExported() {
        assertEquals(
            ExportStatePolicy.STATUS_FAILED,
            ExportStatePolicy.resolveStatus(fileExists = true, fileLength = 0L, writtenByThisRun = false)
        )
    }

    @Test
    fun missingFileIsFailed() {
        assertEquals(
            ExportStatePolicy.STATUS_FAILED,
            ExportStatePolicy.resolveStatus(fileExists = false, fileLength = 0L, writtenByThisRun = false)
        )
    }

    // ── 整卷完成判定只看檔案 ──────────────────────────────────────────────

    @Test
    fun completeRequiresNonEmptyFile() {
        assertTrue(ExportStatePolicy.isExportComplete(fileExists = true, fileLength = 1234L))
        assertFalse(ExportStatePolicy.isExportComplete(fileExists = true, fileLength = 0L))
        assertFalse(ExportStatePolicy.isExportComplete(fileExists = false, fileLength = 0L))
    }

    // ── 檔名確定性：重跑不會產生第二個檔案 ────────────────────────────────

    @Test
    fun exportFileNameIsDeterministic() {
        assertEquals("roll-1_frame_7.jpg", ExportStatePolicy.exportFileName("roll-1", 7))
        assertEquals(
            ExportStatePolicy.exportFileName("roll-1", 7),
            ExportStatePolicy.exportFileName("roll-1", 7)
        )
    }

    @Test
    fun sidecarFileNameIsDeterministic() {
        assertEquals("roll-1_frame_7.json", ExportStatePolicy.sidecarFileName("roll-1", 7))
    }
}
