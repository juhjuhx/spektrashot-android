package com.spektrashoot.app.ui.state

import com.spektrashoot.app.camera.PreviewManualPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R9.8-C3-04 — 手動控制面板的顯示規則。
 *
 * 這組測試存在的理由是一個具體的舊缺陷：R97-07 讓「要求值」直接寫進
 * 「確認值」欄位，UI 顯示 2.0× 而硬體還在 1.0×。同一個錯誤只要在
 * 手動 ISO/快門上重演一次，使用者就會以為 800 已經生效而實際拍出來
 * 是自動曝光。
 */
class ManualControlDisplayTest {

    private fun exposure(
        requestedIso: Int? = null,
        confirmedIso: Int? = null,
        requestedNs: Long? = null,
        confirmedNs: Long? = null,
        status: ControlStatus = ControlStatus.IDLE
    ) = ManualExposureUi(
        requestedIso = requestedIso,
        confirmedIso = confirmedIso,
        requestedExposureTimeNs = requestedNs,
        confirmedExposureTimeNs = confirmedNs,
        status = status,
        message = null
    )

    @Test
    fun requestedValueIsNeverDisplayedAsConfirmed() {
        val label = ManualControlDisplay.iso(
            exposure(requestedIso = 800, confirmedIso = null, status = ControlStatus.PENDING)
        )
        assertTrue("必須標明這是要求值，得到 $label", label.startsWith("要求"))
        assertTrue("必須標明套用中，得到 $label", label.contains("套用中"))
        assertFalse("不得把要求值寫成已確認，得到 $label", label.startsWith("ISO 800"))
    }

    @Test
    fun confirmedValueIsDisplayedPlainlyWhenStatusIsConfirmed() {
        val label = ManualControlDisplay.iso(
            exposure(requestedIso = 800, confirmedIso = 800, status = ControlStatus.CONFIRMED)
        )
        assertEquals("ISO 800", label)
    }

    @Test
    fun confirmedValueWinsOverRequestedWhenTheyDiffer() {
        // 硬體夾限後回報 3200，使用者要 6400 —— 顯示實際值，不是願望。
        val label = ManualControlDisplay.iso(
            exposure(requestedIso = 6400, confirmedIso = 3200, status = ControlStatus.CONFIRMED)
        )
        assertEquals("ISO 3200", label)
    }

    @Test
    fun failedStatusIsVisibleOnBothRequestedAndConfirmed() {
        val failedRequested = ManualControlDisplay.iso(
            exposure(requestedIso = 800, status = ControlStatus.FAILED)
        )
        assertTrue("失敗必須看得出來，得到 $failedRequested", failedRequested.contains("失敗"))

        val failedConfirmed = ManualControlDisplay.iso(
            exposure(confirmedIso = 800, status = ControlStatus.FAILED)
        )
        assertTrue("失敗必須看得出來，得到 $failedConfirmed", failedConfirmed.contains("失敗"))
    }

    @Test
    fun noValuesAtAllShowsDash() {
        assertEquals("—", ManualControlDisplay.iso(exposure()))
        assertEquals("—", ManualControlDisplay.shutter(exposure()))
    }

    @Test
    fun shutterUsesPhotographicNotationForBothRequestedAndConfirmed() {
        val confirmed = ManualControlDisplay.shutter(
            exposure(requestedNs = 16_666_667L, confirmedNs = 16_666_667L,
                status = ControlStatus.CONFIRMED)
        )
        assertEquals("1/60s", confirmed)

        val requested = ManualControlDisplay.shutter(
            exposure(requestedNs = 16_666_667L, status = ControlStatus.PENDING)
        )
        assertTrue("要求值需標明，得到 $requested", requested.startsWith("要求 1/60s"))
    }

    @Test
    fun focusIsShownInMetresBecauseDioptersMeanNothingToUsers() {
        val focus = ManualFocusUi(
            requestedDiopters = 2f,
            confirmedDiopters = 2f,
            status = ControlStatus.CONFIRMED,
            message = null
        )
        val label = ManualControlDisplay.focus(focus)
        assertEquals("0.50m", label)
    }

    @Test
    fun zeroDioptreFocusIsInfinityNotMissing() {
        // 屈光度 0 = 無限遠，是真實可用的對焦位置（拍風景）。
        val focus = ManualFocusUi(
            requestedDiopters = 0f,
            confirmedDiopters = null,
            status = ControlStatus.PENDING,
            message = null
        )
        val label = ManualControlDisplay.focus(focus)
        assertTrue("應顯示無限遠，得到 $label", label.contains("∞"))
    }

    @Test
    fun statusSuffixIsEmptyForConfirmedAndIdle() {
        assertEquals("", ManualControlDisplay.statusSuffix(ControlStatus.CONFIRMED))
        assertEquals("", ManualControlDisplay.statusSuffix(ControlStatus.IDLE))
        assertTrue(ManualControlDisplay.statusSuffix(ControlStatus.PENDING).isNotEmpty())
        assertTrue(ManualControlDisplay.statusSuffix(ControlStatus.FAILED).isNotEmpty())
        assertTrue(ManualControlDisplay.statusSuffix(ControlStatus.UNSUPPORTED).isNotEmpty())
    }

    // ── R9.8-C3-05：預覽與成片的一致性 ─────────────────────────────

    @Test
    fun noNoticeWhenThePreviewMatchesTheCapture() {
        val matching = PreviewManualPolicy.Plan(
            applyExposure = true, iso = 400, exposureTimeNs = 8_000_000L,
            applyFocus = false, focusDiopters = null, reason = null
        )
        assertNull(
            "預覽等於成片時不該出現任何提示",
            ManualControlDisplay.previewNotice(matching)
        )
    }

    @Test
    fun noNoticeWhenNothingManualIsApplied() {
        assertNull(
            "沒有手動要求時不該提示",
            ManualControlDisplay.previewNotice(PreviewManualPolicy.plan(null))
        )
    }

    @Test
    fun aLongExposureIsCalledOutAsAPreviewLimitation() {
        val limited = PreviewManualPolicy.Plan(
            applyExposure = false, iso = null, exposureTimeNs = null,
            applyFocus = true, focusDiopters = 2.0f,
            reason = "EXPOSURE_TOO_LONG_FOR_PREVIEW: 333333333ns 超過預覽上限 33333333ns；對焦已套用，曝光維持自動"
        )
        val notice = ManualControlDisplay.previewNotice(limited)

        assertNotNull("必須提示預覽不等於成片", notice)
        assertTrue(
            "要說明是曝光沒套，實際=$notice",
            notice!!.contains("曝光")
        )
        assertTrue(
            "要說明成片會不一樣，實際=$notice",
            notice.contains("成片")
        )
    }

    @Test
    fun anUnknownReasonStillProducesANotice() {
        val odd = PreviewManualPolicy.Plan(
            applyExposure = false, iso = null, exposureTimeNs = null,
            applyFocus = false, focusDiopters = null, reason = "SOMETHING_NEW"
        )
        val notice = ManualControlDisplay.previewNotice(odd)

        assertNotNull("不認得的原因也不能靜默", notice)
        assertTrue("要把原因帶出來", notice!!.contains("SOMETHING_NEW"))
    }
}
