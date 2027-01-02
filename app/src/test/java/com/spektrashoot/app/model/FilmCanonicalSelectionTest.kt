package com.spektrashoot.app.model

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

            // 矩陣/ISO 等價（不是只靠名稱）。
            val legacyPreset = legacyPresetEvidence(legacy)
            val canonicalPreset = FilmPresets.byId(canonical)!!
            assertTrue(legacyPreset.matrix.contentEquals(canonicalPreset.matrix))
            assertEquals(legacyPreset.iso, canonicalPreset.iso)
        }
        assertFalse("fuji_velvia_50 must not be aliased", aliases.containsKey("fuji_velvia_50"))
    }

    private fun legacyPresetEvidence(legacyId: String): FilmPreset = when (legacyId) {
        "fuji_c200" -> FilmPreset("fuji_c200", "Fuji C200", matrix = floatArrayOf(
            1.02f, -0.01f, 0.03f, 0.02f, 1.03f, -0.02f, 0.01f, -0.01f, 1.02f
        ), strength = 0.88f, iso = 200)
        "fuji_superia_xtra_400" -> FilmPreset("fuji_superia_xtra_400", "Superia 400", matrix = floatArrayOf(
            1.03f, -0.01f, 0.02f, 0.01f, 1.02f, -0.02f, 0.02f, -0.01f, 1.01f
        ), strength = 0.9f, iso = 400)
        "fuji_provia_100f" -> FilmPreset("fuji_provia_100f", "Provia 100F", matrix = floatArrayOf(
            1.04f, 0.01f, -0.01f, -0.01f, 1.05f, 0.01f, -0.01f, 0.01f, 1.03f
        ), strength = 0.9f, iso = 100)
        "ilford_hp5_plus" -> FilmPreset("ilford_hp5_plus", "HP5+ B&W", matrix = floatArrayOf(
            0.30f, 0.59f, 0.11f, 0.30f, 0.59f, 0.11f, 0.30f, 0.59f, 0.11f
        ), strength = 1.0f, iso = 400)
        "kodak_trix_400" -> FilmPreset("kodak_trix_400", "Tri-X 400 B&W", matrix = floatArrayOf(
            0.25f, 0.65f, 0.10f, 0.25f, 0.65f, 0.10f, 0.25f, 0.65f, 0.10f
        ), strength = 1.0f, iso = 400)
        else -> error("unexpected legacy $legacyId")
    }

    @Test
    fun differentIsoAndPushStocksAreNeverMerged() {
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
            assertEquals(FilmAssetStatus.VERIFIED, asPaper.status)
            assertEquals(paperId, asPaper.nativePrintStock)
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
        assertFalse("supplemental stock must not change R5 12-stock catalogue", "fujifilm_xtra_400" in FilmStockCatalogue.all.map { it.id })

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

        val frameRecipe = FilmRecipe.fromJsonString(frozenJson)
        assertEquals("ilford_hp5_plus_400", frameRecipe.filmProfileId)

        // 事後在暗房改選另一卷：凍結 snapshot 字串與已拍 frame 配方都不得被改寫。
        val plan = FilmPresetResolver.planStockSelection(
            requestedId = "kodak_portra_400",
            currentRecipe = FilmRecipe.defaultFor(FilmStockCatalogue.byId("kodak_portra_400")!!),
            activeEngine = EngineType.SPECTRAL
        )
        assertTrue(plan.accepted)
        assertEquals("kodak_portra_400", plan.recipe.filmProfileId)

        val frameAgain = FilmRecipe.fromJsonString(frozenJson)
        assertEquals(frameRecipe, frameAgain)
        assertEquals("ilford_hp5_plus_400", frameAgain.filmProfileId)
        assertEquals("ilford_hp5_plus_400",
            JSONObject(frameAgain.toSpektraLabParamsJson()).getString("film_stock"))
        assertEquals("kodak_portra_400",
            JSONObject(plan.recipe.toSpektraLabParamsJson()).getString("film_stock"))
        assertNotEquals(frameRecipe.filmProfileId, plan.recipe.filmProfileId)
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
        // 舊版已存 last_stock_id / 舊配方先在載入時 canonical 化。
        assertEquals("fujifilm_c200", FilmPresetResolver.canonicalRecipeFilmId("fuji_c200"))
        val stock = FilmStockCatalogue.byId(FilmPresetResolver.canonicalRecipeFilmId("fuji_c200"))
        assertNotNull(stock)
        assertEquals("fujifilm_c200", stock!!.id)

        val selected = FilmPresetResolver.planStockSelection(
            requestedId = "fuji_c200",
            currentRecipe = FilmRecipe.defaultFor(stock),
            activeEngine = EngineType.SPECTRAL
        )
        assertTrue(selected.accepted)
        val current = selected.recipe
        assertEquals("fujifilm_c200", current.filmProfileId)
        assertEquals("fujifilm_crystal_archive_typeii", current.paperProfileId)

        // 重啟：序列化 -> 反序列化 -> 同一 ID。
        val restarted = FilmRecipe.fromJsonString(current.toJsonString())
        assertEquals("fujifilm_c200", restarted.filmProfileId)
        assertEquals("fujifilm_crystal_archive_typeii", restarted.paperProfileId)

        // 單張匯出與整卷重沖都讀同一 canonical ID。
        val singleParams = JSONObject(restarted.toSpektraLabParamsJson())
        assertEquals("fujifilm_c200", singleParams.getString("film_stock"))
        val frozenRollSnapshot = restarted.toJsonString()
        val rollFrames = (1..4).map { FilmRecipe.fromJsonString(frozenRollSnapshot) }
        for (frame in rollFrames) {
            val params = JSONObject(frame.toSpektraLabParamsJson())
            assertEquals("fujifilm_c200", params.getString("film_stock"))
            assertEquals(singleParams.getString("film_stock"), params.getString("film_stock"))
            assertEquals(singleParams.getString("print_stock"), params.getString("print_stock"))
            assertEquals(restarted.filmFingerprint(), frame.filmFingerprint())
        }
        assertEquals(selected.resolution.canonicalId, restarted.filmProfileId)

        // 舊 JSON round-trip 不會把已拍 frame 改成預設卷。
        val legacyFrozen = JSONObject().put("filmProfileId", "kodak_trix_400").toString()
        assertEquals("kodak_tri_x_400", FilmRecipe.fromJsonString(legacyFrozen).filmProfileId)
        assertEquals(legacyFrozen, JSONObject(legacyFrozen).put("filmProfileId", "kodak_trix_400").toString())
    }

    @Test
    fun stockEnginePrintTargetMatrixIsExplicitAndComplete() {
        val stocks = FilmStockCatalogue.verifiedStocks
        assertEquals(13, stocks.size)
        assertEquals(12, FilmStockCatalogue.all.size)
        val expectedCategoryCounts = mapOf(
            FilmCategory.COLOR_NEGATIVE to 7,
            FilmCategory.BW_NEGATIVE to 3,
            FilmCategory.COLOR_REVERSAL to 3,
        )
        assertEquals(expectedCategoryCounts, stocks.groupingBy { it.category }.eachCount())

        var matrixCells = 0
        for (stock in stocks) {
            val resolution = FilmPresetResolver.resolveCanonical(stock.id)
            assertEquals(FilmAssetStatus.VERIFIED, resolution.status)
            assertEquals(stock.id, resolution.nativeProfileId)

            for (engine in listOf(EngineType.FAST, EngineType.SPECTRAL)) {
                // 每個 stock × engine 都必須明確：VERIFIED 支援兩者；FAST_ONLY 只支援 FAST。
                assertTrue("${stock.id} FAST", resolution.supportsFast)
                assertTrue("${stock.id} FULL", resolution.supportsFull)
                assertTrue(engine == EngineType.FAST || resolution.supportsFull)
                assertTrue(engine == EngineType.SPECTRAL || resolution.supportsFast)

                for (paper in PaperCatalogue.allPapers) {
                    val print = FilmPresetResolver.resolvePrintTarget(stock.id, paper.id)
                    matrixCells++
                    if (paper.id == FilmStockCatalogue.INTERNAL_SCAN_DIRECT) {
                        assertEquals("${stock.id} scan_direct is internal", FilmAssetStatus.INTERNAL, print.status)
                        assertTrue(print.isInternalTarget)
                        assertNotEquals("scan_direct", print.nativePrintStock)
                        assertTrue("${stock.id} native paper must exist",
                            print.nativePrintStock in FilmStockCatalogue.BUNDLED_VERIFIED_PAPER_IDS)
                        assertTrue(assetFile(print.nativePrintStock).isFile)
                    } else {
                        assertEquals("${stock.id} x ${paper.id} must be file-backed", FilmAssetStatus.VERIFIED, print.status)
                        assertEquals(paper.id, print.nativePrintStock)
                        assertTrue(paper.id in FilmStockCatalogue.BUNDLED_VERIFIED_PAPER_IDS)
                        assertTrue(assetFile(paper.id).isFile)
                        assertEquals(paper.id, print.logicalPaperId)
                    }
                    // 每個 cell 都有明確能力/狀態，不會把缺表假裝成功。
                    assertTrue(
                        print.status == FilmAssetStatus.VERIFIED || print.status == FilmAssetStatus.INTERNAL
                    )
                }

                val recipe = FilmRecipe.defaultFor(stock)
                val params = JSONObject(recipe.toSpektraLabParamsJson())
                assertEquals(stock.id, params.getString("film_stock"))
                val nativePaper = params.getString("print_stock")
                assertNotEquals("scan_direct", nativePaper)
                assertTrue("${stock.id} default print_stock $nativePaper must be loadable",
                    nativePaper in FilmStockCatalogue.BUNDLED_VERIFIED_PAPER_IDS)
                assertEquals(stock.category == FilmCategory.COLOR_REVERSAL, params.getBoolean("scan_film"))
                assertTrue("${stock.id} must document supported papers", stock.supportedPapers.isNotEmpty())
            }
        }
        assertEquals(13 * 2 * PaperCatalogue.allPapers.size, matrixCells)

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
