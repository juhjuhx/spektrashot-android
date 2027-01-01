package com.spektrashoot.app.ui

import com.spektrashoot.app.camera.ManualCameraCapabilities
import com.spektrashoot.app.camera.ManualExposurePolicy
import com.spektrashoot.app.ui.components.ManualControlPanelPolicy
import com.spektrashoot.app.ui.state.ManualControlState
import com.spektrashoot.app.ui.state.ManualMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P1-3 — 不支援 ISO／快門時整個手動面板停用，並顯示原因。
 *
 * 規格：曝光能力不完整（`UNSUPPORTED`、`PARTIAL`、或缺少 ISO／快門範圍）
 * 時，面板（含「手動」切換與所有滑桿）一律不可操作，且原因文字非空。
 * 能力完整時面板必須啟用——兩邊都要有測試，避免把「永遠停用」寫成過關。
 */
class ManualControlPanelPolicyTest {

    private fun caps(
        cameraId: String = "0",
        supportsManualSensor: Boolean = true,
        isoRange: IntRange? = 100..3200,
        exposureTimeRangeNs: LongRange? = 1_000L..100_000_000L,
        maxFrameDurationNs: Long? = 200_000_000L,
        minFocusDistanceDiopters: Float? = 10f,
        afModes: Set<Int> = setOf(ManualCameraCapabilities.AF_MODE_OFF),
        aeModes: Set<Int> = setOf(ManualCameraCapabilities.AE_MODE_OFF),
        diagnostic: String = ""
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
        aeAvailableModes = aeModes,
        diagnostic = diagnostic
    )

    private fun state(
        caps: ManualCameraCapabilities?,
        mode: ManualMode = ManualMode.AUTO
    ) = ManualControlState(mode = mode, capabilities = caps)

    @Test
    fun fullCapabilitiesEnableThePanel() {
        val s = state(caps())
        assertTrue(ManualControlPanelPolicy.isEnabled(s))
        assertNull(ManualControlPanelPolicy.disabledReason(s))
        assertTrue(ManualControlPanelPolicy.isFocusEnabled(s))
        assertNull(ManualControlPanelPolicy.focusDisabledReason(s))
    }

    @Test
    fun unsupportedExposureDisablesTheWholePanelWithAReason() {
        val s = state(caps(supportsManualSensor = false, isoRange = null, exposureTimeRangeNs = null))
        assertFalse(ManualControlPanelPolicy.isEnabled(s))
        val reason = ManualControlPanelPolicy.disabledReason(s)
        assertTrue("停用時必須有原因", reason != null && reason.isNotBlank())
        assertTrue("原因要說明 ISO／快門不可操作", reason!!.contains("ISO"))
        assertEquals(
            "UNSUPPORTED 的原因要說明此鏡頭不支援",
            true,
            reason.contains("此鏡頭不支援")
        )
    }

    @Test
    fun partialExposureDisablesThePanelWithAReason() {
        // MANUAL_SENSOR 但缺 AE_MODE_OFF → PARTIAL
        val s = state(caps(aeModes = emptySet()))
        assertFalse(ManualControlPanelPolicy.isEnabled(s))
        val reason = ManualControlPanelPolicy.disabledReason(s)
        assertTrue(reason != null && reason.contains("部分支援"))
    }

    @Test
    fun missingIsoRangeDisablesThePanel() {
        // 有 MANUAL_SENSOR 與 AE_MODE_OFF，但 isoRange 為 null 時建構會失敗，
        // 所以用「supportsManualSensor 但沒範圍」的合法組合：canControlExposure=false。
        val s = state(caps(isoRange = null))
        assertFalse(ManualControlPanelPolicy.isEnabled(s))
        val reason = ManualControlPanelPolicy.disabledReason(s)
        assertTrue(reason != null && reason.contains("ISO"))
    }

    @Test
    fun missingExposureRangeDisablesThePanel() {
        val s = state(caps(exposureTimeRangeNs = null))
        assertFalse(ManualControlPanelPolicy.isEnabled(s))
        val reason = ManualControlPanelPolicy.disabledReason(s)
        assertTrue(reason != null && reason.contains("快門"))
    }

    @Test
    fun noCapabilitiesDisablesThePanelWithHonestReason() {
        val s = state(null)
        assertFalse(ManualControlPanelPolicy.isEnabled(s))
        val reason = ManualControlPanelPolicy.disabledReason(s)
        assertTrue(reason != null && reason.contains("尚未讀到鏡頭能力"))
    }

    @Test
    fun panelStaysEnabledWhenExposureIsAvailableButFocusIsNot() {
        // 固定對焦鏡頭：曝光可用、對焦不可用 → 面板仍啟用，對焦滑桿不出現。
        val s = state(caps(minFocusDistanceDiopters = null))
        assertTrue(ManualControlPanelPolicy.isEnabled(s))
        assertNull(ManualControlPanelPolicy.disabledReason(s))
        assertFalse(ManualControlPanelPolicy.isFocusEnabled(s))
        val focusReason = ManualControlPanelPolicy.focusDisabledReason(s)
        assertTrue(focusReason != null && focusReason.contains("手動對焦"))
    }

    @Test
    fun focusEnabledFollowsItsOwnAvailability() {
        val s = state(caps(afModes = emptySet()))
        assertTrue("曝光完整時面板仍啟用", ManualControlPanelPolicy.isEnabled(s))
        assertFalse(ManualControlPanelPolicy.isFocusEnabled(s))
        assertTrue(ManualControlPanelPolicy.focusDisabledReason(s) != null)
    }

    @Test
    fun availabilityTextMatchesThePanelWording() {
        assertEquals(
            "可用",
            ManualControlPanelPolicy.availabilityText(ManualExposurePolicy.Availability.AVAILABLE)
        )
        assertEquals(
            "硬體部分支援，但缺少必要範圍",
            ManualControlPanelPolicy.availabilityText(ManualExposurePolicy.Availability.PARTIAL)
        )
        assertEquals(
            "此鏡頭不支援",
            ManualControlPanelPolicy.availabilityText(ManualExposurePolicy.Availability.UNSUPPORTED)
        )
    }

    @Test
    fun disabledReasonIsNullExactlyWhenEnabled() {
        val cases = listOf(
            caps(),
            caps(supportsManualSensor = false, isoRange = null, exposureTimeRangeNs = null),
            caps(aeModes = emptySet()),
            caps(isoRange = null),
            caps(exposureTimeRangeNs = null),
            null
        )
        for (c in cases) {
            val s = state(c)
            assertEquals(
                "enabled 與 reason==null 必須互斥",
                ManualControlPanelPolicy.isEnabled(s),
                ManualControlPanelPolicy.disabledReason(s) == null
            )
        }
    }
}
