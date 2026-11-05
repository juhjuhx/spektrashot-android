package com.spektrashoot.app

import com.spektrashoot.app.finish.AspectRatioPolicy
import org.junit.Assert.*
import org.junit.Test

/**
 * R9.1 / 實際畫幅切換（TDD）。
 *
 * 誠實不變式：
 *  - CameraX setTargetAspectRatio 只支援 4:3 / 16:9；3:2、1:1 必須走輸出裁切，
 *    不得假裝感測器直接輸出該比例。
 *  - 輸出裁切是可重現的中心 Rect（相同輸入必得相同輸出），不是「文字控制」。
 *  - 輸出比例與「底片物理片幅」(filmFormatMm→FilmFormatPreset) 是兩件事。
 */
class AspectRatioPolicyTest {

    @Test fun `all four ratios plus stock are selectable`() {
        val ids = AspectRatioPolicy.Option.values().map { it.id }
        assertEquals(listOf("stock", "4:3", "3:2", "1:1", "16:9"), ids)
    }

    @Test fun `unknown id falls back to stock`() {
        assertEquals(AspectRatioPolicy.Option.STOCK, AspectRatioPolicy.fromId("nonsense"))
        assertEquals(AspectRatioPolicy.Option.STOCK, AspectRatioPolicy.fromId(null))
    }

    @Test fun `known ids resolve exactly`() {
        assertEquals(AspectRatioPolicy.Option.THREE_TWO, AspectRatioPolicy.fromId("3:2"))
        assertEquals(AspectRatioPolicy.Option.SIXTEEN_NINE, AspectRatioPolicy.fromId("16:9"))
    }

    @Test fun `cameraX native aspect only 4_3 and 16_9`() {
        assertEquals(0, AspectRatioPolicy.cameraXAspectRatio(AspectRatioPolicy.Option.FOUR_THREE))
        assertEquals(1, AspectRatioPolicy.cameraXAspectRatio(AspectRatioPolicy.Option.SIXTEEN_NINE))
        assertNull(AspectRatioPolicy.cameraXAspectRatio(AspectRatioPolicy.Option.THREE_TWO))
        assertNull(AspectRatioPolicy.cameraXAspectRatio(AspectRatioPolicy.Option.SQUARE))
        assertNull(AspectRatioPolicy.cameraXAspectRatio(AspectRatioPolicy.Option.STOCK))
    }

    @Test fun `3_2 and 1_1 require an output crop`() {
        assertTrue(AspectRatioPolicy.needsOutputCrop(AspectRatioPolicy.Option.THREE_TWO))
        assertTrue(AspectRatioPolicy.needsOutputCrop(AspectRatioPolicy.Option.SQUARE))
        assertFalse(AspectRatioPolicy.needsOutputCrop(AspectRatioPolicy.Option.STOCK))
    }

    @Test fun `centerCrop is reproducible and has the requested ratio`() {
        val a = AspectRatioPolicy.centerCrop(4032, 3024, AspectRatioPolicy.Option.SQUARE)
        val b = AspectRatioPolicy.centerCrop(4032, 3024, AspectRatioPolicy.Option.SQUARE)
        assertEquals(a, b)
        assertEquals(3024, a.width)
        assertEquals(3024, a.height)
        // 水平置中
        assertEquals(504, a.left)
        assertEquals(0, a.top)
    }

    @Test fun `centerCrop 4_3 source to wider 3_2 trims top and bottom only`() {
        // 4032x3024 (4:3) → 3:2 目標：以高度算寬 = 3024*3/2 = 4536 > 4032，
        // 因此改以寬度算高 = 4032*2/3 = 2688，裁上下（目標更寬）。
        val r = AspectRatioPolicy.centerCrop(4032, 3024, AspectRatioPolicy.Option.THREE_TWO)
        assertEquals(4032, r.width)
        assertEquals(2688, r.height)
        assertEquals(0, r.left)
        assertEquals((3024 - 2688) / 2, r.top)
    }

    @Test fun `centerCrop never exceeds source bounds`() {
        for (o in AspectRatioPolicy.Option.values()) {
            val r = AspectRatioPolicy.centerCrop(640, 480, o)
            assertTrue("${o.id}: left>=0", r.left >= 0)
            assertTrue("${o.id}: top>=0", r.top >= 0)
            assertTrue("${o.id}: right<=w", r.left + r.width <= 640)
            assertTrue("${o.id}: bottom<=h", r.top + r.height <= 480)
            assertTrue("${o.id}: w>0", r.width > 0)
            assertTrue("${o.id}: h>0", r.height > 0)
        }
    }

    @Test fun `stock crop returns the full source rect`() {
        val r = AspectRatioPolicy.centerCrop(4000, 3000, AspectRatioPolicy.Option.STOCK)
        assertEquals(AspectRatioPolicy.CropRect(0, 0, 4000, 3000), r)
    }

    @Test fun `invalid source dimensions are safe`() {
        val r = AspectRatioPolicy.centerCrop(0, 0, AspectRatioPolicy.Option.SQUARE)
        assertEquals(AspectRatioPolicy.CropRect(0, 0, 0, 0), r)
    }

    @Test fun `explicit ratio overrides film-format preset but stays a separate concept`() {
        // 6x6 底片（filmFormatMm→MEDIUM_66）與使用者選的 16:9 輸出比例互不覆寫；
        // 政策只負責「輸出構圖」，不碰 filmFormatMm。
        assertEquals("16:9", AspectRatioPolicy.fromId("16:9").id)
        assertNotEquals("stock", AspectRatioPolicy.fromId("16:9").id)
    }

    @Test fun `ratio value is width over height`() {
        assertEquals(4f / 3f, AspectRatioPolicy.ratio(AspectRatioPolicy.Option.FOUR_THREE)!!, 1e-5f)
        assertEquals(1f, AspectRatioPolicy.ratio(AspectRatioPolicy.Option.SQUARE)!!, 1e-5f)
        assertNull(AspectRatioPolicy.ratio(AspectRatioPolicy.Option.STOCK))
    }
}
