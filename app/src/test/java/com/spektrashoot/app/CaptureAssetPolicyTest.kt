package com.spektrashoot.app

import com.spektrashoot.app.library.CaptureAssetPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class CaptureAssetPolicyTest {

    @Test
    fun `file under cacheDir is detected`() {
        val cache = File("/data/user/0/com.spektrashoot/cache")
        val captured = File(cache, "camera_captures/spektra_raw_123.jpg")
        assertTrue(CaptureAssetPolicy.isUnderCache(captured, cache))
    }

    @Test
    fun `file under external persistent dir is NOT under cacheDir`() {
        val cache = File("/data/user/0/com.spektrashoot/cache")
        val external = File("/storage/emulated/0/Android/data/com.spektrashoot/files/Pictures")
        val original = File(external, "SpektraShot/originals/frame_1_orig.jpg")
        assertFalse(CaptureAssetPolicy.isUnderCache(original, cache))
    }

    @Test
    fun `sibling path with same prefix is not inside cacheDir`() {
        // /cache_evil 不該被 /cache 誤判為子目錄
        val cache = File("/data/user/0/com.spektrashoot/cache")
        val evil = File("/data/user/0/com.spektrashoot/cache_evil/x.jpg")
        assertFalse(CaptureAssetPolicy.isUnderCache(evil, cache))
    }

    @Test
    fun `cacheDir root itself counts as under cache`() {
        val cache = File("/data/user/0/com.spektrashoot/cache")
        assertTrue(CaptureAssetPolicy.isUnderCache(cache, cache))
    }

    @Test
    fun `persistent dir uses the SpektraShot originals subdir`() {
        val external = File("/storage/emulated/0/Android/data/com.spektrashoot/files/Pictures")
        val dir = CaptureAssetPolicy.persistentDir(external)
        assertEquals(File(external, "SpektraShot/originals").path, dir.path)
    }

    @Test
    fun `jpeg filename keeps jpg extension and role`() {
        val src = File("/cache/spektra_raw_1.jpg")
        assertEquals("frame_999_orig.jpg", CaptureAssetPolicy.persistentName(src, 999L, "orig"))
        assertEquals("frame_999_proc.jpg", CaptureAssetPolicy.persistentName(src, 999L, "proc"))
    }

    @Test
    fun `dng filename keeps dng extension - must not become jpg`() {
        // RAW/DNG 產品需求：絕對不可把 .dng 改成 .jpg 冒充
        val src = File("/cache/spektra_raw_1.dng")
        assertEquals("frame_555_orig.dng", CaptureAssetPolicy.persistentName(src, 555L, "orig"))
        assertTrue(CaptureAssetPolicy.persistentName(src, 555L).endsWith(".dng"))
    }

    @Test
    fun `filename without extension has no trailing dot`() {
        val src = File("/cache/noext")
        assertEquals("frame_1_orig", CaptureAssetPolicy.persistentName(src, 1L, "orig"))
    }

    @Test
    fun `resolveTarget combines dir and name`() {
        val external = File("/Pictures")
        val src = File("/cache/spektra_raw_1.dng")
        val target = CaptureAssetPolicy.resolveTarget(external, src, 42L, "orig")
        assertEquals(File("/Pictures/SpektraShot/originals/frame_42_orig.dng").path, target.path)
    }

    // ---------- PR #16 P0-01 / P1-02: pure helpers (RED until production API exists) ----------

    @Test
    fun `alternateName inserts attempt before jpg extension`() {
        assertEquals("frame_1_orig_1.jpg", CaptureAssetPolicy.alternateName("frame_1_orig.jpg", 1))
        assertEquals("frame_1_orig_7.jpg", CaptureAssetPolicy.alternateName("frame_1_orig.jpg", 7))
    }

    @Test
    fun `alternateName preserves dng extension`() {
        assertEquals("frame_1_orig_2.dng", CaptureAssetPolicy.alternateName("frame_1_orig.dng", 2))
    }

    @Test
    fun `alternateName handles a name without extension`() {
        assertEquals("frame_1_orig_3", CaptureAssetPolicy.alternateName("frame_1_orig", 3))
    }

    @Test
    fun `alternateName keeps dots inside the base name intact`() {
        assertEquals("frame_1.2_orig_1.jpg", CaptureAssetPolicy.alternateName("frame_1.2_orig.jpg", 1))
    }

    @Test
    fun `isUnderPersistentRoot accepts a file in an allowed durable root`() {
        val pictures = File("/storage/emulated/0/Android/data/com.spektrashoot/files/Pictures")
        val file = File(pictures, "SpektraShot/originals/frame_1_orig.jpg")
        assertTrue(CaptureAssetPolicy.isUnderPersistentRoot(file, listOf(pictures)))
    }

    @Test
    fun `isUnderPersistentRoot accepts a file in the second allowed root`() {
        val pictures = File("/storage/emulated/0/Android/data/com.spektrashoot/files/Pictures")
        val files = File("/data/user/0/com.spektrashoot/files")
        val file = File(files, "SpektraShot/originals/frame_1_orig.jpg")
        assertTrue(CaptureAssetPolicy.isUnderPersistentRoot(file, listOf(pictures, files)))
    }

    @Test
    fun `isUnderPersistentRoot rejects externalCacheDir and sibling prefix`() {
        val pictures = File("/storage/emulated/0/Android/data/com.spektrashoot/files/Pictures")
        val externalCache = File("/storage/emulated/0/Android/data/com.spektrashoot/cache")
        val evil = File("/storage/emulated/0/Android/data/com.spektrashoot/files/Pictures_evil/x.jpg")
        assertFalse(CaptureAssetPolicy.isUnderPersistentRoot(File(externalCache, "a.jpg"), listOf(pictures)))
        assertFalse(CaptureAssetPolicy.isUnderPersistentRoot(evil, listOf(pictures)))
    }

    @Test
    fun `isUnderPersistentRoot rejects when no allowed roots exist`() {
        assertFalse(CaptureAssetPolicy.isUnderPersistentRoot(File("/cache/a.jpg"), emptyList()))
    }
}
