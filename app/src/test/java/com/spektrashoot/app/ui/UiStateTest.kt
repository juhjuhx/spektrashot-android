package com.spektrashoot.app.ui

import com.spektrashoot.app.ui.state.CameraUiState
import com.spektrashoot.app.ui.state.ControlStatus
import com.spektrashoot.app.ui.state.DarkroomUiState
import com.spektrashoot.app.ui.state.DiagnosticInfo
import com.spektrashoot.app.ui.state.EvState
import com.spektrashoot.app.ui.state.ZoomState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UiStateTest {

    @Test
    fun `zoom state distinguishes requested and confirmed zoom ratio`() {
        val zoom = ZoomState(
            requestedRatio = 2.5f,
            confirmedRatio = 1.0f,
            minRatio = 0.5f,
            maxRatio = 10.0f,
            status = ControlStatus.PENDING
        )
        assertTrue(zoom.isUsable)
        assertEquals(2.5f, zoom.requestedRatio, 0.001f)
        assertEquals(1.0f, zoom.confirmedRatio, 0.001f)
        assertEquals(ControlStatus.PENDING, zoom.status)

        // Once confirmed:
        val confirmed = zoom.copy(confirmedRatio = 2.5f, status = ControlStatus.CONFIRMED)
        assertEquals(2.5f, confirmed.confirmedRatio, 0.001f)
        assertEquals(ControlStatus.CONFIRMED, confirmed.status)
    }

    @Test
    fun `ev state calculates min max and offsets accurately`() {
        val ev = EvState(
            requestedIndex = 3,
            confirmedIndex = 2,
            step = 0.33333334f,
            lowerIndex = -6,
            upperIndex = 6,
            status = ControlStatus.CONFIRMED
        )
        assertTrue(ev.isUsable)
        assertEquals(-2.0f, ev.minEv, 0.01f)
        assertEquals(2.0f, ev.maxEv, 0.01f)
        assertEquals(1.0f, ev.requestedEvOffset, 0.01f)
        assertEquals(0.667f, ev.confirmedEvOffset, 0.01f)
    }

    @Test
    fun `diagnostic info parses real OOM error message from screenshot baseline`() {
        val rawMessage = "Failed to allocate a 150994963 byte allocation with 50331648 free bytes and 127MB until OOM, target footprint 185151000, growth limit 268435456"
        val diag = DiagnosticInfo.fromErrorMessage(rawMessage)

        assertTrue(diag.isOutOfMemory)
        assertFalse(diag.canRetry) // OOM is not blindly retried
        assertEquals(150994963L, diag.requestedBytes)
        assertEquals("記憶體配置不足 (OOM)", diag.title)

        val report = diag.toSharableReport()
        assertTrue(report.contains("144 MB"))
        assertTrue(report.contains("150994963 bytes"))
    }

    @Test
    fun `diagnostic info sanitizes private user directories and tokens`() {
        // The token below is a FAKE, all-zeros fixture. A real credential must never
        // appear in a test: this suite ships inside the Corresponding Source archive,
        // so a live token here would be published with every release. The redaction
        // assertion only needs a value of the right SHAPE.
        val trace = "java.lang.RuntimeException at D:\\Users\\JohnDoe\\Documents\\SecretRepo\\file.kt:123 with token gho_0000000000000000000000000000000000 and Bearer eyJhbGciOi"
        val sanitized = DiagnosticInfo.sanitizeStackTrace(trace)

        assertFalse(sanitized.contains("JohnDoe"))
        assertFalse(sanitized.contains("gho_0000000000000000000000000000000000"))
        assertTrue(sanitized.contains("<redacted-user-dir>"))
        assertTrue(sanitized.contains("<redacted-token>"))
        assertTrue(sanitized.contains("Bearer <redacted>"))
    }

    @Test
    fun `darkroom state preserves tab and recipe without reset`() {
        val darkroom = DarkroomUiState(currentTab = 2, isControlsExpanded = true)
        assertEquals(2, darkroom.currentTab)
        assertTrue(darkroom.isControlsExpanded)

        // Switching tab doesn't change recipe or trigger processing
        val updated = darkroom.copy(currentTab = 3)
        assertEquals(3, updated.currentTab)
        assertFalse(updated.isProcessing)
    }
}
