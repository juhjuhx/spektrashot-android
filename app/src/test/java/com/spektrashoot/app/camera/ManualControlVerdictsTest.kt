package com.spektrashoot.app.camera

import com.spektrashoot.app.camera.ManualControlVerdicts.ControlVerdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R9.8-C3-02 (V13) — 曝光與對焦各自判斷。
 *
 * ## 舊實作會錯的那一條
 *
 * 使用者要求 ISO 800 + 對焦 0.5。硬體照做了 ISO 800，但對焦差了 0.2。
 * 舊的 `verify()` 回 `Diverged("FOCUS_DIVERGED")`，`DngCaptureSession`
 * 把它變成整張失敗，UI 顯示「手動曝光失敗」—— 曝光其實完全正確。
 *
 * 使用者去調 ISO，真正壞掉的對焦永遠沒被修。
 */
class ManualControlVerdictsTest {

    private fun plan(
        useExposure: Boolean = true,
        useFocus: Boolean = false,
        iso: Int = 800,
        ns: Long = 8_000_000L,
        focus: Float = 0.5f
    ) = ManualCapturePlanner.Plan(
        useManualExposure = useExposure,
        iso = if (useExposure) iso else null,
        exposureTimeNs = if (useExposure) ns else null,
        frameDurationNs = if (useExposure) ns else null,
        useManualFocus = useFocus,
        focusDiopters = if (useFocus) focus else null,
        downgradeReason = null
    )

    private fun observed(
        aeMode: Int? = 0,
        iso: Int? = 800,
        ns: Long? = 8_000_000L,
        afMode: Int? = 0,
        focus: Float? = 0.5f
    ) = ManualCaptureResultVerifier.Observed(
        aeMode = aeMode, iso = iso, exposureTimeNs = ns, afMode = afMode, focusDiopters = focus
    )

    // ── 七個強制情境 ─────────────────────────────────────────────────

    @Test
    fun exposureOnlyIsConfirmedWithoutTouchingFocus() {
        val v = ManualControlVerdicts.evaluate(plan(useExposure = true), observed())

        assertTrue("曝光應被確認", v.exposure.isConfirmed)
        assertTrue(
            "沒要求對焦時對焦應是 NotRequested，不是失敗",
            v.focus is ControlVerdict.NotRequested
        )
        assertFalse("不該整體失敗", v.isTotalFailure)
    }

    @Test
    fun focusOnlyIsConfirmedWithoutTouchingExposure() {
        // MF-only 快門：舊實作會把它判成 Exposure Failed。
        val v = ManualControlVerdicts.evaluate(
            plan(useExposure = false, useFocus = true), observed()
        )

        assertTrue("對焦應被確認", v.focus.isConfirmed)
        assertTrue(
            "沒要求曝光時曝光應是 NotRequested",
            v.exposure is ControlVerdict.NotRequested
        )
        assertFalse("MF-only 不得被判成曝光失敗", v.exposure.isFailure)
        assertFalse(v.isTotalFailure)
    }

    @Test
    fun exposureAndFocusBothConfirmed() {
        val v = ManualControlVerdicts.evaluate(
            plan(useExposure = true, useFocus = true), observed()
        )

        assertTrue(v.exposure.isConfirmed)
        assertTrue(v.focus.isConfirmed)
        assertTrue(v.anyRequestedControlConfirmed)
        assertFalse(v.anyRequestedControlFailed)
        assertFalse(v.isTotalFailure)
    }

    @Test
    fun focusConfirmedWithExposureInconclusiveIsNotAFailure() {
        // HAL 不回報 ISO，但對焦有回報且相符。
        val v = ManualControlVerdicts.evaluate(
            plan(useExposure = true, useFocus = true),
            observed(iso = null)
        )

        assertTrue("缺 ISO 只能是 inconclusive", v.exposure is ControlVerdict.Inconclusive)
        assertTrue("對焦仍被確認", v.focus.isConfirmed)
        assertFalse("inconclusive 不是失敗", v.anyRequestedControlFailed)
        assertFalse(v.isTotalFailure)
    }

    @Test
    fun exposureConfirmedWithFocusDivergedKeepsTheExposureSuccess() {
        // ★ 這是舊實作錯得最明顯的一條。
        val v = ManualControlVerdicts.evaluate(
            plan(useExposure = true, useFocus = true),
            observed(focus = 0.7f) // 差 0.2，超出 0.01 容許
        )

        assertTrue("曝光完全正確，必須保留", v.exposure.isConfirmed)
        assertTrue("對焦才是失敗的那一項", v.focus.isFailure)
        assertTrue("有一項失敗", v.anyRequestedControlFailed)
        assertFalse(
            "但這不是全部失敗 —— 照片要留下，UI 只說對焦沒做到",
            v.isTotalFailure
        )
        assertNotNull("必須能說出是哪一項壞了", v.focus.problemMessage)
        assertTrue(
            "訊息必須指出對焦，實際=${v.focus.problemMessage}",
            v.focus.problemMessage!!.contains("FOCUS_DIVERGED")
        )
    }

    @Test
    fun everyRequestedControlFailingIsATotalFailure() {
        val v = ManualControlVerdicts.evaluate(
            plan(useExposure = true, useFocus = true),
            observed(aeMode = 1, iso = 3200, afMode = 4, focus = 0f)
        )

        assertTrue(v.exposure.isFailure)
        assertTrue(v.focus.isFailure)
        assertTrue("全部要求都失敗才是整體失敗", v.isTotalFailure)
    }

    @Test
    fun aCameraSwitchMeansTheOldResultIsNotEvaluatedHere() {
        // 這條屬於 CaptureResultIdentity 的責任。這裡只確認 evaluate()
        // 不會自作主張：它拿什麼 plan 就評什麼 plan，不讀全域狀態。
        val v = ManualControlVerdicts.evaluate(plan(useExposure = true), observed(iso = 800))
        assertTrue(v.exposure.isConfirmed)

        // 同一個 observed，換一個 plan（模擬不同鏡頭的要求）→ 結論跟著變。
        val v2 = ManualControlVerdicts.evaluate(plan(useExposure = true, iso = 400), observed(iso = 800))
        assertTrue("plan 不同結論就該不同", v2.exposure.isFailure)
    }

    // ── 固定對焦鏡頭 ─────────────────────────────────────────────────

    @Test
    fun fixedFocusLensNeverReportsAFocusFailure() {
        // 固定對焦鏡頭沒有 LENS_FOCUS_DISTANCE。planner 不會要求手動對焦，
        // 所以這裡應是 NotRequested，不是 Diverged 也不是 Inconclusive。
        val v = ManualControlVerdicts.evaluate(
            plan(useExposure = true, useFocus = false),
            observed(focus = null)
        )

        assertTrue(v.focus is ControlVerdict.NotRequested)
        assertNull("未要求的控制沒有問題訊息", v.focus.problemMessage)
        assertFalse(v.isTotalFailure)
    }

    // ── 摘要字串 ─────────────────────────────────────────────────────

    @Test
    fun summaryNamesEachControlSeparately() {
        val v = ManualControlVerdicts.evaluate(
            plan(useExposure = true, useFocus = true), observed(focus = 0.7f)
        )
        val note = ManualControlVerdicts.summarize(v)

        assertTrue("必須標成 partial，實際=$note", note.startsWith("manual=partial"))
        assertTrue("必須說曝光成功，實際=$note", note.contains("exposure=confirmed"))
        assertTrue("必須說對焦失敗，實際=$note", note.contains("focus=diverged"))
    }

    @Test
    fun summaryForAutoIsStillManualAuto() {
        val v = ManualControlVerdicts.evaluate(
            plan(useExposure = false, useFocus = false), observed()
        )

        assertEquals("manual=auto", ManualControlVerdicts.summarize(v))
    }

    @Test
    fun summaryForFullyConfirmedSaysConfirmed() {
        val v = ManualControlVerdicts.evaluate(
            plan(useExposure = true, useFocus = true), observed()
        )
        val note = ManualControlVerdicts.summarize(v)

        assertTrue("實際=$note", note.startsWith("manual=confirmed"))
        assertTrue(note.contains("exposure=confirmed"))
        assertTrue(note.contains("focus=confirmed"))
    }

    // ── 容許度 ───────────────────────────────────────────────────────

    @Test
    fun exposureWithinOnePercentIsAccepted() {
        // 8_000_000ns 的 1% = 80_000ns。
        val v = ManualControlVerdicts.evaluate(
            plan(useExposure = true, ns = 8_000_000L),
            observed(ns = 8_050_000L)
        )
        assertTrue("1% 內應接受，實際=${v.exposure}", v.exposure.isConfirmed)
    }

    @Test
    fun exposureBeyondOnePercentDiverges() {
        val v = ManualControlVerdicts.evaluate(
            plan(useExposure = true, ns = 8_000_000L),
            observed(ns = 8_200_000L)
        )
        assertTrue("超過 1% 必須失敗", v.exposure.isFailure)
    }

    @Test
    fun focusWithinOneHundredthIsAccepted() {
        val v = ManualControlVerdicts.evaluate(
            plan(useExposure = false, useFocus = true, focus = 0.5f),
            observed(focus = 0.505f)
        )
        assertTrue("0.01 內應接受，實際=${v.focus}", v.focus.isConfirmed)
    }

    @Test
    fun focusBeyondOneHundredthDiverges() {
        val v = ManualControlVerdicts.evaluate(
            plan(useExposure = false, useFocus = true, focus = 0.5f),
            observed(focus = 0.52f)
        )
        assertTrue(v.focus.isFailure)
    }

    // ── 與舊 verify() 的關係 ─────────────────────────────────────────

    @Test
    fun theOldSingleVerdictStillAgreesOnTheAllConfirmedCase() {
        // 新舊並存期間，全部成功時兩者必須一致，否則呼叫端會看到矛盾。
        val p = plan(useExposure = true, useFocus = true)
        val o = observed()

        val old = ManualCaptureResultVerifier.verify(p, o)
        val new = ManualControlVerdicts.evaluate(p, o)

        assertTrue("舊實作應確認", old is ManualCaptureResultVerifier.Verdict.Confirmed)
        assertTrue("新實作也應確認", new.exposure.isConfirmed && new.focus.isConfirmed)
    }
}
