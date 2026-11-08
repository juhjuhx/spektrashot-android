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
}
