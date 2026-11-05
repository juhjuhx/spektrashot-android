package com.spektrashoot.app.library

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class DurableAssetStoreTest {

    @Test
    fun cacheAssetIsCopiedToInternalDurableStorageWhenExternalStorageIsUnavailable() {
        val root = Files.createTempDirectory("durable-asset-test").toFile()
        try {
            val cache = File(root, "cache").apply { mkdirs() }
            val source = File(cache, "camera_captures/frame_001.jpg").apply {
                parentFile?.mkdirs()
            }
            val bytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 11, 22, 33, 0xFF.toByte(), 0xD9.toByte())
            source.writeBytes(bytes)
            val appFiles = File(root, "app-files")
            val store = DurableAssetStore(
                cacheRoot = cache,
                externalPicturesRoot = null,
                appFilesRoot = appFiles,
                clock = { 42L },
                idGenerator = { "test-id" }
            )

            val result = store.persist(source, role = "orig")

            assertTrue(result is DurableAssetStore.Result.Stored)
            val persisted = (result as DurableAssetStore.Result.Stored).file
            assertNotEquals(source.canonicalFile, persisted.canonicalFile)
            assertFalse(CaptureAssetPolicy.isUnderCache(persisted, cache))
            assertArrayEquals(bytes, persisted.readBytes())
            assertTrue("The source must remain recoverable until the durable copy succeeds", source.exists())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun failedCopyReturnsFailureAndLeavesCacheSourceRecoverable() {
        val root = Files.createTempDirectory("durable-asset-failure-test").toFile()
        try {
            val cache = File(root, "cache").apply { mkdirs() }
            val source = File(cache, "camera_captures/frame_002.jpg").apply {
                parentFile?.mkdirs()
            }
            val bytes = byteArrayOf(1, 3, 5, 7)
            source.writeBytes(bytes)
            val externalIsFile = File(root, "external-is-file").apply { writeText("block") }
            val appFilesIsFile = File(root, "app-files-is-file").apply { writeText("block") }
            val store = DurableAssetStore(
                cacheRoot = cache,
                externalPicturesRoot = externalIsFile,
                appFilesRoot = appFilesIsFile,
                clock = { 43L },
                idGenerator = { "test-id" }
            )

            val result = store.persist(source, role = "orig")

            assertTrue(result is DurableAssetStore.Result.Failed)
            assertTrue((result as DurableAssetStore.Result.Failed).reason.isNotBlank())
            assertTrue(source.exists())
            assertArrayEquals(bytes, source.readBytes())
        } finally {
            root.deleteRecursively()
        }
    }
}
