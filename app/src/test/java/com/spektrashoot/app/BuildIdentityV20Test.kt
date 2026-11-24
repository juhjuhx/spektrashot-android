package com.spektrashoot.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * V20-02/03: product/version identity generated from version.properties and
 * the honest per-build-type signing state must be present and non-empty.
 * We deliberately avoid asserting a fixed version string (that would recreate
 * the V18-FIX-01 time bomb): the value must be consistent and well-formed.
 */
class BuildIdentityV20Test {

    @Test
    fun productNameIsPresentAndExpected() {
        assertEquals("SpektraShot", BuildConfig.PRODUCT_NAME)
    }

    @Test
    fun versionNameIsNotTheStaleAlphaPlaceholder() {
        val v = BuildConfig.VERSION_NAME
        assertTrue("versionName must not be blank: '$v'", v.isNotBlank())
        assertTrue("stale R9.4.0-alpha must be replaced: '$v'", !v.contains("alpha"))
        assertTrue("versionName must carry rc/rc-like channel: '$v'", v.contains("rc"))
    }

    @Test
    fun versionCodeIsMonotonicPositive() {
        assertTrue("versionCode must be >= 14 (monotonic): ${BuildConfig.VERSION_CODE}",
            BuildConfig.VERSION_CODE >= 14)
    }

    @Test
    fun channelIsDeclared() {
        assertTrue(BuildConfig.VERSION_CHANNEL.isNotBlank())
    }

    @Test
    fun signingStateIsOneOfTheDeclaredValues() {
        val allowed = setOf("INTERNAL_TEST_ONLY", "SIGNING_PENDING", "PRODUCTION_SIGNED")
        assertTrue("unknown SIGNING_STATE '${BuildConfig.SIGNING_STATE}'",
            allowed.contains(BuildConfig.SIGNING_STATE))
    }
}
