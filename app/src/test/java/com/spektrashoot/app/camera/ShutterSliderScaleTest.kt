package com.spektrashoot.app.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R9.8-C3-04c — 快門滑桿必須是對數刻度。
 *
 * ## 被測的缺陷
 *
 * 線性映射把 1/8000～1/60（六格，手持拍攝的全部實用範圍）壓在軌道最左邊
 * 5.5%，剩下 94% 只涵蓋 1/60～1/3。使用者選不到 1/125 還是 1/250。
 *
 * ## 這裡釘住的性質
 *
 * 1. **每一格佔的行程一樣** —— 這正是線性做不到的事。
 * 2. 往返換算穩定（位置 → 奈秒 → 位置 不漂移）。
 * 3. 刻度落在相機真的有的快門上（1/3 格），不是每個像素一個新值。
 * 4. 邊界不外插：極端位置仍夾在能力範圍內。
 */
class ShutterSliderScaleTest {

    // 模擬器回報的範圍；也是這個缺陷最明顯的場合。
    private val minNs = 1_000L
    private val maxNs = 300_000_000L

    // ── 1. 每一格佔的行程一樣 ────────────────────────────────────────

    @Test
    fun everyStopOccupiesTheSameTrackLength() {
        // 這是整個切片的核心斷言。線性映射下這條必然失敗：1/60 在 5.5%，
        // 1/30 在 11.1%，1/15 在 22.2% —— 每一格佔的長度都不一樣。
        //
        // 從範圍中段往兩邊各走六格，兩端都不會碰到夾限。刻意避開端點：
        // 夾限是產品的正確行為（見 shiftingPastTheEndsClamps），但它會讓
        // 「每格等長」在邊界上自然不成立，那不是缺陷。
        val total = ShutterSliderScale.stepCount(minNs, maxNs) - 1
        val midStep = total / 2
        val midNs = ShutterSliderScale.exposureAtStep(minNs, maxNs, midStep)

        val positions = (-6..6).map { stops ->
            ShutterSliderScale.positionOf(
                minNs, maxNs,
                ShutterSliderScale.shifted(minNs, maxNs, midNs, stops.toDouble())
            )
        }

        val deltas = positions.zipWithNext { a, b -> b - a }
        for ((i, d) in deltas.withIndex()) {
            assertTrue("第 $i 段行程必須是正的，實際=$d 全部=$deltas", d > 0.01f)
        }
        val spread = deltas.max() - deltas.min()
        assertTrue(
            "各段行程必須幾乎相等，實際差值=$spread（全部=$deltas，範圍 $minNs..$maxNs，共 $total 個 1/3 格）",
            spread < 0.005f
        )
    }

    @Test
    fun oneSecondIsNotNinetyFourPercentOfTheTrack() {
        // 直接針對缺陷本身：1/60 不該擠在最左邊。對數刻度下 1/60 大約落在
        // 行程中間附近（實際值取決於範圍）。
        val p = ShutterSliderScale.positionOf(minNs, maxNs, 16_666_667L)
        assertTrue(
            "1/60 秒必須落在軌道中段而不是貼在最左邊，實際=${p * 100}%",
            p > 0.25f
        )
    }

    @Test
    fun theLinearMappingWouldFailThisSameAssertion() {
        // 把缺陷寫成一個斷言，讓「為什麼要改成對數」有可執行的證據，
        // 而不是只在提交訊息裡講。
        val linear = (16_666_667f - minNs) / (maxNs - minNs)
        assertTrue(
            "線性映射下 1/60 確實只在 ${linear * 100}%，這就是要改的理由",
            linear < 0.10f
        )
    }

    // ── 2. 往返穩定 ─────────────────────────────────────────────────

    @Test
    fun positionRoundTripsThroughExposure() {
        // 位置 → 奈秒 → 位置 不該漂移。會漂移的滑桿每次重繪都會抖。
        for (i in 0..10) {
            val p = i / 10f
            val ns = ShutterSliderScale.exposureAtPosition(minNs, maxNs, p)
            val back = ShutterSliderScale.positionOf(minNs, maxNs, ns)
            assertEquals("位置 $p 往返後偏移過大（ns=$ns）", p, back, 0.02f)
        }
    }

    @Test
    fun exposureRoundTripsThroughPosition() {
        // 反方向也要穩定：給一個刻度上的值，換成位置再換回來必須是同一個值。
        for (step in 0 until ShutterSliderScale.stepCount(minNs, maxNs)) {
            val ns = ShutterSliderScale.exposureAtStep(minNs, maxNs, step)
            val p = ShutterSliderScale.positionOf(minNs, maxNs, ns)
            val back = ShutterSliderScale.exposureAtPosition(minNs, maxNs, p)
            assertEquals("step $step（$ns ns）往返後變成 $back", ns, back)
        }
    }

    // ── 3. 刻度是相機真的有的快門 ───────────────────────────────────

    @Test
    fun stepsAreOneThirdStopApart() {
        // 相鄰刻度的比值必須是 2^(1/3)，不是任意值。
        val a = ShutterSliderScale.exposureAtStep(minNs, maxNs, 3)
        val b = ShutterSliderScale.exposureAtStep(minNs, maxNs, 4)
        val ratio = b.toDouble() / a.toDouble()
        assertEquals(
            "相鄰刻度必須是 1/3 格（比值 ${ShutterSliderScale.STEP_RATIO}）",
            ShutterSliderScale.STEP_RATIO, ratio, 0.02
        )
    }

    @Test
    fun everyWholeStopDoublesTheExposure() {
        // 三格 = 一格 = 兩倍光量。這是攝影的定義，不是我們的選擇。
        //
        // 只檢查兩端都沒有被夾住的區間：範圍頂端的值會被夾到 maxNs，
        // 那時 b 不再是 a 的兩倍 —— 那是正確的夾限，不是映射錯了。
        val total = ShutterSliderScale.stepCount(minNs, maxNs) - 1
        var checked = 0
        for (step in 0..(total - 3)) {
            val a = ShutterSliderScale.exposureAtStep(minNs, maxNs, step)
            val b = ShutterSliderScale.exposureAtStep(minNs, maxNs, step + 3)
            if (b >= maxNs) continue  // 夾限了，這一段不適用
            val ratio = b.toDouble() / a.toDouble()
            assertEquals("step $step 到 ${step + 3} 必須剛好兩倍（a=$a b=$b）", 2.0, ratio, 0.03)
            checked++
        }
        assertTrue("必須真的檢查到足夠多的區間，實際只檢查了 $checked 段", checked >= 10)
    }

    @Test
    fun aValueOffTheScaleSnapsToTheNearestStepNotTheNext() {
        // 1/60 = 16,666,667ns 不一定剛好落在刻度上。取最近而不是無條件
        // 進位 —— 進位會讓 1/60 顯示成 1/50，那是不同的曝光。
        val nearest = ShutterSliderScale.nearestStep(minNs, maxNs, 16_666_667L)
        val onStep = ShutterSliderScale.exposureAtStep(minNs, maxNs, nearest)
        val nextUp = ShutterSliderScale.exposureAtStep(minNs, maxNs, nearest + 1)
        val nextDown = ShutterSliderScale.exposureAtStep(minNs, maxNs, nearest - 1)

        val dOn = kotlin.math.abs(onStep - 16_666_667L)
        val dUp = kotlin.math.abs(nextUp - 16_666_667L)
        val dDown = kotlin.math.abs(nextDown - 16_666_667L)
        assertTrue("最近的刻度必須比上一個更近（on=$onStep up=$nextUp）", dOn <= dUp)
        assertTrue("最近的刻度必須比下一個更近（on=$onStep down=$nextDown）", dOn <= dDown)
    }

    // ── 4. 邊界 ─────────────────────────────────────────────────────

    @Test
    fun extremePositionsStayInsideTheCapabilityRange() {
        // 外插會生出硬體沒有的快門值。兩端必須夾住。
        assertEquals(minNs, ShutterSliderScale.exposureAtPosition(minNs, maxNs, -5f))
        val top = ShutterSliderScale.exposureAtPosition(minNs, maxNs, 5f)
        assertTrue("上界不得超出能力範圍（實際=$top）", top <= maxNs)
        assertTrue("上界必須真的到達範圍頂端附近（實際=$top）", top >= maxNs / 2)
    }

    @Test
    fun aDegenerateRangeDoesNotDivideByZero() {
        // min == max 是真實可能的情況（固定快門的相機、或 HAL 回報單值）。
        assertEquals(1, ShutterSliderScale.stepCount(5_000L, 5_000L))
        assertEquals(5_000L, ShutterSliderScale.exposureAtStep(5_000L, 5_000L, 0))
        assertEquals(5_000L, ShutterSliderScale.exposureAtStep(5_000L, 5_000L, 99))
        assertEquals(0f, ShutterSliderScale.positionOf(5_000L, 5_000L, 5_000L))
    }

    @Test
    fun aNonPositiveMinimumIsRejectedRatherThanCrashing() {
        // ln(0) 是負無限。不能讓它變成 NaN 傳進滑桿。
        val value = ShutterSliderScale.exposureAtPosition(0L, 1_000_000L, 0.5f)
        assertTrue("min=0 時必須回一個正數，實際=$value", value > 0L)
        assertEquals(0, ShutterSliderScale.nearestStep(0L, 1_000_000L, 5_000L))
    }

    @Test
    fun stepCountIsBoundedForRealisticRanges() {
        // 300,000,000 / 1,000 = 18 格（約 55 個 1/3 格）。太少表示映射壞了，
        // 太多表示滑桿會抖到不能用。
        val count = ShutterSliderScale.stepCount(minNs, maxNs)
        assertTrue("刻度數必須在合理區間，實際=$count", count in 40..70)
    }

    // ── 5. shifted：給 +/- 按鈕用 ────────────────────────────────────

    @Test
    fun shiftingByOneStopDoublesTheExposure() {
        val from = 16_666_667L
        val slower = ShutterSliderScale.shifted(minNs, maxNs, from, stops = 1.0)
        val faster = ShutterSliderScale.shifted(minNs, maxNs, from, stops = -1.0)

        val slowerRatio = slower.toDouble() / from.toDouble()
        val fasterRatio = from.toDouble() / faster.toDouble()
        assertEquals("往慢一格必須約兩倍", 2.0, slowerRatio, 0.05)
        assertEquals("往快一格必須約一半", 2.0, fasterRatio, 0.05)
    }

    @Test
    fun shiftingPastTheEndsClamps() {
        val verySlow = ShutterSliderScale.shifted(minNs, maxNs, maxNs, stops = 10.0)
        val veryFast = ShutterSliderScale.shifted(minNs, maxNs, minNs, stops = -10.0)
        assertTrue("往慢超出上界必須夾住，實際=$verySlow", verySlow <= maxNs)
        assertTrue("往快超出下界必須夾住，實際=$veryFast", veryFast >= minNs)
    }

    // ── 6. 真實範圍的具體數字 ───────────────────────────────────────

    @Test
    fun theRealisticRangeCoversTheHandheldStopsUsefully() {
        // 1/8000 到 1/60 這六格，在對數刻度下必須佔掉可觀的行程，
        // 而不是線性的 5.5%。
        val fast = ShutterSliderScale.positionOf(minNs, maxNs, 125_000L)      // 1/8000
        val handheld = ShutterSliderScale.positionOf(minNs, maxNs, 16_666_667L) // 1/60
        val covered = handheld - fast
        assertTrue(
            "1/8000～1/60 必須佔掉至少 20% 的行程，實際=${covered * 100}%",
            covered > 0.20f
        )
    }

    @Test
    fun adjacentThirdStopsAreVisiblySeparated() {
        // 相鄰兩格在軌道上必須分得開，否則手指仍然選不到。
        // 一個 300dp 寬的滑桿上，1/3 格至少要有一格可見的距離。
        val total = ShutterSliderScale.stepCount(minNs, maxNs) - 1
        val stepFraction = 1f / total
        val pxOn300dp = stepFraction * 300f
        assertTrue(
            "1/3 格在 300dp 軌道上只有 ${pxOn300dp}dp，太窄",
            pxOn300dp >= 4f
        )
    }
}
