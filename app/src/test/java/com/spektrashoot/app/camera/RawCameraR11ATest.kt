package com.spektrashoot.app.camera

import com.spektrashoot.app.ui.state.ControlStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * R11 A：相機 runtime / RAW 的 focused JVM 驗收。
 *
 * 證據分級：
 *  - 本檔全部是 SYNTHETIC（純 Kotlin 事實/狀態機 + 原始碼契約），
 *    沒有 emulator 或 physical device 執行。
 *  - 需要 Camera2 HAL 的項目（實際 DNG 寫入、HAL CaptureResult）維持
 *    DEVICE_PENDING；程式碼中不得把它們冒充成已驗證。
 *  - PreviewEvidencePolicy 的 STREAM_ONLY 不是可見像素證據。
 */
class RawCameraR11ATest {

    private fun source(name: String): String {
        val candidates = listOf(
            "app/src/main/java/com/spektrashoot/app/camera/$name",
            "src/main/java/com/spektrashoot/app/camera/$name"
        )
        return File(candidates.first { File(it).isFile }).readText()
    }

    private fun facts(
        cameraId: String,
        facing: Int? = 1,
        logical: Boolean = false,
        physical: List<String> = emptyList(),
        hasRaw: Boolean = true,
        rawSizes: List<RawSize> = listOf(RawSize(4000, 3000), RawSize(2000, 1500)),
        hasJpeg: Boolean = true,
        zoomRangeSupported: Boolean = false,
        zoomMin: Float? = null,
        zoomMax: Float? = null,
        maxDigitalZoom: Float? = null,
        arrayLeft: Int = 0,
        arrayTop: Int = 0,
        arrayW: Int? = 4000,
        arrayH: Int? = 3000,
        evLower: Int? = -12,
        evUpper: Int? = 12,
        evStep: Float? = 0.5f,
        aeOff: Boolean = true,
        iso: IntRange? = 100..3200,
        exp: LongRange? = 1_000_000L..1_000_000_000L,
        flash: Boolean = true
    ): RawDngCameraFacts = RawDngCameraFacts(
        cameraId = cameraId,
        lensFacing = facing,
        isLogical = logical,
        physicalCameraIds = physical,
        hasRawCapability = hasRaw,
        rawSizes = rawSizes,
        hasJpegSizes = hasJpeg,
        sensorOrientation = 90,
        zoomMinRatio = zoomMin,
        zoomMaxRatio = zoomMax,
        zoomRatioKeySupported = zoomRangeSupported,
        maxDigitalZoom = maxDigitalZoom,
        activeArrayLeft = arrayLeft,
        activeArrayTop = arrayTop,
        activeArrayWidth = arrayW,
        activeArrayHeight = arrayH,
        evLower = evLower,
        evUpper = evUpper,
        evStep = evStep,
        aeModeOffSupported = aeOff,
        isoRange = iso,
        exposureTimeRangeNs = exp,
        hasFlash = flash,
        diagnostic = "synthetic(camera=$cameraId)"
    )

    private fun manualCaps(cameraId: String): ManualCameraCapabilities =
        ManualCameraCapabilities(
            cameraId = cameraId,
            isLogical = false,
            physicalCameraIds = emptyList(),
            supportsManualSensor = true,
            isoRange = 100..3200,
            exposureTimeRangeNs = 1_000_000L..1_000_000_000L,
            maxFrameDurationNs = 1_000_000_000L,
            minFocusDistanceDiopters = 5f,
            afAvailableModes = setOf(0, 1, 4),
            aeAvailableModes = setOf(0, 1),
            diagnostic = "synthetic-manual"
        )

    // ---------------------------------------------------------------
    // 1. 鏡頭身分一致性 / 多鏡頭 RAW / 不默換鏡
    // ---------------------------------------------------------------

    @Test
    fun sameFacingFirstLensNoRawSelectedLensHasRaw_probesSelectedCameraId() {
        val first = facts(cameraId = "0", facing = 1, hasRaw = false, rawSizes = emptyList())
        val selected = facts(
            cameraId = "2", facing = 1, hasRaw = true,
            rawSizes = listOf(RawSize(2000, 1500), RawSize(4000, 3000))
        )
        val firstCaps = RawCaptureCapabilities.probe(first)
        val selectedCaps = RawCaptureCapabilities.probe(selected)

        assertFalse(firstCaps.supportsRawSensor)
        assertEquals("0", firstCaps.cameraId)
        assertTrue(firstCaps.diagnostic.contains("RAW_SENSOR_NOT_DECLARED"))
        assertNull(firstCaps.largestRawSize)

        assertTrue(selectedCaps.supportsRawSensor)
        assertEquals("2", selectedCaps.cameraId)
        assertEquals("2", selectedCaps.physicalCameraId)
        assertEquals(4000, selectedCaps.largestRawSize?.width)
        assertEquals(3000, selectedCaps.largestRawSize?.height)
        assertEquals(CaptureMode.RAW_PLUS_JPEG, selectedCaps.resolveMode(true, true))
    }

    @Test
    fun reverseCombinationSelectedLensNoRaw_doesNotInheritFirstLensRaw() {
        val first = facts(cameraId = "0", facing = 1, hasRaw = true)
        val selected = facts(cameraId = "3", facing = 1, hasRaw = false, rawSizes = emptyList())

        val firstCaps = RawCaptureCapabilities.probe(first)
        val selectedCaps = RawCaptureCapabilities.probe(selected)

        assertTrue(firstCaps.supportsRawSensor)
        assertEquals("0", firstCaps.cameraId)
        assertFalse(selectedCaps.supportsRawSensor)
        assertEquals("3", selectedCaps.cameraId)
        assertTrue(selectedCaps.rawSizes.isEmpty())
        assertEquals(CaptureMode.JPEG_ONLY, selectedCaps.resolveMode(true, true))
        assertTrue(selectedCaps.diagnostic.contains("camera=3"))
    }

    @Test
    fun rawDeclaredButNoRawSize_isExplicitUnavailable_neverBorrowedFromAnotherLens() {
        val selected = facts(cameraId = "4", facing = 1, hasRaw = true, rawSizes = emptyList())
        val caps = RawCaptureCapabilities.probe(selected)
        assertFalse(caps.supportsRawSensor)
        assertEquals("4", caps.cameraId)
        assertTrue(caps.diagnostic.contains("RAW_SENSOR_SIZE_UNAVAILABLE(camera=4"))
        assertEquals(CaptureMode.JPEG_ONLY, caps.resolveMode(true, true))
    }

    @Test
    fun logicalMultiCamera_reportsObservableCapabilityOfLogicalId_only() {
        val logical = facts(
            cameraId = "0", facing = 1, logical = true,
            physical = listOf("2", "3"),
            hasRaw = true, rawSizes = listOf(RawSize(4080, 3072)),
            zoomRangeSupported = true, zoomMin = 1f, zoomMax = 10f
        )
        val caps = RawCaptureCapabilities.probe(logical)
        assertTrue(caps.supportsRawSensor)
        assertEquals("0", caps.cameraId)
        assertTrue(caps.isLogical)
        // 不保證實體感測器身分；physicalCameraId 不冒充。
        assertNull(caps.physicalCameraId)
        assertTrue(caps.diagnostic.contains("logical=true"))

        // logical zoom 回報的是這個 ID 的可觀測範圍（1..10），不跨 physical ID 拼湊。
        val plan = RawDngControlPolicy.plan(
            logical, RawDngControlRequest(zoomRatio = 10f), manualPlan = null
        )
        assertNull(plan.failure)
        assertEquals(10f, plan.zoom?.actualRatio)
        assertEquals(RawDngControlPolicy.ZoomBackend.CONTROL_ZOOM_RATIO, plan.zoom?.backend)
    }

    @Test
    fun dngCaptureSession_requiresExactCameraIdAndHasNoSilentLensSwapFallback() {
        val src = source("DngCaptureSession.kt")
        // 指定鏡頭不存在 / 沒有 RAW / 沒有 RAW 尺寸都要明示失敗。
        assertTrue(src.contains("CAMERA_ID_REQUIRED"))
        assertTrue(src.contains("CAMERA_NOT_FOUND(camera=\$cameraId)"))
        assertTrue(src.contains("RAW_SENSOR_UNSUPPORTED_FOR_CAMERA(camera=\$cameraId)"))
        assertTrue(src.contains("RAW_SENSOR_SIZE_UNAVAILABLE(camera=\$cameraId)"))
        assertTrue(src.contains("不默換鏡頭"))
        // 舊的靜默換鏡 fallback 必須不存在。
        assertFalse(src.contains("ids.firstOrNull { hasRawStream(it) }"))
        assertFalse(src.contains("firstOrNull { cameraId ->"))
        assertFalse(src.contains("hasRawStream(it)"))
        // 擷取時 openCamera 用的是 exact cameraId，不是改查其他 ID。
        assertTrue(src.contains("manager.openCamera(cameraId"))
        assertTrue(src.contains("RawCameraControlReader.read(cameraId, chars)"))
    }

    @Test
    fun cameraManager_probesRawByActualCameraIdAndPassesControlsToDngSession() {
        val src = source("CameraManager.kt")
        // probeRawCapabilities 以 targetId（bound/selected/active）探測，不用 facing。
        assertTrue(src.contains("RawCaptureCapabilities.probe(context, targetId)"))
        // captureRawDng 以 actual bound camera ID 探測與擷取。
        assertTrue(src.contains("RawCaptureCapabilities.probe(context, cameraId)"))
        assertTrue(src.contains("val cameraId = preferredId?.takeIf { it.isNotBlank() }"))
        assertTrue(src.contains("RAW_CAMERA_ID_UNRESOLVED"))
        assertTrue(src.contains("DngCaptureSession(context).capture("))
        assertTrue(src.contains("controlRequest = controlRequest"))
        assertTrue(src.contains("val captureEpoch = bindEpoch"))
        assertTrue(src.contains("dngControlState.applyReadback(captureEpoch"))
        assertTrue(src.contains("dngControlState.applyCaptureFailure(captureEpoch"))
        // 舊的 facing 探測不得殘留。
        assertFalse(src.contains("RawCaptureCapabilities.probe(context, facing)"))
        assertFalse(src.contains("rawProbedFacing"))
        // 不再用 facing 第一顆來 fallback manual capabilities。
        assertFalse(src.contains("firstOrNull { it == facing }"))
    }

    // ---------------------------------------------------------------
    // 2. zoom / crop 範圍 1x→max 與 CaptureResult 回讀
    // ---------------------------------------------------------------

    @Test
    fun zoomRatioRangeFrom1xToMax_plansAndVerifiesCaptureResultReadback() {
        val f = facts(
            cameraId = "2", zoomRangeSupported = true, zoomMin = 1f, zoomMax = 8f,
            maxDigitalZoom = 8f
        )
        val atMin = RawDngControlPolicy.plan(f, RawDngControlRequest(zoomRatio = 1f), null)
        assertNull(atMin.failure)
        assertEquals(1f, atMin.zoom?.actualRatio)
        assertFalse(atMin.zoom?.clamped == true)
        assertEquals(RawDngControlPolicy.ZoomBackend.CONTROL_ZOOM_RATIO, atMin.zoom?.backend)

        val atMax = RawDngControlPolicy.plan(f, RawDngControlRequest(zoomRatio = 8f), null)
        assertNull(atMax.failure)
        assertEquals(8f, atMax.zoom?.actualRatio)
        val ok = RawDngControlPolicy.verify(
            atMax,
            RawDngControlPolicy.Observed(zoomRatio = 8f, evIndex = null, aeMode = 1),
            null
        )
        assertEquals(RawDngControlPolicy.ControlState.CONFIRMED, ok.zoom.state)
        assertNull(ok.failure)
        val summary = RawDngControlPolicy.summarize(atMax, ok)
        assertTrue(summary.contains("zoom=8.0[CONTROL_ZOOM_RATIO,CONFIRMED]"))

        val over = RawDngControlPolicy.plan(f, RawDngControlRequest(zoomRatio = 20f), null)
        assertNull(over.failure)
        assertEquals(8f, over.zoom?.actualRatio)
        assertTrue(over.zoom?.clamped == true)
        assertEquals(8f, over.zoom?.rangeMax)

        val diverged = RawDngControlPolicy.verify(
            atMax,
            RawDngControlPolicy.Observed(zoomRatio = 4f, aeMode = 1),
            null
        )
        assertEquals(RawDngControlPolicy.ControlState.READBACK_DIVERGED, diverged.zoom.state)
        assertTrue(diverged.failure?.contains(RawDngControlPolicy.ZOOM_READBACK_DIVERGED) == true)

        val missing = RawDngControlPolicy.verify(
            atMax, RawDngControlPolicy.Observed(zoomRatio = null, aeMode = 1), null
        )
        assertEquals(RawDngControlPolicy.ControlState.READBACK_MISSING, missing.zoom.state)
        assertTrue(missing.failure?.contains(RawDngControlPolicy.ZOOM_READBACK_MISSING) == true)
    }

    @Test
    fun cropRegionFallbackZoom_plansCenteredCropAndVerifiesReadback() {
        val f = facts(
            cameraId = "2", zoomRangeSupported = false, maxDigitalZoom = 4f,
            arrayLeft = 0, arrayTop = 0, arrayW = 4000, arrayH = 3000
        )
        val plan = RawDngControlPolicy.plan(f, RawDngControlRequest(zoomRatio = 2f), null)
        assertNull(plan.failure)
        assertEquals(RawDngControlPolicy.ZoomBackend.CROP_REGION, plan.zoom?.backend)
        assertEquals(2f, plan.zoom?.actualRatio)
        assertEquals(RawCropRect(1000, 750, 3000, 2250), plan.zoom?.crop)

        val matched = RawDngControlPolicy.verify(
            plan,
            RawDngControlPolicy.Observed(cropRect = RawCropRect(1000, 750, 3000, 2250), aeMode = 1),
            null
        )
        assertEquals(RawDngControlPolicy.ControlState.CONFIRMED, matched.zoom.state)
        assertNull(matched.failure)

        val offByTwo = RawDngControlPolicy.verify(
            plan,
            RawDngControlPolicy.Observed(cropRect = RawCropRect(1002, 750, 3002, 2250), aeMode = 1),
            null
        )
        assertEquals(RawDngControlPolicy.ControlState.READBACK_DIVERGED, offByTwo.zoom.state)
        assertTrue(offByTwo.failure?.contains(RawDngControlPolicy.ZOOM_READBACK_DIVERGED) == true)

        val missing = RawDngControlPolicy.verify(
            plan, RawDngControlPolicy.Observed(cropRect = null, aeMode = 1), null
        )
        assertEquals(RawDngControlPolicy.ControlState.READBACK_MISSING, missing.zoom.state)

        val clamped = RawDngControlPolicy.plan(f, RawDngControlRequest(zoomRatio = 8f), null)
        assertEquals(4f, clamped.zoom?.actualRatio)
        assertTrue(clamped.zoom?.clamped == true)
        assertEquals(RawCropRect(1500, 1125, 2500, 1875), clamped.zoom?.crop)
    }

    @Test
    fun zoomWithoutSupportedRangeOrCrop_isExplicitUnsupportedOrInvalid() {
        val noZoom = facts(
            cameraId = "2", zoomRangeSupported = false, maxDigitalZoom = null,
            arrayW = null, arrayH = null
        )
        val unsupported = RawDngControlPolicy.plan(
            noZoom, RawDngControlRequest(zoomRatio = 2f), null
        )
        assertTrue(unsupported.failure?.startsWith(RawDngControlPolicy.ZOOM_UNSUPPORTED) == true)
        assertNull(unsupported.zoom)

        val withRange = facts(cameraId = "2", zoomRangeSupported = true, zoomMin = 1f, zoomMax = 4f)
        val invalid = RawDngControlPolicy.plan(
            withRange, RawDngControlRequest(zoomRatio = 0f), null
        )
        assertTrue(invalid.failure?.startsWith(RawDngControlPolicy.ZOOM_INVALID_REQUEST) == true)
    }

    // ---------------------------------------------------------------
    // 3. EV 範圍 / 回讀 / 失敗 / AE_OFF 互斥
    // ---------------------------------------------------------------

    @Test
    fun evCompensationWithinRange_plansQuantizesAndVerifiesReadback() {
        val f = facts(cameraId = "1", evLower = -12, evUpper = 12, evStep = 0.5f)
        val plan = RawDngControlPolicy.plan(
            f, RawDngControlRequest(evOffsetEv = 1.5f), null
        )
        assertNull(plan.failure)
        assertEquals(3, plan.ev?.index)
        assertEquals(1.5f, plan.ev?.appliedEv)
        assertFalse(plan.ev?.clamped == true)
        assertFalse(plan.ev?.quantized == true)

        val ok = RawDngControlPolicy.verify(
            plan, RawDngControlPolicy.Observed(evIndex = 3, aeMode = 1), null
        )
        assertEquals(RawDngControlPolicy.ControlState.CONFIRMED, ok.ev.state)
        assertNull(ok.failure)

        val clamped = RawDngControlPolicy.plan(
            f, RawDngControlRequest(evOffsetEv = 100f), null
        )
        assertEquals(12, clamped.ev?.index)
        assertEquals(6f, clamped.ev?.appliedEv)
        assertTrue(clamped.ev?.clamped == true)

        val diverged = RawDngControlPolicy.verify(
            plan, RawDngControlPolicy.Observed(evIndex = 2, aeMode = 1), null
        )
        assertEquals(RawDngControlPolicy.ControlState.READBACK_DIVERGED, diverged.ev.state)
        assertTrue(diverged.failure?.contains(RawDngControlPolicy.EV_READBACK_DIVERGED) == true)

        val missing = RawDngControlPolicy.verify(
            plan, RawDngControlPolicy.Observed(evIndex = null, aeMode = 1), null
        )
        assertEquals(RawDngControlPolicy.ControlState.READBACK_MISSING, missing.ev.state)
        assertTrue(missing.failure?.contains(RawDngControlPolicy.EV_READBACK_MISSING) == true)

        // CaptureResult 回報 AE_MODE=OFF 卻聲稱套用 EV → 明示衝突，不算 CONFIRMED。
        val conflict = RawDngControlPolicy.verify(
            plan, RawDngControlPolicy.Observed(evIndex = 3, aeMode = 0), null
        )
        assertEquals(RawDngControlPolicy.ControlState.REJECTED, conflict.ev.state)
        assertTrue(conflict.failure?.contains(RawDngControlPolicy.EV_AE_OFF_CONFLICT) == true)
    }

    @Test
    fun evUnsupportedOrInvalid_isExplicitFailure() {
        val noEv = facts(cameraId = "1", evLower = null, evUpper = null, evStep = null)
        val unsupported = RawDngControlPolicy.plan(
            noEv, RawDngControlRequest(evOffsetEv = 1f), null
        )
        assertTrue(unsupported.failure?.startsWith(RawDngControlPolicy.EV_UNSUPPORTED) == true)
        assertNull(unsupported.ev)

        val f = facts(cameraId = "1", evLower = -12, evUpper = 12, evStep = 0.5f)
        val outOfRange = RawDngControlPolicy.plan(
            f, RawDngControlRequest(evIndex = 99), null
        )
        assertTrue(outOfRange.failure?.startsWith(RawDngControlPolicy.EV_INDEX_OUT_OF_RANGE) == true)

        val invalid = RawDngControlPolicy.plan(
            f, RawDngControlRequest(evOffsetEv = Float.NaN), null
        )
        assertTrue(invalid.failure?.startsWith(RawDngControlPolicy.EV_INVALID_REQUEST) == true)
    }

    @Test
    fun aeOffManualExposureAndEvAreMutuallyExclusive() {
        val caps = manualCaps("2")
        val manualPlan = ManualCapturePlanner.plan(
            caps,
            ManualCaptureRequest(iso = 800, exposureTimeNs = 100_000_000L),
            requestedFrameDurationNs = null
        )
        assertTrue(manualPlan.useManualExposure)
        assertEquals(800, manualPlan.iso)
        assertEquals(100_000_000L, manualPlan.exposureTimeNs)

        val f = facts(cameraId = "2", zoomRangeSupported = true, zoomMin = 1f, zoomMax = 8f)
        val plan = RawDngControlPolicy.plan(
            f,
            RawDngControlRequest(zoomRatio = 2f, evOffsetEv = 1f),
            manualPlan
        )
        assertNotNull(plan.failure)
        assertTrue(plan.failure?.contains(RawDngControlPolicy.EV_BLOCKED_BY_AE_OFF) == true)
        assertNull(plan.ev)
        assertNull(plan.zoom)

        val state = RawDngControlState()
        state.bind(7L, "2", f)
        assertTrue(state.requestZoom(2f).accepted)
        val evResult = state.requestEv(1f, manualExposureActive = true)
        assertFalse(evResult.accepted)
        assertEquals(RawDngControlPolicy.EV_BLOCKED_BY_AE_OFF, evResult.reason)
        assertNull(state.plannedEv)
        assertEquals(ControlStatus.UNSUPPORTED, state.evStatus)
        assertNull(state.currentRequest().evIndex)
        // zoom 仍保留待拍攝回讀，不因 EV 被阻擋而被假裝 confirmed。
        assertEquals(ControlStatus.PENDING, state.zoomStatus)
        assertNull(state.confirmedZoomRatio)
    }

    // ---------------------------------------------------------------
    // 4. ISO / 快門 / torch 請求、回讀、失敗
    // ---------------------------------------------------------------

    @Test
    fun manualIsoAndShutter_verifiedFromCaptureResultAndFailuresAreExplicit() {
        val caps = manualCaps("2")
        val plan = ManualCapturePlanner.plan(
            caps,
            ManualCaptureRequest(iso = 800, exposureTimeNs = 100_000_000L),
            requestedFrameDurationNs = null
        )
        val confirmed = ManualCaptureResultVerifier.verify(
            plan,
            ManualCaptureResultVerifier.Observed(
                aeMode = 0, iso = 800, exposureTimeNs = 100_000_000L,
                afMode = null, focusDiopters = null
            )
        )
        assertTrue(confirmed is ManualCaptureResultVerifier.Verdict.Confirmed)

        val isoDiverged = ManualCaptureResultVerifier.verify(
            plan,
            ManualCaptureResultVerifier.Observed(
                aeMode = 0, iso = 400, exposureTimeNs = 100_000_000L,
                afMode = null, focusDiopters = null
            )
        )
        assertTrue(isoDiverged is ManualCaptureResultVerifier.Verdict.Diverged)
        assertTrue((isoDiverged as ManualCaptureResultVerifier.Verdict.Diverged)
            .details.contains("ISO_DIVERGED"))

        val aeNotOff = ManualCaptureResultVerifier.verify(
            plan,
            ManualCaptureResultVerifier.Observed(
                aeMode = 1, iso = 800, exposureTimeNs = 100_000_000L,
                afMode = null, focusDiopters = null
            )
        )
        assertTrue(aeNotOff is ManualCaptureResultVerifier.Verdict.Diverged)

        // 預覽/回讀狀態：AE_MODE 不是 OFF 時保持 PENDING，不冒充 CONFIRMED。
        var state = Camera2ControlPolicy.pendingExposure(
            iso = 800,
            exposureTimeNs = 100_000_000L,
            reason = Camera2ControlPolicy.PREVIEW_BUDGET_EXCEEDED
        )
        val pendingAeOn = Camera2ControlPolicy.applyExposureReadback(
            state, observedAeMode = 1, observedIso = 800,
            observedExposureTimeNs = 100_000_000L, divergences = 0
        )
        assertEquals(ControlStatus.PENDING, pendingAeOn.state.status)
        assertEquals(Camera2ControlPolicy.READBACK_PENDING, pendingAeOn.state.reason)

        val missing = Camera2ControlPolicy.applyExposureReadback(
            state, observedAeMode = 0, observedIso = null,
            observedExposureTimeNs = null, divergences = 0
        )
        assertEquals(ControlStatus.PENDING, missing.state.status)
        assertEquals(Camera2ControlPolicy.READBACK_MISSING, missing.state.reason)

        val confirmedState = Camera2ControlPolicy.applyExposureReadback(
            state, observedAeMode = 0, observedIso = 800,
            observedExposureTimeNs = 100_000_000L, divergences = 0
        )
        assertEquals(ControlStatus.CONFIRMED, confirmedState.state.status)
        assertEquals(800, confirmedState.state.confirmedIso)
        assertEquals(100_000_000L, confirmedState.state.confirmedExposureTimeNs)

        var divergences = 0
        repeat(Camera2ControlPolicy.DIVERGENCE_LIMIT) {
            val r = Camera2ControlPolicy.applyExposureReadback(
                state, observedAeMode = 0, observedIso = 400,
                observedExposureTimeNs = 100_000_000L, divergences = divergences
            )
            divergences = r.divergences
            state = r.state
        }
        assertEquals(ControlStatus.FAILED, state.status)
        assertEquals(Camera2ControlPolicy.READBACK_DIVERGED, state.reason)
    }

    @Test
    fun torchRequestReadbackDistinguishesRequestedPendingConfirmedAndFailure() {
        val pending = Camera2ControlPolicy.torchReadback(
            hasFlash = true, requestedOn = true, confirmedOn = false, inFlight = true
        )
        assertTrue(pending.requestedOn)
        assertFalse(pending.confirmedOn)
        assertEquals(ControlStatus.PENDING, pending.status)

        val mismatch = Camera2ControlPolicy.torchReadback(
            hasFlash = true, requestedOn = true, confirmedOn = false, inFlight = false
        )
        assertEquals(ControlStatus.PENDING, mismatch.status)

        val confirmed = Camera2ControlPolicy.torchReadback(
            hasFlash = true, requestedOn = true, confirmedOn = true, inFlight = false
        )
        assertEquals(ControlStatus.CONFIRMED, confirmed.status)
        assertTrue(confirmed.requestedOn && confirmed.confirmedOn)

        val off = Camera2ControlPolicy.torchReadback(
            hasFlash = true, requestedOn = false, confirmedOn = false
        )
        assertEquals(ControlStatus.IDLE, off.status)

        val failed = Camera2ControlPolicy.torchReadback(
            hasFlash = true, requestedOn = true, confirmedOn = false,
            inFlight = false, failed = true
        )
        assertEquals(ControlStatus.FAILED, failed.status)
        assertEquals(Camera2ControlPolicy.TORCH_FAILED, failed.reason)

        val noFlash = Camera2ControlPolicy.torchReadback(
            hasFlash = false, requestedOn = true, confirmedOn = false
        )
        assertEquals(ControlStatus.UNSUPPORTED, noFlash.status)
        assertEquals(Camera2ControlPolicy.TORCH_NO_FLASH, noFlash.reason)
        assertFalse(noFlash.requestedOn)
    }

    // ---------------------------------------------------------------
    // 5. rebind epoch：舊回讀必須丟棄
    // ---------------------------------------------------------------

    @Test
    fun staleRebindEpochReadbacksAreDiscardedWithoutChangingState() {
        val f2 = facts(cameraId = "2", zoomRangeSupported = true, zoomMin = 1f, zoomMax = 8f)
        val f3 = facts(cameraId = "3", zoomRangeSupported = true, zoomMin = 1f, zoomMax = 4f)
        val state = RawDngControlState()
        state.bind(7L, "2", f2)
        assertTrue(state.requestZoom(2f).accepted)
        assertTrue(state.requestEv(1f, manualExposureActive = false).accepted)
        assertEquals(2, state.currentRequest().evIndex)
        assertEquals(ControlStatus.PENDING, state.zoomStatus)
        assertEquals(ControlStatus.PENDING, state.evStatus)

        // 舊 epoch 的回讀（epoch=6）晚到：丟棄，不寫 confirmed。
        val stale = state.applyReadback(
            6L,
            RawDngControlPolicy.Observed(zoomRatio = 2f, evIndex = 2, aeMode = 1),
            null
        )
        assertTrue(stale is RawDngControlState.ReadbackOutcome.Stale)
        assertEquals(ControlStatus.PENDING, state.zoomStatus)
        assertEquals(ControlStatus.PENDING, state.evStatus)
        assertNull(state.confirmedZoomRatio)
        assertNull(state.confirmedEvIndex)
        assertNotNull(state.plannedZoom)
        assertNotNull(state.plannedEv)

        // 舊 epoch 的失敗也不得污染狀態。
        assertFalse(state.applyCaptureFailure(6L, "CAPTURE_TIMEOUT"))
        assertEquals(ControlStatus.PENDING, state.zoomStatus)
        assertEquals(ControlStatus.PENDING, state.evStatus)

        val fresh = state.applyReadback(
            7L,
            RawDngControlPolicy.Observed(zoomRatio = 2f, evIndex = 2, aeMode = 1),
            null
        )
        assertTrue(fresh is RawDngControlState.ReadbackOutcome.Evaluated)
        fresh as RawDngControlState.ReadbackOutcome.Evaluated
        assertNull(fresh.failureReason)
        assertEquals(2f, fresh.zoomConfirmed)
        assertEquals(2, fresh.evConfirmedIndex)
        assertEquals(ControlStatus.CONFIRMED, state.zoomStatus)
        assertEquals(ControlStatus.CONFIRMED, state.evStatus)
        assertEquals(2f, state.confirmedZoomRatio)
        assertEquals(2, state.confirmedEvIndex)

        // 切鏡（新 epoch + 新 cameraId）清空舊 confirmed；舊 epoch 回讀仍被丟棄。
        state.bind(8L, "3", f3)
        assertNull(state.confirmedZoomRatio)
        assertNull(state.plannedZoom)
        assertEquals(ControlStatus.IDLE, state.zoomStatus)
        val staleAfterSwitch = state.applyReadback(
            7L,
            RawDngControlPolicy.Observed(zoomRatio = 2f, evIndex = 2, aeMode = 1),
            null
        )
        assertTrue(staleAfterSwitch is RawDngControlState.ReadbackOutcome.Stale)
        assertNull(state.confirmedZoomRatio)
        assertEquals(ControlStatus.IDLE, state.zoomStatus)
    }

    @Test
    fun captureCallbackGateRejectsStaleEpochAndSerial() {
        assertTrue(Camera2ControlPolicy.acceptCallback(7L, 7L, 3L, 3L))
        assertFalse(Camera2ControlPolicy.acceptCallback(6L, 7L, 3L, 3L))
        assertFalse(Camera2ControlPolicy.acceptCallback(7L, 7L, 2L, 3L))
        assertFalse(Camera2ControlPolicy.acceptCallback(6L, 7L, 2L, 3L))
    }

    @Test
    fun captureFailureMarksPendingControlsFailedOnlyWithinEpoch() {
        val f = facts(cameraId = "2", zoomRangeSupported = true, zoomMin = 1f, zoomMax = 8f)
        val state = RawDngControlState()
        state.bind(5L, "2", f)
        assertTrue(state.requestZoom(2f).accepted)
        assertTrue(state.requestEv(1f, false).accepted)

        assertTrue(state.applyCaptureFailure(5L, "CAPTURE_TIMEOUT"))
        assertEquals(ControlStatus.FAILED, state.zoomStatus)
        assertEquals(ControlStatus.FAILED, state.evStatus)
        assertEquals("CAPTURE_TIMEOUT", state.zoomFailureReason)
        assertEquals("CAPTURE_TIMEOUT", state.evFailureReason)
        assertEquals("CAPTURE_TIMEOUT", state.lastReadbackFailure)
        assertNull(state.plannedZoom)
        assertNull(state.plannedEv)
        assertNull(state.confirmedZoomRatio)
        assertNull(state.confirmedEvIndex)
    }

    // ---------------------------------------------------------------
    // 6. native-only bind / 取景 fallback 不被破壞
    // ---------------------------------------------------------------

    @Test
    fun nativeOnlyBindAndPreviewFallbackPoliciesRemainIntact() {
        assertEquals(
            PreviewStagePolicy.Stage.NATIVE_ONLY,
            PreviewStagePolicy.from(hasAnalysis = false, hasGpu = false)
        )
        assertFalse(PreviewStagePolicy.includesAnalysis(PreviewStagePolicy.Stage.NATIVE_ONLY))
        assertFalse(PreviewStagePolicy.includesGpu(PreviewStagePolicy.Stage.NATIVE_ONLY))
        assertEquals(
            PreviewStagePolicy.Stage.WITH_ANALYSIS,
            PreviewStagePolicy.next(PreviewStagePolicy.Stage.NATIVE_ONLY)
        )
        assertEquals(PreviewStagePolicy.Stage.WITH_ANALYSIS, PreviewStagePolicy.afterGpuTimeout())
        assertEquals(
            PreviewStagePolicy.WatchdogAction.IGNORE,
            PreviewStagePolicy.watchdogAction(
                active = false, sameEffect = false, sameEpoch = true, pendingCaptures = 0
            )
        )
        assertEquals(
            PreviewStagePolicy.WatchdogAction.DEFER_REBIND,
            PreviewStagePolicy.watchdogAction(
                active = false, sameEffect = true, sameEpoch = true, pendingCaptures = 2
            )
        )
        assertEquals(
            PreviewStagePolicy.WatchdogAction.REBIND_NOW,
            PreviewStagePolicy.watchdogAction(
                active = false, sameEffect = true, sameEpoch = true, pendingCaptures = 0
            )
        )

        assertEquals(
            listOf(
                PreviewBindDegradationPolicy.Step.DROP_EFFECT,
                PreviewBindDegradationPolicy.Step.DROP_ANALYSIS
            ),
            PreviewBindDegradationPolicy.steps(hasEffect = true, hasAnalysis = true)
        )
        assertEquals(
            listOf(PreviewBindDegradationPolicy.Step.DROP_EFFECT),
            PreviewBindDegradationPolicy.steps(hasEffect = true, hasAnalysis = false)
        )
        assertEquals(
            listOf(PreviewBindDegradationPolicy.Step.DROP_ANALYSIS),
            PreviewBindDegradationPolicy.steps(hasEffect = false, hasAnalysis = true)
        )
        assertTrue(PreviewBindDegradationPolicy.steps(false, false).isEmpty())
        assertEquals(
            PreviewBindDegradationPolicy.REASON_GPU_PREVIEW_BIND_FAILED,
            PreviewBindDegradationPolicy.reasonFor(PreviewBindDegradationPolicy.Step.DROP_EFFECT)
        )
        assertEquals(
            PreviewBindDegradationPolicy.REASON_LIVE_PREVIEW_BIND_FAILED,
            PreviewBindDegradationPolicy.reasonFor(PreviewBindDegradationPolicy.Step.DROP_ANALYSIS)
        )

        // 原始碼仍保留 native-only 分層與降級呼叫，不由 R11 A 移除。
        val src = source("CameraManager.kt")
        assertTrue(src.contains("PreviewStagePolicy.Stage.NATIVE_ONLY"))
        assertTrue(src.contains("PreviewStagePolicy.includesAnalysis(requestedStage)"))
        assertTrue(src.contains("PreviewBindCandidatePolicy.candidates(wantsEffect, wantsAnalysis)"))
        assertTrue(src.contains("PreviewBindCandidatePolicy.Kind.STANDARD_JPEG"))
    }

    // ---------------------------------------------------------------
    // 7. 證據分級：STREAMING 不是像素證據；SYNTHETIC / EMULATOR / PHYSICAL
    // ---------------------------------------------------------------

    private enum class EvidenceSource { SYNTHETIC, EMULATOR, PHYSICAL, DEVICE_PENDING }

    /**
     * 本 JVM 測試套件沒有 instrumented / device runner，只能回報 SYNTHETIC。
     * 真實 HAL 的 DNG/zoom/EV/torch 行為必須保持 DEVICE_PENDING。
     */
    private fun classifyEvidence(hasInstrumentedRunner: Boolean, isEmulator: Boolean?): EvidenceSource =
        when {
            !hasInstrumentedRunner -> EvidenceSource.SYNTHETIC
            isEmulator == null -> EvidenceSource.DEVICE_PENDING
            isEmulator -> EvidenceSource.EMULATOR
            else -> EvidenceSource.PHYSICAL
        }

    @Test
    fun previewEvidenceDoesNotTreatStreamingEnumAsVisiblePixels() {
        val streamOnly = PreviewEvidencePolicy.evidence(
            streaming = true, analysisFrameSeen = false, gpuFrameSeen = false
        )
        assertEquals(PreviewEvidencePolicy.Evidence.STREAM_ONLY, streamOnly)
        assertFalse(PreviewEvidencePolicy.isFrameEvidence(streamOnly))
        assertTrue(PreviewEvidencePolicy.label(streamOnly).contains("僅串流狀態"))

        assertTrue(
            PreviewEvidencePolicy.captureUnblocked(
                streaming = true,
                hasImageCapture = true,
                hasCamera = true,
                previewGeometryConfirmed = true
            )
        )
        val analysis = PreviewEvidencePolicy.evidence(
            streaming = true, analysisFrameSeen = true, gpuFrameSeen = false
        )
        assertEquals(PreviewEvidencePolicy.Evidence.ANALYSIS_FRAME, analysis)
        assertTrue(PreviewEvidencePolicy.isFrameEvidence(analysis))
        val gpu = PreviewEvidencePolicy.evidence(
            streaming = true, analysisFrameSeen = false, gpuFrameSeen = true
        )
        assertEquals(PreviewEvidencePolicy.Evidence.GPU_FRAME, gpu)
        assertTrue(PreviewEvidencePolicy.isFrameEvidence(gpu))
        assertEquals(
            PreviewEvidencePolicy.Evidence.NONE,
            PreviewEvidencePolicy.evidence(false, false, false)
        )
    }

    @Test
    fun evidenceProvenanceDistinguishesSyntheticEmulatorPhysicalAndPending() {
        assertEquals(
            EvidenceSource.SYNTHETIC,
            classifyEvidence(hasInstrumentedRunner = false, isEmulator = null)
        )
        assertEquals(
            EvidenceSource.EMULATOR,
            classifyEvidence(hasInstrumentedRunner = true, isEmulator = true)
        )
        assertEquals(
            EvidenceSource.PHYSICAL,
            classifyEvidence(hasInstrumentedRunner = true, isEmulator = false)
        )
        assertEquals(
            EvidenceSource.DEVICE_PENDING,
            classifyEvidence(hasInstrumentedRunner = true, isEmulator = null)
        )
    }
}
