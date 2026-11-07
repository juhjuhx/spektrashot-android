package com.spektrashoot.app

import com.spektrashoot.app.library.CaptureContextPolicy
import com.spektrashoot.app.library.DurableAssetStore
import com.spektrashoot.app.library.DurableSaveResult
import com.spektrashoot.app.library.PendingCapturePolicy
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
 * B-05 — Pending Capture 持久區（純 JVM，使用真實 DurableAssetStore）。
 *
 * 覆蓋：Frame Commit 被拒/process death 時原圖先永久保存、不覆寫既有檔、
 * orphan 對帳能發現、不自動改投他卷、不自動刪除、metadata 可供認領/匯出、
 * 暫存清除後仍存在。
 */
class PendingCaptureTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun src(cache: File, name: String, bytes: ByteArray): File =
        File(cache, name).apply { writeBytes(bytes) }

    private fun savePending(source: File, cache: File, pictures: File, files: File, stamp: Long): DurableSaveResult =
        DurableAssetStore.save(
            source = source,
            cacheRoot = cache,
            externalPicturesRoot = pictures,
            role = "pending",
            stamp = stamp,
            appFilesRoot = files,
            targetDirOverride = File(pictures, PendingCapturePolicy.PENDING_SUBDIR)
        )

    @Test
    fun `rejected capture original is persisted outside cacheDir`() {
        val cache = tmp.newFolder("cache")
        val pictures = tmp.newFolder("pictures")
        val files = tmp.newFolder("files")
        val bytes = ByteArray(2048) { (it % 251).toByte() }
        val source = src(cache, "spektra_raw_1.jpg", bytes)

        val r = savePending(source, cache, pictures, files, 9_000L)
        assertTrue(r is DurableSaveResult.Success)
        val durable = (r as DurableSaveResult.Success).file
        assertTrue(durable.exists())
        assertTrue("must be under the pending dir, was: ${durable.absolutePath}",
            durable.absolutePath.contains("pending_captures"))
        assertFalse("must NOT be under cacheDir anymore",
            durable.absolutePath.startsWith(cache.absolutePath))
        assertTrue("bytes must survive", bytes.contentEquals(durable.readBytes()))
    }

    @Test
    fun `pending save never overwrites an existing pending file`() {
        val cache = tmp.newFolder("cache2")
        val pictures = tmp.newFolder("pictures2")
        val files = tmp.newFolder("files2")
        val pending = File(pictures, PendingCapturePolicy.PENDING_SUBDIR).apply { mkdirs() }
        val preexisting = File(pending, "frame_9000_pending.jpg").apply { writeBytes(ByteArray(16) { 1 }) }
        val source = src(cache, "a.jpg", ByteArray(32) { 2 })

        val r = savePending(source, cache, pictures, files, 9_000L)
        assertTrue(r is DurableSaveResult.Success)
        val durable = (r as DurableSaveResult.Success).file
        assertTrue("existing original must stay intact", ByteArray(16) { 1 }.contentEquals(preexisting.readBytes()))
        assertTrue("new capture must get a different path", durable.absolutePath != preexisting.absolutePath)
    }

    @Test
    fun `pending capture is discoverable by orphan reconciliation`() {
        val cache = tmp.newFolder("cache3")
        val pictures = tmp.newFolder("pictures3")
        val files = tmp.newFolder("files3")
        val source = src(cache, "b.jpg", ByteArray(64) { 3 })
        val r = savePending(source, cache, pictures, files, 10_000L)
        val durable = (r as DurableSaveResult.Success).file
        val pendingDir = durable.parentFile!!

        val report = com.spektrashoot.app.library.OrphanAssetPolicy.reconcile(
            persistentRoots = listOf(pendingDir),
            referencedPaths = emptySet(), // 沒有 Room row（Commit 被拒）
            markerDir = File(pendingDir, com.spektrashoot.app.library.OrphanAssetPolicy.MARKER_SUBDIR)
        )
        assertEquals("pending capture must be found as a recoverable orphan", 1, report.orphans.size)
        assertEquals(durable.absolutePath, report.orphans.first().path)
        assertEquals(0, report.deleted)
        assertTrue(durable.exists())
    }

    @Test
    fun `pending capture survives cache clearing`() {
        val cache = tmp.newFolder("cache4")
        val pictures = tmp.newFolder("pictures4")
        val files = tmp.newFolder("files4")
        val bytes = ByteArray(128) { 4 }
        val source = src(cache, "c.jpg", bytes)
        val durable = (savePending(source, cache, pictures, files, 11_000L) as DurableSaveResult.Success).file
        // 模擬系統清 cache
        cache.listFiles()?.forEach { it.delete() }
        assertTrue("原圖仍在持久區", durable.exists())
        assertTrue(bytes.contentEquals(durable.readBytes()))
    }

    @Test
    fun `metadata carries claimable and recovery info from frozen context`() {
        val ctx = CaptureContextPolicy.freeze(
            mode = CaptureContextPolicy.Mode.FILM_ROLL,
            rollId = "卷A📷", photoId = "capture_東京_1_id",
            recipeSignature = "portra_400", cameraId = "0", lensId = "0",
            capturedAtMs = 12_000L
        )
        val json = PendingCapturePolicy.metadata(
            originalPath = "/pictures/pending/frame_1_pending.jpg",
            sizeBytes = 2048,
            photoId = ctx.photoId, mode = ctx.mode.name, rollId = ctx.rollId,
            recipeSignature = ctx.recipeSignature, cameraId = ctx.cameraId,
            lensId = ctx.lensId, capturedAtMs = ctx.capturedAtMs,
            reason = "TARGET_ROLL_FULL_OR_NOT_EXPOSABLE"
        )
        assertTrue(json.contains("\"kind\":\"PENDING_CAPTURE\""))
        assertTrue(json.contains("\"claimable\":true"))
        assertTrue(json.contains("\"reassociateable\":true"))
        assertTrue(json.contains("\"exportable\":true"))
        assertTrue(json.contains("MARK_ONLY_NO_DELETE"))
        assertTrue(json.contains("卷A📷"))
        assertTrue(json.contains("capture_東京_1_id"))
        assertTrue(json.contains("TARGET_ROLL_FULL_OR_NOT_EXPOSABLE"))
        assertFalse("must never request deletion", json.contains("DELETE_ORIGINAL"))
    }

    @Test
    fun `metadata file is never treated as an original candidate`() {
        val pending = tmp.newFolder("pictures5", "SpektraShot", "pending_captures")
        val original = File(pending, "frame_1_pending.jpg").apply { writeBytes(ByteArray(32) { 5 }) }
        File(pending, PendingCapturePolicy.metadataName(original)).apply { writeText("{}") }
        val report = com.spektrashoot.app.library.OrphanAssetPolicy.reconcile(
            persistentRoots = listOf(pending),
            referencedPaths = emptySet(),
            markerDir = File(pending, com.spektrashoot.app.library.OrphanAssetPolicy.MARKER_SUBDIR)
        )
        assertEquals("only the real original is a candidate", 1, report.orphans.size)
        assertEquals(original.name, File(report.orphans.first().path).name)
    }

    @Test
    fun `rejected capture never auto-redirects to another roll`() {
        // 純政策層：commitDecision 對已滿的 A 回 A 且 preserveOriginal，
        // 不會回 B（不自動改投他卷）。
        val ctx = CaptureContextPolicy.freeze(
            CaptureContextPolicy.Mode.FILM_ROLL, "A", "c1", "r", "0", "0", 1L)
        val d = CaptureContextPolicy.commitDecision(ctx, mapOf(
            "A" to CaptureContextPolicy.RollState("A", com.spektrashoot.app.library.FilmRollStatus.FULL, 0),
            "B" to CaptureContextPolicy.RollState("B", com.spektrashoot.app.library.FilmRollStatus.NEW, 36)
        ))
        assertFalse(d.allowed)
        assertEquals("A", d.rollId)
        assertTrue(d.preserveOriginal)
    }

    @Test
    fun `writeMetadataSafely writes via temp file and atomic rename, preserves content`() {
        val dir = tmp.newFolder("safe_meta")
        val target = File(dir, "photo_1.pending.json")
        val content = "{\"test\":true,\"msg\":\"hello\"}"
        val result = PendingCapturePolicy.writeMetadataSafely(target, content)
        assertNotNull(result)
        assertTrue(target.exists())
        assertEquals(content, target.readText())
        // temp file must have been cleaned up
        val tmpFiles = dir.listFiles { _, name -> name.contains(".tmp_") }
        assertTrue(tmpFiles.isNullOrEmpty())
    }

    @Test
    fun `writeMetadataSafely refuses to overwrite if target already exists`() {
        val dir = tmp.newFolder("safe_meta_exists")
        val target = File(dir, "preexisting.pending.json").apply { writeText("original_content") }
        val result = PendingCapturePolicy.writeMetadataSafely(target, "new_content")
        assertNull("must refuse to overwrite preexisting metadata", result)
        assertEquals("original_content", target.readText())
    }

    @Test
    fun `metadata serialization handles special characters quotes newlines control chars and unicode`() {
        val specialRoll = "Roll\\\"With'Special\n\t\u0000\u001f\u2728\u6771\u4eac"
        val specialPhoto = "Photo_\"Quote\"_\\Slash_\r\nNewLine"
        val specialReason = "Error: \"Disk Full\" / \\Path\\\t\u0008\u000c"
        val json = PendingCapturePolicy.metadata(
            originalPath = "/path/to/test.jpg",
            sizeBytes = 1234L,
            photoId = specialPhoto,
            mode = "FILM_ROLL",
            rollId = specialRoll,
            recipeSignature = "recipe_sig",
            cameraId = "0",
            lensId = null,
            capturedAtMs = 5000L,
            reason = specialReason
        )
        // Must parse as valid JSON
        val obj = org.json.JSONObject(json)
        assertEquals("PENDING_CAPTURE", obj.getString("kind"))
        assertEquals(specialPhoto, obj.getString("photoId"))
        assertEquals(specialRoll, obj.getString("rollId"))
        assertEquals(specialReason, obj.getString("reason"))
        assertEquals(1234L, obj.getLong("sizeBytes"))
        assertTrue(obj.getBoolean("claimable"))
        assertTrue(obj.getBoolean("reassociateable"))
        assertTrue(obj.getBoolean("exportable"))
    }

    @Test
    fun `pending save result distinguishes durable with metadata, unindexed and failed`() {
        val dummyFile = File(tmp.root, "orig.jpg")
        val dummyMeta = File(tmp.root, "orig.jpg.pending.json")

        val s1: PendingCapturePolicy.PendingSaveResult =
            PendingCapturePolicy.PendingSaveResult.DurableWithMetadata(dummyFile, dummyMeta)
        assertTrue(s1.isSuccess)
        assertEquals("RECOVERABLE_PENDING", s1.status)

        val s2: PendingCapturePolicy.PendingSaveResult =
            PendingCapturePolicy.PendingSaveResult.DurableUnindexed(dummyFile, "DISK_ERROR")
        assertFalse(s2.isSuccess)
        assertEquals("DURABLE_UNINDEXED", s2.status)
        assertFalse("unindexed must NOT be reported as recoverable pending", s2.status == "RECOVERABLE_PENDING")

        val s3: PendingCapturePolicy.PendingSaveResult =
            PendingCapturePolicy.PendingSaveResult.DurableSaveFailed("PERMISSION_DENIED")
        assertFalse(s3.isSuccess)
        assertEquals("DURABLE_SAVE_FAILED", s3.status)
    }
}
