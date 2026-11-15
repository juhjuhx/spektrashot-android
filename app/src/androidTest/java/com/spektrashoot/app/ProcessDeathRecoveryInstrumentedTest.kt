package com.spektrashoot.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.spektrashoot.app.library.PendingCapturePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * R97-V9-T3 — 進程死亡（第 2 段：恢復那一側）。
 *
 * ## 前提
 *
 * 本 class **必須**在 [ProcessDeathWriterInstrumentedTest] 讓進程死掉之後、
 * 於一個全新的 instrumentation 進程裡執行。順序由
 * `scripts/process-death-acceptance.sh` 保證；單獨跑本 class 沒有意義，
 * 因為它驗證的正是「前一個進程留下來的殘骸」。
 *
 * ## 要證明什麼
 *
 * 1. **OS 真的釋放了 FileLock** —— 這是整個設計的重點。若 OS 沒釋放，
 *    這裡的 `withPublishLock` 會失敗（fail closed 回傳 null），測試就紅。
 * 2. **0-byte 佔位仍可回收** —— 死掉的 writer 留下的 `photo_1.jpg.pending.json`
 *    是 0 byte，`placeDisposition` 必須判成 STALE_PLACEHOLDER，
 *    再經過 `PLACEHOLDER_STALE_AFTER_MS` 之後可以重新發布。
 * 3. **後續發布成功且內容正確** —— 不是「沒有拋例外」，是真的寫出可讀的 JSON。
 * 4. **無關檔案倖存** —— 死掉的 writer 沒有波及 bystander。
 * 5. **殘留的 .lock 檔本身不阻擋發布** —— 這是實務上最容易誤判的一條：
 *    鎖是 FileLock，不是檔案存在與否。
 */
@RunWith(AndroidJUnit4::class)
class ProcessDeathRecoveryInstrumentedTest {

    private fun context(): Context = ApplicationProvider.getApplicationContext()

    private fun root(): File = ProcessDeathWriterInstrumentedTest.root(context())
    private fun target(): File = ProcessDeathWriterInstrumentedTest.target(context())
    private fun marker(): File = ProcessDeathWriterInstrumentedTest.marker(context())
    private fun bystander(): File = ProcessDeathWriterInstrumentedTest.bystander(context())

    /**
     * 這個 class 驗證的是「前一個進程留下的殘骸」，單獨跑沒有意義。
     *
     * 在全量套件裡它必須 skip 而不是 fail：沒有跑過 phase 1 就沒有殘骸，
     * 那不是缺陷。只有驗收腳本傳了 `-e processDeathWriter true` 時，
     * 殘骸不存在才是真的錯。
     */
    private fun requirePreviousCrash() {
        val optedIn = ProcessDeathWriterInstrumentedTest.optedIn()
        val wreckagePresent = root().exists() && marker().exists()

        if (!optedIn) {
            org.junit.Assume.assumeTrue(
                "skipped: this class verifies the wreckage left by " +
                    "ProcessDeathWriterInstrumentedTest. Run scripts/process-death-acceptance.sh.",
                false
            )
        }
        assertTrue(
            "run scripts/process-death-acceptance.sh — the writer phase must have left " +
                "a marker before this class runs " +
                "(root=${root().absolutePath}, exists=${root().exists()})",
            wreckagePresent
        )
    }

    /**
     * 把 target 還原成「死者留下的樣子」：存在、0 byte、而且已經夠舊。
     *
     * ## 為什麼需要這個
     *
     * 這個 class 的每個測試都在同一份殘骸上動作，而其中兩個會**真的發布**，
     * 把 target 從 0 byte 變成有內容。若不還原，後跑的測試看到的就不是
     * 佔位而是 OCCUPIED，於是 `writeMetadataSafely` 依設計回傳 null，
     * 測試就紅在一個與缺陷無關的地方。
     *
     * 我第一版沒有還原，結果 `publicationSucceedsOnTopOfTheDeadWritersWreckage`
     * 失敗 —— 那是測試隔離沒做好，不是產品有問題。
     * （證據：同一輪 `theDeadWritersZeroBytePlaceholderIsReclaimable` 通過，
     *  證明 `placeDisposition` 對 0-byte 的判定是對的。）
     */
    private fun restoreDeadWriterWreckage() {
        val target = target()
        target.delete()
        assertTrue("must be able to recreate the placeholder", target.createNewFile())
        assertEquals("the restored placeholder must be empty", 0L, target.length())
        assertTrue(
            "must be able to age the placeholder",
            target.setLastModified(
                System.currentTimeMillis() - PendingCapturePolicy.PLACEHOLDER_STALE_AFTER_MS - 1_000L
            )
        )
    }

    /**
     * 最重要的一條：前一個進程死在鎖內，OS 必須已經釋放。
     *
     * ## 為什麼先做一次有界 tryLock
     *
     * `withPublishLock` 內部用的是 `channel.lock()` —— **無界阻塞**。
     * 如果 OS 沒有釋放鎖，那個呼叫會永遠等下去，測試表現成「卡住」而不是
     * 「失敗」。卡住是最糟的失敗模式：它看起來像環境問題，而且會吃掉
     * 整個 instrumentation 的時間預算。
     *
     * 所以先用 `tryLock()` 做一次有界探測：拿得到，就證明 OS 真的收回了；
     * 拿不到，立刻紅，而且訊息直接指出是鎖沒釋放。
     */
    @Test
    fun osReleasedThePublishLockAfterTheWriterDied() {
        requirePreviousCrash()
        val target = target()
        val lockFile = File(target.parentFile, target.name + PendingCapturePolicy.LOCK_SUFFIX)

        // 有界探測：OS 沒釋放就在這裡紅，不會卡死。
        val releasedByOs = java.io.RandomAccessFile(lockFile, "rw").use { raf ->
            raf.channel.tryLock()?.use { true } ?: false
        }
        assertTrue(
            "the OS must have released the FileLock when the writer process died — " +
                "tryLock() returned null, which means the lock is still held",
            releasedByOs
        )

        // 再走一次真正的發布鎖路徑，證明它現在是可進入的。
        var entered = false
        val result = PendingCapturePolicy.withPublishLock(target) {
            entered = true
            "reacquired"
        }

        assertTrue(
            "withPublishLock must be re-acquirable after the owning process died; " +
                "returning null means we failed closed",
            entered
        )
        assertEquals("the block must have run to completion", "reacquired", result)
    }

    /** 死者留下的 0-byte 佔位必須被判成可回收，而不是 OCCUPIED。 */
    @Test
    fun theDeadWritersZeroBytePlaceholderIsReclaimable() {
        requirePreviousCrash()
        // 先確認死者真的留下 0-byte 佔位（在第一個測試跑完、還沒被還原之前）。
        val target = target()
        assertTrue("the placeholder the dead writer left must still be there", target.exists())
        assertEquals(
            "the placeholder must be 0 bytes — anything else would mean the writer got further than designed",
            0L, target.length()
        )

        restoreDeadWriterWreckage()

        assertEquals(
            "a 0-byte placeholder older than the stale threshold must be reclaimable",
            PendingCapturePolicy.PlaceDisposition.STALE_PLACEHOLDER,
            PendingCapturePolicy.placeDisposition(target)
        )
    }

    /**
     * 端到端：真的用 `writeMetadataSafely` 在死者留下的殘骸上發布一次，
     * 然後把內容讀回來驗證。這一步同時證明鎖、佔位回收、與寫入三者都通。
     */
    @Test
    fun publicationSucceedsOnTopOfTheDeadWritersWreckage() {
        requirePreviousCrash()
        val target = target()
        restoreDeadWriterWreckage()

        val payload = """{"kind":"PENDING_CAPTURE","photoId":"after_process_death","sizeBytes":2048}"""
        val published = PendingCapturePolicy.writeMetadataSafely(target, payload)

        assertNotNull(
            "writeMetadataSafely must publish over the dead writer's stale placeholder",
            published
        )
        assertTrue("the published metadata file must exist", published!!.exists())
        assertTrue("the published metadata must not be empty", published.length() > 0L)
        assertEquals(
            "the published bytes must be exactly what we asked for",
            payload, published.readText()
        )
        assertTrue(
            "the published metadata must be re-readable by the recovery validator",
            PendingCapturePolicy.isValidMetadataFile(published)
        )
    }

    /** 死掉的 writer 不該波及與它無關的檔案。 */
    @Test
    fun unrelatedFilesSurvivedTheProcessDeath() {
        requirePreviousCrash()
        val bystander = bystander()
        assertTrue("the unrelated bystander file must still exist", bystander.exists())
        assertEquals(
            "the unrelated bystander file must be byte-for-byte untouched",
            ProcessDeathWriterInstrumentedTest.BYSTANDER_CONTENT,
            bystander.readText()
        )
    }

    /**
     * 殘留的 `.lock` 檔本身不得阻擋發布 —— 鎖是 OS 的 FileLock，
     * 不是「檔案存在」這件事。這是最容易寫錯的一條：把 `.lock` 當成哨兵。
     */
    @Test
    fun aLeftoverLockFileAloneDoesNotBlockPublication() {
        requirePreviousCrash()
        val target = target()
        val lockFile = File(target.parentFile, target.name + PendingCapturePolicy.LOCK_SUFFIX)

        // 死者很可能留下 .lock 檔；沒留下也無所謂，這裡自己造一個。
        if (!lockFile.exists()) lockFile.createNewFile()
        assertTrue("a .lock file must exist for this test to mean anything", lockFile.exists())

        restoreDeadWriterWreckage()

        val payload = """{"kind":"PENDING_CAPTURE","photoId":"lock_file_present","sizeBytes":512}"""
        val published = PendingCapturePolicy.writeMetadataSafely(target, payload)

        assertNotNull(
            "a leftover .lock file must not by itself block publication — " +
                "the lock is an OS FileLock, not the file's existence",
            published
        )
        assertEquals(payload, published!!.readText())
    }

    /** `.lock` 檔不得被孤兒對帳當成可刪的孤兒（它有自己的用途）。 */
    @Test
    fun theLockFileIsNotTreatedAsAnOrphanArtifact() {
        requirePreviousCrash()
        val target = target()
        val lockFile = File(target.parentFile, target.name + PendingCapturePolicy.LOCK_SUFFIX)
        if (!lockFile.exists()) lockFile.createNewFile()

        assertFalse(
            "the .lock suffix must not be confused with a pending-capture metadata name",
            lockFile.name.endsWith(PendingCapturePolicy.METADATA_EXT)
        )
    }
}
