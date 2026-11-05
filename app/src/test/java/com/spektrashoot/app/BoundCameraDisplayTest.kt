package com.spektrashoot.app

import com.spektrashoot.app.camera.BoundCameraDisplay
import com.spektrashoot.app.camera.BoundCameraFacts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R9.4-B — after CameraSelector.bindToLifecycle, the UI must show the Camera ID
 * that was ACTUALLY bound (read back from the bound Camera), not the one the
 * user requested. A fallback must never leave the wrong lens name on screen,
 * and "we did not read it back" must never be reported as VERIFIED.
 */
class BoundCameraDisplayTest {

    private fun verified() = BoundCameraFacts(
        requestedCameraId = "2",
        requestedDisplayName = "潛望 5×",
        boundCameraId = "2",
        selectionFellBack = false,
        cameraState = "PREVIEW_STREAMING"
    )

    @Test
    fun `verified binding reports the real bound camera id`() {
        val v = BoundCameraDisplay.resolve(verified())
        assertEquals(BoundCameraDisplay.Verification.VERIFIED, v.verification)
        assertEquals("2", v.cameraIdLabel)
    }

    @Test
    fun `verified binding with a matching request keeps the friendly lens name`() {
        val v = BoundCameraDisplay.resolve(verified())
        assertEquals("潛望 5×", v.lensLabel)
    }

    @Test
    fun `fallback that really bound a different camera shows the bound id not the requested name`() {
        val v = BoundCameraDisplay.resolve(
            verified().copy(boundCameraId = "0", selectionFellBack = true)
        )
        assertEquals(BoundCameraDisplay.Verification.VERIFIED, v.verification)
        assertEquals("0", v.cameraIdLabel)
        assertFalse(v.lensLabel.contains("潛望"))
        assertTrue(v.summaryLines.joinToString("\n").contains("退階"))
    }

    @Test
    fun `fallback with no read-back never leaks the requested lens name`() {
        val v = BoundCameraDisplay.resolve(
            verified().copy(boundCameraId = null, selectionFellBack = true)
        )
        assertEquals(BoundCameraDisplay.Verification.FALLBACK_UNKNOWN, v.verification)
        assertEquals(BoundCameraDisplay.UNKNOWN, v.cameraIdLabel)
        assertFalse(v.summaryLines.joinToString("\n").contains("潛望 5×"))
    }

    @Test
    fun `requested but not yet read back is honest UNVERIFIED not VERIFIED`() {
        val v = BoundCameraDisplay.resolve(
            verified().copy(boundCameraId = null, selectionFellBack = false)
        )
        assertEquals(BoundCameraDisplay.Verification.REQUESTED_UNVERIFIED, v.verification)
        assertEquals("2", v.cameraIdLabel)
        assertTrue(v.summaryLines.joinToString("\n").contains("未驗證"))
    }

    @Test
    fun `blank bound id is treated as absent`() {
        val v = BoundCameraDisplay.resolve(verified().copy(boundCameraId = "  "))
        assertFalse(v.verification == BoundCameraDisplay.Verification.VERIFIED)
    }

    @Test
    fun `no facts at all yields UNKNOWN everywhere`() {
        val v = BoundCameraDisplay.resolve(BoundCameraFacts())
        assertEquals(BoundCameraDisplay.Verification.UNKNOWN, v.verification)
        assertEquals(BoundCameraDisplay.UNKNOWN, v.cameraIdLabel)
        assertEquals(BoundCameraDisplay.UNKNOWN, v.lensLabel)
    }

    @Test
    fun `summaryLines include the real bound id and camera state`() {
        val lines = BoundCameraDisplay.resolve(verified()).summaryLines.joinToString("\n")
        assertTrue(lines.contains("2"))
        assertTrue(lines.contains("PREVIEW_STREAMING"))
    }

    @Test
    fun `summaryLines always contains a verification status line`() {
        val lines = BoundCameraDisplay.resolve(verified()).summaryLines
        assertTrue(lines.any { it.contains("驗證") || it.contains("VERIFIED") || it.contains("已讀回") })
    }

    @Test
    fun `toJson and fromJson round trip the honest view`() {
        val original = BoundCameraDisplay.resolve(
            verified().copy(boundCameraId = "0", selectionFellBack = true)
        )
        val restored = BoundCameraDisplay.fromJson(original.toJson())
        assertEquals(original.cameraIdLabel, restored.cameraIdLabel)
        assertEquals(original.lensLabel, restored.lensLabel)
        assertEquals(original.verification, restored.verification)
        assertEquals(original.summaryLines, restored.summaryLines)
    }

    @Test
    fun `fromJson of a missing sub-object degrades to UNKNOWN`() {
        val v = BoundCameraDisplay.fromJson(null)
        assertEquals(BoundCameraDisplay.Verification.UNKNOWN, v.verification)
        assertEquals(BoundCameraDisplay.UNKNOWN, v.cameraIdLabel)
    }
}
