package com.spektrashoot.app

import com.spektrashoot.app.diagnostics.BuildIdentityDisplay
import com.spektrashoot.app.diagnostics.BuildIdentityPolicy
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R9.4-A2 — camera page / diagnostics dialog must SHOW the real build identity
 * (App Version, Build SHA, applicationId). This pure-Kotlin formatter is the
 * single source for those display lines so the UI cannot fabricate a SHA.
 */
class BuildIdentityDisplayTest {

    private val sha = "2f5bda61e6e743d6e92dbe045a0091aeae0f8064"

    private fun identity(shaRaw: String? = sha) = BuildIdentityPolicy.resolve(
        rawSha = shaRaw,
        versionName = "R9.4.0-alpha",
        versionCode = 14L,
        applicationId = "com.spektrashoot.app.debug",
        buildType = "debug"
    )

    private fun fromJson() = BuildIdentityDisplay.fromJson(identity().toJson())

    @Test
    fun `fromJson reads all identity fields from the diagnostics sub-object`() {
        val d = fromJson()
        assertEquals("R9.4.0-alpha", d.versionName)
        assertEquals(14L, d.versionCode)
        assertEquals("com.spektrashoot.app.debug", d.applicationId)
        assertEquals("debug", d.buildType)
        assertEquals(sha, d.gitSha)
        assertEquals("2f5bda61e6e7", d.gitShaShort)
    }

    @Test
    fun `summaryLines contains version build sha and applicationId`() {
        val lines = fromJson().summaryLines()
        val joined = lines.joinToString("\n")
        assertTrue(joined.contains("R9.4.0-alpha"))
        assertTrue(joined.contains("14"))
        assertTrue(joined.contains("2f5bda61e6e7"))
        assertTrue(joined.contains("com.spektrashoot.app.debug"))
    }

    @Test
    fun `summaryLines never prints the full 40-char sha`() {
        val joined = fromJson().summaryLines().joinToString("\n")
        assertFalse("must show short SHA only", joined.contains(sha))
    }

    @Test
    fun `UNKNOWN sha is shown honestly and never fabricated`() {
        val lines = identity("").let { BuildIdentityDisplay.fromJson(it.toJson()) }.summaryLines()
        val joined = lines.joinToString("\n")
        assertTrue(joined.contains("UNKNOWN"))
        assertFalse(joined.contains("0000000"))
    }

    @Test
    fun `missing sub-object yields an honest placeholder line`() {
        val d = BuildIdentityDisplay.fromJson(JSONObject())
        assertEquals("UNKNOWN", d.gitSha)
        assertEquals("?", d.versionName)
        assertEquals(-1L, d.versionCode)
        assertTrue(d.summaryLines().joinToString("\n").contains("UNKNOWN"))
    }

    @Test
    fun `debug flag is derived from applicationId not from arbitrary string`() {
        assertTrue(fromJson().isDebug)
        val release = BuildIdentityDisplay.fromJson(
            identity().copy(applicationId = "com.spektrashoot.app").toJson()
        )
        assertFalse(release.isDebug)
    }
}
