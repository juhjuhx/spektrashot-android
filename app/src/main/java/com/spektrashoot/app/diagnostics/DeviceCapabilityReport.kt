package com.spektrashoot.app.diagnostics

import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

/**
 * R9-10: typed, platform-neutral device capability report.
 *
 * Design contract (do not break without updating the schema test):
 * - Pure Kotlin: NO Android classes, NO Context. JVM-testable; the Android-side
 *   adapter lives in DeviceDiagnostics.buildCapabilityReport().
 * - `lenses` = what the hardware ADVERTISES (Camera2 CameraCharacteristics).
 * - `observed` = what the app actually BOUND at runtime (CameraX/CameraManager).
 *   These are deliberately separate: a "supported" lens that never bound must
 *   not be reported as an active one, and a bound camera that was never
 *   advertised is a schema violation (validate() reports ORPHAN_BOUND_CAMERA).
 * - Secret-ish values (Build.FINGERPRINT, serial) go through sanitizeSecret()
 *   which never emits the raw value.
 * - org.json only — no gson, no new dependency (R8-F14 lesson).
 */
data class LensCapability(
    val cameraId: String = "",
    val facing: String = "UNKNOWN",
    val isLogicalCamera: Boolean = false,
    val physicalCameraIds: List<String> = emptyList(),
    val focalLengthsMm: List<Float> = emptyList(),
    val equivalentFocalLengthMm: Float? = null,
    val sensorPhysicalSizeMm: String? = null,
    val hardwareLevel: String = "UNKNOWN",
    val advertisedCapabilities: List<String> = emptyList(),
    val supportsRawSensor: Boolean = false,
    val rawSensorSizes: List<String> = emptyList(),
    val jpegSizes: List<String> = emptyList(),
    val hasAf: Boolean = false,
    val hasOis: Boolean = false
)

data class ObservedBinding(
    val boundCameraId: String? = null,
    val cameraState: String = "UNKNOWN",
    val lensFacing: String = "UNKNOWN",
    val qualityMode: String = "UNKNOWN",
    val outputFormatLabel: String = "UNKNOWN",
    val rawCapabilityDiagnostic: String = "UNPROBED",
    val cameraxRawJpegCapability: String = "NOT_QUERIED",
    /** R9.3: real CameraX supportedOutputFormats from the last bind. */
    val supportedOutputFormats: String = "NOT_QUERIED",
    /** R9.3: honest Ultra HDR resolution status. */
    val ultraHdrStatus: String = "NOT_REQUESTED",
    val lastCameraError: String? = null
)

/**
 * R9 honesty rule: the JNI diagnostics report STATUS STRINGS
 * ("PASS" / "FAIL" / "NOT_TESTED"), not booleans. Collapsing "NOT_TESTED"
 * into `false` would claim "device not found" when we simply never probed —
 * so this model keeps the raw status and derives [isOperational] explicitly.
 */
data class VulkanCapability(
    val nativeEngineLoaded: String = "NOT_TESTED",
    val vulkanDeviceFound: String = "NOT_TESTED",
    val vulkanPipelineReady: String = "NOT_TESTED",
    val spectralSessionReady: String = "NOT_TESTED",
    val deviceLimitsJson: String? = null
) {
    val isOperational: Boolean
        get() = listOf(nativeEngineLoaded, vulkanDeviceFound, vulkanPipelineReady)
            .all { it.equals("PASS", ignoreCase = true) }
}

data class DeviceCapabilityReport(
    val schemaVersion: Int = SCHEMA_VERSION,
    val generatedAtMs: Long = 0L,
    val appPackage: String = "",
    val appVersionName: String = "",
    val androidSdkInt: Int = 0,
    val androidBuildFingerprintDigest: String = "REDACTED",
    val lenses: List<LensCapability> = emptyList(),
    val observed: ObservedBinding = ObservedBinding(),
    val vulkan: VulkanCapability = VulkanCapability(),
    val deviceStatus: String = "DEVICE_PENDING",
    /** R9.3: per-camera high-resolution / computational capability (honest, JVM-tested). */
    val highResCapabilities: List<HighResCapability> = emptyList()
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("schemaVersion", schemaVersion)
        put("generatedAtMs", generatedAtMs)
        put("appPackage", appPackage)
        put("appVersionName", appVersionName)
        put("androidSdkInt", androidSdkInt)
        put("androidBuildFingerprintDigest", androidBuildFingerprintDigest)
        put("deviceStatus", deviceStatus)

        val lensesArr = JSONArray()
        lenses.forEach { lens ->
            lensesArr.put(JSONObject().apply {
                put("cameraId", lens.cameraId)
                put("facing", lens.facing)
                put("isLogicalCamera", lens.isLogicalCamera)
                put("physicalCameraIds", JSONArray(lens.physicalCameraIds))
                put("focalLengthsMm", JSONArray(lens.focalLengthsMm))
                put("equivalentFocalLengthMm", lens.equivalentFocalLengthMm ?: JSONObject.NULL)
                put("sensorPhysicalSizeMm", lens.sensorPhysicalSizeMm ?: JSONObject.NULL)
                put("hardwareLevel", lens.hardwareLevel)
                put("advertisedCapabilities", JSONArray(lens.advertisedCapabilities))
                put("supportsRawSensor", lens.supportsRawSensor)
                put("rawSensorSizes", JSONArray(lens.rawSensorSizes))
                put("jpegSizes", JSONArray(lens.jpegSizes))
                put("hasAf", lens.hasAf)
                put("hasOis", lens.hasOis)
            })
        }
        // Deliberately two top-level siblings: advertised vs observed.
        put("lenses", lensesArr)
        put("observed", JSONObject().apply {
            put("boundCameraId", observed.boundCameraId ?: JSONObject.NULL)
            put("cameraState", observed.cameraState)
            put("lensFacing", observed.lensFacing)
            put("qualityMode", observed.qualityMode)
            put("outputFormatLabel", observed.outputFormatLabel)
            put("rawCapabilityDiagnostic", observed.rawCapabilityDiagnostic)
            put("cameraxRawJpegCapability", observed.cameraxRawJpegCapability)
            put("supportedOutputFormats", observed.supportedOutputFormats)
            put("ultraHdrStatus", observed.ultraHdrStatus)
            put("lastCameraError", observed.lastCameraError ?: JSONObject.NULL)
        })
        // R9.3: advertised high-resolution modes, never claimed without capability.
        put("highResCapabilities", JSONArray().apply {
            highResCapabilities.forEach { put(it.toJson()) }
        })
        put("vulkan", JSONObject().apply {
            put("nativeEngineLoaded", vulkan.nativeEngineLoaded)
            put("vulkanDeviceFound", vulkan.vulkanDeviceFound)
            put("vulkanPipelineReady", vulkan.vulkanPipelineReady)
            put("spectralSessionReady", vulkan.spectralSessionReady)
            put("isOperational", vulkan.isOperational)
            put("deviceLimitsJson", vulkan.deviceLimitsJson ?: JSONObject.NULL)
        })
    }

    /**
     * Returns a list of schema violations; empty means the report is honest.
     * These invariants are the actual product value: a diagnostic report must
     * not claim a bound camera that the hardware never advertised, and must not
     * claim RAW support with no RAW stream sizes.
     */
    fun validate(): List<String> {
        val v = mutableListOf<String>()
        if (schemaVersion != SCHEMA_VERSION) v.add("SCHEMA_VERSION_MISMATCH: $schemaVersion != $SCHEMA_VERSION")
        if (generatedAtMs <= 0L) v.add("INVALID_GENERATED_AT: $generatedAtMs")
        if (appPackage.isBlank()) v.add("MISSING_APP_PACKAGE")

        val ids = lenses.map { it.cameraId }
        if (ids.size != ids.toSet().size) v.add("DUPLICATE_CAMERA_ID: ${ids.groupingBy { it }.eachCount().filter { it.value > 1 }.keys}")

        val bound = observed.boundCameraId
        if (bound != null && bound !in ids) {
            v.add("ORPHAN_BOUND_CAMERA: observed.boundCameraId=$bound not in advertised lenses=$ids")
        }
        lenses.forEach { lens ->
            if (lens.supportsRawSensor && lens.rawSensorSizes.isEmpty()) {
                v.add("RAW_WITHOUT_SIZES: cameraId=${lens.cameraId} declares RAW but has no rawSensorSizes")
            }
        }
        if (androidBuildFingerprintDigest.contains('/') && !androidBuildFingerprintDigest.startsWith("sha256:")) {
            v.add("UNSANITIZED_FINGERPRINT: fingerprint digest must be REDACTED or sha256:*")
        }
        highResCapabilities.forEach { h ->
            val hv = HighResCapabilityPolicy.validate(h)
            if (hv.isNotEmpty()) v.add("HIGH_RES_VIOLATIONS: cameraId=${h.cameraId} $hv")
        }
        return v
    }

    companion object {
        const val SCHEMA_VERSION = 2

        /**
         * Never emit a raw serial/fingerprint. Deterministic short SHA-256 digest
         * lets support correlate reports without learning the device identity.
         */
        fun sanitizeSecret(raw: String?): String {
            if (raw.isNullOrBlank()) return "REDACTED"
            return try {
                val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
                "sha256:" + digest.take(6).joinToString("") { "%02x".format(it) }
            } catch (_: Exception) {
                "REDACTED"
            }
        }
    }
}
