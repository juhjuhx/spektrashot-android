package com.spektrashoot.app

import com.spektrashoot.app.library.OrphanAssetPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * F-21-05 — Orphan 對帳小範圍修正（保留 MARK_ONLY_NO_DELETE）。
 *
 * 補測：未分卷 Photo 的參照、Internal/External 同名檔案、marker 隔離、
 * 對帳期間新拍攝不被誤判、對不完整 Room 查詢不做破壞性清理、
 * marker 診斷與恢復資訊。
 */
class OrphanReconciliationEdgeCasesTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun orig(dir: File, name: String): File =
        File(dir, name).apply { writeBytes(ByteArray(64) { 9 }) }

    @Test
    fun `unassigned Photo originalAssetUri is honored as a referenced path`() {
        val root = tmp.newFolder("ext", "SpektraShot", "originals")
        val unassigned = orig(root, "frame_1_orig.jpg")   // rollId = null 的 Photo
        val markerDir = File(root, OrphanAssetPolicy.MARKER_SUBDIR)
        // 模擬 OrphanAssetReconciler 把 getUnassignedPhotos() 也放進 referencedPaths。
        val report = OrphanAssetPolicy.reconcile(
            listOf(root), setOf(unassigned.absolutePath), markerDir)
        assertEquals("unassigned photo must NOT be marked as orphan", 0, report.orphans.size)
        assertTrue(unassigned.exists())
    }

    @Test
    fun `same filename in internal and external roots get distinct markers`() {
        val ext = tmp.newFolder("ext2", "SpektraShot", "originals")
        val intl = tmp.newFolder("files2", "SpektraShot", "originals")
        val a = orig(ext, "frame_500_orig.jpg")
        val b = orig(intl, "frame_500_orig.jpg")   // 同名、不同根
        val markerDir = File(ext, OrphanAssetPolicy.MARKER_SUBDIR)
        val report = OrphanAssetPolicy.reconcile(listOf(ext, intl), emptySet(), markerDir)
        assertEquals("both files are separate orphans", 2, report.orphans.size)
        assertEquals(2, report.orphans.map { it.path }.toSet().size)
        assertTrue(report.orphans.any { it.path == a.absolutePath })
        assertTrue(report.orphans.any { it.path == b.absolutePath })
        assertTrue("each must have its own marker file",
            File(markerDir, OrphanAssetPolicy.markerName(a)).exists())
        assertTrue(File(markerDir, OrphanAssetPolicy.markerName(b)).exists())
    }

    @Test
    fun `clearing one marker never clears another file's marker`() {
        val root = tmp.newFolder("ext3", "SpektraShot", "originals")
        val a = orig(root, "frame_600_orig.jpg")
        val b = orig(root, "frame_601_orig.jpg")
        val markerDir = File(root, OrphanAssetPolicy.MARKER_SUBDIR)
        OrphanAssetPolicy.reconcile(listOf(root), emptySet(), markerDir)
        // 只有 a 補登了 Room row；b 必須維持標記。
        val report = OrphanAssetPolicy.reconcile(
            listOf(root), setOf(a.absolutePath), markerDir)
        assertEquals(1, report.clearedMarkers)
        assertFalse("a's marker must be cleared",
            File(markerDir, OrphanAssetPolicy.markerName(a)).exists())
        assertTrue("b's marker must survive",
            File(markerDir, OrphanAssetPolicy.markerName(b)).exists())
    }

    @Test
    fun `a capture committed during reconciliation is not wrongly marked`() {
        val root = tmp.newFolder("ext4", "SpektraShot", "originals")
        val inFlight = orig(root, "frame_700_orig.jpg")
        val markerDir = File(root, OrphanAssetPolicy.MARKER_SUBDIR)
        // 對帳開始後、掃描前該檔已被 Frame Commit（出現在 referencedPaths）。
        val report = OrphanAssetPolicy.reconcile(
            listOf(root), setOf(inFlight.absolutePath), markerDir)
        assertEquals(0, report.orphans.size)
        assertFalse(File(markerDir, OrphanAssetPolicy.markerName(inFlight)).exists())
    }

    @Test
    fun `incomplete Room query never triggers deletion`() {
        val root = tmp.newFolder("ext5", "SpektraShot", "originals")
        val a = orig(root, "frame_800_orig.jpg")
        val b = orig(root, "frame_801_orig.jpg")
        val markerDir = File(root, OrphanAssetPolicy.MARKER_SUBDIR)
        // referencedPaths 為空（查詢失敗/不完整）→ 只標記、兩個原圖都存活。
        val report = OrphanAssetPolicy.reconcile(listOf(root), emptySet(), markerDir)
        assertEquals(0, report.deleted)
        assertTrue(a.exists()); assertTrue(b.exists())
        assertEquals(2, report.orphans.size)
    }

    @Test
    fun `marker carries reliable diagnostics and recovery info`() {
        val root = tmp.newFolder("ext6", "SpektraShot", "originals")
        val f = orig(root, "frame_900_orig.jpg")
        val markerDir = File(root, OrphanAssetPolicy.MARKER_SUBDIR)
        val report = OrphanAssetPolicy.reconcile(listOf(root), emptySet(), markerDir)
        val marker = File(markerDir, OrphanAssetPolicy.markerName(f))
        val text = marker.readText()
        assertTrue(text.contains("MARK_ONLY_NO_DELETE"))
        assertTrue(text.contains("NO_ROOM_ROW_AFTER_PROCESS_DEATH"))
        assertTrue(text.contains("\"recoverable\":true"))
        assertTrue(text.contains("\"reassociateable\":true"))
        assertTrue(text.contains("\"exportable\":true"))
        assertTrue(text.contains(f.absolutePath.replace("\\", "\\\\")))
        assertEquals(64L, report.orphans.first().sizeBytes)
    }

    @Test
    fun `non-ascii and emoji filenames are handled without data loss`() {
        val root = tmp.newFolder("ext7", "SpektraShot", "originals")
        val f = orig(root, "frame_東京_📷_orig.jpg")
        val markerDir = File(root, OrphanAssetPolicy.MARKER_SUBDIR)
        val report = OrphanAssetPolicy.reconcile(listOf(root), emptySet(), markerDir)
        assertEquals(1, report.orphans.size)
        assertTrue(f.exists())
        assertTrue(File(markerDir, OrphanAssetPolicy.markerName(f)).readText().isNotBlank())
    }
}
