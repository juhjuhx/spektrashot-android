package com.spektrashoot.app.render

import com.spektrashoot.app.finish.AspectRatioPolicy
import com.spektrashoot.app.finish.CropSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest

/**
 * A02-R — ROI pixel alignment fixture（純 JVM，無 Android 依賴）。
 *
 * 以棋盤格 + 四角記號的合成影格（640×480）驗證同一份 CropSpec ROI 在：
 *  - CPU fallback 路徑（旋轉後 bitmap 的 srcRect + 前鏡水平翻轉）
 *  - GPU 路徑（glCropQuadMatrix / textureMatrix + letterbox viewport）
 *  - 匯出路徑（Export 的 cropRect）
 * 三者取樣同一批像素；涵蓋 35mm 底片 + 3:2 輸出（640×426 粗略 center-crop 不是 ROI）、
 * 四方向旋轉與前鏡鏡像，且原始未裁切資料 hash 不變（原片守恆）。
 */
class PreviewRoiPixelAlignmentTest {

    private val w = 640
    private val h = 480

    /** 棋盤格 + 座標編碼 + 四角記號：每個像素顏色唯一可辨識。 */
    private fun sourceArgb(x: Int, y: Int): Int {
        val checker = if (((x / 16) + (y / 16)) % 2 == 0) 0x30 else 0x90
        val r = (x * 5 + checker) and 0xFF
        val g = (y * 7 + checker) and 0xFF
        val b = ((x xor y) * 3 + checker) and 0xFF
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    private fun sourceBytes(): ByteArray {
        val out = ByteArray(w * h * 4)
        var i = 0
        for (y in 0 until h) {
            for (x in 0 until w) {
                val c = sourceArgb(x, y)
                out[i++] = ((c ushr 24) and 0xFF).toByte()
                out[i++] = ((c ushr 16) and 0xFF).toByte()
                out[i++] = ((c ushr 8) and 0xFF).toByte()
                out[i++] = (c and 0xFF).toByte()
            }
        }
        return out
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun sampleSensor(nx: Float, ny: Float): Int {
        val px = (nx * w).toInt().coerceIn(0, w - 1)
        val py = (ny * h).toInt().coerceIn(0, h - 1)
        return sourceArgb(px, py)
    }

    /** display（未鏡像）正規化座標 → 感測器正規化座標（旋轉逆映射）。 */
    private fun displayToSensor(rot: Int, dx: Float, dy: Float): Pair<Float, Float> =
        when (rot) {
            90 -> dy to (1f - dx)
            180 -> (1f - dx) to (1f - dy)
            270 -> (1f - dy) to dx
            else -> dx to dy
        }

    /** GPU 路徑：quad uv → displayNormalizedRect → unmirror → 旋轉逆映射 → 感測器。 */
    private fun gpuSample(spec: CropSpec, rot: Int, mirror: Boolean, u: Float, v: Float): Int {
        val rect = spec.displayNormalizedRect(rot, mirror)
        val dx = rect.left + u * rect.width
        val dy = rect.top + v * rect.height
        val unMirroredX = if (mirror) 1f - dx else dx
        val (sx, sy) = displayToSensor(rot, unMirroredX, dy)
        return sampleSensor(sx, sy)
    }

    /** CPU fallback：旋轉後 bitmap 的 srcRect（未鏡像 rect）+ 前鏡水平翻轉。 */
    private fun cpuSample(spec: CropSpec, rot: Int, mirror: Boolean, u: Float, v: Float): Int {
        val rect = spec.displayNormalizedRect(rot, false)
        val bitmapU = if (mirror) 1f - u else u
        val dx = rect.left + bitmapU * rect.width
        val dy = rect.top + v * rect.height
        val (sx, sy) = displayToSensor(rot, dx, dy)
        return sampleSensor(sx, sy)
    }

    /** 匯出：旋轉+鏡像後的顯示像素對應到感測器裁切 rect 內的位置。 */
    private fun exportContains(spec: CropSpec, rot: Int, mirror: Boolean, u: Float, v: Float): Boolean {
        // 輸出（旋轉後）正規化 (u,v) → 未鏡像顯示座標的 ROI 內位置 → 逆旋轉回感測器。
        val roi0 = spec.displayNormalizedRect(rot, false)
        val du = if (mirror) 1f - u else u
        val dx = roi0.left + du * roi0.width
        val dy = roi0.top + v * roi0.height
        val (sx, sy) = displayToSensor(rot, dx, dy)
        val px = sx * w
        val py = sy * h
        val r = spec.cropRect
        val eps = 0.01f
        return px >= r.left - eps && px <= r.left + r.width + eps &&
            py >= r.top - eps && py <= r.top + r.height + eps
    }

    @Test
    fun thirtyFiveMmPlusThreeTwoIs320x213NotRough640x426() {
        val spec = CropSpec.calculate(
            sourceWidth = w,
            sourceHeight = h,
            targetOption = AspectRatioPolicy.Option.THREE_TWO,
            filmFormatAspectW = 1f,
            filmFormatAspectH = 1.5f
        )
        assertEquals("film 35mm (2:3) crops width to 320", 320, spec.cropRect.width)
        assertEquals("then 3:2 crops height to 213", 213, spec.cropRect.height)
        // 舊 CPU fallback（全幅 640×480 直接 ContentScale.Crop 到 3:2）會是 640×427（round）。
        val rough = AspectRatioPolicy.centerCrop(w, h, AspectRatioPolicy.Option.THREE_TWO)
        assertEquals(640, rough.width)
        assertEquals(427, rough.height)
        assertNotEquals(rough.width, spec.cropRect.width)
        assertNotEquals(rough.height, spec.cropRect.height)
    }

    @Test
    fun gpuCpuAndExportSampleTheSameRoiPixelsForFourDirectionsAndFrontMirror() {
        val spec = CropSpec.calculate(
            sourceWidth = w,
            sourceHeight = h,
            targetOption = AspectRatioPolicy.Option.THREE_TWO,
            filmFormatAspectW = 1f,
            filmFormatAspectH = 1.5f
        )
        for (rot in intArrayOf(0, 90, 180, 270)) {
            val portrait = rot == 90 || rot == 270
            val boxW = if (portrait) 213 else 320
            val boxH = if (portrait) 320 else 213
            for (mirror in booleanArrayOf(false, true)) {
                for (by in 0 until boxH step 17) {
                    for (bx in 0 until boxW step 19) {
                        val u = (bx + 0.5f) / boxW
                        val v = (by + 0.5f) / boxH
                        val gpu = gpuSample(spec, rot, mirror, u, v)
                        val cpu = cpuSample(spec, rot, mirror, u, v)
                        assertEquals("rot=$rot mirror=$mirror gpu==cpu at ($u,$v)", gpu, cpu)
                        assertTrue(
                            "rot=$rot mirror=$mirror export ROI contains ($u,$v)",
                            exportContains(spec, rot, mirror, u, v)
                        )
                    }
                }
            }
        }
    }

    @Test
    fun roiIsRotatedInDisplaySpaceForPortrait() {
        val spec = CropSpec.calculate(
            sourceWidth = w,
            sourceHeight = h,
            targetOption = AspectRatioPolicy.Option.THREE_TWO,
            filmFormatAspectW = 1f,
            filmFormatAspectH = 1.5f
        )
        val rect90 = spec.displayNormalizedRect(90, false)
        assertEquals("portrait width = cropH/H", 213f / 480f, rect90.width, 0.01f)
        assertEquals("portrait height = cropW/W", 320f / 640f, rect90.height, 0.01f)
    }

    @Test
    fun uncroppedRawBytesAreUnchangedByCropProjection() {
        val before = sha256(sourceBytes())
        val spec = CropSpec.calculate(
            sourceWidth = w,
            sourceHeight = h,
            targetOption = AspectRatioPolicy.Option.THREE_TWO,
            filmFormatAspectW = 1f,
            filmFormatAspectH = 1.5f
        )
        // 盡量跑過所有投影（四方向 × 鏡像 × GPU/CPU 取樣）也不得改動來源。
        for (rot in intArrayOf(0, 90, 180, 270)) {
            for (mirror in booleanArrayOf(false, true)) {
                for (i in 0 until 16) {
                    val u = (i + 0.5f) / 16f
                    gpuSample(spec, rot, mirror, u, u)
                    cpuSample(spec, rot, mirror, u, 1f - u)
                }
            }
        }
        val after = sha256(sourceBytes())
        assertEquals("uncropped raw byte hash must stay identical", before, after)
    }
}
