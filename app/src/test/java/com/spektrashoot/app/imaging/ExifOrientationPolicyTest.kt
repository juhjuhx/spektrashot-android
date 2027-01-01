package com.spektrashoot.app.imaging

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P1-1 — EXIF Orientation 正規化到 1..8。
 *
 * 釘住三件事：
 *  1. 缺 Orientation（`getAttributeInt` 回 0）、null、負數、9+ 全部收斂到 1，
 *     不回傳 0 —— 舊程式碼讓 0 落到 `else` 分支，語意上是「未知」卻被當成
 *     NORMAL 使用。
 *  2. 1..8 每一個方向都有對應的 [ExifOrientationPolicy.Transform]，且
 *     2/4/5/7 被標成鏡像。
 *  3. 轉正後的寬高交換（5..8）與旋轉角度可被呼叫端用來算預覽上限與診斷。
 */
class ExifOrientationPolicyTest {

    @Test
    fun normalizeKeepsEveryValidOrientation() {
        for (o in 1..8) {
            assertEquals("orientation $o 必須原樣保留", o, ExifOrientationPolicy.normalize(o))
        }
    }

    @Test
    fun normalizeCollapsesMissingAndIllegalValuesToOne() {
        assertEquals(ExifOrientationPolicy.NORMAL, ExifOrientationPolicy.normalize(null))
        assertEquals(ExifOrientationPolicy.NORMAL, ExifOrientationPolicy.normalize(0))
        assertEquals(ExifOrientationPolicy.NORMAL, ExifOrientationPolicy.normalize(-1))
        assertEquals(ExifOrientationPolicy.NORMAL, ExifOrientationPolicy.normalize(9))
        assertEquals(ExifOrientationPolicy.NORMAL, ExifOrientationPolicy.normalize(99))
        assertEquals(ExifOrientationPolicy.NORMAL, ExifOrientationPolicy.normalize(Int.MAX_VALUE))
        assertEquals(ExifOrientationPolicy.NORMAL, ExifOrientationPolicy.normalize(Int.MIN_VALUE))
    }

    @Test
    fun normalizeNeverReturnsZero() {
        for (raw in listOf(null, 0, -5, 9, 1000)) {
            assertTrue(
                "normalize($raw) 不得回 0（0 是未知，不是 NORMAL）",
                ExifOrientationPolicy.normalize(raw) != 0
            )
        }
    }

    @Test
    fun transformMatchesEveryOrientation() {
        assertEquals(ExifOrientationPolicy.Transform.NONE, ExifOrientationPolicy.transformOf(1))
        assertEquals(ExifOrientationPolicy.Transform.FLIP_HORIZONTAL, ExifOrientationPolicy.transformOf(2))
        assertEquals(ExifOrientationPolicy.Transform.ROTATE_180, ExifOrientationPolicy.transformOf(3))
        assertEquals(ExifOrientationPolicy.Transform.FLIP_VERTICAL, ExifOrientationPolicy.transformOf(4))
        assertEquals(ExifOrientationPolicy.Transform.TRANSPOSE, ExifOrientationPolicy.transformOf(5))
        assertEquals(ExifOrientationPolicy.Transform.ROTATE_90, ExifOrientationPolicy.transformOf(6))
        assertEquals(ExifOrientationPolicy.Transform.TRANSVERSE, ExifOrientationPolicy.transformOf(7))
        assertEquals(ExifOrientationPolicy.Transform.ROTATE_270, ExifOrientationPolicy.transformOf(8))
    }

    @Test
    fun transformOfMissingAndIllegalIsNone() {
        for (raw in listOf(null, 0, 9, -3)) {
            assertEquals(
                "raw=$raw 應視為正立",
                ExifOrientationPolicy.Transform.NONE,
                ExifOrientationPolicy.transformOf(raw)
            )
        }
    }

    @Test
    fun mirroredOrientationsAreExactlyTwoFourFiveSeven() {
        val mirrored = (1..8).filter { ExifOrientationPolicy.isMirrored(it) }
        assertEquals(listOf(2, 4, 5, 7), mirrored)
        assertFalse(ExifOrientationPolicy.isMirrored(1))
        assertFalse(ExifOrientationPolicy.isMirrored(3))
        assertFalse(ExifOrientationPolicy.isMirrored(6))
        assertFalse(ExifOrientationPolicy.isMirrored(8))
        assertFalse(ExifOrientationPolicy.isMirrored(null))
        assertFalse(ExifOrientationPolicy.isMirrored(0))
    }

    @Test
    fun rotationDegreesCoversAllEight() {
        assertEquals(0, ExifOrientationPolicy.rotationDegrees(1))
        assertEquals(0, ExifOrientationPolicy.rotationDegrees(2))
        assertEquals(180, ExifOrientationPolicy.rotationDegrees(3))
        assertEquals(180, ExifOrientationPolicy.rotationDegrees(4))
        assertEquals(90, ExifOrientationPolicy.rotationDegrees(5))
        assertEquals(90, ExifOrientationPolicy.rotationDegrees(6))
        assertEquals(270, ExifOrientationPolicy.rotationDegrees(7))
        assertEquals(270, ExifOrientationPolicy.rotationDegrees(8))
        assertEquals(0, ExifOrientationPolicy.rotationDegrees(0))
    }

    @Test
    fun swapsAxesIsExactlyFiveToEight() {
        val swapped = (1..8).filter { ExifOrientationPolicy.swapsAxes(it) }
        assertEquals(listOf(5, 6, 7, 8), swapped)
        assertFalse(ExifOrientationPolicy.swapsAxes(null))
        assertFalse(ExifOrientationPolicy.swapsAxes(0))
    }

    @Test
    fun describeNeverThrowsForAnyInput() {
        for (raw in listOf<Int?>(null, 0, -1, 1, 2, 3, 4, 5, 6, 7, 8, 9, 999)) {
            assertTrue(
                "describe($raw) 不得為空",
                ExifOrientationPolicy.describe(raw).isNotBlank()
            )
        }
    }
}
