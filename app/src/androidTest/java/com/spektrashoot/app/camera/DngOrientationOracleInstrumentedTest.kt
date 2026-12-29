package com.spektrashoot.app.camera

import android.view.Surface
import androidx.camera.core.CameraSelector
import androidx.camera.core.impl.utils.CameraOrientationUtil
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A01 P0 DNG orientation — exact CameraX 1.6.2 oracle check on device/emulator.
 *
 * Calls the real resolved CameraX classes (camera-core 1.6.2 / camera-camera2 1.6.2):
 *   - CameraSelector.LENS_FACING_FRONT = 0, LENS_FACING_BACK = 1
 *   - CameraInfoAdapter.getSensorRotationDegrees(int) computes
 *       source = SENSOR_ORIENTATION
 *       dest = surfaceRotationToDegrees(targetRotation)
 *       isOppositeFacing = (getLensFacing() == 1 /* BACK */)
 *       CameraOrientationUtil.getRelativeImageRotation(dest, source, isOppositeFacing)
 *   - CameraOrientationUtil: true  -> (source - dest + 360) % 360
 *                            false -> (source + dest) % 360
 *
 * Compares DngOrientationPolicy.orientationDegrees for the full
 * 0/90/180/270 sensor × four-surface-rotation × {front, back} matrix against this
 * real oracle.
 *
 * Honest gaps (not claimed by compilation):
 *   - Physical camera ID / targetRotation mismatch remains UNKNOWN.
 *   - Real capture validation (four directions, CID, JPEG/DNG TIFF orientation,
 *     visual upright, LibRaw decode no double rotate) is DEVICE_PENDING until run
 *     on X200 Pro hardware.
 */
@RunWith(AndroidJUnit4::class)
class DngOrientationOracleInstrumentedTest {

    @Test
    fun cameraSelectorLensFacingConstantsMatchOracle() {
        assertEquals(
            "CameraSelector.LENS_FACING_FRONT must be 0",
            0,
            CameraSelector.LENS_FACING_FRONT
        )
        assertEquals(
            "CameraSelector.LENS_FACING_BACK must be 1",
            1,
            CameraSelector.LENS_FACING_BACK
        )
    }

    @Test
    fun orientationDegreesMatchesRealCameraXOracleForEveryCombination() {
        val rotations = listOf(
            Surface.ROTATION_0,
            Surface.ROTATION_90,
            Surface.ROTATION_180,
            Surface.ROTATION_270
        )
        val sensors = listOf(0, 90, 180, 270)
        var checked = 0
        for (sensor in sensors) {
            for (rotation in rotations) {
                val dest = CameraOrientationUtil.surfaceRotationToDegrees(rotation)
                for (lensFacing in listOf(
                    CameraSelector.LENS_FACING_FRONT,
                    CameraSelector.LENS_FACING_BACK
                )) {
                    // CameraInfoAdapter 1.6.2 passes isOppositeFacing = (lensFacing == BACK=1).
                    val isOppositeFacing = lensFacing == CameraSelector.LENS_FACING_BACK
                    val oracle = CameraOrientationUtil.getRelativeImageRotation(
                        dest,
                        sensor,
                        isOppositeFacing
                    )
                    val actual = DngOrientationPolicy.orientationDegrees(
                        sensorOrientation = sensor,
                        deviceRotationSurface = rotation,
                        frontFacing = lensFacing == CameraSelector.LENS_FACING_FRONT
                    )
                    assertEquals(
                        "lensFacing=$lensFacing sensor=$sensor rotation=$rotation",
                        oracle,
                        actual
                    )
                    checked++
                }
            }
        }
        assertEquals("full 4 sensor × 4 rotation × 2 lens facing matrix", 32, checked)
    }

    @Test
    fun requiredPinsMatchRealCameraXOracle() {
        val backPin = CameraOrientationUtil.getRelativeImageRotation(
            CameraOrientationUtil.surfaceRotationToDegrees(Surface.ROTATION_90),
            90,
            true // CameraSelector.LENS_FACING_BACK == 1
        )
        assertEquals("back sensor90/surface90 -> 0", 0, backPin)
        assertEquals(
            0,
            DngOrientationPolicy.orientationDegrees(90, Surface.ROTATION_90, frontFacing = false)
        )

        val frontPin = CameraOrientationUtil.getRelativeImageRotation(
            CameraOrientationUtil.surfaceRotationToDegrees(Surface.ROTATION_90),
            270,
            false // CameraSelector.LENS_FACING_FRONT == 0
        )
        assertEquals("front sensor270/surface90 -> 0", 0, frontPin)
        assertEquals(
            0,
            DngOrientationPolicy.orientationDegrees(270, Surface.ROTATION_90, frontFacing = true)
        )
    }

    @Test
    fun exifTagsRemainNonMirroredRightAngleMapping() {
        val expectedTags = mapOf(0 to 1, 90 to 6, 180 to 3, 270 to 8)
        val allowedTags = expectedTags.values.toSet()
        for (front in listOf(false, true)) {
            for (sensor in listOf(0, 90, 180, 270)) {
                for (rotation in listOf(
                    Surface.ROTATION_0,
                    Surface.ROTATION_90,
                    Surface.ROTATION_180,
                    Surface.ROTATION_270
                )) {
                    val degrees = DngOrientationPolicy.orientationDegrees(sensor, rotation, front)
                    val tag = DngOrientationPolicy.exifOrientationForDegrees(degrees)
                    assertEquals(expectedTags.getValue(degrees), tag)
                    assertTrue("tag=$tag must be one of $allowedTags", tag in allowedTags)
                }
            }
        }
    }
}
