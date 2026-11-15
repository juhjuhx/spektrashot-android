package com.spektrashoot.app.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R9.8-C3-05 (V13) — 預覽與成片的一致性。
 *
 * 到 C3-04 為止，手動設定只影響下一次拍照。使用者看到的是自動曝光的
 * 預覽，按快門卻得到手動曝光的成片。
 */
class PreviewManualPolicyTest {

    private fun plan(
        useManualExposure: Boolean = false,
        iso: Int? = null,
        exposureTimeNs: Long? = null,
        useManualFocus: Boolean = false,
        focusDiopters: Float? = null
    ) = ManualCapturePlanner.Plan(
        useManualExposure = useManualExposure,
        iso = iso,
        exposureTimeNs = exposureTimeNs,
        frameDurationNs = exposureTimeNs,
        useManualFocus = useManualFocus,
        focusDiopters = focusDiopters,
        downgradeReason = null
    )

    // ── 沒有手動要求 ─────────────────────────────────────────────────

    @Test
    fun noManualPlanAppliesNothing() {
        val p = PreviewManualPolicy.plan(null)

        assertTrue("沒有手動要求時不該套任何鍵", p.isEmpty)
        assertNull("沒有降級原因", p.reason)
        assertTrue("沒有手動要求時預覽本來就等於成片", p.matchesCapture)
    }

    @Test
    fun anAutoPlanAppliesNothing() {
        val p = PreviewManualPolicy.plan(plan())

        assertTrue(p.isEmpty)
        assertNull(p.reason)
    }

    // ── 短曝光：兩項都套 ─────────────────────────────────────────────

    @Test
    fun aShortExposureIsAppliedToPreview() {
        // 1/60 秒遠低於 1/30 秒的預覽預算。
        val p = PreviewManualPolicy.plan(
            plan(useManualExposure = true, iso = 800, exposureTimeNs = 16_666_667L)
        )

        assertTrue("1/60 秒必須套到預覽", p.applyExposure)
        assertEquals(800, p.iso)
        assertEquals(16_666_667L, p.exposureTimeNs)
        assertNull("完全套用時沒有降級原因", p.reason)
        assertTrue("預覽等於成片", p.matchesCapture)
    }

    @Test
    fun exposureAtExactlyTheBudgetIsStillApplied() {
        val p = PreviewManualPolicy.plan(
            plan(
                useManualExposure = true, iso = 400,
                exposureTimeNs = PreviewManualPolicy.PREVIEW_MAX_EXPOSURE_NS
            )
        )

        assertTrue("剛好 1/30 秒仍在預算內", p.applyExposure)
        assertNull(p.reason)
    }

    // ── 長曝光：只套對焦 ─────────────────────────────────────────────

    @Test
    fun aLongExposureIsNotAppliedButFocusStillIs() {
        // 1/3 秒：套到預覽上會掉到 3fps。
        val p = PreviewManualPolicy.plan(
            plan(
                useManualExposure = true, iso = 100, exposureTimeNs = 333_333_333L,
                useManualFocus = true, focusDiopters = 2.0f
            )
        )

        assertFalse("1/3 秒不得套到預覽", p.applyExposure)
        assertNull("曝光值不該帶進去", p.iso)
        assertNull(p.exposureTimeNs)

        assertTrue("對焦不影響幀率，必須套用", p.applyFocus)
        assertEquals(2.0f, p.focusDiopters!!, 0.0001f)

        assertNotNull("必須說明為什麼曝光沒套", p.reason)
        assertTrue(
            "原因要指出是預覽上限，實際=${p.reason}",
            p.reason!!.contains("EXPOSURE_TOO_LONG_FOR_PREVIEW")
        )
        assertFalse(
            "預覽不等於成片，UI 必須告訴使用者",
            p.matchesCapture
        )
    }

    @Test
    fun aLongExposureWithoutFocusAppliesNothingAndSaysWhy() {
        val p = PreviewManualPolicy.plan(
            plan(useManualExposure = true, iso = 100, exposureTimeNs = 500_000_000L)
        )

        assertTrue("兩項都套不了", p.isEmpty)
        assertNotNull(p.reason)
        assertTrue(p.reason!!.contains("EXPOSURE_TOO_LONG_FOR_PREVIEW"))
        assertFalse(p.matchesCapture)
    }

    // ── 只有對焦 ─────────────────────────────────────────────────────

    @Test
    fun focusOnlyIsAppliedWithoutTouchingExposure() {
        val p = PreviewManualPolicy.plan(
            plan(useManualFocus = true, focusDiopters = 5.0f)
        )

        assertFalse("沒有曝光要求就不該碰 AE", p.applyExposure)
        assertNull(p.iso)
        assertNull(p.exposureTimeNs)
        assertTrue(p.applyFocus)
        assertEquals(5.0f, p.focusDiopters!!, 0.0001f)
        assertNull("完全套用時沒有原因", p.reason)
    }

    @Test
    fun infinityFocusIsAppliedNotDropped() {
        // 0.0 dioptre = 無限遠。這是合法值，不是「沒有值」。
        val p = PreviewManualPolicy.plan(
            plan(useManualFocus = true, focusDiopters = 0.0f)
        )

        assertTrue("無限遠對焦必須套用", p.applyFocus)
        assertEquals(0.0f, p.focusDiopters!!, 0.0001f)
    }

    @Test
    fun aMissingFocusValueIsNotApplied() {
        // useManualFocus 但沒有值：不該把 null 送進 CaptureRequest。
        val p = PreviewManualPolicy.plan(
            plan(useManualFocus = true, focusDiopters = null)
        )

        assertFalse(p.applyFocus)
        assertNull(p.focusDiopters)
    }

    // ── 預算查詢 ─────────────────────────────────────────────────────

    @Test
    fun theBudgetQueryMatchesThePolicy() {
        assertFalse(
            "1/60 秒不超預算",
            PreviewManualPolicy.exceedsPreviewBudget(16_666_667L)
        )
        assertTrue(
            "1/3 秒超預算",
            PreviewManualPolicy.exceedsPreviewBudget(333_333_333L)
        )
        assertFalse("null 不算超預算", PreviewManualPolicy.exceedsPreviewBudget(null))
    }

    // ── 舊行為會錯、新行為不會 ───────────────────────────────────────

    @Test
    fun theOldBehaviourAppliedNothingSoPreviewAlwaysDiffered() {
        // 舊：手動設定完全不影響預覽。使用者看自動畫面，拍手動成片。
        // 這裡斷言新實作在可套用的情況下確實會套 —— 也就是與舊行為不同。
        val applicable = PreviewManualPolicy.plan(
            plan(useManualExposure = true, iso = 800, exposureTimeNs = 8_000_000L)
        )
        assertTrue(
            "舊行為永遠不套，新行為必須套得上",
            applicable.applyExposure
        )

        // 而不可套用的情況要誠實回報，不是靜默維持舊行為。
        val inapplicable = PreviewManualPolicy.plan(
            plan(useManualExposure = true, iso = 100, exposureTimeNs = 1_000_000_000L)
        )
        assertFalse(inapplicable.applyExposure)
        assertNotNull(
            "不可套用時必須說明，不能像舊行為一樣默默不動",
            inapplicable.reason
        )
    }

    @Test
    fun aVeryLongExposureIsNeverSmuggledIntoThePreviewPlan() {
        // 防回歸：任何超過預算的曝光都不得出現在 Plan 的曝光欄位裡。
        val values = listOf(
            PreviewManualPolicy.PREVIEW_MAX_EXPOSURE_NS + 1L,
            100_000_000L,
            1_000_000_000L,
            30_000_000_000L
        )
        for (ns in values) {
            val p = PreviewManualPolicy.plan(
                plan(useManualExposure = true, iso = 200, exposureTimeNs = ns)
            )
            assertFalse("$ns ns 不得套到預覽", p.applyExposure)
            assertNull("$ns ns 時 iso 必須是 null", p.iso)
            assertNull("$ns ns 時曝光欄位必須是 null", p.exposureTimeNs)
        }
    }
}
