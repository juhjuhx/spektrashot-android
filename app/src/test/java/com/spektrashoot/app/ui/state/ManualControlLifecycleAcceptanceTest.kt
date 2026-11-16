package com.spektrashoot.app.ui.state

import com.spektrashoot.app.camera.ManualCameraCapabilities
import com.spektrashoot.app.camera.ManualCaptureOutcome
import com.spektrashoot.app.camera.ManualCaptureResultPolicy
import com.spektrashoot.app.camera.ManualExposurePolicy
import com.spektrashoot.app.camera.ManualStartValuePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R9.8-C3-05 — 手動相機生命週期驗收測試。
 *
 * C3-04 已把手動曝光套到拍照完整路徑；本類檢查的是「使用者實際會做的動作」：
 *
 * 1. 拍照 → 結果回來 → preview 重綁 → 結論不得消失（INCONCLUSIVE 不能變 PENDING）
 * 2. 切鏡頭 → 舊鏡頭的確認值不得沿用（每顆鏡頭獨立）
 * 3. MANUAL → AUTO → MANUAL 不得復活舊值
 * 4. 背景/前景切換 → 確認值清掉，使用者要求值保留，世代必須遞增
 * 5. CameraX 無法回報手動值 → INCONCLUSIVE，絕非 FAILED
 * 6. 起點來源（MEASURED / DEFAULT / CAPABILITY_FLOOR）必須走到 UI，並由重綁保留
 * 7. RAW/DNG 拍攝失敗 → 不交付、刪半成品、不宣稱已套用、可恢復
 * 8. 同樣失敗兩次 → 訊息穩定、不累積
 *
 * 這類測試串起的是 Cross-module：狀態機 → 顯示 → 結果政策 → 起點政策。
 * 單模組測試都過，串起來才是使用者真正看到的。
 */
class ManualControlLifecycleAcceptanceTest {

    // ------------------------------------------------------------ fixtures

    private fun fullCaps(
        cameraId: String = "BACK_0",
        supportsManualSensor: Boolean = true,
        isoRange: IntRange? = 100..1600,
        expRange: LongRange? = 1_000L..300_000_000L
    ) = ManualCameraCapabilities(
        cameraId = cameraId,
        isLogical = false,
        physicalCameraIds = emptyList(),
        supportsManualSensor = supportsManualSensor,
        isoRange = isoRange,
        exposureTimeRangeNs = expRange,
        maxFrameDurationNs = null,
        minFocusDistanceDiopters = 10f,
        afAvailableModes = setOf(ManualCameraCapabilities.AF_MODE_OFF),
        aeAvailableModes = setOf(ManualCameraCapabilities.AE_MODE_OFF),
        diagnostic = "test"
    )

    private fun cameraXInconclusive() = ManualCaptureOutcome(
        applied = true,
        note = "manual=inconclusive(CameraX 不提供 CaptureResult)",
        failureReason = null,
        perControl = null
    )

    /** 完整的一次手動拍攝：綁定 → MANUAL → 請求 → 確認 */
    private fun shotState(): ManualControlState {
        var s = ManualControlTransitions.bindCapabilities(
            ManualControlTransitions.initial(), fullCaps()
        )
        s = ManualControlTransitions.setMode(s, ManualMode.MANUAL)
        s = ManualControlTransitions.requestExposure(s, iso = 400, exposureTimeNs = 16_666_667L)
        return ManualControlTransitions.onExposureConfirmed(
            s, s.generation, iso = 400, exposureTimeNs = 16_666_667L
        )
    }

    // ------------------------------------------------------------ 1. 拍攝後重綁不抹滅結論

    @Test
    fun afterShotAndPreviewRebindStatusStaysInconclusive() {
        // JPEG 路徑拍完後 preview 會重綁，reprint 會帶回 inconclusive。
        var s = shotState()
        // 用 onExposureInconclusive 模擬 CameraX 回報（實際回報字串已在 InconclusiveIsNotFailureTest 鎖死）
        s = ManualControlTransitions.onExposureInconclusive(
            s, s.generation, reason = "CameraX 不提供 CaptureResult"
        )
        assertEquals(ControlStatus.INCONCLUSIVE, s.exposure.status)

        // preview 重綁（同一台鏡頭，能力不變）
        val rebound = ManualControlTransitions.bindCapabilities(s, s.capabilities!!)
        assertEquals("重綁不得把 INCONCLUSIVE 打回 PENDING", ControlStatus.INCONCLUSIVE, rebound.exposure.status)
        // 但確認值（舊 session 的證據）必須清掉
        assertNull("舊 session 的確認值必須清空", rebound.exposure.confirmedIso)
    }

    @Test
    fun afterShotAndPreviewRebindConfirmedStaysConfirmed() {
        // 同樣重綁，CONFIRMED 也不得被打回 PENDING。
        var s = shotState()
        assertEquals(ControlStatus.CONFIRMED, s.exposure.status)

        val rebound = ManualControlTransitions.bindCapabilities(s, s.capabilities!!)
        assertEquals(
            "已確認的結論不該因為重綁而消失",
            ControlStatus.CONFIRMED,
            rebound.exposure.status
        )
        assertNull("但確認值本身（舊 session 證據）要清空", rebound.exposure.confirmedIso)
    }

    // ------------------------------------------------------------ 2. 鏡頭切換不跨鏡頭攜帶確認值

    @Test
    fun lensSwitchDiscardsPreviousConfirmation() {
        var s = shotState()
        assertEquals("BACK_0", s.capabilities?.cameraId)
        assertEquals(ControlStatus.CONFIRMED, s.exposure.status)
        assertEquals(400, s.exposure.confirmedIso)

        // 切到另一顆鏡頭
        val switched = ManualControlTransitions.bindCapabilities(s, fullCaps(cameraId = "BACK_2"))
        assertEquals("BACK_2", switched.capabilities?.cameraId)
        assertEquals("換鏡頭後不得沿用舊鏡頭的確認值", null, switched.exposure.confirmedIso)
        assertEquals("新鏡頭尚未套用任何東西", ControlStatus.PENDING, switched.exposure.status)
    }

    @Test
    fun lensSwitchToUnsupportedCameraDisablesManualControls() {
        var s = shotState()
        assertTrue("初始應有手動控制", s.hasAnyManualControl)

        val switched = ManualControlTransitions.bindCapabilities(
            s, ManualCameraCapabilities(
                cameraId = "FRONT_1",
                isLogical = false,
                physicalCameraIds = emptyList(),
                supportsManualSensor = false,
                isoRange = null,
                exposureTimeRangeNs = null,
                maxFrameDurationNs = null,
                minFocusDistanceDiopters = 10f,
                afAvailableModes = emptySet(),
                aeAvailableModes = emptySet(),
                diagnostic = "test"
            )
        )
        assertFalse("沒有手動感應器時不得顯示可用", switched.hasAnyManualControl)
        assertEquals(ControlStatus.UNSUPPORTED, switched.exposure.status)
    }

    // ------------------------------------------------------------ 3. 模式往返不復活舊值

    @Test
    fun manualToAutoToManualDoesNotResurrect() {
        var s = shotState()
        assertEquals(400, s.exposure.requestedIso)
        assertEquals(ControlStatus.CONFIRMED, s.exposure.status)

        val auto = ManualControlTransitions.setMode(s, ManualMode.AUTO)
        assertEquals(ManualMode.AUTO, auto.mode)
        assertNull(auto.exposure.requestedIso)
        assertNull(auto.exposure.confirmedIso)
        assertEquals(ControlStatus.IDLE, auto.exposure.status)

        val back = ManualControlTransitions.setMode(auto, ManualMode.MANUAL)
        assertEquals(ManualMode.MANUAL, back.mode)
        assertNull("再切回 MANUAL 不得復活舊值", back.exposure.requestedIso)
        assertNotEquals(ControlStatus.CONFIRMED, back.exposure.status)
    }

    // ------------------------------------------------------------ 4. 背景/前景切換

    @Test
    fun backgroundingKeepsRequestClearsConfirmedBumpsGeneration() {
        var s = shotState()
        val genBefore = s.generation

        val invalidated = ManualControlTransitions.invalidate(s)
        assertEquals("使用者要求值不該因為進背景就消失", 400, invalidated.exposure.requestedIso)
        assertNull("確認值必須清掉", invalidated.exposure.confirmedIso)
        assertEquals(ControlStatus.PENDING, invalidated.exposure.status)
        assertTrue("世代必須遞增", invalidated.generation > genBefore)

        // 回到前景，帶入新結果
        val fresh = ManualControlTransitions.onExposureConfirmed(
            invalidated, invalidated.generation, iso = 400, exposureTimeNs = 16_666_667L
        )
        assertEquals(ControlStatus.CONFIRMED, fresh.exposure.status)
    }

    @Test
    fun repeatedBackgroundForegroundCyclesEachBumpGeneration() {
        var s = shotState()
        val generations = mutableListOf(s.generation)
        repeat(4) {
            s = ManualControlTransitions.invalidate(s)
            generations += s.generation
        }
        assertEquals("每次失效都必須換世代", generations.size, generations.distinct().size)
    }

    // ------------------------------------------------------------ 5. CameraX inconclusive 絕非 FAILED

    @Test
    fun jpegManualShotReportsInconclusiveNotFailure() {
        var s = shotState()
        val after = applyManualOutcome(
            state = s,
            outcome = cameraXInconclusive(),
            generation = s.generation,
            wantsExposure = true,
            wantsFocus = false,
            plannedIso = s.exposure.requestedIso,
            plannedExposureTimeNs = s.exposure.requestedExposureTimeNs,
            plannedFocusDiopters = null
        )

        assertEquals(
            "CameraX 無法回報手動值 → INCONCLUSIVE，絕非 FAILED",
            ControlStatus.INCONCLUSIVE,
            after.exposure.status
        )
        assertFalse("INCONCLUSIVE 不是失敗狀態", after.exposure.status == ControlStatus.FAILED)
        assertNull("沒有失敗就不該有失敗的確認值", after.exposure.confirmedIso)
        assertTrue("訊息必須說出原因（CameraX 不提供 CaptureResult）",
            after.exposure.message?.contains("CameraX") == true)
    }

    @Test
    fun focusOnlyInconclusiveDoesNotPoisonExposure() {
        var s = shotState()
        // 對焦要求值
        s = ManualControlTransitions.requestFocus(s, 2f)
        val outcome = ManualCaptureOutcome(
            applied = true,
            note = "manual=partial(exposure=confirmed,focus=inconclusive)",
            perControl = com.spektrashoot.app.camera.ManualControlVerdicts.PerControl(
                exposure = com.spektrashoot.app.camera.ManualControlVerdicts.ControlVerdict
                    .Confirmed("iso=400 exp=16666667ns"),
                focus = com.spektrashoot.app.camera.ManualControlVerdicts.ControlVerdict
                    .Inconclusive("HAL 不回報 LENS_FOCUS_DISTANCE")
            )
        )
        val after = applyManualOutcome(
            state = s, outcome = outcome, generation = s.generation,
            wantsExposure = true, wantsFocus = true,
            plannedIso = s.exposure.requestedIso,
            plannedExposureTimeNs = s.exposure.requestedExposureTimeNs,
            plannedFocusDiopters = s.focus.requestedDiopters
        )
        assertEquals(
            "曝光確認了就不該被對焦的 inconclusive 污染",
            ControlStatus.CONFIRMED,
            after.exposure.status
        )
        assertEquals(ControlStatus.INCONCLUSIVE, after.focus.status)
    }

    // ------------------------------------------------------------ 6. 起點來源走到 UI 並由重綁保留

    @Test
    fun measuredStartProvenanceSurvivesAsyncCapabilityRebind() {
        val start = ManualStartValuePolicy.StartValue(
            iso = 320, exposureTimeNs = 8_000_000L,
            source = ManualStartValuePolicy.Source.MEASURED,
            explanation = "以上次自動曝光的實測值為起點"
        )
        var s = ManualControlTransitions.bindCapabilities(
            ManualControlTransitions.initial(), fullCaps()
        )
        s = ManualControlTransitions.setMode(s, ManualMode.MANUAL)
        s = ManualControlTransitions.seedExposure(s, start)

        assertEquals(ManualStartValuePolicy.Source.MEASURED, s.exposure.startSource)

        // 能力探測非同步回來 → 重綁（模擬真實 App 行為：種下起點後能力才回）
        val rebound = ManualControlTransitions.bindCapabilities(s, s.capabilities!!)
        assertEquals("重綁不得清掉起點來源", ManualStartValuePolicy.Source.MEASURED, rebound.exposure.startSource)
        assertEquals("以上次自動曝光的實測值為起點", rebound.exposure.startExplanation)
        // 確認值仍須清掉
        assertNull("重綁後確認值仍須清空", rebound.exposure.confirmedIso)

        // 顯示層必須說出來源
        val text = ManualControlDisplay.startProvenance(rebound.exposure)!!
        assertTrue("面板必須說出是實測，實際=$text", text.contains("實測"))
    }

    @Test
    fun defaultStartProvenanceIsAnnouncedAsNotMeasured() {
        val start = ManualStartValuePolicy.StartValue(
            iso = 400, exposureTimeNs = 16_666_667L,
            source = ManualStartValuePolicy.Source.DEFAULT,
            explanation = "沒有可信的實測值，改用預設 1/60 秒"
        )
        var s = ManualControlTransitions.bindCapabilities(
            ManualControlTransitions.initial(), fullCaps()
        )
        s = ManualControlTransitions.setMode(s, ManualMode.MANUAL)
        s = ManualControlTransitions.seedExposure(s, start)

        val text = ManualControlDisplay.startProvenance(s.exposure)!!
        assertTrue("必須明說不是實測，實際=$text", text.contains("非實測"))
        assertTrue("必須出現「預設」，實際=$text", text.contains("預設"))
    }

    @Test
    fun floorStartProvenanceWarnsPossiblyTooDark() {
        val start = ManualStartValuePolicy.StartValue(
            iso = 100, exposureTimeNs = 1_000L,
            source = ManualStartValuePolicy.Source.CAPABILITY_FLOOR,
            explanation = "退回硬體下限"
        )
        var s = ManualControlTransitions.bindCapabilities(
            ManualControlTransitions.initial(), fullCaps()
        )
        s = ManualControlTransitions.setMode(s, ManualMode.MANUAL)
        s = ManualControlTransitions.seedExposure(s, start)

        val text = ManualControlDisplay.startProvenance(s.exposure)!!
        assertTrue("必須警告可能過暗，實際=$text", text.contains("過暗"))
    }

    // ------------------------------------------------------------ 7. RAW/DNG 失敗與恢復

    @Test
    fun rawDngEngineFailureDeliversNothingAndDeletesOutput() {
        val facts = ManualCaptureResultPolicy.Facts(
            engineReportedSuccess = false,
            fileExists = true,
            fileLengthBytes = 4096L,
            manualControlNote = "manual=unknown",
            engineFailureReason = "CAPTURE_FAILED"
        )
        val v = ManualCaptureResultPolicy.decide(facts)

        assertFalse("引擎失敗時不得交付檔案", v.deliverFile)
        assertTrue("半成品必須刪掉", v.deleteOutput)
        assertFalse("不得宣稱手動值已套用", v.manualOutcome.applied)
        assertFalse(v.manualOutcome.isConfirmed)
        assertNotNull(v.errorMessage)
    }

    @Test
    fun rawDngZeroByteOutputIsAFailureNotSuccess() {
        val facts = ManualCaptureResultPolicy.Facts(
            engineReportedSuccess = true,
            fileExists = true,
            fileLengthBytes = 0L,
            manualControlNote = "manual=confirmed"
        )
        val v = ManualCaptureResultPolicy.decide(facts)

        assertFalse("0 byte 的 DNG 不是照片", v.deliverFile)
        assertTrue("半成品必須刪掉", v.deleteOutput)
    }

    @Test
    fun rawDngFailureFollowedBySuccessRecoversCleanly() {
        val failed = ManualCaptureResultPolicy.decide(ManualCaptureResultPolicy.Facts(
            engineReportedSuccess = false, fileExists = true, fileLengthBytes = 1024L,
            manualControlNote = "manual=unknown", engineFailureReason = "CAPTURE_FAILED"
        ))
        assertFalse(failed.deliverFile)

        val recovered = ManualCaptureResultPolicy.decide(ManualCaptureResultPolicy.Facts(
            engineReportedSuccess = true, fileExists = true, fileLengthBytes = 25_000_000L,
            manualControlNote = "manual=confirmed", rawProbeVerdict = ManualCaptureResultPolicy.RawProbeVerdict.VALID_DNG
        ))
        assertTrue(recovered.deliverFile)
        assertNull("恢復後不得帶著上一次的錯誤", recovered.errorMessage)
        assertNull("恢復後手動結論不得帶著上一次的失敗原因",
            recovered.manualOutcome.failureReason)
        assertTrue(recovered.manualOutcome.isConfirmed)
    }

    @Test
    fun repeatedRawDngFailuresProduceStableVerdict() {
        val facts = ManualCaptureResultPolicy.Facts(
            engineReportedSuccess = false, fileExists = false, fileLengthBytes = 0L,
            manualControlNote = "manual=unknown", engineFailureReason = "CAPTURE_FAILED"
        )
        val a = ManualCaptureResultPolicy.decide(facts)
        val b = ManualCaptureResultPolicy.decide(facts)
        assertEquals(a.errorMessage, b.errorMessage)
        assertEquals(a.manualOutcome.failureReason, b.manualOutcome.failureReason)
        assertEquals(a.deleteOutput, b.deleteOutput)
    }

    // ------------------------------------------------------------ 8. 失敗後重試保留要求值

    @Test
    fun failedCaptureKeepsRequestForRetry() {
        var s = shotState()
        // 強制失敗（模擬拍攝超時）
        s = ManualControlTransitions.onExposureFailed(
            s, s.generation, reason = "CAPTURE_TIMEOUT"
        )
        assertEquals(ControlStatus.FAILED, s.exposure.status)
        assertEquals("失敗後要求值必須保留，否則使用者得重填", 400, s.exposure.requestedIso)

        // 重試成功
        s = ManualControlTransitions.onExposureConfirmed(
            s, s.generation, iso = 400, exposureTimeNs = 16_666_667L
        )
        assertEquals(ControlStatus.CONFIRMED, s.exposure.status)
        assertNull("成功後不得殘留上一次的錯誤訊息", s.exposure.message)
    }

    @Test
    fun totalFailureStillReportsFailureNotInconclusive() {
        var s = shotState()
        val outcome = ManualCaptureOutcome(
            applied = false,
            note = "manual=auto",
            failureReason = "SpectralEngine.openSession 失敗"
        )
        val after = applyManualOutcome(
            state = s, outcome = outcome, generation = s.generation,
            wantsExposure = true, wantsFocus = false,
            plannedIso = s.exposure.requestedIso,
            plannedExposureTimeNs = s.exposure.requestedExposureTimeNs,
            plannedFocusDiopters = null
        )
        assertEquals(ControlStatus.FAILED, after.exposure.status)
        assertTrue("失敗訊息必須保留原因",
            after.exposure.message?.contains("openSession") == true)
    }

    // ------------------------------------------------------------ 9. 端到端：政策 → 狀態 → 顯示

    @Test
    fun fromMeasuredObservationToScreenFullChain() {
        val observation = ManualStartValuePolicy.AeObservation(iso = 250, exposureTimeNs = 6_000_000L)
        val start = ManualStartValuePolicy.resolve(fullCaps(), observation)!!
        assertEquals(ManualStartValuePolicy.Source.MEASURED, start.source)

        var s = ManualControlTransitions.bindCapabilities(
            ManualControlTransitions.initial(), fullCaps()
        )
        s = ManualControlTransitions.setMode(s, ManualMode.MANUAL)
        s = ManualControlTransitions.seedExposure(s, start)

        val text = ManualControlDisplay.startProvenance(s.exposure)!!
        assertTrue("鏈路末端必須說出實測，實際=$text", text.contains("實測"))
        assertEquals(250, s.exposure.requestedIso)
        assertNull("起點不得是確認值", s.exposure.confirmedIso)
        assertEquals(ControlStatus.PENDING, s.exposure.status)
    }
}
