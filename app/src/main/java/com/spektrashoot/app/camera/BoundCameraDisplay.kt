package com.spektrashoot.app.camera

import org.json.JSONArray
import org.json.JSONObject

/**
 * R9.4-B — the camera page must show the Camera ID that was ACTUALLY bound,
 * read back from the bound `Camera` (Camera2CameraInfo), NOT the one the user
 * requested. A fallback must never leave the wrong lens name on screen, and
 * "we did not read it back" must never be reported as VERIFIED.
 *
 * Pure Kotlin, org.json only (R8-F14 lesson): JVM-testable, no Android classes.
 * The Android-side adapter lives in DeviceDiagnostics/CameraManager; it feeds
 * [BoundCameraFacts] and renders [summaryLines].
 */
data class BoundCameraFacts(
    /** What the UI asked for (null = no explicit lens choice). */
    val requestedCameraId: String? = null,
    /** Friendly name of the requested lens, e.g. "潛望 5×". */
    val requestedDisplayName: String? = null,
    /** Camera ID read back from the ACTUAL bound Camera; null = not read back. */
    val boundCameraId: String? = null,
    /** CameraSelectionPolicy.SelectionResult.fellBack — request did not bind. */
    val selectionFellBack: Boolean = false,
    /** CameraManager.currentState.name at the time of the report. */
    val cameraState: String = "UNKNOWN"
)

data class BoundCameraDisplay(
    val cameraIdLabel: String,
    val lensLabel: String,
    val verification: Verification,
    val summaryLines: List<String>
) {
    /** R9 honesty rule: only a read-back Camera ID earns VERIFIED. */
    enum class Verification { VERIFIED, REQUESTED_UNVERIFIED, FALLBACK_UNKNOWN, UNKNOWN }

    fun toJson(): JSONObject = JSONObject().apply {
        put("cameraIdLabel", cameraIdLabel)
        put("lensLabel", lensLabel)
        put("verification", verification.name)
        put("summaryLines", JSONArray(summaryLines))
    }

    companion object {
        const val UNKNOWN = "UNKNOWN"

        fun resolve(facts: BoundCameraFacts): BoundCameraDisplay {
            val bound = facts.boundCameraId?.trim()?.takeIf { it.isNotBlank() }
            val requested = facts.requestedCameraId?.trim()?.takeIf { it.isNotBlank() }

            val verification = when {
                bound != null -> Verification.VERIFIED
                facts.selectionFellBack -> Verification.FALLBACK_UNKNOWN
                requested != null -> Verification.REQUESTED_UNVERIFIED
                else -> Verification.UNKNOWN
            }

            // FALLBACK_UNKNOWN must not echo the requested ID: we never confirmed
            // which camera actually took over after the fallback.
            val cameraIdLabel = when (verification) {
                Verification.VERIFIED -> bound!!
                Verification.REQUESTED_UNVERIFIED -> requested ?: UNKNOWN
                Verification.FALLBACK_UNKNOWN -> UNKNOWN
                Verification.UNKNOWN -> UNKNOWN
            }

            // Only show the friendly requested name when it was VERIFIED and did
            // NOT fall back. Otherwise the user would see a stale lens label.
            val lensLabel = when {
                verification == Verification.VERIFIED && !facts.selectionFellBack ->
                    facts.requestedDisplayName?.trim()?.takeIf { it.isNotBlank() }
                        ?: "Camera $bound"
                verification == Verification.VERIFIED -> "Camera $bound（退階）"
                else -> UNKNOWN
            }

            val verificationLabel = when (verification) {
                Verification.VERIFIED -> "VERIFIED（已讀回實際 Camera ID）"
                Verification.REQUESTED_UNVERIFIED -> "未驗證（尚未讀回綁定結果）"
                Verification.FALLBACK_UNKNOWN -> "退階未讀回（不顯示名稱）"
                Verification.UNKNOWN -> "UNKNOWN（尚無綁定資訊）"
            }

            val lines = buildList {
                add("實際綁定 Camera ID: $cameraIdLabel")
                add("鏡頭: $lensLabel")
                add("相機狀態: ${facts.cameraState}")
                add("讀回驗證: $verificationLabel")
                if (facts.selectionFellBack) {
                    add("退階: 要求的鏡頭未能綁定，已改顯示實際讀回結果")
                }
            }

            return BoundCameraDisplay(cameraIdLabel, lensLabel, verification, lines)
        }

        fun fromJson(json: JSONObject?): BoundCameraDisplay {
            val o = json ?: JSONObject()
            val verification = try {
                Verification.valueOf(o.optString("verification", Verification.UNKNOWN.name))
            } catch (_: IllegalArgumentException) {
                Verification.UNKNOWN
            }
            val arr = o.optJSONArray("summaryLines")
            val lines = if (arr != null) (0 until arr.length()).map { arr.optString(it) }
            else emptyList()
            return BoundCameraDisplay(
                cameraIdLabel = o.optString("cameraIdLabel", UNKNOWN).takeIf { it.isNotBlank() } ?: UNKNOWN,
                lensLabel = o.optString("lensLabel", UNKNOWN).takeIf { it.isNotBlank() } ?: UNKNOWN,
                verification = verification,
                summaryLines = lines
            )
        }
    }
}
