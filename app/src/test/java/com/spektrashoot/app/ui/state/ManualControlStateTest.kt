package com.spektrashoot.app.ui.state

import com.spektrashoot.app.camera.ManualCameraCapabilities
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R9.8-C3-02 — 手動控制狀態機。
 *
 * 最關鍵的一組測試是「舊世代的 CaptureResult 必須被丟棄」。這是
 * R97-07 已經在 zoom/EV 上犯過的錯：把 requested 當成 confirmed 顯示。
 * 手動控制多了非同步與鏡頭切換，出錯的機會更高，所以世代檢查
 * 不是防禦性程式碼，是主要功能。
 */
class ManualControlStateTest {

    private fun caps(
        cameraId: String = "0",
        supportsManualSensor: Boolean = true,
        isoRange: IntRange? = 100..3200,
        exposureTimeRangeNs: LongRange? = 1_000L..100_000_000L,
        maxFrameDurationNs: Long? = 200_000_000L,
        minFocusDistanceDiopters: Float? = 10f,
        afModes: Set<Int> = setOf(ManualCameraCapabilities.AF_MODE_OFF),
        aeModes: Set<Int> = setOf(ManualCameraCapabilities.AE_MODE_OFF)
    ) = ManualCameraCapabilities(
        cameraId = cameraId,
        isLogical = false,
        physicalCameraIds = emptyList(),
        supportsManualSensor = supportsManualSensor,
        isoRange = isoRange,
        exposureTimeRangeNs = exposureTimeRangeNs,
        maxFrameDurationNs = maxFrameDurationNs,
        minFocusDistanceDiopters = minFocusDistanceDiopters,
        afAvailableModes = afModes,
        aeAvailableModes = aeModes
    )

    // ------------------------------------------------ 初始與綁定

    @Test
    fun initialStateHasNoCapabilitiesAndNoManualControl() {
        val s = ManualControlTransitions.initial()
        assertEquals(ManualMode.AUTO, s.mode)
        assertNull(s.capabilities)
        assertFalse("沒有能力資訊時不該顯示 Manual 切換", s.hasAnyManualControl)
    }

    @Test
    fun bindingCapabilitiesBumpsGeneration() {
        val before = ManualControlTransitions.initial()
        val after = ManualControlTransitions.bindCapabilities(before, caps())
        assertEquals(before.generation + 1, after.generation)
        assertTrue(after.hasAnyManualControl)
    }

    @Test
    fun rebindingSameCameraStillBumpsGeneration() {
        // 重新綁定就是新 session；即使 cameraId 相同，舊的 CaptureResult 也不能算數。
        val s1 = ManualControlTransitions.bindCapabilities(ManualControlTransitions.initial(), caps())
        val s2 = ManualControlTransitions.bindCapabilities(s1, caps())
        assertEquals(s1.generation + 1, s2.generation)
        assertNotEquals("世代必須改變", s1.generation, s2.generation)
    }

    @Test
    fun bindingClearsPreviouslyConfirmedValues() {
        var s = ManualControlTransitions.bindCapabilities(ManualControlTransitions.initial(), caps())
        s = ManualControlTransitions.setMode(s, ManualMode.MANUAL)
        s = ManualControlTransitions.requestExposure(s, 400, 16_666_667L)
        s = ManualControlTransitions.onExposureConfirmed(s, s.generation, 400, 16_666_667L)
        assertTrue("前置條件：應該已確認", s.exposure.isConfirmed)

        s = ManualControlTransitions.bindCapabilities(s, caps(cameraId = "1"))
        assertNull("換鏡頭後不得保留上一台的確認值", s.exposure.confirmedIso)
        assertNull(s.exposure.confirmedExposureTimeNs)
        assertFalse(s.exposure.isConfirmed)
    }

    // ------------------------------------------------ 模式切換

    @Test
    fun switchingToAutoClearsRequestedAndConfirmed() {
        var s = ManualControlTransitions.bindCapabilities(ManualControlTransitions.initial(), caps())
        s = ManualControlTransitions.setMode(s, ManualMode.MANUAL)
        s = ManualControlTransitions.requestExposure(s, 800, 33_333_333L)
        s = ManualControlTransitions.onExposureConfirmed(s, s.generation, 800, 33_333_333L)

        s = ManualControlTransitions.setMode(s, ManualMode.AUTO)
        assertEquals(ManualMode.AUTO, s.mode)
        assertNull(
            "切回 AUTO 必須清掉 requested，否則下次切回 MANUAL 會突然套用舊值",
            s.exposure.requestedIso
        )
        assertNull(s.exposure.confirmedIso)
        assertEquals(ControlStatus.IDLE, s.exposure.status)
    }

    @Test
    fun switchingModesAlwaysInvalidatesInFlightResults() {
        val s0 = ManualControlTransitions.bindCapabilities(ManualControlTransitions.initial(), caps())
        val manual = ManualControlTransitions.setMode(s0, ManualMode.MANUAL)
        val stale = s0.generation

        val applied = ManualControlTransitions.onExposureConfirmed(manual, stale, 400, 16_666_667L)
        assertNull("切換模式後，舊世代的結果必須被丟棄", applied.exposure.confirmedIso)
    }

    // ------------------------------------------------ 要求 → 確認

    @Test
    fun requestExposureGoesPendingNotConfirmed() {
        var s = ManualControlTransitions.bindCapabilities(ManualControlTransitions.initial(), caps())
        s = ManualControlTransitions.setMode(s, ManualMode.MANUAL)
        s = ManualControlTransitions.requestExposure(s, 400, 16_666_667L)

        assertEquals(ControlStatus.PENDING, s.exposure.status)
        assertNull("送出不代表硬體已接受", s.exposure.confirmedIso)
        assertFalse(s.exposure.isConfirmed)
        assertEquals(400, s.exposure.requestedIso)
    }

    @Test
    fun confirmedResultMakesItConfirmed() {
        var s = ManualControlTransitions.bindCapabilities(ManualControlTransitions.initial(), caps())
        s = ManualControlTransitions.setMode(s, ManualMode.MANUAL)
        s = ManualControlTransitions.requestExposure(s, 400, 16_666_667L)
        s = ManualControlTransitions.onExposureConfirmed(s, s.generation, 400, 16_666_667L)

        assertEquals(ControlStatus.CONFIRMED, s.exposure.status)
        assertTrue(s.exposure.isConfirmed)
        assertEquals(400, s.exposure.confirmedIso)
        assertNull("確認後不該留著錯誤訊息", s.exposure.message)
    }

    // ------------------------------------------------ 世代：核心

    @Test
    fun staleGenerationResultIsDiscarded() {
        var s = ManualControlTransitions.bindCapabilities(ManualControlTransitions.initial(), caps())
        s = ManualControlTransitions.setMode(s, ManualMode.MANUAL)
        s = ManualControlTransitions.requestExposure(s, 400, 16_666_667L)
        val staleGeneration = s.generation

        s = ManualControlTransitions.invalidate(s)

        val after = ManualControlTransitions.onExposureConfirmed(
            s, staleGeneration, 400, 16_666_667L
        )
        assertNull(
            "失效後回來的結果描述的是已不存在的 session，必須丟棄",
            after.exposure.confirmedIso
        )
        assertEquals(ControlStatus.PENDING, after.exposure.status)
    }

    @Test
    fun staleGenerationFailureIsAlsoDiscarded() {
        var s = ManualControlTransitions.bindCapabilities(ManualControlTransitions.initial(), caps())
        s = ManualControlTransitions.setMode(s, ManualMode.MANUAL)
        val stale = s.generation
        s = ManualControlTransitions.invalidate(s)

        val after = ManualControlTransitions.onExposureFailed(s, stale, "Camera2: request rejected")
        assertEquals(
            "舊世代的失敗不該把現在的狀態打成 FAILED",
            ControlStatus.PENDING,
            after.exposure.status
        )
        assertNull(after.exposure.message)
    }

    @Test
    fun staleFocusResultIsDiscarded() {
        var s = ManualControlTransitions.bindCapabilities(ManualControlTransitions.initial(), caps())
        s = ManualControlTransitions.setMode(s, ManualMode.MANUAL)
        s = ManualControlTransitions.requestFocus(s, 2.5f)
        val stale = s.generation
        s = ManualControlTransitions.invalidate(s)

        val after = ManualControlTransitions.onFocusConfirmed(s, stale, 2.5f)
        assertNull(after.focus.confirmedDiopters)
    }

    @Test
    fun invalidateKeepsRequestedButClearsConfirmed() {
        var s = ManualControlTransitions.bindCapabilities(ManualControlTransitions.initial(), caps())
        s = ManualControlTransitions.setMode(s, ManualMode.MANUAL)
        s = ManualControlTransitions.requestExposure(s, 800, 33_333_333L)
        s = ManualControlTransitions.onExposureConfirmed(s, s.generation, 800, 33_333_333L)

        s = ManualControlTransitions.invalidate(s)
        assertEquals("使用者填的值不該因為進個背景就消失", 800, s.exposure.requestedIso)
        assertNull("但確認值必須清掉", s.exposure.confirmedIso)
        assertEquals(ControlStatus.PENDING, s.exposure.status)
    }

    @Test
    fun everyInvalidationChangesGeneration() {
        val s0 = ManualControlTransitions.bindCapabilities(ManualControlTransitions.initial(), caps())
        val s1 = ManualControlTransitions.invalidate(s0)
        val s2 = ManualControlTransitions.invalidate(s1)
        val s3 = ManualControlTransitions.invalidate(s2)
        assertEquals(listOf(s1.generation, s2.generation, s3.generation).distinct().size, 3)
    }

    // ------------------------------------------------ 拒絕與夾限

    @Test
    fun unsupportedCameraProducesUnsupportedStatus() {
        val c = caps(supportsManualSensor = false, isoRange = null, exposureTimeRangeNs = null)
        var s = ManualControlTransitions.bindCapabilities(ManualControlTransitions.initial(), c)
        s = ManualControlTransitions.requestExposure(s, 400, 16_666_667L)

        assertEquals(ControlStatus.UNSUPPORTED, s.exposure.status)
        assertTrue(
            "原因要能讀出是哪個能力缺，得到 ${s.exposure.message}",
            s.exposure.message!!.startsWith("MANUAL_SENSOR_UNSUPPORTED")
        )
    }

    @Test
    fun invalidValueProducesFailedNotUnsupported() {
        var s = ManualControlTransitions.bindCapabilities(ManualControlTransitions.initial(), caps())
        s = ManualControlTransitions.setMode(s, ManualMode.MANUAL)
        s = ManualControlTransitions.requestExposure(s, 0, 16_666_667L)

        assertEquals(
            "ISO=0 是輸入錯誤，不是能力不足 —— 兩者對使用者的意思不同",
            ControlStatus.FAILED,
            s.exposure.status
        )
    }

    @Test
    fun clampedRequestStaysPendingWithMessage() {
        var s = ManualControlTransitions.bindCapabilities(ManualControlTransitions.initial(), caps())
        s = ManualControlTransitions.setMode(s, ManualMode.MANUAL)
        s = ManualControlTransitions.requestExposure(s, 6400, 16_666_667L)

        assertEquals(ControlStatus.PENDING, s.exposure.status)
        assertEquals("送出的應是夾限後的值", 3200, s.exposure.requestedIso)
        assertTrue("要告訴使用者被夾限了", s.exposure.message!!.startsWith("CLAMPED"))
    }

    @Test
    fun fixedFocusLensReportsUnsupportedNotFailed() {
        val c = caps(minFocusDistanceDiopters = 0f)
        var s = ManualControlTransitions.bindCapabilities(ManualControlTransitions.initial(), c)
        s = ManualControlTransitions.requestFocus(s, 2f)

        assertEquals(ControlStatus.UNSUPPORTED, s.focus.status)
        assertTrue(s.focus.message!!.startsWith("FIXED_FOCUS_LENS"))
    }

    @Test
    fun missingCapabilitiesProducesUnsupportedNotCrash() {
        val s = ManualControlTransitions.requestExposure(
            ManualControlTransitions.initial(), 400, 16_666_667L
        )
        assertEquals(ControlStatus.UNSUPPORTED, s.exposure.status)
        assertTrue(s.exposure.message!!.startsWith("NO_CAPABILITIES"))
    }

    // ------------------------------------------------ 對焦距離

    @Test
    fun confirmedFocusDistanceIsReciprocalOfDiopters() {
        var s = ManualControlTransitions.bindCapabilities(ManualControlTransitions.initial(), caps())
        s = ManualControlTransitions.setMode(s, ManualMode.MANUAL)
        s = ManualControlTransitions.requestFocus(s, 2f)
        s = ManualControlTransitions.onFocusConfirmed(s, s.generation, 2f)

        assertEquals(0.5f, s.focus.confirmedFocusDistanceM!!, 0.0001f)
    }

    @Test
    fun infinityFocusHasNoDistance() {
        var s = ManualControlTransitions.bindCapabilities(ManualControlTransitions.initial(), caps())
        s = ManualControlTransitions.setMode(s, ManualMode.MANUAL)
        s = ManualControlTransitions.requestFocus(s, 0f)
        s = ManualControlTransitions.onFocusConfirmed(s, s.generation, 0f)

        assertNull("無限遠沒有「距離」可言", s.focus.confirmedFocusDistanceM)
    }

    // ------------------------------------------------ 可用性

    @Test
    fun partialCapabilityIsNotAdvertisedAsAvailable() {
        val c = caps(isoRange = null)
        val s = ManualControlTransitions.bindCapabilities(ManualControlTransitions.initial(), c)
        assertEquals(
            com.spektrashoot.app.camera.ManualExposurePolicy.Availability.PARTIAL,
            s.exposureAvailability
        )
        // 對焦仍可用，所以整體 hasAnyManualControl 為真。
        assertTrue(s.hasAnyManualControl)
    }
}
