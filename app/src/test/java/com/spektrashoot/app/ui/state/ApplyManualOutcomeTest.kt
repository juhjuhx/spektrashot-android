package com.spektrashoot.app.ui.state

import com.spektrashoot.app.camera.ManualCaptureOutcome
import com.spektrashoot.app.camera.ManualControlVerdicts
import com.spektrashoot.app.camera.ManualControlVerdicts.ControlVerdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R9.8-C3-02 (V13) — 逐項套用結論到 UI 狀態。
 *
 * 這裡測的是 `applyManualOutcome` 的三條規則，全部在 JVM 裡跑，
 * 不需要開相機 —— 「曝光成功、對焦失敗」這種情境在真機上極難重現。
 */
class ApplyManualOutcomeTest {

    private fun bound() = ManualControlTransitions.bindCapabilities(
        ManualControlTransitions.initial(),
        com.spektrashoot.app.camera.ManualCameraCapabilities(
            cameraId = "BACK_0",
            isLogical = false,
            physicalCameraIds = emptyList(),
            supportsManualSensor = true,
            isoRange = 100..1600,
            exposureTimeRangeNs = 1_000L..300_000_000L,
            maxFrameDurationNs = 300_000_000L,
            minFocusDistanceDiopters = 10f,
            afAvailableModes = setOf(0, 4),
            aeAvailableModes = setOf(0, 1),
            diagnostic = "test"
        )
    )

    private fun manualWithExposureAndFocus(): ManualControlState {
        var s = bound()
        s = ManualControlTransitions.setMode(s, ManualMode.MANUAL)
        s = ManualControlTransitions.requestExposure(s, iso = 800, exposureTimeNs = 8_000_000L)
        s = ManualControlTransitions.requestFocus(s, diopters = 0.5f)
        return s
    }

    private fun outcome(
        applied: Boolean = true,
        note: String = "manual=confirmed(exposure=confirmed,focus=confirmed)",
        failureReason: String? = null,
        perControl: ManualControlVerdicts.PerControl? = null
    ) = ManualCaptureOutcome(applied, note, failureReason, perControl)

    private fun per(
        exposure: ControlVerdict = ControlVerdict.Confirmed("iso=800"),
        focus: ControlVerdict = ControlVerdict.Confirmed("focus=0.5")
    ) = ManualControlVerdicts.PerControl(exposure, focus)

    private fun apply(
        state: ManualControlState,
        outcome: ManualCaptureOutcome,
        wantsExposure: Boolean = true,
        wantsFocus: Boolean = true,
        plannedIso: Int? = 800,
        plannedNs: Long? = 8_000_000L,
        plannedFocus: Float? = 0.5f
    ) = applyManualOutcome(
        state = state,
        outcome = outcome,
        generation = state.generation,
        wantsExposure = wantsExposure,
        wantsFocus = wantsFocus,
        plannedIso = plannedIso,
        plannedExposureTimeNs = plannedNs,
        plannedFocusDiopters = plannedFocus
    )

    // ── 七個情境 ─────────────────────────────────────────────────────

    @Test
    fun exposureOnlyConfirmsExposureAndLeavesFocusAlone() {
        val s = manualWithExposureAndFocus()
        val after = apply(
            s,
            outcome(perControl = per(focus = ControlVerdict.NotRequested)),
            wantsFocus = false
        )

        assertTrue("曝光應確認", after.exposure.isConfirmed)
        assertEquals(800, after.exposure.confirmedIso)
        assertNull("沒要求對焦時對焦不該被寫", after.focus.confirmedDiopters)
        assertFalse("對焦不該變成失敗", after.focus.status == ControlStatus.FAILED)
    }

    @Test
    fun focusOnlyConfirmsFocusAndNeverTouchesExposure() {
        // ★ MF-only 快門不得被報成曝光失敗。
        val s = manualWithExposureAndFocus()
        val after = apply(
            s,
            outcome(perControl = per(exposure = ControlVerdict.NotRequested)),
            wantsExposure = false
        )

        assertTrue("對焦應確認", after.focus.isConfirmed)
        assertEquals(0.5f, after.focus.confirmedDiopters!!, 0.001f)
        assertNull("沒要求曝光時曝光欄位不動", after.exposure.confirmedIso)
        assertFalse(
            "MF-only 不得把曝光標成失敗，實際=${after.exposure.status}",
            after.exposure.status == ControlStatus.FAILED
        )
    }

    @Test
    fun bothConfirmedUpdatesBothFields() {
        val s = manualWithExposureAndFocus()
        val after = apply(s, outcome(perControl = per()))

        assertTrue(after.exposure.isConfirmed)
        assertTrue(after.focus.isConfirmed)
        assertEquals(800, after.exposure.confirmedIso)
        assertEquals(0.5f, after.focus.confirmedDiopters!!, 0.001f)
    }

    @Test
    fun focusConfirmedWithExposureInconclusiveKeepsFocusConfirmed() {
        val s = manualWithExposureAndFocus()
        val after = apply(
            s,
            outcome(
                note = "manual=confirmed(focus=confirmed)",
                perControl = per(exposure = ControlVerdict.Inconclusive("ISO_MISSING"))
            )
        )

        assertTrue("對焦仍要確認", after.focus.isConfirmed)
        assertFalse("曝光沒被證實", after.exposure.isConfirmed)
        assertTrue(
            "曝光應保持 PENDING/FAILED 並帶原因，實際=${after.exposure.status}",
            after.exposure.status == ControlStatus.PENDING ||
                after.exposure.status == ControlStatus.FAILED
        )
    }

    @Test
    fun exposureConfirmedWithFocusDivergedKeepsExposureConfirmed() {
        // ★ 這是 C3-02 的核心：舊實作會把這張報成「手動曝光失敗」。
        val s = manualWithExposureAndFocus()
        val after = apply(
            s,
            outcome(
                note = "manual=partial(exposure=confirmed,focus=diverged)",
                perControl = per(
                    exposure = ControlVerdict.Confirmed("iso=800"),
                    focus = ControlVerdict.Diverged("FOCUS_DIVERGED: 請求 0.5，實測 0.7")
                )
            )
        )

        assertTrue(
            "曝光完全正確，必須維持 confirmed，實際=${after.exposure.status}",
            after.exposure.isConfirmed
        )
        assertEquals(800, after.exposure.confirmedIso)
        assertEquals(
            "對焦才是失敗的那一項",
            ControlStatus.FAILED, after.focus.status
        )
        assertTrue(
            "失敗訊息要指出對焦，實際=${after.focus.message}",
            after.focus.message?.contains("FOCUS_DIVERGED") == true
        )
    }

    @Test
    fun bothFailingMarksBothFailed() {
        val s = manualWithExposureAndFocus()
        val after = apply(
            s,
            outcome(
                note = "manual=partial(exposure=diverged,focus=diverged)",
                perControl = per(
                    exposure = ControlVerdict.Diverged("ISO_DIVERGED: 請求 800，實測 3200"),
                    focus = ControlVerdict.Diverged("FOCUS_DIVERGED: 請求 0.5，實測 0.7")
                )
            )
        )

        assertEquals(ControlStatus.FAILED, after.exposure.status)
        assertEquals(ControlStatus.FAILED, after.focus.status)
    }

    @Test
    fun neitherRequestedLeavesStateUntouched() {
        val s = manualWithExposureAndFocus()
        val after = apply(
            s,
            outcome(perControl = per(
                exposure = ControlVerdict.NotRequested,
                focus = ControlVerdict.NotRequested
            )),
            wantsExposure = false,
            wantsFocus = false
        )

        assertEquals("狀態不該被改動", s, after)
    }

    // ── 整體失敗 ─────────────────────────────────────────────────────

    @Test
    fun overallFailureMarksBothRequestedControls() {
        val s = manualWithExposureAndFocus()
        val after = apply(
            s,
            outcome(applied = false, failureReason = "RAW_CAPTURE_FAILED: NO_CAPTURE_RESULT / DEVICE_PENDING")
        )

        assertEquals(ControlStatus.FAILED, after.exposure.status)
        assertEquals(ControlStatus.FAILED, after.focus.status)
        assertTrue(
            "原因要帶給使用者，實際=${after.exposure.message}",
            after.exposure.message?.contains("DEVICE_PENDING") == true
        )
    }

    @Test
    fun overallFailureDoesNotInventAReason() {
        val s = manualWithExposureAndFocus()
        val after = apply(s, outcome(applied = false, failureReason = null))

        assertTrue("沒有原因時也要給一句話", after.exposure.message != null)
        assertFalse(after.exposure.message.isNullOrBlank())
    }

    // ── 值來自 context ───────────────────────────────────────────────

    @Test
    fun confirmedValuesComeFromThePlannedValuesNotTheRequest() {
        // 夾限：requested 6400，planned 1600。confirmed 必須寫 1600 ——
        // 那才是硬體實際套用的值。
        var s = bound()
        s = ManualControlTransitions.setMode(s, ManualMode.MANUAL)
        s = ManualControlTransitions.requestExposure(s, iso = 6400, exposureTimeNs = 8_000_000L)

        val after = applyManualOutcome(
            state = s,
            outcome = outcome(perControl = per(
                exposure = ControlVerdict.Confirmed("iso=1600"),
                focus = ControlVerdict.NotRequested
            )),
            generation = s.generation,
            wantsExposure = true,
            wantsFocus = false,
            plannedIso = 1600,
            plannedExposureTimeNs = 8_000_000L,
            plannedFocusDiopters = null
        )

        assertEquals("寫入的必須是實際套用的值", 1600, after.exposure.confirmedIso)
        // requested 也被夾到 1600，這是對的：滑杆範圍只有 100..1600，
        // 若把 6400 留在 requested，滑杆會停在不顯示的位置，讀數與滑杆
        // 再次不一致 —— 那正是 C3-04 修過的同一個缺陷。夾限的事實由
        // message 表達，不是靠 requested 記住一個硬體做不到的數字。
        assertEquals("requested 應被夾到能力範圍內", 1600, after.exposure.requestedIso)
    }

    @Test
    fun aStaleGenerationIsRejectedByTheTransitionItself() {
        val s = manualWithExposureAndFocus()
        val after = applyManualOutcome(
            state = s,
            outcome = outcome(perControl = per()),
            generation = s.generation - 1, // 舊世代
            wantsExposure = true,
            wantsFocus = true,
            plannedIso = 800,
            plannedExposureTimeNs = 8_000_000L,
            plannedFocusDiopters = 0.5f
        )

        assertEquals("舊世代的結果不得改動狀態", s, after)
    }

    // ── 舊路徑（沒有 perControl）仍要能運作 ─────────────────────────

    @Test
    fun legacyOutcomeWithoutPerControlStillConfirmsExposure() {
        val s = manualWithExposureAndFocus()
        val after = apply(
            s,
            outcome(note = "manual=confirmed", perControl = null),
            wantsFocus = false
        )

        assertTrue("沒有逐項資訊時退回舊語意", after.exposure.isConfirmed)
    }

    @Test
    fun legacyInconclusiveNoteIsNotTreatedAsConfirmed() {
        val s = manualWithExposureAndFocus()
        val after = apply(
            s,
            outcome(
                note = "manual=inconclusive(CameraX 不提供 CaptureResult)",
                perControl = null
            ),
            wantsFocus = false
        )

        assertFalse("無法證實不等於已確認", after.exposure.isConfirmed)
    }
}
