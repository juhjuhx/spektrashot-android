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

/**
 * R9 Unified Integration / INT-01 — selective port of Luna PR #12 durability:
 * temp-file + fsync + SHA-256 + source-length recheck + atomic rename + filesDir fallback,
 * all kept INSIDE the mainline `DurableAssetStore.save()` contract.
 *
 * 9 fault vectors (m08000 §6): copy interrupted / zero-byte output / length mismatch /
 * source modified / dest unwritable / storage full / process death before commit /
 * restart with missing file / large-file sync cost. `copyFaultHook` is a test-only seam
 * injected after fsync, before SHA re-verify + rename; production always passes null.
 *
 * These tests MUST fail (RED) until `DurableAssetStore.save()` accepts `appFilesRoot`
 * and `copyFaultHook`, and implements the hardened copy path.
 */
class DurableAssetStoreDurabilityTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun cacheDir(): File = tmp.newFolder("cache")
    private fun picturesDir(): File = tmp.newFolder("pictures")
    private fun filesDir(): File = tmp.newFolder("files")
    private fun payload(n: Int, seed: Int): ByteArray = ByteArray(n) { (it % 251 + seed).toByte() }

    private fun cacheFile(cache: File, name: String, bytes: ByteArray): File =
        File(cache, name).apply { writeBytes(bytes) }

    private fun resultFile(result: DurableSaveResult): File? = when (result) {
        is DurableSaveResult.Success -> result.file
        is DurableSaveResult.Failure -> null
    }

    @Test
    fun `filesDir fallback persists when external Pictures root is null`() {
        val cache = cacheDir()
        val bytes = payload(1024, 1)
        val source = cacheFile(cache, "orig.jpg", bytes)
        val files = filesDir()

        val result = DurableAssetStore.save(
            source, cache, null, "orig", 100L,
            appFilesRoot = files
        )

        assertTrue("filesDir 必須能接手外部 Pictures 為 null 的情況", result is DurableSaveResult.Success)
        val target = resultFile(result)!!
        assertEquals(
            "應落在 app filesDir/SpektraShot/originals",
            File(files, CaptureAssetPolicy.ORIGINALS_SUBDIR).absolutePath,
            target.parentFile!!.absolutePath
        )
        assertTrue(target.exists())
        assertEquals(bytes.size.toLong(), target.length())
        assertTrue("內容必須逐位元組一致（SHA-256 驗證通過）", bytes.contentEquals(target.readBytes()))
        assertTrue(DurableAssetStore.canCommit(result, cache))
    }

    @Test
    fun `large file is copied with bounded buffer and byte exact content`() {
        val cache = cacheDir()
        val pictures = picturesDir()
        val bytes = payload(1_500_000, 7) // > 128KB buffer ×11
        val source = cacheFile(cache, "large.dng", bytes)

        val result = DurableAssetStore.save(source, cache, pictures, "orig", 101L)

        assertTrue(result is DurableSaveResult.Success)
        val target = resultFile(result)!!
        assertTrue("DNG 副檔名保留", target.name.endsWith(".dng"))
        assertEquals(bytes.size.toLong(), target.length())
        assertTrue("大檔案內容不得失真", bytes.contentEquals(target.readBytes()))
    }

    @Test
    fun `source modified during copy is rejected and never committed`() {
        val cache = cacheDir()
        val pictures = picturesDir()
        val bytes = payload(2048, 3)
        val source = cacheFile(cache, "changing.jpg", bytes)
        val persistent = File(pictures, CaptureAssetPolicy.ORIGINALS_SUBDIR)

        val result = DurableAssetStore.save(
            source, cache, pictures, "orig", 102L,
            copyFaultHook = { _ -> source.appendBytes(ByteArray(32) { 9 }) }
        )

        assertTrue("來源在複製期間改變必須明確失敗", result is DurableSaveResult.Failure)
        assertEquals("不得回傳可 Commit 的檔案", null, resultFile(result))
        assertTrue("來源檔必須保留供重試", source.exists())
        assertTrue(
            "不得留下被誤當成已提交的成品",
            persistent.listFiles()?.none { it.name == "frame_102_orig.jpg" } ?: true
        )
    }

    @Test
    fun `temp file corruption is detected by SHA-256 re-read`() {
        val cache = cacheDir()
        val pictures = picturesDir()
        val bytes = payload(4096, 5)
        val source = cacheFile(cache, "corrupt.jpg", bytes)
        val persistent = File(pictures, CaptureAssetPolicy.ORIGINALS_SUBDIR)

        val result = DurableAssetStore.save(
            source, cache, pictures, "orig", 103L,
            copyFaultHook = { temp -> temp.writeBytes(ByteArray(64) { 1 }) }
        )

        assertTrue("暫存檔內容被毀損必須由 SHA-256 擋下", result is DurableSaveResult.Failure)
        assertEquals(null, resultFile(result))
        assertTrue(
            "失敗後不得留下 partial 或成品",
            persistent.listFiles()?.none { it.name.endsWith(".partial") || it.name == "frame_103_orig.jpg" } ?: true
        )
    }

    @Test
    fun `zero byte temp output is never a success`() {
        val cache = cacheDir()
        val pictures = picturesDir()
        val bytes = payload(512, 11)
        val source = cacheFile(cache, "zero.jpg", bytes)

        val result = DurableAssetStore.save(
            source, cache, pictures, "orig", 104L,
            copyFaultHook = { temp -> temp.writeBytes(ByteArray(0)) }
        )

        assertTrue(result is DurableSaveResult.Failure)
        assertEquals(null, resultFile(result))
        assertTrue("來源不得刪除", source.exists())
    }

    @Test
    fun `success leaves no temp or partial files behind`() {
        val cache = cacheDir()
        val pictures = picturesDir()
        val persistent = File(pictures, CaptureAssetPolicy.ORIGINALS_SUBDIR)
        val source = cacheFile(cache, "clean.jpg", payload(256, 2))

        val result = DurableAssetStore.save(source, cache, pictures, "orig", 105L)

        assertTrue(result is DurableSaveResult.Success)
        val files = persistent.listFiles()?.toList() ?: emptyList()
        assertEquals("持久目錄應只剩一個已發布成品", 1, files.size)
        assertFalse("不得殘留 .partial 暫存檔", files.any { it.name.endsWith(".partial") })
        assertEquals("frame_105_orig.jpg", files[0].name)
    }

    @Test
    fun `atomic rename keeps final name invisible until publish succeeds`() {
        val cache = cacheDir()
        val pictures = picturesDir()
        val persistent = File(pictures, CaptureAssetPolicy.ORIGINALS_SUBDIR)
        val source = cacheFile(cache, "atomic.jpg", payload(256, 4))
        var finalNameSeenDuringCopy = true

        val result = DurableAssetStore.save(
            source, cache, pictures, "orig", 106L,
            copyFaultHook = { _ ->
                finalNameSeenDuringCopy = persistent.listFiles()?.any {
                    it.name == "frame_106_orig.jpg"
                } ?: false
            }
        )

        assertTrue(result is DurableSaveResult.Success)
        assertFalse("rename 之前不得出現最終檔名（半成品不可見）", finalNameSeenDuringCopy)
    }

    @Test
    fun `exception during publish yields failure and cleans temp`() {
        val cache = cacheDir()
        val pictures = picturesDir()
        val persistent = File(pictures, CaptureAssetPolicy.ORIGINALS_SUBDIR)
        val source = cacheFile(cache, "boom.jpg", payload(256, 6))

        val result = DurableAssetStore.save(
            source, cache, pictures, "orig", 107L,
            copyFaultHook = { _ -> throw IllegalStateException("simulated storage full") }
        )

        assertTrue(result is DurableSaveResult.Failure)
        assertEquals(null, resultFile(result))
        assertTrue("來源保留可重試", source.exists())
        assertTrue(
            "中斷後不得留下 partial/成品",
            persistent.listFiles()?.none { it.name.endsWith(".partial") || it.name == "frame_107_orig.jpg" } ?: true
        )
    }

    @Test
    fun `process death before commit is blocked by canCommit on missing file`() {
        val cache = cacheDir()
        val pictures = picturesDir()
        val success = DurableAssetStore.save(
            cacheFile(cache, "restart.jpg", payload(128, 8)), cache, pictures, "orig", 108L
        )
        assertTrue(success is DurableSaveResult.Success)
        val committed = resultFile(success)!!
        // 模擬程序在 Frame Commit 前被殺、且持久檔事後不見（或 Room 指向舊路徑）。
        committed.delete()
        assertFalse(
            "重啟後 Room 指向不存在的檔案時不得 Commit",
            DurableAssetStore.canCommit(success, cache)
        )
    }
}
