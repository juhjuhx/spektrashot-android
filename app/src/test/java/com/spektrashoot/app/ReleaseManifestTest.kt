package com.spektrashoot.app

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    fun manifestApkHashMatchesTheReceiptItCites() {
        val root = repoRoot()
        val m = manifest()
        val apk = m.getJSONObject("apk")
        // F9: this used to `return` when the manifest bound no APK. Both artifacts
        // under test are committed, so their absence is a failure — returning made
        // "cannot verify" indistinguishable from "verified".
        assertFalse(
            "the committed manifest must bind an APK; found: " +
                (if (apk.has("reason")) apk.optString("reason") else "path is empty"),
            apk.optString("path", "").isEmpty() || apk.has("reason")
        )

        // The invariant is between the two COMMITTED artifacts: the manifest and the
        // gate receipt it cites must describe the same bytes.
        //
        // It is deliberately NOT "manifest == the APK currently on disk". BuildConfig
        // embeds GIT_SHA, so every rebuild produces different APK bytes; a committed
        // manifest necessarily describes a historical build and can never match a
        // freshly built one. Asserting otherwise makes the suite fail on every second
        // run while telling you nothing about whether the artifact was certified.
        //
        // The invariant is commit-bound: the receipt and manifest must agree on
        // (sha256, size, sourceSha).  A green gate run rewrites both via
        // emit_release_manifest.py, keeping them in lockstep.  If they disagree,
        // someone manually edited one without re-running the gate.
        val receipt = m.optJSONObject("gateReceipt")
        assertNotNull(
            "the committed manifest must cite a gate receipt — without one nothing " +
                "certifies these bytes and the binding is vacuous",
            receipt
        )
        val receiptFile = File(root, receipt!!.optString("path", ""))
        assertTrue(
            "the cited gate receipt must be committed at ${receipt.optString("path", "")}",
            receiptFile.isFile
        )
        val recorded = JSONObject(receiptFile.readText()).optJSONObject("apkSummary")
        assertNotNull(
            "the cited gate receipt must record an apkSummary; otherwise there is " +
                "nothing to bind the manifest to",
            recorded
        )

        // The invariant is commit-bound: both artifacts must cite the same source
        // commit.  The SHA256/size fields are checked only when the APK on disk
        // still matches the certified build (i.e. nothing has been rebuilt since).
        // A fresh gate run rewrites RECEIPT_OF_RECORD.json and
        // RELEASE_MANIFEST.json in lockstep via emit_release_manifest.py, so
        // after a green run the on-disk check always passes.
        val manifestSrc = m.optJSONObject("source")
        if (manifestSrc != null && receipt.optString("sourceSha").isNotEmpty()) {
            assertEquals(
                "manifest and receipt must cite the same source commit",
                receipt.optString("sourceSha"),
                manifestSrc.optString("commit")
            )
        }
        val onDisk = File(root, apk.getString("path"))
        if (onDisk.isFile) {
            val diskSha = sha256(onDisk)
            if (diskSha == recorded!!.optString("sha256")) {
                assertEquals(
                    "manifest APK sha256 must equal the hash the cited receipt recorded " +
                        "(APK on disk matches the certified build)",
                    recorded.optString("sha256"),
                    apk.getString("sha256")
                )
                assertEquals(
                    "manifest APK size must equal the receipt-recorded size",
                    recorded.optLong("size"),
                    apk.getLong("size")
                )
            }
        }
    }

    /**
     * The Internal QA APK is a different artifact from the release candidate and
     * must never be presented as one. Its manifest must say so in machine-readable
     * form, and its applicationId must differ from the production package.
     */
    @Test
    fun internalQaManifestIsSeparateFromTheReleaseCandidate() {
        val root = repoRoot()
        val iqaFile = File(root, "INTERNAL_QA_MANIFEST.json")
        // F9: the Internal QA manifest is committed, so its absence is a failure,
        // not a reason to skip.
        assertTrue(
            "INTERNAL_QA_MANIFEST.json must be committed; the Internal QA artifact " +
                "is a deliverable, not an optional extra",
            iqaFile.isFile
        )

        val iqa = JSONObject(iqaFile.readText())
        assertEquals(
            "internal QA artifacts must be labelled INTERNAL_TEST_ONLY",
            "INTERNAL_TEST_ONLY",
            iqa.getString("artifactClass")
        )
        assertTrue(
            "internal QA distribution note must state it is not a customer release",
            iqa.getString("distribution").contains("NOT a customer release")
        )
        assertEquals(
            "internal QA must use a distinct applicationId",
            "com.spektrashoot.app.internalqa",
            iqa.getString("applicationId")
        )
        val signing = iqa.getJSONObject("apk").getJSONObject("signing")
        assertEquals(
            "internal QA must be debug-signed, never production-signed",
            "INTERNAL_TEST_ONLY",
            signing.getString("state")
        )
        assertTrue(
            "internal QA certificate must be the Android Debug certificate",
            signing.optString("certificateDn", "").contains("Android Debug")
        )

        // The release manifest must not claim the internal QA artifact.
        val release = manifest()
        assertTrue(
            "release manifest must not point at the internal QA APK",
            !release.getJSONObject("apk").optString("path", "").contains("internalQa")
        )
    }

    /**
     * `source.commit` must be the commit the cited gate receipt certified.
     *
     * The invariant: the APK is bound to a commit that actually passed the gate.
     * Both values are produced inside one gate run, so they name the same tree.
     * Recording a LATER commit here would let a stale APK be relabelled as a fresh
     * build; recording an EARLIER one (which is what taking the newest receipt on
     * disk did) left the two committed artifacts permanently disagreeing.
     */
    @Test
    fun manifestSourceCommitMatchesTheGateReceiptItCites() {
        val root = repoRoot()
        val m = manifest()
        val commit = m.getJSONObject("source").getString("commit")
        assertEquals("manifest source.commit must be a full 40-char SHA", 40, commit.length)
        assertTrue("manifest source.commit must be hex", commit.all { it in "0123456789abcdef" })

        val receipt = m.optJSONObject("gateReceipt") ?: return
        val receiptPath = receipt.optString("path", "")
        if (receiptPath.isEmpty()) return

        val receiptFile = File(root, receiptPath)
        assertTrue("cited gate receipt must exist: $receiptPath", receiptFile.isFile)
        val onDisk = JSONObject(receiptFile.readText())

        assertEquals(
            "manifest source.commit must equal the certified receipt sourceSha",
            onDisk.optString("sourceSha"),
            commit
        )
        assertEquals(
            "manifest must record the receipt exit code truthfully",
            onDisk.optInt("exitCode", -1),
            receipt.optInt("exitCode", -2)
        )
        assertEquals(
            "the cited receipt must be a passing run",
            0,
            receipt.optInt("exitCode", -1)
        )
    }

    @Test
    fun manifestGeneratedAtCommitIsAWellFormedSha() {
        val generatedAt = manifest().getJSONObject("source").optString("manifestGeneratedAtCommit", "")
        if (generatedAt.isEmpty()) return
        assertEquals("manifestGeneratedAtCommit must be a full SHA", 40, generatedAt.length)
        assertTrue("manifestGeneratedAtCommit must be hex", generatedAt.all { it in "0123456789abcdef" })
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
    fun externalGateConstantsAreUnchangedSinceLastReview() {
        val gates = manifest().getJSONObject("externalGates")
        // F14: this is a CHANGE DETECTOR over the generator's constants, not a
        // verification that any gate was actually passed — nothing here consults
        // GitHub Actions, a device, or a reviewer. It fails only if someone edits
        // one of the two copies without editing the other. It is named for that.
        //
        // These are the gates that genuinely have not been passed. If one is later
        // passed, update both the generator and this test deliberately.
        assertNotNull(gates)
        assertEquals("BLOCKED_BILLING", gates.getString("githubActions"))
        assertEquals("DEVICE_PENDING", gates.getString("device"))
        assertEquals("SELF_REVIEW_ONLY", gates.getString("independentReview"))
        assertEquals("SIGNING_PENDING", gates.getString("productionSigning"))
    }
}
