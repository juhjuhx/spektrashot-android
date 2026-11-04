package com.spektrashoot.app

import androidx.camera.core.ImageCapture
import com.spektrashoot.app.camera.CaptureQualityPolicy
import com.spektrashoot.app.camera.LensDescriptor
import com.spektrashoot.app.camera.QualityMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** M4-B：品质决策真相表 — 核心是「绝不在没有 RAW 能力时自称 DNG」。 */
class CaptureQualityPolicyTest {

    private fun lens(raw: Boolean, level: String = "FULL"): LensDescriptor = LensDescriptor(
        cameraId = "0",
        isLogicalCamera = true,
        lensFacing = android.hardware.camera2.CameraCharacteristics.LENS_FACING_BACK,
        supportedRawFormats = if (raw) listOf("RAW_SENSOR") else emptyList(),
        hardwareLevel = level
    )

    private val policy = CaptureQualityPolicy()

    @Test
    fun autoUsesJpegLowLatency() {
        val d = policy.decide(lens(raw = true), QualityMode.AUTO)
        assertEquals(QualityMode.AUTO, d.mode)
        assertEquals("jpeg", d.outputFormatLabel)
        assertFalse(d.requiresDngPath)
        assertEquals(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY, d.captureMode)
    }

    @Test
    fun rawOnRawCapableLensRequiresDngPath() {
        val d = policy.decide(lens(raw = true), QualityMode.RAW)
        assertEquals(QualityMode.RAW, d.mode)
        assertTrue("RAW 必须走 Camera2 DNG 路径", d.requiresDngPath)
        assertEquals("dng(camera2)", d.outputFormatLabel)
    }

    @Test
    fun rawOnNonRawLensHonestlyDowngrades() {
        val d = policy.decide(lens(raw = false), QualityMode.RAW)
        assertFalse("无 RAW 能力不得要求 DNG 路径", d.requiresDngPath)
        assertEquals("jpeg(max)", d.outputFormatLabel)
        assertTrue(d.downgradeReason != null)
        assertEquals(QualityMode.MAX_QUALITY, d.mode)
    }

    @Test
    fun rawPlusJpegIsHonestAboutPendingHal() {
        val d = policy.decide(lens(raw = true), QualityMode.RAW_PLUS_JPEG)
        assertTrue(d.requiresDngPath)
        assertEquals("dng(camera2)", d.outputFormatLabel)
        assertTrue("必须标注 DEVICE_PENDING", d.downgradeReason?.contains("DEVICE_PENDING") == true)
    }

    @Test
    fun rawPlusJpegOnNonRawLensDowngrades() {
        val d = policy.decide(lens(raw = false), QualityMode.RAW_PLUS_JPEG)
        assertFalse(d.requiresDngPath)
        assertEquals("jpeg(max)", d.outputFormatLabel)
        assertTrue(d.downgradeReason != null)
    }

    @Test
    fun manualOnLegacyIsDowngraded() {
        val d = policy.decide(lens(raw = false, level = "LEGACY"), QualityMode.MANUAL)
        assertEquals(QualityMode.AUTO, d.mode)
        assertTrue(d.downgradeReason != null)
    }

    @Test
    fun availableModesHideRawWhenUnsupported() {
        val modes = policy.availableModes(lens(raw = false))
        assertFalse(modes.contains(QualityMode.RAW))
        assertFalse(modes.contains(QualityMode.RAW_PLUS_JPEG))
        assertTrue(modes.contains(QualityMode.AUTO))
    }

    @Test
    fun availableModesExposeRawWhenSupported() {
        val modes = policy.availableModes(lens(raw = true))
        assertTrue(modes.contains(QualityMode.RAW))
        assertTrue(modes.contains(QualityMode.RAW_PLUS_JPEG))
    }

    @Test
    fun availableModesHideManualOnLegacy() {
        val modes = policy.availableModes(lens(raw = false, level = "LEGACY"))
        assertFalse(modes.contains(QualityMode.MANUAL))
    }

    @Test
    fun nullLensNeverClaimsRaw() {
        val d = policy.decide(null, QualityMode.RAW)
        assertFalse(d.requiresDngPath)
        assertEquals("jpeg(max)", d.outputFormatLabel)
    }
}
