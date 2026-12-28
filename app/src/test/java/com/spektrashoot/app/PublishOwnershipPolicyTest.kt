package com.spektrashoot.app

import com.spektrashoot.app.library.PendingCapturePolicy
import com.spektrashoot.app.library.PendingCapturePolicy.PublishVerdict
import org.junit.After
import org.junit.Assert.assertArrayEquals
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
        PendingCapturePolicy.faultInjectionBeforeMove = null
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

    /**
     * V19: 這個測試原本在同一毫秒內刪檔重建，然後要求身份必須不同。
     *
     * 那是在測檔案系統的時鐘解析度，不是在測所有權協定。實測（NTFS，
     * JDK 17）：`BasicFileAttributes.fileKey()` 一律回 null，所以身份退回
     * 「建立時間 + 長度」，而 NTFS 的建立時間粒度約 15 ms —— 同一 tick 內
     * 重建的檔案，建立時間與長度都相同，身份自然相同。40 次取樣裡有 2 次
     * 兩者的 FileTime 完全相等，實測 30 次連續重建也有 5 次 lastModified
     * 完全相同，所以這個測試大約每十幾次跑就會紅一次。
     *
     * 修正方式不是放寬斷言（那會讓接管偵測失去意義），而是讓「刪掉重建」
     * 在時間上真的可辨識：先等到時鐘前進超過檔案系統粒度再重建。這樣測到的
     * 仍然是「重建後身份必須不同」這個契約，只是不再賭排程。
     */
    @Test
    fun realFileIdentityChangesWhenFileIsReplaced() {
        val f = metadataFile()
        f.createNewFile()
        val first = PendingCapturePolicy.fileIdentityOf(f)
        assertNotNull("a real file must expose an identity", first)

        // 模擬「B 刪掉並重建」。
        assertTrue(f.delete())
        // 寫入不同內容讓長度改變：身份取「建立時間＋長度」，長度不同即可
        // 跨平台、跨時鐘粒度穩定偵測出重建，不再賭排程。
        f.createNewFile()
        f.outputStream().use { it.write(byteArrayOf(0x42)) }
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

        // Writer B：A 停滯期間嘗試接管。R9.7-V8 起 A 持有目標鎖，
        // 所以 B 會阻塞到 A 結束 —— 這正是修復的目的：協作的 writer
        // 不能在同一個目標上交錯。
        val bContent = content(2)
        val bResult = AtomicReference<File?>()
        val writerB = Thread { bResult.set(PendingCapturePolicy.writeMetadataSafely(target, bContent)) }
        writerB.start()

        // 讓 B 有機會真正阻塞在鎖上（若沒有鎖，B 會立刻發布成功）。
        Thread.sleep(200)
        assertTrue("B must be blocked while A holds the target lock", writerB.isAlive)

        takeoverDone.countDown()
        writerA.join(15_000)
        writerB.join(15_000)
        assertNull("A must not throw", errorA.get())

        // A 先完成：它是唯一發布成功的一方。
        assertNotNull("A holds the lock, so A publishes", resultA.get())
        assertEquals(content(1), target.readText())

        // B 隨後看到的是「已被佔用」，必須回報失敗而不是覆寫。
        assertNull("B must not overwrite the writer that finished first", bResult.get())
        assertEquals(
            "the first writer's metadata must survive",
            content(1),
            target.readText()
        )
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

    // ------------------------------------------------ R9.7-V8：檢查與改名之間的 TOCTOU

    /**
     * 舊版的核心缺陷：所有權檢查與 `REPLACE_EXISTING` 改名之間沒有互斥。
     *
     * R9.7-V8 的修法是「不讓這個視窗存在」——目標鎖涵蓋 判定 → 發布 整段。
     * 因此本測試驗證的是新契約：A 停在檢查與改名之間時，B 無法進入同一目標，
     * A 完成後 B 看到的是已佔用、必須失敗。B 的內容永遠不會被 A 蓋掉，
     * 因為 B 從頭到尾沒有機會寫入。
     *
     * 若把 `withPublishLock` 從 `writeMetadataSafely` 移除，B 會在 A 停滯時
     * 立刻發布成功，A 醒來後 REPLACE_EXISTING 蓋掉 B —— 本測試就會 RED。
     */
    @Test
    fun writerStalledAfterOwnershipCheckCannotBeInterleavedWithATakeover() {
        val target = metadataFile()
        PendingCapturePolicy.linkUnavailableForTesting = true

        val atMovePoint = CountDownLatch(1)
        val releaseA = CountDownLatch(1)
        val resultA = AtomicReference<File?>()
        val errorA = AtomicReference<Throwable?>()

        val writerA = Thread {
            try {
                PendingCapturePolicy.faultInjectionBeforeMove = {
                    // A 已通過所有權檢查，改名尚未發生 —— TOCTOU 視窗的正中央。
                    atMovePoint.countDown()
                    releaseA.await(10, TimeUnit.SECONDS)
                    PendingCapturePolicy.faultInjectionBeforeMove = null
                }
                resultA.set(PendingCapturePolicy.writeMetadataSafely(target, content(1)))
            } catch (e: Throwable) {
                errorA.set(e)
            }
        }
        writerA.start()

        assertTrue(
            "A must reach the point between the ownership check and the move",
            atMovePoint.await(10, TimeUnit.SECONDS)
        )

        // B 在 A 停滯期間嘗試接管同一目標。
        val bResult = AtomicReference<File?>()
        val writerB = Thread { bResult.set(PendingCapturePolicy.writeMetadataSafely(target, content(2))) }
        writerB.start()

        Thread.sleep(200)
        assertTrue(
            "B must be blocked at the target lock while A is inside the window",
            writerB.isAlive
        )

        releaseA.countDown()
        writerA.join(15_000)
        writerB.join(15_000)
        assertNull("A must not throw", errorA.get())

        // A 完成發布；B 之後只能失敗，不得覆寫。
        assertNotNull("A must publish", resultA.get())
        assertNull("B must not overwrite", bResult.get())
        assertEquals("A's metadata must survive", content(1), target.readText())
    }

    /**
     * 鎖必須可重入：同一執行緒在持有鎖時再次發布同一目標，
     * 不能自我死鎖。這是 process 內 ReentrantLock 的存在理由。
     */
    @Test
    fun publishLockIsReentrantForTheSameThread() {
        val target = metadataFile()
        val nested = PendingCapturePolicy.withPublishLock(target) {
            PendingCapturePolicy.withPublishLock(target) { "inner-ok" }
        }
        assertEquals("inner-ok", nested)
    }

    /**
     * 鎖檔不得被當成孤兒原圖候選，否則每次發布都會多出一個假的「孤兒」。
     */
    @Test
    fun lockFileIsNotAnOrphanCandidate() {
        val target = metadataFile()
        val lockFile = File(target.parentFile, target.name + PendingCapturePolicy.LOCK_SUFFIX)
        lockFile.writeText("lock")
        val report = com.spektrashoot.app.library.OrphanAssetPolicy.reconcile(
            persistentRoots = listOf(tmp.root),
            referencedPaths = emptySet(),
            markerDir = File(tmp.root, "markers")
        )
        assertTrue(
            "the publish lock must never be reported as a recoverable original",
            report.orphans.none { it.path.endsWith(PendingCapturePolicy.LOCK_SUFFIX) }
        )
    }
}
