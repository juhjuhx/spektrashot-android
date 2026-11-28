package com.spektrashoot.app.camera

import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToLong

/**
 * R9.8-C3-04c — 快門滑桿的刻度。
 *
 * ## 缺陷
 *
 * 原本滑桿把曝光時間**線性**映到 `exposureTimeRangeNs`（模擬器上是
 * 1,000ns 到 300,000,000ns）。於是：
 *
 * | 快門 | 軌道位置 |
 * |---|---|
 * | 1/8000 | 0.04% |
 * | 1/1000 | 0.33% |
 * | 1/250 | 1.33% |
 * | 1/60 | 5.56% |
 * | 1/30 | 11.1% |
 * | 1/3 | 100% |
 *
 * 也就是說，**手持拍攝會用到的整個範圍（1/8000～1/60，六格）擠在軌道最左邊
 * 的 5.5%**，剩下 94% 的行程只涵蓋 1/60 到 1/3 這兩格。使用者想在 1/125 和
 * 1/250 之間選一個，手指移動不到兩個像素。
 *
 * 相機不是這樣做快門的：曝光時間本來就是對數量（每一格 = 兩倍光量），
 * 所以刻度也該是對數。ISO 滑桿維持線性沒有問題 —— ISO 100→1600 的線性
 * 映射剛好符合攝影習慣，快門不是。
 *
 * ## 這個物件的邊界
 *
 * 只做位置 ↔ 奈米秒的換算，不碰 Android、不碰 UI。純算術所以能在 JVM 裡
 * 釘住每一格。實際的 `Slider` 仍然傳 Float，這裡負責讓那個 Float 有意義。
 *
 * ## 為什麼要對齊 1/3 格
 *
 * 對數映射解決了「範圍擠在一起」，但還留著一個小問題：軌道上每個像素都
 * 對應一個不同的奈米秒值，滑過去會得到 1/247、1/248 這種相機上不存在的
 * 快門。真實相機用 1/3 格刻度，所以這裡也量化到 1/3 格 —— 同時解決了
 * 「每個像素都是新值」的抖動。
 */
object ShutterSliderScale {

    /**
     * 一格（1 stop）的比值。曝光時間每格加倍。
     */
    const val STOPS_PER_OCTAVE = 1.0

    /**
     * 每一格切成幾份。1/3 格是相機的慣例（Canon/Nikon/Sony 都是）。
     */
    const val STEPS_PER_STOP = 3

    /**
     * 一個刻度的比值。1/3 格 = 2^(1/3) ≈ 1.2599。
     */
    val STEP_RATIO: Double = 2.0.pow(1.0 / STEPS_PER_STOP)

    /**
     * 一個範圍內共有幾個刻度（含頭尾）。
     *
     * 範圍太窄（例如 min == max）時回 1，呼叫端就不會拿到除不盡的東西。
     */
    fun stepCount(minNs: Long, maxNs: Long): Int {
        if (minNs <= 0L || maxNs <= minNs) return 1
        val raw = ln(maxNs.toDouble() / minNs.toDouble()) / ln(STEP_RATIO)
        return raw.roundToLong().toInt().coerceAtLeast(1) + 1
    }

    /**
     * 第 [step] 個刻度的曝光時間（奈秒），夾在範圍內。
     *
     * step 0 對應 minNs；step 越大曝光越長。超出範圍的 step 會被夾住而不是
     * 外插 —— 外插會生出硬體沒有的快門值。
     */
    fun exposureAtStep(minNs: Long, maxNs: Long, step: Int): Long {
        if (minNs <= 0L) return maxNs.coerceAtLeast(1L)
        if (maxNs <= minNs) return minNs
        val total = stepCount(minNs, maxNs) - 1
        val clamped = step.coerceIn(0, total)
        val value = minNs.toDouble() * STEP_RATIO.pow(clamped)
        return value.roundToLong().coerceIn(minNs, maxNs)
    }

    /**
     * 曝光時間最接近哪一個刻度。
     *
     * 用來把「使用者目前的請求值」放回滑桿位置上。值不在刻度上時取最近的，
     * 不是無條件進位 —— 那會讓 1/60 顯示成 1/50。
     */
    fun nearestStep(minNs: Long, maxNs: Long, exposureTimeNs: Long): Int {
        if (minNs <= 0L || maxNs <= minNs) return 0
        val total = stepCount(minNs, maxNs) - 1
        val clampedNs = exposureTimeNs.coerceIn(minNs, maxNs)
        val raw = ln(clampedNs.toDouble() / minNs.toDouble()) / ln(STEP_RATIO)
        return raw.roundToLong().toInt().coerceIn(0, total)
    }

    /**
     * 把滑桿位置（0f..1f）換成曝光時間。
     *
     * 位置是線性的、刻度是對數的，所以中間要過一次 step 索引。這樣滑桿
     * 每一格的行程對應的光量變化才一致 —— 這正是「線性奈米秒」做不到的事。
     */
    fun exposureAtPosition(minNs: Long, maxNs: Long, position: Float): Long {
        val total = stepCount(minNs, maxNs) - 1
        if (total <= 0) return minNs.coerceAtLeast(1L)
        val clamped = position.coerceIn(0f, 1f)
        val step = (clamped * total).roundToLong().toInt()
        return exposureAtStep(minNs, maxNs, step)
    }

    /**
     * 把曝光時間換回滑桿位置（0f..1f）。
     *
     * 這是 [exposureAtPosition] 的反函式，用來把目前的請求值放上滑桿。
     */
    fun positionOf(minNs: Long, maxNs: Long, exposureTimeNs: Long): Float {
        val total = stepCount(minNs, maxNs) - 1
        if (total <= 0) return 0f
        return nearestStep(minNs, maxNs, exposureTimeNs).toFloat() / total.toFloat()
    }

    /**
     * 從 [fromNs] 往 [stops] 格移動之後的曝光時間。
     *
     * 正數變慢（更亮），負數變快（更暗）。夾在範圍內。這是給「+/- 一格」
     * 按鈕用的，也讓測試能直接表達「往慢一格」而不必手算奈米秒。
     */
    fun shifted(minNs: Long, maxNs: Long, fromNs: Long, stops: Double): Long {
        val steps = (stops * STEPS_PER_STOP).roundToLong().toInt()
        val from = nearestStep(minNs, maxNs, fromNs)
        return exposureAtStep(minNs, maxNs, from + steps)
    }
}
