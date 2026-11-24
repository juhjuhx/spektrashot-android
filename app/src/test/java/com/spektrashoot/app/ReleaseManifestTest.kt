package com.spektrashoot.app

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest

/**
 * RG21-01 (APK gate): `RELEASE_MANIFEST.json` must describe the artifact that is
 * actually on disk and the commit that is actually checked out.
 *
 * Before this, an APK could be relabelled as a fresh build because nothing bound
 * its bytes to a source SHA. The generator (`scripts/emit_release_manifest.py`)
 * is the writer; this test is the reader that refuses to let the two drift.
 */
class ReleaseManifestTest {

    private fun repoRoot(): File {
        val candidates = listOf(File("."), File(".."))
        return candidates.firstOrNull { File(it, "version.properties").isFile }
            ?: error("repo root not found from ${File(".").absolutePath}")
    }

    private fun manifest(): JSONObject {
        val f = File(repoRoot(), "RELEASE_MANIFEST.json")
        assertTrue("RELEASE_MANIFEST.json must exist (run scripts/emit_release_manifest.py)", f.isFile)
        return JSONObject(f.readText())
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    @Test
    fun manifestVersionIdentityMatchesVersionProperties() {
        val root = repoRoot()
        val props = File(root, "version.properties").readLines()
            .mapNotNull { line ->
                val trimmed = line.trim()
                if (trimmed.isEmpty() || trimmed.startsWith("#") || !trimmed.contains("=")) null
                else trimmed.substringBefore("=").trim() to trimmed.substringAfter("=").trim()
            }.toMap()

        val m = manifest()
        assertEquals(
            "versionName must come from version.properties",
            props["VERSION_NAME"],
            m.getString("versionName")
        )
        assertEquals(
            "versionCode must come from version.properties",
            props["VERSION_CODE"]!!.toInt(),
            m.getInt("versionCode")
        )
        assertEquals(
            "channel must come from version.properties",
            props["VERSION_CHANNEL"],
            m.getString("channel")
        )
        assertEquals(
            "product name must come from version.properties",
            props["PRODUCT_NAME"],
            m.getString("product")
        )
    }

    @Test
    fun manifestApkHashMatchesTheApkOnDisk() {
        val root = repoRoot()
        val m = manifest()
        val apk = m.getJSONObject("apk")
        val path = apk.optString("path", "")
        if (path.isEmpty() || apk.has("reason")) {
            // A manifest with no APK is only acceptable while no APK has been built.
            val built = File(root, "app/build/outputs/apk/release")
            assertTrue(
                "manifest has no APK but a release APK exists — regenerate the manifest",
                !built.isDirectory || built.listFiles().isNullOrEmpty()
            )
            return
        }

        val file = File(root, path)
        assertTrue("manifest APK path must exist: $path", file.isFile)
        assertEquals(
            "RELEASE_MANIFEST.json sha256 must equal the APK on disk (stale manifest?)",
            sha256(file),
            apk.getString("sha256")
        )
        assertEquals("manifest APK size must match disk", file.length(), apk.getLong("size"))
    }

    @Test
    fun manifestSourceCommitMatchesHead() {
        val root = repoRoot()
        val headFile = File(root, ".git/HEAD")
        if (!headFile.isFile) return // detached worktree layout we cannot resolve cheaply

        val m = manifest()
        val source = m.getJSONObject("source")
        val commit = source.getString("commit")
        assertEquals("manifest source.commit must be a full 40-char SHA", 40, commit.length)
        assertTrue("manifest source.commit must be hex", commit.all { it in "0123456789abcdef" })

        // Resolve HEAD ourselves so the test does not shell out.
        val headText = headFile.readText().trim()
        val headSha = if (headText.startsWith("ref: ")) {
            val ref = headText.removePrefix("ref: ").trim()
            val refFile = File(root, ".git/$ref")
            when {
                refFile.isFile -> refFile.readText().trim()
                else -> {
                    // packed-refs fallback
                    val packed = File(root, ".git/packed-refs")
                    if (packed.isFile) {
                        packed.readLines()
                            .firstOrNull { it.endsWith(" $ref") }
                            ?.substringBefore(' ')
                            ?.trim()
                    } else null
                }
            }
        } else headText

        if (headSha == null) return
        assertEquals(
            "RELEASE_MANIFEST.json source.commit must equal the checked-out HEAD",
            headSha,
            commit
        )
    }

    @Test
    fun manifestSigningStateIsConsistentWithVerification() {
        val m = manifest()
        val signing = m.getJSONObject("apk").optJSONObject("signing") ?: return
        val state = signing.getString("state")
        val verified = signing.getBoolean("verified")

        assertTrue(
            "signing state must be one of the known values, was '$state'",
            state in setOf(
                "UNSIGNED_SIGNING_READY",
                "INTERNAL_TEST_ONLY",
                "SIGNED_KEY_PRESENT",
                "UNKNOWN"
            )
        )
        if (verified) {
            assertTrue(
                "a verified signature must report a certificate fingerprint",
                !signing.optString("certificateSha256", "").isNullOrEmpty()
            )
        }
        // The product must never claim to be production signed while no key exists.
        if (state == "INTERNAL_TEST_ONLY") {
            assertTrue(
                "debug-keystore artifacts must say INTERNAL_TEST_ONLY, never a production claim",
                (signing.optString("certificateDn", "")).contains("Android Debug")
            )
        }
    }

    @Test
    fun manifestRecordsTheExternalGatesHonestly() {
        val gates = manifest().getJSONObject("externalGates")
        // These are the gates that genuinely have not been passed. If one is later
        // passed, this test should be updated deliberately — not silently.
        assertNotNull(gates)
        assertEquals("BLOCKED_BILLING", gates.getString("githubActions"))
        assertEquals("DEVICE_PENDING", gates.getString("device"))
        assertEquals("SELF_REVIEW_ONLY", gates.getString("independentReview"))
        assertEquals("SIGNING_PENDING", gates.getString("productionSigning"))
    }
}
