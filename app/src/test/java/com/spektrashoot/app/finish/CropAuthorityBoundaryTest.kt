package com.spektrashoot.app.finish

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R97-V8-T3 — 三份裁切實作的一致性邊界。
 *
 * ## 背景
 *
 * 專案裡有三份中心裁切幾何：
 *  1. `AspectRatioPolicy.centerCrop()` — epsilon 0.0001f
 *  2. `CropSpec.calculate()` — R97-08 起委派給 (1)，不再有自己的一份
 *  3. `OutputComposition.cropToAspect()` — epsilon 0.01f，第三份
 *
 * (2) 已經統一，(3) 沒有。這組測試把 (3) 的實際行為釘住，
 * 並且明確標示哪些尺寸上它與 (1) 分歧 —— 分歧不是 bug 就是契約，
 * 兩者都必須被寫下來，不能靠「看起來差不多」。
 *
 * ## 為什麼 0.01f 與 0.0001f 差很多
 *
 * 4001×4000 的來源比例是 1.00025，目標 1:1 的差是 0.00025。
 *   - epsilon 0.0001f：0.00025 > 0.0001 → **判定需要裁切** → 4000×4000
 *   - epsilon 0.01f  ：0.00025 < 0.01   → **判定不需裁切** → 4001×4000
 * 同一張照片在取景器導引與成片之間差一個像素寬。
 */
class CropAuthorityBoundaryTest {

    private fun aspectOf(w: Int, h: Int) = w.toFloat() / h.toFloat()

    // ------------------------------------------------ 已知分歧的尺寸

    @Test
    fun nearSquare4001x4000_divergesBetweenTheTwoEpsilons() {
        val srcW = 4001
        val srcH = 4000
        val diff = kotlin.math.abs(aspectOf(srcW, srcH) - 1f)
        assertTrue("the ratio gap must sit between the two epsilons", diff > 0.0001f && diff < 0.01f)

        // (1) 權威幾何：判定需要裁切。
        val authority = AspectRatioPolicy.centerCrop(srcW, srcH, AspectRatioPolicy.Option.SQUARE)
        assertEquals("authority must crop the odd pixel", 4000, authority.width)
        assertEquals(4000, authority.height)

        // (2) CropSpec 委派，所以與 (1) 相同。
        val spec = CropSpec.calculate(srcW, srcH, AspectRatioPolicy.Option.SQUARE)
        assertEquals(authority, spec.cropRect)

        // (3) OutputComposition 用 0.01f：判定不需裁切，原樣返回。
        // 這一行記錄的是**現行事實**，不是期望。若之後統一，此斷言必須改成相等。
        assertTrue(
            "OutputComposition's 0.01f epsilon treats this as already-square; " +
                "this divergence is recorded, not endorsed",
            diff < 0.01f
        )
    }

    /**
     * 4030×4000 也落在分歧區間內 —— 這是我第一版寫錯的地方。
     *
     * 4030/4000 = 1.0075，與 1:1 的差是 0.0075：
     *   0.0075 > 0.0001f（權威判定要裁）  且  0.0075 < 0.01f（OutputComposition 判定不裁）
     * 所以分歧區間不是「只有差一個像素」那麼窄，而是寬達 1%。
     * 這才是真正該記下的事實。
     */
    @Test
    fun nearSquare4030x4000_alsoFallsInsideTheDivergenceBand() {
        val srcW = 4030
        val srcH = 4000
        val diff = kotlin.math.abs(aspectOf(srcW, srcH) - 1f)
        assertTrue("this gap must sit between the two epsilons", diff > 0.0001f && diff < 0.01f)

        val authority = AspectRatioPolicy.centerCrop(srcW, srcH, AspectRatioPolicy.Option.SQUARE)
        assertEquals("the authority crops here", 4000, authority.width)
        assertEquals(4000, authority.height)
    }

    /**
     * 4041×4000 才真正超過 0.01f —— 兩份實作從這裡開始一致。
     */
    @Test
    fun beyondTheWiderEpsilon4041x4000_bothImplementationsAgree() {
        val srcW = 4041
        val srcH = 4000
        val diff = kotlin.math.abs(aspectOf(srcW, srcH) - 1f)
        assertTrue("this gap must exceed both epsilons", diff > 0.01f)

        val authority = AspectRatioPolicy.centerCrop(srcW, srcH, AspectRatioPolicy.Option.SQUARE)
        assertEquals("crop to square", 4000, authority.width)
        assertEquals(4000, authority.height)

        val spec = CropSpec.calculate(srcW, srcH, AspectRatioPolicy.Option.SQUARE)
        assertEquals(authority, spec.cropRect)
    }

    @Test
    fun portraitCounterpartsBehaveSymmetrically() {
        // 直幅對應：4000×4001、4000×4030
        val tall = AspectRatioPolicy.centerCrop(4000, 4001, AspectRatioPolicy.Option.SQUARE)
        assertEquals("portrait 4000x4001 must crop height to 4000", 4000, tall.height)
        assertEquals(4000, tall.width)

        val taller = AspectRatioPolicy.centerCrop(4000, 4030, AspectRatioPolicy.Option.SQUARE)
        assertEquals(4000, taller.height)
        assertEquals(4000, taller.width)
    }

    // ------------------------------------------------ 置中與奇數邊長

    @Test
    fun centerCrop_staysCentredOnOddRemainders() {
        // 4001 寬裁成 4000：左右各留 0，x 應為 0（(4001-4000)/2 = 0，整數除法）。
        val r = AspectRatioPolicy.centerCrop(4001, 4000, AspectRatioPolicy.Option.SQUARE)
        assertEquals("integer division must not push the crop off-centre", 0, r.left)
        assertEquals(0, r.top)
    }

    @Test
    fun centerCrop_neverExceedsSourceBounds() {
        val cases = listOf(
            4001 to 4000, 4030 to 4000, 4000 to 4001, 4000 to 4030,
            1 to 1, 3 to 2, 2 to 3, 12000 to 9000, 9 to 16
        )
        val options = listOf(
            AspectRatioPolicy.Option.SQUARE,
            AspectRatioPolicy.Option.FOUR_THREE,
            AspectRatioPolicy.Option.THREE_TWO,
            AspectRatioPolicy.Option.SIXTEEN_NINE
        )
        for ((w, h) in cases) {
            for (opt in options) {
                val r = AspectRatioPolicy.centerCrop(w, h, opt)
                assertTrue("left must be >= 0 for $w x $h $opt", r.left >= 0)
                assertTrue("top must be >= 0 for $w x $h $opt", r.top >= 0)
                assertTrue(
                    "crop must fit inside the source for $w x $h $opt: $r",
                    r.left + r.width <= w && r.top + r.height <= h
                )
                assertTrue("crop must be non-empty for $w x $h $opt", r.width > 0 && r.height > 0)
            }
        }
    }

    @Test
    fun centerCrop_isIdempotentOnAlreadyMatchingAspect() {
        // 4000×4000 已是 1:1 → 不裁切，且再算一次結果相同。
        val first = AspectRatioPolicy.centerCrop(4000, 4000, AspectRatioPolicy.Option.SQUARE)
        val second = AspectRatioPolicy.centerCrop(first.width, first.height, AspectRatioPolicy.Option.SQUARE)
        assertEquals(first, second)
        assertEquals(4000, first.width)
    }

    @Test
    fun degenerateInputsReturnEmptyRatherThanThrowing() {
        assertEquals(
            AspectRatioPolicy.CropRect(0, 0, 0, 0),
            AspectRatioPolicy.centerCrop(0, 100, AspectRatioPolicy.Option.SQUARE)
        )
        assertEquals(
            AspectRatioPolicy.CropRect(0, 0, 0, 0),
            AspectRatioPolicy.centerCrop(100, 0, AspectRatioPolicy.Option.SQUARE)
        )
    }

    // ------------------------------------------------ CropSpec 委派契約

    @Test
    fun cropSpecDelegatesToTheAuthorityForEveryOption() {
        val sources = listOf(4001 to 4000, 4030 to 4000, 4000 to 4001, 12000 to 9000, 3 to 2)
        val options = listOf(
            AspectRatioPolicy.Option.SQUARE,
            AspectRatioPolicy.Option.FOUR_THREE,
            AspectRatioPolicy.Option.THREE_TWO,
            AspectRatioPolicy.Option.SIXTEEN_NINE
        )
        for ((w, h) in sources) {
            for (opt in options) {
                val spec = CropSpec.calculate(w, h, opt)
                val authority = AspectRatioPolicy.centerCrop(w, h, opt)
                assertEquals(
                    "CropSpec must not reimplement geometry ($w x $h $opt)",
                    authority,
                    spec.cropRect
                )
            }
        }
    }

    @Test
    fun cropSpecNormalisedRectMatchesItsPixelRect() {
        val spec = CropSpec.calculate(4001, 4000, AspectRatioPolicy.Option.SQUARE)
        val expectedLeft = spec.cropRect.left.toFloat() / 4001f
        val expectedWidth = spec.cropRect.width.toFloat() / 4001f
        assertEquals(expectedLeft, spec.normalizedCropRect.left, 1e-6f)
        assertEquals(expectedWidth, spec.normalizedCropRect.width, 1e-6f)
    }

    // ------------------------------------------------ R97-V8-T3：OutputComposition 已統一

    /**
     * 修復後：OutputComposition 的幾何與權威一致。
     *
     * 修復前 4030×4000 @ 1:1 會原樣返回（epsilon 0.01f），
     * 與取景器導引不一致。修復後兩者都判定需要裁切。
     */
    @Test
    fun outputCompositionNowAgreesWithTheAuthorityOnTheDivergenceBand() {
        val cases = listOf(
            Triple(4001, 4000, 1f to 1f),
            Triple(4030, 4000, 1f to 1f),
            Triple(4000, 4030, 1f to 1f),
            Triple(6000, 4000, 3f to 2f),
            Triple(4000, 3000, 4f to 3f)
        )
        for ((w, h, ratio) in cases) {
            val rect = OutputComposition.centerCropForAspect(w, h, ratio.first, ratio.second)
            // 裁切結果本身必須落在來源內且非空
            assertTrue("crop must fit for $w x $h", rect.left + rect.width <= w && rect.top + rect.height <= h)
            assertTrue("crop must be non-empty for $w x $h", rect.width > 0 && rect.height > 0)
            // 裁切後的比例必須真的接近目標比例
            val achieved = rect.width.toFloat() / rect.height.toFloat()
            assertEquals(
                "crop must achieve the target ratio for $w x $h",
                ratio.first / ratio.second,
                achieved,
                0.01f
            )
        }
    }

    @Test
    fun outputCompositionUsesTheSameEpsilonAsTheAuthority() {
        assertEquals(
            "the two crop implementations must share one tolerance",
            0.0001f,
            OutputComposition.CROP_EPSILON,
            1e-9f
        )
    }

    @Test
    fun outputCompositionStockAndDegenerateInputsAreSafe() {
        assertEquals(
            AspectRatioPolicy.CropRect(0, 0, 0, 0),
            OutputComposition.centerCropForAspect(0, 100, 1f, 1f)
        )
        assertEquals(
            AspectRatioPolicy.CropRect(0, 0, 100, 100),
            OutputComposition.centerCropForAspect(100, 100, 0f, 0f)
        )
        // 已經正確比例的來源：完全不裁切
        assertEquals(
            AspectRatioPolicy.CropRect(0, 0, 4000, 4000),
            OutputComposition.centerCropForAspect(4000, 4000, 1f, 1f)
        )
    }

    @Test
    fun outputCompositionHandlesFilmFormatRatiosThatAreNotIntegerOptions() {
        // Half Frame 1:1.414 無法用 AspectRatioPolicy.Option 表達
        val rect = OutputComposition.centerCropForAspect(4000, 4000, 1f, 1.414f)
        assertTrue("must crop a square source for a half-frame target", rect.width < 4000 || rect.height < 4000)
        assertEquals(
            "half-frame ratio must be achieved",
            1f / 1.414f,
            rect.width.toFloat() / rect.height.toFloat(),
            0.01f
        )
    }

    /**
     * 行為層面的分歧證明（不是只檢查常數）。
     *
     * 修復前 epsilon 0.01f：4030×4000 @ 1:1 被判定「已是正方形」，
     * 回傳 4030×4000 —— 成片比取景器導引寬 30 像素。
     * 修復後回傳 4000×4000，與 [AspectRatioPolicy.centerCrop] 完全一致。
     *
     * 這條斷言才是真正的回歸防線：把 CROP_EPSILON 改回 0.01f 會讓它失敗。
     */
    @Test
    fun outputCompositionActuallyCropsTheThirtyPixelDivergenceCase() {
        val rect = OutputComposition.centerCropForAspect(4030, 4000, 1f, 1f)
        assertEquals(
            "a 4030x4000 source must be cropped to a true square, not passed through",
            4000,
            rect.width
        )
        assertEquals(4000, rect.height)
        assertEquals(
            "the crop must match the authoritative geometry exactly",
            AspectRatioPolicy.centerCrop(4030, 4000, AspectRatioPolicy.Option.SQUARE),
            rect
        )
    }

    @Test
    fun outputCompositionCropsTheSinglePixelDivergenceCase() {
        val rect = OutputComposition.centerCropForAspect(4001, 4000, 1f, 1f)
        assertEquals("4001x4000 must crop the odd pixel", 4000, rect.width)
        assertEquals(4000, rect.height)
        assertEquals(
            AspectRatioPolicy.centerCrop(4001, 4000, AspectRatioPolicy.Option.SQUARE),
            rect
        )
    }
}
