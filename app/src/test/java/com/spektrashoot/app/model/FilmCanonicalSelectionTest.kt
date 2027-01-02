package com.spektrashoot.app.model

import com.spektrashoot.app.library.CaptureContextPolicy
import com.spektrashoot.app.render.FilmApplyStatus
import com.spektrashoot.app.render.FilmMatrixMath
import com.spektrashoot.app.render.FilmPresetResolver
import com.spektrashoot.app.ui.filmbody.R5StockGuardPolicy
import com.spektrashoot.app.ui.filmbody.StockChangeDecision
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest

/**
 * R9.9-G1：膠卷 canonical / availability / 舊配方遷移 / 選卷契約。
 * 全部以實際打包 assets 與既有 resolver 為準，不建立第二套 catalog。
 */
class FilmCanonicalSelectionTest {

    private fun assetsDir(): File = listOf(
        File("app/src/main/assets"),
        File("src/main/assets")
    ).firstOrNull { it.isDirectory } ?: error("assets dir not found")

    private fun manifest(): JSONObject =
        JSONObject(File(assetsDir(), "resources/profiles_manifest.json").readText())

    private fun manifestRows(group: String): Map<String, JSONObject> {
        val arr = manifest().getJSONArray(group)
        return (0 until arr.length()).associate { i ->
            val obj = arr.getJSONObject(i)
            obj.getString("profileId") to obj
        }
    }

    private fun assetFile(id: String): File =
        File(assetsDir(), "resources/profiles/$id.json")

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(1 shl 16)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    @Test
    fun legacyRecipeJsonRoundTripsToCanonicalAndStable() {
        val old = JSONObject()
            .put("schemaVersion", 4)
            .put("recipeId", "legacy-1")
            .put("recipeName", "Old HP5")
            .put("filmProfileId", "ilford_hp5_plus")
            .put("paperProfileId", "ilford_multigrade_iv_rc")
            .put("filmFormat", "6x7")
            .put("filmFormatMm", 70.0)
            .put("outputAspectRatio", "4:3")
            .put("filmExposureEV", 0.5)
        val loaded = FilmRecipe.fromJsonString(old.toString())
        assertEquals("ilford_hp5_plus_400", loaded.filmProfileId)
        assertEquals("ilford_multigrade_iv_rc", loaded.paperProfileId)
        assertEquals("6x7", loaded.filmFormat)
        assertEquals(70.0f, loaded.filmFormatMm, 0f)
        assertEquals("4:3", loaded.outputAspectRatio)

        val saved = loaded.toJsonString()
        assertEquals("ilford_hp5_plus_400", JSONObject(saved).getString("filmProfileId"))
        assertEquals(FilmRecipe.SCHEMA_VERSION, JSONObject(saved).getInt("schemaVersion"))
        val reloaded = FilmRecipe.fromJsonString(saved)
        assertEquals(loaded, reloaded)
        assertEquals(saved, reloaded.toJsonString())

        val params = JSONObject(reloaded.toSpektraLabParamsJson())
        assertEquals("ilford_hp5_plus_400", params.getString("film_stock"))
        assertEquals("ilford_multigrade_iv_rc", params.getString("print_stock"))
        assertFalse(params.getBoolean("scan_film"))

        val aliases = mapOf(
            "fuji_c200" to "fujifilm_c200",
            "fuji_superia_xtra_400" to "fujifilm_xtra_400",
            "fuji_provia_100f" to "fujifilm_provia_100f",
            "ilford_hp5_plus" to "ilford_hp5_plus_400",
            "kodak_trix_400" to "kodak_tri_x_400",
        )
        for ((legacy, canonical) in aliases) {
            val recipe = FilmRecipe.fromJsonString(
                JSONObject().put("schemaVersion", 3).put("filmProfileId", legacy).toString()
            )
            assertEquals(canonical, recipe.filmProfileId)
            assertEquals(canonical, JSONObject(recipe.toJsonString()).getString("filmProfileId"))
            assertEquals(canonical, JSONObject(recipe.toSpektraLabParamsJson()).getString("film_stock"))
        }
    }

    @Test
    fun equivalentAliasesCanonicalizeOnlyWithAssetEvidence() {
        val filmRows = manifestRows("films")
        val aliases = mapOf(
            "fuji_c200" to "fujifilm_c200",
            "fuji_superia_xtra_400" to "fujifilm_xtra_400",
            "fuji_provia_100f" to "fujifilm_provia_100f",
            "ilford_hp5_plus" to "ilford_hp5_plus_400",
            "kodak_trix_400" to "kodak_tri_x_400",
        )
        assertEquals(aliases, FilmStockCatalogue.LEGACY_EQUIVALENT_ALIASES)

        for ((legacy, canonical) in aliases) {
            val r = FilmPresetResolver.resolveCanonical(legacy)
            assertEquals(FilmAssetStatus.VERIFIED, r.status)
            assertTrue("$legacy must be migrated", r.migrated)
            assertEquals(canonical, r.canonicalId)
            assertEquals(canonical, r.nativeProfileId)
            assertTrue(r.supportsFast)
            assertTrue(r.supportsFull)
            assertNull(r.reason)
            assertEquals(canonical, FilmPresetResolver.canonicalId(legacy))
            assertEquals(canonical, FilmPresetResolver.canonicalRecipeFilmId(legacy))
            assertEquals(canonical, FilmPresets.byId(legacy)?.id)
            assertEquals(canonical, FilmPresetResolver.resolve(legacy).preset?.id)
            assertTrue("$legacy listed as alias", legacy in FilmPresetResolver.legacyAliasesFor(canonical))

            // 資產證據：檔案存在、SHA 與 manifest 相符、manifest 標 LOADED_VALID、stage=filming。
            val file = assetFile(canonical)
            assertTrue("${file.path} must exist", file.isFile)
            val row = filmRows[canonical]
            assertNotNull("$canonical must be in manifest films", row)
            assertEquals("LOADED_VALID", row!!.getString("loadStatus"))
            assertEquals(row.getString("contentHashSha256"), sha256(file))
            val info = JSONObject(file.readText()).getJSONObject("info")
            assertEquals("filming", info.getString("stage"))
            assertTrue(info.getString("type") == "negative" || info.getString("type") == "positive")

            // 矩陣/ISO 等價：ISO 證據來自 base 8245a37 的舊 FilmPresets 定義，
            // 不是由測試自行寫死的 FilmPreset 自比；canonical 目標以 manifest/磁碟 SHA-256 對帳。
            val evidence = FilmStockCatalogue.LEGACY_ALIAS_EVIDENCE[legacy]
            assertNotNull("$legacy must have alias evidence", evidence)
            assertEquals(legacy, evidence!!.legacyId)
            assertEquals(canonical, evidence.canonicalId)
            assertTrue(evidence.legacySourceRef.startsWith("8245a37:"))
            assertTrue(evidence.legacySourceRef.endsWith("model/FilmPreset.kt"))
            assertEquals(evidence.legacyBoxIso, evidence.canonicalBoxIso)
            assertEquals(evidence.canonicalAssetSha256, row.getString("contentHashSha256"))
            assertEquals(evidence.canonicalAssetSha256, sha256(file))

            val canonicalStock = r.stock!!
            val canonicalPreset = FilmPresets.byId(canonical)!!
            assertEquals(evidence.canonicalBoxIso, canonicalStock.boxIso)
            assertEquals(evidence.canonicalBoxIso, canonicalPreset.iso)
            assertTrue(canonicalStock.fastMatrix.contentEquals(canonicalPreset.matrix))
        }
        assertEquals(aliases.keys, FilmStockCatalogue.LEGACY_ALIAS_EVIDENCE.keys)
        assertFalse("fuji_velvia_50 must not be aliased", aliases.containsKey("fuji_velvia_50"))
        val nonEquiv = FilmStockCatalogue.LEGACY_NON_EQUIVALENT_EVIDENCE
        assertEquals(1, nonEquiv.size)
        assertEquals("fuji_velvia_50", nonEquiv.first().legacyId)
        assertEquals(50, nonEquiv.first().legacyBoxIso)
        assertEquals("fujifilm_velvia_100", nonEquiv.first().closestCanonicalId)
        assertEquals(100, nonEquiv.first().canonicalBoxIso)
        assertTrue(nonEquiv.first().sourceRef.startsWith("8245a37:"))
    }

    @Test
    fun storedFilmIdResolutionMigratesAliasesAndPreservesUnavailableIds() {
        val migrated = FilmPresetResolver.resolveStoredFilmId("fuji_c200")
        assertEquals(StoredFilmIdStatus.MIGRATED, migrated.status)
        assertEquals("fujifilm_c200", migrated.canonicalId)
        assertTrue(migrated.migrated)
        assertTrue(migrated.isAvailable)
        assertNull(migrated.reason)
        assertEquals(FilmAssetStatus.VERIFIED, migrated.film?.status)

        val unchanged = FilmPresetResolver.resolveStoredFilmId("kodak_tri_x_400")
        assertEquals(StoredFilmIdStatus.UNCHANGED, unchanged.status)
        assertEquals("kodak_tri_x_400", unchanged.canonicalId)
        assertFalse(unchanged.migrated)
        assertTrue(unchanged.isAvailable)
        assertNull(unchanged.reason)

        // 僅在偏好鍵完全不存在（raw=null）時才套用初始預設，不是把壞掉的 stored id 換成預設。
        val absent = FilmPresetResolver.resolveStoredFilmId(null, "kodak_portra_400")
        assertEquals(StoredFilmIdStatus.UNCHANGED, absent.status)
        assertEquals("kodak_portra_400", absent.canonicalId)

        val unknown = FilmPresetResolver.resolveStoredFilmId("definitely_not_a_film")
        assertEquals(StoredFilmIdStatus.UNAVAILABLE, unknown.status)
        assertEquals("definitely_not_a_film", unknown.canonicalId)
        assertFalse(unknown.isAvailable)
        assertTrue(unknown.reason!!.startsWith("UNKNOWN_FILM:"))
        assertEquals(FilmAssetStatus.UNAVAILABLE, unknown.film?.status)

        val isoMismatch = FilmPresetResolver.resolveStoredFilmId("fuji_velvia_50")
        assertEquals(StoredFilmIdStatus.UNAVAILABLE, isoMismatch.status)
        assertEquals("fuji_velvia_50", isoMismatch.canonicalId)
        assertNotEquals("fujifilm_velvia_100", isoMismatch.canonicalId)
        assertTrue(isoMismatch.reason!!.contains("ISO_MISMATCH"))

        val internal = FilmPresetResolver.resolveStoredFilmId("scan_direct")
        assertEquals(StoredFilmIdStatus.UNAVAILABLE, internal.status)
        assertEquals("scan_direct", internal.canonicalId)
        assertTrue(internal.reason!!.contains("INTERNAL_TARGET"))

        val excludedId = ProfileManifestCatalogue.auditedFilms
            .first { it.loadStatus == "EXCLUDED_LICENSE_PENDING" }.profileId
        val excluded = FilmPresetResolver.resolveStoredFilmId(excludedId)
        assertEquals(StoredFilmIdStatus.UNAVAILABLE, excluded.status)
        assertEquals(excludedId, excluded.canonicalId)
        assertTrue(excluded.reason!!.startsWith("LICENSE_PENDING"))

        val blank = FilmPresetResolver.resolveStoredFilmId("   ")
        assertEquals(StoredFilmIdStatus.UNAVAILABLE, blank.status)
        assertTrue(blank.reason!!.contains("<blank>"))

        val fastOnly = FilmPresetResolver.resolveStoredFilmId("warm_vintage")
        assertEquals(StoredFilmIdStatus.UNCHANGED, fastOnly.status)
        assertEquals("warm_vintage", fastOnly.canonicalId)
        assertTrue(fastOnly.isAvailable)

        val placeholder = FilmStockCatalogue.unavailableFilmPlaceholder(
            "definitely_not_a_film", unknown.reason
        )
        assertEquals("definitely_not_a_film", placeholder.id)
        assertNotEquals("kodak_portra_400", placeholder.id)
        assertTrue(placeholder.profileAsset.isBlank())
        assertTrue(placeholder.description.contains("UNKNOWN_FILM"))
    }

    @Test
    fun differentIsoAndPushStocksAreNeverMerged() {
        assertFalse(FilmStockCatalogue.LEGACY_ALIAS_EVIDENCE.containsKey("fuji_velvia_50"))
        assertEquals(50, FilmStockCatalogue.LEGACY_NON_EQUIVALENT_EVIDENCE.first().legacyBoxIso)
        assertEquals(100, FilmStockCatalogue.LEGACY_NON_EQUIVALENT_EVIDENCE.first().canonicalBoxIso)
        assertEquals("fujifilm_velvia_100",
            FilmStockCatalogue.LEGACY_NON_EQUIVALENT_EVIDENCE.first().closestCanonicalId)
        val v50 = FilmPresetResolver.resolveCanonical("fuji_velvia_50")
        assertEquals(FilmAssetStatus.UNAVAILABLE, v50.status)
        assertEquals("fuji_velvia_50", v50.canonicalId)
        assertNotEquals("fujifilm_velvia_100", v50.canonicalId)
        assertTrue(v50.reason!!.contains("Velvia 50"))
        assertFalse(v50.supportsFast)
        assertFalse(v50.supportsFull)
        assertNull(v50.stock)
        assertNull(v50.preset)
        assertNull(FilmPresets.byId("fuji_velvia_50"))
        val fast = FilmPresetResolver.resolve("fuji_velvia_50")
        assertNull(fast.preset)
        assertTrue(fast.failureReason!!.contains("DISTINCT_STOCK"))

        val legacy = FilmRecipe.fromJsonString(
            JSONObject().put("filmProfileId", "fuji_velvia_50").toString()
        )
        assertEquals("fuji_velvia_50", legacy.filmProfileId)
        assertEquals("fuji_velvia_50", JSONObject(legacy.toSpektraLabParamsJson()).getString("film_stock"))
        assertEquals("fuji_velvia_50", FilmPresetResolver.canonicalRecipeFilmId("fuji_velvia_50"))

        // 推片版本是不同 profile，不合併。
        val pushIds = listOf("kodak_portra_800", "kodak_portra_800_push1", "kodak_portra_800_push2")
        val canonicalIds = pushIds.map { FilmPresetResolver.resolveCanonical(it).canonicalId }
        assertEquals(pushIds, canonicalIds)
        assertEquals(3, canonicalIds.toSet().size)
        for (id in pushIds) {
            val r = FilmPresetResolver.resolveCanonical(id)
            assertEquals(FilmAssetStatus.VERIFIED, r.status)
            assertFalse(r.migrated)
            assertEquals(id, r.nativeProfileId)
        }
    }

    @Test
    fun unknownIdIsNeverSilentlyReplacedByAnotherStockOrDefault() {
        val unknown = FilmPresetResolver.resolveCanonical("definitely_not_a_film")
        assertEquals(FilmAssetStatus.UNAVAILABLE, unknown.status)
        assertEquals("definitely_not_a_film", unknown.canonicalId)
        assertTrue(unknown.reason!!.startsWith("UNKNOWN_FILM:"))
        assertNull(unknown.stock)
        assertNull(unknown.preset)
        assertFalse(unknown.supportsFast)
        assertFalse(unknown.supportsFull)

        val fast = FilmPresetResolver.resolve("definitely_not_a_film")
        assertNull(fast.preset)
        assertTrue(fast.failureReason!!.startsWith("UNKNOWN_FILM_PRESET"))

        val recipe = FilmRecipe.fromJsonString(
            JSONObject().put("filmProfileId", "definitely_not_a_film")
                .put("paperProfileId", "kodak_portra_endura").toString()
        )
        assertEquals("definitely_not_a_film", recipe.filmProfileId)
        assertEquals("definitely_not_a_film", JSONObject(recipe.toJsonString()).getString("filmProfileId"))
        assertEquals("definitely_not_a_film", JSONObject(recipe.toSpektraLabParamsJson()).getString("film_stock"))

        val plan = FilmPresetResolver.planStockSelection(
            requestedId = "definitely_not_a_film",
            currentRecipe = recipe,
            activeEngine = EngineType.SPECTRAL,
            currentStock = FilmStockCatalogue.byId("kodak_portra_400")
        )
        assertFalse(plan.accepted)
        assertEquals(0, plan.previewGenerationDelta)
        assertEquals(recipe, plan.recipe)
        assertEquals("kodak_portra_400", plan.stock?.id)
        assertTrue(plan.reason!!.startsWith("UNKNOWN_FILM:"))

        val blank = FilmPresetResolver.resolveCanonical("   ")
        assertEquals(FilmAssetStatus.UNAVAILABLE, blank.status)
        assertTrue(blank.reason!!.contains("<blank>"))
    }

    @Test
    fun bwColorReversalAndPapersAreSeparated() {
        val expectedCategories = mapOf(
            "kodak_portra_400" to FilmCategory.COLOR_NEGATIVE,
            "kodak_gold_200" to FilmCategory.COLOR_NEGATIVE,
            "kodak_ektar_100" to FilmCategory.COLOR_NEGATIVE,
            "fujifilm_c200" to FilmCategory.COLOR_NEGATIVE,
            "fujifilm_xtra_400" to FilmCategory.COLOR_NEGATIVE,
            "fujifilm_pro_400h" to FilmCategory.COLOR_NEGATIVE,
            "kodak_portra_160" to FilmCategory.COLOR_NEGATIVE,
            "ilford_hp5_plus_400" to FilmCategory.BW_NEGATIVE,
            "kodak_tri_x_400" to FilmCategory.BW_NEGATIVE,
            "kodak_tmax_100" to FilmCategory.BW_NEGATIVE,
            "kodak_ektachrome_100" to FilmCategory.COLOR_REVERSAL,
            "fujifilm_velvia_100" to FilmCategory.COLOR_REVERSAL,
            "fujifilm_provia_100f" to FilmCategory.COLOR_REVERSAL,
        )
        for ((id, category) in expectedCategories) {
            val r = FilmPresetResolver.resolveCanonical(id)
            assertEquals(FilmAssetStatus.VERIFIED, r.status)
            assertEquals(category, r.stock?.category)
            val isReversal = category == FilmCategory.COLOR_REVERSAL
            assertEquals(isReversal, r.isReversal)
            val recipe = FilmRecipe.defaultFor(r.stock!!)
            val params = JSONObject(recipe.toSpektraLabParamsJson())
            assertEquals(isReversal, params.getBoolean("scan_film"))
            if (category == FilmCategory.BW_NEGATIVE) {
                val preset = r.preset!!
                val out = FilmMatrixMath.applyToArgb(
                    intArrayOf(0xFFC08060.toInt(), 0xFF2060C0.toInt()),
                    preset.matrix, preset.strength
                )!!
                for (p in out) {
                    val rr = (p shr 16) and 0xFF
                    val gg = (p shr 8) and 0xFF
                    val bb = p and 0xFF
                    assertTrue("$id FAST matrix must be monochrome", rr == gg && gg == bb)
                }
            }
        }

        // 紙張、反轉、黑白分開：2383/2393 是 papers，不是 films。
        val films = manifestRows("films")
        val papers = manifestRows("papers")
        for (paperId in listOf("kodak_2383", "kodak_2393")) {
            assertEquals("printing", JSONObject(assetFile(paperId).readText())
                .getJSONObject("info").getString("stage"))
            assertTrue("$paperId must be in manifest papers", papers.containsKey(paperId))
            assertFalse("$paperId must not be in manifest films", films.containsKey(paperId))
            assertNotNull(ProfileManifestCatalogue.paperEntry(paperId))
            assertNull(ProfileManifestCatalogue.filmEntry(paperId))
            assertEquals("cinema", PaperCatalogue.byId(paperId)?.type)

            val asFilm = FilmPresetResolver.resolveCanonical(paperId)
            assertEquals(FilmAssetStatus.UNAVAILABLE, asFilm.status)
            assertTrue(asFilm.reason!!.startsWith("PAPER_NOT_FILM"))
            val asPaper = FilmPresetResolver.resolvePrintTarget("kodak_portra_400", paperId)
            if (paperId == "kodak_2383") {
                assertEquals(FilmAssetStatus.VERIFIED, asPaper.status)
                assertEquals(paperId, asPaper.nativePrintStock)
            } else {
                // Portra 400 supportedPapers 只含 2383，不含 2393：不得假裝 VERIFIED。
                assertEquals(FilmAssetStatus.UNAVAILABLE, asPaper.status)
                assertTrue(asPaper.reason!!.startsWith("PAPER_INCOMPATIBLE"))
                assertEquals(paperId, asPaper.nativePrintStock)
            }
        }
        assertTrue("bw" in PaperCatalogue.allPapers.map { it.type })
        assertTrue("color" in PaperCatalogue.allPapers.map { it.type })
        assertTrue("cinema" in PaperCatalogue.allPapers.map { it.type })
        assertTrue("direct" in PaperCatalogue.allPapers.map { it.type })
    }

    @Test
    fun availabilityDistinguishesVerifiedFastOnlyUnavailableAndInternalScanDirect() {
        for (stock in FilmStockCatalogue.all) {
            val r = FilmPresetResolver.resolveCanonical(stock.id)
            assertEquals(FilmAssetStatus.VERIFIED, r.status)
            assertFalse(r.migrated)
            assertEquals(stock.id, r.canonicalId)
            assertEquals(stock.id, r.nativeProfileId)
            assertTrue(r.supportsFast)
            assertTrue(r.supportsFull)
            assertTrue(r.isAvailable)
            assertNotNull(r.preset)
            assertNull(r.reason)
        }

        val xtra = FilmPresetResolver.resolveCanonical("fujifilm_xtra_400")
        assertEquals(FilmAssetStatus.VERIFIED, xtra.status)
        assertEquals("fujifilm_xtra_400", xtra.stock?.id)
        assertEquals("fujifilm_xtra_400", xtra.preset?.id)
        assertTrue(xtra.supportsFast && xtra.supportsFull)
        assertNotNull(xtra.stock?.profileAsset)
        assertTrue(assetFile("fujifilm_xtra_400").isFile)
        assertTrue("fujifilm_xtra_400 must be in FilmStockCatalogue.all", "fujifilm_xtra_400" in FilmStockCatalogue.all.map { it.id })
        assertEquals(FilmStockCatalogue.all.map { it.id }, FilmPresets.all.map { it.id })

        for (id in listOf("warm_vintage", "cool_teal")) {
            val r = FilmPresetResolver.resolveCanonical(id)
            assertEquals(FilmAssetStatus.FAST_ONLY, r.status)
            assertTrue(r.isAvailable)
            assertTrue(r.supportsFast)
            assertFalse(r.supportsFull)
            assertNull(r.nativeProfileId)
            assertTrue(r.reason!!.startsWith("LEGACY_FAST_ONLY"))
            assertEquals(EngineCompatibility.FAST_ONLY, r.stock?.engineCompatibility)
            assertNotNull(FilmPresets.byId(id))
            val plan = FilmPresetResolver.planStockSelection(
                requestedId = id,
                currentRecipe = FilmRecipe(),
                activeEngine = EngineType.SPECTRAL
            )
            assertTrue(plan.accepted)
            assertEquals(EngineType.FAST, plan.recipe.engineType)
            assertFalse("FAST_ONLY must never claim FULL", plan.resolution.supportsFull)
            assertNotNull("FAST_ONLY under SPECTRAL must expose fallback reason", plan.reason)
            assertTrue(plan.reason!!.contains("FAST_ONLY_FALLBACK"))
            assertEquals(plan.reason, plan.fallbackReason)
        }

        // 授權未就緒：manifest 有列，但已排除打包 -> UNAVAILABLE 且原因可診斷。
        val excluded = ProfileManifestCatalogue.auditedFilms.filter {
            it.loadStatus == "EXCLUDED_LICENSE_PENDING"
        }
        assertTrue(excluded.size >= 2)
        for (entry in excluded) {
            val r = FilmPresetResolver.resolveCanonical(entry.profileId)
            assertEquals(FilmAssetStatus.UNAVAILABLE, r.status)
            assertTrue(r.reason!!.startsWith("LICENSE_PENDING"))
            assertFalse(r.supportsFull)
            assertFalse(r.supportsFast)
            assertNull(r.preset)
            assertTrue("listed but not in bundled verified set", entry.profileId !in FilmStockCatalogue.BUNDLED_VERIFIED_FILM_IDS)
        }

        val scan = FilmPresetResolver.resolveCanonical("scan_direct")
        assertEquals(FilmAssetStatus.INTERNAL, scan.status)
        assertTrue(scan.isInternalTarget)
        assertFalse(scan.isAvailable)
        assertTrue(scan.reason!!.contains("INTERNAL_TARGET"))
        assertNull(FilmPresets.byId("scan_direct"))
        val internalPaper = FilmPresetResolver.resolvePrintTarget("fujifilm_velvia_100", "scan_direct")
        assertEquals(FilmAssetStatus.INTERNAL, internalPaper.status)
        assertTrue(internalPaper.isInternalTarget)
        assertNotEquals("scan_direct", internalPaper.nativePrintStock)
        assertTrue(internalPaper.nativePrintStock in FilmStockCatalogue.BUNDLED_VERIFIED_PAPER_IDS)

        // Manifest / disk reconciliation.
        fun stageOf(id: String): String? = runCatching {
            JSONObject(assetFile(id).readText()).optJSONObject("info")?.optString("stage")
                ?.takeIf { it.isNotBlank() }
        }.getOrNull()

        val filesOnDisk = File(assetsDir(), "resources/profiles")
            .listFiles { f -> f.isFile && f.name.endsWith(".json") }
            ?.map { it.name.removeSuffix(".json") } ?: emptyList()
        val filmingOnDisk = filesOnDisk.filter { id ->
            ProfileManifestCatalogue.filmEntry(id)?.loadStatus == "LOADED_VALID" &&
                stageOf(id) == "filming"
        }.toSet()
        assertEquals(FilmStockCatalogue.BUNDLED_VERIFIED_FILM_IDS, filmingOnDisk)

        val papersOnDisk = filesOnDisk.filter { id ->
            ProfileManifestCatalogue.paperEntry(id)?.loadStatus == "LOADED_VALID" &&
                stageOf(id) == "printing"
        }.toSet()
        assertEquals(FilmStockCatalogue.BUNDLED_VERIFIED_PAPER_IDS, papersOnDisk)
    }

    @Test
    fun captureFrozenRecipeIsNotRewrittenByLaterStockSelection() {
        val frozenJson = JSONObject()
            .put("schemaVersion", 5)
            .put("recipeId", "frame-frozen")
            .put("filmProfileId", "ilford_hp5_plus")
            .put("paperProfileId", "ilford_multigrade_iv_rc")
            .put("filmFormat", "half")
            .put("filmFormatMm", 17.5)
            .put("outputAspectRatio", "1:1")
            .toString()
        // Capture context 凍結原始 JSON 字串；alias 正規化只作用於讀取，不寫回 frozen 字串。
        val context = CaptureContextPolicy.freeze(
            mode = CaptureContextPolicy.Mode.SINGLE_SHOT,
            rollId = null,
            photoId = "frame-frozen-photo",
            recipeSignature = "sig-frozen",
            cameraId = "cam-back",
            lensId = "lens-35",
            capturedAtMs = 1_234L,
            recipeSnapshotJson = frozenJson
        )
        assertTrue(context.recipeSnapshotJson.contains("\"filmProfileId\":\"ilford_hp5_plus\""))
        assertEquals(frozenJson, context.recipeSnapshotJson)

        val frameRecipe = FilmRecipe.fromJsonString(context.recipeSnapshotJson)
        assertEquals("ilford_hp5_plus_400", frameRecipe.filmProfileId)
        assertEquals("ilford_multigrade_iv_rc", frameRecipe.paperProfileId)
        assertEquals("half", frameRecipe.filmFormat)
        assertEquals(17.5f, frameRecipe.filmFormatMm, 0f)
        assertEquals("1:1", frameRecipe.outputAspectRatio)

        // 事後在暗房改選另一卷：凍結 context 字串/已拍 frame recipe 不得被改寫，live 配方保留機身/畫幅。
        val plan = FilmPresetResolver.planStockSelection(
            requestedId = "kodak_portra_400",
            currentRecipe = frameRecipe,
            activeEngine = EngineType.SPECTRAL
        )
        assertTrue(plan.accepted)
        assertEquals("kodak_portra_400", plan.recipe.filmProfileId)
        assertEquals("kodak_portra_endura", plan.recipe.paperProfileId)
        assertEquals("half", plan.recipe.filmFormat)
        assertEquals(17.5f, plan.recipe.filmFormatMm, 0f)
        assertEquals("1:1", plan.recipe.outputAspectRatio)
        assertNotEquals(frameRecipe.filmProfileId, plan.recipe.filmProfileId)

        assertEquals(frozenJson, context.recipeSnapshotJson)
        val frameAgain = FilmRecipe.fromJsonString(context.recipeSnapshotJson)
        assertEquals(frameRecipe, frameAgain)
        assertEquals("ilford_hp5_plus_400", frameAgain.filmProfileId)
        val frameAgainJson = JSONObject(frameAgain.toJsonString())
        assertEquals("ilford_hp5_plus_400", frameAgainJson.getString("filmProfileId"))
        assertEquals("ilford_multigrade_iv_rc", frameAgainJson.getString("paperProfileId"))
        assertEquals("half", frameAgainJson.getString("filmFormat"))
        assertEquals(17.5, frameAgainJson.getDouble("filmFormatMm"), 0.0001)
        assertEquals("1:1", frameAgainJson.getString("outputAspectRatio"))
        val frameParams = JSONObject(frameAgain.toSpektraLabParamsJson())
        assertEquals("ilford_hp5_plus_400", frameParams.getString("film_stock"))
        assertEquals("ilford_multigrade_iv_rc", frameParams.getString("print_stock"))
        assertEquals("kodak_portra_400",
            JSONObject(plan.recipe.toSpektraLabParamsJson()).getString("film_stock"))
    }

    @Test
    fun stockSelectionEventUpdatesCanonicalStateOnceAndPreservesBodyAndAspect() {
        val start = FilmRecipe(
            recipeId = "r1",
            recipeName = "Custom Body",
            filmProfileId = "fuji_c200",
            paperProfileId = "fujifilm_crystal_archive_typeii",
            filmFormat = "6x7",
            filmFormatMm = 70f,
            outputAspectRatio = "4:3",
            engineType = EngineType.SPECTRAL,
            filmStrength = 0.5f,
        )
        val plan = FilmPresetResolver.planStockSelection(
            requestedId = "kodak_trix_400",
            currentRecipe = start,
            activeEngine = EngineType.SPECTRAL
        )
        assertTrue(plan.accepted)
        assertEquals("kodak_tri_x_400", plan.resolution.canonicalId)
        assertEquals("kodak_tri_x_400", plan.stock?.id)
        assertEquals("kodak_tri_x_400", plan.preset?.id)
        assertEquals("kodak_tri_x_400", plan.recipe.filmProfileId)
        assertEquals("ilford_multigrade_iv_rc", plan.recipe.paperProfileId)
        assertEquals(1.0f, plan.recipe.filmStrength, 0f)
        assertEquals(EngineType.SPECTRAL, plan.recipe.engineType)
        // 獨立機身與畫幅不被選卷覆寫。
        assertEquals("6x7", plan.recipe.filmFormat)
        assertEquals(70f, plan.recipe.filmFormatMm, 0f)
        assertEquals("4:3", plan.recipe.outputAspectRatio)
        assertEquals("r1", plan.recipe.recipeId)
        assertEquals("Custom Body", plan.recipe.recipeName)
        assertEquals(1, plan.previewGenerationDelta)

        // legacy alias 選卷一次進 canonical。
        val aliasPlan = FilmPresetResolver.planStockSelection(
            requestedId = "ilford_hp5_plus",
            currentRecipe = plan.recipe,
            activeEngine = EngineType.FAST
        )
        assertTrue(aliasPlan.accepted)
        assertEquals("ilford_hp5_plus_400", aliasPlan.recipe.filmProfileId)
        assertEquals("ilford_multigrade_iv_rc", aliasPlan.recipe.paperProfileId)
        assertEquals("6x7", aliasPlan.recipe.filmFormat)
        assertEquals("4:3", aliasPlan.recipe.outputAspectRatio)
        assertEquals(1, aliasPlan.previewGenerationDelta)

        // 已裝卷守門：等價 alias 視同一款，不誤擋；不同款仍阻擋。
        assertEquals(
            StockChangeDecision.ALLOW,
            R5StockGuardPolicy.decide(
                rollLoaded = true,
                loadedFilmStock = "kodak_trix_400",
                requestedPresetId = "kodak_tri_x_400"
            )
        )
        assertEquals(
            StockChangeDecision.BLOCK_ROLL_LOCKED,
            R5StockGuardPolicy.decide(
                rollLoaded = true,
                loadedFilmStock = "kodak_tri_x_400",
                requestedPresetId = "kodak_portra_400"
            )
        )
    }

    @Test
    fun restartSingleAndWholeRollReprintUseSameCanonicalId() {
        // 凍結的舊 frame 快照含 legacy alias；alias 只在讀取時 canonical 化，原始字串不被改寫。
        val rawLegacy = JSONObject()
            .put("schemaVersion", 5)
            .put("recipeId", "frame-roll-1")
            .put("recipeName", "Frozen Frames")
            .put("filmProfileId", "fuji_c200")
            .put("paperProfileId", "fujifilm_crystal_archive_typeii")
            .put("filmFormat", "35mm")
            .put("filmFormatMm", 35.0)
            .put("outputAspectRatio", "3:2")
            .put("filmStrength", 0.88)
            .toString()
        val frozenSnapshot = rawLegacy
        assertTrue(frozenSnapshot.contains("\"filmProfileId\":\"fuji_c200\""))

        val loaded = FilmRecipe.fromJsonString(frozenSnapshot)
        assertEquals("fujifilm_c200", loaded.filmProfileId)
        assertEquals("fujifilm_crystal_archive_typeii", loaded.paperProfileId)
        assertEquals(0.88f, loaded.filmStrength, 0f)
        val canonicalSaved = loaded.toJsonString()
        assertEquals("fujifilm_c200", JSONObject(canonicalSaved).getString("filmProfileId"))
        assertNotEquals(frozenSnapshot, canonicalSaved)

        // 重啟：canonical 序列化 -> 還原 -> 同一 ID/參數，序列化保持穩定。
        val restarted = FilmRecipe.fromJsonString(canonicalSaved)
        assertEquals(loaded, restarted)
        assertEquals(canonicalSaved, restarted.toJsonString())
        val singleParams = JSONObject(restarted.toSpektraLabParamsJson())
        assertEquals("fujifilm_c200", singleParams.getString("film_stock"))
        assertEquals("fujifilm_crystal_archive_typeii", singleParams.getString("print_stock"))
        assertFalse(singleParams.getBoolean("scan_film"))

        // 後續 live 選了不同底片/機身：已凍結 frame 與其重印輸入不得跟著改，live 保留自己的機身/畫幅。
        val livePlan = FilmPresetResolver.planStockSelection(
            requestedId = "kodak_trix_400",
            currentRecipe = FilmRecipe.defaultFor(FilmStockCatalogue.byId("kodak_tri_x_400")!!)
                .copy(filmFormat = "6x7", filmFormatMm = 70f, outputAspectRatio = "4:5"),
            activeEngine = EngineType.SPECTRAL
        )
        assertTrue(livePlan.accepted)
        assertEquals("6x7", livePlan.recipe.filmFormat)
        assertEquals(70f, livePlan.recipe.filmFormatMm, 0f)
        assertEquals("4:5", livePlan.recipe.outputAspectRatio)
        val liveParams = JSONObject(livePlan.recipe.toSpektraLabParamsJson())
        assertEquals("kodak_tri_x_400", liveParams.getString("film_stock"))
        assertNotEquals(singleParams.getString("film_stock"), liveParams.getString("film_stock"))

        // 整卷重沖：不同配方序列化/還原後，逐格 film_stock/print_stock/native JSON 與 fingerprint 一致且可區分。
        val otherFrozen = JSONObject()
            .put("schemaVersion", 5)
            .put("recipeId", "frame-roll-2")
            .put("filmProfileId", "kodak_trix_400")
            .put("paperProfileId", "ilford_multigrade_iv_rc")
            .put("filmFormat", "35mm")
            .put("filmFormatMm", 35.0)
            .put("outputAspectRatio", "3:2")
            .toString()
        val snapshots = listOf(frozenSnapshot, canonicalSaved, otherFrozen)
        val restoredFrames = snapshots.map { FilmRecipe.fromJsonString(it) }
        assertEquals(
            listOf("fujifilm_c200", "fujifilm_c200", "kodak_tri_x_400"),
            restoredFrames.map { it.filmProfileId }
        )
        val params0 = JSONObject(restoredFrames[0].toSpektraLabParamsJson())
        val params1 = JSONObject(restoredFrames[1].toSpektraLabParamsJson())
        val params2 = JSONObject(restoredFrames[2].toSpektraLabParamsJson())
        assertEquals(singleParams.getString("film_stock"), params0.getString("film_stock"))
        assertEquals(singleParams.getString("print_stock"), params0.getString("print_stock"))
        assertEquals(singleParams.toString(), params0.toString())
        assertEquals(params1.getString("film_stock"), params0.getString("film_stock"))
        assertEquals(params1.getString("print_stock"), params0.getString("print_stock"))
        assertEquals(restoredFrames[0].filmFingerprint(), restoredFrames[1].filmFingerprint())
        assertEquals("kodak_tri_x_400", params2.getString("film_stock"))
        assertEquals("ilford_multigrade_iv_rc", params2.getString("print_stock"))
        assertNotEquals(params0.getString("film_stock"), params2.getString("film_stock"))
        assertNotEquals(restoredFrames[0].filmFingerprint(), restoredFrames[2].filmFingerprint())
        // 原始 frozen 字串未被重寫。
        assertEquals(frozenSnapshot, snapshots[0])
        assertTrue(snapshots[0].contains("\"filmProfileId\":\"fuji_c200\""))
    }

    @Test
    fun stockEnginePrintTargetMatrixIsExplicitAndComplete() {
        val stocks = FilmStockCatalogue.verifiedStocks
        assertEquals(13, stocks.size)
        assertEquals(13, FilmStockCatalogue.all.size)
        assertEquals(stocks.map { it.id }, FilmStockCatalogue.all.map { it.id })
        assertEquals(stocks.map { it.id }, FilmPresets.all.map { it.id })
        val expectedCategoryCounts = mapOf(
            FilmCategory.COLOR_NEGATIVE to 7,
            FilmCategory.BW_NEGATIVE to 3,
            FilmCategory.COLOR_REVERSAL to 3,
        )
        assertEquals(expectedCategoryCounts, stocks.groupingBy { it.category }.eachCount())

        // 全部 23 個已打包、可被 native 載入的底片 profile：13 個有 FAST 矩陣 + 10 個 native-only。
        val bundledIds = FilmStockCatalogue.BUNDLED_VERIFIED_FILM_IDS
        assertEquals(23, bundledIds.size)
        val stockIds = stocks.map { it.id }.toSet()
        val nativeOnlyIds = bundledIds - stockIds
        assertEquals(10, nativeOnlyIds.size)
        assertTrue("kodak_ultramax_400" in nativeOnlyIds)
        assertTrue("kodak_vision3_500t" in nativeOnlyIds)
        assertTrue("kodak_kodachrome_64" in nativeOnlyIds)

        var stockEngineCells = 0
        var matrixCells = 0
        for (filmId in bundledIds.sorted()) {
            assertTrue("$filmId asset must exist", assetFile(filmId).isFile)
            val resolution = FilmPresetResolver.resolveCanonical(filmId)
            assertEquals(FilmAssetStatus.VERIFIED, resolution.status)
            assertEquals(filmId, resolution.canonicalId)
            assertEquals(filmId, resolution.nativeProfileId)
            assertEquals(filmId, resolution.requestedId)
            assertFalse(resolution.migrated)
            assertNull(resolution.reason)
            assertTrue(resolution.supportsFull)

            val stock = resolution.stock
            val isNativeOnly = filmId in nativeOnlyIds
            if (isNativeOnly) {
                // native-only：supportFull=true、preset=null、無 FAST 矩陣、無目錄 metadata。
                assertNull("$filmId must not have FAST stock metadata", stock)
                assertNull("$filmId preset must be null", resolution.preset)
                assertFalse("$filmId supportsFast must be false", resolution.supportsFast)
                assertNull(FilmPresets.byId(filmId))
            } else {
                assertNotNull("$filmId must have stock metadata", stock)
                assertNotNull("$filmId must have FAST preset", resolution.preset)
                assertTrue("$filmId supportsFast", resolution.supportsFast)
                assertEquals(stock!!.id, resolution.preset!!.id)
                assertEquals(stock.boxIso, resolution.preset!!.iso)
                assertTrue("$filmId must document supported papers", stock.supportedPapers.isNotEmpty())
            }

            val assetInfo = JSONObject(assetFile(filmId).readText()).getJSONObject("info")
            assertEquals("filming", assetInfo.getString("stage"))
            val profileIsPositive = assetInfo.getString("type") == "positive"
            assertEquals("$filmId reversal flag must match profile type", profileIsPositive, resolution.isReversal)
            val category = stock?.category
                ?: if (profileIsPositive) FilmCategory.COLOR_REVERSAL else FilmCategory.COLOR_NEGATIVE
            val supported = FilmPresetResolver.compatiblePapersFor(filmId)
            assertTrue("$filmId compatible papers must not be empty", supported.isNotEmpty())
            if (stock != null) {
                assertEquals(stock.supportedPapers.toSet(), supported)
            }

            // stock/film × engine 全部明確：13 檔 FAST+SPECTRAL；10 檔 native-only 只 SPECTRAL。
            for (engine in listOf(EngineType.FAST, EngineType.SPECTRAL)) {
                stockEngineCells++
                val supportedByEngine = when (engine) {
                    EngineType.FAST -> resolution.supportsFast
                    EngineType.SPECTRAL -> resolution.supportsFull
                }
                val expected = if (isNativeOnly) engine == EngineType.SPECTRAL else true
                assertEquals("$filmId x $engine", expected, supportedByEngine)
            }

            for (paper in PaperCatalogue.allPapers) {
                val print = FilmPresetResolver.resolvePrintTarget(filmId, paper.id)
                matrixCells++
                if (paper.id == FilmStockCatalogue.INTERNAL_SCAN_DIRECT) {
                    assertEquals("$filmId scan_direct is internal", FilmAssetStatus.INTERNAL, print.status)
                    assertTrue(print.isInternalTarget)
                    assertNotEquals("scan_direct", print.nativePrintStock)
                    assertTrue("$filmId native paper must exist",
                        print.nativePrintStock in FilmStockCatalogue.BUNDLED_VERIFIED_PAPER_IDS)
                    assertTrue(assetFile(print.nativePrintStock).isFile)
                    assertTrue(print.reason!!.startsWith("INTERNAL_SCAN_TARGET"))
                } else if (paper.id in supported && paper.id in FilmStockCatalogue.BUNDLED_VERIFIED_PAPER_IDS) {
                    assertEquals("$filmId x ${paper.id} must be VERIFIED", FilmAssetStatus.VERIFIED, print.status)
                    assertEquals(paper.id, print.nativePrintStock)
                    assertEquals(paper.id, print.logicalPaperId)
                    assertNull("$filmId x ${paper.id} verified has no failure reason", print.reason)
                    assertTrue(assetFile(paper.id).isFile)
                    val paperType = PaperCatalogue.byId(paper.id)!!.type
                    when (category) {
                        FilmCategory.COLOR_NEGATIVE -> assertTrue(paperType == "color" || paperType == "cinema")
                        FilmCategory.BW_NEGATIVE -> assertEquals("bw", paperType)
                        FilmCategory.COLOR_REVERSAL -> assertTrue(paperType == "direct" || paperType == "cinema")
                    }
                } else {
                    // 不相容或未列入 supportedPapers：必須 UNAVAILABLE，且原因可診斷，不可假裝 VERIFIED。
                    assertEquals("$filmId x ${paper.id} must be UNAVAILABLE", FilmAssetStatus.UNAVAILABLE, print.status)
                    assertFalse(print.isAvailable)
                    assertNotNull(print.reason)
                    assertTrue("$filmId x ${paper.id} reason=${print.reason}",
                        print.reason!!.startsWith("PAPER_INCOMPATIBLE"))
                    assertEquals(paper.id, print.nativePrintStock)
                    assertEquals(paper.id, print.logicalPaperId)
                    assertTrue(paper.id in FilmStockCatalogue.BUNDLED_VERIFIED_PAPER_IDS)
                }
            }

            // 預設紙張路徑：反轉走 scan_direct→native 2383（INTERNAL），其餘有可載入預設紙（VERIFIED）。
            val defaultPrint = FilmPresetResolver.resolvePrintTarget(filmId, "")
            if (profileIsPositive) {
                assertEquals("$filmId reversal default scan_direct", FilmAssetStatus.INTERNAL, defaultPrint.status)
                assertEquals("kodak_2383", defaultPrint.nativePrintStock)
            } else {
                assertEquals("$filmId default paper must be VERIFIED", FilmAssetStatus.VERIFIED, defaultPrint.status)
                assertTrue(defaultPrint.nativePrintStock in FilmStockCatalogue.BUNDLED_VERIFIED_PAPER_IDS)
                assertTrue(defaultPrint.nativePrintStock in supported)
                assertEquals(defaultPrint.nativePrintStock, defaultPrint.logicalPaperId)
            }

            val recipe = if (stock != null) {
                FilmRecipe.defaultFor(stock)
            } else {
                FilmRecipe(
                    filmProfileId = filmId,
                    recipeName = filmId,
                    paperProfileId = if (profileIsPositive) {
                        FilmStockCatalogue.INTERNAL_SCAN_DIRECT
                    } else {
                        "kodak_portra_endura"
                    }
                )
            }
            val params = JSONObject(recipe.toSpektraLabParamsJson())
            assertEquals(filmId, params.getString("film_stock"))
            val nativePaper = params.getString("print_stock")
            assertNotEquals("scan_direct", nativePaper)
            assertTrue("$filmId default print_stock $nativePaper must be loadable",
                nativePaper in FilmStockCatalogue.BUNDLED_VERIFIED_PAPER_IDS)
            assertEquals(profileIsPositive, params.getBoolean("scan_film"))
        }
        assertEquals(23 * 2, stockEngineCells)
        assertEquals(23 * PaperCatalogue.allPapers.size, matrixCells)

        // 明確不相容案例（黑白/彩色/反轉/紙張分類與 supportedPapers 雙重約束）。
        val hp5Color = FilmPresetResolver.resolvePrintTarget("ilford_hp5_plus_400", "kodak_portra_endura")
        assertEquals(FilmAssetStatus.UNAVAILABLE, hp5Color.status)
        assertTrue(hp5Color.reason!!.startsWith("PAPER_INCOMPATIBLE"))
        val portraBw = FilmPresetResolver.resolvePrintTarget("kodak_portra_400", "ilford_multigrade_iv_rc")
        assertEquals(FilmAssetStatus.UNAVAILABLE, portraBw.status)
        assertTrue(portraBw.reason!!.startsWith("PAPER_INCOMPATIBLE"))
        val velviaColorPaper = FilmPresetResolver.resolvePrintTarget("fujifilm_velvia_100", "kodak_endura_premier")
        assertEquals(FilmAssetStatus.UNAVAILABLE, velviaColorPaper.status)
        assertTrue(velviaColorPaper.reason!!.startsWith("PAPER_INCOMPATIBLE"))
        val ultramaxColor = FilmPresetResolver.resolvePrintTarget("kodak_ultramax_400", "kodak_portra_endura")
        assertEquals(FilmAssetStatus.VERIFIED, ultramaxColor.status)
        assertEquals("kodak_portra_endura", ultramaxColor.nativePrintStock)
        val ultramaxBw = FilmPresetResolver.resolvePrintTarget("kodak_ultramax_400", "ilford_multigrade_iv_rc")
        assertEquals(FilmAssetStatus.UNAVAILABLE, ultramaxBw.status)
        assertTrue(ultramaxBw.reason!!.startsWith("PAPER_INCOMPATIBLE"))
        val kodachromeScan = FilmPresetResolver.resolvePrintTarget("kodak_kodachrome_64", "scan_direct")
        assertEquals(FilmAssetStatus.INTERNAL, kodachromeScan.status)
        assertEquals("kodak_2383", kodachromeScan.nativePrintStock)
        val kodachromeColor = FilmPresetResolver.resolvePrintTarget("kodak_kodachrome_64", "kodak_portra_endura")
        assertEquals(FilmAssetStatus.UNAVAILABLE, kodachromeColor.status)
        assertTrue(kodachromeColor.reason!!.startsWith("PAPER_INCOMPATIBLE"))
        val unknownFilmPrint = FilmPresetResolver.resolvePrintTarget("definitely_not_a_film", "kodak_portra_endura")
        assertEquals(FilmAssetStatus.UNAVAILABLE, unknownFilmPrint.status)
        assertTrue(unknownFilmPrint.reason!!.startsWith("FILM_UNAVAILABLE_FOR_PRINT"))

        // 未知紙張：明示 UNAVAILABLE 原因，native 參數保留原 id 讓 native 回可診斷錯誤。
        val unknownPaper = FilmPresetResolver.resolvePrintTarget("kodak_portra_400", "nonexistent_paper_xyz")
        assertEquals(FilmAssetStatus.UNAVAILABLE, unknownPaper.status)
        assertTrue(unknownPaper.reason!!.startsWith("MISSING_PAPER_PROFILE"))
        assertEquals("nonexistent_paper_xyz", unknownPaper.nativePrintStock)
        val unknownRecipe = FilmRecipe(
            filmProfileId = "kodak_portra_400",
            paperProfileId = "nonexistent_paper_xyz"
        )
        assertEquals("nonexistent_paper_xyz",
            JSONObject(unknownRecipe.toSpektraLabParamsJson()).getString("print_stock"))

        // scan_direct 紙張的 native 映射依底片類別分開。
        assertEquals("kodak_2383",
            FilmPresetResolver.resolvePrintTarget("fujifilm_velvia_100", "scan_direct").nativePrintStock)
        assertEquals("ilford_multigrade_iv_rc",
            FilmPresetResolver.resolvePrintTarget("ilford_hp5_plus_400", "scan_direct").nativePrintStock)
        assertEquals("kodak_portra_endura",
            FilmPresetResolver.resolvePrintTarget("kodak_portra_400", "scan_direct").nativePrintStock)
    }

    @Test
    fun manifestKotlinAndDiskStayReconciledAfterPaperMove() {
        val root = manifest()
        val filmRows = root.getJSONArray("films")
        val paperRows = root.getJSONArray("papers")
        assertEquals(25, filmRows.length())
        assertEquals(10, paperRows.length())
        assertEquals(ProfileManifestCatalogue.auditedFilms.size, filmRows.length())
        assertEquals(ProfileManifestCatalogue.auditedPapers.size, paperRows.length())

        // manifest 的 films/papers 與 Kotlin 一致（id + loadStatus）。
        val jsonFilms = (0 until filmRows.length()).associate {
            val o = filmRows.getJSONObject(it)
            o.getString("profileId") to o.getString("loadStatus")
        }
        val kotlinFilms = ProfileManifestCatalogue.auditedFilms.associate {
            it.profileId to it.loadStatus
        }
        assertEquals(kotlinFilms, jsonFilms)
        val jsonPapers = (0 until paperRows.length()).associate {
            val o = paperRows.getJSONObject(it)
            o.getString("profileId") to o.getString("loadStatus")
        }
        val kotlinPapers = ProfileManifestCatalogue.auditedPapers.associate {
            it.profileId to it.loadStatus
        }
        assertEquals(kotlinPapers, jsonPapers)

        // 所有打包資產都可在 manifest 找到，且 hash 相符（不偽造 provenance）。
        val profileFiles = File(assetsDir(), "resources/profiles")
            .listFiles { f -> f.isFile && f.name.endsWith(".json") }!!
        val manifestById = (jsonFilms.keys + jsonPapers.keys).toSet()
        for (file in profileFiles) {
            val id = file.name.removeSuffix(".json")
            assertTrue("$id must be listed in manifest", id in manifestById)
        }
        assertFalse("scan_direct must stay internal only", assetFile("scan_direct").exists())
        assertTrue("scan_direct manifest row preserved",
            ProfileManifestCatalogue.paperEntry("scan_direct")?.contentHashSha256 == "INTERNAL_ENGINE_TARGET")
        assertFalse("FAST_ONLY has no native profile",
            FilmPresetResolver.resolveCanonical("warm_vintage").nativeProfileId != null)
        assertEquals(0, FilmPresetResolver.resolve("warm_vintage").let {
            if (it.preset != null && it.failureReason == null) 0 else 1
        })
        assertEquals(FilmApplyStatus.APPLIED,
            FilmMatrixMath.classify(FilmPresets.byId("kodak_portra_400")!!.matrix, 1.0f).status)
    }
}
