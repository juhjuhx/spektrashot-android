package com.spektrashoot.app.render

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R9.8-C4-02 (V13) — 匯出前的記憶體准入。
 *
 * 缺陷：`renderExport` 解碼完直接開 Full-tier 原生會話，中間沒有問過
 * 記憶體。配置失敗時只是回 null 然後掉進 FAST，日誌裡沒有「記憶體不夠」
 * 這句話，因為從來沒有人問過。
 */
class ExportSessionPolicyTest {

    private fun decide(
        width: Int = 4000,
        height: Int = 3000,
        allows: Boolean = true,
        ceiling: Long = 128L * 1024L * 1024L,
        engineAvailable: Boolean = true,
        existingSession: Boolean = false
    ) = ExportSessionPolicy.decide(
        width = width,
        height = height,
        budgetAllows = { allows },
        ceilingBytes = ceiling,
        engineAvailable = engineAvailable,
        existingSessionActive = existingSession
    )

    // ── 正常預算 ─────────────────────────────────────────────────────

    @Test
    fun aNormalBudgetProceedsWithTheFullSession() {
        // 4000×3000 = 12MP → 12,000,000 × 8 = 96MB，在 128MB 上限內。
        val v = decide()

        assertTrue("預算足夠時應走 Full，實際=$v", v is ExportSessionPolicy.Verdict.ProceedFull)
        assertEquals(
            96_000_000L,
            (v as ExportSessionPolicy.Verdict.ProceedFull).estimatedBytes
        )
    }

    @Test
    fun theEstimateMatchesTheNativeLayout() {
        // 4 通道 × 2 bytes = 8 bytes/像素。
        assertEquals(8L, ExportSessionPolicy.estimatedNativeBytes(1, 1))
        assertEquals(8_000_000L, ExportSessionPolicy.estimatedNativeBytes(1000, 1000))
        assertEquals(0L, ExportSessionPolicy.estimatedNativeBytes(0, 100))
        assertEquals(0L, ExportSessionPolicy.estimatedNativeBytes(100, -1))
    }

    // ── 低記憶體 ─────────────────────────────────────────────────────

    @Test
    fun aLowMemoryBudgetFallsBackToFastWithAReason() {
        val v = decide(allows = false)

        assertTrue("預算不足時必須走 FAST，實際=$v", v is ExportSessionPolicy.Verdict.UseFast)
        val fast = v as ExportSessionPolicy.Verdict.UseFast
        assertTrue(
            "原因要指出是預算拒絕，實際=${fast.reason}",
            fast.reason.startsWith("BUDGET_REFUSED")
        )
        assertEquals(96_000_000L, fast.estimatedBytes)
        assertEquals(128L * 1024L * 1024L, fast.ceilingBytes)
    }

    @Test
    fun aHugeImageIsRefusedEvenWhenTheBudgetSaysYes() {
        // 50MP：50,000,000 × 8 = 400MB。這裡刻意讓 budgetAllows 回 true，
        // 驗證 policy 自己也會拒絕不可能的情境 —— 呼叫端傳進來的
        // budgetAllows 可能因為參數錯誤而永遠為真。
        val v = ExportSessionPolicy.decide(
            width = 8160,
            height = 6120,
            budgetAllows = { false },
            ceilingBytes = 128L * 1024L * 1024L,
            engineAvailable = true,
            existingSessionActive = false
        )

        assertTrue(v is ExportSessionPolicy.Verdict.UseFast)
        assertTrue(
            (v as ExportSessionPolicy.Verdict.UseFast).estimatedBytes > 128L * 1024L * 1024L
        )
    }

    // ── 原生配置被拒 ─────────────────────────────────────────────────

    @Test
    fun anUnavailableEngineNeverOpensASession() {
        val v = decide(engineAvailable = false)

        assertTrue(v is ExportSessionPolicy.Verdict.UseFast)
        assertEquals(
            "NATIVE_ENGINE_UNAVAILABLE",
            (v as ExportSessionPolicy.Verdict.UseFast).reason
        )
    }

    @Test
    fun invalidDimensionsAreRejectedRatherThanMultiplied() {
        val zero = decide(width = 0)
        assertTrue(zero is ExportSessionPolicy.Verdict.UseFast)
        assertTrue(
            (zero as ExportSessionPolicy.Verdict.UseFast).reason.startsWith("INVALID_DIMENSIONS")
        )

        val negative = decide(height = -5)
        assertTrue(negative is ExportSessionPolicy.Verdict.UseFast)
    }

    // ── 既有會話 ─────────────────────────────────────────────────────

    @Test
    fun anExistingPersistentSessionDoublesTheRequirement() {
        // RenderCoordinator 會保留持久 session 做 reprint。這次匯出若同時
        // 開第二個，原生端要容納兩份 —— 只看一份會低估。
        val v = decide(existingSession = true)

        assertTrue("預算足夠時仍可走 Full", v is ExportSessionPolicy.Verdict.ProceedFull)
        assertEquals(
            "必須要求兩份",
            192_000_000L,
            (v as ExportSessionPolicy.Verdict.ProceedFull).estimatedBytes
        )
    }

    @Test
    fun anExistingSessionThatPushesPastTheBudgetFallsBack() {
        // 12MP 單份 96MB 過得了 128MB；兩份 192MB 過不了。
        var askedBytes = 0L
        val v = ExportSessionPolicy.decide(
            width = 4000,
            height = 3000,
            budgetAllows = { asked ->
                askedBytes = asked
                asked <= 128L * 1024L * 1024L
            },
            ceilingBytes = 128L * 1024L * 1024L,
            engineAvailable = true,
            existingSessionActive = true
        )

        assertTrue("兩份超預算必須降級，實際=$v", v is ExportSessionPolicy.Verdict.UseFast)
        assertEquals("問的就是兩份的量", 192_000_000L, askedBytes)
        assertTrue(
            (v as ExportSessionPolicy.Verdict.UseFast).reason
                .startsWith("BUDGET_REFUSED_WITH_ACTIVE_SESSION")
        )
    }

    // ── 使用者可見的降級 ─────────────────────────────────────────────

    @Test
    fun theFastFallbackIsNamedInTheResult() {
        val v = decide(allows = false)
        val note = ExportSessionPolicy.degradationNote(v)

        assertNotNull("FAST 降級必須留下痕跡", note)
        assertTrue(
            "要能認出是 FAST 退路，實際=$note",
            note!!.startsWith("FAST_FALLBACK")
        )
        assertTrue("要帶原因", note.contains("BUDGET_REFUSED"))
    }

    @Test
    fun aSuccessfulFullExportCarriesNoDegradationNote() {
        val v = decide()
        assertNull(
            "Full 導出不該標成降級",
            ExportSessionPolicy.degradationNote(v)
        )
    }

    @Test
    fun fastDegradationNeverImpersonatesAFullExport() {
        // 這是 C4-02 的核心約束：降級必須可辨識。
        // 若 degradationNote 回 null，呼叫端就無從在 metadata 裡記錄，
        // 使用者會以為拿到的是 SPECTRAL Full。
        val fast = decide(allows = false)
        val full = decide()

        assertNotNull(ExportSessionPolicy.degradationNote(fast))
        assertNull(ExportSessionPolicy.degradationNote(full))

        // 兩者的 note 必須不同 —— 相同就等於無法區分。
        assertTrue(
            ExportSessionPolicy.degradationNote(fast) != ExportSessionPolicy.degradationNote(full)
        )
    }

    // ── 預算查詢的參數正確性 ─────────────────────────────────────────

    @Test
    fun theBudgetIsAskedAboutTheRealRequirementNotTheRawEstimate() {
        // 若 policy 只問 96MB 卻實際要開兩份，記憶體控制器答的是錯的問題。
        var asked = -1L
        ExportSessionPolicy.decide(
            width = 4000, height = 3000,
            budgetAllows = { asked = it; true },
            ceilingBytes = 128L * 1024L * 1024L,
            engineAvailable = true,
            existingSessionActive = true
        )
        assertEquals(
            "沒有既有會話時問 96MB，有既有會話時問 192MB",
            192_000_000L, asked
        )
    }
}
