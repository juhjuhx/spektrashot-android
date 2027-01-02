package com.spektrashoot.app.model

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * U01 — upstream parameter coverage matrix contract.
 *
 * The matrix is `docs/research/R5_UPSTREAM_COVERAGE.json` (schema
 * `spektrashot.r5-upstream-coverage/v1`), generated from the same pin
 * (main 0c54a65, vc59) by parsing `params.cpp` kFields + `params.hpp` defaults
 * and scanning app Kotlin/Java/XML for native key literals.
 *
 * These tests are the reader that keeps the matrix honest against the real
 * code: the 26 native keys the app sends must equal `toSpektraLabParamsJson()`,
 * the 39 persisted recipe keys must equal `toJsonString()`, and the
 * classification must stay complete and disjoint.
 */
class R5UpstreamCoverageTest {

    private fun repoRoot(): File {
        val candidates = listOf(File("."), File(".."), File("../.."), File("../../.."))
        return candidates.firstOrNull { File(it, "docs/research/R5_UPSTREAM_COVERAGE.json").isFile }
            ?: error("repo root not found from ${File(".").absolutePath}")
    }

    private fun coverage(): JSONObject =
        JSONObject(File(repoRoot(), "docs/research/R5_UPSTREAM_COVERAGE.json").readText())

    @Test
    fun coverageFileParsesAtTheSamePinWithExpectedDenominators() {
        val c = coverage()
        assertEquals("spektrashot.r5-upstream-coverage/v1", c.getString("schema"))
        assertEquals("U01", c.getString("task"))
        assertEquals("0c54a65c359c876a5aad035f26b29b292380c4ec", c.getString("baseline_main"))
        assertEquals(59, c.getInt("base_version_code"))

        val counts = c.getJSONObject("counts")
        assertEquals(99, counts.getInt("native_schema_rows"))
        assertEquals(26, counts.getInt("app_mapped_native_keys"))
        assertEquals(73, counts.getInt("native_only_keys"))
        assertEquals(40, counts.getInt("recipe_json_keys"))
        assertEquals(39, counts.getInt("recipe_dto_fields"))
        assertEquals(25, counts.getInt("recipe_ui_exposed"))
        assertEquals(14, counts.getInt("recipe_ui_hidden"))
        assertEquals(12, counts.getInt("film_stocks"))
        assertEquals(10, counts.getInt("papers"))
        assertEquals(34, counts.getInt("bundled_profiles"))
        assertFalse(counts.getBoolean("prior_175_121_reproducible"))

        // prior observations that did not reproduce must stay marked unverified, not silently deleted
        val recon = c.getJSONObject("prior_observation_reconciliation")
        val notes = recon.getJSONArray("notes")
        val joined = (0 until notes.length()).joinToString("\n") { notes.getString(it) }
        assertTrue(joined.contains("UNVERIFIED"))
    }

    @Test
    fun nativeSchemaRowsAreUniqueTypedAndClassified() {
        val rows = coverage().getJSONObject("native_schema").getJSONArray("rows")
        assertEquals(99, rows.length())

        val names = mutableListOf<String>()
        val types = mutableMapOf<String, Int>()
        val layers = mutableMapOf<String, Int>()
        val classes = mutableMapOf<String, Int>()
        var live = 0
        val validTypes = setOf("float", "bool", "str", "int")
        val validLayers = setOf("shoot", "print")

        for (i in 0 until rows.length()) {
            val r = rows.getJSONObject(i)
            val name = r.getString("name")
            names.add(name)
            val type = r.getString("type")
            assertTrue("bad type for $name: $type", type in validTypes)
            val layer = r.getString("layer")
            assertTrue("bad layer for $name: $layer", layer in validLayers)
            types[type] = (types[type] ?: 0) + 1
            layers[layer] = (layers[layer] ?: 0) + 1
            val cls = r.getString("classification")
            classes[cls] = (classes[cls] ?: 0) + 1
            if (r.getBoolean("live")) live++
            assertTrue("blank path for $name", r.getString("path").isNotBlank())
            if (r.isNull("range")) {
                // no range constraint
            } else {
                val range = r.getJSONArray("range")
                assertEquals("range for $name", 2, range.length())
                assertTrue("range lo<hi for $name", range.getDouble(0) < range.getDouble(1))
            }
            if (cls == "app_mapped") {
                val kind = r.getString("mapped_kind")
                assertTrue("mapped_kind missing for $name", kind.isNotBlank())
                if (kind != "app_mapped_constant") {
                    assertTrue("mapped_from missing for $name", r.getString("mapped_from").isNotBlank())
                }
                assertTrue("transform missing for $name", r.getString("transform").isNotBlank())
            } else {
                assertTrue("note missing for native-only $name", r.getString("note").isNotBlank())
            }
        }

        assertEquals("native key names must be unique", 99, names.toSet().size)
        assertEquals(mapOf("float" to 47, "bool" to 24, "str" to 21, "int" to 7), types)
        assertEquals(mapOf("shoot" to 68, "print" to 31), layers)
        assertEquals(8, live)
        assertEquals(
            mapOf(
                "app_mapped" to 26,
                "not_sent_app_side_equivalent_inferred" to 34,
                "not_sent_undocumented" to 39,
            ),
            classes,
        )
    }

    @Test
    fun appSentNativeKeysEqualCoverageMappingAndRecipeParamsOutput() {
        val c = coverage()
        val rows = c.getJSONObject("native_schema").getJSONArray("rows")
        val nativeNames = (0 until rows.length()).map { rows.getJSONObject(it).getString("name") }.toSet()

        val mapped = c.getJSONArray("app_mapped_native_keys")
        assertEquals(26, mapped.length())
        val mappedKeys = (0 until mapped.length()).map { mapped.getJSONObject(it).getString("native_key") }
        assertEquals("mapped keys must be unique", 26, mappedKeys.toSet().size)
        assertTrue("every mapped key must exist in native schema", mappedKeys.all { it in nativeNames })

        // real behaviour: FilmRecipe sends exactly these 26 native keys
        val sent = JSONObject(FilmRecipe().toSpektraLabParamsJson())
        val sentKeys = sent.keys().asSequence().toSet()
        assertEquals("toSpektraLabParamsJson key set must match coverage mapping", mappedKeys.toSet(), sentKeys)

        // classification must be disjoint and complete relative to the 99-row schema
        val mappedFromRows = (0 until rows.length())
            .map { rows.getJSONObject(it) }
            .filter { it.getString("classification") == "app_mapped" }
            .map { it.getString("name") }
            .toSet()
        assertEquals(mappedKeys.toSet(), mappedFromRows)

        // native-only keys must never be sent by the recipe params JSON
        val nativeOnly = (0 until rows.length())
            .map { rows.getJSONObject(it) }
            .filter { it.getString("classification") != "app_mapped" }
            .map { it.getString("name") }
            .toSet()
        assertEquals(73, nativeOnly.size)
        assertTrue("native-only key sent by app: " + nativeOnly.intersect(sentKeys), nativeOnly.intersect(sentKeys).isEmpty())
    }

    @Test
    fun recipeJsonKeysMatchToJsonStringAndRoundTripIsStable() {
        val c = coverage()
        val coverageKeys = c.getJSONArray("recipe_json_keys")
        val expected = (0 until coverageKeys.length()).map { coverageKeys.getJSONObject(it).getString("key") }
        assertEquals(40, expected.size)
        assertEquals("recipe_json_keys must be unique", 40, expected.toSet().size)
        // order/put_order is the declaration order of obj.put(...) in toJsonString source
        assertEquals((1..40).toList(), (0 until coverageKeys.length()).map { coverageKeys.getJSONObject(it).getInt("order") })

        val recipe = FilmRecipe()
        val json = recipe.toJsonString()
        // org.json JSONObject serializes in HashMap order, so persisted text order is not stable:
        // the contract is the 39-key set (see recipe_json_keys_serialization_note in the coverage JSON).
        val obj = JSONObject(json)
        val actual = obj.keys().asSequence().toSet()
        assertEquals("toJsonString key set must equal coverage recipe_json_keys", expected.toSet(), actual)
        assertTrue(
            "coverage must document that persisted key order is HashMap order, not declaration order",
            c.getString("recipe_json_keys_serialization_note").contains("HashMap"),
        )

        // round trip: parse → serialize → parse must be byte-stable
        val again = FilmRecipe.fromJsonString(json).toJsonString()
        assertEquals(json, again)

        // a non-default recipe also round-trips with values preserved
        val custom = FilmRecipe(
            recipeId = "recipe_u01",
            recipeName = "U01 Custom",
            filmProfileId = "fujifilm_velvia_100",
            paperProfileId = "kodak_2383",
            filmFormat = "6x7",
            filmFormatMm = 70f,
            filmExposureEV = 0.5f,
            pushPullStops = 1f,
            densityCurveGamma = 1.2f,
            printExposure = 1.1f,
            mFilterShift = 0.2f,
            yFilterShift = -0.1f,
            preflashExposure = 0.05f,
            grainActive = false,
            grainStrength = 0.3f,
            grainScale = 1.5f,
            halationActive = true,
            halationStrength = 0.7f,
            halationBoostEv = 1.0f,
            halationScatter = 0.4f,
            glareActive = false,
            glareStrength = 0.6f,
            dirCouplersActive = true,
            dirCouplersAmount = 1.3f,
            renderQuality = "preview",
            outputColorSpace = "ProPhoto RGB",
            filmEdge = true,
            dateImprint = true,
            dateFormat = "yyyy/MM/dd",
            borderStyle = "white",
            borderWidthPx = 12,
            frameNumberOverlay = true,
            iso = 800,
            shutterSpeed = "1/250",
            outputAspectRatio = "4:3",
            postPrintToneJson = "{\"version\":1}",
        )
        val customJson = custom.toJsonString()
        val back = FilmRecipe.fromJsonString(customJson)
        assertEquals(custom, back)
        assertEquals(customJson, back.toJsonString())
        assertEquals(custom.toSpektraLabParamsJson(), back.toSpektraLabParamsJson())
    }

    @Test
    fun legacyRecipeMigrationIsBackwardCompatible() {
        // old schema v1: only legacy "name" alias + unknown keys must not break parsing
        val legacy = JSONObject()
            .put("schemaVersion", 1)
            .put("name", "Old Recipe")
            .put("filmProfileId", "kodak_portra_400")
            .put("someFutureUnknownKey", 42)
        val recipe = FilmRecipe.fromJsonString(legacy.toString())
        assertEquals("Old Recipe", recipe.recipeName)
        // defaults filled in for missing fields (R9.1 / R9.2 compat)
        assertEquals("stock", recipe.outputAspectRatio)
        assertEquals("", recipe.postPrintToneJson)
        assertEquals(false, recipe.dirCouplersActive)
        // re-serialising upgrades to current schemaVersion with all keys present
        val upgraded = JSONObject(recipe.toJsonString())
        assertEquals(FilmRecipe.SCHEMA_VERSION, upgraded.getInt("schemaVersion"))
        assertEquals(40, upgraded.keys().asSequence().count())
    }

    @Test
    fun recipeCatalogueCountsMatchCoverageAndAssets() {
        val cat = coverage().getJSONObject("catalogue")
        val stocks = cat.getJSONObject("film_stocks_in_app_catalogue")
        val ids = stocks.getJSONArray("ids").let { a -> (0 until a.length()).map { a.getString(it) } }
        assertEquals(12, ids.size)
        // U01 baseline 12 檔保持原順序；G1 追加已對帳打包的 fujifilm_xtra_400，暗房選單與 FilmPresets 一致。
        val catalogueIds = FilmStockCatalogue.all.map { it.id }
        assertEquals(13, catalogueIds.size)
        assertEquals(ids, catalogueIds.take(12))
        assertEquals(listOf("fujifilm_xtra_400"), catalogueIds.drop(12))
        assertEquals(catalogueIds, FilmPresets.all.map { it.id })
        val papers = cat.getJSONObject("papers_in_app_catalogue")
        val paperIds = papers.getJSONArray("ids").let { a -> (0 until a.length()).map { a.getString(it) } }
        assertEquals(paperIds, PaperCatalogue.allPapers.map { it.id })
        assertEquals(10, paperIds.size)
        assertEquals(10, PaperCatalogue.allPapers.size)

        val profilesDir = File(repoRoot(), "app/src/main/assets/resources/profiles")
        assertTrue(profilesDir.isDirectory)
        val assets = profilesDir.listFiles { f -> f.isFile && f.name.endsWith(".json") }!!.map { it.name }.sorted()
        assertEquals(cat.getJSONObject("bundled_profile_assets").getInt("count"), assets.size)
        assertEquals(34, assets.size)
    }

    @Test
    fun lmcProfileSchemaIsDocumentOnlyWithNoUniversalMatrix() {
        val lmc = coverage().getJSONObject("lmc_profile_schema")
        assertEquals("spektrashot.lmc-profile/v0-draft", lmc.getString("schema"))
        assertEquals("DOCUMENT_ONLY_NOT_IMPLEMENTED", lmc.getString("status"))

        val fixture = lmc.getJSONObject("example_fixture")
        // no universal colour matrix may be shipped by a synthetic fixture
        assertTrue(fixture.getJSONObject("color_matrix").isNull("matrix3x3"))
        assertEquals("UNKNOWN", fixture.getJSONObject("calibration").getString("status"))
        assertEquals("UNKNOWN", fixture.getJSONObject("raw_provenance").getString("source"))
        // WB/CCM already-applied flags must exist as UNKNOWN (not assumed false)
        assertEquals("UNKNOWN", fixture.getJSONObject("white_balance").get("already_applied"))
        assertEquals("UNKNOWN", fixture.getJSONObject("color_matrix").get("already_applied"))
        // noise is off by default and requires calibration
        assertFalse(fixture.getJSONObject("noise").getBoolean("enabled_default"))
        assertTrue(fixture.getJSONObject("noise").getBoolean("needs_calibration"))

        val rules = lmc.getJSONArray("scope_rules").let { a -> (0 until a.length()).joinToString("\n") { a.getString(it) } }
        assertTrue(rules.contains("Never a universal"))
        assertTrue(rules.contains("double CCM") || rules.contains("no double CCM"))
        assertTrue(rules.contains("charts") || rules.contains("colour chart"))
    }

    @Test
    fun noisePolicyDefaultsOffAndKeepsFilmGrainInNegativeDomain() {
        val policy = coverage().getJSONObject("noise_policy")
        assertEquals("OFF", policy.getString("default"))
        val rules = policy.getJSONArray("rules").let { a -> (0 until a.length()).joinToString("\n") { a.getString(it) } }
        assertTrue(rules.contains("OFF by default"))
        assertTrue(rules.contains("negative development"))
        assertTrue(rules.contains("DEVICE_PENDING"))
        assertNotNull(policy.getString("status"))
    }

    @Test
    fun coverageDocsContainNoLocalAbsolutePaths() {
        val root = repoRoot()
        for (name in listOf("R5_UPSTREAM_COVERAGE.json", "R5_UPSTREAM_COVERAGE.md")) {
            val text = File(root, "docs/research/$name").readText()
            assertFalse("$name must not embed local absolute paths", text.contains("D:/") || text.contains("C:/") || text.contains("file://"))
        }
    }
}
