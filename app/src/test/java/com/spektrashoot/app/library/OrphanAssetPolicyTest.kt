package com.spektrashoot.app.library

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * B01a — companion-aware orphan reconciliation (real temp files, no grep-only).
 *
 * Covers:
 *  - rolled + unassigned PhotoEntity.companionJpegAssetUri 入 referencedPaths；
 *  - 合法 companion 不被列 orphan；真 orphan 只 mark、不刪（deleted == 0）；
 *  - DB 讀取失敗不掃描、不寫 marker；
 *  - 補上 referenced 後 marker 被清除（可恢復）；
 *  - 未記錄 companion（null）不被猜測，磁碟上的檔仍視為真 orphan。
 */
class OrphanAssetPolicyTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun file(dir: File, name: String, bytes: Int = 32): File =
        File(dir, name).apply { writeBytes(ByteArray(bytes) { (it % 11 + 1).toByte() }) }

    private fun photo(
        id: String,
        rollId: String?,
        original: File,
        companion: File?,
        frameNumber: Int = 1
    ) = PhotoEntity(
        photoId = id,
        rollId = rollId,
        frameNumber = frameNumber,
        originalAssetUri = original.absolutePath,
        processedAssetUri = null,
        recipeSnapshotJson = "{}",
        captureTimestamp = 100L,
        sha256 = null,
        companionJpegAssetUri = companion?.absolutePath
    )

    @Test
    fun rolledAndUnassignedCompanionsAreReferenced_trueOrphanMarkedOnlyNeverDeleted() {
        val root = tmp.newFolder("originals")
        val markerDir = tmp.newFolder("markers")

        val rolledOrig = file(root, "frame_1_orig.dng")
        val rolledComp = file(root, "frame_1_comp.jpg")
        val unassignedOrig = file(root, "single_1.dng")
        val unassignedComp = file(root, "single_1_comp.jpg")
        val trueOrphan = file(root, "orphan_9_orig.dng", bytes = 48)
        val trueOrphanBytes = trueOrphan.readBytes()

        val rolled = photo("p-rolled", "roll-1", rolledOrig, rolledComp)
        val unassigned = photo("p-unassigned", null, unassignedOrig, unassignedComp)

        val referenced = collectReferencedPaths(listOf(rolled), listOf(unassigned))
        assertTrue("rolled companion must be referenced", referenced.contains(rolledComp.absolutePath))
        assertTrue("unassigned companion must be referenced", referenced.contains(unassignedComp.absolutePath))
        assertTrue(referenced.contains(rolledOrig.absolutePath))
        assertTrue(referenced.contains(unassignedOrig.absolutePath))
        assertFalse(referenced.contains(trueOrphan.absolutePath))

        val report = OrphanAssetPolicy.reconcile(listOf(root), referenced, markerDir)

        val orphanPaths = report.orphans.map { it.path }.toSet()
        assertEquals(setOf(trueOrphan.absolutePath), orphanPaths)
        assertFalse("rolled companion must not be orphan", orphanPaths.contains(rolledComp.absolutePath))
        assertFalse("unassigned companion must not be orphan", orphanPaths.contains(unassignedComp.absolutePath))
        assertTrue(report.orphans.single().markerWritten)
        assertEquals("policy must never delete", 0, report.deleted)
        assertTrue("true orphan bytes untouched", trueOrphanBytes.contentEquals(trueOrphan.readBytes()))
        assertTrue("companion bytes untouched", rolledComp.exists() && unassignedComp.exists())
        assertTrue(
            "marker file written for true orphan",
            File(markerDir, OrphanAssetPolicy.markerName(trueOrphan)).isFile
        )
    }

    @Test
    fun reconcileWithRoomGate_dbReadFailureDoesNotScanOrWriteMarker() = runBlocking {
        val root = tmp.newFolder("originals-db")
        val orphan = file(root, "orphan_1_orig.dng")
        val orphanBytes = orphan.readBytes()
        val markerDir = File(tmp.root, "markers-db")
        var failure: Throwable? = null

        val report = reconcileWithRoomGate(
            roots = listOf(root),
            markerDir = markerDir,
            loadReferencedPaths = { throw IllegalStateException("Room closed") },
            onReadFailure = { failure = it }
        )

        assertNull("DB failure must skip reconciliation entirely", report)
        assertNotNull("failure must be reported to caller", failure)
        assertTrue("no marker dir/files may be created on DB failure",
            !markerDir.exists() || (markerDir.listFiles()?.isEmpty() == true))
        assertTrue("orphan file must stay intact", orphanBytes.contentEquals(orphan.readBytes()))
    }

    @Test
    fun reconcileWithRoomGate_referencedCompanionClearsExistingMarkerWithoutDeletingFile() = runBlocking {
        val root = tmp.newFolder("originals-clear")
        val orig = file(root, "frame_7_orig.dng")
        val comp = file(root, "frame_7_comp.jpg")
        val markerDir = tmp.newFolder("markers-clear")
        val p = photo("p-7", "roll-7", orig, comp)

        // First pass: DB failure -> nothing happens at all.
        val failed = reconcileWithRoomGate(
            roots = listOf(root),
            markerDir = markerDir,
            loadReferencedPaths = { throw IllegalStateException("db down") },
            onReadFailure = {}
        )
        assertNull(failed)
        assertFalse("DB failure must not write marker for companion", File(markerDir, OrphanAssetPolicy.markerName(comp)).exists())

        // Second pass: empty refs -> both files are real orphans (marked, not deleted).
        val first = reconcileWithRoomGate(
            roots = listOf(root),
            markerDir = markerDir,
            loadReferencedPaths = { emptySet() },
            onReadFailure = {}
        )
        assertNotNull(first)
        assertEquals(setOf(orig.absolutePath, comp.absolutePath), first!!.orphans.map { it.path }.toSet())
        assertEquals(0, first.deleted)
        assertTrue(File(markerDir, OrphanAssetPolicy.markerName(comp)).isFile)
        assertTrue(comp.exists())

        // Third pass: Room row with companion referenced -> both markers cleared, files kept.
        val second = reconcileWithRoomGate(
            roots = listOf(root),
            markerDir = markerDir,
            loadReferencedPaths = { collectReferencedPaths(listOf(p), emptyList()) },
            onReadFailure = {}
        )
        assertNotNull(second)
        assertEquals(0, second!!.orphans.size)
        assertEquals(2, second.clearedMarkers)
        assertEquals(0, second.deleted)
        assertFalse(File(markerDir, OrphanAssetPolicy.markerName(orig)).exists())
        assertFalse(File(markerDir, OrphanAssetPolicy.markerName(comp)).exists())
        assertTrue("files must survive marker clearing", orig.exists() && comp.exists())
    }

    @Test
    fun unrecordedCompanionIsNotGuessed_orphanFileIsStillMarked() {
        val root = tmp.newFolder("originals-null")
        val markerDir = tmp.newFolder("markers-null")
        val orig = file(root, "frame_8_orig.dng")
        val strayComp = file(root, "frame_8_comp.jpg")
        // Room row has no companion recorded: companion must NOT be guessed by name.
        val p = photo("p-8", "roll-8", orig, companion = null)

        val referenced = collectReferencedPaths(listOf(p), emptyList())
        assertFalse("null companion must not be invented", referenced.contains(strayComp.absolutePath))

        val report = OrphanAssetPolicy.reconcile(listOf(root), referenced, markerDir)
        assertEquals(setOf(strayComp.absolutePath), report.orphans.map { it.path }.toSet())
        assertEquals(0, report.deleted)
        assertTrue(strayComp.exists())
    }
}
