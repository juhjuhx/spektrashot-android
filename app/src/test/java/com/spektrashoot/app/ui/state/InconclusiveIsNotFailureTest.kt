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
 * R9.8-C3-04d — 「無法證實」不是「失敗」。
 *
 * ## 被測的缺陷
 *
 * JPEG 路徑走 CameraX 的 `ImageCapture`，而 CameraX 不吐
 * `TotalCaptureResult`。所以手動 ISO／快門有沒有生效，程式**看不到**，
 * `CameraManager` 因此回報 `manual=inconclusive(CameraX 不提供 CaptureResult)`。
 *
 * 但 `applyManualOutcome` 把它送進 `onExposureFailed`，於是：
 *
 *  - UI 說「失敗」，使用者以為設定錯了，跑去調一個其實已經正確的 ISO。
 *  - 更糟的是 **JPEG 路徑永遠拿不到 CaptureResult**，所以每一張手動
 *    JPEG 都必然顯示失敗。那不是偶發，是必然。
 *
 * 這與 R97-07（把要求值當確認值顯示）是同一類錯誤的相反方向：一個把
 * 「不確定」說成「確定」，另一個把「不確定」說成「錯」。
 *
 * ## 這裡釘住的性質
 *
 * 1. inconclusive → `INCONCLUSIVE`，不是 `FAILED`。
 * 2. 顯示成「未證實」，不是「失敗」，也不是留白（留白等於宣稱確認）。
 * 3. 重新綁定（每次拍完 preview 都會重綁）不得把結論打回「套用中」。
 * 4. 沒有證據就不留 confirmed 值。
 * 5. 世代不符一樣丟棄。
 * 6. MF-only 的 inconclusive 不得污染曝光。
 */
class InconclusiveIsNotFailureTest {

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

    private fun manualExposureOnly(): ManualControlState {
        var s = bound()
        s = ManualControlTransitions.setMode(s, ManualMode.MANUAL)
        return ManualControlTransitions.requestExposure(s, iso = 400, exposureTimeNs = 16_666_667L)
    }

    private fun manualExposureAndFocus(): ManualControlState {
        var s = manualExposureOnly()
        return ManualControlTransitions.requestFocus(s, 2f)
    }

    /** CameraX 實際回報的那個字串，一字不改。 */
    private fun cameraXInconclusive() = ManualCaptureOutcome(
        applied = true,
        note = "manual=inconclusive(CameraX 不提供 CaptureResult)",
        failureReason = null,
        perControl = null
    )

    private fun apply(
        state: ManualControlState,
        outcome: ManualCaptureOutcome,
        generation: Long = state.generation,
        wantsExposure: Boolean = true,
        wantsFocus: Boolean = false
    ) = applyManualOutcome(
        state = state,
        outcome = outcome,
        generation = generation,
        wantsExposure = wantsExposure,
        wantsFocus = wantsFocus,
        plannedIso = state.exposure.requestedIso,
        plannedExposureTimeNs = state.exposure.requestedExposureTimeNs,
        plannedFocusDiopters = state.focus.requestedDiopters
    )

    // ── 1. 不是失敗 ─────────────────────────────────────────────────

    @Test
    fun aJpegManualShotIsNotReportedAsAFailure() {
        val after = apply(manualExposureOnly(), cameraXInconclusive())

        assertEquals(
            "JPEG 手動照拍成了，只是相機不回報 —— 不能說失敗",
            ControlStatus.INCONCLUSIVE,
            after.exposure.status
        )
    }

    @Test
    fun theFailureReasonIsNotAReasonAtAll() {
        val after = apply(manualExposureOnly(), cameraXInconclusive())

        assertFalse(
            "INCONCLUSIVE 不是失敗狀態，isFailure 必須是 false",
            after.exposure.status == ControlStatus.FAILED
        )
        assertNull(
            "沒有失敗就不該有失敗的確認值",
            after.exposure.confirmedIso
        )
    }

    @Test
    fun theMessageExplainsWhyTheCameraCannotSay() {
        val after = apply(manualExposureOnly(), cameraXInconclusive())

        assertTrue(
            "訊息必須說出原因（CameraX 不提供 CaptureResult），實際=${after.exposure.message}",
            after.exposure.message?.contains("CameraX") == true
        )
    }

    // ── 2. 顯示 ─────────────────────────────────────────────────────

    @Test
    fun theDisplaySaysUnverifiedNotFailed() {
        val after = apply(manualExposureOnly(), cameraXInconclusive())
        val text = ManualControlDisplay.iso(after.exposure)

        assertTrue("必須顯示「未證實」，實際=$text", text.contains("未證實"))
        assertFalse("不得顯示「失敗」，實際=$text", text.contains("失敗"))
        assertTrue("必須保留要求值讓使用者看得到，實際=$text", text.contains("400"))
    }

    @Test
    fun theStatusSuffixIsItsOwnWord() {
        // 三種狀態必須是三句不同的話。留白等於宣稱確認，這是最容易犯的錯。
        assertEquals(" (套用中…)", ManualControlDisplay.statusSuffix(ControlStatus.PENDING))
        assertEquals(" (失敗)", ManualControlDisplay.statusSuffix(ControlStatus.FAILED))
        assertEquals(" (未證實)", ManualControlDisplay.statusSuffix(ControlStatus.INCONCLUSIVE))
        assertEquals("", ManualControlDisplay.statusSuffix(ControlStatus.CONFIRMED))
    }

    @Test
    fun shutterDisplayAlsoSaysUnverified() {
        val after = apply(manualExposureOnly(), cameraXInconclusive())
        val text = ManualControlDisplay.shutter(after.exposure)

        assertTrue("快門讀數同樣要說「未證實」，實際=$text", text.contains("未證實"))
        assertTrue("且要保留要求值，實際=$text", text.contains("要求"))
    }

    // ── 3. 重新綁定不得抹掉結論 ─────────────────────────────────────

    @Test
    fun aRebindDoesNotTurnTheVerdictBackIntoPending() {
        // 實際跑 App 時就是這樣發現的：拍完之後 preview 重綁，
        // 面板從「已確認」退回「套用中…」，看起來像永遠沒套用。
        val after = apply(manualExposureOnly(), cameraXInconclusive())
        val rebound = ManualControlTransitions.bindCapabilities(after, after.capabilities!!)

        assertEquals(
            "重新綁定改變的是能力，不是上一次的結論",
            ControlStatus.INCONCLUSIVE,
            rebound.exposure.status
        )
    }

    @Test
    fun aRebindStillClearsTheConfirmedValue() {
        // 狀態留住，但證據不能留：那是舊 session 的 CaptureResult。
        val after = apply(manualExposureOnly(), cameraXInconclusive())
        val rebound = ManualControlTransitions.bindCapabilities(after, after.capabilities!!)

        assertNull("舊 session 的確認值必須清空", rebound.exposure.confirmedIso)
        assertNull(rebound.exposure.confirmedExposureTimeNs)
    }

    @Test
    fun aRebindDoesNotResurrectAConfirmationEither() {
        // 反方向也要成立：CONFIRMED 也不該在重綁後被打回 PENDING。
        var s = manualExposureOnly()
        s = ManualControlTransitions.onExposureConfirmed(
            s, s.generation, iso = 400, exposureTimeNs = 16_666_667L
        )
        val rebound = ManualControlTransitions.bindCapabilities(s, s.capabilities!!)

        assertEquals(
            "已確認的結論不該因為重綁而消失",
            ControlStatus.CONFIRMED,
            rebound.exposure.status
        )
        assertNull("但確認值本身要清空", rebound.exposure.confirmedIso)
    }

    @Test
    fun switchingToAutoStillClearsEverything() {
        // 例外：切回 AUTO 是真的換了模式，狀態該歸零。
        val after = apply(manualExposureOnly(), cameraXInconclusive())
        val auto = ManualControlTransitions.setMode(after, ManualMode.AUTO)

        assertEquals(ControlStatus.IDLE, auto.exposure.status)
        assertNull(auto.exposure.requestedIso)
    }

    // ── 4. 世代 ─────────────────────────────────────────────────────

    @Test
    fun aStaleInconclusiveIsDiscarded() {
        val s = manualExposureOnly()
        val after = ManualControlTransitions.onExposureInconclusive(
            s, generation = s.generation - 1, reason = "舊世代"
        )

        assertEquals("舊世代的結果必須丟棄", s, after)
    }

    @Test
    fun aStaleConfirmationIsAlsoDiscarded() {
        val s = manualExposureOnly()
        val after = ManualControlTransitions.onExposureConfirmed(
            s, generation = s.generation - 1, iso = 400, exposureTimeNs = 16_666_667L
        )

        assertEquals(s, after)
    }

    // ── 5. 對焦 ─────────────────────────────────────────────────────

    @Test
    fun focusOnlyInconclusiveDoesNotPoisonTheExposure() {
        val s = manualExposureAndFocus()
        val outcome = ManualCaptureOutcome(
            applied = true,
            note = "manual=inconclusive(focus)",
            perControl = ManualControlVerdicts.PerControl(
                exposure = ControlVerdict.NotRequested,
                focus = ControlVerdict.Inconclusive("HAL 不回報 LENS_FOCUS_DISTANCE")
            )
        )

        val after = apply(s, outcome, wantsExposure = true, wantsFocus = true)

        assertEquals(
            "對焦未證實不得把曝光標成未證實 —— 兩者是獨立的",
            ControlStatus.PENDING,
            after.exposure.status
        )
        assertEquals(ControlStatus.INCONCLUSIVE, after.focus.status)
    }

    @Test
    fun aConfirmedExposureSurvivesAnInconclusiveFocus() {
        val s = manualExposureAndFocus()
        val outcome = ManualCaptureOutcome(
            applied = true,
            note = "manual=partial(exposure=confirmed,focus=inconclusive)",
            perControl = ManualControlVerdicts.PerControl(
                exposure = ControlVerdict.Confirmed("iso=400 exp=16666667ns"),
                focus = ControlVerdict.Inconclusive("HAL 不回報")
            )
        )

        val after = apply(s, outcome, wantsExposure = true, wantsFocus = true)

        assertEquals(ControlStatus.CONFIRMED, after.exposure.status)
        assertEquals(400, after.exposure.confirmedIso)
        assertEquals(ControlStatus.INCONCLUSIVE, after.focus.status)
    }

    @Test
    fun aTotalFailureStillReportsFailure() {
        // 反面對照：真的沒拍成才算失敗。這個測試存在的理由是避免上面的
        // 修正把 FAILED 一起吞掉。
        val outcome = ManualCaptureOutcome(
            applied = false,
            note = "manual=auto",
            failureReason = "SpectralEngine.openSession 失敗"
        )
        val after = apply(manualExposureOnly(), outcome)

        assertEquals(ControlStatus.FAILED, after.exposure.status)
        assertTrue(
            "失敗訊息必須保留原因，實際=${after.exposure.message}",
            after.exposure.message?.contains("openSession") == true
        )
    }
}
