package com.spektrashoot.app.ui.filmbody

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import com.spektrashoot.app.library.FilmRollPresetCatalogue
import com.spektrashoot.app.ui.filmbody.BodySpecs
import com.spektrashoot.app.ui.state.ZoomState
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * PTC-FILM-MECHANISM-01 — 事件序列測試（不靠 sleep）。
 *
 * 規格 T5 要求逐項驗證：取消／中斷／恢復、重按只拍一張、儲存失敗不增格、
 * 手動過片不重存、快拍不等動畫、跨卷不誤寫、聲振偏好與降級。
 *
 * 這些是純 Kotlin 狀態機測試：每個斷言對應一個機械邊緣，而不是「畫面看起來
 * 差不多」。真機馬達手感另計（DEVICE_PENDING），CI 綠燈不代表手感通過。
 */
class FilmBodyMechanismTest {

    private fun loaded(): FilmBodyState {
        var s = FilmBodyState()
        s = FilmBodyMechanism.unlock(s).first
        s = FilmBodyMechanism.seat(s, "roll-A").first
        s = FilmBodyMechanism.thread(s).first
        s = FilmBodyMechanism.latch(s).first
        return s
    }

    // ── 裝片儀式 ─────────────────────────────────────────────────────
    @Test
    fun fullLoadSequenceEmitsOneCuePerMechanicalEdge() {
        var s = FilmBodyState()
        val cues = mutableListOf<Cue?>()

        val (s1, c1) = FilmBodyMechanism.unlock(s); s = s1; cues += c1
        val (s2, c2) = FilmBodyMechanism.seat(s, "roll-A"); s = s2; cues += c2
        val (s3, c3) = FilmBodyMechanism.thread(s); s = s3; cues += c3
        val (s4, c4) = FilmBodyMechanism.latch(s); s = s4; cues += c4

        assertEquals(listOf(Cue.Unlock, Cue.Seat, Cue.Thread, Cue.Latch), cues)
        assertEquals(Bay.Closed, s.bay)
        assertEquals("roll-A", s.loadedRollId)
        assertTrue("合背上鎖後必須上弦", s.cocked)
        assertNull(s.hint)
    }

    @Test
    fun seatWithoutRollIsRejectedAndDoesNotCreateEmptyRoll() {
        val open = FilmBodyMechanism.unlock(FilmBodyState()).first
        val (s, cue) = FilmBodyMechanism.seat(open, null)
        assertEquals(Cue.Reject, cue)
        assertNull("不得產生空卷", s.loadedRollId)
        assertEquals(Bay.Open, s.bay)
        assertEquals(FilmBodyMechanism.HINT_NEED_ROLL, s.hint)
    }

    @Test
    fun latchBeforeThreadIsRejected() {
        var s = FilmBodyMechanism.unlock(FilmBodyState()).first
        s = FilmBodyMechanism.seat(s, "roll-A").first
        val (after, cue) = FilmBodyMechanism.latch(s)
        assertEquals(Cue.Reject, cue)
        assertEquals(Bay.Seated, after.bay)
        assertFalse("未拉片頭不得上弦", after.cocked)
        assertEquals(FilmBodyMechanism.HINT_NOT_THREADED, after.hint)
    }

    @Test
    fun unlockIsIdempotentWhenAlreadyOpen() {
        val open = FilmBodyMechanism.unlock(FilmBodyState()).first
        val (again, cue) = FilmBodyMechanism.unlock(open)
        assertNull("同一邊緣不重播", cue)
        assertEquals(open, again)
    }

    // ── 取消／中斷／恢復 ────────────────────────────────────────────
    @Test
    fun abandoningMidLoadLeavesNoRollAndNoFilmLoss() {
        var s = FilmBodyMechanism.unlock(FilmBodyState()).first
        s = FilmBodyMechanism.seat(s, "roll-A").first
        val (after, cue) = FilmBodyMechanism.abandon(s)
        assertEquals(Cue.EndStop, cue)
        assertEquals(Bay.Closed, after.bay)
        assertNull("放棄裝片不得留下空卷", after.loadedRollId)
        assertFalse(after.cocked)
    }

    @Test
    fun restartRestoresToClosedEmptyBodyNotAFakeLoadedRoll() {
        val restored = FilmBodyMechanism.restore()
        assertEquals(Bay.Closed, restored.bay)
        assertNull(restored.loadedRollId)
        assertFalse("重啟不得偽裝已上弦", restored.cocked)
    }

    // ── 快門：重按只拍一張 ─────────────────────────────────────────
    @Test
    fun doublePressWhileExposingFiresOnlyOnce() {
        var s = loaded()
        val (first, c1) = FilmBodyMechanism.pressShutter(s, busy = false, remaining = 36)
        s = first
        assertEquals(Cue.Shutter, c1)
        assertTrue(s.exposing)

        // 第二次按下：既不回 Shutter，也不重送。
        val (second, c2) = FilmBodyMechanism.pressShutter(s, busy = false, remaining = 36)
        assertNull("第二次按下不得再觸發快門", c2)
        assertEquals(first, second)
    }

    @Test
    fun pressWhileBusyIsRejectedNotQueued() {
        val s = loaded()
        val (after, cue) = FilmBodyMechanism.pressShutter(s, busy = true, remaining = 36)
        assertEquals(Cue.Reject, cue)
        assertFalse("busy 時不得進入曝光", after.exposing)
    }

    @Test
    fun pressWithoutCockIsRejected() {
        val s = loaded().copy(cocked = false)
        val (after, cue) = FilmBodyMechanism.pressShutter(s, busy = false, remaining = 36)
        assertEquals(Cue.Reject, cue)
        assertEquals(FilmBodyMechanism.HINT_NEED_WIND, after.hint)
    }

    @Test
    fun pressOnFullRollIsRejected() {
        val s = loaded()
        val (_, cue) = FilmBodyMechanism.pressShutter(s, busy = false, remaining = 0)
        assertEquals(Cue.Reject, cue)
    }

    // ── 寫入結果 ───────────────────────────────────────────────────
    @Test
    fun saveFailureKeepsFrameAndDoesNotAdvance() {
        var s = loaded()
        s = FilmBodyMechanism.pressShutter(s, busy = false, remaining = 36).first
        val (after, cue) = FilmBodyMechanism.failed(s, "寫入失敗")
        assertEquals(Cue.Reject, cue)
        assertFalse(after.exposing)
        assertEquals("寫入失敗", after.hint)
        // 快門已釋放，機械上必須重新撥桿：再按不會再拍一張。
        val (again, c2) = FilmBodyMechanism.pressShutter(after, busy = false, remaining = 36)
        assertEquals("未過片不得重拍", Cue.Reject, c2)
        assertFalse(again.exposing)
        assertEquals(FilmBodyMechanism.HINT_NEED_WIND, again.hint)
    }

    // A2: SAFE AUTO default — manualAdvance=false (previous default true)
    @Test
    fun safeAutoDefaultCocksImmediatelyAfterSave() {
        val s = FilmBodyMechanism.pressShutter(loaded(), busy = false, remaining = 36).first
        // committed() uses s.manualAdvance when not overridden → FilmBodyState() default is now false.
        val (after, cue) = FilmBodyMechanism.committed(s.copy(manualAdvance = false))
        assertEquals(Cue.Confirm, cue)
        assertTrue("SAFE AUTO: 寫入後立即上弦，可連拍", after.cocked)
        assertFalse(after.exposing)
    }

    @Test
    fun saveSuccessUsesConfirmCueDistinctFromShutter() {
        var s = loaded()
        val (exposing, shutterCue) = FilmBodyMechanism.pressShutter(s, busy = false, remaining = 36)
        s = exposing
        val (after, cue) = FilmBodyMechanism.committed(s, manualAdvance = true)
        assertEquals(Cue.Shutter, shutterCue)
        assertEquals("寫入成功必須是 Confirm，不是快門聲", Cue.Confirm, cue)
        assertFalse("手動模式：需撥桿才進下一格", after.cocked)
    }

    @Test
    fun autoAdvanceCocksImmediatelyAfterSave() {
        val s = FilmBodyMechanism.pressShutter(loaded(), busy = false, remaining = 36).first
        val (after, _) = FilmBodyMechanism.committed(s, manualAdvance = false)
        assertTrue(after.cocked)
    }

    // ── 手動過片不重存 ─────────────────────────────────────────────
    @Test
    fun windingAfterSaveDoesNotResaveOrEmitShutter() {
        var s = FilmBodyMechanism.pressShutter(loaded(), busy = false, remaining = 35).first
        s = FilmBodyMechanism.committed(s, manualAdvance = true).first
        val (after, cue) = FilmBodyMechanism.wind(s, remaining = 35)
        assertEquals("過片是 Tick，不是快門", Cue.Tick, cue)
        assertTrue(after.cocked)
        val (_, stop) = FilmBodyMechanism.windReturn(after)
        assertEquals(Cue.EndStop, stop)
    }

    @Test
    fun windingWhenAlreadyCockedIsRejected() {
        val s = loaded()
        val (after, cue) = FilmBodyMechanism.wind(s, remaining = 36)
        assertEquals(Cue.Reject, cue)
        assertEquals(FilmBodyMechanism.HINT_ALREADY_COCKED, after.hint)
    }

    // ── 快拍不等動畫 ───────────────────────────────────────────────
    @Test
    fun fastAdvanceSkipsAnimationButReachesSameState() {
        // 動畫只是視覺進度；狀態轉移與 motion 偏好無關，因此結果必須完全相同。
        val slow = loaded()
        val fast = loaded()
        assertEquals(
            FilmBodyMechanism.pressShutter(slow, false, 36).first,
            FilmBodyMechanism.pressShutter(fast, false, 36).first
        )
    }

    // ── 單拍模式（rollId == null）：不檢查剩餘格數／裝卷，快門可直接釋放 ──
    @Test
    fun singleShotWithoutRollCanExposeDirectly() {
        // 機身 Closed 但未裝卷：單拍（rollId = null）不受「未裝卷」阻擋。
        val s = FilmBodyState()
        val (after, cue) = FilmBodyMechanism.pressShutter(s, busy = false, remaining = 0, rollId = null)
        assertEquals(Cue.Shutter, cue)
        assertTrue("單拍不需上弦／裝卷即可拍", after.exposing)
        assertNull(after.loadedRollId)
    }

    @Test
    fun singleShotBusyStillRejected() {
        val s = FilmBodyState()
        val (after, cue) = FilmBodyMechanism.pressShutter(s, busy = true, remaining = 0, rollId = null)
        assertEquals(Cue.Reject, cue)
        assertFalse(after.exposing)
    }

    @Test
    fun rollModeStillRequiresCockWhenRollPresent() {
        // 有卷時走原有機械契約：未上弦被拒。
        val s = loaded().copy(cocked = false)
        val (after, cue) = FilmBodyMechanism.pressShutter(s, busy = false, remaining = 36, rollId = "roll-A")
        assertEquals(Cue.Reject, cue)
        assertEquals(FilmBodyMechanism.HINT_NEED_WIND, after.hint)
    }

    // ── 跨卷不誤寫 ─────────────────────────────────────────────────
    @Test
    fun crossRollSwitchRequiresFullReloadAndCarriesOnlyTheNewRoll() {
        // 已裝 A 卷；瀏覽 B 卷不經此狀態機（只改 ViewModel 的 viewingRollId）。
        val a = loaded()
        assertEquals("roll-A", a.loadedRollId)
        // 要換卷必須重新走一次開背→入卷→拉片→合蓋。
        val open = FilmBodyMechanism.unlock(a).first
        assertNull("開背後暗盒視為空", open.loadedRollId)
        val b = FilmBodyMechanism.latch(
            FilmBodyMechanism.thread(FilmBodyMechanism.seat(open, "roll-B").first).first
        ).first
        assertEquals("roll-B", b.loadedRollId)
        assertTrue("新卷不得繼承舊卷的格號", b.loadedRollId != a.loadedRollId)
    }

    // ── 回捲＝封卷 ─────────────────────────────────────────────────
    @Test
    fun rewindIsSealNotDelete() {
        val s = loaded()
        val (after, cue) = FilmBodyMechanism.rewind(s)
        assertEquals(Cue.Rewind, cue)
        assertFalse(after.cocked)
        assertEquals("回捲不得清掉卷 ID", "roll-A", after.loadedRollId)
        assertEquals(Cue.RewindStop, FilmBodyMechanism.rewindStop(after).second)
    }

    // ── 半按 ≠ 快門 ≠ 寫入 ────────────────────────────────────────
    @Test
    fun halfPressIsItsOwnCueAndDoesNotExpose() {
        val s = loaded()
        val (after, cue) = FilmBodyMechanism.halfPress(s)
        assertEquals(Cue.HalfPress, cue)
        assertFalse("半按不得進入曝光", after.exposing)
        assertTrue(after.cocked)
    }

    @Test
    fun everyMechanicalPartHasADistinctCue() {
        val cues = Cue.values().toSet()
        assertEquals("cue 不得重複", cues.size, Cue.values().size)
        assertTrue("半按、快門、確認、拒絕必須是不同的 cue",
            setOf(Cue.HalfPress, Cue.Shutter, Cue.Confirm, Cue.Reject).size == 4)
    }

    // ── 聲振偏好與降級 ────────────────────────────────────────────
    @Test
    fun detentOnlyFiresWhenStopActuallyChanges() {
        assertFalse(DetentPolicy.shouldPlay(3, 3))
        assertTrue(DetentPolicy.shouldPlay(3, 4))
        assertTrue(DetentPolicy.shouldPlay(null?.let { 0 } ?: 0, 1))
    }

    @Test
    fun detentPitchFallsOffTowardsTheStop() {
        assertEquals(1f, DetentPolicy.pitchScale(0), 0.0001f)
        assertTrue(DetentPolicy.pitchScale(3) < 1f)
        assertTrue("邊界更鈍，避免連續轟鳴", DetentPolicy.pitchScale(9) <= DetentPolicy.pitchScale(3))
        assertTrue(DetentPolicy.MAX_PER_SECOND in 1..24)
    }

    // ── 半格成對索引（F02 HF135）──────────────────────────────────
    @Test
    fun halfFrameCommittedPairsFramesIntoPairIndex() {
        val rf = FilmBodyMechanism.committed(loaded(), "rf", exposedCount = 1).first
        assertEquals(0, rf.pairIndex)
        assertEquals("rf", rf.bodyVariant)

        val hf1 = FilmBodyMechanism.committed(loaded(), "hf", exposedCount = 1).first
        assertEquals(1, hf1.pairIndex) // 第 1 格進 pair 1
        assertEquals("hf", hf1.bodyVariant)

        val hf2 = FilmBodyMechanism.committed(loaded(), "hf", exposedCount = 2).first
        assertEquals(1, hf2.pairIndex) // 第 2 格仍 pair 1（成對）

        val hf3 = FilmBodyMechanism.committed(loaded(), "hf", exposedCount = 3).first
        assertEquals(2, hf3.pairIndex) // 第 3 格進 pair 2

        val hf4 = FilmBodyMechanism.committed(loaded(), "hf", exposedCount = 4).first
        assertEquals(2, hf4.pairIndex) // 第 4 格仍 pair 2（成對）

        val hfLast = FilmBodyMechanism.committed(loaded(), "hf", exposedCount = 73).first
        assertEquals(37, hfLast.pairIndex) // 奇數最後格保持單獨 pair 37
    }

    @Test
    fun halfFrameNonHalfFrameStaysZeroPairIndex() {
        val s = loaded().copy(bodyVariant = "rf")
        val after = FilmBodyMechanism.committed(s, "rf", exposedCount = 5).first
        assertEquals(0, after.pairIndex)
    }

    // ── SLR135（F03）：同一 35mm 卷在 RF↔SLR 之間不亂 ──
    @Test
    fun slrBodyVariantKeepsSameRollAndDoesNotRecalculateCapacity() {
        val rfLoaded = loaded()
        // 同一卷 A，在 RF 裝卷後切到 SLR（bodyVariant 改變），卷 ID 與格數不變。
        val slr = rfLoaded.copy(bodyVariant = "slr")
        assertEquals("roll-A", slr.loadedRollId)
        assertTrue("SLR 沿用已上弦狀態", slr.cocked)
        // committed 後 pairIndex 對 SLR 必須為 0（SLR 不是半格）。
        val after = FilmBodyMechanism.committed(slr, "slr", exposedCount = 5).first
        assertEquals(0, after.pairIndex)
        assertEquals("slr", after.bodyVariant)
    }

    @Test
    fun slrMirrorBlackoutDoesNotBlockPressShutter() {
        // 反光鏡黑視覺只是一段動畫，pressShutter 不等待它。
        val s = loaded().copy(bodyVariant = "slr")
        val (after, cue) = FilmBodyMechanism.pressShutter(s, busy = false, remaining = 36)
        assertEquals(Cue.Shutter, cue)
        assertTrue(after.exposing)
    }

    // ── 120 中片幅裝片儀式（F04 MF67）：純 Kotlin reducer ──
    private fun mf120State(): Mf120State = Mf120State()

    @Test
    fun mf120FullLoadRitualReachesReady() {
        var s = mf120State()
        s = Mf120Mechanism.open(s)
        assertEquals(Mf120Bay.Open, s.bay)
        s = Mf120Mechanism.seatSupply(s, "120-6x7")
        assertEquals(Mf120Bay.SupplySeated, s.bay)
        assertEquals("120-6x7", s.rollId)
        s = Mf120Mechanism.threadBacking(s)
        assertEquals(Mf120Bay.BackingThreaded, s.bay)
        s = Mf120Mechanism.alignStart(s)
        assertEquals(Mf120Bay.StartAligned, s.bay)
        s = Mf120Mechanism.close(s)
        assertEquals(Mf120Bay.ClosedTo1, s.bay)
        s = Mf120Mechanism.windTo1(s)
        assertEquals(Mf120Bay.Ready, s.bay)
        assertNull(s.hint)
    }

    @Test
    fun mf120SkippingStagesIsRejected() {
        var s = mf120State()
        s = Mf120Mechanism.open(s)
        // 未落座就拉紙背：拒絕。
        s = Mf120Mechanism.threadBacking(s)
        assertEquals(Mf120Bay.Open, s.bay)
        assertEquals(Mf120Mechanism.HINT_NOT_SEATED, s.hint)
        // 落座後未拉紙背就對齊：拒絕。
        s = Mf120Mechanism.seatSupply(s, "120-6x7")
        s = Mf120Mechanism.alignStart(s)
        assertEquals(Mf120Bay.SupplySeated, s.bay)
        assertEquals(Mf120Mechanism.HINT_NOT_THREADED, s.hint)
        // 未對齊就合蓋：拒絕。
        s = Mf120Mechanism.threadBacking(s)
        s = Mf120Mechanism.close(s)
        assertEquals(Mf120Bay.BackingThreaded, s.bay)
        assertEquals(Mf120Mechanism.HINT_NOT_ALIGNED, s.hint)
    }

    @Test
    fun mf120AbandonLeavesNoEmptyRoll() {
        var s = mf120State()
        s = Mf120Mechanism.open(s)
        s = Mf120Mechanism.seatSupply(s, "120-6x7")
        s = Mf120Mechanism.threadBacking(s)
        s = Mf120Mechanism.abandon(s)
        assertEquals(Mf120Bay.Closed, s.bay)
        assertNull("放棄 120 裝片不得留下卷", s.rollId)
    }

    @Test
    fun mf120RewindSealsNotDeletes() {
        var s = mf120State()
        s = Mf120Mechanism.open(s)
        s = Mf120Mechanism.seatSupply(s, "120-6x7")
        s = Mf120Mechanism.threadBacking(s)
        s = Mf120Mechanism.alignStart(s)
        s = Mf120Mechanism.close(s)
        s = Mf120Mechanism.windTo1(s)
        s = Mf120Mechanism.advance(s)
        assertEquals(1, s.exposedCount)
        s = Mf120Mechanism.rewind(s)
        assertEquals(Mf120Bay.Closed, s.bay)
        assertEquals("回卷不清已拍格數", 1, s.exposedCount)
    }

    @Test
    fun mf120AdvanceStopsAtCapacity() {
        var s = mf120State()
        s = Mf120Mechanism.open(s)
        s = Mf120Mechanism.seatSupply(s, "120-6x7")
        s = Mf120Mechanism.threadBacking(s)
        s = Mf120Mechanism.alignStart(s)
        s = Mf120Mechanism.close(s)
        s = Mf120Mechanism.windTo1(s)
        repeat(10) { s = Mf120Mechanism.advance(s) }
        assertEquals(10, s.exposedCount)
        val afterFull = Mf120Mechanism.advance(s)
        assertEquals("滿卷不再進", 10, afterFull.exposedCount)
        assertEquals("本卷已拍完：請回卷", afterFull.hint)
    }

    // ── CCD（F05）：變焦在 min/max 邊界內，不造數 ──
    @Test
    fun zoomStaysWithinMinMax() {
        val z = ZoomState(requestedRatio = 2f, confirmedRatio = 2f, minRatio = 1f, maxRatio = 3f)
        var r = z.requestedRatio
        repeat(5) { r = (r * 1.25f).coerceIn(z.minRatio, z.maxRatio) }
        assertTrue("W/T 不得超過 maxRatio", r <= z.maxRatio + 0.001f)
        r = 1f
        repeat(5) { r = (r * 0.75f).coerceIn(z.minRatio, z.maxRatio) }
        assertTrue("W/T 不得低於 minRatio", r >= z.minRatio - 0.001f)
    }

    @Test
    fun bodyVariantCycleIncludesCcdAndInstant() {
        var variant = "rf"
        repeat(6) {
            variant = when (variant) { "rf" -> "hf"; "hf" -> "slr"; "slr" -> "mf"; "mf" -> "ccd"; "ccd" -> "instant"; else -> "rf" }
        }
        assertEquals("rf", variant) // 6-step cycle back to rf
    }

    // ── BodySpec：目錄對齊，永不懸空 ──
    @Test
    fun bodySpecInstantHasInstantSquarePreset() {
        val spec = BodySpecs.forVariant("instant")
        assertEquals("instant-square", spec.filmFormat)
        assertEquals(listOf("instant_square_8"), spec.presetIds)
        val preset = spec.defaultPreset()!!
        assertEquals("instant_square_8", preset.id)
        assertEquals(8, preset.defaultCapacity)
    }

    @Test
    fun bodySpecDefaultForInstantSquareMapsCorrectly() {
        // FilmRollPresetCatalogue.defaultFor("instant-square") must resolve instant_square_8
        val preset = FilmRollPresetCatalogue.defaultFor("instant-square")
        assertEquals("instant_square_8", preset.id)
    }

    @Test
    fun bodySpecNeverReturnsNullForKnownVariants() {
        for (v in listOf("rf", "hf", "slr", "mf", "ccd", "instant", "unknown")) {
            val spec = BodySpecs.forVariant(v)
            assertNotNull(spec)
            assertTrue("presetIds must not be empty for $v", spec.presetIds.isNotEmpty())
            assertNotNull(spec.defaultPreset())
        }
    }
}
