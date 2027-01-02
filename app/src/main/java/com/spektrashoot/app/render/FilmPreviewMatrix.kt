package com.spektrashoot.app.render

import kotlin.math.roundToInt

/**
 * 暗房預覽（GlesFilmRenderer / Android ColorMatrix）與 FAST 匯出共用的
 * 4x5 色彩矩陣建構。抽成純 Kotlin 讓 JVM 測試能驗證「預覽矩陣」本身，
 * 而不是只測另一套模擬公式。
 */
object FilmPreviewMatrix {

    fun colorMatrix4x5(matrix: FloatArray, strength: Float): FloatArray {
        val s = strength.coerceIn(0f, 1f)
        val invS = 1f - s
        val m = matrix
        return floatArrayOf(
            invS + s * m[0], s * m[1], s * m[2], 0f, 0f,
            s * m[3], invS + s * m[4], s * m[5], 0f, 0f,
            s * m[6], s * m[7], invS + s * m[8], 0f, 0f,
            0f, 0f, 0f, 1f, 0f
        )
    }

    /**
     * 以 Android ColorMatrix 相同的線性公式套用到 ARGB 整數像素（用於 JVM
     * 驗證；實機預覽由 Canvas + ColorMatrixColorFilter 執行）。四捨五入到
     * 最近整數並夾在 0..255，和 Android/Skia 的差最多 1 LSB。
     */
    fun applyColorMatrix4x5ToArgb(pixels: IntArray, cm: FloatArray): IntArray {
        val out = IntArray(pixels.size)
        for (i in pixels.indices) {
            val p = pixels[i]
            val a = (p ushr 24) and 0xFF
            val r = (p ushr 16) and 0xFF
            val g = (p ushr 8) and 0xFF
            val b = p and 0xFF
            val nr = (cm[0] * r + cm[1] * g + cm[2] * b + cm[3] * a + cm[4]).roundToInt().coerceIn(0, 255)
            val ng = (cm[5] * r + cm[6] * g + cm[7] * b + cm[8] * a + cm[9]).roundToInt().coerceIn(0, 255)
            val nb = (cm[10] * r + cm[11] * g + cm[12] * b + cm[13] * a + cm[14]).roundToInt().coerceIn(0, 255)
            val na = (cm[15] * r + cm[16] * g + cm[17] * b + cm[18] * a + cm[19]).roundToInt().coerceIn(0, 255)
            out[i] = (na shl 24) or (nr shl 16) or (ng shl 8) or nb
        }
        return out
    }
}
