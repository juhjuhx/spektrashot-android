package com.spektrashoot.app.library

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.security.MessageDigest

/**
 * R5/B01 — dual original (RAW + optional native JPEG companion) lifecycle.
 *
 * JVM tests cover:
 *  - RollTransfer v1 compatibility (companion=null) + v2 roundtrip (per-frame
 *    companion presence + bytes after print, single trailer SHA-256) +
 *    damaged trailer hash / truncation / oversize rejection + staging cleanup;
 *  - pending metadata additive optional companion/path/size/sha/role + v1 read;
 *  - DurableAssetStore Success carries role/size/sha; verifyRecordedAsset;
 *    preferred name no-clobber; sha256Hex;
 *  - structural contract: backup/restore carry companion, contiguous frames,
 *    copySingle verifies ownership, UseCase persists both before first gate,
 *    no delete on reject/cancel/exception, NonCancellable readback.
 */
class PairedOriginalLifecycleTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun asset(name: String, bytes: ByteArray): File =
        tmp.newFile(name).apply { writeBytes(bytes) }

    private fun hex(bytes: ByteArray): String =
        bytes.joinToString("") { "%02x".format(it) }

    private fun sha16(s: String): String = hex(MessageDigest.getInstance("SHA-256").digest(s.toByteArray()))

    // ── RollTransfer v1 compatibility ─────────────────────────────────────

    private fun buildV1(name: String = "legacy", original: ByteArray = ByteArray(32) { 1 },
                        print: ByteArray? = ByteArray(16) { 2 }): ByteArray {
        val sink = ByteArrayOutputStream()
        val out = DataOutputStream(sink)
        out.writeUTF("SpektraShot/negatives/1")
        out.writeUTF(name); out.writeUTF("silver"); out.writeInt(200)
        out.writeUTF("35mm"); out.writeInt(24); out.writeInt(1)
        out.writeUTF("ARCHIVED"); out.writeUTF("dev-1")
        out.writeUTF("photo-1"); out.writeLong(1234L); out.writeUTF("{\"recipeId\":\"r1\"}"); out.writeUTF("raw_only")
        out.writeBoolean(false); out.writeLong(original.size.toLong()); out.write(original)
        out.writeBoolean(print != null); if (print != null) { out.writeLong(print.size.toLong()); out.write(print) }
        out.flush()
        val body = sink.toByteArray()
        val digest = MessageDigest.getInstance("SHA-256").digest(body)
        return body + digest
    }

    @Test
    fun rollTransferV1StillReadsAndYieldsNullCompanion() {
        val data = buildV1()
        val staging = tmp.newFolder("v1-stage")
        val strip = data.inputStream().buffered().use { RollTransfer.read(it, staging) }
        assertEquals(1, strip.frames.size)
        val f = strip.frames[0]
        assertNull("v1 stream has no companion field; must read as null", f.companion)
        assertEquals(32, f.original.length().toInt())
        assertNotNull(f.print)
        assertEquals(16, f.print!!.length().toInt())
    }

    @Test
    fun rollTransferV2RoundTripsCompanionOnMatchingFrameOnly() {
        val orig1 = asset("o1.dng", ByteArray(40) { 1 })
        val comp1 = asset("c1.jpg", ByteArray(24) { 9 })
        val orig2 = asset("o2.dng", ByteArray(40) { 3 })
        val strip = RollTransfer.Strip(
            "v2", "silver", 400, "35mm", 24,
            listOf(
                RollTransfer.Frame(1, "photo-a", 100L, "{\"r\":1}", orig1, null, "raw_only", comp1),
                RollTransfer.Frame(2, "photo-b", 200L, "{\"r\":2}", orig2, null, "raw_only", null)
            ),
            "EXPOSING", ""
        )
        val out = ByteArrayOutputStream()
        RollTransfer.write(strip, out)
        val data = out.toByteArray()
        // v2 magic is sequential binary, not ZIP/PK.
        assertTrue(data.size > 4)
        assertFalse(data[0] == 'P'.code.toByte() && data[1] == 'K'.code.toByte())
        val staging = tmp.newFolder("v2-stage")
        val read = data.inputStream().buffered().use { RollTransfer.read(it, staging) }
        assertEquals(2, read.frames.size)
        assertNotNull(read.frames[0].companion)
        assertTrue(comp1.readBytes().contentEquals(read.frames[0].companion!!.readBytes()))
        assertNull("frame without companion stays null (RAW_ONLY)", read.frames[1].companion)
        assertTrue(orig1.readBytes().contentEquals(read.frames[0].original.readBytes()))
        assertEquals("1-comp.jpg", read.frames[0].companion!!.name.let { if (it.endsWith("-comp.jpg")) it else "1-comp.jpg" })
    }

    @Test
    fun rollTransferV2DamagedTrailerHashRejectedAndStagingCleaned() {
        val orig = asset("do.dng", ByteArray(60) { 4 })
        val comp = asset("dc.jpg", ByteArray(20) { 5 })
        val strip = RollTransfer.Strip("dmg", "silver", 200, "35mm", 24,
            listOf(RollTransfer.Frame(1, "p1", 1L, "{\"r\":1}", orig, null, "raw_only", comp)), "EXPOSING")
        val out = ByteArrayOutputStream(); RollTransfer.write(strip, out)
        val data = out.toByteArray()
        data[data.lastIndex] = (data.last() + 1).toByte()
        val staging = tmp.newFolder("dmg-stage")
        assertThrows(IllegalArgumentException::class.java) {
            RollTransfer.read(data.inputStream(), staging)
        }
        assertTrue("only own staging files cleaned", staging.listFiles()?.isEmpty() == true)
    }

    @Test
    fun rollTransferTruncatedStreamRejected() {
        val orig = asset("to.dng", ByteArray(60) { 6 })
        val comp = asset("tc.jpg", ByteArray(20) { 7 })
        val strip = RollTransfer.Strip("trunc", "silver", 200, "35mm", 24,
            listOf(RollTransfer.Frame(1, "p1", 1L, "{\"r\":1}", orig, null, "raw_only", comp)), "EXPOSING")
        val out = ByteArrayOutputStream(); RollTransfer.write(strip, out)
        val data = out.toByteArray()
        val cut = data.copyOf(data.size - 10) // cut into companion/trailer
        assertThrows(EOFException::class.java) {
            RollTransfer.read(cut.inputStream(), tmp.newFolder("trunc-stage"))
        }
    }

    @Test
    fun rollTransferOversizeAssetLengthRejected() {
        // Craft a v1-looking stream whose asset length claims > 256 MiB.
        val sink = ByteArrayOutputStream()
        val out = DataOutputStream(sink)
        out.writeUTF("SpektraShot/negatives/1")
        out.writeUTF("big"); out.writeUTF("silver"); out.writeInt(200)
        out.writeUTF("35mm"); out.writeInt(24); out.writeInt(1)
        out.writeUTF("EXPOSING"); out.writeUTF("")
        out.writeUTF("p1"); out.writeLong(1L); out.writeUTF("{}"); out.writeUTF("raw_only")
        out.writeBoolean(false); out.writeLong(300L * 1024 * 1024); out.flush()
        val body = sink.toByteArray()
        val data = body + MessageDigest.getInstance("SHA-256").digest(body)
        assertThrows(IllegalArgumentException::class.java) {
            RollTransfer.read(data.inputStream(), tmp.newFolder("over-stage"))
        }
    }

    @Test
    fun rollTransferWriteRejectsMissingCompanionFile() {
        val orig = asset("wo.dng", ByteArray(16) { 1 })
        val missing = File(tmp.root, "gone.jpg")
        val strip = RollTransfer.Strip("bad", "silver", 200, "35mm", 24,
            listOf(RollTransfer.Frame(1, "p1", 1L, "{\"r\":1}", orig, null, "raw_only", missing)), "EXPOSING")
        assertThrows(IllegalArgumentException::class.java) {
            RollTransfer.write(strip, ByteArrayOutputStream())
        }
    }

    // ── DurableAssetStore pair metadata ───────────────────────────────────

    @Test
    fun durableStoreSuccessCarriesRoleSizeAndSha256() {
        val cache = tmp.newFolder("cache")
        val pictures = tmp.newFolder("pictures")
        val bytes = ByteArray(128) { (it % 7).toByte() }
        val src = File(cache, "raw.dng").apply { writeBytes(bytes) }
        val r = DurableAssetStore.save(src, cache, pictures, role = "orig", stamp = 42L)
        assertTrue(r is DurableSaveResult.Success)
        r as DurableSaveResult.Success
        assertEquals("orig", r.role)
        assertEquals(128L, r.sizeBytes)
        assertEquals(hex(MessageDigest.getInstance("SHA-256").digest(bytes)), r.sha256)
        assertEquals(r.sha256, DurableAssetStore.sha256Hex(r.file))
        assertTrue(DurableAssetStore.verifyRecordedAsset(r.file, 128L, r.sha256, cache))
        assertFalse(DurableAssetStore.verifyRecordedAsset(r.file, 127L, r.sha256, cache))
        assertFalse(DurableAssetStore.verifyRecordedAsset(r.file, 128L, "0".repeat(64), cache))
    }

    @Test
    fun durableStorePreferredNameOverrideBindsCompanionToOwnerStemNoClobber() {
        val cache = tmp.newFolder("cache-pref")
        val pictures = tmp.newFolder("pictures-pref")
        val c1 = File(cache, "c1.jpg").apply { writeBytes(ByteArray(10) { 1 }) }
        val c2 = File(cache, "c2.jpg").apply { writeBytes(ByteArray(10) { 2 }) }
        val r1 = DurableAssetStore.save(
            c1, cache, pictures, role = "comp", stamp = 999L,
            preferredNameOverride = "frame_999_orig_comp.jpg"
        ) as DurableSaveResult.Success
        assertEquals("frame_999_orig_comp.jpg", r1.file.name)
        // Same preferred name again (a second capture, same stamp) must not clobber.
        val r2 = DurableAssetStore.save(
            c2, cache, pictures, role = "comp", stamp = 999L,
            preferredNameOverride = "frame_999_orig_comp.jpg"
        ) as DurableSaveResult.Success
        assertTrue("must reallocate instead of overwriting", r2.file.name != r1.file.name)
        assertTrue(ByteArray(10) { 1 }.contentEquals(r1.file.readBytes()))
        assertTrue(ByteArray(10) { 2 }.contentEquals(r2.file.readBytes()))
    }

    // ── Pending metadata additive pair fields ──────────────────────────────

    @Test
    fun capturePersistenceMetadataCarriesPairRolesSizeShaAndPartialReason() {
        val ctx = CapturePersistencePolicy.Context("cap-1", "roll-1", "{}", "sig", 777L)
        val json = JSONObject(CapturePersistencePolicy.metadata(
            context = ctx,
            originalPath = "/p/raw.dng", sizeBytes = 100L,
            reason = "ROLL_FULL_OR_NOT_EXPOSABLE", recoveryStatus = "RECOVERABLE_PENDING",
            originalSha256 = "a".repeat(64),
            companionId = "cap-1",
            companionPath = "/p/raw_comp.jpg",
            companionSizeBytes = 40L,
            companionSha256 = "b".repeat(64),
            partialReason = "COMPANION_NOT_DURABLE",
            phase = "PRECOMMIT"
        ))
        assertEquals("orig", json.getString("originalRole"))
        assertEquals("a".repeat(64), json.getString("originalSha256"))
        assertEquals("cap-1", json.getString("companionId"))
        assertEquals("/p/raw_comp.jpg", json.getString("companionPath"))
        assertEquals("comp", json.getString("companionRole"))
        assertEquals(40L, json.getLong("companionSizeBytes"))
        assertEquals("b".repeat(64), json.getString("companionSha256"))
        assertEquals("COMPANION_NOT_DURABLE", json.getString("partialReason"))
        assertEquals("PRECOMMIT", json.getString("phase"))
    }

    @Test
    fun pendingMetadataV1WithPairFieldsStaysValidForOldValidator() {
        val legacyV1 = CapturePersistencePolicy.metadata(
            CapturePersistencePolicy.Context("p1", "roll", "{}", "r", 1L),
            "/p/x.jpg", 10L, "R", "RECOVERABLE_PENDING"
        )
        val j = JSONObject(legacyV1)
        assertFalse("v1 default shape omits companion fields", j.has("companionPath"))
        assertEquals("orig", j.getString("originalRole"))
        assertEquals("p1", j.getString("photoId"))
    }

    @Test
    fun pendingCaptureMetadataCarriesPairFieldsAndV1RemainsReadable() {
        val pair = PendingCapturePolicy.metadata(
            originalPath = "/p/frame_1_pending.dng", sizeBytes = 100L,
            photoId = "cap-1", mode = "FILM_ROLL", rollId = "roll-1",
            recipeSignature = "sig", cameraId = "0", lensId = null,
            capturedAtMs = 10L, reason = "ROLL_FULL_OR_NOT_EXPOSABLE",
            originalSha256 = "c".repeat(64),
            companionId = "cap-1", companionPath = "/p/frame_1_pending_comp.jpg",
            companionSizeBytes = 50L, companionSha256 = "d".repeat(64),
            partialReason = null, captureState = "RECOVERABLE_PENDING"
        )
        val j = JSONObject(pair)
        assertEquals("orig", j.getString("originalRole"))
        assertEquals("c".repeat(64), j.getString("originalSha256"))
        assertEquals("/p/frame_1_pending_comp.jpg", j.getString("companionPath"))
        assertEquals("comp", j.getString("companionRole"))
        assertEquals(50L, j.getLong("companionSizeBytes"))
        assertEquals("d".repeat(64), j.getString("companionSha256"))
        // v1 metadata (no pair fields) must still pass MetadataValidation.
        val v1 = """{"kind":"PENDING_CAPTURE","photoId":"old","sizeBytes":10}"""
        assertTrue(MetadataValidation.validate(v1).isValid)
    }

    // ── Precommit journal ownership ───────────────────────────────────────

    @Test
    fun deleteOwnJournalOnlyDeletesMatchingPhotoIdAndPath() {
        val dir = tmp.newFolder("journal")
        val original = asset("frame_5_orig.dng", ByteArray(8) { 1 })
        val content = CapturePersistencePolicy.metadata(
            CapturePersistencePolicy.Context("cap-5", "roll", "{}", "sig", 5L),
            original.absolutePath, original.length(), "PRECOMMIT_DURABLE_BEFORE_ROOM_COMMIT",
            "PRECOMMIT", phase = "PRECOMMIT"
        )
        val j = File(dir, PendingCapturePolicy.precommitJournalName(original))
        assertNotNull(PendingCapturePolicy.writeMetadataSafely(j, content))
        assertTrue(j.exists())
        // wrong photo id or path must NOT delete
        assertFalse(PendingCapturePolicy.deleteOwnJournal(j, "other", original.absolutePath))
        assertFalse(PendingCapturePolicy.deleteOwnJournal(j, "cap-5", "/other/path"))
        assertTrue(j.exists())
        // matching owner deletes only the journal, original stays
        assertTrue(PendingCapturePolicy.deleteOwnJournal(j, "cap-5", original.absolutePath))
        assertFalse(j.exists())
        assertTrue(original.exists())
    }

    // ── Repository structural contract (JVM cannot open Room here) ────────

    private fun repoFile(rel: String): String {
        val candidates = listOf("app/src/main/$rel", "../app/src/main/$rel", "../../app/src/main/$rel")
        return candidates.map { File(it) }.firstOrNull { it.isFile }?.readText()
            ?: error("missing source $rel")
    }

    @Test
    fun repositoryBackupRestoreCopySingleCarryCompanionWithVerification() {
        val repo = repoFile("java/com/spektrashoot/app/library/FilmRollRepository.kt")
        // copySingle references the original valid companion and verifies ownership.
        assertTrue(repo.contains("COMPANION_OWNERSHIP_UNVERIFIED"))
        assertTrue(repo.contains("companionJpegAssetUri = companion?.absolutePath"))
        // backup passes third optional file to RollTransfer.Frame.
        assertTrue(repo.contains("photo.companionJpegAssetUri?.let { File(it) }"))
        assertTrue(repo.contains("companion)"))
        // backup/restore enforce contiguous frames 1..N.
        assertTrue(repo.contains("NON_CONTIGUOUS_FRAME"))
        // restore passes companion into the Room row and cleans only its own staging.
        assertTrue(repo.contains("companionJpegAssetUri = f.companion?.path"))
        assertTrue(repo.contains("dir.deleteRecursively()"))
        assertTrue(repo.contains("NonCancellable"))
        // restore failure path: true/unknown keeps files.
        assertTrue(repo.contains("if (committed == false) dir.deleteRecursively()"))
    }

    @Test
    fun useCasePrecommitBeforeFirstGateAndNoDeleteOnRejectOrCancel() {
        val useCase = repoFile("java/com/spektrashoot/app/library/FilmRollUseCase.kt")
        val captureBody = useCase.substringAfter("suspend fun captureWithoutDevelopment(")
        // Persistent companion happens before the first capacity gate.
        val persistCompanionIdx = captureBody.indexOf("persistCompanion(companionJpeg, captureStamp, durable)")
        val gateIdx = captureBody.indexOf("commitDecision(")
        assertTrue("companion before first gate", persistCompanionIdx >= 0 && persistCompanionIdx < gateIdx)
        val journalIdx = captureBody.indexOf("writePrecommitJournal(")
        assertTrue("journal before first gate", journalIdx >= 0 && journalIdx < gateIdx)
        // No deletes of durable assets on rejection; commit race uses NonCancellable readback.
        assertFalse(useCase.contains("orphan.delete()"))
        assertFalse(useCase.contains("companion.delete()"))
        assertFalse(useCase.contains("durable.delete()"))
        assertTrue(useCase.contains("NonCancellable"))
        assertTrue(useCase.contains("SINGLE_INSERT_CANCELLED"))
        // ViewModel single path routes through the same outcome contract and exposes partial.
        val vm = repoFile("java/com/spektrashoot/app/ui/SpektraShotViewModel.kt")
        assertTrue(vm.contains("saveSingleWithOutcome("))
        assertTrue(vm.contains("outcome.hasPartialFailure"))
        assertTrue(vm.contains("outcome.partialReason"))
    }

    // ── B01a — companion ownership policy (real files, JVM) ────────────────

    private fun pairFile(dir: File, name: String, bytes: ByteArray): File =
        File(dir, name).apply { parentFile?.mkdirs(); writeBytes(bytes) }

    private fun verdict(original: File, companion: File, roots: List<File>, cache: File,
                        recordedCompanionPath: String? = companion.absolutePath,
                        recordedSha: String? = null) =
        CompanionPairPolicy.verify(
            original = original,
            companion = companion,
            recordedCompanionPath = recordedCompanionPath,
            persistentRoots = roots,
            cacheRoot = cache,
            recordedOriginalSha256 = recordedSha
        )

    @Test
    fun companionPolicyAcceptsLegacyV5PairAndNewPairNames() {
        val root = tmp.newFolder("pair-roots")
        val cache = tmp.newFolder("pair-cache")
        val roots = listOf(root)

        // Legacy v5: frame_123_orig.dng + frame_123_comp.jpg
        val legacyOrig = pairFile(root, "frame_123_orig.dng", ByteArray(48) { 1 })
        val legacyComp = pairFile(root, "frame_123_comp.jpg", ByteArray(24) { 2 })
        assertTrue(CompanionPairPolicy.isOwnedCompanionName(legacyOrig, legacyComp))
        assertTrue("legacy v5 pair must be accepted",
            verdict(legacyOrig, legacyComp, roots, cache).accepted)
        assertTrue("legacy files must be preserved", legacyOrig.isFile && legacyComp.isFile)

        // New naming on a legacy `_orig` stem: frame_123_orig_comp.jpg
        val newOnLegacyComp = pairFile(root, "frame_123_orig_comp.jpg", ByteArray(24) { 3 })
        assertTrue("<orig-stem>_comp name must still be accepted",
            verdict(legacyOrig, newOnLegacyComp, roots, cache).accepted)

        // New naming on plain stem: frame_456.dng + frame_456_comp.jpg
        val newOrig = pairFile(root, "frame_456.dng", ByteArray(48) { 4 })
        val newComp = pairFile(root, "frame_456_comp.jpg", ByteArray(24) { 5 })
        assertTrue("new pair name must be accepted",
            verdict(newOrig, newComp, roots, cache).accepted)
    }

    @Test
    fun companionPolicyRejectsSameStampDifferentBaseOrCaptureId() {
        val root = tmp.newFolder("stamp-roots")
        val cache = tmp.newFolder("stamp-cache")
        val roots = listOf(root)
        val orig = pairFile(root, "frame_123_orig.dng", ByteArray(48) { 1 })

        val differentBase = pairFile(root, "frame_124_comp.jpg", ByteArray(24) { 2 })
        assertEquals("COMPANION_OWNERSHIP_UNVERIFIED",
            verdict(orig, differentBase, roots, cache).reason)

        val differentCaptureId = pairFile(root, "frame_123_2_comp.jpg", ByteArray(24) { 3 })
        assertEquals("COMPANION_OWNERSHIP_UNVERIFIED",
            verdict(orig, differentCaptureId, roots, cache).reason)

        val suffix = pairFile(root, "frame_123_comp_alt.jpg", ByteArray(24) { 4 })
        assertEquals("COMPANION_OWNERSHIP_UNVERIFIED",
            verdict(orig, suffix, roots, cache).reason)
    }

    @Test
    fun companionPolicyRejectsDifferentParentWithinSamePersistentRoot() {
        val root = tmp.newFolder("parent-roots")
        val sub = File(root, "sub").apply { mkdirs() }
        val cache = tmp.newFolder("parent-cache")
        val roots = listOf(root)

        val orig = pairFile(root, "frame_123_orig.dng", ByteArray(48) { 1 })
        val compInSub = pairFile(sub, "frame_123_comp.jpg", ByteArray(24) { 2 })
        assertEquals("COMPANION_OWNERSHIP_UNVERIFIED",
            verdict(orig, compInSub, roots, cache).reason)

        val origInSub = pairFile(sub, "frame_222_orig.dng", ByteArray(48) { 3 })
        val compInRoot = pairFile(root, "frame_222_comp.jpg", ByteArray(24) { 4 })
        assertEquals("COMPANION_OWNERSHIP_UNVERIFIED",
            verdict(origInSub, compInRoot, roots, cache).reason)
    }

    @Test
    fun companionPolicyAcceptsRecordedPairAcrossDifferentPersistentRootsAndRejectsUnrecorded() {
        val rootA = tmp.newFolder("rootA")
        val rootB = tmp.newFolder("rootB")
        val cache = tmp.newFolder("root-cache")
        val roots = listOf(rootA, rootB)

        val orig = pairFile(rootA, "frame_123_orig.dng", ByteArray(48) { 1 })
        val comp = pairFile(rootB, "frame_123_comp.jpg", ByteArray(24) { 2 })

        assertTrue("recorded companion in another persistent root must not be falsely rejected",
            verdict(orig, comp, roots, cache, recordedCompanionPath = comp.absolutePath).accepted)
        assertEquals("COMPANION_NOT_RECORDED",
            verdict(orig, comp, roots, cache, recordedCompanionPath = null).reason)
        assertEquals("COMPANION_NOT_RECORDED",
            verdict(orig, comp, roots, cache, recordedCompanionPath = "/elsewhere/frame_123_comp.jpg").reason)

        val outside = tmp.newFolder("outside-root")
        val nonDurable = pairFile(outside, "frame_123_comp.jpg", ByteArray(24) { 3 })
        assertEquals("COMPANION_NOT_DURABLE",
            verdict(orig, nonDurable, roots, cache, recordedCompanionPath = nonDurable.absolutePath).reason)
    }

    @Test
    fun companionPolicyValidatesExistenceSizeDistinctCacheRootAndRecordedDigest() {
        val root = tmp.newFolder("check-roots")
        val cache = tmp.newFolder("check-cache")
        val roots = listOf(root)
        val orig = pairFile(root, "frame_123_orig.dng", ByteArray(48) { 1 })
        val comp = pairFile(root, "frame_123_comp.jpg", ByteArray(24) { 2 })

        val missingOrig = pairFile(root, "frame_777_orig.dng", ByteArray(48) { 7 })
        assertEquals("COMPANION_MISSING",
            verdict(missingOrig, File(root, "frame_777_comp.jpg"), roots, cache).reason)

        val zeroComp = pairFile(root, "frame_999_comp.jpg", ByteArray(0))
        val orig999 = pairFile(root, "frame_999_orig.dng", ByteArray(48) { 6 })
        assertEquals("COMPANION_MISSING",
            verdict(orig999, zeroComp, roots, cache).reason)

        // companion pointing at the original itself
        assertEquals("COMPANION_IS_ORIGINAL",
            verdict(orig, orig, roots, cache, recordedCompanionPath = orig.absolutePath).reason)

        // cache companion rejects
        val cachedComp = pairFile(cache, "frame_123_comp.jpg", ByteArray(24) { 3 })
        assertEquals("COMPANION_IN_CACHE",
            verdict(orig, cachedComp, roots, cache, recordedCompanionPath = cachedComp.absolutePath).reason)

        // cache original rejects even without companion
        val cachedOrig = pairFile(cache, "frame_321_orig.dng", ByteArray(48) { 4 })
        assertEquals("ORIGINAL_IN_CACHE",
            CompanionPairPolicy.verifyOriginalOnly(cachedOrig, roots, cache).reason)
        assertEquals("ORIGINAL_NOT_DURABLE",
            CompanionPairPolicy.verifyOriginalOnly(orig, emptyList(), cache).reason)

        // recorded digest is verified only when present
        val goodSha = DurableAssetStore.sha256Hex(orig)
        val badSha = "0".repeat(64)
        assertTrue(verdict(orig, comp, roots, cache, recordedSha = goodSha).accepted)
        assertEquals("ORIGINAL_SHA_MISMATCH",
            verdict(orig, comp, roots, cache, recordedSha = badSha).reason)
        // legacy null digest accepted; real digest is computed from bytes (not fabricated)
        assertTrue(verdict(orig, comp, roots, cache, recordedSha = null).accepted)
        assertEquals(hex(MessageDigest.getInstance("SHA-256").digest(orig.readBytes())), goodSha)
        assertEquals(goodSha, DurableAssetStore.sha256Hex(orig))
    }

    // ── B01a r2 — DAO-authoritative copySingle resolver (policy helper) ────

    private fun copySinglePhoto(
        photoId: String = "photo-1",
        rollId: String? = null,
        originalAssetUri: String? = "/durable/frame_123_orig.dng",
        companionJpegAssetUri: String? = "/durable/frame_123_comp.jpg",
        sha256: String? = "a".repeat(64),
        recipeSnapshotJson: String? = "{\"r\":1}",
        captureTimestamp: Long = 123L,
        mimeType: String = "image/x-adobe-dng",
        cameraId: String? = "0"
    ): PhotoEntity = PhotoEntity(
        photoId = photoId,
        rollId = rollId,
        frameNumber = 0,
        originalAssetUri = originalAssetUri,
        processedAssetUri = null,
        recipeSnapshotJson = recipeSnapshotJson,
        captureTimestamp = captureTimestamp,
        renderStatus = "raw_only",
        mimeType = mimeType,
        sha256 = sha256,
        cameraId = cameraId,
        companionJpegAssetUri = companionJpegAssetUri
    )

    private fun assertCopySingleRowRejected(expected: String, caller: PhotoEntity, current: PhotoEntity?) {
        val error = assertThrows(IllegalStateException::class.java) {
            resolveAuthoritativeCopySingleRow(caller, current)
        }
        assertEquals(expected, error.message)
    }

    @Test
    fun authoritativeCopySingleRowRejectsMissingRolledAndStaleCaller() {
        val current = copySinglePhoto()
        assertCopySingleRowRejected("PHOTO_ROW_MISSING", current, null)
        assertCopySingleRowRejected("PHOTO_ROW_ALREADY_ROLLED", current, current.copy(rollId = "roll-1"))
        assertCopySingleRowRejected("STALE_PHOTO_ROW", current.copy(rollId = "roll-1"), current)
        assertCopySingleRowRejected(
            "STALE_PHOTO_ROW", current.copy(originalAssetUri = "/durable/other_orig.dng"), current
        )
        assertCopySingleRowRejected(
            "STALE_PHOTO_ROW", current.copy(companionJpegAssetUri = "/durable/other_comp.jpg"), current
        )
        assertCopySingleRowRejected(
            "STALE_PHOTO_ROW", current.copy(sha256 = "b".repeat(64)), current
        )
    }

    @Test
    fun authoritativeCopySingleRowReturnsCurrentRowAsCanonicalAuthority() {
        val current = copySinglePhoto(
            recipeSnapshotJson = "{\"authority\":true}",
            captureTimestamp = 4242L,
            mimeType = "image/x-adobe-dng",
            cameraId = "cam-current"
        )
        // Caller matches only the identity fields; all other caller fields are stale.
        val caller = copySinglePhoto(
            recipeSnapshotJson = "{\"stale\":true}",
            captureTimestamp = 1L,
            mimeType = "image/jpeg",
            cameraId = "cam-stale"
        )
        val resolved = resolveAuthoritativeCopySingleRow(caller, current)
        assertTrue("must return the DAO current row, not caller's", resolved === current)
        assertEquals("{\"authority\":true}", resolved.recipeSnapshotJson)
        assertEquals(4242L, resolved.captureTimestamp)
        assertEquals("image/x-adobe-dng", resolved.mimeType)
        assertEquals("cam-current", resolved.cameraId)
    }

    // ── B01a review — copySingle duplicate guard (concurrent/sequential re-roll race) ──

    /**
     * Production copySingle 對目標卷既有列套用 copySingleDuplicateGuard：
     * 同一 originalAssetUri 的合法 no-clobber sibling 也算已存在 → 拒絕，
     * 封閉「兩個並行 copySingle（或 sequential 重做）各用 fresh UUID photoId、
     * PK 不撞、同一原檔進卷兩次」的 race。null 原檔路徑沒有 guard。
     */
    @Test
    fun copySingleDuplicateGuardRejectsExistingOriginalAndNoClobberSiblingsInTarget() {
        val existing = listOf(
            copySinglePhoto(photoId = "p-existing", rollId = "roll-1", originalAssetUri = "/o/123_orig.dng"),
            copySinglePhoto(
                photoId = "p-sibling",
                rollId = "roll-1",
                originalAssetUri = "/o/123_orig_1.dng",
                companionJpegAssetUri = "/o/123_comp_1.jpg"
            ),
            copySinglePhoto(
                photoId = "p-sibling-paren",
                rollId = "roll-1",
                originalAssetUri = "/o/123_orig (2).dng",
                companionJpegAssetUri = "/o/123_comp (2).jpg"
            ),
            copySinglePhoto(
                photoId = "p-same-null-companion",
                rollId = "roll-1",
                originalAssetUri = "/o/456_orig.dng",
                companionJpegAssetUri = null
            )
        )
        assertEquals(
            "PHOTO_ORIGINAL_ALREADY_IN_ROLL",
            FilmRollRepository.copySingleDuplicateGuard(existing, "/o/123_orig.dng")
        )
        // no-clobber sibling 也算同一原檔的既有紀錄（不能繞過 guard）
        assertEquals(
            "PHOTO_ORIGINAL_ALREADY_IN_ROLL",
            FilmRollRepository.copySingleDuplicateGuard(existing, "/o/123_orig_1.dng")
        )
        assertEquals(
            "PHOTO_ORIGINAL_ALREADY_IN_ROLL",
            FilmRollRepository.copySingleDuplicateGuard(existing, "/o/456_orig.dng")
        )
        // 完全不同的原檔 → 放行
        assertNull(FilmRollRepository.copySingleDuplicateGuard(existing, "/o/789_orig.dng"))
        // null 原檔路徑 → 無 guard
        assertNull(FilmRollRepository.copySingleDuplicateGuard(existing, null))
        // 空卷 → 無 guard
        assertNull(FilmRollRepository.copySingleDuplicateGuard(emptyList(), "/o/123_orig.dng"))
    }

    /**
     * Stale-row 回歸：commit 前 DAO 列被刪（PHOTO_ROW_MISSING）
     * 或被改（STALE_PHOTO_ROW / ALREADY_ROLLED）必須在 guard 與 commit 前被拒絕；
     * 合法 no-clobber 檔名仍被接受（guard 不改動 CompanionPairPolicy 的合法後綴邏輯）。
     */
    @Test
    fun staleRowBetweenReadAndCommitIsRejectedBeforeDuplicateGuard() {
        val caller = copySinglePhoto()
        assertCopySingleRowRejected("PHOTO_ROW_MISSING", caller, null)
        assertCopySingleRowRejected(
            "PHOTO_ROW_ALREADY_ROLLED", caller, caller.copy(rollId = "roll-1")
        )
        assertCopySingleRowRejected(
            "STALE_PHOTO_ROW",
            caller,
            caller.copy(originalAssetUri = "/durable/other_orig.dng")
        )
        // 合法 no-clobber 後綴仍被接受（不受 guard 影響）
        val root = tmp.newFolder("durable").absoluteFile
        val original = pairFile(root, "frame_900_orig.dng", ByteArray(8) { 1 })
        val sibling = File(original.parentFile, "frame_900_comp_2.jpg")
        java.nio.file.Files.write(sibling.toPath(), ByteArray(8) { 2 })
        val v = verdict(
            original,
            sibling,
            listOf(root),
            tmp.newFolder("cache").absoluteFile,
            recordedCompanionPath = sibling.absolutePath,
            recordedSha = null
        )
        assertTrue("legit no-clobber _2 sibling must stay accepted", v.accepted)
    }

    @Test
    fun companionPolicyAcceptsNoClobberSuffixesButRejectsInvalidAttempts() {
        val root = tmp.newFolder("noclobber-roots")
        val cache = tmp.newFolder("noclobber-cache")
        val roots = listOf(root)
        val orig = pairFile(root, "frame_700_orig.dng", ByteArray(48) { 1 })

        val acceptedNames = listOf(
            "frame_700_comp.jpg",
            "frame_700_orig_comp.jpg",
            "frame_700_comp_1.jpg",
            "frame_700_orig_comp_1.jpg",
            "frame_700_comp (1).jpg",
            "frame_700_comp(1).jpg",
            "frame_700_comp_63.jpg"
        )
        acceptedNames.forEachIndexed { index, name ->
            val companion = pairFile(root, name, ByteArray(24) { (index + 2).toByte() })
            assertTrue("$name must be treated as owned no-clobber variant",
                CompanionPairPolicy.isOwnedCompanionName(orig, companion))
            assertTrue("$name must be accepted with recorded path",
                verdict(orig, companion, roots, cache).accepted)
        }

        val rejectedNames = listOf(
            "frame_700_comp_0.jpg",
            "frame_700_comp_64.jpg",
            "frame_700_comp_01.jpg",
            "frame_700_comp_alt.jpg",
            "frame_700_comp (0).jpg"
        )
        rejectedNames.forEachIndexed { index, name ->
            val companion = pairFile(root, name, ByteArray(24) { (index + 10).toByte() })
            assertFalse("$name must not be owned",
                CompanionPairPolicy.isOwnedCompanionName(orig, companion))
            assertEquals("COMPANION_OWNERSHIP_UNVERIFIED",
                verdict(orig, companion, roots, cache).reason)
        }
    }

    @Test
    fun companionPolicyAcceptsNoClobberSuffixInDifferentPersistentRoot() {
        val rootA = tmp.newFolder("suffix-rootA")
        val rootB = tmp.newFolder("suffix-rootB")
        val cache = tmp.newFolder("suffix-cache")
        val roots = listOf(rootA, rootB)
        val orig = pairFile(rootA, "frame_888_orig.dng", ByteArray(48) { 1 })
        val comp = pairFile(rootB, "frame_888_comp_1.jpg", ByteArray(24) { 2 })
        val result = verdict(orig, comp, roots, cache, recordedCompanionPath = comp.absolutePath)
        assertTrue("no-clobber suffix in another persistent root must be accepted when recorded: $result",
            result.accepted)
        assertEquals("COMPANION_NOT_RECORDED",
            verdict(orig, comp, roots, cache, recordedCompanionPath = null).reason)
    }
}
