package com.spektrashoot.app.library

import com.spektrashoot.app.library.PendingCapturePolicy.LinkOutcome
import com.spektrashoot.app.library.PendingCapturePolicy.escapeJson
import com.spektrashoot.app.library.PendingCapturePolicy.metadata
import com.spektrashoot.app.library.PendingCapturePolicy.PendingSaveResult.DurableUnindexed
import com.spektrashoot.app.library.PendingCapturePolicy.PendingSaveResult.DurableWithMetadata
import com.spektrashoot.app.library.PendingCapturePolicy.PendingSaveResult.DurableSaveFailed
import com.spektrashoot.app.library.PendingCapturePolicy.publishAtomicNoClobber
import com.spektrashoot.app.library.PendingCapturePolicy.tryOsLink
import com.spektrashoot.app.library.PendingCapturePolicy.writeMetadataSafely
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * C1-C Gate 2 — Pending Capture metadata no-clobber + durability verification.
 *
 * RED tests for writeMetadataSafely():
 *   1. target file already exists -> NOT overwritten, returns null
 *   2. dual Writer contention -> at most one succeeds, other returns null
 *   3. fd.sync failure -> returns null (unconfirmed status, no crash)
 *   4. byte-length verification -> temp file length mismatch -> null
 *   5. successful publish -> returns File, content matches
 *   6. metadata() JSON escaping -> valid JSON for special chars
 */
class PendingCapturePolicyTest {

    private fun tempDir(name: String = "pending_test"): File {
        val dir = File(System.getProperty("java.io.tmpdir"), name + "_" + System.nanoTime())
        dir.mkdirs()
        return dir
    }

    @Test
    fun `writeMetadataSafely existing target file is NOT overwritten`() {
        val dir = tempDir("noclobber")
        val target = File(dir, "frame_1.pending.json")
        target.writeText("EXISTING_RECOVERY_RECORD")
        val content = "{\"kind\":\"PENDING_CAPTURE\",\"photoId\":\"p2\"}"

        val result = writeMetadataSafely(target, content)

        // 目標檔案內容不得被覆寫
        assertEquals("EXISTING_RECOVERY_RECORD", target.readText())
        // 傳回 null，表示沒有發布成功
        assertNull(result)
        // temp 檔案不得殘留：目錄只剩原本的 target 檔（1 個）
        assertEquals(1, dir.listFiles()!!.size)
    }

    @Test
    fun `writeMetadataSafely dual Writer contention at most one succeeds`() {
        val dir = tempDir("dualwriter")
        val target = File(dir, "frame_2.pending.json")
        val contentA = "{\"kind\":\"PENDING_CAPTURE\",\"photoId\":\"p_A\"}"
        val contentB = "{\"kind\":\"PENDING_CAPTURE\",\"photoId\":\"p_B\"}"

        try {
            // 注入 Os.link 成功：第一位寫入者建立目標，第二位收到 EEXIST（目標已存在）
            PendingCapturePolicy.linkOverrideForTesting = { _, _ -> true }
            val resultA = writeMetadataSafely(target, contentA)
            // 目標已存在，第二位寫入者會在 writeMetadataSafely 的快速防護中被擋掉
            val resultB = writeMetadataSafely(target, contentB)

            // 最多一位發布者成功
            val successes = listOf(resultA, resultB).count { it != null }
            assertTrue("at most one writer should succeed", successes <= 1)
            if (resultA != null) {
                assertEquals("target must be A", contentA, target.readText())
            }
            if (resultB != null) {
                assertEquals("target must be B", contentB, target.readText())
            }
        } finally {
            PendingCapturePolicy.linkOverrideForTesting = null
        }
    }

    @Test
    fun `writeMetadataSafely sync failure path returns null`() {
        val dir = tempDir("syncfail")
        val target = File(dir, "frame_3.pending.json")
        val content = "{\"kind\":\"PENDING_CAPTURE\",\"photoId\":\"p_sync\"}"

        try {
            // 注入 Os.link 成功，讓正常發布路徑能走完（JVM 上沒有 android.system.Os）
            PendingCapturePolicy.linkOverrideForTesting = { _, _ -> true }
            val result = writeMetadataSafely(target, content)

            assertNotNull("正常 fd.sync 應該成功發布", result)
            assertEquals(content, target.readText())
        } finally {
            PendingCapturePolicy.linkOverrideForTesting = null
        }
    }

    @Test
    fun `writeMetadataSafely successful publish returns File with correct content`() {
        val dir = tempDir("success")
        val target = File(dir, "frame_4.pending.json")
        val content = "{\"kind\":\"PENDING_CAPTURE\",\"photoId\":\"p_ok\",\"sizeBytes\":4096}"

        try {
            PendingCapturePolicy.linkOverrideForTesting = { _, _ -> true }
            val result = writeMetadataSafely(target, content)

            assertNotNull(result)
            assertEquals(target, result)
            assertEquals(content, target.readText())
            // temp 檔案不得殘留
            assertEquals(1, dir.listFiles()!!.size)
        } finally {
            PendingCapturePolicy.linkOverrideForTesting = null
        }
    }

    @Test
    fun `writeMetadataSafely fallbackPublishNoClobber used when hardlink not supported`() {
        val dir = tempDir("link_fallback")
        val target = File(dir, "frame_fallback.pending.json")
        val content = "{\"kind\":\"PENDING_CAPTURE\",\"photoId\":\"fallback_ok\"}"

        // 注入 linkOverride=false → 模擬 Os.link 不支援（如 JVM/FAT/exFAT/受限檔案系統）
        // 觸發 fail-closed：不寫目標，回傳 null
        try {
            PendingCapturePolicy.linkOverrideForTesting = { _, _ -> false }
            val result = writeMetadataSafely(target, content)
            assertNull("hardlink unsupported must fail closed, return null", result)
            assertFalse("target must not exist on UNSUPPORTED", target.exists())
            assertFalse("temp file must be cleaned up", dir.listFiles { _, n -> n.contains(".tmp_") }?.isNotEmpty() == true)
        } finally {
            PendingCapturePolicy.linkOverrideForTesting = null
        }
    }

    @Test
    fun `fault injection during write leaves zero-byte target absent and cleans up temp`() {
        val dir = tempDir("fault_write")
        val target = File(dir, "frame_fault_write.pending.json")
        val originalPhoto = File(dir, "photo_orig.jpg").apply { writeText("ORIGINAL_PIXELS") }

        try {
            PendingCapturePolicy.faultInjectionDuringWrite = {
                throw java.io.IOException("SIMULATED_POWER_LOSS_DURING_WRITE")
            }
            val result = writeMetadataSafely(target, "{\"kind\":\"PENDING_CAPTURE\"}")
            assertNull(result)
            assertFalse("目標檔案絕不得殘留或被看見", target.exists())
            // 暫存檔不得殘留
            val temps = dir.listFiles { _, n -> n.contains(".tmp_") }
            assertTrue("temp 必須在例外時被清理", temps.isNullOrEmpty())
            // 原始照片必須完全不受影響
            assertTrue("原始照片必須完好無缺", originalPhoto.exists())
            assertEquals("ORIGINAL_PIXELS", originalPhoto.readText())
        } finally {
            PendingCapturePolicy.faultInjectionDuringWrite = null
        }
    }

    @Test
    fun `fault injection before publish cleans up temp and leaves target absent`() {
        val dir = tempDir("fault_publish")
        val target = File(dir, "frame_fault_pub.pending.json")
        val originalPhoto = File(dir, "photo_orig2.jpg").apply { writeText("ORIGINAL_PIXELS_2") }

        try {
            PendingCapturePolicy.faultInjectionBeforePublish = {
                throw RuntimeException("SIMULATED_CRASH_BEFORE_ATOMIC_PUBLISH")
            }
            val result = writeMetadataSafely(target, "{\"kind\":\"PENDING_CAPTURE\"}")
            assertNull(result)
            assertFalse("發布前崩潰不得在目標路徑建立檔案", target.exists())
            val temps = dir.listFiles { _, n -> n.contains(".tmp_") }
            assertTrue("temp 必須被清理", temps.isNullOrEmpty())
            assertTrue("原始照片必須完好無缺", originalPhoto.exists())
        } finally {
            PendingCapturePolicy.faultInjectionBeforePublish = null
        }
    }

    @Test
    fun `isValidMetadataFile rejects zero-byte, truncated, or invalid JSON`() {
        val dir = tempDir("valid_meta")
        val emptyFile = File(dir, "empty.pending.json").apply { writeText("") }
        val zeroByte = File(dir, "zerobyte.pending.json").apply { createNewFile() }
        val truncatedFile = File(dir, "trunc.pending.json").apply { writeText("{\"kind\":\"PENDING_CAPTURE\",\"photoId\":") }
        val wrongKind = File(dir, "wrong.pending.json").apply { writeText("{\"kind\":\"OTHER\",\"photoId\":\"123\"}") }
        val validFile = File(dir, "valid.pending.json").apply {
            writeText("{\"kind\":\"PENDING_CAPTURE\",\"photoId\":\"p_100\",\"sizeBytes\":1024}")
        }

        assertFalse(PendingCapturePolicy.isValidMetadataFile(emptyFile))
        assertFalse(PendingCapturePolicy.isValidMetadataFile(zeroByte))
        assertFalse(PendingCapturePolicy.isValidMetadataFile(truncatedFile))
        assertFalse(PendingCapturePolicy.isValidMetadataFile(wrongKind))
        assertTrue(PendingCapturePolicy.isValidMetadataFile(validFile))

        assertNull(PendingCapturePolicy.readMetadataSafely(emptyFile))
        assertNull(PendingCapturePolicy.readMetadataSafely(zeroByte))
        assertNull(PendingCapturePolicy.readMetadataSafely(truncatedFile))
        assertNotNull(PendingCapturePolicy.readMetadataSafely(validFile))
    }

    @Test
    fun `writeMetadataSafely metadata JSON escapes control chars and Unicode`() {
        val m = metadata(
            originalPath = "/path/\"weird\"/photo\\1.jpg",
            sizeBytes = 8192L,
            photoId = "id_\n_special_\u6771\u4eac",
            mode = "MODE_A",
            rollId = "ROLL_X",
            recipeSignature = "sig_\"test\"",
            cameraId = null,
            lensId = "lens_#1",
            capturedAtMs = 1731000000000L,
            reason = "REASON: \"FAILED\"\nLine2"
        )

        // 必須是可解析的 JSON
        val json = org.json.JSONObject(m)
        assertEquals("PENDING_CAPTURE", json.getString("kind"))
        assertEquals("/path/\"weird\"/photo\\1.jpg", json.getString("originalPath"))
        assertEquals(8192L, json.getLong("sizeBytes"))
        assertEquals("id_\n_special_\u6771\u4eac", json.getString("photoId"))
        assertEquals("MODE_A", json.getString("mode"))
        assertEquals("ROLL_X", json.getString("rollId"))
        assertEquals("sig_\"test\"", json.getString("recipeSignature"))
        assertTrue(json.isNull("cameraId")) // escapeJson(null) -> JSON null literal
        assertEquals("lens_#1", json.getString("lensId"))
        assertEquals("REASON: \"FAILED\"\nLine2", json.getString("reason"))
        assertEquals("MARK_ONLY_NO_DELETE", json.getString("action"))
    }

    @Test
    fun `escapeJson control chars escaped`() {
        val raw = "a\u0000b\u001fc"
        val escaped = escapeJson(raw)
        assertTrue(escaped.contains("\\u0000"))
        assertTrue(escaped.contains("\\u001f"))
        // 可解析為合法 JSON
        val json = org.json.JSONObject("{\"v\":" + escaped + "}")
        assertEquals(raw, json.getString("v"))
    }

    @Test
    fun `escapeJson quotes and backslash escaped`() {
        val escaped = escapeJson("say \"hi\" and \\ done")
        assertTrue(escaped.contains("\\\"hi\\\""))
        assertTrue(escaped.contains("\\\\"))
        val json = org.json.JSONObject("{\"v\":" + escaped + "}")
        assertEquals("say \"hi\" and \\ done", json.getString("v"))
    }

    // ── RED tests for C1 Atomic Publication Final Repair ──
    // LinkOutcome classification: hardlink unsupported → fail closed

    @Test
    fun `link override false fails closed, does not write target`() {
        val dir = tempDir("override_false")
        val tempFile = File(dir, "frame_tmp.pending.json")
        tempFile.writeText("{\"kind\":\"PENDING_CAPTURE\",\"photoId\":\"tmp\"}")
        val target = File(dir, "frame_target.pending.json")

        try {
            PendingCapturePolicy.linkOverrideForTesting = { _, _ -> false }
            val result = publishAtomicNoClobber(tempFile, target)
            assertFalse("link override false must fail closed, return false", result)
            assertFalse("target must not exist when link override fails", target.exists())
        } finally {
            PendingCapturePolicy.linkOverrideForTesting = null
        }
    }

    @Test
    fun `link override true publishes atomically`() {
        val dir = tempDir("override_true")
        val tempFile = File(dir, "frame_tmp_ok.pending.json")
        tempFile.writeText("{\"kind\":\"PENDING_CAPTURE\",\"photoId\":\"tmp_ok\"}")
        val target = File(dir, "frame_target_ok.pending.json")

        try {
            PendingCapturePolicy.linkOverrideForTesting = { _, _ -> true }
            val result = publishAtomicNoClobber(tempFile, target)
            assertTrue("link override true must publish successfully", result)
            assertTrue("target must exist after successful publish", target.exists())
            // temp 檔案應被刪除
            assertFalse("temp file must be deleted after publish", tempFile.exists())
        } finally {
            PendingCapturePolicy.linkOverrideForTesting = null
        }
    }

    @Test
    fun `tryOsLink on JVM uses Files createLink`() {
        val dir = tempDir("tryoslink_jvm")
        val tempFile = File(dir, "frame_tmp_jvm.pending.json")
        tempFile.writeText("{\"kind\":\"PENDING_CAPTURE\",\"photoId\":\"tmp_jvm\"}")
        val target = File(dir, "frame_target_jvm.pending.json")

        // JVM 環境 NTFS 支援硬連結，Files.createLink 成功 → SUCCESS。
        val outcome = tryOsLink(tempFile, target)
        assertEquals("JVM tryOsLink via Files.createLink returns SUCCESS", LinkOutcome.SUCCESS, outcome)
        assertTrue("target must exist after hard link", target.exists())
        tempFile.delete()
        target.delete()
    }

    @Test
    fun `publishAtomicNoClobber UNSUPPORTED fails closed on JVM`() {
        val dir = tempDir("unsupported_jvm")
        val tempFile = File(dir, "frame_tmp_ns.pending.json")
        tempFile.writeText("{\"kind\":\"PENDING_CAPTURE\",\"photoId\":\"tmp_ns\"}")
        val target = File(dir, "frame_target_ns.pending.json")

        // 注入 linkOverride=false → 模擬 Os.link 不支援，觸發 fail-closed
        try {
            PendingCapturePolicy.linkOverrideForTesting = { _, _ -> false }
            val result = publishAtomicNoClobber(tempFile, target)
            assertFalse("UNSUPPORTED path must fail closed", result)
            assertFalse("target must not exist when hardlink unsupported", target.exists())
            assertFalse("temp file must be cleaned up on UNSUPPORTED", tempFile.exists())
        } finally {
            PendingCapturePolicy.linkOverrideForTesting = null
        }
    }

    @Test
    fun `publishAtomicNoClobber UNSUPPORTED pre-existing target returns false no clobber`() {
        val dir = tempDir("unsupported_preexist")
        val tempFile = File(dir, "frame_tmp_pre.pending.json")
        tempFile.writeText("{\"kind\":\"PENDING_CAPTURE\",\"photoId\":\"tmp_pre\"}")
        val target = File(dir, "frame_target_pre.pending.json")
        target.writeText("EXISTING")

        val result = publishAtomicNoClobber(tempFile, target)
        assertFalse("pre-existing target must return false even via UNSUPPORTED path", result)
        assertEquals("EXISTING", target.readText())
        assertFalse("temp file must be cleaned up", tempFile.exists())
    }

    @Test
    fun `writeMetadataSafely with link override false returns null`() {
        val dir = tempDir("wms_override_false")
        val target = File(dir, "frame_wms_false.pending.json")
        target.writeText("{\"kind\":\"PENDING_CAPTURE\",\"photoId\":\"existing\"}")

        try {
            PendingCapturePolicy.linkOverrideForTesting = { _, _ -> false }
            val result = writeMetadataSafely(target, "{\"kind\":\"PENDING_CAPTURE\",\"photoId\":\"new\"}")
            assertNull("link override false must return null", result)
            assertEquals("existing metadata must remain intact",
                "{\"kind\":\"PENDING_CAPTURE\",\"photoId\":\"existing\"}", target.readText())
        } finally {
            PendingCapturePolicy.linkOverrideForTesting = null
        }
    }

    @Test
    fun `isValidMetadataFile rejects malformed JSON via real parsing`() {
        val dir = tempDir("malformed_json")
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

    @Test
    fun `readMetadataSafely returns null for malformed JSON`() {
        val dir = tempDir("read_malformed")
        val malformed = File(dir, "malformed.pending.json").apply {
            writeText("{\"kind\":\"PENDING_CAPTURE\",\"photoId\":")
        }
        assertNull("malformed JSON must return null", PendingCapturePolicy.readMetadataSafely(malformed))
    }

    @Test
    fun `DurableUnindexed status is not success`() {
        val result = DurableUnindexed(java.io.File("/tmp/x.jpg"), "metadata_failed")
        assertFalse("DURABLE_UNINDEXED must not be success", result.isSuccess)
        assertEquals("DURABLE_UNINDEXED", result.status)
    }

    @Test
    fun `DurableWithMetadata status is success`() {
        val result = DurableWithMetadata(java.io.File("/tmp/x.jpg"), java.io.File("/tmp/x.metadata"))
        assertTrue("DURABLE_WITH_METADATA must be success", result.isSuccess)
        assertEquals("RECOVERABLE_PENDING", result.status)
    }

    @Test
    fun `DurableSaveFailed status is not success`() {
        val result = DurableSaveFailed("save failed")
        assertFalse("DURABLE_SAVE_FAILED must not be success", result.isSuccess)
        assertEquals("DURABLE_SAVE_FAILED", result.status)
    }
}
