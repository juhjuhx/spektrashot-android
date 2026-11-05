package com.spektrashoot.app

import com.spektrashoot.app.library.CaptureAssetPolicy
import com.spektrashoot.app.library.DurableAssetStore
import com.spektrashoot.app.library.DurableSaveResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * R9.1 / P0-02 — DurableAssetStore 的資料正確性測試。
 *
 * 回歸目標（實機回報）：`FilmRollUseCase.persistAsset()` 在外部 Pictures 目錄
 * 不可用、複製失敗、長度不符時，過去直接回傳 cacheDir 來源，而
 * `captureWithoutDevelopment()` / `recordPhoto()` 把這個會被系統清除的路徑
 * 當「永久成功」寫入 Room。清 cache 後整卷原圖消失。
 *
 * 不變式（每一個 Success 都必須成立）：
 *  1. 回傳的檔案絕不在 cacheDir 之下；
 *  2. 回傳的檔案存在、非空、長度與來源一致；
 *  3. 任何失敗都是明確的 Failure，且保留可重試的來源（不刪來源）；
 *  4. 失敗時不得留下被誤當成已提交的半成品檔。
 */
class DurableAssetStoreTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun cacheDir(): File = tmp.newFolder("cache")

    private fun picturesDir(): File = tmp.newFolder("pictures")

    private fun cacheFile(cache: File, name: String, bytes: ByteArray): File {
        val f = File(cache, name)
        f.writeBytes(bytes)
        return f
    }

    private fun resultFile(result: DurableSaveResult): File? = when (result) {
        is DurableSaveResult.Success -> result.file
        is DurableSaveResult.Failure -> null
    }

    @Test
    fun `save copies a cache file into the persistent originals dir`() {
        val cache = cacheDir()
        val pictures = picturesDir()
        val payload = ByteArray(2048) { (it % 251).toByte() }
        val source = cacheFile(cache, "spektra_raw_1.jpg", payload)

        val result = DurableAssetStore.save(source, cache, pictures, "orig", 12345L)

        assertTrue("cache 來源應能成功持久化", result is DurableSaveResult.Success)
        val target = resultFile(result)!!
        assertEquals("檔名含 role 與 stamp", "frame_12345_orig.jpg", target.name)
        assertEquals(
            "目標應在 SpektraShot/originals 子目錄",
            File(pictures, CaptureAssetPolicy.ORIGINALS_SUBDIR).absolutePath,
            target.parentFile!!.absolutePath
        )
        assertFalse("Success 檔案不得位於 cache 之下", CaptureAssetPolicy.isUnderCache(target, cache))
        assertTrue("目標檔必須存在", target.exists())
        assertTrue("目標檔必須非空", target.length() > 0L)
        assertEquals("內容長度必須一致", payload.size.toLong(), target.length())
        assertTrue("內容必須一致", payload.contentEquals(target.readBytes()))
        assertTrue("來源檔保留（可重試／RecentPhoto 仍可參考）", source.exists())
    }

    @Test
    fun `null external Pictures root fails instead of returning a cache success`() {
        val cache = cacheDir()
        val source = cacheFile(cache, "spektra_raw_2.jpg", ByteArray(512) { 7 })

        val result = DurableAssetStore.save(source, cache, null, "orig", 1L)

        assertTrue("必須是明確失敗", result is DurableSaveResult.Failure)
        val failure = result as DurableSaveResult.Failure
        assertEquals(DurableAssetStore.REASON_EXTERNAL_UNAVAILABLE, failure.reason)
        assertEquals("必須保留可重試來源", source.absolutePath, failure.recoverableSource?.absolutePath)
        assertTrue("來源檔不得刪除", source.exists())
        assertNotNull("失敗時不得給出可寫入 DB 的檔案", resultFile(result) == null)
    }

    @Test
    fun `zero length source under cache is rejected and never committed`() {
        val cache = cacheDir()
        val pictures = picturesDir()
        val source = cacheFile(cache, "empty.jpg", ByteArray(0))

        val result = DurableAssetStore.save(source, cache, pictures, "orig", 2L)

        assertTrue(result is DurableSaveResult.Failure)
        assertEquals(
            DurableAssetStore.REASON_SOURCE_MISSING,
            (result as DurableSaveResult.Failure).reason
        )
        val persistent = File(pictures, CaptureAssetPolicy.ORIGINALS_SUBDIR)
        val leftover = persistent.listFiles()?.filter { it.length() == 0L } ?: emptyList()
        assertTrue("不得留下空檔當作已提交資產", leftover.isEmpty())
    }

    @Test
    fun `missing source is rejected with an explicit reason`() {
        val cache = cacheDir()
        val pictures = picturesDir()
        val missing = File(cache, "does_not_exist.jpg")

        val result = DurableAssetStore.save(missing, cache, pictures, "orig", 3L)

        assertTrue(result is DurableSaveResult.Failure)
        assertEquals(
            DurableAssetStore.REASON_SOURCE_MISSING,
            (result as DurableSaveResult.Failure).reason
        )
    }

    @Test
    fun `null source is rejected with an explicit reason`() {
        val result = DurableAssetStore.save(null, cacheDir(), picturesDir(), "orig", 4L)

        assertTrue(result is DurableSaveResult.Failure)
        assertEquals(
            DurableAssetStore.REASON_SOURCE_NULL,
            (result as DurableSaveResult.Failure).reason
        )
    }

    @Test
    fun `unwritable pictures root fails and removes any partial target`() {
        val cache = cacheDir()
        val payload = ByteArray(1024) { 3 }
        val source = cacheFile(cache, "spektra_raw_5.jpg", payload)
        // 讓持久目錄無法建立：把 root 指到一個「一般檔案」而非目錄。
        val blockedRoot = tmp.newFile("not_a_directory")

        val result = DurableAssetStore.save(source, cache, blockedRoot, "orig", 5L)

        assertTrue("複製失敗必須回報 Failure", result is DurableSaveResult.Failure)
        val failure = result as DurableSaveResult.Failure
        assertTrue(
            "原因應標示複製失敗",
            failure.reason.startsWith(DurableAssetStore.REASON_COPY_FAILED) ||
                failure.reason == DurableAssetStore.REASON_VERIFY_FAILED
        )
        assertEquals("來源保留供重試", source.absolutePath, failure.recoverableSource?.absolutePath)
        assertTrue("來源內容不得受損", payload.contentEquals(source.readBytes()))
        val persistent = File(blockedRoot, CaptureAssetPolicy.ORIGINALS_SUBDIR)
        assertTrue(
            "不得留下半成品檔",
            persistent.listFiles().isNullOrEmpty()
        )
    }

    @Test
    fun `dng extension is preserved in the durable name`() {
        val cache = cacheDir()
        val pictures = picturesDir()
        val source = cacheFile(cache, "frame_capture.dng", ByteArray(256) { 9 })

        val result = DurableAssetStore.save(source, cache, pictures, "orig", 6L)

        assertTrue(result is DurableSaveResult.Success)
        val target = resultFile(result)!!
        assertTrue("DNG 副檔名必須保留（不可改成 jpg）", target.name.endsWith(".dng"))
        assertEquals("frame_6_orig.dng", target.name)
    }

    @Test
    fun `a file already outside cache is a durable success without copying`() {
        val cache = cacheDir()
        val pictures = picturesDir()
        // 模擬已位於持久內部儲存的檔案（非 cache），例如先前已持久化或 filesDir 匯入。
        val durable = File(pictures, "already_durable.jpg").apply { writeBytes(ByteArray(128) { 1 }) }

        val result = DurableAssetStore.save(durable, cache, pictures, "orig", 7L)

        assertTrue(result is DurableSaveResult.Success)
        assertEquals("已持久檔案應直接通過，不另複製", durable.absolutePath, resultFile(result)!!.absolutePath)
        assertFalse(CaptureAssetPolicy.isUnderCache(resultFile(result)!!, cache))
    }

    @Test
    fun `canCommit allows only a verified durable success`() {
        val cache = cacheDir()
        val pictures = picturesDir()
        val success = DurableAssetStore.save(
            cacheFile(cache, "ok.jpg", ByteArray(64) { 2 }), cache, pictures, "orig", 200L
        )
        assertTrue(DurableAssetStore.canCommit(success, cache))

        val failure = DurableAssetStore.save(
            cacheFile(cache, "fail.jpg", ByteArray(64) { 2 }), cache, null, "orig", 201L
        )
        assertFalse("Failure 不得允許 Frame Commit", DurableAssetStore.canCommit(failure, cache))

        // 即便產生了 Success，若事後檔案被清掉也必須擋下 Commit。
        val deleted = DurableAssetStore.save(
            cacheFile(cache, "gone.jpg", ByteArray(64) { 2 }), cache, pictures, "orig", 202L
        ) as DurableSaveResult.Success
        deleted.file.delete()
        assertFalse("不存在的 Asset URI 不得 Commit", DurableAssetStore.canCommit(deleted, cache))
    }

    @Test
    fun `canCommit rejects a cache file even if wrapped as a success`() {
        val cache = cacheDir()
        val cacheFile = cacheFile(cache, "still_cache.jpg", ByteArray(64) { 2 })
        val forged = DurableSaveResult.Success(cacheFile)
        assertFalse(
            "即使有人手動包成 Success，cache 路徑也絕不可 Commit",
            DurableAssetStore.canCommit(forged, cache)
        )
    }

    @Test
    fun `every success is never a cache path and always a real non empty file`() {
        val cache = cacheDir()
        val pictures = picturesDir()
        val names = listOf("a.jpg", "b.dng", "c.jpg")
        val results = names.mapIndexed { i, n ->
            DurableAssetStore.save(cacheFile(cache, n, ByteArray(64 + i) { 5 }), cache, pictures, "orig", 100L + i)
        }
        results.forEach { r ->
            assertTrue("全部皆須成功", r is DurableSaveResult.Success)
            val f = resultFile(r)!!
            assertFalse("Success 絕不可以是 cache 路徑", CaptureAssetPolicy.isUnderCache(f, cache))
            assertTrue(f.exists())
            assertTrue(f.length() > 0L)
        }
    }
}
