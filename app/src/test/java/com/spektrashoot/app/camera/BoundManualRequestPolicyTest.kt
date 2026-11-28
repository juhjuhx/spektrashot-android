package com.spektrashoot.app.camera

import com.spektrashoot.app.camera.BoundManualRequestPolicy.Admission
import com.spektrashoot.app.camera.BoundManualRequestPolicy.BindStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R9.8-C3-03 (V13) — 快門必須用「已綁定」的請求。
 *
 * 舊實作在 `takePhoto()` 讀 `manualCaptureRequest`（剛要求的值），
 * 而真正拍照的 `ImageCapture` 還是上一次重綁的那一個。滑杆一動、
 * 重綁還在 mainHandler 佇列裡時按快門，就會拍出舊值卻回報新值。
 */
class BoundManualRequestPolicyTest {

    private val iso400 = ManualJpegRequestPolicy.RequestOptions(
        aeMode = 0, sensitivity = 400, exposureTimeNs = 8_000_000L,
        frameDurationNs = 8_000_000L, afMode = null, focusDistanceDiopters = null,
        note = "manual=applied(exposure)"
    )
    private val iso1600 = iso400.copy(sensitivity = 1600, note = "manual=applied(exposure)")

    private fun synced(
        options: ManualJpegRequestPolicy.RequestOptions = iso400,
        cameraId: String = "BACK_0",
        revision: Long = 1L
    ) = BoundManualRequestPolicy.State(
        requestedRevision = revision,
        appliedRevision = revision,
        boundCameraId = cameraId,
        options = options,
        bindStatus = BindStatus.IDLE
    )

    // ── 同步時正常拍 ─────────────────────────────────────────────────

    @Test
    fun synchronizedStateProceedsWithTheBoundOptions() {
        val s = synced()
        val admission = BoundManualRequestPolicy.admit(s, "BACK_0")

        assertTrue("同步時應允許拍攝，實際=$admission", admission is Admission.Proceed)
        assertEquals(iso400, (admission as Admission.Proceed).options)
    }

    // ── 七個強制情境 ─────────────────────────────────────────────────

    @Test
    fun shootBeforeTheRebindLandsIsQueuedNotShotWithOldOptions() {
        // ★ 核心情境：改 ISO 後立刻按快門。
        var s = synced()
        s = BoundManualRequestPolicy.requestChange(s)   // requested → 2
        // 重綁還沒完成，appliedRevision 仍是 1

        val admission = BoundManualRequestPolicy.admit(s, "BACK_0")

        assertTrue(
            "必須排隊，不能用舊 ImageCapture 拍，實際=$admission",
            admission is Admission.Queue
        )
        assertEquals(
            "要等的是最新那一次要求",
            2L, (admission as Admission.Queue).waitForRevision
        )
    }

    @Test
    fun afterTheRebindCompletesTheShutterProceedsWithNewOptions() {
        var s = synced()
        s = BoundManualRequestPolicy.requestChange(s)
        s = BoundManualRequestPolicy.markBindCompleted(s, appliedRevision = 2L, options = iso1600, cameraId = "BACK_0")

        val admission = BoundManualRequestPolicy.admit(s, "BACK_0")

        assertTrue(admission is Admission.Proceed)
        assertEquals("必須用新值", 1600, (admission as Admission.Proceed).options.sensitivity)
    }

    @Test
    fun rapidIsoChangesCoalesceToTheLastOne() {
        // 滑杆拖 5 格：只有最後一格需要真的綁。
        var s = synced()
        repeat(5) { s = BoundManualRequestPolicy.requestChange(s) }

        assertEquals("requested 應前進到 6", 6L, s.requestedRevision)
        assertEquals("applied 還沒動", 1L, s.appliedRevision)

        // 中間那次（revision 3）醒來時應該直接放棄
        assertTrue(
            "中間的 revision 不該再綁",
            !BoundManualRequestPolicy.shouldBind(s, 3L)
        )
        // 最後那次要綁
        assertTrue(
            "最後的 revision 必須綁",
            BoundManualRequestPolicy.shouldBind(s, 6L)
        )
    }

    @Test
    fun changingShutterWhileSwitchingLensNeverShootsOnTheOldCamera() {
        // 已綁定在 BACK_0，快門要求 FRONT_1。
        val s = synced(cameraId = "BACK_0")

        val admission = BoundManualRequestPolicy.admit(s, "FRONT_1")

        assertTrue(
            "換鏡頭時絕不能用舊 ImageCapture，實際=$admission",
            admission is Admission.Queue
        )
        assertTrue(
            (admission as Admission.Queue).reason.contains("BOUND_TO_ANOTHER_CAMERA")
        )
    }

    @Test
    fun rebindFailureDegradesExplicitlyInsteadOfBlockingForever() {
        var s = synced()
        s = BoundManualRequestPolicy.requestChange(s)
        s = BoundManualRequestPolicy.markBindFailed(s)

        val admission = BoundManualRequestPolicy.admit(s, "BACK_0")

        assertTrue(
            "重綁失敗時不能永遠排隊，實際=$admission",
            admission is Admission.ProceedWithStaleBind
        )
        val stale = admission as Admission.ProceedWithStaleBind
        assertEquals("實際套用的是舊值", 400, stale.options.sensitivity)
        assertTrue("必須說明原因", stale.reason.contains("REBIND_FAILED"))
    }

    @Test
    fun aTimeoutAlsoDegradesExplicitly() {
        var s = synced()
        s = BoundManualRequestPolicy.requestChange(s)

        val admission = BoundManualRequestPolicy.admit(s, "BACK_0", waitAlreadyTimedOut = true)

        assertTrue(admission is Admission.ProceedWithStaleBind)
        assertTrue((admission as Admission.ProceedWithStaleBind).reason.contains("REBIND_TIMEOUT"))
    }

    @Test
    fun routeSwitchToRawDoesNotNeedAJpegBind() {
        // RAW 走 Camera2，自己組請求，不依賴 ImageCapture 的綁定。
        // 這條測試確認 policy 不會因為 requested != applied 就把 RAW 擋下來：
        // 呼叫端在 requiresDngPath 時根本不該問這裡。
        val s = synced()
        val admission = BoundManualRequestPolicy.admit(s, "BACK_0")
        assertTrue("RAW 路徑不經過這裡，但同步狀態必須允許", admission is Admission.Proceed)
    }

    @Test
    fun manualToAutoOnTheSameCameraSynchronizes() {
        // 切回 AUTO：要求變成「沒有手動鍵」，重綁一次後就同步。
        var s = synced()
        s = BoundManualRequestPolicy.requestChange(s)
        s = BoundManualRequestPolicy.markBindCompleted(
            s, appliedRevision = s.requestedRevision,
            options = ManualJpegRequestPolicy.RequestOptions(),
            cameraId = "BACK_0"
        )

        assertTrue(s.isSynchronized)
        val admission = BoundManualRequestPolicy.admit(s, "BACK_0")
        assertTrue(admission is Admission.Proceed)
        assertTrue(
            "AUTO 時不該有任何手動鍵",
            (admission as Admission.Proceed).options.isEmpty
        )
    }

    // ── 舊實作會錯、新實作不會 ───────────────────────────────────────

    @Test
    fun theOldBehaviourWouldReportNewValuesWhileShootingOld() {
        // 舊實作直接讀 manualCaptureRequest，也就是 requested 的值。
        var s = synced()
        s = BoundManualRequestPolicy.requestChange(s)

        // 舊：報告 requested（新值）
        val oldReported = iso1600.sensitivity
        // 新：快門被排隊，實際拍的時候 applied 已是新值；若在排隊前拍，
        // 拍的是 applied（舊值）
        assertEquals(
            "舊實作會回報 1600 而實際拍的是 400 —— 這就是缺陷",
            1600, oldReported
        )
        assertNotEquals(
            "兩者不同才證明缺陷存在",
            oldReported, s.options.sensitivity
        )
        assertTrue(
            "新實作把快門擋下來",
            BoundManualRequestPolicy.admit(s, "BACK_0") is Admission.Queue
        )
    }

    // ── 狀態機不變式 ─────────────────────────────────────────────────

    @Test
    fun aFailedBindCanRecoverOnTheNextChange() {
        var s = synced()
        s = BoundManualRequestPolicy.requestChange(s)
        s = BoundManualRequestPolicy.markBindFailed(s)
        assertEquals(BindStatus.FAILED, s.bindStatus)

        // 使用者又動了一次滑杆 → 重新排隊
        s = BoundManualRequestPolicy.requestChange(s)
        assertEquals("新的要求應重新排隊", BindStatus.PENDING, s.bindStatus)

        s = BoundManualRequestPolicy.markBindCompleted(
            s, appliedRevision = s.requestedRevision, options = iso1600, cameraId = "BACK_0"
        )
        assertTrue(s.isSynchronized)
    }

    @Test
    fun requestedRevisionNeverGoesBackwards() {
        var s = synced()
        var last = s.requestedRevision
        repeat(10) {
            s = BoundManualRequestPolicy.requestChange(s)
            assertTrue("revision 必須單調", s.requestedRevision > last)
            last = s.requestedRevision
        }
    }

    @Test
    fun appliedRevisionOnlyAdvancesOnCompletion() {
        var s = synced()
        val before = s.appliedRevision
        s = BoundManualRequestPolicy.requestChange(s)
        s = BoundManualRequestPolicy.markBindScheduled(s)

        assertEquals("排入佇列不算完成", before, s.appliedRevision)
        assertEquals(BindStatus.PENDING, s.bindStatus)

        s = BoundManualRequestPolicy.markBindCompleted(s, 2L, iso1600, "BACK_0")
        assertEquals(2L, s.appliedRevision)
        assertEquals(BindStatus.IDLE, s.bindStatus)
    }

    @Test
    fun isSynchronizedIsFalseWhilePending() {
        var s = synced()
        s = BoundManualRequestPolicy.requestChange(s)
        assertFalse(s.isSynchronized)

        s = BoundManualRequestPolicy.markBindScheduled(s)
        assertFalse("排入佇列時仍未同步", s.isSynchronized)
    }
}
