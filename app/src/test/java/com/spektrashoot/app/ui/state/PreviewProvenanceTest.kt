package com.spektrashoot.app.ui.state

import com.spektrashoot.app.finish.PostPrintTone
import com.spektrashoot.app.model.FilmRecipe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * B02b review2 — tone provenance 的 JVM 真行為測試（非 grep）。
 *
 * 覆蓋 review 8211045380 的核心缺口：
 *  - native 基底（base digest 不含 tone）與最終 shareable preview（full digest 含 tone）分離；
 *  - tone 計算期間不得分享 base；
 *  - 只有同 generation / 同 base / 同請求 digest 的成功結果可以發布；
 *  - late callback、tone 失敗、換圖、retake/clear 都不會留下錯誤的 shareable 身份。
 */
class PreviewProvenanceTest {

    private fun tone(brightness: Float) = PostPrintTone(brightness = brightness)

    private fun resolveRendered(
        preview: PreviewIdentity?,
        photoId: String = "A",
        sourceKey: String = "src-A",
        digest: String,
    ): ShareSource = ShareSelectionPolicy.resolveShareSource(
        ref = null,
        hasUri = false,
        photoId = photoId,
        sourceKey = sourceKey,
        showOriginal = false,
        currentRecipeDigest = digest,
        preview = preview,
        hasOriginalFile = true,
    )

    @Test
    fun toneOnlyChangeAltersFullDigestButNotBaseDigest() {
        val base = FilmRecipe(filmProfileId = "kodak_portra_400", grainStrength = 0.8f)
        val r1 = base.copy(postPrintToneJson = tone(0.15f).toJsonString())
        val r2 = base.copy(postPrintToneJson = tone(-0.25f).toJsonString())

        assertEquals("tone-only r1 不得改變 base digest", baseRecipeDigest(base), baseRecipeDigest(r1))
        assertEquals("tone-only r2 不得改變 base digest", baseRecipeDigest(base), baseRecipeDigest(r2))
        assertNotEquals("tone-only r1 必須改變 full digest", canonicalRecipeDigest(base), canonicalRecipeDigest(r1))
        assertNotEquals("tone-only r1→r2 必須改變 full digest", canonicalRecipeDigest(r1), canonicalRecipeDigest(r2))
    }

    @Test
    fun nonToneChangeAltersBothBaseAndFullDigest() {
        val base = FilmRecipe(filmProfileId = "kodak_portra_400", grainStrength = 0.8f)
        val changed = base.copy(grainStrength = 0.45f)

        assertNotEquals(
            "非 tone 光學變更必須改變 base digest",
            baseRecipeDigest(base),
            baseRecipeDigest(changed),
        )
        assertNotEquals(
            "非 tone 光學變更必須改變 full digest",
            canonicalRecipeDigest(base),
            canonicalRecipeDigest(changed),
        )
    }

    @Test
    fun baseAloneIsNeverShareable() {
        val recipe = FilmRecipe(filmProfileId = "kodak_portra_400")
        val baseDigest = baseRecipeDigest(recipe)
        val fullDigest = canonicalRecipeDigest(recipe)
        val provenance = PreviewProvenance()

        provenance.onBase("A", "src-A", baseDigest, generation = 1)

        assertEquals(baseDigest, provenance.base?.baseRecipeDigest)
        assertNull("tone 尚未成功前 base 不得成為 shareable", provenance.shareable)
        assertEquals(
            "freeze 必須得到 None，不能分享未套 tone 的 base",
            ShareSource.None,
            resolveRendered(preview = provenance.shareable, digest = fullDigest),
        )
    }

    @Test
    fun toneRequestSynchronouslyRevokesPreviousShareable() {
        val recipe = FilmRecipe(filmProfileId = "kodak_portra_400")
        val baseDigest = baseRecipeDigest(recipe)
        val r1 = recipe.copy(postPrintToneJson = tone(0.1f).toJsonString())
        val r2 = recipe.copy(postPrintToneJson = tone(0.2f).toJsonString())
        val fullR1 = canonicalRecipeDigest(r1)
        val fullR2 = canonicalRecipeDigest(r2)
        val provenance = PreviewProvenance()

        provenance.onBase("A", "src-A", baseDigest, generation = 1)
        provenance.onToneRequested(2, fullR1, baseDigest, tone(0.1f))
        assertTrue(provenance.onToneSuccess(2, provenance.base, fullR1))
        assertNotNull(provenance.shareable)

        // 新 tone 請求一發出就必須同步撤銷舊 shareable；計算期間 freeze 只能是 None。
        provenance.onToneRequested(3, fullR2, baseDigest, tone(0.2f))
        assertNull("tone 請求開始時必須立即撤銷舊 shareable", provenance.shareable)
        assertEquals(
            "tone 計算期間不得分享舊 tone 或 base",
            ShareSource.None,
            resolveRendered(preview = provenance.shareable, digest = fullR2),
        )
    }

    @Test
    fun toneSuccessPublishesFullDigestIdentity() {
        val recipe = FilmRecipe(filmProfileId = "kodak_portra_400")
        val baseDigest = baseRecipeDigest(recipe)
        val toned = recipe.copy(postPrintToneJson = tone(0.35f).toJsonString())
        val fullDigest = canonicalRecipeDigest(toned)
        val provenance = PreviewProvenance()

        provenance.onBase("A", "src-A", baseDigest, generation = 1)
        provenance.onToneRequested(2, fullDigest, baseDigest, tone(0.35f))

        assertTrue("同 base / 同請求 / 同 generation 必須發布", provenance.onToneSuccess(2, provenance.base, fullDigest))
        assertEquals(
            "shareable identity 必須帶 full digest，不是 base digest",
            PreviewIdentity("A", "src-A", fullDigest),
            provenance.shareable,
        )
        assertEquals("base provenance 保持 base digest", baseDigest, provenance.base?.baseRecipeDigest)
        assertEquals(
            "發布後 freeze 走 PreviewBitmap",
            ShareSource.PreviewBitmap,
            resolveRendered(preview = provenance.shareable, digest = fullDigest),
        )
    }

    @Test
    fun toneSuccessRejectsMismatchedBaseOrRequestedDigest() {
        val recipe = FilmRecipe(filmProfileId = "kodak_portra_400")
        val baseDigest = baseRecipeDigest(recipe)
        val fullDigest = canonicalRecipeDigest(recipe.copy(postPrintToneJson = tone(0.3f).toJsonString()))
        val provenance = PreviewProvenance()

        provenance.onBase("A", "src-A", baseDigest, generation = 1)
        provenance.onToneRequested(2, fullDigest, baseDigest, tone(0.3f))

        assertFalse(
            "不同照片/base identity 的成功結果必須丟棄",
            provenance.onToneSuccess(2, BasePreviewIdentity("B", "src-A", baseDigest), fullDigest),
        )
        assertNull(provenance.shareable)

        assertFalse(
            "不同 base digest 的成功結果必須丟棄",
            provenance.onToneSuccess(2, BasePreviewIdentity("A", "src-A", "other-base"), fullDigest),
        )
        assertNull(provenance.shareable)

        assertFalse(
            "不是當前請求 full digest 的結果必須丟棄",
            provenance.onToneSuccess(2, provenance.base, "wrong-full-digest"),
        )
        assertNull(provenance.shareable)

        assertTrue(provenance.onToneSuccess(2, provenance.base, fullDigest))
        assertEquals(PreviewIdentity("A", "src-A", fullDigest), provenance.shareable)
    }

    @Test
    fun lateCallbackOfOldGenerationIsDiscardedAndCannotOverwriteNewResult() {
        val recipe = FilmRecipe(filmProfileId = "kodak_portra_400")
        val baseDigest = baseRecipeDigest(recipe)
        val fullR1 = canonicalRecipeDigest(recipe.copy(postPrintToneJson = tone(0.1f).toJsonString()))
        val fullR2 = canonicalRecipeDigest(recipe.copy(postPrintToneJson = tone(0.2f).toJsonString()))
        val provenance = PreviewProvenance()

        provenance.onBase("A", "src-A", baseDigest, generation = 1)
        provenance.onToneRequested(2, fullR1, baseDigest, tone(0.1f))
        provenance.onToneRequested(3, fullR2, baseDigest, tone(0.2f))

        assertFalse("舊 generation 的 callback 不得發布", provenance.onToneSuccess(2, provenance.base, fullR1))
        assertNull(provenance.shareable)

        assertTrue(provenance.onToneSuccess(3, provenance.base, fullR2))
        assertEquals(PreviewIdentity("A", "src-A", fullR2), provenance.shareable)

        assertFalse("已過期的舊 callback 不得覆蓋新結果", provenance.onToneSuccess(2, provenance.base, fullR1))
        assertEquals(
            "新結果必須保持 r2 full digest",
            PreviewIdentity("A", "src-A", fullR2),
            provenance.shareable,
        )
    }

    @Test
    fun toneFailurePublishesNothingAndLateSuccessIsRejected() {
        val recipe = FilmRecipe(filmProfileId = "kodak_portra_400")
        val baseDigest = baseRecipeDigest(recipe)
        val fullDigest = canonicalRecipeDigest(recipe.copy(postPrintToneJson = tone(0.4f).toJsonString()))
        val provenance = PreviewProvenance()

        provenance.onBase("A", "src-A", baseDigest, generation = 1)
        provenance.onToneRequested(2, fullDigest, baseDigest, tone(0.4f))

        assertTrue(provenance.onToneFailure(2))
        assertNull("tone 失敗不得把結果標成完成", provenance.shareable)
        assertNull("失敗後請求失效，不再接受同 generation callback", provenance.pendingTone)
        assertFalse(
            "失敗後晚到的成功 callback 必須被拒絕",
            provenance.onToneSuccess(2, provenance.base, fullDigest),
        )
        assertNull(provenance.shareable)
        assertEquals(
            "失敗後 freeze 必須 None",
            ShareSource.None,
            resolveRendered(preview = provenance.shareable, digest = fullDigest),
        )

        // 舊世代的失敗也不能清掉較新世代已發布的結果。
        val fullNext = canonicalRecipeDigest(recipe.copy(postPrintToneJson = tone(0.5f).toJsonString()))
        provenance.onToneRequested(3, fullNext, baseDigest, tone(0.5f))
        assertTrue(provenance.onToneSuccess(3, provenance.base, fullNext))
        assertFalse("舊世代的失敗 callback 必須忽略", provenance.onToneFailure(2))
        assertEquals(PreviewIdentity("A", "src-A", fullNext), provenance.shareable)
    }

    @Test
    fun rapidReversalPublishesOnlyLastSuccessfulTone() {
        val recipe = FilmRecipe(filmProfileId = "kodak_portra_400")
        val baseDigest = baseRecipeDigest(recipe)
        val tone1 = tone(0.1f)
        val tone2 = tone(-0.2f)
        val fullR1 = canonicalRecipeDigest(recipe.copy(postPrintToneJson = tone1.toJsonString()))
        val fullR2 = canonicalRecipeDigest(recipe.copy(postPrintToneJson = tone2.toJsonString()))
        val provenance = PreviewProvenance()

        provenance.onBase("A", "src-A", baseDigest, generation = 1)
        // r1 → r2 → r1 快速反轉：中間 gen 2 / gen 3 的結果都晚到，只有 gen 4 是最後請求。
        provenance.onToneRequested(2, fullR1, baseDigest, tone1)
        provenance.onToneRequested(3, fullR2, baseDigest, tone2)
        provenance.onToneRequested(4, fullR1, baseDigest, tone1)

        assertNull(provenance.shareable)
        assertFalse(provenance.onToneSuccess(2, provenance.base, fullR1))
        assertNull("反轉後不得先發布舊 r1", provenance.shareable)
        assertFalse(provenance.onToneSuccess(3, provenance.base, fullR2))
        assertNull("反轉後不得發布中間 r2", provenance.shareable)

        assertTrue(provenance.onToneSuccess(4, provenance.base, fullR1))
        assertEquals(
            "只發布最後一次成功結果（r1 full digest）",
            PreviewIdentity("A", "src-A", fullR1),
            provenance.shareable,
        )
    }

    @Test
    fun photoSwitchDiscardsToneFromPreviousBase() {
        val recipeA = FilmRecipe(filmProfileId = "kodak_portra_400", grainStrength = 0.8f)
        val recipeB = FilmRecipe(filmProfileId = "kodak_portra_400", grainStrength = 0.4f)
        val baseA = baseRecipeDigest(recipeA)
        val baseB = baseRecipeDigest(recipeB)
        val fullA = canonicalRecipeDigest(recipeA.copy(postPrintToneJson = tone(0.2f).toJsonString()))
        val fullB = canonicalRecipeDigest(recipeB.copy(postPrintToneJson = tone(0.2f).toJsonString()))
        val identityA = BasePreviewIdentity("A", "src-A", baseA)
        val identityB = BasePreviewIdentity("B", "src-B", baseB)
        val provenance = PreviewProvenance()

        provenance.onBase("A", "src-A", baseA, generation = 1)
        provenance.onToneRequested(2, fullA, baseA, tone(0.2f))
        provenance.onBase("B", "src-B", baseB, generation = 3)
        assertNull("換圖後立即撤銷舊 shareable", provenance.shareable)
        assertNull(provenance.pendingTone)
        provenance.onToneRequested(4, fullB, baseB, tone(0.2f))

        assertFalse(
            "A 的舊 tone callback 不得在 B 的世代發布",
            provenance.onToneSuccess(2, identityA, fullA),
        )
        assertFalse(
            "即使世代相同，舊 base identity 也不得發布",
            provenance.onToneSuccess(4, identityA, fullA),
        )
        assertNull(provenance.shareable)

        assertTrue(provenance.onToneSuccess(4, identityB, fullB))
        assertEquals(
            "B 的 tone 成功後只發布 B 的 full digest identity",
            PreviewIdentity("B", "src-B", fullB),
            provenance.shareable,
        )
    }

    @Test
    fun clearRemovesBaseAndShareableAndRejectsLateCallbacks() {
        val recipe = FilmRecipe(filmProfileId = "kodak_portra_400")
        val baseDigest = baseRecipeDigest(recipe)
        val fullDigest = canonicalRecipeDigest(recipe.copy(postPrintToneJson = tone(0.25f).toJsonString()))
        val provenance = PreviewProvenance()

        provenance.onBase("A", "src-A", baseDigest, generation = 1)
        provenance.onToneRequested(2, fullDigest, baseDigest, tone(0.25f))
        assertTrue(provenance.onToneSuccess(2, provenance.base, fullDigest))
        val staleBase = provenance.base
        assertNotNull(provenance.shareable)

        provenance.clear()
        assertNull("clear 必須移除 base provenance", provenance.base)
        assertNull("clear 必須移除 shareable", provenance.shareable)
        assertNull("clear 必須移除 pending tone", provenance.pendingTone)
        assertFalse(
            "clear 後晚到的 callback 不得重新發布",
            provenance.onToneSuccess(2, staleBase, fullDigest),
        )
        assertNull(provenance.shareable)

        // clear 後若沒有新的 base，即使有 tone request 也不可發布。
        provenance.onToneRequested(3, fullDigest, baseDigest, tone(0.25f))
        assertFalse(provenance.onToneSuccess(3, null, fullDigest))
        assertNull(provenance.shareable)
    }

    @Test
    fun revokeShareableKeepsBaseForNextToneRequest() {
        val recipe = FilmRecipe(filmProfileId = "kodak_portra_400")
        val baseDigest = baseRecipeDigest(recipe)
        val fullR1 = canonicalRecipeDigest(recipe.copy(postPrintToneJson = tone(0.1f).toJsonString()))
        val fullR2 = canonicalRecipeDigest(recipe.copy(postPrintToneJson = tone(0.3f).toJsonString()))
        val provenance = PreviewProvenance()

        provenance.onBase("A", "src-A", baseDigest, generation = 1)
        provenance.onToneRequested(2, fullR1, baseDigest, tone(0.1f))
        assertTrue(provenance.onToneSuccess(2, provenance.base, fullR1))

        provenance.revokeShareable()
        assertNull("tone 編輯當下必須同步撤銷 shareable", provenance.shareable)
        assertEquals("撤銷 shareable 不得丟掉 base provenance", baseDigest, provenance.base?.baseRecipeDigest)

        provenance.onToneRequested(3, fullR2, baseDigest, tone(0.3f))
        assertTrue(provenance.onToneSuccess(3, provenance.base, fullR2))
        assertEquals(PreviewIdentity("A", "src-A", fullR2), provenance.shareable)
    }

    @Test
    fun staleNativeBaseCannotPublishUnderNewRecipeFullDigest() {
        // A-B1: 非 tone 配方變更（reprocess 尚未完成）→ tone 編輯先到時，
        // 舊 base 即使套上 tone 且 full digest 相符，也不得發布成 shareable。
        val r1 = FilmRecipe(filmProfileId = "kodak_portra_400", grainStrength = 0.8f)
        val r2 = r1.copy(grainStrength = 0.4f)
        val oldBaseDigest = baseRecipeDigest(r1)
        val newBaseDigest = baseRecipeDigest(r2)
        val newFullDigest = canonicalRecipeDigest(r2.copy(postPrintToneJson = tone(0.2f).toJsonString()))
        val provenance = PreviewProvenance()

        provenance.onBase("A", "src-A", oldBaseDigest, generation = 1)
        provenance.onToneRequested(2, newFullDigest, newBaseDigest, tone(0.2f))

        assertFalse(
            "舊 base digest 不得以新配方的 full digest 發布",
            provenance.onToneSuccess(2, provenance.base, newFullDigest),
        )
        assertNull(provenance.shareable)
        assertEquals(
            ShareSource.None,
            resolveRendered(preview = provenance.shareable, digest = newFullDigest),
        )
    }

    @Test
    fun invalidateBaseDropsStaleBaseAndRejectsInFlightCallbacks() {
        val r1 = FilmRecipe(filmProfileId = "kodak_portra_400", grainStrength = 0.8f)
        val r2 = r1.copy(grainStrength = 0.4f)
        val oldBaseDigest = baseRecipeDigest(r1)
        val newBaseDigest = baseRecipeDigest(r2)
        val oldFull = canonicalRecipeDigest(r1.copy(postPrintToneJson = tone(0.1f).toJsonString()))
        val newFull = canonicalRecipeDigest(r2.copy(postPrintToneJson = tone(0.2f).toJsonString()))
        val provenance = PreviewProvenance()

        provenance.onBase("A", "src-A", oldBaseDigest, generation = 1)
        provenance.onToneRequested(2, oldFull, oldBaseDigest, tone(0.1f))

        // 非 tone 配方變更：立即丟掉舊 base / shareable / pending。
        provenance.invalidateBase()
        assertNull(provenance.base)
        assertNull(provenance.shareable)
        assertNull(provenance.pendingTone)

        assertFalse(
            "invalidateBase 後舊世代 callback 不得發布",
            provenance.onToneSuccess(2, BasePreviewIdentity("A", "src-A", oldBaseDigest), oldFull),
        )
        assertNull(provenance.shareable)

        // 新 base 到達前，即使發出 tone 請求也不可能發布。
        provenance.onToneRequested(3, newFull, newBaseDigest, tone(0.2f))
        assertFalse(
            provenance.onToneSuccess(3, BasePreviewIdentity("A", "src-A", oldBaseDigest), newFull),
        )
        assertNull(provenance.shareable)

        // 新 base 到達後，流程恢復正常。
        provenance.onBase("A", "src-A", newBaseDigest, generation = 4)
        provenance.onToneRequested(5, newFull, newBaseDigest, tone(0.2f))
        assertTrue(provenance.onToneSuccess(5, provenance.base, newFull))
        assertEquals(PreviewIdentity("A", "src-A", newFull), provenance.shareable)
    }
}
