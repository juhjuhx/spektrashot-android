package com.spektrashoot.app.diagnostics

/**
 * BuildConfig carries the CI revision into exported diagnostics. Keep only a short
 * hexadecimal Git SHA; local and malformed values are reported as unknown.
 */
object BuildShaPolicy {
    private val shaPattern = Regex("^[0-9a-fA-F]{7,40}$")

    fun sanitize(value: String?): String =
        value?.takeIf(shaPattern::matches) ?: "unknown"
}
