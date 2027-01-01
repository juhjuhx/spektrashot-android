package com.spektrashoot.app.camera

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** R5 / B3(i): CameraX 公開 RAW / RAW+JPEG 路由 + 雙回呼彙整器的純 JVM 測試。 */
class RawJpegRoutePolicyTest {

    private val raw = OutputFormatPolicy.OUTPUT_FORMAT_RAW
    private val rawJpeg = OutputFormatPolicy.OUTPUT_FORMAT_RAW_JPEG
    private val jpeg = OutputFormatPolicy.OUTPUT_FORMAT_JPEG
    private val ultra = OutputFormatPolicy.OUTPUT_FORMAT_JPEG_ULTRA_HDR

    private fun decide(
        mode: QualityMode,
        supportsRaw: Boolean = true,
        formats: Set<Int>? = setOf(jpeg, raw, rawJpeg),
        queryFailed: Boolean = formats == null
    ) = RawJpegRoutePolicy.decide(mode, supportsRaw, formats, queryFailed)

    // ── policy truth table ──

    @Test
    fun nonRawModesStayJpegAndDoNotTouchOutputFormat() {
        for (m in listOf(QualityMode.AUTO, QualityMode.MAX_QUALITY, QualityMode.MANUAL, QualityMode.ULTRA_HDR)) {
            val p = decide(m)
            assertEquals("mode=$m", RawJpegRoutePolicy.Route.JPEG_ONLY, p.route)
            assertNull(p.outputFormat)
            assertNull(p.downgradeReason)
            assertFalse(p.requestsRaw)
        }
    }

    @Test
    fun rawUsesCameraxRawWhenOutputFormatRawIsAdvertised() {
        val p = decide(QualityMode.RAW, formats = setOf(jpeg, raw))
        assertEquals(RawJpegRoutePolicy.Route.CAMERAX_RAW, p.route)
        assertEquals(raw, p.outputFormat)
        assertTrue(p.requestsRaw)
        assertFalse(p.requestsJpegCompanion)
        assertNull(p.downgradeReason)
        assertTrue(RawJpegRoutePolicy.isCameraXRaw(p))
        assertFalse(RawJpegRoutePolicy.requiresCamera2Dng(p))
    }

    @Test
    fun rawUsesRawJpegWhenOnlyRawJpegIsAdvertised() {
        val p = decide(QualityMode.RAW, formats = setOf(jpeg, rawJpeg))
        assertEquals(RawJpegRoutePolicy.Route.CAMERAX_RAW_JPEG, p.route)
        assertEquals(rawJpeg, p.outputFormat)
        assertTrue(p.requestsRaw)
        assertTrue(p.requestsJpegCompanion)
        assertEquals(RawJpegRoutePolicy.REASON_RAW_ONLY_MODE_USES_RAW_JPEG, p.downgradeReason)
    }

    @Test
    fun rawFallsBackToCamera2DngWhenCameraXDoesNotAdvertiseRaw() {
        val p = decide(QualityMode.RAW, formats = setOf(jpeg, ultra))
        assertEquals(RawJpegRoutePolicy.Route.CAMERA2_DNG_FALLBACK, p.route)
        assertNull(p.outputFormat)
        assertTrue(p.requestsRaw)
        assertEquals(RawJpegRoutePolicy.REASON_RAW_NOT_ADVERTISED, p.downgradeReason)
        assertTrue(RawJpegRoutePolicy.requiresCamera2Dng(p))
    }

    @Test
    fun rawFallsBackToCamera2DngWhenCapabilityQueryFailed() {
        val p = decide(QualityMode.RAW, formats = null)
        assertEquals(RawJpegRoutePolicy.Route.CAMERA2_DNG_FALLBACK, p.route)
        assertEquals(RawJpegRoutePolicy.REASON_QUERY_FAILED, p.downgradeReason)
        assertTrue(p.requestsRaw)
    }

    @Test
    fun rawWithoutRawSensorCapabilityStaysJpegAndSaysWhy() {
        val p = decide(QualityMode.RAW, supportsRaw = false)
        assertEquals(RawJpegRoutePolicy.Route.JPEG_ONLY, p.route)
        assertNull(p.outputFormat)
        assertEquals(RawJpegRoutePolicy.REASON_NO_RAW_CAPABILITY, p.downgradeReason)
        assertFalse(p.requestsRaw)
    }

    @Test
    fun rawPlusJpegUsesCameraXDualOutputWhenAdvertised() {
        val p = decide(QualityMode.RAW_PLUS_JPEG, formats = setOf(jpeg, rawJpeg))
        assertEquals(RawJpegRoutePolicy.Route.CAMERAX_RAW_JPEG, p.route)
        assertEquals(rawJpeg, p.outputFormat)
        assertTrue(p.requestsRaw)
        assertTrue(p.requestsJpegCompanion)
        assertNull(p.downgradeReason)
    }

    @Test
    fun rawPlusJpegFallsBackToRawOnlyWhenRawJpegIsNotAdvertised() {
        val p = decide(QualityMode.RAW_PLUS_JPEG, formats = setOf(jpeg, raw))
        assertEquals(RawJpegRoutePolicy.Route.CAMERAX_RAW, p.route)
        assertEquals(raw, p.outputFormat)
        assertEquals(RawJpegRoutePolicy.REASON_RAW_JPEG_FALLBACK_TO_RAW, p.downgradeReason)
        assertFalse(p.requestsJpegCompanion)
    }

    @Test
    fun rawPlusJpegFallsBackToCamera2DngWhenNothingRawIsAdvertised() {
        val p = decide(QualityMode.RAW_PLUS_JPEG, formats = setOf(jpeg))
        assertEquals(RawJpegRoutePolicy.Route.CAMERA2_DNG_FALLBACK, p.route)
        assertNull(p.outputFormat)
        assertEquals(RawJpegRoutePolicy.REASON_RAW_JPEG_NOT_ADVERTISED, p.downgradeReason)
    }

    @Test
    fun maxResolutionStaysOnCamera2DngPath() {
        val p = decide(QualityMode.MAX_RESOLUTION)
        assertEquals(RawJpegRoutePolicy.Route.CAMERA2_DNG_FALLBACK, p.route)
        assertNull(p.outputFormat)
        assertEquals("dng(camera2-max-res)", p.label)
        assertNull(p.downgradeReason)
    }

    // ── tracker ──

    @Test
    fun singleRawCompletesOnRawSavedAndIgnoresDuplicates() {
        val t = RawJpegCaptureTracker(expectJpeg = false)
        val terminal = t.onRawSaved()
        assertNotNull(terminal)
        assertEquals(RawJpegCaptureTracker.Outcome.COMPLETE, terminal!!.outcome)
        assertNull(terminal.reason)
        assertNull(t.onRawSaved())
        assertNull(t.onJpegSaved())
        assertNull(t.onTimeout())
    }

    @Test
    fun rawJpegCompletesInEitherCallbackOrder() {
        val rawFirst = RawJpegCaptureTracker(expectJpeg = true)
        assertNull(rawFirst.onRawSaved())
        val done1 = rawFirst.onJpegSaved()
        assertEquals(RawJpegCaptureTracker.Outcome.COMPLETE, done1!!.outcome)

        val jpegFirst = RawJpegCaptureTracker(expectJpeg = true)
        assertNull(jpegFirst.onJpegSaved())
        val done2 = jpegFirst.onRawSaved()
        assertEquals(RawJpegCaptureTracker.Outcome.COMPLETE, done2!!.outcome)
    }

    @Test
    fun duplicateCallbacksDoNotFakeCompletion() {
        val t = RawJpegCaptureTracker(expectJpeg = true)
        assertNull(t.onRawSaved())
        assertNull(t.onRawSaved()) // duplicate RAW must NOT complete
        assertFalse(t.isFinished)
        val done = t.onJpegSaved()
        assertEquals(RawJpegCaptureTracker.Outcome.COMPLETE, done!!.outcome)
        assertNull(t.onJpegSaved())
        assertNull(t.onRawSaved())
    }

    @Test
    fun deadlineAfterRawOnlyIsRawOnlyPartialNotSuccess() {
        val t = RawJpegCaptureTracker(expectJpeg = true)
        assertNull(t.onRawSaved())
        val terminal = t.onTimeout()
        assertEquals(RawJpegCaptureTracker.Outcome.RAW_ONLY, terminal!!.outcome)
        assertEquals("DEADLINE_MISSING_JPEG", terminal.reason)
        assertNull(t.onJpegSaved()) // late callback ignored after terminal
    }

    @Test
    fun deadlineAfterJpegOnlyIsJpegOnlyNotRaw() {
        val t = RawJpegCaptureTracker(expectJpeg = true)
        assertNull(t.onJpegSaved())
        val terminal = t.onTimeout()
        assertEquals(RawJpegCaptureTracker.Outcome.JPEG_ONLY, terminal!!.outcome)
        assertEquals("DEADLINE_MISSING_RAW", terminal.reason)
    }

    @Test
    fun deadlineWithNothingIsFailed() {
        val t = RawJpegCaptureTracker(expectJpeg = true)
        val terminal = t.onTimeout()
        assertEquals(RawJpegCaptureTracker.Outcome.FAILED, terminal!!.outcome)
        assertEquals("DEADLINE", terminal.reason)
    }

    @Test
    fun failureAfterOneFormatKeepsPartialOutcomeHonest() {
        val rawKept = RawJpegCaptureTracker(expectJpeg = true)
        assertNull(rawKept.onRawSaved())
        val t1 = rawKept.onFailure("JPEG_ERROR")
        assertEquals(RawJpegCaptureTracker.Outcome.RAW_ONLY, t1!!.outcome)
        assertEquals("JPEG_FAILED: JPEG_ERROR", t1.reason)

        val jpegKept = RawJpegCaptureTracker(expectJpeg = true)
        assertNull(jpegKept.onJpegSaved())
        val t2 = jpegKept.onFailure("RAW_ERROR")
        assertEquals(RawJpegCaptureTracker.Outcome.JPEG_ONLY, t2!!.outcome)
        assertEquals("RAW_FAILED: RAW_ERROR", t2.reason)

        val none = RawJpegCaptureTracker(expectJpeg = true)
        val t3 = none.onFailure("BOOM")
        assertEquals(RawJpegCaptureTracker.Outcome.FAILED, t3!!.outcome)
        assertEquals("BOOM", t3.reason)
    }

    @Test
    fun trackerDeadlineConstantIsPositiveAndConfigurable() {
        assertTrue(RawJpegCaptureTracker.DEADLINE_MS > 0L)
        assertEquals(1234L, RawJpegCaptureTracker(expectJpeg = true, deadlineMs = 1234L).effectiveDeadlineMs)
    }

    // ── structural wiring ──

    private fun readRepoFile(rel: String): String {
        val candidates = listOf("src/main/$rel", "app/src/main/$rel", "../app/src/main/$rel", "../../app/src/main/$rel")
        val f = candidates.map { File(it) }.firstOrNull { it.isFile }
            ?: error("找不到 $rel (cwd=${File(".").absolutePath})")
        return f.readText()
    }

    @Test
    fun cameraManagerWiresCameraXRawRouteAndHonestFallback() {
        val cam = readRepoFile("java/com/spektrashoot/app/camera/CameraManager.kt")
        assertTrue(cam.contains("RawJpegRoutePolicy.decide("))
        assertTrue(cam.contains("lastRawJpegPlan = chosenRawJpegPlan"))
        assertTrue(cam.contains("rawJpegPlan.outputFormat ?: ofResolution.builderOutputFormat"))
        assertTrue(cam.contains("RawJpegRoutePolicy.isCameraXRaw(it)"))
        assertTrue(cam.contains("captureRawViaCameraX("))
        assertTrue(cam.contains("capture.takePicture(rawOptions, jpegOptions, executor, callback)"))
        assertTrue(cam.contains("capture.takePicture(rawOptions, executor, callback)"))
        assertTrue(cam.contains("android.graphics.ImageFormat.RAW_SENSOR -> handle(tracker.onRawSaved())"))
        assertTrue(cam.contains("android.graphics.ImageFormat.JPEG -> handle(tracker.onJpegSaved())"))
        assertTrue(cam.contains("RawJpegCaptureTracker(expectJpeg = expectJpeg)"))
        assertTrue(cam.contains("mainHandler.postDelayed(deadline, tracker.effectiveDeadlineMs)"))
        assertTrue(cam.contains("lastRawJpegCompanionFile = jpegFile?.takeIf { jpegOk }"))
        assertTrue(cam.contains("RawJpegCaptureTracker.Outcome.RAW_ONLY ->"))
        assertTrue(cam.contains("RawJpegCaptureTracker.Outcome.JPEG_ONLY ->"))
        assertTrue(cam.contains("onError(\"RAW 擷取失敗（只取得 JPEG，未冒充 RAW）\")"))
        // RAW 路由必須仍在 camera2 DNG fallback 之前被分派，且回傳 frozenContext。
        val idxCameraX = cam.indexOf("val cameraxRawPlan = lastRawJpegPlan")
        val idxDng = cam.indexOf("if (qualityDecision?.requiresDngPath == true) {", idxCameraX)
        assertTrue("CameraX RAW 分派需在 Camera2 DNG 之前", idxCameraX >= 0 && idxDng > idxCameraX)
        // 不 unbind 相機：captureRawViaCameraX 內不得呼叫 unbindAll。
        val fnStart = cam.indexOf("private fun captureRawViaCameraX(")
        val fnEnd = cam.indexOf("private fun finishRawJpeg(", fnStart)
        assertTrue(fnStart > 0 && fnEnd > fnStart)
        assertFalse(cam.substring(fnStart, fnEnd).contains("unbindAll"))
        assertFalse(cam.substring(fnStart, fnEnd).contains("DngCaptureSession"))
    }
}
