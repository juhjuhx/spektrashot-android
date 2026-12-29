package com.spektrashoot.app.camera

import android.view.Surface

/**
 * vc40 DNG orientation contract（owner #43 8187255018 DOTS-01 / 8186776593）。
 *
 * 規則：DNG 像素 0/90/180/270 與前鏡 mirror 是獨立的未驗項；本政策只決定
 * 「拍下時要寫進 DNG Orientation 的值」與「解碼時要套用到 RAW 線性像素的
 * 單一 transform」，讓 preview / export / reprint 共用同一結果，原 DNG 不改。
 * 前鏡 mirror 只是呈現層的 transform，不改原始 DNG 像素。
 *
 * A01：以 resolved CameraX 1.6.2 class jar（camera-core 1.6.2 / camera-camera2 1.6.2）的
 * `javap -c -constants` 核對實際 oracle：
 *   - `CameraSelector`：LENS_FACING_FRONT = 0、LENS_FACING_BACK = 1。
 *   - `CameraInfoAdapter.getSensorRotationDegrees(int)`（camera-camera2）：
 *       source = SENSOR_ORIENTATION、dest = surfaceRotationToDegrees(targetRotation)、
 *       isOppositeFacing = (getLensFacing() == 1 /* BACK */)，
 *       呼叫 `CameraOrientationUtil.getRelativeImageRotation(dest, source, isOppositeFacing)`。
 *   - `CameraOrientationUtil.getRelativeImageRotation(dest, source, isOppositeFacing)`：
 *       true  → (source - dest + 360) % 360
 *       false → (source + dest) % 360
 *   因此 resolved 1.6.2 的結果是：
 *       back-facing  : (sensorOrientation - surfaceRotationDegrees) % 360
 *       front-facing : (sensorOrientation + surfaceRotationDegrees) % 360
 *   （舊註解把兩者寫反；本檔已依上述 bytecode 修正。）
 *
 * LibRaw flip code（sizes.flip）是 bit-field，不是角度：
 *   bit 0 = 水平翻轉（col reverse）
 *   bit 1 = 垂直翻轉（row reverse）
 *   bit 2 = 轉置（transpose，輸出尺寸交換）
 * 0=identity, 3=180°, 5=90° CCW, 6=90° CW；1/2/4/7 是含鏡像的組合。
 */
object DngOrientationPolicy {

    /** Surface.ROTATION_* → 角度（0/90/180/270）。 */
    fun surfaceRotationToDegrees(surfaceRotation: Int): Int = when (surfaceRotation) {
        Surface.ROTATION_90 -> 90
        Surface.ROTATION_180 -> 180
        Surface.ROTATION_270 -> 270
        else -> 0
    }

    /**
     * DNG 正立所需的順時針角度（0/90/180/270）：把感測器像素轉到目標裝置
     * 旋轉下正立。**這不是 `DngCreator.setOrientation` 的引數**——那個 API 吃
     * EXIF Orientation tag（1..8，見 [exifOrientationForDegrees]）；vc40 曾直接
     * 傳角度，90/180/270 會被 AOSP IllegalArgumentException 拒絕（vc47 修正）。
     */
    fun orientationDegrees(
        sensorOrientation: Int,
        deviceRotationSurface: Int,
        frontFacing: Boolean
    ): Int {
        val sensor = normalizeDegrees(sensorOrientation)
        val rotation = surfaceRotationToDegrees(deviceRotationSurface)
        val relative = if (frontFacing) {
            normalizeDegrees(sensor + rotation)
        } else {
            normalizeDegrees(sensor - rotation)
        }
        return snapToRightAngle(relative)
    }

    /** 角度正規化到 0..359。 */
    fun normalizeDegrees(degrees: Int): Int = ((degrees % 360) + 360) % 360

    /** 四捨五入到最接近的 90 度（0/90/180/270）；防禦性處理非 90 倍數的 HAL 值。 */
    fun snapToRightAngle(degrees: Int): Int =
        ((normalizeDegrees(degrees) + 45) / 90 * 90) % 360

    /**
     * vc47 P0（owner 8190437089）：`DngCreator.setOrientation(int)` 接受的是
     * EXIF Orientation tag（1..8，AOSP DngCreator.java：小於 ORIENTATION_UNDEFINED
     * 或大於 ORIENTATION_ROTATE_270 丟 IllegalArgumentException；0 會映射成
     * UNKNOWN 而非 NORMAL）。把順時針角度（0/90/180/270）轉成對應的 EXIF tag：
     * 0→1 (NORMAL)、90→6 (ROTATE_90)、180→3 (ROTATE_180)、270→8 (ROTATE_270)。
     * 來源像素維持感測器方向，viewer 依 tag 旋轉；front mirror 仍是獨立 transform。
     */
    fun exifOrientationForDegrees(degrees: Int): Int = when (normalizeDegrees(degrees)) {
        0 -> 1
        90 -> 6
        180 -> 3
        270 -> 8
        else -> throw IllegalArgumentException("Invalid right-angle rotation: $degrees")
    }

    /**
     * LibRaw flip code 正規化：0..7 直接回傳；其他角度（90/180/270 或負值）
     * 以 LibRaw `raw2image_start` 的規則轉成 bit-field。
     */
    fun normalizeFlip(flipValue: Int): Int {
        if (flipValue in 0..7) return flipValue
        return when (normalizeDegrees(flipValue)) {
            90 -> 6
            180 -> 3
            270 -> 5
            else -> 0
        }
    }

    /** 套用 flip 後（正立顯示）的寬高；`flip & 4` 時交換。 */
    fun outputDims(width: Int, height: Int, flipValue: Int): Pair<Int, Int> {
        val flip = normalizeFlip(flipValue)
        return if (flip and 4 != 0) height to width else width to height
    }

    /**
     * 輸出（正立）座標 (outRow, outCol) → 來源（感測器方向）pixel index，
     * 與 LibRaw `flip_index(row, col)` 同一 bit-field 語意：
     *   if (flip & 4) swap(row, col)
     *   if (flip & 2) row = height - 1 - row
     *   if (flip & 1) col = width - 1 - col
     *   return row * width + col
     * 這裡 width/height 是來源（感測器方向）尺寸。
     */
    fun mapOutputToSource(
        width: Int,
        height: Int,
        flipValue: Int,
        outRow: Int,
        outCol: Int
    ): Int {
        val flip = normalizeFlip(flipValue)
        var row = outRow
        var col = outCol
        if (flip and 4 != 0) {
            val tmp = row
            row = col
            col = tmp
        }
        if (flip and 2 != 0) row = height - 1 - row
        if (flip and 1 != 0) col = width - 1 - col
        return row * width + col
    }
}
