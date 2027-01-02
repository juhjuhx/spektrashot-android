package com.spektrashoot.app

import com.spektrashoot.app.finish.PostPrintTone
import com.spektrashoot.app.finish.PostPrintTonePolicy
import com.spektrashoot.app.model.FilmRecipe
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R9 Unified Integration / INT-03 — selective port of Luna PR #12 Master/R/G/B curves
 * INTO the mainline `finish/PostPrintTone.kt` contract.
 *
 * Invariants (m08000 §7):
 *  - old tone JSON without channel arrays loads neutral RGB (recipe back-compat, no SCHEMA bump);
 *  - R/G/B curves are independent (red-only affects only R channel);
 *  - Preview and Export share the SAME pure `PostPrintTonePolicy.applyToPixels` (no 2nd renderer);
 *  - tone-only change never changes `imagingFingerprint()` / `filmFingerprint()`;
 *  - schemaVersion stays 6 (tone lives inside opaque `postPrintToneJson`).
 *
 * These tests MUST fail (RED) until `PostPrintTone` gains the 3 channel lists and
 * `PostPrintTonePolicy` applies per-channel LUTs.
 */
class PostPrintToneRgbCurveTest {

    /** 中性灰 + 一個偏紅像素，方便驗證通道獨立性。 */
    private fun argb(a: Int, r: Int, g: Int, b: Int): Int =
        (a shl 24) or (r shl 16) or (g shl 8) or b

    private fun channel(px: Int, shift: Int): Int = (px shr shift) and 0xff

    @Test
    fun `neutral tone has three identity channel curves`() {
        val t = PostPrintTone()
        assertTrue("中性色調必須含 3 條空（identity）通道曲線", t.redCurvePoints.isEmpty())
        assertTrue(t.greenCurvePoints.isEmpty())
        assertTrue(t.blueCurvePoints.isEmpty())
        assertTrue(PostPrintTonePolicy.isNeutral(t))
    }

    @Test
    fun `old tone json without rgb arrays loads neutral channels`() {
        // 模擬 R9.2 舊配方只有 11 個 slider 參數 + curvePoints(Master)。
        val legacy = """{"exposure":0.0,"brightness":0.2,"contrast":0.0,"highlights":0.0,"shadows":0.0,"whites":0.0,"blacks":0.0,"saturation":0.0,"vibrance":0.0,"temperature":0.0,"tint":0.0,"curvePoints":[0.0,0.2,0.5,0.8,1.0]}"""
        val t = PostPrintTone.fromJsonString(legacy)
        assertTrue("舊 JSON 不得憑空產生 R 曲線", t.redCurvePoints.isEmpty())
        assertTrue(t.greenCurvePoints.isEmpty())
        assertTrue(t.blueCurvePoints.isEmpty())
        assertEquals(0.2f, t.brightness, 1e-4f)
        assertEquals(5, t.curvePoints.size)
        assertFalse("有 Master 曲線時不應視為完全中性", PostPrintTonePolicy.isNeutral(t))
    }

    @Test
    fun `rgb curves survive tone json round trip`() {
        val t = PostPrintTone(
            redCurvePoints = listOf(0f, 0.4f, 0.9f, 1f),
            greenCurvePoints = listOf(0f, 0.1f, 0.5f, 1f),
            blueCurvePoints = listOf(0.1f, 0.3f, 0.7f, 0.95f)
        )
        val restored = PostPrintTone.fromJsonString(t.toJsonString())
        assertEquals(t.redCurvePoints, restored.redCurvePoints)
        assertEquals(t.greenCurvePoints, restored.greenCurvePoints)
        assertEquals(t.blueCurvePoints, restored.blueCurvePoints)
        assertEquals(t.curvePoints, restored.curvePoints)
    }

    @Test
    fun `rgb curves survive full recipe round trip`() {
        val tone = PostPrintTone(
            redCurvePoints = listOf(0f, 0.35f, 0.8f, 1f),
            blueCurvePoints = listOf(0.05f, 0.25f, 0.75f, 1f)
        )
        val recipe = FilmRecipe(recipeName = "RGB").copy(postPrintToneJson = tone.toJsonString())
        val restored = FilmRecipe.fromJsonString(recipe.toJsonString())
        val t = PostPrintTone.fromJsonString(restored.postPrintToneJson)
        assertEquals(listOf(0f, 0.35f, 0.8f, 1f), t.redCurvePoints)
        assertEquals(listOf(0.05f, 0.25f, 0.75f, 1f), t.blueCurvePoints)
        assertEquals("SCHEMA_VERSION 應因 vc91 filmStrength 欄位提升，不得因 tone 欄位改變", 7, FilmRecipe.SCHEMA_VERSION)
    }

    @Test
    fun `red only curve changes only the red channel`() {
        val src = intArrayOf(argb(255, 100, 120, 140), argb(255, 200, 60, 30))
        // 強烈 red boost：把中暗部紅通道拉高。
        val t = PostPrintTone(redCurvePoints = listOf(0f, 0.5f, 1f, 1f))
        val out = PostPrintTonePolicy.applyToPixels(src, t)

        assertNotEquals("紅通道必須被 red curve 改變", channel(src[0], 16), channel(out[0], 16))
        assertEquals("綠通道不得被 red-only curve 改變", channel(src[0], 8), channel(out[0], 8))
        assertEquals("藍通道不得被 red-only curve 改變", channel(src[0], 0), channel(out[0], 0))
        assertEquals("alpha 保留", channel(src[0], 24), channel(out[0], 24))
        // 第二顆像素（紅=200 已接近亮部）變化應較小，但仍只動 R。
        assertEquals(channel(src[1], 8), channel(out[1], 8))
        assertEquals(channel(src[1], 0), channel(out[1], 0))
    }

    @Test
    fun `master curve still applies to all three channels`() {
        val src = intArrayOf(argb(255, 60, 60, 60))
        val t = PostPrintTone(curvePoints = listOf(0f, 0.5f, 1f, 1f))
        val out = PostPrintTonePolicy.applyToPixels(src, t)
        val r = channel(out[0], 16)
        val g = channel(out[0], 8)
        val b = channel(out[0], 0)
        assertEquals("Master 曲線對 R/G/B 等量作用", r, g)
        assertEquals(r, b)
        assertNotEquals("Master 曲線確實改變亮度", channel(src[0], 16), r)
    }

    @Test
    fun `master plus per channel curves compose deterministically`() {
        val src = intArrayOf(argb(255, 80, 110, 160))
        val master = listOf(0f, 0.3f, 0.7f, 1f)
        val tone = PostPrintTone(
            curvePoints = master,
            redCurvePoints = listOf(0f, 0.6f, 1f, 1f),
            greenCurvePoints = listOf(0f, 0.2f, 0.6f, 1f)
        )
        val a = PostPrintTonePolicy.applyToPixels(src, tone)
        val b = PostPrintTonePolicy.applyToPixels(src, tone)
        assertArrayEquals("同一組參數輸出必須可重現（Preview == Export）", a, b)
        // 與只有 Master 相比，R 被額外推高、G 被壓低、B 不變。
        val masterOnly = PostPrintTonePolicy.applyToPixels(src, PostPrintTone(curvePoints = master))
        assertTrue("紅通道應較 Master-only 更亮", channel(a[0], 16) >= channel(masterOnly[0], 16))
        assertTrue("綠通道應較 Master-only 更暗或相等", channel(a[0], 8) <= channel(masterOnly[0], 8))
        assertEquals("藍通道無 blue curve 時與 Master-only 相同", channel(masterOnly[0], 0), channel(a[0], 0))
    }

    @Test
    fun `applyToArgb matches applyToPixels for rgb curves`() {
        val px = argb(255, 90, 130, 170)
        val t = PostPrintTone(
            redCurvePoints = listOf(0f, 0.7f, 1f, 1f),
            blueCurvePoints = listOf(0f, 0.1f, 0.4f, 1f)
        )
        assertEquals(
            PostPrintTonePolicy.applyToPixels(intArrayOf(px), t)[0],
            PostPrintTonePolicy.applyToArgb(px, t)
        )
    }

    @Test
    fun `channel curves do not change imaging or film fingerprint`() {
        val base = FilmRecipe(recipeName = "Fingerprint")
        val withCurves = base.copy(
            postPrintToneJson = PostPrintTone(
                redCurvePoints = listOf(0f, 0.9f, 1f, 1f),
                blueCurvePoints = listOf(0f, 0.1f, 0.5f, 1f)
            ).toJsonString()
        )
        assertEquals(
            "RGB 曲線屬於顯示域，不得使 Native 快取失效",
            base.imagingFingerprint(), withCurves.imagingFingerprint()
        )
        assertEquals(
            "RGB 曲線不得使負片 Session 失效",
            base.filmFingerprint(), withCurves.filmFingerprint()
        )
    }

    @Test
    fun `clampTone makes all four curves monotonic`() {
        val t = PostPrintTone(
            curvePoints = listOf(0.9f, 0.1f, 0.5f),
            redCurvePoints = listOf(0.8f, -0.2f, 1.5f),
            greenCurvePoints = listOf(0.3f, 0.1f, 0.7f),
            blueCurvePoints = listOf(1f, 0f, 0f)
        )
        val c = PostPrintTonePolicy.clampTone(t)
        listOf(c.curvePoints, c.redCurvePoints, c.greenCurvePoints, c.blueCurvePoints).forEach { pts ->
            assertTrue("每條曲線單調不減", pts.zipWithNext().all { (a, b) -> b >= a - 1e-4f })
            assertTrue("控制點需落在 0..1", pts.all { it in 0f..1f })
        }
    }
}
