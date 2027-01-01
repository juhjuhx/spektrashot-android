package com.spektrashoot.app.camera

import com.spektrashoot.app.finish.AspectRatioPolicy
import com.spektrashoot.app.finish.CropSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * #107 C2 後續：觸控測光座標經裁切／旋轉／鏡像轉換。
 * 非對稱點測試（x != y）確保不是把原始取景框座標直接當 PreviewView 座標。
 */
class MeteringCoordinatePolicyTest {

    private val square = CropSpec.calculate(4000, 3000, AspectRatioPolicy.Option.SQUARE)
    private val offCenter = square.copy(
        normalizedCropRect = CropSpec.NormalizedRect(0.1f, 0.2f, 0.5f, 0.4f)
    )

    private fun expectedDisplay(spec: CropSpec, x: Float, y: Float, rot: Int, mirror: Boolean): Pair<Float, Float> {
        val display = spec.displayNormalizedRect(rot, mirror)
        return (display.left + x * display.width) to (display.top + y * display.height)
    }

    @Test
    fun nativeCropMapsFinderPointInsideRoiToPreviewViewCoords() {
        val origin = MeteringCoordinatePolicy.viewNormalized(square, 0f, 0f, 0, false, false)
        assertNotNull(origin)
        assertEquals(0.125f, origin!!.x, 0.0002f)
        assertEquals(0f, origin.y, 0.0002f)

        // 非對稱點：x != y，確認 x/y 各自被裁切轉換，而不是原封不動傳出。
        val p = MeteringCoordinatePolicy.viewNormalized(square, 0.25f, 0.6f, 0, false, false)!!
        assertEquals(0.125f + 0.25f * 0.75f, p.x, 0.0002f)
        assertEquals(0.6f, p.y, 0.0002f)
        assertTrue("必須真的有裁切轉換", p.x != 0.25f || p.y != 0.6f)

        val corner = MeteringCoordinatePolicy.viewNormalized(square, 1f, 1f, 0, false, false)!!
        assertEquals(0.875f, corner.x, 0.0002f)
        assertEquals(1f, corner.y, 0.0002f)
    }

    @Test
    fun allRotationsUseTheSharedDisplayGeometryContractForAsymmetricPoints() {
        val point = 0.23f to 0.71f
        for (rot in listOf(0, 90, 180, 270)) {
            val got = MeteringCoordinatePolicy.viewNormalized(
                square, point.first, point.second, rot, false, false
            )
            assertNotNull("rot=$rot", got)
            val exp = expectedDisplay(square, point.first, point.second, rot, false)
            assertEquals("rot=$rot view X", exp.first, got!!.x, 0.0002f)
            assertEquals("rot=$rot view Y", exp.second, got.y, 0.0002f)
        }
    }

    @Test
    fun mirrorFlipsXOnOffCenterGeometryAndNeverLeavesYUnchanged() {
        val x = 0.3f
        val y = 0.65f
        val normal = MeteringCoordinatePolicy.viewNormalized(offCenter, x, y, 0, false, false)!!
        val mirrored = MeteringCoordinatePolicy.viewNormalized(offCenter, x, y, 0, true, false)!!
        assertFalse("鏡像後 X 必須不同", normal.x == mirrored.x)
        assertEquals("鏡像只翻 X，不應改變 Y", normal.y, mirrored.y, 0.0002f)

        val expMirrored = expectedDisplay(offCenter, x, y, 0, true)
        assertEquals(expMirrored.first, mirrored.x, 0.0002f)
        assertEquals(expMirrored.second, mirrored.y, 0.0002f)
    }

    @Test
    fun rotationAndMirrorProduceDistinctCoordinatesForTheSameTap() {
        val rot0 = MeteringCoordinatePolicy.viewNormalized(offCenter, 0.2f, 0.35f, 0, false, false)!!
        val rot90 = MeteringCoordinatePolicy.viewNormalized(offCenter, 0.2f, 0.35f, 90, false, false)!!
        val rot180 = MeteringCoordinatePolicy.viewNormalized(offCenter, 0.2f, 0.35f, 180, false, false)!!
        val rot270 = MeteringCoordinatePolicy.viewNormalized(offCenter, 0.2f, 0.35f, 270, false, false)!!
        val mirrored = MeteringCoordinatePolicy.viewNormalized(offCenter, 0.2f, 0.35f, 0, true, false)!!

        assertFalse(rot0 == rot90)
        assertFalse(rot0 == rot180)
        assertFalse(rot0 == rot270)
        assertFalse(rot0 == mirrored)
        assertFalse(rot90 == rot270)
    }

    @Test
    fun gpuPreviewUsesRoiLocalViewCoordsInsideItsCenteredViewport() {
        // GPU 模式：PreviewView 以 FILL_CENTER 貼滿 ROI 比例框，視圖座標就是 ROI 局部座標；
        // 由 PreviewView 的 MeteringPointFactory 完成剩下的旋轉／鏡像映射。
        val p = MeteringCoordinatePolicy.viewNormalized(square, 0.25f, 0.6f, 90, true, true)!!
        assertEquals(0.25f, p.x, 0.0002f)
        assertEquals(0.6f, p.y, 0.0002f)

        val clamped = MeteringCoordinatePolicy.viewNormalized(square, -1f, 2f, 90, true, true)!!
        assertEquals(0f, clamped.x, 0.0002f)
        assertEquals(1f, clamped.y, 0.0002f)
    }

    @Test
    fun missingGeometryNeverReturnsRawUntransformedCoordinates() {
        assertNull(MeteringCoordinatePolicy.viewNormalized(null, 0.3f, 0.4f, 0, false, false))
        assertNull(MeteringCoordinatePolicy.viewNormalized(null, 0.3f, 0.4f, 0, false, true))

        val zero = CropSpec.calculate(0, 0, AspectRatioPolicy.Option.STOCK)
        assertNull(MeteringCoordinatePolicy.viewNormalized(zero, 0.3f, 0.4f, 0, false, false))

        assertNull(MeteringCoordinatePolicy.viewNormalized(square, Float.NaN, 0.4f, 0, false, false))
        assertNull(MeteringCoordinatePolicy.viewNormalized(square, 0.3f, Float.POSITIVE_INFINITY, 0, false, false))
    }

    @Test
    fun outOfBoundsFinderInputClampsThenTransformsThroughRoi() {
        val clampedLow = MeteringCoordinatePolicy.viewNormalized(square, -0.5f, 0f, 0, false, false)!!
        val origin = MeteringCoordinatePolicy.viewNormalized(square, 0f, 0f, 0, false, false)!!
        assertEquals(origin.x, clampedLow.x, 0.0002f)
        assertEquals(origin.y, clampedLow.y, 0.0002f)

        val clampedHigh = MeteringCoordinatePolicy.viewNormalized(square, 1.7f, 1.2f, 0, false, false)!!
        val corner = MeteringCoordinatePolicy.viewNormalized(square, 1f, 1f, 0, false, false)!!
        assertEquals(corner.x, clampedHigh.x, 0.0002f)
        assertEquals(corner.y, clampedHigh.y, 0.0002f)
    }

    @Test
    fun cameraManagerTransformsTouchCoordinatesBeforeStartingFocusMetering() {
        val path = listOf(
            "app/src/main/java/com/spektrashoot/app/camera/CameraManager.kt",
            "src/main/java/com/spektrashoot/app/camera/CameraManager.kt"
        ).first { File(it).isFile }

        val cm = File(path).readText().replace("\r\n", "\n")
        val start = cm.indexOf("fun focusAndMeter(")
        val end = cm.indexOf("private var zoomSerial", start)
        val body = cm.substring(start, end)

        assertTrue(
            "必須走 MeteringCoordinatePolicy.viewNormalized + 已確認幾何",
            body.contains("MeteringCoordinatePolicy.viewNormalized(") &&
                body.contains("previewGeometryConfirmed") &&
                body.contains("gpuPreviewStatus == GpuPreviewStatus.ACTIVE") &&
                body.contains("spec, normX, normY, rotation, mirrored, gpuActive")
        )
        assertTrue(
            "必要時拒絕送出，不可把未轉換座標送進去",
            body.contains("MeteringCoordinatePolicy.UNREADY_MESSAGE") &&
                body.indexOf("UNREADY_MESSAGE") < body.indexOf("startFocusAndMetering(action)")
        )
        assertTrue(
            "MeteringPoint 必須由轉換後的 PreviewView 視圖座標建立",
            body.contains("previewView.meteringPointFactory.createPoint(") &&
                body.contains("viewPoint.x * viewWidth") &&
                body.contains("viewPoint.y * viewHeight")
        )
        assertFalse(
            "不得用 raw finder 座標直接建立測光點",
            body.contains("normX * width") ||
                body.contains("normY * height") ||
                body.contains("normX * viewWidth") ||
                body.contains("normY * viewHeight")
        )
        assertFalse(
            "不得再自訂 RestrictedApi MeteringPointFactory 子類",
            body.contains("SensorNormalizedMeteringPointFactory") ||
                body.contains(": MeteringPointFactory()") ||
                body.contains("sensorPoint(")
        )
    }
}
