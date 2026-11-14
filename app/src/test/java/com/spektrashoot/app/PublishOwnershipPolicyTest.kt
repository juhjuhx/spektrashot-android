package com.spektrashoot.app

import com.spektrashoot.app.library.PendingCapturePolicy
import com.spektrashoot.app.library.PendingCapturePolicy.PublishVerdict
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * R97-QA-01 — metadata 發布的所有權協定。
 *
 * ## 缺陷
 *
 * `publishByExclusiveCreateThenRename` 用 `createNewFile()`（O_CREAT|O_EXCL）
 * 取得 0-byte 佔位，再用 `Files.move(..., REPLACE_EXISTING)` 換上內容。
 * 中間若 writer 停滯超過 [PendingCapturePolicy.PLACEHOLDER_STALE_AFTER_MS]，
 * 另一個 writer 會把佔位判定為崩潰殘留、刪掉、發布自己的內容；
 * 原本的 writer 醒來後 `REPLACE_EXISTING` **無條件**蓋掉對方的結果。
 *
 * 這不是理論風險：Android 在記憶體壓力下會凍結背景 process 數十秒，
 * 而 60 秒門檻本來就是為了跨過這種凍結。兩個 writer 同時存在是設計上
 * 允許的（WorkManager 重試 + 前景拍攝），所以必須有明確的所有權判定。
 *
 * ## 契約
 *
 * 發布前必須確認「我仍然持有我當初建立的那個佔位」。持有關係用檔案身份
 * （fileKey）判定，不是用時間、不是用路徑存在性。失去所有權就放棄，
 * 絕不覆寫。`REPLACE_EXISTING` 只允許用來覆寫**自己**的佔位。
 */
class PublishOwnershipPolicyTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @After
    fun tearDown() {
        PendingCapturePolicy.linkOverrideForTesting = null
        PendingCapturePolicy.linkUnavailableForTesting = false
        PendingCapturePolicy.faultInjectionBeforePublish = null
        PendingCapturePolicy.faultInjectionDuringWrite = null
        PendingCapturePolicy.faultInjectionAfterClaim = null
    }

    private fun metadataFile(): File = File(tmp.root, "photo_1.meta.json")

    private fun content(n: Int) = """{"kind":"PENDING_CAPTURE","photoId":"p$n","sizeBytes":$n}"""

    // ------------------------------------------------ 所有權判定（純函式）

    @Test
    fun stillHoldingOurPlaceholderCompletes() {
        val key = Any()
        assertEquals(
            PublishVerdict.COMPLETE,
            PendingCapturePolicy.canCompletePublish(
                claimedFileKey = key,
                currentFileKey = key,
                currentLength = 0L
            )
        )
    }

    @Test
    fun differentFileIdentityMeansWeLostOwnership() {
        // B 刪掉我們的佔位並建立了自己的檔 → fileKey 不同。
        assertEquals(
            "a different file at the same path is someone else's file",
            PublishVerdict.LOST_OWNERSHIP,
            PendingCapturePolicy.canCompletePublish(
                claimedFileKey = Any(),
                currentFileKey = Any(),
                currentLength = 0L
            )
        )
    }

    @Test
    fun contentInOurPlaceholderMeansWeLostOwnership() {
        // 同一個 inode，但已經有內容 —— 別人（或自己的另一次嘗試）寫進去了。
        val key = Any()
        assertEquals(
            PublishVerdict.LOST_OWNERSHIP,
            PendingCapturePolicy.canCompletePublish(
                claimedFileKey = key,
                currentFileKey = key,
                currentLength = 128L
            )
        )
    }

    @Test
    fun vanishedPlaceholderIsReportedSeparately() {
        assertEquals(
            PublishVerdict.PLACEHOLDER_GONE,
            PendingCapturePolicy.canCompletePublish(
                claimedFileKey = Any(),
                currentFileKey = null,
                currentLength = 0L
            )
        )
    }

    @Test
    fun unknownClaimedIdentityNeverCompletes() {
        // 拿不到自己的 fileKey 就無法證明所有權 —— fail closed。
        assertEquals(
            "without a provable identity we must not claim ownership",
            PublishVerdict.LOST_OWNERSHIP,
            PendingCapturePolicy.canCompletePublish(
                claimedFileKey = null,
                currentFileKey = Any(),
                currentLength = 0L
            )
        )
    }

    // ------------------------------------------------ 真實檔案身份

    @Test
    fun realFileIdentityChangesWhenFileIsReplaced() {
        val f = metadataFile()
        f.createNewFile()
        val first = PendingCapturePolicy.fileIdentityOf(f)
        assertNotNull("a real file must expose an identity", first)

        // 模擬「B 刪掉並重建」。
        assertTrue(f.delete())
        f.createNewFile()
        val second = PendingCapturePolicy.fileIdentityOf(f)

        assertNotNull(second)
        assertFalse(
            "a recreated file at the same path must not keep the old identity",
            first == second
        )
    }

    @Test
    fun fileIdentityIsStableForAnUntouchedFile() {
        val f = metadataFile()
        f.createNewFile()
        val a = PendingCapturePolicy.fileIdentityOf(f)
        val b = PendingCapturePolicy.fileIdentityOf(f)
        assertEquals(a, b)
    }

    @Test
    fun fileIdentityOfMissingFileIsNull() {
        assertNull(PendingCapturePolicy.fileIdentityOf(metadataFile()))
    }

    // ------------------------------------------------ 端到端：停滯 writer

    @Test
    fun stalledWriterDoesNotOverwriteTheWriterThatTookOver() {
        val target = metadataFile()
        // 讓 hard-link 不可用，強制走 Android 實機的 fallback 路徑。
        PendingCapturePolicy.linkUnavailableForTesting = true

        val afterClaim = CountDownLatch(1)
        val takeoverDone = CountDownLatch(1)
        val resultA = AtomicReference<File?>()
        val errorA = AtomicReference<Throwable?>()

        // Writer A：發布到一半停滯，等 B 完成接管後才繼續。
        val writerA = Thread {
            try {
                PendingCapturePolicy.faultInjectionAfterClaim = {
                    // 此時 A 已經 claim 了佔位（0-byte 存在）。
                    // 把它的 mtime 推回 120 秒前，等價於「A 停滯超過 60 秒」——
                    // 不必真的等一分鐘就能重現那個狀態。
                    target.setLastModified(System.currentTimeMillis() - 120_000L)
                    afterClaim.countDown()
                    takeoverDone.await(10, TimeUnit.SECONDS)
                    PendingCapturePolicy.faultInjectionAfterClaim = null
                }
                resultA.set(PendingCapturePolicy.writeMetadataSafely(target, content(1)))
            } catch (e: Throwable) {
                errorA.set(e)
            }
        }
        writerA.start()

        assertTrue("A must reach the claim point", afterClaim.await(10, TimeUnit.SECONDS))

        // Writer B：A 的佔位已「過期」，B 接管並發布自己的內容。
        val bContent = content(2)
        val resultB = PendingCapturePolicy.writeMetadataSafely(target, bContent)
        assertNotNull("B must publish successfully", resultB)
        assertEquals(bContent, target.readText())
        takeoverDone.countDown()

        writerA.join(15_000)
        assertNull("A must not throw", errorA.get())

        // 核心斷言：A 不得覆寫 B 的結果。
        assertEquals(
            "a stalled writer must never overwrite the writer that took over",
            bContent,
            target.readText()
        )
        assertNull("A must report failure rather than claim success", resultA.get())
    }

    @Test
    fun concurrentWritersProduceExactlyOneWinner() {
        val target = metadataFile()
        PendingCapturePolicy.linkUnavailableForTesting = true

        val threads = 6
        val start = CountDownLatch(1)
        val successes = AtomicInteger(0)
        val contents = java.util.Collections.synchronizedList(mutableListOf<String>())

        val workers = (1..threads).map { n ->
            val body = content(n)
            Thread {
                start.await()
                if (PendingCapturePolicy.writeMetadataSafely(target, body) != null) {
                    successes.incrementAndGet()
                    contents.add(body)
                }
            }
        }
        workers.forEach { it.start() }
        start.countDown()
        workers.forEach { it.join(20_000) }

        assertEquals("exactly one writer may publish", 1, successes.get())
        assertTrue("the target must hold valid content", target.exists() && target.length() > 0L)
        assertEquals("the stored content must be the winner's", contents.first(), target.readText())
    }

    // ------------------------------------------------ 接管後仍可恢復

    @Test
    fun takeoverLeavesRecoverableStateForTheLoser() {
        val target = metadataFile()
        PendingCapturePolicy.linkUnavailableForTesting = true

        // 建立一個「過期」的 0-byte 佔位，模擬崩潰殘留。
        target.createNewFile()
        target.setLastModified(System.currentTimeMillis() - 120_000L)
        assertEquals(
            PendingCapturePolicy.PlaceDisposition.STALE_PLACEHOLDER,
            PendingCapturePolicy.placeDisposition(target)
        )

        val body = content(7)
        val published = PendingCapturePolicy.writeMetadataSafely(target, body)
        assertNotNull("a stale placeholder must be reclaimable", published)
        assertEquals(body, target.readText())
    }

    @Test
    fun liveWriterIsNeverReclaimed() {
        val target = metadataFile()
        // 0-byte 但很新 —— 這是進行中的 writer，不得接管。
        target.createNewFile()
        assertEquals(
            PendingCapturePolicy.PlaceDisposition.OCCUPIED,
            PendingCapturePolicy.placeDisposition(target)
        )
        assertNull(
            "an in-flight writer's placeholder must not be stolen",
            PendingCapturePolicy.writeMetadataSafely(target, content(9))
        )
    }
}
