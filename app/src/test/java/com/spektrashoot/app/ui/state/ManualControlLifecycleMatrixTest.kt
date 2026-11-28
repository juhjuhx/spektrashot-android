package com.spektrashoot.app.ui.state

import com.spektrashoot.app.camera.ManualCameraCapabilities
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R9.8-C3-05 — 手動控制的跨情境測試矩陣。
 *
 * `ManualControlStateTest` 釘住的是單一轉移；這裡釘的是**情境序列**，
 * 也就是使用者真的會做的事：切鏡頭、進背景、session 重綁、失敗後重試。
 * 單一轉移都對、組合起來卻錯，是這類狀態機最常見的失敗方式。
 */
class ManualControlLifecycleMatrixTest {

    private fun caps(
        cameraId: String = "BACK_0",
        manualSensor: Boolean = true,
        iso: IntRange? = 100..1600,
        exp: LongRange? = 1_000L..300_000_000L,
        minFocus: Float? = 10f,
        aeOff: Boolean = true,
        afOff: Boolean = true
    ) = ManualCameraCapabilities(
        cameraId = cameraId,
        isLogical = false,
        physicalCameraIds = emptyList(),
        supportsManualSensor = manualSensor,
        isoRange = if (manualSensor) iso else null,
        exposureTimeRangeNs = if (manualSensor) exp else null,
        maxFrameDurationNs = null,
        minFocusDistanceDiopters = minFocus,
        afAvailableModes = if (afOff) setOf(0, 4) else setOf(4),
        aeAvailableModes = if (aeOff) setOf(0, 1) else setOf(1),
        diagnostic = "test"
    )

    private fun inManualWithRequest(): ManualControlState {
        var s = ManualControlTransitions.initial()
        s = ManualControlTransitions.bindCapabilities(s, caps())
        s = ManualControlTransitions.setMode(s, ManualMode.MANUAL)
        return ManualControlTransitions.requestExposure(s, iso = 400, exposureTimeNs = 8_000_000L)
    }

    // ── 情境 1：鏡頭切換 ────────────────────────────────────────────────

    @Test
    fun switchingLensInvalidatesConfirmationFromTheOldLens() {
        var s = inManualWithRequest()
        s = ManualControlTransitions.onExposureConfirmed(
            s, s.generation, iso = 400, exposureTimeNs = 8_000_000L
        )
        assertEquals(ControlStatus.CONFIRMED, s.exposure.status)

        // 切到另一顆鏡頭：能力重綁。
        s = ManualControlTransitions.bindCapabilities(s, caps(cameraId = "BACK_2"))

        assertEquals("換鏡頭後不得沿用舊鏡頭的確認值", null, s.exposure.confirmedIso)
        assertEquals("新鏡頭尚未套用任何東西", ControlStatus.PENDING, s.exposure.status)
        assertEquals("BACK_2", s.capabilities?.cameraId)
    }

    @Test
    fun resultArrivingAfterLensSwitchIsDiscardedNotApplied() {
        val beforeSwitch = inManualWithRequest()
        val staleGeneration = beforeSwitch.generation

        val afterSwitch = ManualControlTransitions.bindCapabilities(
            beforeSwitch, caps(cameraId = "BACK_2")
        )
        // 舊鏡頭的 CaptureResult 遲到。
        val result = ManualControlTransitions.onExposureConfirmed(
            afterSwitch, staleGeneration, iso = 400, exposureTimeNs = 8_000_000L
        )

        assertEquals("舊世代的結果必須被丟棄", afterSwitch, result)
        assertNotEquals(ControlStatus.CONFIRMED, result.exposure.status)
    }

    @Test
    fun lensSwitchToUnsupportedCameraDisablesControls() {
        var s = inManualWithRequest()
        s = ManualControlTransitions.bindCapabilities(
            s, caps(cameraId = "FRONT_1", manualSensor = false, minFocus = null, afOff = false)
        )
        assertFalse("新鏡頭沒有能力時不得顯示可用", s.hasAnyManualControl)
    }

    // ── 情境 2：進入背景 / 回到前景 ──────────────────────────────────────

    @Test
    fun backgroundingInvalidatesButKeepsTheUsersRequest() {
        var s = inManualWithRequest()
        s = ManualControlTransitions.onExposureConfirmed(
            s, s.generation, iso = 400, exposureTimeNs = 8_000_000L
        )

        s = ManualControlTransitions.invalidate(s)

        assertEquals("使用者填的值不該因為進個背景就消失", 400, s.exposure.requestedIso)
        assertEquals(null, s.exposure.confirmedIso)
        assertEquals(ControlStatus.PENDING, s.exposure.status)
    }

    @Test
    fun returningFromBackgroundAcceptsAFreshResult() {
        var s = inManualWithRequest()
        s = ManualControlTransitions.invalidate(s)
        val freshGeneration = s.generation

        s = ManualControlTransitions.onExposureConfirmed(
            s, freshGeneration, iso = 400, exposureTimeNs = 8_000_000L
        )
        assertEquals(ControlStatus.CONFIRMED, s.exposure.status)
    }

    @Test
    fun repeatedBackgroundForegroundCyclesKeepBumpingGeneration() {
        var s = inManualWithRequest()
        val generations = mutableListOf(s.generation)
        repeat(5) {
            s = ManualControlTransitions.invalidate(s)
            generations += s.generation
        }
        assertEquals("每次失效都必須換世代", generations.size, generations.distinct().size)
    }

    // ── 情境 3：失敗與重試 ──────────────────────────────────────────────

    @Test
    fun failedCaptureKeepsTheRequestSoRetryDoesNotNeedRetyping() {
        var s = inManualWithRequest()
        s = ManualControlTransitions.onExposureFailed(
            s, s.generation, reason = "CAPTURE_TIMEOUT"
        )
        assertEquals(ControlStatus.FAILED, s.exposure.status)
        assertEquals("CAPTURE_TIMEOUT", s.exposure.message)
        assertEquals("失敗後要求值必須保留，否則使用者得重填", 400, s.exposure.requestedIso)

        // 重試成功後狀態必須回到 CONFIRMED，message 必須清掉。
        s = ManualControlTransitions.onExposureConfirmed(
            s, s.generation, iso = 400, exposureTimeNs = 8_000_000L
        )
        assertEquals(ControlStatus.CONFIRMED, s.exposure.status)
        assertNull("成功後不得殘留上一次的錯誤訊息", s.exposure.message)
    }

    @Test
    fun inconclusiveResultIsNotTreatedAsConfirmed() {
        // HAL 不回報 SENSOR_SENSITIVITY 時，我們拍成了但無法證實。
        // 這條測試守的是「不得把無法證實寫成已確認」。
        var s = inManualWithRequest()
        s = ManualControlTransitions.onExposureFailed(
            s, s.generation, reason = "無法證實手動值已套用（manual=inconclusive）"
        )
        assertNotEquals(ControlStatus.CONFIRMED, s.exposure.status)
        assertEquals(null, s.exposure.confirmedIso)
    }

    // ── 情境 4：模式往返 ────────────────────────────────────────────────

    @Test
    fun manualToAutoToManualDoesNotResurrectTheOldValue() {
        var s = inManualWithRequest()
        s = ManualControlTransitions.onExposureConfirmed(
            s, s.generation, iso = 400, exposureTimeNs = 8_000_000L
        )
        s = ManualControlTransitions.setMode(s, ManualMode.AUTO)
        assertNull("切回自動後要求值必須清掉", s.exposure.requestedIso)
        assertNull(s.exposure.confirmedIso)

        s = ManualControlTransitions.setMode(s, ManualMode.MANUAL)
        assertNull("再切回手動不得復活舊值", s.exposure.requestedIso)
        assertNotEquals(ControlStatus.CONFIRMED, s.exposure.status)
    }

    @Test
    fun clampingIsReportedNotSilentlyApplied() {
        var s = ManualControlTransitions.initial()
        s = ManualControlTransitions.bindCapabilities(s, caps(iso = 100..800))
        s = ManualControlTransitions.setMode(s, ManualMode.MANUAL)
        s = ManualControlTransitions.requestExposure(s, iso = 6400, exposureTimeNs = 8_000_000L)

        assertEquals("夾限後仍是 PENDING，不能假裝已套用", ControlStatus.PENDING, s.exposure.status)
        assertTrue(
            "必須告知使用者值被夾限，得到 ${s.exposure.message}",
            s.exposure.message?.contains("CLAMPED") == true
        )
        // requested 存的是**會被送進硬體的值**，不是使用者原本打的數字。
        // 這一點我原本寫反了：我以為該保留 6400，但滑杆的範圍只有 100..800，
        // 留著 6400 會讓滑杆停在它顯示不出來的位置，讀數與滑杆再次不一致
        // —— 那正是 C3-04 第 2 個缺陷的同一種病。夾限的事實由 message 表達。
        assertEquals("requested 必須是實際會送出的值", 800, s.exposure.requestedIso)
    }

    // ── 情境 5：能力缺失 ────────────────────────────────────────────────

    @Test
    fun nullCapabilitiesInvalidateRatherThanClaimUnsupported() {
        var s = inManualWithRequest()
        s = ManualControlTransitions.onExposureConfirmed(
            s, s.generation, iso = 400, exposureTimeNs = 8_000_000L
        )
        // 探測失敗 ≠ 硬體不支援。這裡只呼叫 invalidate，不動 capabilities。
        s = ManualControlTransitions.invalidate(s)

        assertEquals("探測失敗不得把 capability 清成 null 之外的謊", "BACK_0", s.capabilities?.cameraId)
        assertEquals(null, s.exposure.confirmedIso)
    }

    @Test
    fun partialCapabilityStaysPartialThroughTheWholeSequence() {
        var s = ManualControlTransitions.initial()
        // 有 MANUAL_SENSOR 但 AE 沒有 OFF —— 無法真正手動曝光。
        s = ManualControlTransitions.bindCapabilities(s, caps(aeOff = false))
        s = ManualControlTransitions.setMode(s, ManualMode.MANUAL)
        s = ManualControlTransitions.requestExposure(s, iso = 400, exposureTimeNs = 8_000_000L)

        assertEquals(
            com.spektrashoot.app.camera.ManualExposurePolicy.Availability.PARTIAL,
            s.exposureAvailability
        )
        // UNSUPPORTED 而不是 FAILED：這台相機**沒有** AE_MODE_OFF，不是
        // 「有這個能力但這次失敗」。我原本寫 FAILED，是把「缺能力」與
        // 「能力在但出錯」混為一談 —— 兩者在 UI 上該給不同的補救建議
        // （前者只能退回自動，後者可以重試）。
        assertEquals(ControlStatus.UNSUPPORTED, s.exposure.status)
        assertTrue(
            "必須說明是 AE_MODE_OFF 不支援，得到 ${s.exposure.message}",
            s.exposure.message?.contains("AE_MODE_OFF_UNSUPPORTED") == true
        )
    }
}
