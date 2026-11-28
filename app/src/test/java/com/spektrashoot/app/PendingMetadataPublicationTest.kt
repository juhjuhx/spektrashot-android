package com.spektrashoot.app

import com.spektrashoot.app.library.PendingCapturePolicy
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

/**
 * R97-P0-02 — Metadata 發布的 no-clobber 與所有權回收。
 *
 * 缺陷：`publishByExclusiveCreateThenRename` 用 `createNewFile()`（O_CREAT|O_EXCL）
 * 先取得所有權，再用 `Files.move(ATOMIC_MOVE)` 換上完整內容。若 process 在
 * 「已建立佔位」與「改名」之間死亡，目標會永久留下一個 **0-byte 檔**。
 *
 * 而 `writeMetadataSafely` 開頭有一道快速防護：`if (metadataFile.exists()) return null`。
 * 於是那個 0-byte 佔位變成**永久的墓碑**：
 *  - 之後每一次重試都直接被擋掉，回傳 null；
 *  - 原圖仍持久存在，但恢復記錄永遠寫不進去 → 該張照片永久停在
 *    DURABLE_UNINDEXED，Orphan Reconciler 也永遠掃不到它。
 *
 * 使用者看到的是「照片在，但 App 說找不到」。這是資料可恢復性缺陷。
 *
 * 正確契約：
 *  1. 目標已有**有效** metadata → 絕不覆寫（no-clobber 必須守住）。
 *  2. 目標是 0-byte 佔位且已足夠舊 → 那是崩潰殘留，可安全接管。
 *  3. 目標是 0-byte 但很新 → 可能有 writer 正在發布中，不得搶。
 *  4. 目標是半成品 JSON（非空但不可解析）→ 不是我們寫的，不得覆寫。
 *  5. 任何情況都不得刪除別人的有效檔案。
 */
class PendingMetadataPublicationTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @After
    fun tearDown() {
        PendingCapturePolicy.linkOverrideForTesting = null
        PendingCapturePolicy.faultInjectionBeforePublish = null
        PendingCapturePolicy.faultInjectionDuringWrite = null
    }

    private fun validContent(photoId: String = "photo-1") = PendingCapturePolicy.metadata(
        originalPath = "/storage/emulated/0/Android/data/app/files/SpektraShot/pending_captures/p1.jpg",
        sizeBytes = 2048L,
        photoId = photoId,
        mode = "SINGLE",
        rollId = "roll-1",
        recipeSignature = "sig",
        cameraId = "0",
        lensId = "0",
        capturedAtMs = 1700000000000L,
        reason = "frame_commit_rejected"
    )

    // ------------------------------------------- 正常路徑（既有契約）

    @Test
    fun freshTargetPublishesValidMetadata() {
        val target = File(tmp.root, "p1.jpg.pending.json")
        val result = PendingCapturePolicy.writeMetadataSafely(target, validContent())
        assertNotNull("a clean target must accept the first publisher", result)
        assertTrue(PendingCapturePolicy.isValidMetadataFile(target))
    }

    // -------------------------------- 關鍵缺陷：0-byte 墓碑必須可回收

    @Test
    fun staleZeroBytePlaceholderIsReclaimed() {
        // 模擬：process 在 claim 與 move 之間死亡，留下 0-byte 佔位。
        val target = File(tmp.root, "p1.jpg.pending.json")
        target.createNewFile()
        assertEquals(0L, target.length())
        // 把它標成「已經很久以前」的殘留。
        target.setLastModified(System.currentTimeMillis() - 10 * 60 * 1000L)

        val result = PendingCapturePolicy.writeMetadataSafely(target, validContent())

        assertNotNull(
            "a 0-byte placeholder left by a crashed publisher must not block recovery forever",
            result
        )
        assertTrue(PendingCapturePolicy.isValidMetadataFile(target))
    }

    @Test
    fun staleZeroBytePlaceholderContentIsTheNewRecord() {
        val target = File(tmp.root, "p2.jpg.pending.json")
        target.createNewFile()
        target.setLastModified(System.currentTimeMillis() - 10 * 60 * 1000L)

        PendingCapturePolicy.writeMetadataSafely(target, validContent(photoId = "photo-reclaimed"))

        val text = target.readText()
        assertTrue("the reclaimed file must hold the new record", text.contains("photo-reclaimed"))
    }

    @Test
    fun freshZeroBytePlaceholderIsNotStolen() {
        // 佔位剛建立 → 可能有 writer 正在發布中，不得搶。
        val target = File(tmp.root, "p3.jpg.pending.json")
        target.createNewFile()

        val result = PendingCapturePolicy.writeMetadataSafely(target, validContent())

        assertNull("a just-created placeholder may belong to a live publisher", result)
        assertEquals("the live publisher's placeholder must be left untouched", 0L, target.length())
    }

    // --------------------------- no-clobber 必須守住既有有效記錄

    @Test
    fun existingValidMetadataIsNeverOverwritten() {
        val target = File(tmp.root, "p4.jpg.pending.json")
        val first = validContent(photoId = "original-photo")
        assertNotNull(PendingCapturePolicy.writeMetadataSafely(target, first))
        val before = target.readText()

        val second = PendingCapturePolicy.writeMetadataSafely(target, validContent(photoId = "intruder"))

        assertNull("existing valid metadata must never be overwritten", second)
        assertEquals("the original record must be byte-identical", before, target.readText())
        assertTrue(target.readText().contains("original-photo"))
    }

    @Test
    fun truncatedJsonIsNotTreatedAsReclaimable() {
        // 非空的壞檔不是我們的 0-byte 佔位，可能是別人的資料，不得覆寫。
        val target = File(tmp.root, "p5.jpg.pending.json")
        target.writeText("{\"kind\":\"PENDING_CAPTURE\",\"photoId\":\"trunc")
        target.setLastModified(System.currentTimeMillis() - 10 * 60 * 1000L)

        val result = PendingCapturePolicy.writeMetadataSafely(target, validContent())

        assertNull("a non-empty unparseable file is not ours to reclaim", result)
        assertTrue(target.readText().startsWith("{\"kind\":\"PENDING_CAPTURE\",\"photoId\":\"trunc"))
    }

    // -------------------------------------- 失敗時只清理自己的暫存

    @Test
    fun failedPublishLeavesNoTempFiles() {
        val target = File(tmp.root, "p6.jpg.pending.json")
        PendingCapturePolicy.faultInjectionBeforePublish = { throw java.io.IOException("injected") }

        val result = PendingCapturePolicy.writeMetadataSafely(target, validContent())

        assertNull(result)
        assertFalse("target must not exist after a failed publish", target.exists())
        val leftovers = tmp.root.listFiles()?.filter { it.name.contains(".tmp_") } ?: emptyList()
        assertTrue("temp files must be cleaned up, found: ${leftovers.map { it.name }}", leftovers.isEmpty())
    }

    @Test
    fun reclaimablePlaceholderSurvivesFailedReclaim() {
        // 回收途中失敗 → 不得把原本的佔位刪成「什麼都沒有」以外更糟的狀態，
        // 至少下一次仍可重試。
        val target = File(tmp.root, "p7.jpg.pending.json")
        target.createNewFile()
        target.setLastModified(System.currentTimeMillis() - 10 * 60 * 1000L)
        PendingCapturePolicy.faultInjectionBeforePublish = { throw java.io.IOException("injected") }

        PendingCapturePolicy.writeMetadataSafely(target, validContent())

        // 重試必須仍可成功（不得被自己上次的失敗永久鎖死）。
        PendingCapturePolicy.faultInjectionBeforePublish = null
        val retry = PendingCapturePolicy.writeMetadataSafely(target, validContent())
        assertNotNull("a failed reclaim must not lock the target forever", retry)
        assertTrue(PendingCapturePolicy.isValidMetadataFile(target))
    }

    // ---------------------------------------------- 並發只允許一個贏家

    @Test
    fun concurrentPublishersProduceExactlyOneValidRecord() {
        val target = File(tmp.root, "p8.jpg.pending.json")
        val threads = 8
        val winners = java.util.concurrent.atomic.AtomicInteger(0)
        val start = java.util.concurrent.CountDownLatch(1)
        val workers = (1..threads).map { i ->
            Thread {
                start.await()
                val r = PendingCapturePolicy.writeMetadataSafely(target, validContent(photoId = "photo-$i"))
                if (r != null) winners.incrementAndGet()
            }
        }
        workers.forEach { it.start() }
        start.countDown()
        workers.forEach { it.join(10_000) }

        assertEquals("exactly one publisher may win", 1, winners.get())
        assertTrue(PendingCapturePolicy.isValidMetadataFile(target))
    }
}
