package com.spektrashoot.app.diagnostics

import org.json.JSONObject

/**
 * R9.4-A2 — pure-Kotlin display adapter for the diagnostics JSON sub-object.
 *
 * This is the SINGLE source of the build-identity lines shown in the camera
 * page / DiagnosticsDialog, so the UI can never fabricate or accidentally echo
 * a full 40-char Git SHA. It reads exactly what DeviceDiagnostics.collect()
 * emitted (via BuildIdentityPolicy.toJson()); a missing sub-object degrades to
 * the honest literal "UNKNOWN" instead of a guess. NO Android classes here —
 * JVM-testable (BuildIdentityDisplayTest), org.json only (R8-F14 lesson).
 */
data class BuildIdentityDisplay(
    val versionName: String,
    val versionCode: Long,
    val applicationId: String,
    val buildType: String,
    val gitSha: String,
    val gitShaShort: String,
    val isDebug: Boolean
) {
    /** Short, readable lines for the diagnostics dialog. Never prints the full SHA. */
    fun summaryLines(): List<String> = listOf(
        "App 版本: $versionName (code $versionCode)",
        "Build SHA: $gitShaShort",
        "套件 ID: $applicationId",
        "建置類型: $buildType"
    )

    companion object {
        private const val UNKNOWN = "UNKNOWN"

        fun fromJson(json: JSONObject?): BuildIdentityDisplay {
            val o = json ?: JSONObject()
            val applicationId = o.optString("applicationId", "").takeIf { it.isNotBlank() } ?: "?"
            val sha = o.optString("gitSha", "").takeIf { it.isNotBlank() } ?: UNKNOWN
            val short = o.optString("gitShaShort", "").takeIf { it.isNotBlank() }
                ?: if (sha == UNKNOWN) UNKNOWN else sha.take(12)
            return BuildIdentityDisplay(
                versionName = o.optString("versionName", "").takeIf { it.isNotBlank() } ?: "?",
                versionCode = o.optLong("versionCode", -1L),
                applicationId = applicationId,
                buildType = o.optString("buildType", "").takeIf { it.isNotBlank() } ?: "?",
                gitSha = sha,
                // A full 40-char SHA must never reach the UI: always the short form.
                gitShaShort = if (sha == UNKNOWN) UNKNOWN else short.take(12),
                isDebug = applicationId.endsWith(BuildIdentityPolicy.DEBUG_APPLICATION_ID_SUFFIX)
            )
        }
    }
}
