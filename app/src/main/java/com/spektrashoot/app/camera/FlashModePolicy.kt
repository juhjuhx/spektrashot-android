package com.spektrashoot.app.camera

import androidx.camera.core.ImageCapture

/**
 * R99 Feature State — single authority for the flash-mode state machine and its
 * CameraX integer mapping.
 *
 * Why this exists: before it, the cycle order lived in `CameraManager.cycleFlashMode()`
 * while the icon/tint mapping lived in `CameraScreen`, with no shared type and no
 * test. The two could drift silently (e.g. UI showing ON while the hardware is OFF).
 * Both call sites now route through this policy so there is exactly one place that
 * defines AUTO -> ON -> OFF -> AUTO and one place that maps to CameraX values.
 *
 * Unknown integers fail closed to [AUTO] — never to ON, which would silently
 * enable the flash without the user asking for it.
 */
enum class FlashMode {
    OFF, ON, AUTO;

    fun toCameraXValue(): Int = when (this) {
        OFF -> ImageCapture.FLASH_MODE_OFF
        ON -> ImageCapture.FLASH_MODE_ON
        AUTO -> ImageCapture.FLASH_MODE_AUTO
    }

    companion object {
        fun from(cameraXValue: Int): FlashMode = when (cameraXValue) {
            ImageCapture.FLASH_MODE_OFF -> OFF
            ImageCapture.FLASH_MODE_ON -> ON
            ImageCapture.FLASH_MODE_AUTO -> AUTO
            else -> AUTO
        }
    }
}

object FlashModePolicy {

    /** The one canonical order: AUTO -> ON -> OFF -> AUTO. */
    fun next(current: FlashMode): FlashMode = when (current) {
        FlashMode.AUTO -> FlashMode.ON
        FlashMode.ON -> FlashMode.OFF
        FlashMode.OFF -> FlashMode.AUTO
    }

    /**
     * Cycle directly on CameraX integers (used by CameraManager, which stores an Int).
     * Matches the historical AUTO -> ON -> OFF -> AUTO cycle, including its old
     * `else -> AUTO` fail-closed branch for any out-of-contract value.
     */
    fun nextCameraXValue(currentCameraXValue: Int): Int = when (currentCameraXValue) {
        ImageCapture.FLASH_MODE_AUTO -> ImageCapture.FLASH_MODE_ON
        ImageCapture.FLASH_MODE_ON -> ImageCapture.FLASH_MODE_OFF
        ImageCapture.FLASH_MODE_OFF -> ImageCapture.FLASH_MODE_AUTO
        else -> ImageCapture.FLASH_MODE_AUTO
    }

    /** Human-readable label for diagnostics / content description, from one source. */
    fun label(mode: FlashMode): String = when (mode) {
        FlashMode.OFF -> "OFF"
        FlashMode.ON -> "ON"
        FlashMode.AUTO -> "AUTO"
    }
}
