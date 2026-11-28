package com.spektrashoot.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * V20-04 (RepoGuard RG-08 / RG-09): static guards for the security boundary.
 * These tests parse the checked-in resource/manifest text directly (JVM unit
 * test, no Android runtime) so a regression that re-widens FileProvider roots
 * or re-enables backup / an unhandled BROWSABLE filter fails the build.
 *
 * Path resolution: unit tests run from the `app/` module directory. We climb
 * to the parent only if the module-relative path is absent (works for both
 * Gradle module CWD and IDE runners).
 */
class SecurityBoundaryV20Test {

    /** Strip XML comments so documentation about REMOVED elements does not
     *  trip the assertions below (we assert on live config, not prose). */
    private fun withoutComments(raw: String): String =
        raw.replace(Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL), "")

    private fun res(name: String): String {
        var f = File("src/main/res/xml/$name")
        if (!f.isFile) f = File("../app/src/main/res/xml/$name")
        assertTrue("resource not found: $name", f.isFile)
        return withoutComments(f.readText())
    }

    private fun manifest(): String {
        var f = File("src/main/AndroidManifest.xml")
        if (!f.isFile) f = File("../app/src/main/AndroidManifest.xml")
        assertTrue("manifest not found", f.isFile)
        return withoutComments(f.readText())
    }

    @Test
    fun filePaths_hasNoWideDotRoots() {
        val xml = res("file_paths.xml")
        // The old config had cache-path/external-cache-path/files-path path="."
        assertFalse("whole-tree FileProvider root still present", xml.contains("path=\".\""))
        assertFalse("external-cache-path must not be shared", xml.contains("external-cache-path"))
    }

    @Test
    fun filePaths_declaresOnlyKnownSharedDirs() {
        val xml = res("file_paths.xml")
        listOf("share", "camera_captures", "imported", "rendered_photos", "exports",
            "diagnostics", "perf", "oem_capture", "external_spektrashot").forEach {
            assertTrue("missing shared root $it", xml.contains("name=\"$it\""))
        }
    }

    /**
     * F-01 (V20 independent audit): every durable filesDir fallback that can
     * become resultPhoto.originalFile/processedFile (and thus be passed to
     * FileProvider.getUriForFile by shareCurrentPhoto) must have a narrow
     * <files-path> root. Missing one => IllegalArgumentException on share.
     * This asserts on the concrete subdirs, not just root names, so a future
     * "add a 10th shared dir without a provider root" regression is caught.
     */
    @Test
    fun filePaths_coversInternalStorageFallbacks() {
        val xml = res("file_paths.xml")
        listOf(
            "SpektraShot/originals/" to "internal_originals",
            "SpektraShot/developed/" to "internal_developed",
            "SpektraShot/pending_captures/" to "internal_pending"
        ).forEach { (path, name) ->
            assertTrue("missing files-path root for $path",
                xml.contains("name=\"$name\"") && xml.contains("path=\"$path\""))
        }
        // Guard: no wide "." files-path can reappear alongside the narrow ones.
        assertFalse("wide files-path '.' root forbidden",
            Regex("<files-path[^>]*path=\"\\.\"").containsMatchIn(xml))
    }

    @Test
    fun manifest_disablesBackupAndDataExtraction() {
        val m = manifest()
        assertTrue("allowBackup must be false", m.contains("android:allowBackup=\"false\""))
        assertTrue("dataExtractionRules must be set", m.contains("android:dataExtractionRules="))
        assertFalse("fullBackupContent=true forbidden", m.contains("android:fullBackupContent=\"true\""))
    }

    @Test
    fun manifest_hasNoUnhandledBrowsableViewFilter() {
        val m = manifest()
        assertFalse("BROWSABLE VIEW filter must stay removed", m.contains("BROWSABLE"))
    }

    @Test
    fun manifest_doesNotRequestWriteMediaImages() {
        assertFalse("WRITE_MEDIA_IMAGES must stay removed",
            manifest().contains("android.permission.WRITE_MEDIA_IMAGES"))
    }

    @Test
    fun manifest_hasNoInternetPermission() {
        assertFalse("no INTERNET permission allowed", manifest().contains("android.permission.INTERNET"))
    }

    @Test
    fun dataExtractionRules_excludeAllDomains() {
        val xml = res("data_extraction_rules.xml")
        listOf("root", "database", "sharedpref", "external", "file").forEach {
            assertTrue("missing exclude domain $it", xml.contains("domain=\"$it\""))
        }
    }
}
