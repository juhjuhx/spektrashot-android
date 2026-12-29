package com.spektrashoot.app.camera

import android.view.Surface
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * A01 DNG orientation contract（#43 8187255018 DOTS-01 / 8186776593）:
 *  - 拍下時寫入 DNG Orientation 的角度（0/90/180/270，與 resolved CameraX 1.6.2 oracle 同一公式）
 *  - 解碼時套用到 RAW 線性像素的單一 transform（LibRaw flip_index 語意）
 *  - preview / export / reprint 共用同一結果（只有一處旋轉），原 DNG 不改
 *  - 前鏡 mirror 只是呈現層獨立 transform（DngCreator 只支援 0/90/180/270 與 EXIF 1/3/6/8）
 *
 * CameraX 1.6.2 oracle（resolved class jar，javap -c -constants 核對）：
 *   CameraSelector.LENS_FACING_FRONT = 0、LENS_FACING_BACK = 1
 *   CameraInfoAdapter.getSensorRotationDegrees(int)：
 *     source = SENSOR_ORIENTATION、dest = surfaceRotationToDegrees(targetRotation)
 *     isOppositeFacing = (getLensFacing() == 1 /* BACK */)
 *     CameraOrientationUtil.getRelativeImageRotation(dest, source, isOppositeFacing)
 *   CameraOrientationUtil：true → (source - dest + 360) % 360；false → (source + dest) % 360
 *   所以 back = sensor - surface、front = sensor + surface。
 */
class DngOrientationPolicyTest {

    // ── surface rotation → degrees ─────────────────────────────

    @Test
    fun surfaceRotationMapsToDegrees() {
        assertEquals(0, DngOrientationPolicy.surfaceRotationToDegrees(android.view.Surface.ROTATION_0))
        assertEquals(90, DngOrientationPolicy.surfaceRotationToDegrees(android.view.Surface.ROTATION_90))
        assertEquals(180, DngOrientationPolicy.surfaceRotationToDegrees(android.view.Surface.ROTATION_180))
        assertEquals(270, DngOrientationPolicy.surfaceRotationToDegrees(android.view.Surface.ROTATION_270))
        // 未知值防禦性回 0
        assertEquals(0, DngOrientationPolicy.surfaceRotationToDegrees(99))
    }

    // ── DNG Orientation degrees (CameraX formula) ────────────────

    @Test
    fun backCameraUsesSensorMinusDeviceRotation() {
        // 常見手機：後鏡 SENSOR_ORIENTATION=90（BACK=1 → isOppositeFacing=true）
        assertEquals(90, DngOrientationPolicy.orientationDegrees(90, Surface.ROTATION_0, false))
        assertEquals(0, DngOrientationPolicy.orientationDegrees(90, Surface.ROTATION_90, false))
        assertEquals(270, DngOrientationPolicy.orientationDegrees(90, Surface.ROTATION_180, false))
        assertEquals(180, DngOrientationPolicy.orientationDegrees(90, Surface.ROTATION_270, false))
        // 另一常見：SENSOR_ORIENTATION=270
        assertEquals(270, DngOrientationPolicy.orientationDegrees(270, Surface.ROTATION_0, false))
        assertEquals(180, DngOrientationPolicy.orientationDegrees(270, Surface.ROTATION_90, false))
    }

    @Test
    fun frontCameraUsesSensorPlusDeviceRotation() {
        // 前鏡常見 SENSOR_ORIENTATION=270（FRONT=0 → isOppositeFacing=false）
        assertEquals(270, DngOrientationPolicy.orientationDegrees(270, Surface.ROTATION_0, true))
        assertEquals(0, DngOrientationPolicy.orientationDegrees(270, Surface.ROTATION_90, true))
        assertEquals(90, DngOrientationPolicy.orientationDegrees(270, Surface.ROTATION_180, true))
        assertEquals(180, DngOrientationPolicy.orientationDegrees(270, Surface.ROTATION_270, true))
    }

    @Test
    fun orientationMatrixMatchesResolvedCameraX162BytecodeOracle() {
        // 硬編碼期望值（由 oracle 定義推得，不是複製 production 公式）。
        // 欄序 = ROTATION_0 / 90 / 180 / 270。
        val backExpected = mapOf(
            0 to listOf(0, 270, 180, 90),
            90 to listOf(90, 0, 270, 180),
            180 to listOf(180, 90, 0, 270),
            270 to listOf(270, 180, 90, 0)
        )
        val frontExpected = mapOf(
            0 to listOf(0, 90, 180, 270),
            90 to listOf(90, 180, 270, 0),
            180 to listOf(180, 270, 0, 90),
            270 to listOf(270, 0, 90, 180)
        )
        val surfaces = listOf(
            Surface.ROTATION_0,
            Surface.ROTATION_90,
            Surface.ROTATION_180,
            Surface.ROTATION_270
        )
        for (sensor in listOf(0, 90, 180, 270)) {
            for ((index, rotation) in surfaces.withIndex()) {
                assertEquals(
                    "back sensor=$sensor surfaceIndex=$index",
                    backExpected.getValue(sensor)[index],
                    DngOrientationPolicy.orientationDegrees(sensor, rotation, frontFacing = false)
                )
                assertEquals(
                    "front sensor=$sensor surfaceIndex=$index",
                    frontExpected.getValue(sensor)[index],
                    DngOrientationPolicy.orientationDegrees(sensor, rotation, frontFacing = true)
                )
            }
        }
        // A01 指定釘點：後 sensor90/surface90→0，前 sensor270/surface90→0。
        assertEquals(0, DngOrientationPolicy.orientationDegrees(90, Surface.ROTATION_90, false))
        assertEquals(0, DngOrientationPolicy.orientationDegrees(270, Surface.ROTATION_90, true))
    }

    @Test
    fun orientationDegreesKeepsSnapToRightAngle() {
        assertEquals(90, DngOrientationPolicy.orientationDegrees(45, Surface.ROTATION_0, false))
        assertEquals(0, DngOrientationPolicy.orientationDegrees(44, Surface.ROTATION_0, false))
        assertEquals(90, DngOrientationPolicy.orientationDegrees(45, Surface.ROTATION_0, true))
        // 負值與超範圍先 normalize 再 snap。
        assertEquals(270, DngOrientationPolicy.orientationDegrees(-90, Surface.ROTATION_0, false))
        assertEquals(90, DngOrientationPolicy.orientationDegrees(450, Surface.ROTATION_0, true))
        assertEquals(0, DngOrientationPolicy.orientationDegrees(90, Surface.ROTATION_90, false))
    }

    @Test
    fun orientationDegreesAlwaysRightAngle() {
        val allowed = setOf(0, 90, 180, 270)
        for (sensor in listOf(0, 90, 180, 270, 45, -90, 450)) {
            for (rot in listOf(
                android.view.Surface.ROTATION_0,
                android.view.Surface.ROTATION_90,
                android.view.Surface.ROTATION_180,
                android.view.Surface.ROTATION_270
            )) {
                for (front in listOf(false, true)) {
                    val d = DngOrientationPolicy.orientationDegrees(sensor, rot, front)
                    assertTrue("degrees=$d must be 0/90/180/270", d in allowed)
                }
            }
        }
    }

    @Test
    fun normalizeDegreesAndSnapToRightAngle() {
        assertEquals(0, DngOrientationPolicy.normalizeDegrees(0))
        assertEquals(10, DngOrientationPolicy.normalizeDegrees(-350))
        assertEquals(270, DngOrientationPolicy.normalizeDegrees(-90))
        assertEquals(90, DngOrientationPolicy.normalizeDegrees(450))
        assertEquals(90, DngOrientationPolicy.snapToRightAngle(89))
        assertEquals(90, DngOrientationPolicy.snapToRightAngle(100))
        assertEquals(180, DngOrientationPolicy.snapToRightAngle(135))
        assertEquals(0, DngOrientationPolicy.snapToRightAngle(0))
    }

    // ── LibRaw flip normalization ────────────────────────────────

    @Test
    fun normalizeFlipKeepsBitFieldAndConvertsAngles() {
        for (f in 0..7) assertEquals(f, DngOrientationPolicy.normalizeFlip(f))
        assertEquals(6, DngOrientationPolicy.normalizeFlip(90))
        assertEquals(3, DngOrientationPolicy.normalizeFlip(180))
        assertEquals(5, DngOrientationPolicy.normalizeFlip(270))
        assertEquals(5, DngOrientationPolicy.normalizeFlip(-90))
        assertEquals(0, DngOrientationPolicy.normalizeFlip(45))
        assertEquals(0, DngOrientationPolicy.normalizeFlip(-360))
    }

    // ── flip geometry (flip_index semantics) ─────────────────────

    @Test
    fun outputDimsSwapsOnlyWhenTransposed() {
        val w = 4000
        val h = 3000
        assertEquals(w to h, DngOrientationPolicy.outputDims(w, h, 0))
        assertEquals(w to h, DngOrientationPolicy.outputDims(w, h, 1))
        assertEquals(w to h, DngOrientationPolicy.outputDims(w, h, 2))
        assertEquals(w to h, DngOrientationPolicy.outputDims(w, h, 3))
        assertEquals(h to w, DngOrientationPolicy.outputDims(w, h, 4))
        assertEquals(h to w, DngOrientationPolicy.outputDims(w, h, 5))
        assertEquals(h to w, DngOrientationPolicy.outputDims(w, h, 6))
        assertEquals(h to w, DngOrientationPolicy.outputDims(w, h, 7))
        // 角度輸入先正規化
        assertEquals(h to w, DngOrientationPolicy.outputDims(w, h, 90))
    }

    @Test
    fun flipZeroIsIdentity() {
        val w = 5
        val h = 3
        for (y in 0 until h) for (x in 0 until w) {
            assertEquals(y * w + x, DngOrientationPolicy.mapOutputToSource(w, h, 0, y, x))
        }
    }

    @Test
    fun flipThreeIs180DegreeRotation() {
        val w = 5
        val h = 3
        for (y in 0 until h) for (x in 0 until w) {
            val expected = (h - 1 - y) * w + (w - 1 - x)
            assertEquals(expected, DngOrientationPolicy.mapOutputToSource(w, h, 3, y, x))
        }
        // 來源左上 (0,0) → 輸出右下
        assertEquals(0, DngOrientationPolicy.mapOutputToSource(w, h, 3, h - 1, w - 1))
    }

    @Test
    fun flipSixIs90DegreesClockwise() {
        // flip 6 = transpose + row reverse = 90° CW；輸出 (w,h) 尺寸。
        val w = 4
        val h = 3
        val (ow, oh) = DngOrientationPolicy.outputDims(w, h, 6)
        assertEquals(h, ow)
        assertEquals(w, oh)
        for (y in 0 until oh) for (x in 0 until ow) {
            val r = h - 1 - x
            val c = y
            assertEquals(
                "out($y,$x)",
                r * w + c,
                DngOrientationPolicy.mapOutputToSource(w, h, 6, y, x)
            )
        }
        // 來源左上角 (0,0) 在 90° CW 後應落在輸出右上角 (0, ow-1)
        assertEquals(0, DngOrientationPolicy.mapOutputToSource(w, h, 6, 0, ow - 1))
    }

    @Test
    fun flipFiveIs90DegreesCounterClockwise() {
        // flip 5 = transpose + col reverse = 90° CCW；輸出 (w,h) 尺寸。
        val w = 4
        val h = 3
        val (ow, oh) = DngOrientationPolicy.outputDims(w, h, 5)
        assertEquals(h, ow)
        assertEquals(w, oh)
        for (y in 0 until oh) for (x in 0 until ow) {
            val r = x
            val c = w - 1 - y
            assertEquals(
                r * w + c,
                DngOrientationPolicy.mapOutputToSource(w, h, 5, y, x)
            )
        }
        // 90° CCW：來源右上角 (0,w-1) → 輸出左上 (0,0)
        assertEquals(w - 1, DngOrientationPolicy.mapOutputToSource(w, h, 5, 0, 0))
    }

    @Test
    fun mirroredFlipsReverseSingleAxis() {
        val w = 4
        val h = 3
        // flip 1 = 水平鏡像（col reverse）
        for (y in 0 until h) for (x in 0 until w) {
            assertEquals(y * w + (w - 1 - x), DngOrientationPolicy.mapOutputToSource(w, h, 1, y, x))
        }
        // flip 2 = 垂直鏡像（row reverse）
        for (y in 0 until h) for (x in 0 until w) {
            assertEquals((h - 1 - y) * w + x, DngOrientationPolicy.mapOutputToSource(w, h, 2, y, x))
        }
        // flip 4 = transpose
        val (ow, oh) = DngOrientationPolicy.outputDims(w, h, 4)
        assertEquals(h, ow)
        assertEquals(w, oh)
        for (y in 0 until oh) for (x in 0 until ow) {
            assertEquals(x * w + y, DngOrientationPolicy.mapOutputToSource(w, h, 4, y, x))
        }
    }

    @Test
    fun typicalPhoneCaptureBecomesUpright() {
        // 後鏡 sensor=90、直向握持（ROTATION_0）→ 寫入 DNG Orientation 90°
        val degrees = DngOrientationPolicy.orientationDegrees(
            90, android.view.Surface.ROTATION_0, frontFacing = false
        )
        assertEquals(90, degrees)
        // 90° CW 對應 LibRaw flip 6（DNG EXIF Orientation 6 → tiff_flip 6）
        val flip = when (degrees) {
            90 -> 6
            180 -> 3
            270 -> 5
            else -> 0
        }
        assertEquals(6, flip)
        // 輸出幾何交換（4000x3000 感測器 → 3000x4000 直向）
        assertEquals(3000 to 4000, DngOrientationPolicy.outputDims(4000, 3000, flip))
    }

    // ── structural: 單一 transform，原 DNG 不改 ──────────────────

    private fun readRepoFile(rel: String): String {
        val candidates = listOf("app/src/main/$rel", "../app/src/main/$rel", "../../app/src/main/$rel")
        val file = candidates.map { File(it) }.firstOrNull { it.isFile }
            ?: error("找不到原始檔 $rel (cwd=${File(".").absolutePath})")
        return file.readText()
    }

    @Test
    fun captureWritesOrientationAndDecodeAppliesOneTransform() {
        val dng = readRepoFile("java/com/spektrashoot/app/camera/DngCaptureSession.kt")
        assertTrue(
            "vc47: DngCaptureSession must write the EXIF orientation tag, not raw degrees",
            dng.contains("creator.setOrientation(dngExifOrientation)")
        )
        assertTrue(
            "DngCaptureSession must map degrees to EXIF tag via exifOrientationForDegrees",
            dng.contains("DngOrientationPolicy.exifOrientationForDegrees(dngOrientation)")
        )
        assertFalse(
            "vc47: raw degrees must never be passed to DngCreator.setOrientation",
            dng.contains("creator.setOrientation(dngOrientation)")
        )
        assertTrue("DngCaptureSession must read SENSOR_ORIENTATION", dng.contains("SENSOR_ORIENTATION"))
        assertTrue("DngCaptureSession must use DngOrientationPolicy", dng.contains("DngOrientationPolicy.orientationDegrees"))
        assertTrue("DngCaptureSession must expose dngOrientation on Success", dng.contains("val dngOrientation: Int = 0"))
        assertTrue(
            "vc47: Success must expose the written EXIF tag",
            dng.contains("val dngExifOrientation: Int = 1")
        )
        assertTrue("vc47: empty DNG write must be cleaned up", dng.contains("DNG_WRITE_EMPTY"))

        val manager = readRepoFile("java/com/spektrashoot/app/camera/CameraManager.kt")
        assertTrue(
            "CameraManager must capture display rotation before unbind",
            manager.contains("previewView.display?.rotation")
        )
        assertTrue(
            "CameraManager must pass deviceRotation to DngCaptureSession",
            manager.contains("deviceRotation = rotationRef.get()")
        )

        val cpp = readRepoFile("cpp/spektrashot_raw_ingress.cpp")
        val openIdx = cpp.indexOf("libraw_open_file(lr.get(), cpath)")
        val flipIdx = cpp.indexOf("metadataFlip = normalizeFlip")
        val processIdx = cpp.indexOf("libraw_dcraw_process(lr.get())")
        assertTrue("open_file must exist", openIdx > 0)
        assertTrue("metadata flip must be read after open_file", flipIdx > openIdx)
        assertTrue("metadata flip must be read before dcraw_process", flipIdx < processIdx)
        assertTrue("ingress must keep user_flip = 0 (single transform in copy)", cpp.contains("user_flip = 0"))
        assertTrue("copy must apply transpose branch", cpp.contains("if (flip & 4)"))
        assertTrue("copy must apply row reverse branch", cpp.contains("if (flip & 2)"))
        assertTrue("copy must apply col reverse branch", cpp.contains("if (flip & 1)"))
        assertTrue("orientation out must be the metadata flip", cpp.contains("outOrientation, static_cast<jint>(metadataFlip)"))

        val rc = readRepoFile("java/com/spektrashoot/app/render/RenderCoordinator.kt")
        // 解碼後上層不得再自行旋轉（單一 transform）
        assertFalse("RenderCoordinator must not rotate again", rc.contains("rotate(") || rc.contains("Matrix.postRotate"))
    }

    // ── vc47 P0 (owner 8190437089): EXIF tag mapping ─────────────

    @Test
    fun exifOrientationForDegreesMatchesAospDngCreatorContract() {
        // AOSP DngCreator.setOrientation(int) accepts EXIF 1..8 (0 == UNKNOWN).
        assertEquals(1, DngOrientationPolicy.exifOrientationForDegrees(0))
        assertEquals(6, DngOrientationPolicy.exifOrientationForDegrees(90))
        assertEquals(3, DngOrientationPolicy.exifOrientationForDegrees(180))
        assertEquals(8, DngOrientationPolicy.exifOrientationForDegrees(270))
        assertEquals(8, DngOrientationPolicy.exifOrientationForDegrees(-90))
        assertEquals(6, DngOrientationPolicy.exifOrientationForDegrees(450))
        assertEquals(1, DngOrientationPolicy.exifOrientationForDegrees(360))
        for (bad in listOf(45, 1, 7, 89)) {
            var threw = false
            try {
                DngOrientationPolicy.exifOrientationForDegrees(bad)
            } catch (e: IllegalArgumentException) {
                threw = true
            }
            assertTrue("degrees=$bad must be rejected (not a right angle)", threw)
        }
    }

    /**
     * Oracle transcribed from resolved CameraX 1.6.2 bytecode (not from production):
     * CameraInfoAdapter.getSensorRotationDegrees(int):
     *   source = SENSOR_ORIENTATION
     *   dest = CameraOrientationUtil.surfaceRotationToDegrees(targetRotation)
     *   isOppositeFacing = (getLensFacing() == 1)  // CameraSelector.LENS_FACING_BACK = 1
     *   return CameraOrientationUtil.getRelativeImageRotation(dest, source, isOppositeFacing)
     * CameraOrientationUtil.getRelativeImageRotation:
     *   true  -> (source - dest + 360) % 360
     *   false -> (source + dest) % 360
     */
    @Test
    fun orientationDegreesMatchesCameraXGetSensorRotationDegreesOracle() {
        val rotations = listOf(
            Surface.ROTATION_0,
            Surface.ROTATION_90,
            Surface.ROTATION_180,
            Surface.ROTATION_270
        )
        val lensFacingFront = 0
        val lensFacingBack = 1
        for (sensor in listOf(0, 90, 180, 270)) {
            for (rot in rotations) {
                for (lensFacing in listOf(lensFacingFront, lensFacingBack)) {
                    val dest = oracleSurfaceDegrees(rot)
                    val isOppositeFacing = lensFacing == lensFacingBack
                    val oracle = if (isOppositeFacing) {
                        (sensor - dest + 360) % 360
                    } else {
                        (sensor + dest) % 360
                    }
                    assertEquals(
                        "lensFacing=$lensFacing sensor=$sensor rot=$rot",
                        oracle,
                        DngOrientationPolicy.orientationDegrees(
                            sensorOrientation = sensor,
                            deviceRotationSurface = rot,
                            frontFacing = lensFacing == lensFacingFront
                        )
                    )
                }
            }
        }
    }

    /** CameraOrientationUtil.surfaceRotationToDegrees 的 bytecode tableswitch（oracle 用）。 */
    private fun oracleSurfaceDegrees(surfaceRotation: Int): Int = when (surfaceRotation) {
        Surface.ROTATION_90 -> 90
        Surface.ROTATION_180 -> 180
        Surface.ROTATION_270 -> 270
        else -> 0
    }

    @Test
    fun frontMirrorIsPresentationOnlyAndDoesNotAlterDngPixels() {
        val nonMirroredTags = setOf(1, 3, 6, 8)
        val mirroredTags = setOf(2, 4, 5, 7)
        for (front in listOf(false, true)) {
            for (sensor in listOf(0, 90, 180, 270)) {
                for (rot in listOf(
                    Surface.ROTATION_0,
                    Surface.ROTATION_90,
                    Surface.ROTATION_180,
                    Surface.ROTATION_270
                )) {
                    val degrees = DngOrientationPolicy.orientationDegrees(sensor, rot, front)
                    val tag = DngOrientationPolicy.exifOrientationForDegrees(degrees)
                    assertTrue("tag=$tag must be a non-mirrored EXIF orientation", tag in nonMirroredTags)
                    assertFalse("tag=$tag must not be a mirror tag", tag in mirroredTags)
                }
            }
        }
        val dng = readRepoFile("java/com/spektrashoot/app/camera/DngCaptureSession.kt")
        assertTrue(
            "DngCaptureSession must write the original RAW image pixels unchanged",
            dng.contains("creator.writeImage(fos, image)")
        )
        assertTrue(dng.contains("creator.setOrientation(dngExifOrientation)"))
        for (forbidden in listOf(
            "Bitmap.create",
            "BitmapFactory",
            "Matrix",
            "postScale(-1",
            "flipHorizontal",
            "ExifInterface",
            "setRotation("
        )) {
            assertFalse(
                "DNG capture must not alter pixels or apply a presentation mirror: $forbidden",
                dng.contains(forbidden)
            )
        }
    }
}
