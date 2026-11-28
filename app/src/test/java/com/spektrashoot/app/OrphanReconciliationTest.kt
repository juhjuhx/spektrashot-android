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
 * R9.5-C1-S2 — process-death 後的持久原圖與 Room 記錄對帳（純政策，可 JVM 測）。
 *
 * 情境：DurableAssetStore.save() 已把原圖搬到永久目錄，但 App 在
 * AtomicFrameCommitter 的 Room transaction commit 之前被 kill → 永久檔存在、
 * Room 沒有對應 PhotoEntity / RollFrameEntity 列 → 「孤兒原檔」。
 *
 * 硬性要求：
 *  - 禁止直接刪除找不到 Room row 的原圖（使用者資料不可遺失）；
 *  - 標記（marker）而非刪除；可恢復、可重新關聯、可匯出；
 *  - 對帳冪等；重複執行不重複標記、不覆寫既有標記；
 *  - 已關聯（有 Room row）的檔案不得被標記為孤兒。
 */
class OrphanReconciliationTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun original(dir: File, name: String, bytes: ByteArray = ByteArray(64) { 7 }): File =
        File(dir, name).apply { writeBytes(bytes) }

    @Test
    fun `a durable original with no Room row is marked as orphan, never deleted`() {
        val root = tmp.newFolder("pictures", "SpektraShot", "originals")
        val orphan = original(root, "frame_1000_orig.jpg")
        val linked = original(root, "frame_1001_orig.jpg")

        val report = OrphanAssetPolicy.reconcile(
            persistentRoots = listOf(root),
            referencedPaths = setOf(linked.absolutePath),
            markerDir = File(root, OrphanAssetPolicy.MARKER_SUBDIR)
        )

        assertTrue("the unlinked original must survive", orphan.exists())
        assertTrue("the linked original must survive", linked.exists())
        assertEquals("exactly one orphan detected", 1, report.orphans.size)
        assertEquals(orphan.absolutePath, report.orphans.first().path)
        assertEquals(0, report.deleted) // 永不刪除
        assertTrue("marker must be written for the orphan", report.orphans.first().markerWritten)
        assertTrue("marker file must exist", File(File(root, OrphanAssetPolicy.MARKER_SUBDIR),
            OrphanAssetPolicy.markerName(orphan)).exists())
    }

    @Test
    fun `reconciliation is idempotent - a second pass does not duplicate markers`() {
        val root = tmp.newFolder("pictures2", "SpektraShot", "originals")
        val orphan = original(root, "frame_2000_orig.dng")

        val markerDir = File(root, OrphanAssetPolicy.MARKER_SUBDIR)
        val first = OrphanAssetPolicy.reconcile(listOf(root), emptySet(), markerDir)
        val second = OrphanAssetPolicy.reconcile(listOf(root), emptySet(), markerDir)

        assertEquals(1, first.orphans.size)
        assertEquals("second pass must not report the already-marked file again", 0, second.orphans.size)
        assertEquals(1, markerDir.listFiles()!!.count { it.name.endsWith(OrphanAssetPolicy.MARKER_EXT) })
        assertTrue(orphan.readBytes().isNotEmpty()) // 原檔位元組未動
    }

    @Test
    fun `a previously orphaned file can be re-associated (recoverable)`() {
        val root = tmp.newFolder("pictures3", "SpektraShot", "originals")
        val orphan = original(root, "frame_3000_orig.jpg")
        val markerDir = File(root, OrphanAssetPolicy.MARKER_SUBDIR)
        OrphanAssetPolicy.reconcile(listOf(root), emptySet(), markerDir)

        // 之後 Room 補登了該路徑 → 對帳必須能「解除標記」（可恢復、可重新關聯）。
        val recovered = OrphanAssetPolicy.reconcile(
            persistentRoots = listOf(root),
            referencedPaths = setOf(orphan.absolutePath),
            markerDir = markerDir
        )
        assertEquals(0, recovered.orphans.size)
        assertEquals("marker must be cleared when the row appears", 1, recovered.clearedMarkers)
        assertFalse("no orphan marker should remain",
            File(markerDir, OrphanAssetPolicy.markerName(orphan)).exists())
    }

    @Test
    fun `orphan marker carries recoverable metadata, not a deletion instruction`() {
        val root = tmp.newFolder("pictures4", "SpektraShot", "originals")
        val orphan = original(root, "frame_4000_orig.jpg", ByteArray(128) { 3 })
        val report = OrphanAssetPolicy.reconcile(
            listOf(root), emptySet(), File(root, OrphanAssetPolicy.MARKER_SUBDIR))
        val marker = report.orphans.first()
        assertEquals(orphan.absolutePath, marker.path)
        assertEquals(128L, marker.sizeBytes)
        assertTrue(marker.reason.contains("NO_ROOM_ROW"))
        assertFalse("marker must never request deletion", marker.reason.contains("DELETE"))
    }

    @Test
    fun `multiple persistent roots are all scanned`() {
        val a = tmp.newFolder("ext", "SpektraShot", "originals")
        val b = tmp.newFolder("files", "SpektraShot", "originals")
        original(a, "a.jpg")
        original(b, "b.jpg")
        val report = OrphanAssetPolicy.reconcile(
            persistentRoots = listOf(a, b),
            referencedPaths = emptySet(),
            markerDir = File(a, OrphanAssetPolicy.MARKER_SUBDIR)
        )
        assertEquals(2, report.orphans.size)
        assertEquals(2, report.orphans.map { it.path }.toSet().size)
    }

    @Test
    fun `thumbnail temp partial files and markers are never treated as orphans`() {
        val root = tmp.newFolder("pictures5", "SpektraShot", "originals")
        original(root, "frame_5000_orig.jpg")
        original(root, "frame_5001_orig.jpg.partial")
        original(root, "frame_5002_orig.jpg" + OrphanAssetPolicy.MARKER_EXT)
        File(root, OrphanAssetPolicy.MARKER_SUBDIR).mkdirs()
        val report = OrphanAssetPolicy.reconcile(
            listOf(root), emptySet(), File(root, OrphanAssetPolicy.MARKER_SUBDIR))
        assertEquals("only the real original is a candidate", 1, report.orphans.size)
        assertEquals("frame_5000_orig.jpg", File(report.orphans.first().path).name)
    }
}
