package com.spektrashoot.app

import com.spektrashoot.app.library.CaptureAssetPolicy
import com.spektrashoot.app.library.DurableAssetStore
import com.spektrashoot.app.library.DurableSaveResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * PR #16 independent review (CONDITIONALLY_APPROVED) — the two blocking findings:
 *
 * P0-01 Durable Asset Filename Collision:
 *   `CaptureAssetPolicy.persistentName()` = frame_${stamp}_${role}.${ext} with a
 *   millisecond stamp, and `DurableAssetStore` published with `temp.renameTo(target)`
 *   (overwrites on most systems). Two shots sharing a stamp/role, a retry, or two
 *   concurrent captures could silently destroy the first original.
 *
 * P1-02 Persistent Storage Location Identification:
 *   `save()` returned Success for ANY source not under `cacheRoot` — including
 *   `externalCacheDir` and other clearable temp roots — without persisting it.
 *
 * These tests fail (RED) against the current implementation and define the required
 * behavior. They use only the existing public API (no new production API needed to
 * state the behavior); the GREEN implementation adds pure helpers in
 * CaptureAssetPolicy and an atomic no-overwrite publish loop in DurableAssetStore.
 */
class DurableAssetStoreCollisionTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun payload(n: Int, seed: Int): ByteArray = ByteArray(n) { (it % 251 + seed).toByte() }

    private fun cacheDir(): File = tmp.newFolder("cache")
    private fun picturesDir(): File = tmp.newFolder("pictures")
    private fun filesDir(): File = tmp.newFolder("files")
    private fun externalCacheDir(): File = tmp.newFolder("external_cache")
    private fun otherTempDir(): File = tmp.newFolder("other_temp")

    private fun fileIn(dir: File, name: String, bytes: ByteArray): File =
        File(dir, name).apply { writeBytes(bytes) }

    private fun originals(pictures: File): File =
        File(pictures, CaptureAssetPolicy.ORIGINALS_SUBDIR).apply { mkdirs() }

    private fun successFile(result: DurableSaveResult): File =
        (result as DurableSaveResult.Success).file

    private fun save(source: File, cache: File, pictures: File?, stamp: Long, role: String = "orig"): DurableSaveResult =
        DurableAssetStore.save(source, cacheRoot = cache, externalPicturesRoot = pictures, role = role, stamp = stamp)

    // ---------- P0-01: filename collision / no overwrite ----------

    @Test
    fun `same stamp and role never overwrites an existing original`() {
        val cache = cacheDir()
        val pictures = picturesDir()
        val first = payload(2048, 1)
        val second = payload(2048, 2)
        val srcA = fileIn(cache, "a.jpg", first)
        val srcB = fileIn(cache, "b.jpg", second)

        val r1 = save(srcA, cache, pictures, 555L)
        val r2 = save(srcB, cache, pictures, 555L)

        assertTrue("first save must succeed", r1 is DurableSaveResult.Success)
        assertTrue("second save must succeed", r2 is DurableSaveResult.Success)
        val f1 = successFile(r1)
        val f2 = successFile(r2)
        assertTrue("two shots must never share a URI (was: $f1 == $f2)", f1.absolutePath != f2.absolutePath)
        assertEquals("preferred name is used first", "frame_555_orig.jpg", f1.name)
        assertEquals("collision reallocates a numbered name", "frame_555_orig_1.jpg", f2.name)
        assertTrue("first original must be byte-exact", first.contentEquals(f1.readBytes()))
        assertTrue("second original must be byte-exact", second.contentEquals(f2.readBytes()))
    }

    @Test
    fun `concurrent captures with same stamp never share a URI`() {
        val cache = cacheDir()
        val pictures = picturesDir()
        val n = 8
        val payloads = (0 until n).map { payload(1024 + it, it) }
        val sources = (0 until n).map { i -> fileIn(cache, "c$i.jpg", payloads[i]) }
        val start = CountDownLatch(1)
        val done = CountDownLatch(n)
        val results = java.util.Collections.synchronizedList(mutableListOf<DurableSaveResult>())

        (0 until n).map { i ->
            Thread {
                start.await()
                results.add(save(sources[i], cache, pictures, 9000L))
                done.countDown()
            }.apply { start() }
        }
        start.countDown()
        assertTrue("all workers must finish", done.await(30, TimeUnit.SECONDS))

        assertEquals("all $n concurrent saves must succeed", n, results.size)
        assertTrue("every result must be Success", results.all { it is DurableSaveResult.Success })
        val paths = results.map { successFile(it).absolutePath }.toSet()
        assertEquals("no two concurrent captures may share a URI", n, paths.size)
        val originalsDir = originals(pictures)
        val savedBytes = originalsDir.listFiles()!!.map { it.readBytes() }
        payloads.forEach { p ->
            assertEquals("each payload must be present exactly once", 1, savedBytes.count { it.contentEquals(p) })
        }
        assertFalse("no partial temp files left", originalsDir.listFiles()!!.any { it.name.endsWith(".partial") })
    }

    @Test
    fun `retry with same stamp keeps previous successful output`() {
        val cache = cacheDir()
        val pictures = picturesDir()
        val bytes = payload(512, 3)
        val source = fileIn(cache, "retry.jpg", bytes)

        val r1 = save(source, cache, pictures, 7000L)
        val r2 = save(source, cache, pictures, 7000L) // retry / reprocess

        assertTrue(r1 is DurableSaveResult.Success)
        assertTrue(r2 is DurableSaveResult.Success)
        val f1 = successFile(r1)
        val f2 = successFile(r2)
        assertTrue("retry must not reuse the same URI", f1.absolutePath != f2.absolutePath)
        assertTrue("previous successful output must remain intact", bytes.contentEquals(f1.readBytes()))
        assertTrue("retry output must also be intact", bytes.contentEquals(f2.readBytes()))
    }

    @Test
    fun `collision reallocates name and preserves dng extension`() {
        val cache = cacheDir()
        val pictures = picturesDir()
        val dir = originals(pictures)
        val preexisting = payload(256, 9)
        fileIn(dir, "frame_777_orig.dng", preexisting)
        val rawBytes = payload(256, 10)
        val source = fileIn(cache, "capture.dng", rawBytes)

        val result = save(source, cache, pictures, 777L)

        assertTrue(result is DurableSaveResult.Success)
        val f = successFile(result)
        assertEquals("frame_777_orig_1.dng", f.name)
        assertTrue("RAW/DNG extension must be preserved", f.name.endsWith(".dng"))
        assertTrue("pre-existing DNG must be untouched", preexisting.contentEquals(File(dir, "frame_777_orig.dng").readBytes()))
        assertTrue("new DNG must be byte-exact", rawBytes.contentEquals(f.readBytes()))
    }

    @Test
    fun `multiple existing alternates are all skipped without overwriting`() {
        val cache = cacheDir()
        val pictures = picturesDir()
        val dir = originals(pictures)
        val existing = mutableMapOf<String, ByteArray>()
        listOf("frame_800_orig.jpg", "frame_800_orig_1.jpg", "frame_800_orig_2.jpg").forEachIndexed { i, name ->
            val b = payload(128, 20 + i)
            fileIn(dir, name, b)
            existing[name] = b
        }
        val bytes = payload(128, 30)
        val source = fileIn(cache, "d.jpg", bytes)

        val result = save(source, cache, pictures, 800L)

        assertTrue(result is DurableSaveResult.Success)
        assertEquals("frame_800_orig_3.jpg", successFile(result).name)
        existing.forEach { (name, b) ->
            assertTrue("$name must survive", b.contentEquals(File(dir, name).readBytes()))
        }
    }

    @Test
    fun `publish does not overwrite a target created by another writer during copy`() {
        val cache = cacheDir()
        val pictures = picturesDir()
        val dir = originals(pictures)
        val ours = payload(256, 4)
        val theirs = payload(256, 5)
        val source = fileIn(cache, "race.jpg", ours)

        val result = DurableAssetStore.save(
            source, cache, pictures, "orig", 8800L,
            copyFaultHook = { _ -> fileIn(dir, "frame_8800_orig.jpg", theirs) }
        )

        assertTrue("must succeed by reallocating the name", result is DurableSaveResult.Success)
        val f = successFile(result)
        assertTrue("must not have reused the contested name", f.name != "frame_8800_orig.jpg")
        assertTrue("other writer's file must be intact", theirs.contentEquals(File(dir, "frame_8800_orig.jpg").readBytes()))
        assertTrue("our output must be intact", ours.contentEquals(f.readBytes()))
    }

    // ---------- P1-02: persistent storage location identification ----------

    @Test
    fun `externalCacheDir source is persisted instead of passing through`() {
        val cache = cacheDir()
        val pictures = picturesDir()
        val externalCache = externalCacheDir() // NOT under internal cacheRoot
        val bytes = payload(1024, 6)
        val source = fileIn(externalCache, "cleared_by_system.jpg", bytes)

        val result = save(source, cache, pictures, 9100L)

        assertTrue("clearable temp source must still be persisted", result is DurableSaveResult.Success)
        val f = successFile(result)
        assertEquals(
            "must land in the allowed originals dir, not the external cache",
            File(pictures, CaptureAssetPolicy.ORIGINALS_SUBDIR).absolutePath,
            f.parentFile!!.absolutePath
        )
        assertTrue("external cache source path must not be returned as durable", f.absolutePath != source.absolutePath)
        assertTrue(bytes.contentEquals(f.readBytes()))
    }

    @Test
    fun `unrelated temp directory source is persisted before commit`() {
        val cache = cacheDir()
        val pictures = picturesDir()
        val otherTemp = otherTempDir()
        val bytes = payload(768, 7)
        val source = fileIn(otherTemp, "tmp.bin.jpg", bytes)

        val result = save(source, cache, pictures, 9200L)

        assertTrue(result is DurableSaveResult.Success)
        val f = successFile(result)
        assertEquals(
            File(pictures, CaptureAssetPolicy.ORIGINALS_SUBDIR).absolutePath,
            f.parentFile!!.absolutePath
        )
        assertTrue(bytes.contentEquals(f.readBytes()))
    }

    @Test
    fun `file inside allowed persistent Pictures root passes through unchanged`() {
        val cache = cacheDir()
        val pictures = picturesDir() // allowed root by itself
        val bytes = payload(256, 8)
        val source = fileIn(pictures, "already_durable.jpg", bytes)

        val result = save(source, cache, pictures, 9300L)

        assertTrue(result is DurableSaveResult.Success)
        assertEquals("already-durable file must pass through with no copy", source.absolutePath, successFile(result).absolutePath)
    }

    @Test
    fun `file inside app filesDir persistent subdir passes through unchanged`() {
        val cache = cacheDir()
        val files = filesDir()
        val dir = File(files, CaptureAssetPolicy.ORIGINALS_SUBDIR).apply { mkdirs() }
        val bytes = payload(256, 11)
        val source = fileIn(dir, "already_durable_2.jpg", bytes)

        val result = DurableAssetStore.save(
            source, cache, null, "orig", 9400L, appFilesRoot = files
        )

        assertTrue(result is DurableSaveResult.Success)
        assertEquals(source.absolutePath, successFile(result).absolutePath)
    }

    @Test
    fun `temp source with no persistent root available fails explicitly`() {
        val cache = cacheDir()
        val externalCache = externalCacheDir()
        val source = fileIn(externalCache, "no_root.jpg", payload(256, 12))

        val result = save(source, cache, null, 9500L)

        assertTrue("must be an explicit Failure, never a temp-path Success", result is DurableSaveResult.Failure)
        assertEquals(DurableAssetStore.REASON_EXTERNAL_UNAVAILABLE, (result as DurableSaveResult.Failure).reason)
        assertTrue("source must be preserved for retry", source.exists())
        assertFalse("temp source must never be committable", DurableAssetStore.canCommit(result, cache))
    }
}
