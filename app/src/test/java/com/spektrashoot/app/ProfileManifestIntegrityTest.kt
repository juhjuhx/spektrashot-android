package com.spektrashoot.app

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest

/**
 * RG21 asset-integrity contract: the shipped `profiles_manifest.json` must describe
 * the profile assets that actually ship in the APK.
 *
 * Why this exists: the V20 audit found 17 of 22 `contentHashSha256` values in the
 * manifest did not match the on-disk profile JSON, and 13 on-disk profiles were not
 * enumerated at all. The manifest is what `DeviceDiagnostics` reports to a reviewer,
 * so a stale manifest is a false provenance claim even though the engine loads the
 * profile files directly (`app/src/main/cpp/spektralab/core/profile.cpp:239`).
 *
 * The test reads the source tree (Gradle unit-test cwd is the project root or the
 * `:app` module dir) so it fails at build time rather than on a device.
 */
class ProfileManifestIntegrityTest {

    private fun resolveAssetsDir(): File {
        val candidates = listOf(
            File("app/src/main/assets"),
            File("src/main/assets")
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: error("assets dir not found from ${File(".").absolutePath}")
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

    private fun manifestEntries(): List<JSONObject> {
        val manifest = File(resolveAssetsDir(), "resources/profiles_manifest.json")
        assertTrue("profiles_manifest.json must exist at ${manifest.absolutePath}", manifest.isFile)
        val root = JSONObject(manifest.readText())
        val out = mutableListOf<JSONObject>()
        for (group in listOf("films", "papers")) {
            val array = root.optJSONArray(group) ?: continue
            for (i in 0 until array.length()) out += array.getJSONObject(i)
        }
        return out
    }

    /** A manifest row that points at a real packaged file (not an internal engine target). */
    private fun isFileBacked(entry: JSONObject): Boolean {
        val assetPath = entry.optString("assetPath")
        if (assetPath.isBlank()) return false
        if (entry.optString("contentHashSha256") == "INTERNAL_ENGINE_TARGET") return false
        return assetPath.endsWith(".json")
    }

    /**
     * RED before the fix: 17 rows carried a hash that did not match the shipped file.
     * Every file-backed row must now hash to its declared value.
     */
    @Test
    fun everyFileBackedManifestEntryMatchesTheShippedFile() {
        val assets = resolveAssetsDir()
        val mismatches = mutableListOf<String>()
        var checked = 0

        for (entry in manifestEntries()) {
            if (!isFileBacked(entry)) continue
            val profileId = entry.optString("profileId")
            val declared = entry.optString("contentHashSha256")
            val file = File(assets, entry.optString("assetPath"))
            if (!file.isFile) {
                mismatches += "$profileId -> MISSING FILE ${file.path}"
                continue
            }
            checked++
            val actual = sha256(file)
            if (!actual.equals(declared, ignoreCase = true)) {
                mismatches += "$profileId -> declared=$declared actual=$actual"
            }
        }

        assertTrue("expected the manifest to describe real profile files", checked > 0)
        assertTrue(
            "manifest contentHashSha256 must match the shipped file.\n" +
                mismatches.joinToString("\n"),
            mismatches.isEmpty()
        )
    }

    /**
     * RED before the fix: 13 profiles shipped in the APK but were absent from the manifest,
     * so a reviewer reading diagnostics could not tell they existed.
     */
    @Test
    fun everyShippedProfileIsEnumeratedInTheManifest() {
        val assets = resolveAssetsDir()
        val profileDir = File(assets, "resources/profiles")
        assertTrue("profile dir must exist", profileDir.isDirectory)

        val shipped = profileDir.listFiles { f -> f.isFile && f.name.endsWith(".json") }
            ?.map { it.name }?.toSortedSet()
            ?: sortedSetOf()

        val listed = manifestEntries()
            .filter { isFileBacked(it) }
            .map { File(it.optString("assetPath")).name }
            .toSortedSet()

        val unlisted = shipped - listed
        assertTrue(
            "every shipped profile must be enumerated in profiles_manifest.json; unlisted=$unlisted",
            unlisted.isEmpty()
        )

        val phantom = listed - shipped
        assertTrue(
            "manifest must not list profiles that do not ship; phantom=$phantom",
            phantom.isEmpty()
        )
    }

    /**
     * The notices say a `LICENSE_PENDING` asset "must be excluded from the release
     * candidate until resolved". Before this test both such profiles were shipping
     * inside every APK, so the notices described an intention rather than the build.
     *
     * The contract has two halves and a build can violate either one:
     *  - a row whose licence is unconfirmed must be marked EXCLUDED, not LOADED_VALID,
     *    because diagnostics report this field to a reviewer;
     *  - and it must actually be named in the packaging exclusion, because a status
     *    string alone does not stop the file from being bundled.
     */
    @Test
    fun licencePendingProfilesAreExcludedFromPackaging() {
        val pending = manifestEntries().filter {
            it.optString("license").startsWith("LICENSE_PENDING")
        }
        assertTrue(
            "expected the two known LICENSE_PENDING profiles to still be enumerated",
            pending.size >= 2
        )

        val gradle = listOf(
            File("app/build.gradle.kts"),
            File("../app/build.gradle.kts")
        ).firstOrNull { it.isFile }
            ?: error("app/build.gradle.kts not found from ${File(".").absolutePath}")
        val gradleText = gradle.readText()

        val wronglyLoaded = pending
            .filter { it.optString("loadStatus") != "EXCLUDED_LICENSE_PENDING" }
            .map { "${it.optString("profileId")}=${it.optString("loadStatus")}" }
        assertTrue(
            "a LICENSE_PENDING profile must be marked EXCLUDED_LICENSE_PENDING, " +
                "otherwise diagnostics claim it is loadable: $wronglyLoaded",
            wronglyLoaded.isEmpty()
        )

        val notExcluded = pending
            .map { File(it.optString("assetPath")).name }
            .filter { name -> !gradleText.contains("!$name") }
        assertTrue(
            "a LICENSE_PENDING profile must be named in androidResources.ignoreAssetsPattern, " +
                "otherwise it still ships in the APK: $notExcluded",
            notExcluded.isEmpty()
        )
    }

    /** The manifest must not silently drop the internal engine target row. */
    @Test
    fun internalEngineTargetRowIsPreserved() {
        val internal = manifestEntries().filter { !isFileBacked(it) }
        assertTrue(
            "expected at least one internal (non-file) row such as scan_direct",
            internal.isNotEmpty()
        )
        // F13: this used to select on profileId == "scan_direct" and then assert
        // profileId == "scan_direct", which cannot fail. Assert the property that
        // actually distinguishes an engine target from a file-backed profile.
        val scanDirect = internal.firstOrNull { it.optString("profileId") == "scan_direct" }
        assertNotNull("the scan_direct engine-target row must exist", scanDirect)
        assertEquals(
            "the internal direct-scan row must stay declared as an engine target",
            "INTERNAL_ENGINE_TARGET",
            scanDirect!!.optString("contentHashSha256")
        )
    }

    /**
     * RED before the fix: `ProfileManifestCatalogue` in Kotlin was a second copy of the same
     * data and 21 of its 22 hashes had drifted from the JSON asset. Diagnostics report the
     * Kotlin copy, so a stale Kotlin catalogue is the same false-provenance defect.
     * This test makes the two sources one source of truth by construction.
     */
    @Test
    fun kotlinCatalogueAgreesWithTheJsonManifest() {
        val assets = resolveAssetsDir()
        val jsonByPath = manifestEntries().associate {
            it.optString("assetPath") to it.optString("contentHashSha256")
        }

        val kotlinSource = listOf(
            File("app/src/main/java/com/spektrashoot/app/model/ProfileManifest.kt"),
            File("src/main/java/com/spektrashoot/app/model/ProfileManifest.kt")
        ).firstOrNull { it.isFile }
            ?: error("ProfileManifest.kt not found from ${File(".").absolutePath}")

        val entryRegex = Regex(
            "assetPath\\s*=\\s*\"([^\"]+)\"[\\s\\S]{0,600}?contentHashSha256\\s*=\\s*\"([^\"]+)\""
        )
        val kotlinByPath = entryRegex.findAll(kotlinSource.readText())
            .associate { it.groupValues[1] to it.groupValues[2] }

        assertEquals(
            "Kotlin ProfileManifestCatalogue and profiles_manifest.json must describe the same assets",
            jsonByPath.keys.sorted(),
            kotlinByPath.keys.sorted()
        )

        val drift = kotlinByPath.filter { (path, hash) -> jsonByPath[path] != hash }
            .map { (path, hash) -> "$path -> kotlin=$hash json=${jsonByPath[path]}" }
        assertTrue(
            "Kotlin catalogue hashes must match profiles_manifest.json.\n" + drift.joinToString("\n"),
            drift.isEmpty()
        )

        // and the Kotlin copy must itself match the shipped bytes
        val stale = kotlinByPath.filter { (path, hash) ->
            if (path == "internal/direct_reversal_scan") return@filter false
            val f = File(assets, path)
            !f.isFile || !sha256(f).equals(hash, ignoreCase = true)
        }.keys
        assertTrue("Kotlin catalogue hashes must match shipped profile bytes; stale=$stale", stale.isEmpty())
    }
}
