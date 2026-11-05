package com.spektrashoot.app

import com.spektrashoot.app.diagnostics.BuildIdentityPolicy
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R9.4-A1 — build identity shown in the camera page / diagnostics JSON.
 *
 * The gap these tests pin down: the diagnostics report carried appVersionName /
 * appVersionCode from PackageManager but had NO build (Git) SHA and NO explicit
 * applicationId verification. A "Build SHA" must either be a real Git object id
 * or an honest UNKNOWN — never a fabricated constant — and the debug
 * applicationId (.debug suffix) must be distinguishable from release.
 */
class BuildIdentityPolicyTest {

    private val fullSha = "2f5bda61e6e743d6e92dbe045a0091aeae0f8064"

    private fun identity(
        rawSha: String? = fullSha,
        versionName: String? = "R9.4.0-alpha",
        versionCode: Long = 14L,
        applicationId: String? = "com.spektrashoot.app.debug",
        buildType: String? = "debug"
    ) = BuildIdentityPolicy.resolve(rawSha, versionName, versionCode, applicationId, buildType)

    // ---- Git SHA honesty -------------------------------------------------

    @Test
    fun `valid 40-char sha is resolved from GIT_HEAD and truncated to 12`() {
        val id = identity()
        assertEquals(fullSha, id.gitSha)
        assertEquals("GIT_HEAD", id.gitShaSource)
        assertEquals(fullSha.take(12), id.shortSha())
    }

    @Test
    fun `blank sha is UNKNOWN and never fabricated`() {
        val id = identity(rawSha = "")
        assertEquals("UNKNOWN", id.gitSha)
        assertEquals("UNAVAILABLE", id.gitShaSource)
        assertEquals("UNKNOWN", id.shortSha())
    }

    @Test
    fun `null sha is UNKNOWN`() {
        val id = identity(rawSha = null)
        assertEquals("UNKNOWN", id.gitSha)
        assertEquals("UNAVAILABLE", id.gitShaSource)
    }

    @Test
    fun `malformed sha is rejected rather than echoed into the report`() {
        val id = identity(rawSha = "NOT_A_REAL_SHA/with spaces")
        assertEquals("UNKNOWN", id.gitSha)
        assertEquals("UNAVAILABLE", id.gitShaSource)
        assertFalse(id.shortSha().contains("NOT_A_REAL"))
    }

    @Test
    fun `uppercase sha is normalized to lowercase hex`() {
        val id = identity(rawSha = fullSha.uppercase())
        assertEquals(fullSha, id.gitSha)
        assertEquals("GIT_HEAD", id.gitShaSource)
    }

    @Test
    fun `short 7-char sha is accepted but never padded`() {
        val id = identity(rawSha = "2f5bda6")
        assertEquals("2f5bda6", id.gitSha)
        assertEquals("2f5bda6", id.shortSha())
    }

    @Test
    fun `isValidSha rejects null blank too-short non-hex and too-long`() {
        assertFalse(BuildIdentityPolicy.isValidSha(null))
        assertFalse(BuildIdentityPolicy.isValidSha(""))
        assertFalse(BuildIdentityPolicy.isValidSha("2f5bda"))
        assertFalse(BuildIdentityPolicy.isValidSha("g".repeat(40)))
        assertFalse(BuildIdentityPolicy.isValidSha("a".repeat(41)))
        assertTrue(BuildIdentityPolicy.isValidSha(fullSha))
        assertTrue(BuildIdentityPolicy.isValidSha("2f5bda6"))
    }

    // ---- applicationId ---------------------------------------------------

    @Test
    fun `debug applicationId suffix is detected`() {
        assertTrue(identity().isDebugApplicationId())
        assertEquals("com.spektrashoot.app.debug", identity().applicationId)
    }

    @Test
    fun `release applicationId is not flagged as debug`() {
        assertFalse(identity(applicationId = "com.spektrashoot.app", buildType = "release").isDebugApplicationId())
    }

    // ---- validation ------------------------------------------------------

    @Test
    fun `consistent identity has no schema violations`() {
        val violations = identity().validate()
        assertTrue("unexpected: $violations", violations.isEmpty())
    }

    @Test
    fun `validate flags blank versionName invalid versionCode and blank applicationId`() {
        val violations = identity(versionName = "", versionCode = -1L, applicationId = "").validate()
        assertTrue(violations.contains("VERSION_NAME_BLANK"))
        assertTrue(violations.contains("VERSION_CODE_INVALID"))
        assertTrue(violations.contains("APPLICATION_ID_BLANK"))
    }

    @Test
    fun `validate flags a non-spektrashoot applicationId`() {
        val violations = identity(applicationId = "com.example.other").validate()
        assertTrue(violations.contains("APPLICATION_ID_UNEXPECTED"))
    }

    @Test
    fun `validate flags an unavailable git sha instead of lying`() {
        val violations = identity(rawSha = "").validate()
        assertTrue(violations.contains("GIT_SHA_UNAVAILABLE"))
    }

    // ---- JSON contract ---------------------------------------------------

    @Test
    fun `toJson exposes all identity keys and never leaks a raw unknown token`() {
        val json = identity(rawSha = "DO_NOT_LEAK_THIS").toJson()
        for (key in listOf(
            "versionName", "versionCode", "applicationId", "buildType",
            "gitSha", "gitShaSource", "gitShaShort", "isDebugApplicationId"
        )) {
            assertTrue("missing $key", json.has(key))
        }
        assertFalse(json.toString().contains("DO_NOT_LEAK_THIS"))
        assertEquals("R9.4.0-alpha", json.getString("versionName"))
        assertEquals(14L, json.getLong("versionCode"))
        assertTrue(json.getBoolean("isDebugApplicationId"))
    }

    @Test
    fun `validate output is serializable to a JSONArray for the diagnostics report`() {
        val arr = JSONArray(identity(rawSha = "").validate())
        assertTrue(arr.length() > 0)
        assertEquals("GIT_SHA_UNAVAILABLE", arr.getString(arr.length() - 1))
    }
}
