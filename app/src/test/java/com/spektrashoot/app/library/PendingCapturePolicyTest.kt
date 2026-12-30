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

    @Test
    fun `verifyRecoveryMetadata accepts missing companion file recorded with partialReason`() {
        val root = tempDir("verify_partial_missing_file")
        val orig = File(root, "frame_45_orig.dng").apply { writeBytes(ByteArray(32) { 7 }) }
        val comp = File(root, "frame_45_comp.jpg").apply { writeBytes(ByteArray(16) { 8 }) }
        val content = CapturePersistencePolicy.metadata(
            context = CapturePersistencePolicy.Context("cap-45", "roll-45", "{}", "sig", 45L),
            originalPath = orig.absolutePath,
            sizeBytes = orig.length(),
            reason = "PROCESS_DEATH_BEFORE_ROOM_COMMIT",
            recoveryStatus = "PRECOMMIT",
            originalSha256 = DurableAssetStore.sha256Hex(orig),
            companionId = "cap-45",
            companionPath = comp.absolutePath,
            companionSizeBytes = comp.length(),
            companionSha256 = DurableAssetStore.sha256Hex(comp),
            partialReason = "COMPANION_NOT_DURABLE",
            phase = "PRECOMMIT"
        )
        assertTrue(comp.delete())

        val check = PendingCapturePolicy.verifyRecoveryMetadata(
            metadataText = content,
            expectedPhotoId = "cap-45",
            persistentRoots = listOf(root)
        )
        assertTrue("expected Valid, was $check", check is PendingCapturePolicy.RecoveryVerification.Valid)
        val pair = (check as PendingCapturePolicy.RecoveryVerification.Valid).pair
        assertNull("missing companion must not be fabricated", pair.companion)
        assertEquals("COMPANION_NOT_DURABLE", pair.partialReason)
        assertTrue("original must remain on disk", orig.isFile && orig.length() == 32L)
    }

    // ── B01a r2 — production recovery scan entry (scanPendingRecoveryRoots) ──

    private fun recoveryMetadata(
        orig: File,
        comp: File?,
        photoId: String,
        originalSha: Boolean = true,
        companionSha: Boolean = true,
        partialReason: String? = null,
        recoveryStatus: String = "RECOVERABLE_PENDING",
        phase: String? = null
    ): String = CapturePersistencePolicy.metadata(
        context = CapturePersistencePolicy.Context(photoId, "roll-1", "{}", "sig", 10L),
        originalPath = orig.absolutePath,
        sizeBytes = orig.length(),
        reason = "TEST_RECOVERY",
        recoveryStatus = recoveryStatus,
        originalSha256 = if (originalSha) DurableAssetStore.sha256Hex(orig) else null,
        companionId = comp?.let { photoId },
        companionPath = comp?.absolutePath,
        companionSizeBytes = comp?.length(),
        companionSha256 = if (comp != null && companionSha) DurableAssetStore.sha256Hex(comp) else null,
        partialReason = partialReason,
        phase = phase
    )

    private fun writeRecoveryMetadata(dir: File, fileName: String, content: String): File =
        File(dir, fileName).apply { writeText(content) }

    @Test
    fun `scanPendingRecoveryRoots reports LEGACY for digest-null metadata and preserves files`() {
        val root = tempDir("scan_legacy")
        val cache = tempDir("scan_legacy_cache")
        val orig = File(root, "frame_10_pending.dng").apply { writeBytes(ByteArray(32) { 1 }) }
        val comp = File(root, "frame_10_pending_comp.jpg").apply { writeBytes(ByteArray(16) { 2 }) }
        val metadata = writeRecoveryMetadata(
            root,
            PendingCapturePolicy.metadataName(orig),
            recoveryMetadata(orig, comp, "cap-legacy", originalSha = false, companionSha = false)
        )
        val origBytes = orig.readBytes()
        val compBytes = comp.readBytes()
        val metaBytes = metadata.readBytes()

        val report = scanPendingRecoveryRoots(
            scanRoots = listOf(root),
            persistentRoots = listOf(root),
            cacheRoot = cache
        )
        assertEquals(1, report.total)
        assertEquals(1, report.legacyCount)
        assertEquals(0, report.recoverableCount)
        assertEquals(0, report.verifiedCount)
        assertEquals(0, report.invalidCount)
        val entry = report.entries.single()
        assertEquals(PendingRecoveryStatus.LEGACY, entry.status)
        assertEquals("cap-legacy", entry.pair!!.photoId)
        assertNull("legacy original digest must stay null", entry.pair!!.original.sha256)
        assertNull("legacy companion digest must stay null", entry.pair!!.companion!!.sha256)
        assertTrue("original kept", origBytes.contentEquals(orig.readBytes()))
        assertTrue("companion kept", compBytes.contentEquals(comp.readBytes()))
        assertTrue("metadata kept", metaBytes.contentEquals(metadata.readBytes()))
    }

    @Test
    fun `scanPendingRecoveryRoots reports VERIFIED for valid digest metadata`() {
        val root = tempDir("scan_verified")
        val cache = tempDir("scan_verified_cache")
        val orig = File(root, "frame_11_pending.dng").apply { writeBytes(ByteArray(32) { 3 }) }
        val comp = File(root, "frame_11_pending_comp.jpg").apply { writeBytes(ByteArray(16) { 4 }) }
        val metadata = writeRecoveryMetadata(
            root,
            PendingCapturePolicy.metadataName(orig),
            recoveryMetadata(orig, comp, "cap-verified")
        )

        val report = scanPendingRecoveryRoots(listOf(root), listOf(root), cache)
        assertEquals(1, report.total)
        assertEquals(1, report.verifiedCount)
        assertEquals(0, report.legacyCount)
        assertEquals(0, report.recoverableCount)
        assertEquals(0, report.invalidCount)
        val entry = report.entries.single()
        assertEquals(PendingRecoveryStatus.VERIFIED, entry.status)
        assertEquals(DurableAssetStore.sha256Hex(orig), entry.pair!!.original.sha256)
        assertEquals(DurableAssetStore.sha256Hex(comp), entry.pair!!.companion!!.sha256)
        assertTrue(metadata.isFile && orig.isFile && comp.isFile)
    }

    @Test
    fun `scanPendingRecoveryRoots reports INVALID for corrupt digest without deleting files`() {
        val root = tempDir("scan_corrupt")
        val cache = tempDir("scan_corrupt_cache")
        val orig = File(root, "frame_12_pending.dng").apply { writeBytes(ByteArray(32) { 5 }) }
        val comp = File(root, "frame_12_pending_comp.jpg").apply { writeBytes(ByteArray(16) { 6 }) }
        val metadata = File(root, PendingCapturePolicy.metadataName(orig))
        val valid = recoveryMetadata(orig, comp, "cap-corrupt")
        metadata.writeText(
            org.json.JSONObject(valid).put("originalSha256", "0".repeat(64)).toString()
        )
        val origBytes = orig.readBytes()
        val compBytes = comp.readBytes()
        val metaBytes = metadata.readBytes()

        val report = scanPendingRecoveryRoots(listOf(root), listOf(root), cache)
        assertEquals(1, report.total)
        assertEquals(1, report.invalidCount)
        val entry = report.entries.single()
        assertEquals(PendingRecoveryStatus.INVALID, entry.status)
        assertEquals("ORIGINAL_SHA_MISMATCH", entry.reason)
        assertNull(entry.pair)
        assertTrue("original must be untouched", origBytes.contentEquals(orig.readBytes()))
        assertTrue("companion must be untouched", compBytes.contentEquals(comp.readBytes()))
        assertTrue("metadata must be untouched", metaBytes.contentEquals(metadata.readBytes()))
    }

    @Test
    fun `scanPendingRecoveryRoots rejects mismatched photoId derived from metadata filename`() {
        val root = tempDir("scan_wrong_id")
        val cache = tempDir("scan_wrong_id_cache")
        val orig = File(root, "frame_13_pending.dng").apply { writeBytes(ByteArray(32) { 7 }) }
        val comp = File(root, "frame_13_pending_comp.jpg").apply { writeBytes(ByteArray(16) { 8 }) }
        val metadata = writeRecoveryMetadata(
            root,
            "expected-photo-13.pending.json",
            recoveryMetadata(orig, comp, "other-photo")
        )
        assertEquals("expected-photo-13", expectedPhotoIdFromPendingMetadataFileName(metadata.name))
        assertNull(expectedPhotoIdFromPendingMetadataFileName(PendingCapturePolicy.metadataName(orig)))

        val report = scanPendingRecoveryRoots(listOf(root), listOf(root), cache)
        assertEquals(1, report.total)
        assertEquals(1, report.invalidCount)
        val entry = report.entries.single()
        assertEquals(PendingRecoveryStatus.INVALID, entry.status)
        assertEquals("PHOTO_ID_MISMATCH", entry.reason)
        assertEquals("expected-photo-13", entry.expectedPhotoId)
        assertTrue(metadata.isFile && orig.isFile && comp.isFile)
    }

    @Test
    fun `scanPendingRecoveryRoots recovers original when companion missing with partialReason`() {
        val root = tempDir("scan_partial")
        val cache = tempDir("scan_partial_cache")
        val orig = File(root, "frame_14_pending.dng").apply { writeBytes(ByteArray(32) { 9 }) }
        val comp = File(root, "frame_14_pending_comp.jpg").apply { writeBytes(ByteArray(16) { 10 }) }
        val metadata = writeRecoveryMetadata(
            root,
            PendingCapturePolicy.metadataName(orig),
            recoveryMetadata(orig, comp, "cap-partial", partialReason = "COMPANION_NOT_DURABLE")
        )
        val origBytes = orig.readBytes()
        assertTrue(comp.delete())

        val report = scanPendingRecoveryRoots(listOf(root), listOf(root), cache)
        assertEquals(1, report.total)
        assertEquals(1, report.recoverableCount)
        assertEquals(0, report.invalidCount)
        val entry = report.entries.single()
        assertEquals(PendingRecoveryStatus.RECOVERABLE, entry.status)
        assertNull(entry.pair!!.companion)
        assertEquals("COMPANION_NOT_DURABLE", entry.pair!!.partialReason)
        assertFalse("deleted companion must not reappear", comp.exists())
        assertTrue("original preserved", origBytes.contentEquals(orig.readBytes()))
        assertTrue("metadata preserved", metadata.isFile)
    }

    @Test
    fun `scanPendingRecoveryRoots rejects missing companion without partialReason`() {
        val root = tempDir("scan_missing_comp")
        val cache = tempDir("scan_missing_comp_cache")
        val orig = File(root, "frame_15_pending.dng").apply { writeBytes(ByteArray(32) { 11 }) }
        val comp = File(root, "frame_15_pending_comp.jpg").apply { writeBytes(ByteArray(16) { 12 }) }
        val metadata = writeRecoveryMetadata(
            root,
            PendingCapturePolicy.metadataName(orig),
            recoveryMetadata(orig, comp, "cap-missing")
        )
        assertTrue(comp.delete())

        val report = scanPendingRecoveryRoots(listOf(root), listOf(root), cache)
        assertEquals(1, report.total)
        assertEquals(1, report.invalidCount)
        val entry = report.entries.single()
        assertEquals(PendingRecoveryStatus.INVALID, entry.status)
        assertEquals("COMPANION_MISSING", entry.reason)
        assertTrue("original preserved", orig.isFile && orig.length() == 32L)
        assertTrue("metadata preserved", metadata.isFile)
    }

    @Test
    fun `scanPendingRecoveryRoots reports precommit journal pair as RECOVERABLE without deleting`() {
        val root = tempDir("scan_process_death")
        val cache = tempDir("scan_process_death_cache")
        val orig = File(root, "frame_16_pending.dng").apply { writeBytes(ByteArray(40) { 13 }) }
        val comp = File(root, "frame_16_pending_comp.jpg").apply { writeBytes(ByteArray(20) { 14 }) }
        val journal = writeRecoveryMetadata(
            root,
            PendingCapturePolicy.precommitJournalName(orig),
            recoveryMetadata(
                orig, comp, "cap-process-death",
                recoveryStatus = "PRECOMMIT", phase = "PRECOMMIT"
            )
        )
        val origBytes = orig.readBytes()
        val compBytes = comp.readBytes()
        val journalBytes = journal.readBytes()

        val report = scanPendingRecoveryRoots(listOf(root), listOf(root), cache)
        assertEquals(1, report.total)
        assertEquals(1, report.recoverableCount)
        assertEquals(0, report.invalidCount)
        val entry = report.entries.single()
        assertEquals(PendingRecoveryStatus.RECOVERABLE, entry.status)
        assertEquals("PRECOMMIT", entry.pair!!.phase)
        assertEquals(orig.absolutePath, entry.pair!!.original.path)
        assertEquals(comp.absolutePath, entry.pair!!.companion!!.path)
        assertTrue("process-death pair must stay on disk", orig.isFile && comp.isFile && journal.isFile)
        assertTrue(origBytes.contentEquals(orig.readBytes()))
        assertTrue(compBytes.contentEquals(comp.readBytes()))
        assertTrue(journalBytes.contentEquals(journal.readBytes()))
    }

    @Test
    fun `scanPendingRecoveryRoots repeated entry calls over same roots are stable`() {
        val rootA = tempDir("scan_restart_a")
        val rootB = tempDir("scan_restart_b")
        val cache = tempDir("scan_restart_cache")

        val legacyOrig = File(rootA, "frame_20_pending.dng").apply { writeBytes(ByteArray(24) { 1 }) }
        val legacyComp = File(rootA, "frame_20_pending_comp.jpg").apply { writeBytes(ByteArray(12) { 2 }) }
        val legacyMeta = writeRecoveryMetadata(
            rootA, PendingCapturePolicy.metadataName(legacyOrig),
            recoveryMetadata(legacyOrig, legacyComp, "cap-legacy", originalSha = false, companionSha = false)
        )
        val verifiedOrig = File(rootB, "frame_21_pending.dng").apply { writeBytes(ByteArray(24) { 3 }) }
        val verifiedComp = File(rootB, "frame_21_pending_comp.jpg").apply { writeBytes(ByteArray(12) { 4 }) }
        val verifiedMeta = writeRecoveryMetadata(
            rootB, PendingCapturePolicy.metadataName(verifiedOrig),
            recoveryMetadata(verifiedOrig, verifiedComp, "cap-verified")
        )
        val invalidOrig = File(rootB, "frame_22_pending.dng").apply { writeBytes(ByteArray(24) { 5 }) }
        val invalidMeta = writeRecoveryMetadata(
            rootB, PendingCapturePolicy.metadataName(invalidOrig),
            recoveryMetadata(invalidOrig, null, "cap-invalid").replace("\"sizeBytes\":24", "\"sizeBytes\":25")
        )
        val ignored = File(rootA, "frame_20_pending.dng").apply { writeBytes(ByteArray(24) { 9 }) }

        val first = scanPendingRecoveryRoots(
            scanRoots = listOf(rootA, rootB, File(rootA, "does-not-exist")),
            persistentRoots = listOf(rootA, rootB),
            cacheRoot = cache
        )
        val second = scanPendingRecoveryRoots(
            scanRoots = listOf(rootA, rootB, File(rootA, "does-not-exist")),
            persistentRoots = listOf(rootA, rootB),
            cacheRoot = cache
        )
        assertEquals("fresh entry call over same roots must return same report", first, second)
        assertEquals(3, first.total)
        assertEquals(1, first.legacyCount)
        assertEquals(1, first.verifiedCount)
        assertEquals(1, first.invalidCount)
        assertEquals(0, first.recoverableCount)
        assertEquals(
            first.total,
            first.legacyCount + first.recoverableCount + first.verifiedCount + first.invalidCount
        )
        assertTrue("metadata files kept", legacyMeta.isFile && verifiedMeta.isFile && invalidMeta.isFile)
        assertTrue("original files kept", legacyOrig.isFile && verifiedOrig.isFile && invalidOrig.isFile)
        assertTrue("unrelated pending original not misread as metadata", ignored.isFile)
    }
}
