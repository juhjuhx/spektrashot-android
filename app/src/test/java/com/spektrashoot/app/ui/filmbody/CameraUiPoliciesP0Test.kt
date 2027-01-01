package com.spektrashoot.app.ui.filmbody

import com.spektrashoot.app.camera.R5LensRoute
import com.spektrashoot.app.camera.R5PhysicalVerdict
import com.spektrashoot.app.camera.R5Stop
import com.spektrashoot.app.model.EngineType
import com.spektrashoot.app.ui.state.ControlStatus
import com.spektrashoot.app.ui.state.EvState
import com.spektrashoot.app.ui.state.ManualControlState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P0 急修（UI 切片）純政策測試。
 * 全部 JVM 可跑，不碰 Android、不碰 Compose。
 */
class CameraUiPoliciesP0Test {

    // ── CameraFeedbackPolicy ──────────────────────────────────────────
    @Test
    fun degradedReasonHasHumanLabelForBothKnownCodes() {
        assertEquals(
            "GPU 底片預覽不可用 · 已降級（CPU 即時預覽）",
            CameraFeedbackPolicy.degradedLabel(CameraFeedbackPolicy.DEGRADED_GPU_PREVIEW)
        )
        assertEquals(
            "即時分析不可用 · 已降級（原生預覽）",
            CameraFeedbackPolicy.degradedLabel(CameraFeedbackPolicy.DEGRADED_LIVE_PREVIEW)
        )
        assertNull(CameraFeedbackPolicy.degradedLabel(null))
    }

    @Test
    fun unknownDegradedCodeIsNotSwallowed() {
        assertEquals("預覽降級：SOME_NEW_CODE", CameraFeedbackPolicy.degradedLabel("SOME_NEW_CODE"))
    }

    @Test
    fun bannerPrefersDegradedOverBindError() {
        assertEquals(
            "GPU 底片預覽不可用 · 已降級（CPU 即時預覽）",
            CameraFeedbackPolicy.bannerText("GPU_PREVIEW:BIND_FAILED", "boom")
        )
        assertEquals("相機尚未就緒／重試：boom", CameraFeedbackPolicy.bannerText(null, "boom"))
        assertNull(CameraFeedbackPolicy.bannerText(null, null))
        assertNull(CameraFeedbackPolicy.bannerText(null, "   "))
    }

    @Test
    fun bindErrorIsSanitizedSoExceptionStacksNeverCoverViewfinder() {
        val raw = "java.lang.IllegalArgumentException: No supported surface combination\n" +
            "\tat androidx.camera.core.internal.SupportedSurfaceCombination.getSurfaceCombination(SupportedSurfaceCombination.java:42)"
        val safe = CameraFeedbackPolicy.sanitizeBindError(raw)
        assertEquals("No supported surface combination", safe)
        assertFalse(safe!!.contains("\n"))
        assertFalse(safe.contains("androidx.camera"))
        assertTrue(CameraFeedbackPolicy.sanitizeBindError(null) == null)
        assertTrue(CameraFeedbackPolicy.sanitizeBindError("  \n ") == null)
        val long = CameraFeedbackPolicy.sanitizeBindError("x".repeat(200))!!
        assertTrue(long.length <= 80)
        assertEquals("相機尚未就緒／重試：No supported surface combination", CameraFeedbackPolicy.bannerText(null, raw))
    }

    @Test
    fun standardJpegFallbackHasHonestDegradedLabel() {
        assertEquals(
            "已降級為標準 JPEG 取景（相機可拍，重試可恢復完整設定）",
            CameraFeedbackPolicy.degradedLabel(CameraFeedbackPolicy.DEGRADED_STANDARD_JPEG)
        )
    }

    @Test
    fun retryEnabledOnlyWhenThereIsSomethingToRetry() {
        assertTrue(CameraFeedbackPolicy.retryEnabled("GPU_PREVIEW:BIND_FAILED", null))
        assertTrue(CameraFeedbackPolicy.retryEnabled(null, "boom"))
        assertFalse(CameraFeedbackPolicy.retryEnabled(null, null))
        assertFalse(CameraFeedbackPolicy.retryEnabled("", ""))
    }

    @Test
    fun finderStatusDistinguishesBindFailureFromGeometryPending() {
        assertNull(
            CameraFeedbackPolicy.finderStatusText(
                "CAMERA_PERMISSION_REQUESTED", false, null, null
            )
        )
        assertEquals(
            "相機尚未就緒／重試",
            CameraFeedbackPolicy.finderStatusText("ERROR", false, null, "boom")
        )
        assertEquals(
            "相機尚未就緒／重試",
            CameraFeedbackPolicy.finderStatusText("ERROR", false, null, "java.lang.IllegalStateException: x\n\tat a.b(c:1)")
        )
        assertEquals(
            "取景幾何確認中…",
            CameraFeedbackPolicy.finderStatusText("PREVIEW_STREAMING", false, null, null)
        )
        assertEquals(
            "GPU 底片預覽不可用 · 已降級（CPU 即時預覽）",
            CameraFeedbackPolicy.finderStatusText("PREVIEW_STREAMING", true, "GPU_PREVIEW:BIND_FAILED", null)
        )
        assertNull(
            CameraFeedbackPolicy.finderStatusText("PREVIEW_STREAMING", true, null, null)
        )
    }

    // ── LensEnumerationPolicy ─────────────────────────────────────────
    @Test
    fun opticalSwitchVsDigitalCropIsDistinguished() {
        // codex finding 5107331145：只有 CONFIRMED_PHYSICAL 才算光學切換；
        // 沒有確認證據（verdict null）不標光學。
        assertEquals(
            LensEnumerationPolicy.Kind.OPTICAL_SWITCH,
            LensEnumerationPolicy.kindOf(
                R5LensRoute.DirectExposed("0"), R5PhysicalVerdict.CONFIRMED_PHYSICAL
            )
        )
        assertEquals(
            LensEnumerationPolicy.Kind.OPTICAL_SWITCH,
            LensEnumerationPolicy.kindOf(
                R5LensRoute.LogicalZoom("0", 2.0f, "3"), R5PhysicalVerdict.CONFIRMED_PHYSICAL
            )
        )
        assertEquals(
            LensEnumerationPolicy.Kind.DIGITAL_CROP,
            LensEnumerationPolicy.kindOf(R5LensRoute.DigitalCrop("0", 2.0f))
        )
        assertEquals(
            LensEnumerationPolicy.Kind.UNAVAILABLE,
            LensEnumerationPolicy.kindOf(R5LensRoute.Unavailable("NO_LENS"))
        )
    }

    @Test
    fun genericLogicalZoomIsNotLabelledOptical() {
        // expectedPhysicalId == null 的 generic 2×/3×/5× 是系統選取，不是光學。
        assertEquals(
            LensEnumerationPolicy.Kind.SYSTEM_SELECTED,
            LensEnumerationPolicy.kindOf(
                R5LensRoute.LogicalZoom("0", 2.0f, null), R5PhysicalVerdict.SYSTEM_SELECTED
            )
        )
        // PENDING／SYSTEM_SELECTED／DIFFERENT_PHYSICAL 都不可誤標光學。
        assertEquals(
            LensEnumerationPolicy.Kind.SYSTEM_SELECTED,
            LensEnumerationPolicy.kindOf(
                R5LensRoute.DirectExposed("0"), R5PhysicalVerdict.PENDING
            )
        )
        assertEquals(
            LensEnumerationPolicy.Kind.OTHER_PHYSICAL,
            LensEnumerationPolicy.kindOf(
                R5LensRoute.DirectExposed("0"), R5PhysicalVerdict.DIFFERENT_PHYSICAL
            )
        )
        val stops = listOf(
            R5Stop("zoom:0:2.0", 2.0f, "2.0×", R5LensRoute.LogicalZoom("0", 2.0f, null), null)
        )
        val out = LensEnumerationPolicy.stops(stops, mapOf("zoom:0:2.0" to R5PhysicalVerdict.SYSTEM_SELECTED))
        assertEquals(LensEnumerationPolicy.Kind.SYSTEM_SELECTED, out[0].kind)
        assertTrue(out[0].description.contains("系統選取"))
        assertFalse(out[0].description.contains("光學切換"))
    }

    @Test
    fun unboundDirectExposedStopStaysSelectable() {
        // codex finding 5107331157：未綁定的 DirectExposed verdict=UNAVAILABLE
        // 只是未綁定，不是不可用；仍可點選切換。
        val stops = listOf(
            R5Stop("direct:0", null, "1.0×", R5LensRoute.DirectExposed("0"), "0"),
            R5Stop("u", null, "鏡頭不可用", R5LensRoute.Unavailable("NO_LENS"), null)
        )
        val out = LensEnumerationPolicy.stops(
            stops,
            mapOf("direct:0" to R5PhysicalVerdict.UNAVAILABLE, "u" to R5PhysicalVerdict.UNAVAILABLE)
        )
        assertTrue(out[0].enabled)
        assertFalse(out[0].confirmed)
        assertTrue(out[0].description.contains("未綁定"))
        assertFalse(out[1].enabled)
    }

    @Test
    fun stopsCarryOpticalOrDigitalDescriptionFromRuntimeVerdict() {
        val stops = listOf(
            R5Stop("direct:0", null, "1.0×", R5LensRoute.DirectExposed("0"), "0"),
            R5Stop("logical:0:2", 2.0f, "2.0×", R5LensRoute.LogicalZoom("0", 2.0f, "2"), "2"),
            R5Stop("zoom:0:3.7", 3.7f, "3.7×", R5LensRoute.DigitalCrop("0", 3.7f), null)
        )
        val verdicts = mapOf(
            "direct:0" to R5PhysicalVerdict.CONFIRMED_PHYSICAL,
            "logical:0:2" to R5PhysicalVerdict.CONFIRMED_PHYSICAL,
            "zoom:0:3.7" to R5PhysicalVerdict.DIGITAL_CROP
        )
        val out = LensEnumerationPolicy.stops(stops, verdicts)
        assertEquals(3, out.size)
        assertEquals(LensEnumerationPolicy.Kind.OPTICAL_SWITCH, out[0].kind)
        assertEquals(LensEnumerationPolicy.Kind.OPTICAL_SWITCH, out[1].kind)
        assertEquals(LensEnumerationPolicy.Kind.DIGITAL_CROP, out[2].kind)
        assertTrue(out[0].description.contains("光學切換"))
        assertTrue(out[2].description.contains("數位裁切"))
        assertTrue(out.all { it.enabled })
        assertTrue(out[0].confirmed)
        assertTrue(out[2].confirmed)
    }

    @Test
    fun unavailableStopIsDisabledAndNotConfirmed() {
        val stops = listOf(
            R5Stop("u", null, "鏡頭不可用", R5LensRoute.Unavailable("NO_LENS"), null)
        )
        val out = LensEnumerationPolicy.stops(stops, mapOf("u" to R5PhysicalVerdict.UNAVAILABLE))
        assertFalse(out[0].enabled)
        assertFalse(out[0].confirmed)
        assertEquals(LensEnumerationPolicy.Kind.UNAVAILABLE, out[0].kind)
    }

    @Test
    fun zoomRangeTextIsHonestWhenRangeInvalid() {
        assertEquals("沒有連續變焦範圍", LensEnumerationPolicy.zoomRangeText(1f, 1f))
        assertEquals("沒有連續變焦範圍", LensEnumerationPolicy.zoomRangeText(0f, 5f))
        assertEquals("沒有連續變焦範圍", LensEnumerationPolicy.zoomRangeText(5f, 1f))
        assertEquals("0.6×–5.0×", LensEnumerationPolicy.zoomRangeText(0.6f, 5.0f))
    }

    @Test
    fun zoomStatusSeparatesRequestedFromConfirmed() {
        val pending = LensEnumerationPolicy.zoomStatusText(2.0f, 1.0f, "PENDING", 0.6f, 5.0f)
        assertTrue(pending.contains("1.0×"))
        assertTrue(pending.contains("套用中"))
        assertTrue(pending.contains("要求 2.0×"))
        val confirmed = LensEnumerationPolicy.zoomStatusText(2.0f, 2.0f, "CONFIRMED", 0.6f, 5.0f)
        assertTrue(confirmed.contains("2.0×"))
        assertFalse(confirmed.contains("要求"))
    }

    @Test
    fun stopsOutsideRealRangeAreDetected() {
        val inside = listOf(
            LensEnumerationPolicy.Stop("a", "1.0×", LensEnumerationPolicy.Kind.OPTICAL_SWITCH, 1.0f, true, true, false, "")
        )
        assertTrue(LensEnumerationPolicy.allWithinRange(inside, 0.6f, 5.0f))
        val outside = inside + LensEnumerationPolicy.Stop(
            "b", "3.7×", LensEnumerationPolicy.Kind.DIGITAL_CROP, 3.7f, true, false, false, ""
        )
        assertFalse(LensEnumerationPolicy.allWithinRange(outside, 0.6f, 3.0f))
    }

    // ── ExposureControlPolicy ─────────────────────────────────────────
    @Test
    fun evUnavailableIsExplicit() {
        val unavailable = EvState(lowerIndex = 0, upperIndex = 0)
        assertEquals("曝光補償：本鏡頭不支援（AE 自動）", ExposureControlPolicy.evLabel(unavailable))
        assertTrue(ExposureControlPolicy.evCapability(unavailable).contains("不可用"))
    }

    @Test
    fun evLabelShowsConfirmedAndRequestedSeparately() {
        val pending = EvState(
            requestedIndex = 6, confirmedIndex = 0, step = 1f / 3f,
            lowerIndex = -6, upperIndex = 6, status = ControlStatus.PENDING
        )
        val label = ExposureControlPolicy.evLabel(pending)
        assertTrue(label.contains("0.0 EV"))
        assertTrue(label.contains("套用中"))
        assertTrue(label.contains("要求 +2.0 EV"))
        assertTrue(label.contains("-2.0…+2.0 EV"))
    }

    @Test
    fun exposureLinesWithoutCapabilitiesSaySo() {
        val lines = ExposureControlPolicy.exposureLines(ManualControlState())
        assertEquals(listOf("ISO／快門：尚未讀到鏡頭能力"), lines)
    }

    @Test
    fun exposureLinesIncludeRequestedAndConfirmedAndMessage() {
        val manual = ManualControlState(
            exposure = com.spektrashoot.app.ui.state.ManualExposureUi(
                requestedIso = 400,
                confirmedIso = 800,
                requestedExposureTimeNs = 1_000_000L,
                confirmedExposureTimeNs = 2_000_000L,
                status = ControlStatus.CONFIRMED,
                message = "夾到上限"
            )
        )
        val lines = ExposureControlPolicy.exposureLines(manual)
        assertTrue(lines.any { it.contains("要求：ISO 400") })
        assertTrue(lines.any { it.contains("確認：ISO 800") })
        assertTrue(lines.any { it.contains("限制：夾到上限") })
    }

    @Test
    fun torchAndFaceShutterNeverClaimWhatIsNotThere() {
        assertEquals("補光：本鏡頭無補光燈", ExposureControlPolicy.torchLine(hasFlash = false, torchOn = false))
        assertEquals("補光：已開啟（持續光源）", ExposureControlPolicy.torchLine(hasFlash = true, torchOn = true))
        assertEquals("補光：可用（關閉中）", ExposureControlPolicy.torchLine(hasFlash = true, torchOn = false))
        assertEquals("補光：本機未提供補光控制介面", ExposureControlPolicy.torchLine(true, false, supported = false))
        assertTrue(ExposureControlPolicy.faceShutterLine(supported = false).contains("不支援"))
    }

    @Test
    fun manualOverrideNoteOnlyWhenExposureIsTakenOver() {
        assertNull(ExposureControlPolicy.manualOverrideNote(false))
        assertNotNull(ExposureControlPolicy.manualOverrideNote(true))
    }

    // ── EngineChoicePolicy ────────────────────────────────────────────
    @Test
    fun fullEngineIsSelectableOnlyWhenVulkanIsAvailable() {
        val noVulkan = EngineChoicePolicy.choices(EngineType.FAST, false, "no device")
        val full = noVulkan.first { it.engine == EngineType.SPECTRAL }
        assertFalse(full.enabled)
        assertTrue(full.reason!!.contains("FULL 不可用"))
        assertTrue(noVulkan.first { it.engine == EngineType.FAST }.enabled)

        val withVulkan = EngineChoicePolicy.choices(EngineType.FAST, true, null)
        assertTrue(withVulkan.first { it.engine == EngineType.SPECTRAL }.enabled)
        assertNull(withVulkan.first { it.engine == EngineType.SPECTRAL }.reason)
    }

    @Test
    fun fullEngineReasonFallsBackWhenInitErrorMissing() {
        val full = EngineChoicePolicy.choices(EngineType.FAST, false, null)
            .first { it.engine == EngineType.SPECTRAL }
        assertTrue(full.reason!!.contains("Vulkan"))
    }

    @Test
    fun engineChipIsSelectNotToggle() {
        // codex finding 5107331148：點已選中的 chip 不再反轉；停用項不可觸發。
        val fast = EngineChoicePolicy.choices(EngineType.FAST, true, null)
            .first { it.engine == EngineType.FAST }
        val full = EngineChoicePolicy.choices(EngineType.FAST, true, null)
            .first { it.engine == EngineType.SPECTRAL }
        assertFalse(EngineChoicePolicy.shouldToggle(EngineType.FAST, fast))
        assertTrue(EngineChoicePolicy.shouldToggle(EngineType.FAST, full))
        assertFalse(EngineChoicePolicy.shouldToggle(EngineType.SPECTRAL, full))
        assertTrue(EngineChoicePolicy.shouldToggle(EngineType.SPECTRAL, fast))

        val noVulkan = EngineChoicePolicy.choices(EngineType.FAST, false, "no device")
        val blockedFull = noVulkan.first { it.engine == EngineType.SPECTRAL }
        assertFalse(EngineChoicePolicy.shouldToggle(EngineType.FAST, blockedFull))
    }

    // ── CameraFeedbackPolicy：几何未确认不遮全画面 + 禁拍 ─────────────────
    @Test
    fun geometryBannerIsNullWhenGeometryReady() {
        assertNull(CameraFeedbackPolicy.geometryBannerText(true, null, null))
    }

    @Test
    fun geometryBannerShowsThinHintWhenNotReadyAndNoMaskIsUsed() {
        val text = CameraFeedbackPolicy.geometryBannerText(false, null, null)
        assertNotNull(text)
        assertTrue(text!!.contains("幾何確認中"))
    }

    @Test
    fun geometryBannerPrefersBindErrorOverPendingGeometry() {
        val text = CameraFeedbackPolicy.geometryBannerText(false, "BIND_FAIL", null)
        assertTrue(text!!.contains("相機尚未就緒"))
        assertFalse(text.contains("\n"))
    }

    @Test
    fun shootBlockedWhenGeometryNotConfirmedEvenIfCameraReady() {
        assertNotNull(CameraFeedbackPolicy.shootBlockReason(true, false))
        assertTrue(CameraFeedbackPolicy.shootBlockReason(true, false)!!.contains("幾何未確認"))
        assertFalse(CameraFeedbackPolicy.shootEnabled(true, false))
    }

    @Test
    fun shootBlockedWhenCameraNotReady() {
        assertEquals("相機尚未就緒／重試", CameraFeedbackPolicy.shootBlockReason(false, true))
        assertFalse(CameraFeedbackPolicy.shootEnabled(false, true))
    }

    @Test
    fun shootEnabledOnlyWhenBothCameraAndGeometryReady() {
        assertTrue(CameraFeedbackPolicy.shootEnabled(true, true))
        assertNull(CameraFeedbackPolicy.shootBlockReason(true, true))
    }
}
