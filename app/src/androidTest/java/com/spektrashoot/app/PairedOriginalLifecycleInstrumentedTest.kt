package com.spektrashoot.app

import android.content.Context
import android.net.Uri
import android.os.Environment
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.spektrashoot.app.library.CaptureAssetPolicy
import com.spektrashoot.app.library.DurableAssetStore
import com.spektrashoot.app.library.FilmRollDatabase
import com.spektrashoot.app.library.FilmRollRepository
import com.spektrashoot.app.library.FrameCommitResult
import com.spektrashoot.app.library.OrphanAssetPolicy
import com.spektrashoot.app.library.OrphanAssetReconciler
import com.spektrashoot.app.library.PhotoEntity
import com.spektrashoot.app.model.FilmRecipe
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * B01a — dual-original pair lifecycle on real Android Room + filesystem.
 *
 * JVM tests cover pure policies (CompanionPairPolicy, OrphanAssetPolicy,
 * PendingCapturePolicy.verifyRecoveryMetadata, RollTransfer v1/v2). This
 * instrumented test covers the Room/MediaStore-backed paths that cannot run
 * on JVM:
 *  1. copySingle accepts legacy v5 names (frame_<stamp>_orig.dng +
 *     frame_<stamp>_comp.jpg) and new names (<stem>_comp.jpg), preserves both
 *     files, records real SHA-256 for legacy null digest;
 *  2. copySingle rejects a same-stamp different-base companion with
 *     COMPANION_OWNERSHIP_UNVERIFIED and leaves the roll untouched;
 *  3. OrphanAssetReconciler includes rolled + unassigned companions in
 *     referenced paths, marks only the true orphan, never deletes (deleted=0);
 *  4. Room read failure (closed DB) skips reconciliation and writes no marker;
 *  5. backup/restore v2 preserves both durable files (original + companion).
 *
 * DEVICE_PENDING: requires a physical/emulated Android device.
 */
@RunWith(AndroidJUnit4::class)
class PairedOriginalLifecycleInstrumentedTest {

    private lateinit var context: Context
    private lateinit var db: FilmRollDatabase
    private lateinit var repo: FilmRollRepository
    private val cleanup = mutableListOf<File>()

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, FilmRollDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repo = FilmRollRepository(db, context)
        cleanup.clear()
    }

    @After
    fun tearDown() {
        runCatching { db.close() }
        cleanup.forEach { runCatching { if (it.isDirectory) it.deleteRecursively() else it.delete() } }
    }

    private fun durableRoot(): File =
        File(context.filesDir, CaptureAssetPolicy.ORIGINALS_SUBDIR).apply { mkdirs() }

    private fun markerDir(): File {
        val pictures = context.getExternalFilesDir(Environment.DIRECTORY_PICTURES)
        val primary = pictures?.let { File(it, CaptureAssetPolicy.ORIGINALS_SUBDIR) }
            ?: File(context.filesDir, CaptureAssetPolicy.ORIGINALS_SUBDIR)
        return File(primary, OrphanAssetPolicy.MARKER_SUBDIR)
    }

    private fun newDurableFile(dir: File, name: String, bytes: ByteArray): File =
        File(dir, name).apply { writeBytes(bytes) }

    @Test
    fun copySingleAcceptsLegacyV5PairPreservesBothFilesAndComputesRealDigest() = runBlocking {
        val root = durableRoot()
        val stamp = 12345L
        val orig = newDurableFile(root, "frame_${stamp}_orig.dng", ByteArray(64) { 5 })
        val comp = newDurableFile(root, "frame_${stamp}_comp.jpg", ByteArray(32) { 6 })
        cleanup += listOf(orig, comp)

        val rollId = "roll-legacy-${System.nanoTime()}"
        repo.createRoll(rollId, "legacy", "silver", 200, "35mm", null, capacity = 36)

        // Legacy row: sha256 unknown (null) must not be fabricated, but the new
        // copied row still computes the real SHA-256 from durable bytes.
        val photo = PhotoEntity(
            photoId = "p-legacy-${System.nanoTime()}",
            rollId = null,
            frameNumber = 0,
            originalAssetUri = orig.absolutePath,
            processedAssetUri = null,
            recipeSnapshotJson = "{}",
            captureTimestamp = 1L,
            renderStatus = "raw_only",
            sha256 = null,
            companionJpegAssetUri = comp.absolutePath
        )
        repo.insertSingle(photo)
        repo.copySingle(photo, rollId)

        val copied = repo.getPhotosByRoll(rollId).single()
        assertEquals(orig.absolutePath, copied.originalAssetUri)
        assertEquals(comp.absolutePath, copied.companionJpegAssetUri)
        assertEquals(DurableAssetStore.sha256Hex(orig), copied.sha256)
        assertTrue("original must be preserved", orig.isFile && orig.length() == 64L)
        assertTrue("companion must be preserved", comp.isFile && comp.length() == 32L)
        assertTrue(comp.readBytes().contentEquals(ByteArray(32) { 6 }))
    }

    @Test
    fun copySingleAcceptsNewPairNameAndRejectsSameStampDifferentBase() = runBlocking {
        val root = durableRoot()
        val orig = newDurableFile(root, "inst_new_${System.nanoTime()}.dng", ByteArray(48) { 1 })
        val compName = orig.nameWithoutExtension + "_comp.jpg"
        val comp = newDurableFile(root, compName, ByteArray(24) { 2 })
        cleanup += listOf(orig, comp)

        val rollId = "roll-new-${System.nanoTime()}"
        repo.createRoll(rollId, "new", "silver", 200, "35mm", null, capacity = 36)
        val photo = PhotoEntity(
            photoId = "p-new-${System.nanoTime()}",
            rollId = null,
            frameNumber = 0,
            originalAssetUri = orig.absolutePath,
            processedAssetUri = null,
            recipeSnapshotJson = "{}",
            captureTimestamp = 1L,
            renderStatus = "raw_only",
            sha256 = DurableAssetStore.sha256Hex(orig),
            companionJpegAssetUri = comp.absolutePath
        )
        repo.insertSingle(photo)
        repo.copySingle(photo, rollId)
        val copied = repo.getPhotosByRoll(rollId).single()
        assertEquals(comp.absolutePath, copied.companionJpegAssetUri)

        // Same stamp but different base/captureId -> ownership cannot be verified.
        val badOrig = newDurableFile(root, "inst_bad_${System.nanoTime()}_orig.dng", ByteArray(40) { 3 })
        val badComp = newDurableFile(root, "inst_other_${System.nanoTime()}_comp.jpg", ByteArray(20) { 4 })
        cleanup += listOf(badOrig, badComp)
        val badPhoto = PhotoEntity(
            photoId = "p-bad-${System.nanoTime()}",
            rollId = null,
            frameNumber = 0,
            originalAssetUri = badOrig.absolutePath,
            processedAssetUri = null,
            recipeSnapshotJson = "{}",
            captureTimestamp = 2L,
            renderStatus = "raw_only",
            sha256 = null,
            companionJpegAssetUri = badComp.absolutePath
        )
        repo.insertSingle(badPhoto)
        try {
            repo.copySingle(badPhoto, rollId)
            fail("expected COMPANION_OWNERSHIP_UNVERIFIED")
        } catch (e: IllegalStateException) {
            assertEquals("COMPANION_OWNERSHIP_UNVERIFIED", e.message)
        }
        assertEquals("rejected copy must not add a frame", 1, repo.getPhotosByRoll(rollId).size)
        assertTrue(badOrig.isFile && badComp.isFile)
    }

    @Test
    fun reconcilerIncludesRolledAndUnassignedCompanionsAndMarksOnlyTrueOrphan() = runBlocking {
        val root = durableRoot()
        val tag = System.nanoTime()
        val rolledOrig = newDurableFile(root, "inst_rolled_${tag}_orig.dng", ByteArray(48) { 1 })
        val rolledComp = newDurableFile(root, "inst_rolled_${tag}_comp.jpg", ByteArray(24) { 2 })
        val singleOrig = newDurableFile(root, "inst_single_${tag}.dng", ByteArray(48) { 3 })
        val singleComp = newDurableFile(root, "inst_single_${tag}_comp.jpg", ByteArray(24) { 4 })
        val orphan = newDurableFile(root, "inst_orphan_${tag}_orig.dng", ByteArray(56) { 5 })
        val orphanBytes = orphan.readBytes()
        cleanup += listOf(rolledOrig, rolledComp, singleOrig, singleComp, orphan)
        cleanup += File(markerDir(), OrphanAssetPolicy.markerName(orphan))

        val rollId = "roll-orphan-${tag}"
        repo.createRoll(rollId, "orphan", "silver", 200, "35mm", null, capacity = 36)
        val committed = repo.addPhotoToRoll(
            rollId = rollId,
            photoId = "p-rolled-${tag}",
            originalAssetUri = rolledOrig.absolutePath,
            processedAssetUri = null,
            recipeSnapshot = null,
            captureTimestamp = 1L,
            renderStatus = "raw_only",
            frozenRecipeJson = "{}",
            companionJpegAssetUri = rolledComp.absolutePath
        )
        assertTrue(committed is FrameCommitResult.Committed)

        repo.insertSingle(
            PhotoEntity(
                photoId = "p-single-${tag}",
                rollId = null,
                frameNumber = 0,
                originalAssetUri = singleOrig.absolutePath,
                processedAssetUri = null,
                recipeSnapshotJson = "{}",
                captureTimestamp = 2L,
                renderStatus = "raw_only",
                sha256 = null,
                companionJpegAssetUri = singleComp.absolutePath
            )
        )

        val report = OrphanAssetReconciler(context, repo).reconcile()
        val paths = report.orphans.map { it.path }.toSet()
        assertTrue("true orphan must be marked", paths.contains(orphan.absolutePath))
        assertFalse("rolled companion must not be orphan", paths.contains(rolledComp.absolutePath))
        assertFalse("unassigned companion must not be orphan", paths.contains(singleComp.absolutePath))
        assertFalse("rolled original must not be orphan", paths.contains(rolledOrig.absolutePath))
        assertFalse("unassigned original must not be orphan", paths.contains(singleOrig.absolutePath))
        assertEquals("deleted must always be 0", 0, report.deleted)
        assertTrue("orphan bytes must be untouched", orphanBytes.contentEquals(orphan.readBytes()))
        assertTrue(
            "marker must exist for true orphan",
            File(markerDir(), OrphanAssetPolicy.markerName(orphan)).isFile
        )
    }

    @Test
    fun reconcilerSkipsScanAndWritesNoMarkerWhenRoomReadFails() = runBlocking {
        val root = durableRoot()
        val tag = System.nanoTime()
        val orphan = newDurableFile(root, "inst_dbfail_${tag}_orig.dng", ByteArray(40) { 9 })
        cleanup += orphan
        val marker = File(markerDir(), OrphanAssetPolicy.markerName(orphan))
        cleanup += marker
        marker.delete()

        db.close()
        val report = OrphanAssetReconciler(context, repo).reconcile()

        assertTrue("DB read failure must not scan/mark", report.orphans.isEmpty())
        assertEquals(0, report.deleted)
        assertFalse("no marker may be written on DB failure", marker.exists())
        assertTrue("orphan file must remain intact", orphan.isFile && orphan.length() == 40L)
    }

    @Test
    fun backupRestoreV2PreservesBothOriginalAndCompanionFiles() = runBlocking {
        val root = durableRoot()
        val tag = System.nanoTime()
        val orig = newDurableFile(root, "inst_bk_${tag}_orig.dng", ByteArray(72) { 7 })
        val comp = newDurableFile(root, "inst_bk_${tag}_comp.jpg", ByteArray(36) { 8 })
        cleanup += listOf(orig, comp)

        val rollId = "roll-bk-${tag}"
        val recipeJson = FilmRecipe(recipeName = "B01a", filmFormatMm = 35f).toJsonString()
        repo.createRoll(rollId, "backup", "silver", 200, "35mm", null, capacity = 36)
        val committed = repo.addPhotoToRoll(
            rollId = rollId,
            photoId = "p-bk-${tag}",
            originalAssetUri = orig.absolutePath,
            processedAssetUri = null,
            recipeSnapshot = null,
            captureTimestamp = 1L,
            renderStatus = "raw_only",
            frozenRecipeJson = recipeJson,
            companionJpegAssetUri = comp.absolutePath
        )
        assertTrue(committed is FrameCommitResult.Committed)

        val backupFile = File(context.filesDir, "inst_bk_${tag}.neg").apply { createNewFile() }
        cleanup += backupFile
        repo.backup(rollId, Uri.fromFile(backupFile))
        assertTrue(backupFile.length() > 0L)

        val restoredId = repo.restore(Uri.fromFile(backupFile))
        cleanup += File(context.filesDir, "restored/$restoredId")
        val restoredPhotos = repo.getPhotosByRoll(restoredId)
        assertEquals(1, restoredPhotos.size)
        val rp = restoredPhotos.single()
        val rOrig = File(requireNotNull(rp.originalAssetUri))
        val rComp = File(requireNotNull(rp.companionJpegAssetUri))
        assertTrue("restored original must exist", rOrig.isFile && rOrig.length() == 72L)
        assertTrue("restored companion must exist", rComp.isFile && rComp.length() == 36L)
        assertTrue(rOrig.readBytes().contentEquals(orig.readBytes()))
        assertTrue(rComp.readBytes().contentEquals(comp.readBytes()))
        assertNotNull(rp.recipeSnapshotJson)
    }
}
