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
 * 非對稱點測試（x != y）確保不是把原始螢幕座標直接當感測器座標。
 */
class MeteringCoordinatePolicyTest {

    private val square = CropSpec.calculate(4000, 3000, AspectRatioPolicy.Option.SQUARE)

    private fun expected(
        spec: CropSpec,
        x: Float,
        y: Float,
        rot: Int,
        mirror: Boolean
    ): Pair<Float, Float> {
        val display = spec.displayNormalizedRect(rot, mirror)
        val dx = display.left + x * display.width
        val dy = display.top + y * display.height
        val ux = if (mirror) 1f - dx else dx
        return when (((rot % 360) + 360) % 360) {
            90 -> dy to (1f - ux)
            180 -> (1f - ux) to (1f - dy)
            270 -> (1f - dy) to ux
            else -> ux to dy
        }
    }

    @Test
    fun cropMapsDisplayPointInsideRoiToSensorFullFrame() {
        val origin = MeteringCoordinatePolicy.sensorPoint(square, 0f, 0f, 0, false)
        assertNotNull(origin)
        assertEquals(0.125f, origin!!.x, 0.0002f)
        assertEquals(0f, origin.y, 0.0002f)

        // 非對稱點：x != y，確認 x/y 各自被映射，而不是原封不動傳出。
        val p = MeteringCoordinatePolicy.sensorPoint(square, 0.25f, 0.6f, 0, false)!!
        assertEquals(0.125f + 0.25f * 0.75f, p.x, 0.0002f)
        assertEquals(0.6f, p.y, 0.0002f)
        assertTrue("必須真的有裁切轉換", p.x != 0.25f || p.y != 0.6f)

        val corner = MeteringCoordinatePolicy.sensorPoint(square, 1f, 1f, 0, false)!!
        assertEquals(0.875f, corner.x, 0.0002f)
        assertEquals(1f, corner.y, 0.0002f)
    }

    @Test
    fun allRotationsAndMirrorUseTheSharedGeometryContractForAsymmetricPoints() {
        val point = 0.23f to 0.71f
        for (rot in listOf(0, 90, 180, 270)) {
            for (mirror in listOf(false, true)) {
                val got = MeteringCoordinatePolicy.sensorPoint(square, point.first, point.second, rot, mirror)
                assertNotNull("rot=$rot mirror=$mirror", got)
                val exp = expected(square, point.first, point.second, rot, mirror)
                assertEquals("rot=$rot mirror=$mirror sensor X", exp.first, got!!.x, 0.0002f)
                assertEquals("rot=$rot mirror=$mirror sensor Y", exp.second, got.y, 0.0002f)
            }
        }
    }

    @Test
    fun rotationAndMirrorProduceDistinctCoordinatesForTheSameTap() {
        val rot0 = MeteringCoordinatePolicy.sensorPoint(square, 0.2f, 0.35f, 0, false)!!
        val rot90 = MeteringCoordinatePolicy.sensorPoint(square, 0.2f, 0.35f, 90, false)!!
        val rot180 = MeteringCoordinatePolicy.sensorPoint(square, 0.2f, 0.35f, 180, false)!!
        val rot270 = MeteringCoordinatePolicy.sensorPoint(square, 0.2f, 0.35f, 270, false)!!
        val mirrored = MeteringCoordinatePolicy.sensorPoint(square, 0.2f, 0.35f, 0, true)!!

        assertFalse(rot0 == rot90)
        assertFalse(rot0 == rot180)
        assertFalse(rot0 == rot270)
        assertFalse(rot0 == mirrored)
        // 鏡像只翻 X，不應改變 Y。
        assertEquals(rot0.y, mirrored.y, 0.0002f)
        assertFalse(rot0.x == mirrored.x)
        // 90 與 270 互為相反方向，非對稱點座標不同。
        assertFalse(rot90 == rot270)
    }

    @Test
    fun missingGeometryNeverReturnsRawUntransformedCoordinates() {
        assertNull(MeteringCoordinatePolicy.sensorPoint(null, 0.3f, 0.4f, 0, false))

        val zero = CropSpec.calculate(0, 0, AspectRatioPolicy.Option.STOCK)
        assertNull(MeteringCoordinatePolicy.sensorPoint(zero, 0.3f, 0.4f, 0, false))

        assertNull(MeteringCoordinatePolicy.sensorPoint(square, Float.NaN, 0.4f, 0, false))
        assertNull(MeteringCoordinatePolicy.sensorPoint(square, 0.3f, Float.POSITIVE_INFINITY, 0, false))
    }

    @Test
    fun outOfBoundsDisplayInputClampsThenTransformsThroughRoi() {
        val clampedLow = MeteringCoordinatePolicy.sensorPoint(square, -0.5f, 0f, 0, false)!!
        val origin = MeteringCoordinatePolicy.sensorPoint(square, 0f, 0f, 0, false)!!
        assertEquals(origin.x, clampedLow.x, 0.0002f)
        assertEquals(origin.y, clampedLow.y, 0.0002f)

        val clampedHigh = MeteringCoordinatePolicy.sensorPoint(square, 1.7f, 1.2f, 0, false)!!
        val corner = MeteringCoordinatePolicy.sensorPoint(square, 1f, 1f, 0, false)!!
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
            "必須用 MeteringCoordinatePolicy.sensorPoint + 已套用幾何",
            body.contains("MeteringCoordinatePolicy.sensorPoint(spec, normX, normY, rotation, mirrored)") &&
                body.contains("previewGeometryConfirmed")
        )
        assertTrue(
            "必要時拒絕送出，不可把未轉換座標送進去",
            body.contains("MeteringCoordinatePolicy.UNREADY_MESSAGE") &&
                body.indexOf("UNREADY_MESSAGE") < body.indexOf("startFocusAndMetering(action)")
        )
        assertTrue(
            "MeteringPoint 必須由感測器正規化座標建立",
            body.contains("SensorNormalizedMeteringPointFactory.createPoint(sensor.x, sensor.y)") &&
                body.contains("SensorNormalizedMeteringPointFactory")
        )
        assertFalse(
            "不得再用 PreviewView 螢幕座標直接建立測光點",
            body.contains("previewView.meteringPointFactory") ||
                body.contains("normX * width") ||
                body.contains("normY * height")
        )
    }
}
