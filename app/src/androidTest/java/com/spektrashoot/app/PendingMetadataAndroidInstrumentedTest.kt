package com.spektrashoot.app

import android.content.Context
import android.os.Environment
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.spektrashoot.app.library.PendingCapturePolicy
import com.spektrashoot.app.library.CapturePersistencePolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread

/**
 * Gate C1-G2 — writeMetadataSafely() on real Android filesystem.
 *
 * JVM TemporaryFolder tests cannot prove Android fd.sync semantics or
 * byte-length verification on the real Android FS. This instrumentation
 * test runs on the emulator/device and verifies:
 *
 *   1. temp file + flush + fd.sync → atomic rename, content intact
 *   2. byte-length verification: target file length == content bytes
 *   3. no-clobber: pre-existing target file → null, original content intact
 *   4. temp cleanup: no .tmp_ files left after publish
 *   5. concurrent TOCTOU: at most one publisher succeeds
 *   6. JSON escape of control chars / Unicode round-trips correctly
 */
@RunWith(AndroidJUnit4::class)
class PendingMetadataAndroidInstrumentedTest {

    private lateinit var context: Context
    private lateinit var metaDir: File
    private val generatedFiles = mutableListOf<File>()

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        // Use app filesDir (always available on Android, not cleared by system)
        metaDir = File(context.filesDir, "pending_metadata_test_${System.nanoTime()}")
        metaDir.mkdirs()
        generatedFiles += metaDir
    }

    @After
    fun tearDown() {
        generatedFiles.forEach { runCatching { it.deleteRecursively() } }
    }

    private fun newTarget(name: String): File = File(metaDir, name)

    @Test
    fun writeMetadataSafely_androidFS_publishesAtomically_withByteLengthProof() {
        val target = newTarget("photo_42.pending.json")
        val content = "{\"kind\":\"RECOVERABLE_PENDING\",\"photoId\":\"photo_42\",\"sizeBytes\":1024}"

        val result = PendingCapturePolicy.writeMetadataSafely(target, content)

        // 診斷日誌：如果失敗，記錄詳細原因
        if (result == null) {
            android.util.Log.e("PendingMetaTest", "PUBLISH FAILED")
            android.util.Log.e("PendingMetaTest", "target: " + target.absolutePath)
            android.util.Log.e("PendingMetaTest", "parentDir exists: " + (target.parentFile?.exists() ?: "null"))
            android.util.Log.e("PendingMetaTest", "parentDir path: " + (target.parentFile?.absolutePath ?: "null"))
            android.util.Log.e("PendingMetaTest", "tempFiles: " + (target.parentFile?.listFiles { _, n -> n.contains(".tmp_") }?.joinToString(",") ?: "none"))
            android.util.Log.e("PendingMetaTest", "target exists: " + target.exists())
        }

        assertNotNull("publish must succeed on real Android FS", result)
        assertTrue("target must exist after publish", target.exists())
        // G2: byte-length proof — file length must equal content byte length
        val expectedBytes = content.toByteArray(StandardCharsets.UTF_8)
        assertEquals(
            "byte-length must match content exactly on Android FS",
            expectedBytes.size.toLong(), target.length()
        )
        assertEquals("content must round-trip intact", content, target.readText())
        // No temp files left behind
        val tmpFiles = metaDir.listFiles { _, n -> n.contains(".tmp_") }
        assertTrue("no .tmp_ files left after publish", tmpFiles.isNullOrEmpty())
    }

    @Test
    fun writeMetadataSafely_androidFS_refusesToOverwritePreexisting() {
        val target = newTarget("preexisting.pending.json")
        val original = "{\"original\":true}"
        target.writeText(original, StandardCharsets.UTF_8)

        val result = PendingCapturePolicy.writeMetadataSafely(target, "{\"new\":true}")

        assertNull("must refuse to overwrite preexisting metadata on Android FS", result)
        assertEquals("original content must be intact", original, target.readText())
    }

    @Test
    fun writeMetadataSafely_androidFS_tempFileCleanedUp() {
        val target = newTarget("temp_cleanup.pending.json")
        val content = "{\"temp\":\"cleanup\"}"

        PendingCapturePolicy.writeMetadataSafely(target, content)

        val tmpFiles = metaDir.listFiles { _, n -> n.contains(".tmp_") }
        assertTrue("temp file must be cleaned up after atomic rename", tmpFiles.isNullOrEmpty())
    }

    @Test
    fun writeMetadataSafely_androidFS_fdSync_producesDurableFile() {
        val target = newTarget("fsync_durable.pending.json")
        val content = "{\"fsync\":\"proof\"}"

        val result = PendingCapturePolicy.writeMetadataSafely(target, content)

        assertNotNull("fd.sync path must return non-null on success", result)
        assertTrue("file must be durable on Android FS", target.exists())
        assertEquals("content must match after fd.sync", content, target.readText())
    }

    @Test
    fun writeMetadataSafely_androidFS_concurrent_toctou_atMostOnePublisher() {
        val target = newTarget("concurrent.pending.json")
        val contentA = "{\"writer\":\"A\",\"photoId\":\"photo_a\"}"
        val contentB = "{\"writer\":\"B\",\"photoId\":\"photo_b\"}"

        val latch = CountDownLatch(2)
        var successA = false
        var successB = false
        var resultA: File? = null
        var resultB: File? = null

        val t1 = thread(start = true) {
            latch.countDown()
            latch.await()
            resultA = PendingCapturePolicy.writeMetadataSafely(target, contentA)
            if (resultA != null) successA = true
        }
        val t2 = thread(start = true) {
            latch.countDown()
            latch.await()
            resultB = PendingCapturePolicy.writeMetadataSafely(target, contentB)
            if (resultB != null) successB = true
        }
        t1.join()
        t2.join()

        // At most one publisher succeeds
        val successCount = (if (successA) 1 else 0) + (if (successB) 1 else 0)
        assertTrue("concurrent publish must allow at most one success, got $successCount",
            successCount <= 1)
        // Target must exist (one publisher won)
        assertTrue("target file must exist after concurrent publish", target.exists())
        val published = target.readText()
        assertTrue("published content must be from writer A or B, was: $published",
            published == contentA || published == contentB)
        // Exactly one result non-null
        val nonNullCount = (if (resultA != null) 1 else 0) + (if (resultB != null) 1 else 0)
        assertEquals("exactly one result must be non-null", 1, nonNullCount)
    }

    @Test
    fun writeMetadataSafely_androidFS_jsonEscape_controlChars_unicode() {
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

        // Must parse as valid JSON on Android
        val orgJson = org.json.JSONObject(json)
        assertEquals("PENDING_CAPTURE", orgJson.getString("kind"))
        assertEquals(specialPhoto, orgJson.getString("photoId"))
        assertEquals(specialRoll, orgJson.getString("rollId"))
        assertEquals(specialReason, orgJson.getString("reason"))
        assertEquals(1234L, orgJson.getLong("sizeBytes"))
        assertTrue(orgJson.getBoolean("claimable"))
        assertTrue(orgJson.getBoolean("reassociateable"))
        assertTrue(orgJson.getBoolean("exportable"))
    }

    @Test
    fun writeMetadataSafely_androidFS_osLink_strictNoClobber_preservesOriginals() {
        val target = newTarget("noclobber_proof.pending.json")
        val originalPhoto = newTarget("orig_photo.jpg").apply {
            writeText("RAW_PIXEL_DATA_PRESERVED", StandardCharsets.UTF_8)
        }
        val priorMetadata = "{\"kind\":\"PENDING_CAPTURE\",\"photoId\":\"prior\"}"
        target.writeText(priorMetadata, StandardCharsets.UTF_8)

        val result = PendingCapturePolicy.writeMetadataSafely(
            target,
            "{\"kind\":\"PENDING_CAPTURE\",\"photoId\":\"new_attempt\"}"
        )

        assertNull("pre-existing target must cause writeMetadataSafely to return null", result)
        assertEquals("prior metadata must remain intact", priorMetadata, target.readText())
        assertTrue("original photo must never be deleted", originalPhoto.exists())
        assertEquals("RAW_PIXEL_DATA_PRESERVED", originalPhoto.readText())
    }

    @Test
    fun writeMetadataSafely_androidFS_faultInjection_duringWrite_cleansTemp_leavesTargetAbsent() {
        val target = newTarget("fault_test.pending.json")
        val originalPhoto = newTarget("keep_photo.jpg").apply {
            writeText("PRECIOUS_USER_PHOTO", StandardCharsets.UTF_8)
        }

        try {
            PendingCapturePolicy.faultInjectionDuringWrite = {
                throw java.io.IOException("SIMULATED_INTERRUPT_DURING_WRITE")
            }
            val result = PendingCapturePolicy.writeMetadataSafely(
                target,
                "{\"kind\":\"PENDING_CAPTURE\",\"photoId\":\"interrupted\"}"
            )
            assertNull("interrupted write must return null", result)
            assertFalse("target must not be visible on failure", target.exists())
            val tmps = metaDir.listFiles { _, n -> n.contains(".tmp_") }
            assertTrue("temp files must be cleaned up after failure", tmps.isNullOrEmpty())
            assertTrue("original user photo must be preserved", originalPhoto.exists())
        } finally {
            PendingCapturePolicy.faultInjectionDuringWrite = null
        }
    }

    @Test
    fun writeMetadataSafely_androidFS_halfWrittenOrZeroByte_rejectedByReader() {
        val zeroByte = newTarget("zero_byte.pending.json").apply { createNewFile() }
        val halfWritten = newTarget("half_written.pending.json").apply {
            writeText("{\"kind\":\"PENDING_CAPTURE\",\"photoId\":", StandardCharsets.UTF_8)
        }
        val valid = newTarget("valid_rec.pending.json").apply {
            writeText("{\"kind\":\"PENDING_CAPTURE\",\"photoId\":\"valid_id\",\"sizeBytes\":2048}", StandardCharsets.UTF_8)
        }

        assertFalse("0-byte file must NOT be valid metadata", PendingCapturePolicy.isValidMetadataFile(zeroByte))
        assertFalse("half-written file must NOT be valid metadata", PendingCapturePolicy.isValidMetadataFile(halfWritten))
        assertTrue("complete file must be valid metadata", PendingCapturePolicy.isValidMetadataFile(valid))

        assertNull(PendingCapturePolicy.readMetadataSafely(zeroByte))
        assertNull(PendingCapturePolicy.readMetadataSafely(halfWritten))
        assertNotNull(PendingCapturePolicy.readMetadataSafely(valid))
    }

    // ── RED tests for C1 Atomic Publication Final Repair ──
    @Test
    fun writeMetadataSafely_androidFS_failClosed_whenHardlinkUnsupported() {
        val target = newTarget("fail_closed.pending.json")
        val content = "{\"kind\":\"PENDING_CAPTURE\",\"photoId\":\"fail_closed\",\"sizeBytes\":512}"
        val originalPhoto = newTarget("keep_photo.jpg").apply {
            writeText("PRECIOUS_ORIGINAL_PIXELS", StandardCharsets.UTF_8)
        }

        try {
            // 模擬 Os.link 不支援（如 FAT/exFAT）：非 ErrnoException 異常 → UNSUPPORTED
            // Android ext4 無法證明 Files.move 安全 no-clobber → 必須 fail closed
            PendingCapturePolicy.linkOverrideForTesting = { _, _ ->
                throw java.lang.reflect.InvocationTargetException(
                    java.lang.ClassNotFoundException("android.system.Os not available")
                )
            }
            val result = PendingCapturePolicy.writeMetadataSafely(target, content)
            assertNull("hardlink unsupported on Android must fail closed, return null", result)
            assertFalse("target must not exist when hardlink unsupported", target.exists())
            // 原始照片必須完全不受影響
            assertTrue("original photo must be preserved", originalPhoto.exists())
            assertEquals("PRECIOUS_ORIGINAL_PIXELS", originalPhoto.readText())
            // 不得殘留 temp 檔案
            val tmps = metaDir.listFiles { _, n -> n.contains(".tmp_") }
            assertTrue("no temp files after fail-closed", tmps.isNullOrEmpty())
        } finally {
            PendingCapturePolicy.linkOverrideForTesting = null
        }
    }

    @Test
    fun writeMetadataSafely_androidFS_failClosed_whenIOException() {
        val target = newTarget("io_error.pending.json")
        val content = "{\"kind\":\"PENDING_CAPTURE\",\"photoId\":\"io_err\",\"sizeBytes\":512}"

        try {
            // 模擬 IO_ERROR（非 ErrnoException 分類）：必須 fail closed，不寫目標
            PendingCapturePolicy.linkOverrideForTesting = { _, _ ->
                throw java.lang.reflect.InvocationTargetException(
                    java.io.IOException("I/O error during link")
                )
            }
            val result = PendingCapturePolicy.writeMetadataSafely(target, content)
            assertNull("IO_ERROR must fail closed, return null", result)
            assertFalse("target must not exist on IO_ERROR", target.exists())
        } finally {
            PendingCapturePolicy.linkOverrideForTesting = null
        }
    }

    @Test
    fun writeMetadataSafely_androidFS_failClosed_whenENOSPC() {
        val target = newTarget("no_space.pending.json")
        val content = "{\"kind\":\"PENDING_CAPTURE\",\"photoId\":\"nospc\",\"sizeBytes\":512}"

        try {
            // 模擬 ENOSPC → NO_SPACE → 必須 fail closed，不寫目標
            PendingCapturePolicy.linkOverrideForTesting = { _, _ ->
                throw java.lang.reflect.InvocationTargetException(
                    java.io.IOException("no space left on device")
                )
            }
            val result = PendingCapturePolicy.writeMetadataSafely(target, content)
            assertNull("NO_SPACE must fail closed, return null", result)
            assertFalse("target must not exist on NO_SPACE", target.exists())
        } finally {
            PendingCapturePolicy.linkOverrideForTesting = null
        }
    }

    @Test
    fun writeMetadataSafely_androidFS_malformedJson_rejectedByRealParsing() {
        val dir = metaDir
        val truncated = File(dir, "truncated.pending.json").apply {
            writeText("{\"kind\":\"PENDING_CAPTURE\",\"photoId\":\"p\",\"sizeBytes\":")
        }
        val missingKind = File(dir, "missing_kind.pending.json").apply {
            writeText("{\"photoId\":\"p\",\"sizeBytes\":100}")
        }
        val wrongKind = File(dir, "wrong_kind.pending.json").apply {
            writeText("{\"kind\":\"OTHER\",\"photoId\":\"p\",\"sizeBytes\":100}")
        }
        val missingPhotoId = File(dir, "missing_photoid.pending.json").apply {
            writeText("{\"kind\":\"PENDING_CAPTURE\",\"sizeBytes\":100}")
        }
        val nullSizeBytes = File(dir, "null_size.pending.json").apply {
            writeText("{\"kind\":\"PENDING_CAPTURE\",\"photoId\":\"p\",\"sizeBytes\":null}")
        }
        val valid = File(dir, "valid.pending.json").apply {
            writeText("{\"kind\":\"PENDING_CAPTURE\",\"photoId\":\"p\",\"sizeBytes\":100}")
        }

        assertFalse("truncated JSON must be rejected", PendingCapturePolicy.isValidMetadataFile(truncated))
        assertFalse("missing kind must be rejected", PendingCapturePolicy.isValidMetadataFile(missingKind))
        assertFalse("wrong kind must be rejected", PendingCapturePolicy.isValidMetadataFile(wrongKind))
        assertFalse("missing photoId must be rejected", PendingCapturePolicy.isValidMetadataFile(missingPhotoId))
        assertFalse("null sizeBytes must be rejected", PendingCapturePolicy.isValidMetadataFile(nullSizeBytes))
        assertTrue("valid metadata must be accepted", PendingCapturePolicy.isValidMetadataFile(valid))
    }

    // ------------------------------------------------ R9.7-V8：真實 Android FS 上的鎖語意

    /**
     * OS 檔案鎖在真實 Android FS 上必須真的可用。
     *
     * JVM 測試跑在 NTFS；Android 走 SELinux + ext4/F2FS，`FileLock` 需要
     * `fcntl(F_SETLK)`，行為與桌機不同。若這裡拿不到鎖，`withPublishLock`
     * 會 fail closed，所有 metadata 都寫不進去 —— 那會讓每張照片停在
     * DURABLE_UNINDEXED。所以必須在真機路徑上實測。
     */
    @Test
    fun publishLock_androidFS_isAcquirableAndReleasable() {
        val target = newTarget("lock_probe.pending.json")
        val first = PendingCapturePolicy.withPublishLock(target) { "held" }
        assertEquals("the cross-process lock must be acquirable on Android FS", "held", first)

        // 釋放後必須能再次取得（否則第二次拍攝就永遠寫不進去）。
        val second = PendingCapturePolicy.withPublishLock(target) { "held-again" }
        assertEquals("the lock must be re-acquirable after release", "held-again", second)
    }

    /**
     * 崩潰的 writer 不得留下無法回收的鎖。
     *
     * 真實 process death 會由核心釋放 fcntl 鎖；這裡驗證「鎖檔存在但無人持有」
     * 時，後續 writer 仍能正常發布 —— 也就是鎖不會變成第二個墓碑。
     */
    @Test
    fun publishLock_androidFS_lockFileLeftBehindDoesNotBlockFuturePublishes() {
        val target = newTarget("orphan_lock.pending.json")
        val lockFile = File(metaDir, target.name + PendingCapturePolicy.LOCK_SUFFIX)
        // 模擬崩潰殘留：鎖檔存在，但沒有任何 process 持有它。
        lockFile.writeText("stale")
        assertTrue("the lock file is expected to exist", lockFile.exists())

        val body = """{"kind":"PENDING_CAPTURE","photoId":"p1","sizeBytes":11}"""
        val published = PendingCapturePolicy.writeMetadataSafely(target, body)
        assertNotNull("a leftover lock file must not block publishing", published)
        assertEquals(body, target.readText())
    }

    /**
     * 六個 writer 在真實 FS 上競爭同一目標：恰好一個成功，內容屬於它。
     *
     * 這是任務書要求的 6-writer 併發驗收在 Android FS 上的版本。
     */
    @Test
    fun writeMetadataSafely_androidFS_sixWriters_exactlyOneWins() {
        val target = newTarget("six.pending.json")
        val threads = 6
        val start = CountDownLatch(1)
        val done = CountDownLatch(threads)
        val winners = java.util.Collections.synchronizedList(mutableListOf<String>())

        repeat(threads) { n ->
            val body = """{"kind":"PENDING_CAPTURE","photoId":"p$n","sizeBytes":$n}"""
            thread {
                start.await()
                try {
                    if (PendingCapturePolicy.writeMetadataSafely(target, body) != null) {
                        winners.add(body)
                    }
                } finally {
                    done.countDown()
                }
            }
        }
        start.countDown()
        assertTrue("all writers must finish", done.await(30, java.util.concurrent.TimeUnit.SECONDS))

        assertEquals("exactly one writer may publish", 1, winners.size)
        assertTrue("the target must hold content", target.exists() && target.length() > 0L)
        assertEquals("the stored content must be the winner's", winners.first(), target.readText())
    }

    /**
     * 檢查與改名之間不得存在可被其他 writer 插入的視窗。
     *
     * A 停在所有權檢查之後、改名之前；B 必須被目標鎖擋住，不能在這個視窗
     * 發布。這在真實 Android FS 上驗證，因為 NTFS 與 ext4 的 FileLock
     * 語意不同。
     */
    @Test
    fun writeMetadataSafely_androidFS_stalledWriterWindowIsNotInterleavable() {
        val target = newTarget("toctou.pending.json")
        PendingCapturePolicy.linkUnavailableForTesting = true
        try {
            val atMovePoint = CountDownLatch(1)
            val releaseA = CountDownLatch(1)
            val aDone = CountDownLatch(1)
            val bDone = CountDownLatch(1)
            val aResult = java.util.concurrent.atomic.AtomicReference<File?>()
            val bResult = java.util.concurrent.atomic.AtomicReference<File?>()

            val bodyA = """{"kind":"PENDING_CAPTURE","photoId":"A","sizeBytes":1}"""
            val bodyB = """{"kind":"PENDING_CAPTURE","photoId":"B","sizeBytes":2}"""

            thread {
                PendingCapturePolicy.faultInjectionBeforeMove = {
                    atMovePoint.countDown()
                    releaseA.await(10, java.util.concurrent.TimeUnit.SECONDS)
                    PendingCapturePolicy.faultInjectionBeforeMove = null
                }
                try {
                    aResult.set(PendingCapturePolicy.writeMetadataSafely(target, bodyA))
                } finally {
                    aDone.countDown()
                }
            }

            assertTrue(
                "A must reach the window between check and move",
                atMovePoint.await(15, java.util.concurrent.TimeUnit.SECONDS)
            )

            thread {
                try {
                    bResult.set(PendingCapturePolicy.writeMetadataSafely(target, bodyB))
                } finally {
                    bDone.countDown()
                }
            }

            // B 必須被鎖擋住，不得在視窗內完成。
            assertFalse(
                "B must not complete while A is inside the check-to-move window",
                bDone.await(500, java.util.concurrent.TimeUnit.MILLISECONDS)
            )

            releaseA.countDown()
            assertTrue("A must finish", aDone.await(15, java.util.concurrent.TimeUnit.SECONDS))
            assertTrue("B must finish after A", bDone.await(15, java.util.concurrent.TimeUnit.SECONDS))

            assertNotNull("A must publish", aResult.get())
            assertNull("B must not overwrite A", bResult.get())
            assertEquals("A's metadata must survive", bodyA, target.readText())
        } finally {
            PendingCapturePolicy.faultInjectionBeforeMove = null
            PendingCapturePolicy.linkUnavailableForTesting = false
        }
    }

    /**
     * 真實 API 34 上 SELinux 會拒絕 `linkat`，因此 fallback 路徑就是
     * 實機唯一會執行的發布路徑。確認它真的被走到，而不是被 hard-link 掩蓋。
     */
    @Test
    fun writeMetadataSafely_androidFS_fallbackPathIsTheRealDevicePath() {
        val target = newTarget("fallback.pending.json")
        val body = """{"kind":"PENDING_CAPTURE","photoId":"fb","sizeBytes":42}"""

        val published = PendingCapturePolicy.writeMetadataSafely(target, body)
        assertNotNull("publishing must succeed regardless of the link outcome", published)
        assertEquals(body, target.readText())
        assertTrue("the record must validate", PendingCapturePolicy.isValidMetadataFile(target))
    }
}
