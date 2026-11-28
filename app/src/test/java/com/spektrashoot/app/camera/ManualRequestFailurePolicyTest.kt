package com.spektrashoot.app.camera

import com.spektrashoot.app.ui.state.ManualControlTransitions
import com.spektrashoot.app.ui.state.ManualMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R9.8-C3-05 — Camera2 請求失敗時，手動控制不能留下假象。
 *
 * ## 這個檔案守的問題
 *
 * 手動曝光把 `CONTROL_AE_MODE` 從 `ON` 改成 `OFF`。這在 HAL 眼中是**另一個
 * 請求**，不是同一個請求換個參數。`ON` 在幾乎所有裝置上都收，`OFF` 則要
 * `REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR` 且 HAL 願意接受那組
 * `SENSOR_SENSITIVITY` / `SENSOR_EXPOSURE_TIME` 組合。
 *
 * 所以「能力探測說支援」與「這個請求會成功」是兩件事。請求被拒時，
 * Camera2 走 `onCaptureFailed` 而不是 `onCaptureCompleted`。
 *
 * 最壞的失敗不是拍不到，而是**拍到了但用錯的參數**：
 *
 *  - UI 停在「手動 ISO 400」，照片其實是 AE 自動拍的 ISO 1600。
 *  - 使用者以為自己控制住了曝光，下一張繼續用同樣的設定。
 *
 * 這組測試把「請求失敗 → 明確失敗，不得回報成已套用」寫成契約。
 */
class ManualRequestFailurePolicyTest {

    private fun caps(
        manualSensor: Boolean = true,
        aeOff: Boolean = true,
        afOff: Boolean = true
    ) = ManualCameraCapabilities(
        cameraId = "BACK_0",
        isLogical = false,
        physicalCameraIds = emptyList(),
        supportsManualSensor = manualSensor,
        isoRange = if (manualSensor) 100..1600 else null,
        exposureTimeRangeNs = if (manualSensor) 1_000L..300_000_000L else null,
        maxFrameDurationNs = null,
        minFocusDistanceDiopters = 10f,
        afAvailableModes = if (afOff) setOf(0, 4) else setOf(4),
        aeAvailableModes = if (aeOff) setOf(0, 1) else setOf(1),
        diagnostic = "test"
    )

    private fun plan(iso: Int? = 400, ns: Long? = 8_000_000L, focus: Float? = null) =
        ManualCapturePlanner.plan(
            caps(), ManualCaptureRequest(iso = iso, exposureTimeNs = ns, focusDiopters = focus)
        )

    // ── 請求失敗必須是失敗，不是「已套用」 ────────────────────────────

    @Test
    fun requestFailureIsNotReportedAsApplied() {
        val outcome = ManualCaptureOutcome(
            applied = false,
            note = "manual=requested",
            failureReason = "CAPTURE_FAILED: HAL rejected CONTROL_AE_MODE_OFF"
        )

        assertFalse("請求被拒時不得說檔案拍成了", outcome.applied)
        assertFalse("更不能說硬體確認了手動值", outcome.isConfirmed)
        assertFalse("也不是 inconclusive —— inconclusive 的前提是檔案存在", outcome.isInconclusive)
        assertNotNull("必須有可顯示的原因", outcome.failureReason)
    }

    @Test
    fun inconclusiveRequiresAFileToExist() {
        // applied=false 時，即使 note 字串長得像 inconclusive，也不得算
        // inconclusive。isInconclusive 的定義是「拍成了但無法證實」，
        // 沒有檔案就沒有「拍成了」。
        val outcome = ManualCaptureOutcome(
            applied = false,
            note = "manual=inconclusive(HAL 不回報)"
        )

        assertFalse(outcome.isInconclusive)
        assertFalse(outcome.isConfirmed)
    }

    @Test
    fun appliedWithConfirmedNoteIsTheOnlyConfirmation() {
        assertTrue(
            ManualCaptureOutcome(applied = true, note = "manual=confirmed").isConfirmed
        )
        assertFalse(
            "相似字串不得被當成確認",
            ManualCaptureOutcome(applied = true, note = "manual=confirmed-ish").isConfirmed
        )
        assertFalse(
            ManualCaptureOutcome(applied = true, note = "manual=auto").isConfirmed
        )
    }

    // ── 降級成自動時，不得留下手動的假象 ──────────────────────────────

    @Test
    fun autoFallbackProducesNoManualKeysToApply() {
        // 能力不足 → planner 回全自動。這時送到硬體的請求裡不該有任何
        // 手動鍵，UI 也就沒有理由顯示手動值。
        val plan = ManualCapturePlanner.plan(
            caps(manualSensor = false, aeOff = false, afOff = false),
            ManualCaptureRequest(iso = 400, exposureTimeNs = 8_000_000L, focusDiopters = 5f)
        )
        val options = ManualJpegRequestPolicy.options(
            plan, ManualCaptureRequest(iso = 400, exposureTimeNs = 8_000_000L, focusDiopters = 5f)
        )

        assertTrue("降級成自動後不該還有手動鍵", options.isEmpty)
        assertFalse(options.note.startsWith("manual=applied"))
    }

    @Test
    fun halfRequestIsNotSilentlyCompletedWithAGuess() {
        // 只給 ISO 沒給快門時，正確行為是「兩者都不送」，而不是
        // 「猜一個快門時間湊成一組」。猜出來的值會讓照片曝光錯誤，
        // 而使用者完全看不出來。
        val plan = ManualCapturePlanner.plan(
            caps(), ManualCaptureRequest(iso = 400, exposureTimeNs = null, focusDiopters = null)
        )

        assertNull("不得自行補上曝光時間", plan.exposureTimeNs)
        assertNull("不得只送 ISO", plan.iso)
        assertFalse(plan.useManualExposure)
    }

    // ── 失敗後可以重試：狀態不得被卡死 ────────────────────────────────

    @Test
    fun failureKeepsTheRequestSoRetryDoesNotNeedRetyping() {
        var state = ManualControlTransitions.initial()
        state = ManualControlTransitions.bindCapabilities(state, caps())
        state = ManualControlTransitions.setMode(state, ManualMode.MANUAL)
        state = ManualControlTransitions.requestExposure(state, iso = 400, exposureTimeNs = 8_000_000L)
        val generation = state.generation

        state = ManualControlTransitions.onExposureFailed(
            state, generation, reason = "CAPTURE_FAILED: HAL rejected the request"
        )

        assertEquals("失敗後使用者的要求必須還在", 400, state.exposure.requestedIso)
        assertEquals(
            "失敗後曝光時間必須還在",
            8_000_000L, state.exposure.requestedExposureTimeNs
        )
        assertNull("但不得留下已確認的值", state.exposure.confirmedIso)
        assertFalse(state.exposure.isConfirmed)
        assertNotNull("必須能顯示失敗原因", state.exposure.message)
    }

    @Test
    fun aSecondFailureDoesNotAccumulateStaleConfirmations() {
        var state = ManualControlTransitions.initial()
        state = ManualControlTransitions.bindCapabilities(state, caps())
        state = ManualControlTransitions.setMode(state, ManualMode.MANUAL)
        state = ManualControlTransitions.requestExposure(state, iso = 400, exposureTimeNs = 8_000_000L)

        // 先成功一次
        state = ManualControlTransitions.onExposureConfirmed(
            state, state.generation, iso = 400, exposureTimeNs = 8_000_000L
        )
        assertTrue(state.exposure.isConfirmed)

        // 再失敗一次：舊的確認值必須清掉，否則 UI 會同時顯示
        // 「已確認 400」與「失敗」。
        state = ManualControlTransitions.onExposureFailed(
            state, state.generation, reason = "CAPTURE_FAILED"
        )
        assertNull("第二次失敗必須清掉先前的確認值", state.exposure.confirmedIso)
        assertFalse(state.exposure.isConfirmed)
    }
}
