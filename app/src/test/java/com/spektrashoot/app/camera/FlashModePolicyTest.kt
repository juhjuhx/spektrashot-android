package com.spektrashoot.app.camera

import androidx.camera.core.ImageCapture
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * R99 Feature State — one authority for flash-mode cycling and display mapping.
 * The cycle order and CameraX int mapping must agree between CameraManager
 * (state machine) and CameraScreen (icon/tint). These are pure-JVM tests; the
 * ImageCapture constants are compile-time ints, so no Android runtime is needed.
 */
class FlashModePolicyTest {

    @Test
    fun cycleOrderIsAutoOnOffThenAuto() {
        assertEquals(FlashMode.ON, FlashModePolicy.next(FlashMode.AUTO))
        assertEquals(FlashMode.OFF, FlashModePolicy.next(FlashMode.ON))
        assertEquals(FlashMode.AUTO, FlashModePolicy.next(FlashMode.OFF))
    }

    @Test
    fun cameraXIntMappingMatchesImageCaptureConstants() {
        // Compile-time constants — safe in a JVM test, locks the boundary mapping.
        assertEquals(FlashMode.OFF, FlashMode.from(ImageCapture.FLASH_MODE_OFF))
        assertEquals(FlashMode.ON, FlashMode.from(ImageCapture.FLASH_MODE_ON))
        assertEquals(FlashMode.AUTO, FlashMode.from(ImageCapture.FLASH_MODE_AUTO))
        assertEquals(ImageCapture.FLASH_MODE_OFF, FlashMode.OFF.toCameraXValue())
        assertEquals(ImageCapture.FLASH_MODE_ON, FlashMode.ON.toCameraXValue())
        assertEquals(ImageCapture.FLASH_MODE_AUTO, FlashMode.AUTO.toCameraXValue())
    }

    @Test
    fun nextCameraXValueFollowsTheWholeCycle() {
        assertEquals(
            ImageCapture.FLASH_MODE_ON,
            FlashModePolicy.nextCameraXValue(ImageCapture.FLASH_MODE_AUTO)
        )
        assertEquals(
            ImageCapture.FLASH_MODE_OFF,
            FlashModePolicy.nextCameraXValue(ImageCapture.FLASH_MODE_ON)
        )
        assertEquals(
            ImageCapture.FLASH_MODE_AUTO,
            FlashModePolicy.nextCameraXValue(ImageCapture.FLASH_MODE_OFF)
        )
    }

    @Test
    fun unknownValueFailsClosedToAuto() {
        // An out-of-contract integer must not silently enable the flash. The
        // fail-closed guarantee lives at the CameraX-value boundary, which is
        // the one CameraManager actually calls — an unknown value restarts the
        // cycle at AUTO (matching the old `else -> FLASH_MODE_AUTO` branch).
        assertEquals(
            ImageCapture.FLASH_MODE_AUTO,
            FlashModePolicy.nextCameraXValue(-1)
        )
        assertEquals(
            ImageCapture.FLASH_MODE_AUTO,
            FlashModePolicy.nextCameraXValue(999)
        )
        // At the typed boundary from() coerces unknown ints to AUTO so callers
        // never see an invalid FlashMode.
        assertEquals(FlashMode.AUTO, FlashMode.from(-1))
    }
}
