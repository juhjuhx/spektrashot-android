package com.spektrashoot.app.diagnostics

import org.json.JSONArray
import org.json.JSONObject

/**
 * R9.3 slice 1: platform-neutral, JVM-testable facts collected from a real
 * Camera2 CameraCharacteristics. Deliberately contains NO Android classes —
 * the Android adapter (DeviceDiagnostics) translates Size/Rect/int[] into
 * plain strings, so capability truth can be unit-tested on the JVM.
 *
 * NEVER put a size/mode/extensions in here that the device did not advertise.
 * A claimed-but-unsupported SENSOR_PIXEL_MODE would produce a black capture
 * on a binned sensor, and a claimed OEM extension would be a fake feature.
 */
data class SensorFacts(
    val cameraId: String,
    val capabilityInts: IntArray = IntArray(0),
    val defaultRawSizes: List<String> = emptyList(),
    val defaultJpegSizes: List<String> = emptyList(),
    val maximumResolutionRawSizes: List<String> = emptyList(),
    val maximumResolutionJpegSizes: List<String> = emptyList(),
    val binningFactor: String? = null,
    val pixelArraySizeMaximumResolution: String? = null,
    val hasMaximumResolutionStreamMap: Boolean = false,
    val oemExtensionStatus: String = "NOT_QUERIED",
    val oemExtensionModes: List<String> = emptyList()
)

/**
 * Honest high-resolution / computational capability report for ONE camera.
 * [maxResolutionClaimReason] is non-null whenever MAXIMUM_RESOLUTION is NOT
 * offered — the diagnostic JSON must say WHY, not silently omit the mode.
 */
data class HighResCapability(
    val cameraId: String = "",
    val supportsRawSensor: Boolean = false,
    val ultraHighResolutionSensor: Boolean = false,
    val availablePixelModes: List<String> = emptyList(),
    val defaultRawSizes: List<String> = emptyList(),
    val defaultJpegSizes: List<String> = emptyList(),
    val maximumResolutionRawSizes: List<String> = emptyList(),
    val maximumResolutionJpegSizes: List<String> = emptyList(),
    val binningFactor: String? = null,
    val pixelArraySizeMaximumResolution: String? = null,
    val oemExtensionStatus: String = "NOT_QUERIED",
    val oemExtensionModes: List<String> = emptyList(),
    val maxResolutionClaimReason: String? = null
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("cameraId", cameraId)
        put("supportsRawSensor", supportsRawSensor)
        put("ultraHighResolutionSensor", ultraHighResolutionSensor)
        put("availablePixelModes", JSONArray(availablePixelModes))
        put("defaultRawSizes", JSONArray(defaultRawSizes))
        put("defaultJpegSizes", JSONArray(defaultJpegSizes))
        put("maximumResolutionRawSizes", JSONArray(maximumResolutionRawSizes))
        put("maximumResolutionJpegSizes", JSONArray(maximumResolutionJpegSizes))
        put("binningFactor", binningFactor ?: JSONObject.NULL)
        put("pixelArraySizeMaximumResolution", pixelArraySizeMaximumResolution ?: JSONObject.NULL)
        put("oemExtensionStatus", oemExtensionStatus)
        put("oemExtensionModes", JSONArray(oemExtensionModes))
        put("maxResolutionClaimReason", maxResolutionClaimReason ?: JSONObject.NULL)
        put("schemaViolations", JSONArray(HighResCapabilityPolicy.validate(this@HighResCapability)))
    }
}

object HighResCapabilityPolicy {

    // Verified against android.hardware.camera2.CameraMetadata (SDK 36):
    const val CAP_RAW = 3
    const val CAP_ULTRA_HIGH_RESOLUTION_SENSOR = 16
    const val MODE_DEFAULT = "DEFAULT"
    const val MODE_MAXIMUM_RESOLUTION = "MAXIMUM_RESOLUTION"

    fun from(facts: SensorFacts): HighResCapability {
        val caps = facts.capabilityInts
        val rawDeclared = caps.contains(CAP_RAW)
        val ultraHigh = caps.contains(CAP_ULTRA_HIGH_RESOLUTION_SENSOR)

        // RAW is only real when a RAW_SENSOR output size is actually exposed.
        val rawSizes = if (rawDeclared) facts.defaultRawSizes else emptyList()
        val supportsRaw = rawSizes.isNotEmpty()

        val maxRaw = facts.maximumResolutionRawSizes
        val maxJpeg = facts.maximumResolutionJpegSizes
        val maxResSizesPresent = maxRaw.isNotEmpty() || maxJpeg.isNotEmpty()

        val maxModeOffered = ultraHigh && facts.hasMaximumResolutionStreamMap && maxResSizesPresent
        val modes = buildList {
            add(MODE_DEFAULT)
            if (maxModeOffered) add(MODE_MAXIMUM_RESOLUTION)
        }

        val reason: String? = when {
            !ultraHigh -> "ULTRA_HIGH_RESOLUTION_SENSOR capability not declared"
            !facts.hasMaximumResolutionStreamMap -> "MAXIMUM_RESOLUTION STREAM_MAP absent"
            !maxResSizesPresent -> "MAXIMUM_RESOLUTION sizes absent"
            else -> null
        }

        return HighResCapability(
            cameraId = facts.cameraId,
            supportsRawSensor = supportsRaw,
            ultraHighResolutionSensor = ultraHigh,
            availablePixelModes = modes,
            defaultRawSizes = rawSizes,
            defaultJpegSizes = facts.defaultJpegSizes,
            maximumResolutionRawSizes = if (ultraHigh) maxRaw else emptyList(),
            maximumResolutionJpegSizes = if (ultraHigh) maxJpeg else emptyList(),
            binningFactor = facts.binningFactor,
            pixelArraySizeMaximumResolution = facts.pixelArraySizeMaximumResolution,
            oemExtensionStatus = facts.oemExtensionStatus,
            oemExtensionModes = facts.oemExtensionModes,
            maxResolutionClaimReason = reason
        )
    }

    /**
     * Invariants that make the report honest. A report with violations is
     * still emitted (with the list) so a support engineer can see the lie.
     */
    fun validate(cap: HighResCapability): List<String> {
        val v = mutableListOf<String>()
        if (cap.supportsRawSensor && cap.defaultRawSizes.isEmpty()) {
            v.add("RAW_WITHOUT_SIZES")
        }
        if (!cap.ultraHighResolutionSensor && cap.availablePixelModes.contains(MODE_MAXIMUM_RESOLUTION)) {
            v.add("MAX_RES_MODE_WITHOUT_ULTRA_HIGH: mode offered but capability not declared")
        }
        if (!cap.ultraHighResolutionSensor &&
            (cap.maximumResolutionRawSizes.isNotEmpty() || cap.maximumResolutionJpegSizes.isNotEmpty())
        ) {
            v.add("MAX_RES_SIZES_WITHOUT_ULTRA_HIGH: sizes present but capability not declared")
        }
        if (cap.availablePixelModes.contains(MODE_MAXIMUM_RESOLUTION) &&
            cap.maximumResolutionRawSizes.isEmpty() && cap.maximumResolutionJpegSizes.isEmpty()
        ) {
            v.add("MAX_RES_MODE_WITHOUT_SIZES: maximum mode offered with no maximum-resolution sizes")
        }
        if (cap.ultraHighResolutionSensor && cap.availablePixelModes.contains(MODE_MAXIMUM_RESOLUTION) &&
            !cap.availablePixelModes.contains(MODE_DEFAULT)
        ) {
            v.add("MISSING_DEFAULT_MODE")
        }
        return v
    }
}
