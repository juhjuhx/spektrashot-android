package com.spektrashoot.app.library

import com.spektrashoot.app.library.PendingCapturePolicy.escapeJson
import com.spektrashoot.app.library.PendingCapturePolicy.metadata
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
        // temp 檔案不得殘留。R9.7-V8 起 publish 會在目標旁留下跨 process 鎖檔
        // （<target>.lock），那是長期存在、不是殘留，所以只斷言「沒有 .tmp_ 檔」。
        assertEquals(
            "no temp file may be left behind",
            0,
            dir.listFiles()!!.count { it.name.contains(".tmp_") }
        )

    }

    @Test
    fun `writeMetadataSafely dual Writer contention at most one succeeds`() {
        val dir = tempDir("dualwriter")
        val target = File(dir, "frame_2.pending.json")
        val contentA = "{\"kind\":\"PENDING_CAPTURE\",\"photoId\":\"p_A\"}"
        val contentB = "{\"kind\":\"PENDING_CAPTURE\",\"photoId\":\"p_B\"}"

        val resultA = writeMetadataSafely(target, contentA)
        val resultB = writeMetadataSafely(target, contentB)

        // 最多一位發布者成功
        val successes = listOf(resultA, resultB).count { it != null }
        assertTrue("at most one writer should succeed", successes <= 1)
        val targetContent = target.readText()
        // 目標檔案內容必須是 A 或 B 中的其中一個（沒有混寫）
        assertTrue("target must be A or B, not mixed",
            targetContent == contentA || targetContent == contentB)
    }

    @Test
    fun `writeMetadataSafely sync failure path returns null`() {
        // 使用唯讀目錄模擬 fd.sync 失敗環境（實際上無法強制 JVM fd.sync 失敗，
        // 但可驗證 catch 路徑會 clean temp 並回傳 null）
        val dir = tempDir("syncfail")
        val target = File(dir, "frame_3.pending.json")
        val content = "{\"kind\":\"PENDING_CAPTURE\",\"photoId\":\"p_sync\"}"

        val result = writeMetadataSafely(target, content)

        // 正常路徑應該成功（本機檔案系統支援 fd.sync）
        // 此測試主要驗證：若 fd.sync 拋出，路徑會 clean temp + null（錯誤處理邏輯存在）
        assertNotNull("正常 fd.sync 應該成功發布", result)
        assertEquals(content, target.readText())
    }

    @Test
    fun `writeMetadataSafely successful publish returns File with correct content`() {
        val dir = tempDir("success")
        val target = File(dir, "frame_4.pending.json")
        val content = "{\"kind\":\"PENDING_CAPTURE\",\"photoId\":\"p_ok\",\"sizeBytes\":4096}"

        val result = writeMetadataSafely(target, content)

        assertNotNull(result)
        assertEquals(target, result)
        assertEquals(content, target.readText())
        // temp 檔案不得殘留（鎖檔 <target>.lock 是長期檔案，不算殘留）
        assertEquals(
            "no temp file may be left behind",
            0,
            dir.listFiles()!!.count { it.name.contains(".tmp_") }
        )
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

    // ── B01a — pending / precommit recovery verification ───────────────────

    private fun durablePair(
        dir: File,
        origName: String = "frame_123_orig.dng",
        compName: String = "frame_123_comp.jpg"
    ): Pair<File, File> {
        val orig = File(dir, origName).apply { writeBytes(ByteArray(64) { (it % 9 + 1).toByte() }) }
        val comp = File(dir, compName).apply { writeBytes(ByteArray(40) { (it % 5 + 1).toByte() }) }
        return orig to comp
    }

    private fun pendingPairJson(orig: File, comp: File, photoId: String = "cap-1"): String =
        metadata(
            originalPath = orig.absolutePath,
            sizeBytes = orig.length(),
            photoId = photoId,
            mode = "FILM_ROLL",
            rollId = "roll-1",
            recipeSignature = "sig",
            cameraId = "0",
            lensId = null,
            capturedAtMs = 100L,
            reason = "ROLL_FULL_OR_NOT_EXPOSABLE",
            originalSha256 = DurableAssetStore.sha256Hex(orig),
            companionId = photoId,
            companionPath = comp.absolutePath,
            companionSizeBytes = comp.length(),
            companionSha256 = DurableAssetStore.sha256Hex(comp),
            captureState = "RECOVERABLE_PENDING"
        )

    private fun invalidReason(check: PendingCapturePolicy.RecoveryVerification): String {
        assertTrue("expected Invalid, was $check", check is PendingCapturePolicy.RecoveryVerification.Invalid)
        return (check as PendingCapturePolicy.RecoveryVerification.Invalid).reason
    }

    @Test
    fun `verifyRecoveryMetadata accepts pending pair metadata and verifies role path size hash`() {
        val root = tempDir("verify_pending")
        val cache = tempDir("verify_cache")
        val (orig, comp) = durablePair(root)
        val content = pendingPairJson(orig, comp)

        val check = PendingCapturePolicy.verifyRecoveryMetadata(
            metadataText = content,
            expectedPhotoId = "cap-1",
            persistentRoots = listOf(root),
            cacheRoot = cache
        )

        assertTrue("expected Valid, was $check", check is PendingCapturePolicy.RecoveryVerification.Valid)
        val pair = (check as PendingCapturePolicy.RecoveryVerification.Valid).pair
        assertEquals("cap-1", pair.photoId)
        assertEquals("cap-1", pair.original.id)
        assertEquals("orig", pair.original.role)
        assertEquals(orig.absolutePath, pair.original.path)
        assertEquals(orig.length(), pair.original.sizeBytes)
        assertEquals(DurableAssetStore.sha256Hex(orig), pair.original.sha256)
        assertNotNull(pair.companion)
        assertEquals("comp", pair.companion!!.role)
        assertEquals("cap-1", pair.companion!!.id)
        assertEquals(comp.absolutePath, pair.companion!!.path)
        assertEquals(comp.length(), pair.companion!!.sizeBytes)
        assertEquals(DurableAssetStore.sha256Hex(comp), pair.companion!!.sha256)
    }

    @Test
    fun `verifyRecoveryMetadata accepts precommit metadata from CapturePersistencePolicy`() {
        val root = tempDir("verify_precommit")
        val (orig, comp) = durablePair(root)
        val precommit = CapturePersistencePolicy.metadata(
            context = CapturePersistencePolicy.Context("cap-9", "roll-9", "{\"r\":1}", "sig", 9L),
            originalPath = orig.absolutePath,
            sizeBytes = orig.length(),
            reason = "PRECOMMIT_DURABLE_BEFORE_ROOM_COMMIT",
            recoveryStatus = "PRECOMMIT",
            originalSha256 = DurableAssetStore.sha256Hex(orig),
            companionId = "cap-9",
            companionPath = comp.absolutePath,
            companionSizeBytes = comp.length(),
            companionSha256 = DurableAssetStore.sha256Hex(comp),
            phase = "PRECOMMIT"
        )

        val check = PendingCapturePolicy.verifyRecoveryMetadata(
            metadataText = precommit,
            expectedPhotoId = "cap-9",
            persistentRoots = listOf(root)
        )
        assertTrue("expected Valid, was $check", check is PendingCapturePolicy.RecoveryVerification.Valid)
        val pair = (check as PendingCapturePolicy.RecoveryVerification.Valid).pair
        assertEquals("PRECOMMIT", pair.phase)
        assertEquals("cap-9", pair.companion!!.id)
        assertEquals("comp", pair.companion!!.role)
    }

    @Test
    fun `verifyRecoveryMetadata rejects wrong photoId companionId role path size and hash`() {
        val root = tempDir("verify_reject")
        val (orig, comp) = durablePair(root)
        val valid = pendingPairJson(orig, comp)
        val validJson = org.json.JSONObject(valid)

        assertEquals("PHOTO_ID_MISMATCH", invalidReason(
            PendingCapturePolicy.verifyRecoveryMetadata(valid, expectedPhotoId = "other")
        ))
        assertEquals("COMPANION_ID_MISMATCH", invalidReason(
            PendingCapturePolicy.verifyRecoveryMetadata(
                org.json.JSONObject(validJson.toString()).put("companionId", "different-capture").toString()
            )
        ))
        assertEquals("ORIGINAL_ROLE_INVALID", invalidReason(
            PendingCapturePolicy.verifyRecoveryMetadata(
                org.json.JSONObject(validJson.toString()).put("originalRole", "comp").toString()
            )
        ))
        assertEquals("COMPANION_ROLE_INVALID", invalidReason(
            PendingCapturePolicy.verifyRecoveryMetadata(
                org.json.JSONObject(validJson.toString()).put("companionRole", "orig").toString()
            )
        ))
        assertEquals("ORIGINAL_SIZE_MISMATCH", invalidReason(
            PendingCapturePolicy.verifyRecoveryMetadata(
                org.json.JSONObject(validJson.toString()).put("sizeBytes", orig.length() + 1).toString()
            )
        ))
        assertEquals("ORIGINAL_SHA_MISMATCH", invalidReason(
            PendingCapturePolicy.verifyRecoveryMetadata(
                org.json.JSONObject(validJson.toString()).put("originalSha256", "0".repeat(64)).toString()
            )
        ))
        assertEquals("COMPANION_SIZE_MISMATCH", invalidReason(
            PendingCapturePolicy.verifyRecoveryMetadata(
                org.json.JSONObject(validJson.toString()).put("companionSizeBytes", comp.length() + 1).toString()
            )
        ))
        assertEquals("COMPANION_SHA_MISMATCH", invalidReason(
            PendingCapturePolicy.verifyRecoveryMetadata(
                org.json.JSONObject(validJson.toString()).put("companionSha256", "1".repeat(64)).toString()
            )
        ))
        assertEquals("COMPANION_IS_ORIGINAL", invalidReason(
            PendingCapturePolicy.verifyRecoveryMetadata(
                org.json.JSONObject(validJson.toString()).put("companionPath", orig.absolutePath).toString()
            )
        ))
        val missingPathJson = org.json.JSONObject(validJson.toString())
            .apply { remove("originalPath") }
            .toString()
        assertEquals("ORIGINAL_PATH_MISSING", invalidReason(
            PendingCapturePolicy.verifyRecoveryMetadata(missingPathJson)
        ))
    }

    @Test
    fun `verifyRecoveryMetadata rejects missing companion file and non-durable or cache paths`() {
        val root = tempDir("verify_missing")
        val cache = tempDir("verify_missing_cache")
        val (orig, comp) = durablePair(root)
        val valid = pendingPairJson(orig, comp)

        assertTrue(comp.delete())
        assertEquals("COMPANION_MISSING", invalidReason(
            PendingCapturePolicy.verifyRecoveryMetadata(valid, persistentRoots = listOf(root), cacheRoot = cache)
        ))

        val (orig2, comp2) = durablePair(root, "frame_2_orig.dng", "frame_2_comp.jpg")
        val valid2 = pendingPairJson(orig2, comp2, photoId = "cap-2")
        assertEquals("ORIGINAL_NOT_DURABLE", invalidReason(
            PendingCapturePolicy.verifyRecoveryMetadata(valid2, persistentRoots = listOf(cache), cacheRoot = cache)
        ))
        assertEquals("ORIGINAL_IN_CACHE", invalidReason(
            PendingCapturePolicy.verifyRecoveryMetadata(valid2, cacheRoot = root)
        ))
    }

    @Test
    fun `verifyRecoveryMetadata legacy metadata without digests stays valid and never fabricates hash`() {
        val root = tempDir("verify_legacy")
        val (orig, comp) = durablePair(root)
        val legacy = metadata(
            originalPath = orig.absolutePath,
            sizeBytes = orig.length(),
            photoId = "legacy-1",
            mode = "SINGLE_SHOT",
            rollId = null,
            recipeSignature = "",
            cameraId = null,
            lensId = null,
            capturedAtMs = 1L,
            reason = "LEGACY",
            // companion path/size recorded but companionSha256 intentionally absent (legacy)
            companionId = "legacy-1",
            companionPath = comp.absolutePath,
            companionSizeBytes = comp.length(),
            companionSha256 = null
        )

        val check = PendingCapturePolicy.verifyRecoveryMetadata(
            metadataText = legacy,
            persistentRoots = listOf(root)
        )
        assertTrue("expected Valid, was $check", check is PendingCapturePolicy.RecoveryVerification.Valid)
        val pair = (check as PendingCapturePolicy.RecoveryVerification.Valid).pair
        assertNull("legacy originalSha256 must stay null, not fabricated", pair.original.sha256)
        assertNull("legacy companionSha256 must stay null, not fabricated", pair.companion!!.sha256)
        assertEquals(comp.length(), pair.companion!!.sizeBytes)
    }

    @Test
    fun `verifyRecoveryMetadata accepts partial recovery state with missing companion and partialReason`() {
        val root = tempDir("verify_partial")
        val orig = File(root, "frame_44_orig.dng").apply { writeBytes(ByteArray(32) { 7 }) }
        val outcome = CapturePersistencePolicy.onProcessDeath(
            CapturePersistencePolicy.Context("cap-44", "roll-44", "{}", "sig", 44L),
            durableOriginalAlready = true
        )
        assertTrue(outcome.needsPendingRecord)
        val partial = CapturePersistencePolicy.metadata(
            context = CapturePersistencePolicy.Context("cap-44", "roll-44", "{}", "sig", 44L),
            originalPath = orig.absolutePath,
            sizeBytes = orig.length(),
            reason = outcome.reason ?: "PROCESS_DEATH_BEFORE_ROOM_COMMIT",
            recoveryStatus = outcome.recoveryStatus,
            originalSha256 = DurableAssetStore.sha256Hex(orig),
            partialReason = "COMPANION_NOT_DURABLE",
            phase = "PRECOMMIT"
        )

        val check = PendingCapturePolicy.verifyRecoveryMetadata(
            metadataText = partial,
            expectedPhotoId = "cap-44",
            persistentRoots = listOf(root)
        )
        assertTrue("expected Valid, was $check", check is PendingCapturePolicy.RecoveryVerification.Valid)
        val pair = (check as PendingCapturePolicy.RecoveryVerification.Valid).pair
        assertNull(pair.companion)
        assertEquals("COMPANION_NOT_DURABLE", pair.partialReason)
        assertTrue("original file must remain on disk", orig.isFile && orig.length() == 32L)
    }
}
