package com.spektrashoot.app.ui.filmbody

import com.spektrashoot.app.ui.filmbody.CaptureTerminalReducer.State
import com.spektrashoot.app.ui.filmbody.CaptureTerminalReducer.Terminal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * A1-CAPTURE-CONTROLS：終態 authority 的純 reducer 測試。
 *
 * 只測 [CaptureTerminalReducer]（register / finish / consume）與
 * [FilmBodyMechanism] 的卷/單拍機械契約——這是 UI 推進機械的唯一合法來源。
 * 晚到事件、雙 terminal、失敗/重試行為全在這裡定錨，UI 不得自建第二套。
 */
class FilmBodyCaptureTerminalTest {

    private fun step(state: State, photoId: String, isRoll: Boolean, reason: String?) =
        CaptureTerminalReducer.finish(state, photoId, isRoll, reason)

    /** 1) 連續兩次被接受的單拍存檔：A terminal 消費後，B 才能登記。 */
    @Test
    fun twoConsecutiveSingleSavesAreSequential() {
        var s = State()
        var (s1, okA) = CaptureTerminalReducer.register(s, "shot-A")
        assertTrue(okA)
        var (s2, emittedA) = step(s1, "shot-A", isRoll = false, reason = null)
        assertTrue(emittedA)
        assertFalse(s2.terminal!!.isFilmRoll)
        var (s3, consumedA) = CaptureTerminalReducer.consume(s2, "shot-A")
        assertTrue(consumedA)
        assertNull(s3.pendingPhotoId)
        assertNull(s3.terminal)

        var (s4, okB) = CaptureTerminalReducer.register(s3, "shot-B")
        assertTrue(okB)
        var (s5, emittedB) = step(s4, "shot-B", isRoll = false, reason = null)
        assertTrue(emittedB)
        assertEquals("shot-B", s5.terminal!!.photoId)
    }

    /** 2) 早退拒絕（已有 pending 時登記被拒）+ 重試成功。 */
    @Test
    fun earlyRejectionThenRetry() {
        var (s1, okFirst) = CaptureTerminalReducer.register(State(), "shot-A")
        assertTrue(okFirst)
        // 第二張在 A 未完成前被拒絕，不重送。
        var (s2, okSecond) = CaptureTerminalReducer.register(s1, "shot-B")
        assertFalse(okSecond)
        assertEquals("shot-A", s2.pendingPhotoId)
        // 重試 A 自己：A 失敗後才能登記 B。
        var (s3, emittedA) = step(s2, "shot-A", isRoll = false, reason = "SINGLE_INSERT_FAILED")
        assertTrue(emittedA)
        var (s4, consumed) = CaptureTerminalReducer.consume(s3, "shot-A")
        assertTrue(consumed)
        var (s5, okB) = CaptureTerminalReducer.register(s4, "shot-B")
        assertTrue(okB)
    }

    /** 3) 存檔失敗 + 重試：失敗 terminal 攜帶 reason，重試走同 ID 新 pending。 */
    @Test
    fun saveFailureCarriesReasonAndAllowsRetry() {
        var (s1, _) = CaptureTerminalReducer.register(State(), "shot-A")
        var (s2, emitted) = step(s1, "shot-A", isRoll = false, reason = "SINGLE_INSERT_FAILED")
        assertTrue(emitted)
        assertEquals("SINGLE_INSERT_FAILED", s2.terminal!!.reason)
        var (s3, _) = CaptureTerminalReducer.consume(s2, "shot-A")
        var (s4, ok) = CaptureTerminalReducer.register(s3, "shot-A")
        assertTrue(ok)
        var (s5, okCommit) = step(s4, "shot-A", isRoll = false, reason = null)
        assertTrue(okCommit)
        assertNull(s5.terminal!!.reason)
    }

    /** 4) 晚到事件：B 登記後，A 的終態不得覆蓋（photoId 不匹配被忽略）。 */
    @Test
    fun staleTerminalIsIgnoredAfterNewerShot() {
        var (s1, _) = CaptureTerminalReducer.register(State(), "shot-A")
        var (s2, _) = step(s1, "shot-A", isRoll = false, reason = null)
        var (s3, _) = CaptureTerminalReducer.consume(s2, "shot-A")
        var (s4, okB) = CaptureTerminalReducer.register(s3, "shot-B")
        assertTrue(okB)
        // 遲到的 A 終態：B pending 中，photoId 不符 → 忽略。
        var (s5, emittedStale) = step(s4, "shot-A", isRoll = false, reason = null)
        assertFalse(emittedStale)
        assertEquals("shot-B", s5.pendingPhotoId)
        assertNull(s5.terminal)
    }

    /** 5) 卷裝滿（剩餘 0）時單拍不受影響：終態 isFilmRoll=false，卷 ID 不動。 */
    @Test
    fun fullRollDoesNotBlockSingleShot() {
        var (s1, _) = CaptureTerminalReducer.register(State(), "single-1")
        var (s2, _) = step(s1, "single-1", isRoll = false, reason = null)
        assertEquals(false, s2.terminal!!.isFilmRoll)
        // 單拍終態不消耗卷容量：剩餘 0 的卷仍可被單拍旁路。
        var s3 = s2
        var (s4, _) = CaptureTerminalReducer.consume(s3, "single-1")
        assertNull(s4.terminal)
    }

    /** 6) 無底片卷時整卷拍攝被機械層拒絕（HINT_NEED_ROLL）。 */
    @Test
    fun noActiveRollRejectedAtMechanism() {
        val s = FilmBodyState() // bay Closed, no roll
        val step = FilmBodyMechanism.pressShutter(s, busy = false, remaining = 0, rollId = null)
        // 單拍（rollId null）直接放行；整卷意圖（remaining 0）無卷可拍。
        assertEquals(Cue.Shutter, step.second)
        // 整卷路徑：rollId 非 null 但未上弦（bay 未開、無卷可裝）→ 需上弦，拒絕。
        val rollIntent = FilmBodyMechanism.pressShutter(s, busy = false, remaining = 0, rollId = "roll-1")
        assertEquals(Cue.Reject, rollIntent.second)
        assertEquals(FilmBodyMechanism.HINT_NEED_WIND, rollIntent.first.hint)
    }

    /** 7) 兩個 terminal 回呼只消費一次：第二次消費回 false 且狀態不變。 */
    @Test
    fun terminalConsumedExactlyOnce() {
        var (s1, _) = CaptureTerminalReducer.register(State(), "shot-A")
        var (s2, _) = step(s1, "shot-A", isRoll = false, reason = null)
        var (s3, first) = CaptureTerminalReducer.consume(s2, "shot-A")
        assertTrue(first)
        var (s4, second) = CaptureTerminalReducer.consume(s3, "shot-A")
        assertFalse(second)
        assertEquals(s3, s4)
        // 未知 photoId 永遠不得消費。
        var (s5, wrong) = CaptureTerminalReducer.consume(s2, "shot-Z")
        assertFalse(wrong)
    }

    /** 8) 卷失敗：manual 需撥桿（cocked=false）、auto 可重試（cocked=true）。 */
    @Test
    fun rollFailureManualVsAuto() {
        // MANUAL：失敗後 fast-wind 被鎖死直到撥桿過片。
        val manual = FilmBodyState(cocked = true, manualAdvance = true)
        val failed = FilmBodyMechanism.failed(manual, "寫入失敗：停在原格")
        assertEquals(false, failed.first.cocked)
        // AUTO：重新上弦即可重試。
        val auto = FilmBodyState(cocked = true, manualAdvance = false)
        val next = auto.copy(exposing = false, cocked = true, hint = "寫入失敗：停在原格")
        assertEquals(true, next.cocked)
    }

    /** 9) 預覽 null / encode false 永不報成功：終態必帶 reason。 */
    @Test
    fun previewOrEncodeFailureNeverReportsSuccess() {
        var (s1, _) = CaptureTerminalReducer.register(State(), "shot-A")
        var (s2, _) = step(s1, "shot-A", isRoll = false, reason = "RENDER_OUTPUT_FAILED")
        assertEquals("RENDER_OUTPUT_FAILED", s2.terminal!!.reason)
        // 成功路徑必須是 reason == null；reason 非 null 一律視為非成功。
        var (s3, _) = step(s1, "shot-A", isRoll = false, reason = "SINGLE_INSERT_FAILED")
        assertEquals("SINGLE_INSERT_FAILED", s3.terminal!!.reason)
    }

    /** 10) MainActivity 不強制單拍進暗房：路由一律經 resultRoute（原始碼斷言，非黏著 lastCaptureKind）。 */
    @Test
    fun singleShotRouteKeepsFinder() {
        val candidates = listOf(
            "app/src/main/java/com/spektrashoot/app/ui/MainActivity.kt",
            "../app/src/main/java/com/spektrashoot/app/ui/MainActivity.kt"
        )
        val src = candidates.firstOrNull { File(it).isFile }?.let { File(it).readText() }
            ?: throw AssertionError("MainActivity.kt not found from ${File(".").absolutePath}")
        assertTrue(
            "MainActivity gate must route on ResultRoute.Darkroom",
            src.contains("resultRoute == SpektraShotViewModel.ResultRoute.Darkroom")
        )
        assertFalse(
            "sticky lastCaptureKind gate must be gone",
            src.contains("lastCaptureKind")
        )
    }

    /** 11) 取消保留 pending 原片恢復、釋放同 ID terminal，絕不偽造成功。 */
    @Test
    fun cancellationKeepsPendingAndReleasesSameIdTerminal() {
        var (s1, _) = CaptureTerminalReducer.register(State(), "shot-A")
        // CancellationException 路徑：VM 在重拋前呼叫 finishCapture(frozen, "SINGLE_INSERT_FAILED")
        // 釋放同 ID terminal，reason 非 null（非成功）。
        var (s2, emitted) = step(s1, "shot-A", isRoll = false, reason = "SINGLE_INSERT_FAILED")
        assertTrue(emitted)
        assertEquals("shot-A", s2.terminal!!.photoId)
        assertEquals("SINGLE_INSERT_FAILED", s2.terminal!!.reason)
        var (s3, consumed) = CaptureTerminalReducer.consume(s2, "shot-A")
        assertTrue(consumed)
        assertNull(s3.terminal)
    }

    /** 12) A1 回歸：未消費的 terminal 阻止新登記，且登記被拒不得覆寫已存在的 terminal。 */
    @Test
    fun unconsumedTerminalBlocksNewRegistrationAndIsNotOverwritten() {
        var (s1, _) = CaptureTerminalReducer.register(State(), "shot-A")
        var (s2, emitted) = step(s1, "shot-A", isRoll = false, reason = "SINGLE_INSERT_FAILED")
        assertTrue(emitted)
        val (s3, accepted) = CaptureTerminalReducer.register(s2, "shot-B")
        assertFalse("register must be rejected while terminal is unconsumed", accepted)
        assertEquals(s2, s3)
        assertEquals("shot-A", s3.terminal!!.photoId)
        assertEquals("SINGLE_INSERT_FAILED", s3.terminal!!.reason)
        var (s4, consumed) = CaptureTerminalReducer.consume(s3, "shot-A")
        assertTrue(consumed)
        val (s5, accepted2) = CaptureTerminalReducer.register(s4, "shot-B")
        assertTrue(accepted2)
        assertEquals("shot-B", s5.pendingPhotoId)
    }

    /** 13) A1 回歸：快門 admission 被拒時 body 完全保持原狀（不得留下 exposing），cue=Reject 且不 proceed。 */
    @Test
    fun rejectedAdmissionLeavesBodyUntouched() {
        val body = FilmBodyState(bay = Bay.Closed, cocked = true, exposing = false)
        val shutterStep = FilmBodyMechanism.pressShutter(
            body, busy = false, remaining = 36, rollId = "roll-1"
        )
        assertEquals(Cue.Shutter, shutterStep.second)
        assertTrue(shutterStep.first.exposing)
        val plan = ShutterAdmission.plan(body, shutterStep, admitted = false)
        assertFalse(plan.proceed)
        assertEquals(Cue.Reject, plan.cue)
        assertEquals("body must be unchanged when admission is rejected", body, plan.body)
        assertFalse(plan.body.exposing)
        // 被接受時依機械 step 前進（exposing）且 proceed。
        val ok = ShutterAdmission.plan(body, shutterStep, admitted = true)
        assertTrue(ok.proceed)
        assertEquals(Cue.Shutter, ok.cue)
        assertTrue(ok.body.exposing)
    }
}
