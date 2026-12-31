package com.spektrashoot.app.render

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * U03b（性能三參數）：striped / strip_rows / strip_budget_bytes 的 typed render policy
 * 與 native consumer 接線契約。
 */
class StripedExecutionPolicyTest {

    private val full = RenderCoordinator.RenderTier.SPECTRAL_FULL

    private fun source(relative: String): String {
        val candidates = listOf(relative, "../$relative", "../../$relative")
        return candidates.firstOrNull { File(it).isFile }?.let { File(it).readText() }
            ?: throw AssertionError("$relative not found from ${File(".").absolutePath}")
    }

    // ── 政策閘門 ───────────────────────────────────────────────────────────

    @Test
    fun offUntilParityEvidenceExists() {
        val exec = StripedExecutionPolicy.decide(
            tier = full, width = 4000, height = 3000,
            budgetBytes = 134_217_728L, parityVerified = false
        )
        assertFalse(exec.striped)
        assertEquals("parity_unverified", exec.reason)
        assertEquals(0, exec.stripRows)
        assertEquals(0L, exec.stripBudgetBytes)
    }

    @Test
    fun previewAndFastTiersAreNeverEligible() {
        for (tier in listOf(RenderCoordinator.RenderTier.FAST, RenderCoordinator.RenderTier.SPECTRAL_PREVIEW)) {
            val exec = StripedExecutionPolicy.decide(tier, 4000, 3000, 134_217_728L, parityVerified = true)
            assertFalse(exec.striped)
            assertEquals("tier_not_eligible", exec.reason)
        }
    }

    @Test
    fun invalidDimensionsNeverEnable() {
        assertEquals("invalid_dimensions", StripedExecutionPolicy.decide(full, 0, 3000, 134_217_728L, true).reason)
        assertEquals("invalid_dimensions", StripedExecutionPolicy.decide(full, 4000, -1, 134_217_728L, true).reason)
    }

    @Test
    fun zeroOrTinyBudgetNeverEnables() {
        assertEquals("budget_below_one_row", StripedExecutionPolicy.decide(full, 4000, 3000, 0L, true).reason)
        assertEquals("budget_below_one_row", StripedExecutionPolicy.decide(full, 4000, 3000, 1L, true).reason)
        assertEquals("budget_below_one_row", StripedExecutionPolicy.decide(full, 4000, 3000, 47_999L, true).reason)
    }

    @Test
    fun budgetThatFitsTheWholePlaneIsSingleStrip() {
        // 400x300: rowBytes=4800, 128MiB affords 27962 rows >= 300 -> whole plane.
        val exec = StripedExecutionPolicy.decide(full, 400, 300, 134_217_728L, true)
        assertFalse(exec.striped)
        assertEquals("single_strip", exec.reason)
    }

    @Test
    fun memoryBoundedBudgetEnablesStripedAndLeavesHeightToEngine() {
        // 4000x3000: rowBytes=48000, 128MiB / 48000 = 2796 rows < 3000.
        val exec = StripedExecutionPolicy.decide(full, 4000, 3000, 134_217_728L, true)
        assertTrue(exec.striped)
        assertEquals("memory_bounded", exec.reason)
        // params.hpp: count is policy, engine derives it from the budget.
        assertEquals(0, exec.stripRows)
        assertEquals(134_217_728L, exec.stripBudgetBytes)
        assertEquals(2796, StripedExecutionPolicy.stripRowsFor(4000, 3000, 134_217_728L))
    }

    @Test
    fun budgetIsClampedToNativeSchemaBound() {
        val exec = StripedExecutionPolicy.decide(full, 4000, 200_000, 100_000_000_000L, true)
        assertTrue(exec.striped)
        assertEquals(8_000_000_000L, exec.stripBudgetBytes)
    }

    @Test
    fun rowsFormulaMirrorsNativeChooseStripHeight() {
        assertEquals(48_000L, StripedExecutionPolicy.rowBytes(4000))
        assertEquals(0L, StripedExecutionPolicy.rowBytes(0))
        assertEquals(1, StripedExecutionPolicy.stripRowsFor(4000, 3000, 48_000L))
        assertEquals(100, StripedExecutionPolicy.stripRowsFor(4000, 3000, 48_000L * 100))
        assertEquals(1, StripedExecutionPolicy.stripRowsFor(4000, 3000, 48L))
        assertEquals(3000, StripedExecutionPolicy.stripRowsFor(4000, 3000, 0L))
        assertEquals(3000, StripedExecutionPolicy.stripRowsFor(4000, 3000, 48_000L * 5000))
        assertEquals(3000, StripedExecutionPolicy.stripRowsFor(0, 3000, 48_000L))
    }

    @Test
    fun deltaCarriesExactlyTheThreeLiveExecutionKeys() {
        val exec = StripedExecutionPolicy.decide(full, 4000, 3000, 134_217_728L, true)
        val json = JSONObject(exec.toDeltaJson())
        assertEquals(
            setOf("striped", "strip_rows", "strip_budget_bytes"),
            json.keys().asSequence().toSet()
        )
        assertTrue(json.getBoolean("striped"))
        assertEquals(0, json.getInt("strip_rows"))
        assertEquals(134_217_728L, json.getLong("strip_budget_bytes"))

        val off = JSONObject(StripedExecutionPolicy.OFF.toDeltaJson())
        assertFalse(off.getBoolean("striped"))
        assertEquals(0, off.getInt("strip_rows"))
        assertEquals(0L, off.getLong("strip_budget_bytes"))
    }

    @Test
    fun policyValuesStayWithinNativeSchemaRanges() {
        assertEquals(16384, StripedExecutionPolicy.MAX_STRIP_ROWS)
        assertEquals(8_000_000_000L, StripedExecutionPolicy.MAX_STRIP_BUDGET_BYTES)
        val exec = StripedExecutionPolicy.decide(full, 4000, 3000, 134_217_728L, true)
        assertTrue(exec.stripRows in 0..StripedExecutionPolicy.MAX_STRIP_ROWS)
        assertTrue(exec.stripBudgetBytes in 0L..StripedExecutionPolicy.MAX_STRIP_BUDGET_BYTES)
    }

    // ── 配方 JSON／指紋不受影響 ─────────────────────────────────────────────

    @Test
    fun recipeParamsJsonNeverCarriesStripedExecutionKeys() {
        val recipe = com.spektrashoot.app.model.FilmRecipe()
        val json = recipe.toSpektraLabParamsJson()
        assertFalse(json.contains("striped"))
        assertFalse(json.contains("strip_rows"))
        assertFalse(json.contains("strip_budget_bytes"))
        val before = recipe.filmFingerprint()
        StripedExecutionPolicy.decide(full, 4000, 3000, 134_217_728L, true)
        assertEquals(before, recipe.filmFingerprint())
    }

    // ── native consumer 接線 ────────────────────────────────────────────────

    @Test
    fun nativeConsumerReadsAllThreeExecutionKeys() {
        val engine = source("app/src/main/cpp/spektralab/pipeline/engine.cpp")
        assertTrue(engine.contains("if (session->params.settings.striped) {"))
        assertTrue(engine.contains("run_film_striped("))
        assertTrue(engine.contains("run_print_striped("))

        val pipeline = source("app/src/main/cpp/spektralab/pipeline/pipeline.cpp")
        assertTrue(pipeline.contains("requested_rows != 0"))
        assertTrue(pipeline.contains("const size_t row_bytes = size_t(plane_w) * 3 * sizeof(float);"))
        assertTrue(pipeline.contains("const size_t rows = budget_bytes / row_bytes;"))
        assertTrue(pipeline.contains("strip_plan(cur.h, cur.w)"))
        assertTrue(pipeline.contains("strip_plan(cmy.h, cmy.w)"))
        assertTrue(pipeline.contains("size_t(params_.settings.strip_budget_bytes)"))
        assertTrue(pipeline.contains("uint32_t(params_.settings.strip_rows)"))

        val params = source("app/src/main/cpp/spektralab/core/params.cpp")
        for (key in listOf("striped", "strip_rows", "strip_budget_bytes")) {
            assertTrue("params.cpp must declare $key", params.contains("\"$key\""))
        }
        val hpp = source("app/src/main/cpp/spektralab/core/params.hpp")
        assertTrue(hpp.contains("bool striped = false;"))
        assertTrue(hpp.contains("int strip_rows = 0;"))
        assertTrue(hpp.contains("int strip_budget_bytes = 0;"))
    }

    @Test
    fun stripedExecutionRidesTheProcessWideLiveDeltaNotTheRecipeJson() {
        val session = source("app/src/main/java/com/spektrashoot/app/render/SpectralSession.kt")
        assertTrue(session.contains("fun applyStripedExecution(execution: StripedExecutionPolicy.StripedExecution): Boolean"))
        assertTrue(session.contains("if (!execution.striped) return false"))
        assertTrue(session.contains("nativeSession.setParams(execution.toDeltaJson())"))
        assertTrue(session.contains("JniTransactionLock.withLock"))
    }

    @Test
    fun renderCoordinatorAppliesPolicyOnlyAfterFullExportRecipe() {
        val rc = source("app/src/main/java/com/spektrashoot/app/render/RenderCoordinator.kt")
        assertEquals(1, Regex("StripedExecutionPolicy\\.decide\\(").findAll(rc).count())
        assertEquals(1, Regex("applyStripedExecution\\(").findAll(rc).count())
        assertTrue(rc.contains("tier = RenderTier.SPECTRAL_FULL"))
        assertTrue(rc.contains("parityVerified = false"))
        val decideIdx = rc.indexOf("StripedExecutionPolicy.decide(")
        val applyIdx = rc.indexOf("applyStripedExecution(")
        assertTrue(decideIdx in 0 until applyIdx)
        val block = rc.substring(decideIdx, applyIdx + 60)
        assertTrue(block.contains("budgetBytes = MemoryBudgetController.effectiveCeilingBytes()"))
    }

    @Test
    fun cancellationGuardCoversTheStripedExecutorStagePasses() {
        val pipeline = source("app/src/main/cpp/spektralab/pipeline/pipeline.cpp")
        assertTrue(pipeline.contains("if (progress_ && progress_->cancelled)"))
        assertTrue(pipeline.contains("error = \"render cancelled\";"))
        assertTrue(pipeline.contains("run_stages_striped("))
    }
}
