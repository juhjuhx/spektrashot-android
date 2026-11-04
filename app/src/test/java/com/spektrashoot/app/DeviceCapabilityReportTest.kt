package com.spektrashoot.app

import com.spektrashoot.app.diagnostics.DeviceCapabilityReport
import com.spektrashoot.app.diagnostics.LensCapability
import com.spektrashoot.app.diagnostics.ObservedBinding
import com.spektrashoot.app.diagnostics.VulkanCapability
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R9-10 schema truth table.
 *
 * The gap these tests pin down: R8's DeviceDiagnostics.collect() dumped a flat
 * org.json blob. R9 adds a *typed* report with (a) advertised-vs-observed
 * separation, (b) a validate() that refuses to lie about a bound camera that
 * was never advertised, and (c) a secret sanitizer that never leaks serials.
 */
class DeviceCapabilityReportTest {

    private fun consistentReport(
        lenses: List<LensCapability> = listOf(
            LensCapability(cameraId = "0", supportsRawSensor = true, rawSensorSizes = listOf("4096x3072"))
        ),
        observed: ObservedBinding = ObservedBinding(boundCameraId = "0"),
        generatedAtMs: Long = 1_700_000_000_000L,
        vulkan: VulkanCapability = VulkanCapability(nativeEngineLoaded = "PASS", vulkanDeviceFound = "PASS")
    ) = DeviceCapabilityReport(
        generatedAtMs = generatedAtMs,
        appPackage = "com.spektrashoot.app",
        appVersionName = "R9.0.0",
        androidSdkInt = 36,
        androidBuildFingerprintDigest = DeviceCapabilityReport.sanitizeSecret("real-fingerprint-ABC"),
        lenses = lenses,
        observed = observed,
        vulkan = vulkan,
        deviceStatus = "DEVICE_PENDING"
    )

    @Test
    fun `toJson emits schemaVersion and keeps advertised lenses separate from observed binding`() {
        val json = consistentReport().toJson()
        assertEquals(DeviceCapabilityReport.SCHEMA_VERSION, json.getInt("schemaVersion"))
        assertTrue(json.has("lenses"))
        assertTrue(json.has("observed"))
        assertFalse("observed must not be nested inside lenses", json.getJSONObject("observed").has("lenses"))
        assertEquals(1, json.getJSONArray("lenses").length())
        assertEquals("0", json.getJSONArray("lenses").getJSONObject(0).getString("cameraId"))
        assertEquals("0", json.getJSONObject("observed").getString("boundCameraId"))
    }

    @Test
    fun `validate rejects an observed bound camera that is not advertised`() {
        val violations = consistentReport(observed = ObservedBinding(boundCameraId = "9-GHOST")).validate()
        assertTrue(
            "expected ORPHAN_BOUND_CAMERA but got: $violations",
            violations.any { it.contains("ORPHAN_BOUND_CAMERA") }
        )
    }

    @Test
    fun `validate accepts a fully consistent report`() {
        assertEquals(emptyList<String>(), consistentReport().validate())
    }

    @Test
    fun `validate flags RAW declared without RAW sizes`() {
        val lenses = listOf(LensCapability(cameraId = "0", supportsRawSensor = true, rawSensorSizes = emptyList()))
        val violations = consistentReport(lenses = lenses).validate()
        assertTrue(
            "expected RAW_WITHOUT_SIZES but got: $violations",
            violations.any { it.contains("RAW_WITHOUT_SIZES") }
        )
    }

    @Test
    fun `camerax capability status is reported verbatim and never collapsed into a boolean`() {
        val json = consistentReport(
            observed = ObservedBinding(boundCameraId = "0", cameraxRawJpegCapability = "QUERY_FAILED: IllegalStateException")
        ).toJson().getJSONObject("observed")
        assertEquals("QUERY_FAILED: IllegalStateException", json.getString("cameraxRawJpegCapability"))
        assertEquals("NOT_QUERIED", ObservedBinding().cameraxRawJpegCapability)
    }

    @Test
    fun `NOT_TESTED vulkan status is never reported as a false or an operational device`() {
        val v = VulkanCapability(
            nativeEngineLoaded = "PASS",
            vulkanDeviceFound = "NOT_TESTED",
            vulkanPipelineReady = "NOT_TESTED"
        )
        assertFalse(v.isOperational)
        val json = consistentReport(vulkan = v).toJson().getJSONObject("vulkan")
        assertEquals("NOT_TESTED", json.getString("vulkanDeviceFound"))
        assertFalse(json.getBoolean("isOperational"))
        assertTrue(VulkanCapability("PASS", "PASS", "PASS").isOperational)
    }

    @Test
    fun `sanitizeSecret never returns the raw secret`() {
        val secret = "X200Pro-SERIAL-12345"
        val masked = DeviceCapabilityReport.sanitizeSecret(secret)
        assertFalse(masked.contains(secret))
        assertFalse(masked.contains("12345"))
        assertTrue("expected sha256 digest prefix, got: $masked", masked.startsWith("sha256:"))
        assertEquals("REDACTED", DeviceCapabilityReport.sanitizeSecret(null))
        assertEquals("REDACTED", DeviceCapabilityReport.sanitizeSecret("   "))
    }
}
