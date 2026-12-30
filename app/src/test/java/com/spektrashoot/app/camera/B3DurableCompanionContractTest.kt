package com.spektrashoot.app.camera

import com.spektrashoot.app.library.CaptureAssetPolicy
import com.spektrashoot.app.library.DurableAssetStore
import com.spektrashoot.app.library.DurableSaveResult
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * R5/B3(ii) (owner 8192165154) — durable RAW+JPEG companion contract.
 *
 * CameraX RAW+JPEG produces a cache-temp JPEG companion next to the RAW main
 * file. This slice makes the pair durable under the *same capture stamp*
 * (frame_<stamp>_orig.dng + frame_<stamp>_comp.jpg), records the companion path
 * additively on `PhotoEntity.companionJpegAssetUri`, and keeps the pairing
 * capture-scoped (a late or unrelated capture's companion must never attach).
 */
class B3DurableCompanionContractTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun readRepoFile(rel: String): String {
        val candidates = listOf("app/src/main/$rel", "../app/src/main/$rel", "../../app/src/main/$rel")
        val file = candidates.map { File(it) }.firstOrNull { it.isFile }
            ?: error("找不到原始檔 $rel (cwd=${File(".").absolutePath})")
        return file.readText()
    }

    private fun readSchemaJson(version: Int): JSONObject {
        val rel = "schemas/com.spektrashoot.app.library.FilmRollDatabase/$version.json"
        val candidates = listOf("app/$rel", "../app/$rel", "../../app/$rel")
        val file = candidates.map { File(it) }.firstOrNull { it.isFile }
            ?: error("找不到 schema $rel (cwd=${File(".").absolutePath})")
        return JSONObject(file.readText())
    }

    // ── Room additive column + migration ─────────────────────────

    @Test
    fun photoEntityCarriesNullDefaultedCompanionColumn() {
        val entity = readRepoFile("java/com/spektrashoot/app/library/FilmRollEntity.kt")
        assertTrue(entity.contains("val companionJpegAssetUri: String? = null"))
        assertTrue("must remain a defaulted nullable column (old rows stay NULL)",
            entity.contains("companionJpegAssetUri: String? = null"))
    }

    @Test
    fun databaseIsVersion5AndRegistersMigration4To5() {
        val db = readRepoFile("java/com/spektrashoot/app/library/FilmRollDatabase.kt")
        assertTrue(db.contains("version = 5"))
        assertTrue(db.contains("val MIGRATION_4_5 = object : Migration(4, 5)"))
        assertTrue(db.contains("ALTER TABLE photos ADD COLUMN companionJpegAssetUri TEXT"))
        assertTrue(db.contains("addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)"))
    }

    @Test
    fun exportedSchemaV5ContainsCompanionColumnOnPhotos() {
        val json = readSchemaJson(5)
        assertEquals(5, json.getJSONObject("database").getInt("version"))
        val entities = json.getJSONObject("database").getJSONArray("entities")
        var photos: JSONObject? = null
        for (i in 0 until entities.length()) {
            val e = entities.getJSONObject(i)
            if (e.getString("tableName") == "photos") photos = e
        }
        assertNotNull("photos table must exist in 5.json", photos)
        val fields = photos!!.getJSONArray("fields")
        val names = (0 until fields.length()).map { fields.getJSONObject(it).getString("columnName") }
        assertTrue("5.json photos must export companionJpegAssetUri", names.contains("companionJpegAssetUri"))
    }

    @Test
    fun repositoryPersistsCompanionUriOnPhotoRow() {
        val repo = readRepoFile("java/com/spektrashoot/app/library/FilmRollRepository.kt")
        assertTrue(repo.contains("companionJpegAssetUri: String? = null"))
        assertTrue(repo.contains("companionJpegAssetUri = companionJpegAssetUri"))
    }

    // ── FilmRollUseCase: B01 capture-scoped durable companion ────

    @Test
    fun useCasePersistsCompanionWithRoleCompAndSameCaptureIdentity() {
        val useCase = readRepoFile("java/com/spektrashoot/app/library/FilmRollUseCase.kt")
        assertTrue(useCase.contains("role = \"comp\""))
        assertTrue(useCase.contains("private fun persistCompanion(companionJpeg: File?, stamp: Long, ownerDurable: File? = null): File?"))
        assertTrue(useCase.contains("!companionJpeg.exists() || !companionJpeg.isFile || companionJpeg.length() <= 0L"))
        // saveSingle: B01 routes through the same durable/pair contract (owner-derived name,
        // companion persisted before precommit journal + insertSingle).
        assertTrue(useCase.contains("persistAsset(source, \"orig\", stamp = at)"))
        assertTrue(useCase.contains("persistCompanionDetailed(companionFile, at, file)"))
        assertTrue(useCase.contains("companionJpegAssetUri = companion?.absolutePath"))
        // captureWithoutDevelopment: companion durable BEFORE the first gate, same capture stamp.
        assertTrue(useCase.contains("companionJpeg: File? = null"))
        assertTrue(useCase.contains("val captureStamp = captureContext?.capturedAtMs ?: System.currentTimeMillis()"))
        assertTrue(useCase.contains("persistAsset(originalFile, \"orig\", stamp = captureStamp)"))
        assertTrue(useCase.contains("durableCompanion = persistCompanion(companionJpeg, captureStamp, durable)"))
        assertTrue(useCase.contains("companionJpegAssetUri = durableCompanion?.absolutePath"))
        // Companion name derives from the durable original stem, not the shared stamp alone.
        assertTrue(useCase.contains("\"_comp.\""))
        // Precommit journal written before the first gate.
        val gateIdx = useCase.indexOf("commitDecision(")
        val journalIdx = useCase.indexOf("writePrecommitJournal(")
        assertTrue("precommit journal must precede first capacity gate", journalIdx in 0 until gateIdx)
    }

    @Test
    fun rejectedRoomCommitPreservesBothDurableAssetsNoOrphanDelete() {
        val useCase = readRepoFile("java/com/spektrashoot/app/library/FilmRollUseCase.kt")
        // B01: no deletion of the durable companion or RAW on reject/cancel/exception;
        // commit race is resolved by NonCancellable readback.
        assertFalse(useCase.contains("if (orphan.delete()) Log.i(TAG, \"已清理未入庫 JPEG 伴生檔"))
        assertFalse(useCase.contains("durableCompanion = null"))
        assertFalse(useCase.contains("companion.delete()"))
        assertFalse(useCase.contains("durable.delete()"))
        assertTrue(useCase.contains("kotlinx.coroutines.NonCancellable"))
    }

    @Test
    fun durableStoreNamesCompanionWithSameStampAndCompRole() {
        val cache = tmp.newFolder("cache")
        val pictures = tmp.newFolder("pictures")
        val src = File(cache, "cx_jpg_stamp.jpg").apply { writeBytes(ByteArray(512) { 7 }) }
        val result = DurableAssetStore.save(
            source = src,
            cacheRoot = cache,
            externalPicturesRoot = pictures,
            role = "comp",
            stamp = 123456789L
        )
        assertTrue("companion copy must be a durable Success, got $result", result is DurableSaveResult.Success)
        val file = (result as DurableSaveResult.Success).file
        assertEquals("frame_123456789_comp.jpg", file.name)
        assertEquals("SpektraShot", file.parentFile?.parentFile?.name)
        assertEquals("originals", file.parentFile?.name)
        assertFalse("durable companion must not live under cache", file.absolutePath.startsWith(cache.absolutePath))
        assertEquals(512L, file.length())
        // Pair name for a RAW with the same stamp.
        assertEquals("frame_123456789_orig.dng",
            CaptureAssetPolicy.persistentName(File(cache, "cx_raw_stamp.dng"), 123456789L, "orig"))
    }

    // ── CameraManager: capture-scoped consume ────────────────────

    @Test
    fun cameraManagerPairsCompanionToTheExactRawPathOnce() {
        val cam = readRepoFile("java/com/spektrashoot/app/camera/CameraManager.kt")
        assertTrue(cam.contains("private var lastRawJpegRawFile: File? = null"))
        assertTrue(cam.contains("fun consumeRawJpegCompanion(rawFile: File): File? = synchronized(rawJpegCompanionLock)"))
        assertTrue("pairing must check the exact RAW path",
            cam.contains("expectedRaw.absolutePath == rawFile.absolutePath"))
        assertTrue(cam.contains("lastRawJpegRawFile = null"))
        assertTrue(cam.contains("lastRawJpegCompanionFile = null"))
        // finishRawJpeg sets the raw pairing file for COMPLETE and RAW_ONLY, clears for JPEG_ONLY.
        assertTrue(cam.contains("lastRawJpegRawFile = rawFile"))
        assertTrue(cam.contains("lastRawJpegRawFile = null"))
    }

    // ── ViewModel: consume before branching; both single and roll ─

    @Test
    fun viewModelConsumesCompanionAndPassesItToBothPersistencePaths() {
        val vm = readRepoFile("java/com/spektrashoot/app/ui/SpektraShotViewModel.kt")
        val consumeIdx = vm.indexOf("val companionJpeg = cameraManager.consumeRawJpegCompanion(rawFile)")
        val branchIdx = vm.indexOf("if (frozen.isFilmRoll) {", consumeIdx)
        assertTrue("consume must be called", consumeIdx > 0)
        assertTrue("consume must run before branching on frozen.isFilmRoll", branchIdx > consumeIdx)
        assertTrue(vm.contains("captureWithFilmRollMode(rawFile, context, cameraManager, frozen, companionJpeg)"))
        assertTrue(vm.contains("companionFile = companionJpeg"))
        assertTrue(vm.contains("companionJpeg = companionJpeg"))
        assertTrue(vm.contains("companionJpeg: File? = null"))
    }
}
