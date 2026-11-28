package com.spektrashoot.app

import com.spektrashoot.app.library.CaptureContextPolicy
import com.spektrashoot.app.library.FilmRollStatus
import com.spektrashoot.app.model.FilmRecipe
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * T-01 / F-21-06 — 完整凍結快門配方（生產呼叫鏈狀態傳遞測試）。
 *
 * 缺陷：`SpektraShotViewModel.captureWithFilmRollMode` 在 CameraX `onSuccess`
 * 之後仍讀 `val recipe = currentRecipe`；Context 只有 recipeSignature，
 * 無完整配方。使用者在快門到回呼間切換配方 / 改色調參數，DB 會寫到新配方。
 *
 * 這裡用 [ShutterCaptureChain] 建構一個**模擬真實呼叫鏈的可測接縫**：
 *   shutter onClick → beginShutterCapture（凍結完整 recipe JSON）→ [模擬
 *   CameraX 延遲回呼，期間 UI 改配方] → processCapturedFile(frozen) →
 *   Frame Commit（寫入 frozen.recipeSnapshotJson）。
 * 測試驗證的是「狀態沿鏈傳遞後寫入 DB 的內容」，不是只測 freeze() 回傳值。
 */
class ShutterRecipeFreezeChainTest {

    /** 模擬 production 呼叫鏈：持有 live recipe / mode，並記錄最後 Commit 的資料。 */
    private class ShutterCaptureChain {
        var liveRecipe: FilmRecipe = FilmRecipe(recipeName = "A", filmExposureEV = 0.0f)
        var liveMode = CaptureContextPolicy.Mode.FILM_ROLL
        var committedRecipeJson: String? = null
        var committedMode: CaptureContextPolicy.Mode? = null
        var committedPhotoId: String? = null

        /** shutter onClick：必須在這裡序列化完整配方（不可只用 shallow copy）。 */
        fun beginShutter(photoId: String): CaptureContextPolicy.Context =
            CaptureContextPolicy.freeze(
                mode = liveMode,
                rollId = "roll_A",
                photoId = photoId,
                recipeSignature = liveRecipe.recipeId,
                recipeSnapshotJson = liveRecipe.toJsonString(), // 完整不可變快照
                cameraId = "0", lensId = "0", capturedAtMs = 1_000L
            )

        /** CameraX onSuccess → processCapturedFile(frozen) → Frame Commit。
         *  刻意不讀 liveRecipe：寫入內容完全由 frozen 決定。 */
        fun onSuccessCapture(frozen: CaptureContextPolicy.Context) {
            committedMode = frozen.mode
            committedPhotoId = frozen.photoId
            committedRecipeJson = frozen.recipeSnapshotJson
        }

        /** 從 Commit 的 JSON 還原配方（模擬 DB 讀回 / 顯影使用）。 */
        fun committedRecipe(): FilmRecipe =
            FilmRecipe.fromJsonString(committedRecipeJson!!)
    }

    @Test
    fun `recipe A at shutter, UI switches to B before callback, DB still has A`() {
        val chain = ShutterCaptureChain()
        chain.liveRecipe = FilmRecipe(recipeId = "rA", recipeName = "A", filmExposureEV = 0.0f)
        val frozen = chain.beginShutter("capture_1_id")

        // CameraX 尚未回呼：UI 切換配方 B（含色調參數變動）。
        chain.liveRecipe = FilmRecipe(recipeId = "rB", recipeName = "B", filmExposureEV = 2.0f)
        chain.onSuccessCapture(frozen)

        val committed = chain.committedRecipe()
        assertEquals("frozen recipe id must survive the switch", "rA", committed.recipeId)
        assertEquals("A", committed.recipeName)
        assertEquals(0.0f, committed.filmExposureEV, 0.0001f)
        assertNotEquals("live recipe B must NOT be what was committed",
            chain.liveRecipe.recipeId, committed.recipeId)
    }

    @Test
    fun `modifying same recipe id tone params after shutter keeps old exposure JSON`() {
        val chain = ShutterCaptureChain()
        val base = FilmRecipe(recipeId = "same_id", recipeName = "Orig", grainStrength = 0.8f)
        chain.liveRecipe = base
        val frozen = chain.beginShutter("capture_2_id")
        // 同一 recipeId 的曝光/色調參數被 UI 修改（postPrintToneJson / grain）。
        chain.liveRecipe = base.copy(
            grainStrength = 0.1f,
            postPrintToneJson = "{\"brightness\":0.9}"
        )
        chain.onSuccessCapture(frozen)

        val committed = chain.committedRecipe()
        assertEquals("same_id", committed.recipeId)
        assertEquals("old exposure must keep original grain", 0.8f, committed.grainStrength, 0.0001f)
        assertEquals("old exposure must keep original tone", "", committed.postPrintToneJson)
        assertNotEquals(chain.liveRecipe.toJsonString(), chain.committedRecipeJson)
    }

    @Test
    fun `FilmRoll shutter then mode switch to SingleShot before callback still commits as FilmRoll`() {
        val chain = ShutterCaptureChain()
        chain.liveMode = CaptureContextPolicy.Mode.FILM_ROLL
        val frozen = chain.beginShutter("capture_3_id")
        chain.liveMode = CaptureContextPolicy.Mode.SINGLE_SHOT // 回呼前切換
        chain.onSuccessCapture(frozen)

        assertEquals(CaptureContextPolicy.Mode.FILM_ROLL, chain.committedMode)
        assertNotEquals(CaptureContextPolicy.Mode.SINGLE_SHOT, chain.committedMode)
    }

    @Test
    fun `two parallel captures each keep their own distinct recipe snapshot`() {
        val chain = ShutterCaptureChain()
        chain.liveRecipe = FilmRecipe(recipeId = "r1", recipeName = "R1", filmExposureEV = 0.5f)
        val c1 = chain.beginShutter("capture_a_id")
        chain.liveRecipe = FilmRecipe(recipeId = "r2", recipeName = "R2", filmExposureEV = -1.5f)
        val c2 = chain.beginShutter("capture_b_id")

        assertNotEquals("快照必須各自獨立", c1.recipeSnapshotJson, c2.recipeSnapshotJson)
        assertNotEquals(c1.photoId, c2.photoId)
        // 兩張各自 Commit，不互相污染。
        chain.onSuccessCapture(c1)
        val firstJson = chain.committedRecipeJson!!
        chain.onSuccessCapture(c2)
        val secondJson = chain.committedRecipeJson!!
        assertEquals("r1", FilmRecipe.fromJsonString(firstJson).recipeId)
        assertEquals("r2", FilmRecipe.fromJsonString(secondJson).recipeId)
        assertEquals(0.5f, FilmRecipe.fromJsonString(firstJson).filmExposureEV, 0.0001f)
        assertEquals(-1.5f, FilmRecipe.fromJsonString(secondJson).filmExposureEV, 0.0001f)
    }

    @Test
    fun `freeze stores a full JSON snapshot not just a signature`() {
        val recipe = FilmRecipe(
            recipeId = "rx", recipeName = "Full", filmExposureEV = 1.25f,
            postPrintToneJson = "{\"b\":0.4}", outputAspectRatio = "1:1"
        )
        val ctx = CaptureContextPolicy.freeze(
            mode = CaptureContextPolicy.Mode.FILM_ROLL, rollId = "A",
            photoId = "p", recipeSignature = recipe.recipeId,
            recipeSnapshotJson = recipe.toJsonString(),
            cameraId = "0", lensId = "0", capturedAtMs = 5L
        )
        assertEquals(recipe.recipeId, ctx.recipeSignature)
        val restored = FilmRecipe.fromJsonString(ctx.recipeSnapshotJson)
        assertEquals(1.25f, restored.filmExposureEV, 0.0001f)
        assertEquals("{\"b\":0.4}", restored.postPrintToneJson)
        assertEquals("1:1", restored.outputAspectRatio)
        // JSON 是不可變 String：後續改 live recipe 不會改到 ctx。
        val modified = recipe.copy(filmExposureEV = 9.0f)
        assertNotEquals(modified.toJsonString(), ctx.recipeSnapshotJson)
    }

    @Test
    fun `recipe snapshot JSON is immutable string - deep values survive live mutations`() {
        val chain = ShutterCaptureChain()
        chain.liveRecipe = FilmRecipe(recipeId = "deep", halationStrength = 1.0f)
        val frozen = chain.beginShutter("capture_deep_id")
        val snapshotBefore = frozen.recipeSnapshotJson
        chain.liveRecipe = chain.liveRecipe.copy(halationStrength = 8.0f)
        chain.onSuccessCapture(frozen)
        assertEquals(snapshotBefore, chain.committedRecipeJson)
        assertEquals(1.0f, chain.committedRecipe().halationStrength, 0.0001f)
        assertTrue(JSONObject(chain.committedRecipeJson!!).has("halationStrength"))
    }

    @Test
    fun `commitDecision still uses frozen roll and mode`() {
        val ctx = CaptureContextPolicy.freeze(
            mode = CaptureContextPolicy.Mode.FILM_ROLL, rollId = "A",
            photoId = "p", recipeSignature = "r",
            recipeSnapshotJson = FilmRecipe(recipeId = "r").toJsonString(),
            cameraId = "0", lensId = "0", capturedAtMs = 1L
        )
        val d = CaptureContextPolicy.commitDecision(ctx, mapOf(
            "A" to CaptureContextPolicy.RollState("A", FilmRollStatus.EXPOSING, 5)
        ))
        assertTrue(d.allowed)
        assertEquals("A", d.rollId)
    }
}
