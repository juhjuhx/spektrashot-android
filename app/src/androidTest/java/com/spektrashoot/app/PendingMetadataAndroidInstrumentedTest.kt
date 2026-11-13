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
}
