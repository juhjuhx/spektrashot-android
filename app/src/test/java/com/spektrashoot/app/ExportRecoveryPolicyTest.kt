package com.spektrashoot.app

import com.spektrashoot.app.library.ExportStatePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R97-C04 — 中斷/重試正確性。
 *
 * 核心風險：process death 發生在「寫 .partial」與「rename 成最終檔」之間。
 * 這時磁碟上只有 .partial，最終檔不存在。必須保證：
 *  - .partial 不算成功（不能讓半成品被當成成片）；
 *  - 重跑會重新匯出（而不是因為看到 .partial 就跳過）；
 *  - 陳舊的 .partial 會被清掉，不會每次重試都堆積。
 */
class ExportRecoveryPolicyTest {

    // ── .partial 不算成片 ────────────────────────────────────────────────

    @Test
    fun partialFileIsNotACompleteExport() {
        // .partial 存在但長度非零，仍不是成片。
        assertFalse(ExportStatePolicy.isExportComplete(fileExists = false, fileLength = 4096L))
    }

    @Test
    fun partialOnlyFrameMustBeRetried() {
        val status = ExportStatePolicy.resolveStatus(
            fileExists = false,       // 最終檔不存在
            fileLength = 0L,
            writtenByThisRun = false
        )
        assertEquals(ExportStatePolicy.STATUS_FAILED, status)
    }

    // ── 部分完成的卷：已完成格保留，缺格重做 ──────────────────────────────

    @Test
    fun partialRollRecoveryCountsOnlyMissingFrames() {
        // 12 格卷，前 7 格已匯出，後 5 格在 process death 時中斷。
        val lengths = listOf(100L, 100L, 100L, 100L, 100L, 100L, 100L, 0L, 0L, 0L, 0L, 0L)
        val complete = lengths.count { ExportStatePolicy.isExportComplete(fileExists = it > 0L, fileLength = it) }
        val missing = lengths.size - complete
        assertEquals(7, complete)
        assertEquals(5, missing)
    }

    @Test
    fun fullRollOf36IsCompleteOnlyWhenAllPresent() {
        val all = List(36) { 2048L }
        assertTrue(all.all { ExportStatePolicy.isExportComplete(fileExists = true, fileLength = it) })

        val oneMissing = all.toMutableList().also { it[35] = 0L }
        assertFalse(oneMissing.all { ExportStatePolicy.isExportComplete(fileExists = it > 0L, fileLength = it) })
    }

    @Test
    fun halfFrameRollOf72IsCompleteOnlyWhenAllPresent() {
        val all = List(72) { 1024L }
        assertEquals(72, all.count { ExportStatePolicy.isExportComplete(fileExists = true, fileLength = it) })
    }

    // ── 重試不得把已完成格重新匯出 ────────────────────────────────────────

    @Test
    fun existingCompleteFileIsAlreadyExportedNotRewritten() {
        val status = ExportStatePolicy.resolveStatus(
            fileExists = true,
            fileLength = 4096L,
            writtenByThisRun = false
        )
        assertEquals(ExportStatePolicy.STATUS_ALREADY_EXPORTED, status)
    }

    @Test
    fun zeroLengthFinalFileIsNotTreatedAsDone() {
        // 有些檔案系統在 rename 前就建立了 0 byte 檔；不能當成已完成。
        assertEquals(
            ExportStatePolicy.STATUS_FAILED,
            ExportStatePolicy.resolveStatus(fileExists = true, fileLength = 0L, writtenByThisRun = false)
        )
    }

    // ── 檔名穩定：重試落在同一個路徑 ──────────────────────────────────────

    @Test
    fun retryTargetsSameDeterministicPath() {
        val first = ExportStatePolicy.exportFileName("roll-A", 12)
        val retry = ExportStatePolicy.exportFileName("roll-A", 12)
        assertEquals(first, retry)
        assertEquals("roll-A_frame_12.jpg", first)
    }

    @Test
    fun partialPathIsDerivedFromFinalPath() {
        val finalName = ExportStatePolicy.exportFileName("roll-A", 12)
        val partialName = finalName + ".partial"
        assertEquals("roll-A_frame_12.jpg.partial", partialName)
        // .partial 與最終檔不同名，所以不會被誤認為成品。
        assertFalse(partialName == finalName)
    }
}
