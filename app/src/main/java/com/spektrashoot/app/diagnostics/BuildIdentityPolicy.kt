package com.spektrashoot.app.diagnostics

import org.json.JSONObject

/**
 * R9.4-A1 — verifiable build identity for the camera page / diagnostics JSON.
 *
 * Design contract (do not break without updating BuildIdentityPolicyTest):
 * - Pure Kotlin: NO Android classes, NO Context. JVM-testable; the Android-side
 *   adapter lives in DeviceDiagnostics.collect() and passes PackageManager values +
 *   BuildConfig.GIT_SHA in.
 * - A Build SHA is either a real lowercase Git object id (7..40 hex chars) or
 *   the honest literal "UNKNOWN". It is NEVER fabricated, padded, or echoed from
 *   malformed input. This is the same "no fabrication" rule as AGENTS.md §2.1.
 * - `applicationId` is the ACTUAL package name (including the debug ".debug"
 *   suffix), so the report can distinguish a debug APK from a release one.
 * - org.json only — no gson, no new dependency (R8-F14 lesson).
 */
object BuildIdentityPolicy {

    const val SHA_UNKNOWN = "UNKNOWN"
    const val SOURCE_GIT_HEAD = "GIT_HEAD"
    const val SOURCE_UNAVAILABLE = "UNAVAILABLE"
    const val EXPECTED_APPLICATION_ID_PREFIX = "com.spektrashoot.app"
    const val DEBUG_APPLICATION_ID_SUFFIX = ".debug"
    private const val VERSION_UNKNOWN = "?"

    private val HEX_SHA = Regex("^[0-9a-fA-F]{7,40}$")

    /** True only for a plausible Git object id. Short 7-char SHAs are allowed. */
    fun isValidSha(raw: String?): Boolean {
        if (raw.isNullOrBlank()) return false
        val value = raw.trim()
        if (value.length < 7 || value.length > 40) return false
        return HEX_SHA.matches(value)
    }

    fun resolve(
        rawSha: String?,
        versionName: String?,
        versionCode: Long,
        applicationId: String?,
        buildType: String?
    ): BuildIdentity {
        val sha = rawSha?.trim().takeIf { isValidSha(it) }?.lowercase() ?: SHA_UNKNOWN
        return BuildIdentity(
            versionName = versionName?.takeIf { it.isNotBlank() } ?: VERSION_UNKNOWN,
            versionCode = versionCode,
            applicationId = applicationId?.takeIf { it.isNotBlank() } ?: VERSION_UNKNOWN,
            buildType = buildType?.takeIf { it.isNotBlank() } ?: VERSION_UNKNOWN,
            gitSha = sha,
            gitShaSource = if (sha == SHA_UNKNOWN) SOURCE_UNAVAILABLE else SOURCE_GIT_HEAD
        )
    }
}

data class BuildIdentity(
    val versionName: String,
    val versionCode: Long,
    val applicationId: String,
    val buildType: String,
    val gitSha: String,
    val gitShaSource: String
) {
    fun shortSha(): String =
        if (gitSha == BuildIdentityPolicy.SHA_UNKNOWN) BuildIdentityPolicy.SHA_UNKNOWN
        else gitSha.take(12)

    fun isDebugApplicationId(): Boolean =
        applicationId.endsWith(BuildIdentityPolicy.DEBUG_APPLICATION_ID_SUFFIX)

    /** Self-validating: a report carrying a fake or missing SHA must say so. */
    fun validate(): List<String> = buildList {
        if (versionName.isBlank() || versionName == "?") add("VERSION_NAME_BLANK")
        if (versionCode <= 0) add("VERSION_CODE_INVALID")
        if (applicationId.isBlank() || applicationId == "?") {
            add("APPLICATION_ID_BLANK")
        } else if (!applicationId.startsWith(BuildIdentityPolicy.EXPECTED_APPLICATION_ID_PREFIX)) {
            add("APPLICATION_ID_UNEXPECTED")
        }
        if (gitShaSource == BuildIdentityPolicy.SOURCE_UNAVAILABLE ||
            gitSha == BuildIdentityPolicy.SHA_UNKNOWN
        ) {
            add("GIT_SHA_UNAVAILABLE")
        }
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("versionName", versionName)
        put("versionCode", versionCode)
        put("applicationId", applicationId)
        put("buildType", buildType)
        put("gitSha", gitSha)
        put("gitShaSource", gitShaSource)
        put("gitShaShort", shortSha())
        put("isDebugApplicationId", isDebugApplicationId())
    }
}
