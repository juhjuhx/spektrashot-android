package com.spektrashoot.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * DOTS-20 (owner 8187255018) — the privacy / permission / data-flow statement
 * must match what AndroidManifest and the release job actually do.
 */
class DOTS20PrivacyNoticeContractTest {

    private fun read(rel: String): String {
        val file = listOf(rel, "../$rel", "../../$rel").map { File(it) }.firstOrNull { it.isFile }
            ?: error("找不到檔案 $rel (cwd=${File(".").absolutePath})")
        return file.readText()
    }

    @Test
    fun privacyDocCoversPermissionsStorageNetworkAndDeletion() {
        val doc = read("PRIVACY.md")
        assertTrue(doc.contains("INTERNET"))
        assertTrue(doc.contains("android.permission.CAMERA"))
        assertTrue(doc.contains("android.permission.VIBRATE"))
        assertTrue(doc.contains("android.permission.READ_MEDIA_IMAGES"))
        assertTrue(doc.contains("Pictures/SpektraShot"))
        assertTrue(doc.contains("SpektraShot/originals"))
        assertTrue(doc.contains("allowBackup"))
        assertTrue(doc.contains("THIRD_PARTY_NOTICES.md"))
        assertTrue(doc.contains("GPL-3.0-or-later"))
        assertTrue(doc.contains("CC BY-SA 4.0"))
        assertTrue("must warn app-specific originals die with the app", doc.contains("移除 App 會清除"))
        assertTrue("must state QA build is not production", doc.contains("不是正式"))
        assertTrue(doc.contains("LIcense".replace("I", "i")) || doc.contains("LICENSE_PENDING"))
    }

    @Test
    fun manifestDeclaresNoInternetPermissionAndDisablesBackup() {
        val manifest = read("app/src/main/AndroidManifest.xml")
        assertFalse("app must stay offline: no INTERNET permission", manifest.contains("android.permission.INTERNET"))
        assertTrue(manifest.contains("android.permission.CAMERA"))
        assertTrue(manifest.contains("android.permission.VIBRATE"))
        assertTrue(manifest.contains("android.permission.READ_MEDIA_IMAGES"))
        assertFalse(manifest.contains("android.permission.WRITE_MEDIA_IMAGES"))
        assertFalse(manifest.contains("ACCESS_FINE_LOCATION"))
        assertFalse(manifest.contains("RECORD_AUDIO"))
        assertTrue(manifest.contains("android:allowBackup=\"false\""))
        assertTrue(manifest.contains("android:fullBackupContent=\"false\""))
    }

    @Test
    fun settingsPanelShowsPrivacySummaryAndLinksTheDocument() {
        val main = read("app/src/main/java/com/spektrashoot/app/ui/MainActivity.kt")
        assertTrue(main.contains("【隱私與權限】"))
        assertTrue(main.contains("未宣告網際網路權限"))
        assertTrue(main.contains("https://github.com/juhjuhx/spektrashot-android/blob/main/PRIVACY.md"))
        assertTrue(main.contains("隱私說明 ↗"))
    }

    @Test
    fun releaseJobShipsPrivacyDocumentWithTheOtherNotices() {
        val ci = read(".github/workflows/ci.yml")
        assertTrue(ci.contains("cp LICENSE THIRD_PARTY_NOTICES.md PRIVACY.md README.md docs/FILM_BODY_R2.md \"\$OUT/\""))
    }

    @Test
    fun noticesAndLicenseArePresentInTheRepository() {
        val notices = read("THIRD_PARTY_NOTICES.md")
        assertTrue(notices.contains("GPL-3.0-or-later"))
        assertTrue(File(listOf("LICENSE", "../LICENSE", "../../LICENSE").firstOrNull { File(it).isFile }
            ?: error("找不到 LICENSE")).isFile)
    }
}
