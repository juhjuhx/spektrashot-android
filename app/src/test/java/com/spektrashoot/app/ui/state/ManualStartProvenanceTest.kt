package com.spektrashoot.app.ui.state

import com.spektrashoot.app.camera.ManualCameraCapabilities
import com.spektrashoot.app.camera.ManualStartValuePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R9.8-C3-04b — 手動起點的來源必須對使用者可見。
 *
 * ## 為什麼這是一個缺陷而不是一個 nice-to-have
 *
 * V13-C3-04 的原文是「不得把預設值呈現成硬體量測」。C3-04 本身已經修掉了
 * 「拿能力下限當曝光值」那個更嚴重的問題（1000ns 會拍出全黑），但修完之後
 * 還剩一半：`ManualStartValuePolicy` 算出 `source`（MEASURED / DEFAULT /
 * CAPABILITY_FLOOR），那份資訊只進了 logcat。
 *
 * 使用者在畫面上看到的就是「ISO 400」。他分不出這是他這台相機在現場量出來
 * 的，還是我們在程式裡挑的一個常數。差別在於他下一步會不會去動它 ——
 * 實測值值得信任，預設值不值得。
 *
 * 所以 provenance 必須走到 UI 層，並且在資料模型裡有位置。只寫 log 不算
 * 交代，log 是給我們看的，不是給使用者看的。
 */
class ManualStartProvenanceTest {

    private fun caps(
        isoMin: Int = 100,
        isoMax: Int = 1600,
        expMin: Long = 1_000L,
        expMax: Long = 300_000_000L
    ): ManualCameraCapabilities = ManualCameraCapabilities(
        cameraId = "0",
        isLogical = false,
        physicalCameraIds = emptyList(),
        supportsManualSensor = true,
        isoRange = isoMin..isoMax,
        exposureTimeRangeNs = expMin..expMax,
        maxFrameDurationNs = expMax,
        minFocusDistanceDiopters = 0f,
        afAvailableModes = setOf(ManualCameraCapabilities.AF_MODE_OFF),
        aeAvailableModes = setOf(ManualCameraCapabilities.AE_MODE_OFF),
        diagnostic = "test"
    )

    private fun manualState(
        capabilities: ManualCameraCapabilities = caps()
    ): ManualControlState = ManualControlTransitions.setMode(
        ManualControlTransitions.bindCapabilities(
            ManualControlTransitions.initial(),
            capabilities
        ),
        ManualMode.MANUAL
    )

    // ── 資料模型帶著 provenance ──────────────────────────────────────

    @Test
    fun seedingAMeasuredValueCarriesItsSourceIntoTheState() {
        val start = ManualStartValuePolicy.StartValue(
            iso = 320,
            exposureTimeNs = 8_000_000L,
            source = ManualStartValuePolicy.Source.MEASURED,
            explanation = "以上次自動曝光的實測值為起點"
        )
        val state = ManualControlTransitions.seedExposure(manualState(), start)

        assertEquals(ManualStartValuePolicy.Source.MEASURED, state.exposure.startSource)
        assertEquals("以上次自動曝光的實測值為起點", state.exposure.startExplanation)
        assertEquals(320, state.exposure.requestedIso)
    }

    @Test
    fun seedingADefaultCarriesTheDefaultLabel() {
        val start = ManualStartValuePolicy.StartValue(
            iso = 400,
            exposureTimeNs = 16_666_667L,
            source = ManualStartValuePolicy.Source.DEFAULT,
            explanation = "沒有可信的實測值，改用預設 1/60 秒"
        )
        val state = ManualControlTransitions.seedExposure(manualState(), start)

        assertEquals(ManualStartValuePolicy.Source.DEFAULT, state.exposure.startSource)
        assertTrue(
            "說明必須說出這是預設，實際=${state.exposure.startExplanation}",
            state.exposure.startExplanation!!.contains("預設")
        )
    }

    @Test
    fun seedingTheCapabilityFloorCarriesTheFloorLabel() {
        val start = ManualStartValuePolicy.StartValue(
            iso = 100,
            exposureTimeNs = 1_000L,
            source = ManualStartValuePolicy.Source.CAPABILITY_FLOOR,
            explanation = "能力範圍內沒有更合理的值，退回硬體下限"
        )
        val state = ManualControlTransitions.seedExposure(manualState(), start)

        assertEquals(ManualStartValuePolicy.Source.CAPABILITY_FLOOR, state.exposure.startSource)
    }

    @Test
    fun seedingNeverMarksTheValueAsConfirmed() {
        // 起點是「我們送出去的」，不是「硬體回報的」。即使來源是實測值，
        // 那也是上一個 session 的實測值 —— 這台相機還沒確認過任何事。
        val start = ManualStartValuePolicy.StartValue(
            iso = 320,
            exposureTimeNs = 8_000_000L,
            source = ManualStartValuePolicy.Source.MEASURED,
            explanation = "實測"
        )
        val state = ManualControlTransitions.seedExposure(manualState(), start)

        assertNull("種下的起點不得是確認值", state.exposure.confirmedIso)
        assertEquals(ControlStatus.PENDING, state.exposure.status)
        assertTrue("不得宣稱已確認", !state.exposure.isConfirmed)
    }

    @Test
    fun aUserAdjustmentDropsTheStartProvenance() {
        // 使用者自己動了滑桿之後，「起點是怎麼來的」就不再是問題 ——
        // 留著只會讓面板顯示一句跟現況無關的說明。
        val start = ManualStartValuePolicy.StartValue(
            iso = 400,
            exposureTimeNs = 16_666_667L,
            source = ManualStartValuePolicy.Source.DEFAULT,
            explanation = "預設"
        )
        val seeded = ManualControlTransitions.seedExposure(manualState(), start)
        val adjusted = ManualControlTransitions.requestExposure(
            seeded, iso = 800, exposureTimeNs = 16_666_667L
        )

        assertNull("使用者調整後 provenance 必須清掉", adjusted.exposure.startSource)
        assertNull(adjusted.exposure.startExplanation)
    }

    // ── UI 層說得出來 ────────────────────────────────────────────────

    @Test
    fun measuredStartIsAnnouncedAsAMeasurement() {
        val exposure = ManualExposureUi(
            requestedIso = 320,
            requestedExposureTimeNs = 8_000_000L,
            status = ControlStatus.PENDING,
            startSource = ManualStartValuePolicy.Source.MEASURED,
            startExplanation = "以上次自動曝光的實測值為起點"
        )
        val text = ManualControlDisplay.startProvenance(exposure)
        assertTrue("必須說出是實測，實際=$text", text!!.contains("實測"))
        assertTrue("必須帶上說明，實際=$text", text.contains("以上次自動曝光"))
    }

    @Test
    fun defaultStartIsAnnouncedAsNotMeasured() {
        val exposure = ManualExposureUi(
            requestedIso = 400,
            requestedExposureTimeNs = 16_666_667L,
            status = ControlStatus.PENDING,
            startSource = ManualStartValuePolicy.Source.DEFAULT,
            startExplanation = "沒有可信的實測值"
        )
        val text = ManualControlDisplay.startProvenance(exposure)!!
        assertTrue("必須明說不是實測，實際=$text", text.contains("非實測"))
        assertTrue("必須出現「預設」，實際=$text", text.contains("預設"))
    }

    @Test
    fun floorStartIsAnnouncedAsPossiblyTooDark() {
        val exposure = ManualExposureUi(
            requestedIso = 100,
            requestedExposureTimeNs = 1_000L,
            status = ControlStatus.PENDING,
            startSource = ManualStartValuePolicy.Source.CAPABILITY_FLOOR,
            startExplanation = "退回硬體下限"
        )
        val text = ManualControlDisplay.startProvenance(exposure)!!
        assertTrue("必須警告可能過暗，實際=$text", text.contains("過暗"))
    }

    @Test
    fun noProvenanceMeansNoLine() {
        // 沒有 provenance 就不要硬塞一行字。使用者調過之後面板不該還留著
        // 一句說明起點的話。
        assertNull(ManualControlDisplay.startProvenance(ManualExposureUi()))
        assertNull(
            ManualControlDisplay.startProvenance(
                ManualExposureUi(requestedIso = 800, status = ControlStatus.PENDING)
            )
        )
    }

    @Test
    fun aBlankExplanationStillProducesTheLabel() {
        // 說明是空的但來源還在時，至少要說出是哪一種來源 —— 沉默比不精確
        // 的說明更糟。
        val exposure = ManualExposureUi(
            requestedIso = 400,
            status = ControlStatus.PENDING,
            startSource = ManualStartValuePolicy.Source.DEFAULT,
            startExplanation = "   "
        )
        val text = ManualControlDisplay.startProvenance(exposure)!!
        assertTrue("空白說明時仍要給標籤，實際=$text", text.contains("預設"))
        assertTrue("不該留下懸空的破折號，實際=$text", !text.contains("—"))
    }

    @Test
    fun anAsyncCapabilityRebindDoesNotEraseTheStartProvenance() {
        // 實際跑 App 時抓到的：能力探測是非同步的，通常在種下起點之後才
        // 回來。bindCapabilities 原本重建整個 ManualExposureUi，把
        // provenance 清掉，於是面板上那行說明永遠不出現。
        //
        // 重新綁定改變的是「這台相機能做什麼」，不是「這些數字哪來的」。
        val start = ManualStartValuePolicy.StartValue(
            iso = 320,
            exposureTimeNs = 8_000_000L,
            source = ManualStartValuePolicy.Source.MEASURED,
            explanation = "以上次自動曝光的實測值為起點"
        )
        val seeded = ManualControlTransitions.seedExposure(manualState(), start)
        assertEquals(ManualStartValuePolicy.Source.MEASURED, seeded.exposure.startSource)

        // 能力探測回來 → 重新綁定。
        val rebound = ManualControlTransitions.bindCapabilities(seeded, caps())
        assertEquals(
            "重新綁定不得清掉起點來源",
            ManualStartValuePolicy.Source.MEASURED,
            rebound.exposure.startSource
        )
        assertEquals(
            "重新綁定不得清掉起點說明",
            "以上次自動曝光的實測值為起點",
            rebound.exposure.startExplanation
        )
        // 但確認值仍然要清掉 —— 那是不同的事。
        assertNull("重新綁定後確認值仍必須清空", rebound.exposure.confirmedIso)
    }

    // ── 端到端：從 policy 到顯示 ─────────────────────────────────────

    @Test
    fun theWholeChainFromMeasuredObservationToTheScreen() {
        // 這一個測試把三個模組串起來：policy 決定起點 → transition 帶進
        // 狀態 → display 說出來。單獨測每個模組都會過，串起來才是使用者
        // 真正看到的那一行字。
        val observation = ManualStartValuePolicy.AeObservation(iso = 250, exposureTimeNs = 6_000_000L)
        val start = ManualStartValuePolicy.resolve(caps(), observation)!!
        assertEquals(ManualStartValuePolicy.Source.MEASURED, start.source)

        val state = ManualControlTransitions.seedExposure(manualState(), start)
        val text = ManualControlDisplay.startProvenance(state.exposure)!!

        assertTrue("鏈路末端必須說出實測，實際=$text", text.contains("實測"))
        assertEquals(250, state.exposure.requestedIso)
    }

    @Test
    fun theWholeChainWithNoObservationFallsBackAndSaysSo() {
        // 沒有實測值時 policy 會挑預設；使用者看到的那一行必須隨之改變，
        // 不能兩種情況顯示同一句話。
        val start = ManualStartValuePolicy.resolve(caps(), observation = null)!!
        val state = ManualControlTransitions.seedExposure(manualState(), start)
        val text = ManualControlDisplay.startProvenance(state.exposure)!!

        assertTrue(
            "沒有實測值時必須說出是預設，實際=$text（source=${start.source}）",
            text.contains("預設") || text.contains("非實測")
        )
    }
}
