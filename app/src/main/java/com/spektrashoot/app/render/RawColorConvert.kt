package com.spektrashoot.app.render

/**
 * RAW 線性色域轉換（#43 8179431539 acceptance 項目 c）。
 *
 * LibRaw 輸出的是 **ProPhoto RGB linear（D50 白點，無 CCTF）**。把 ProPhoto 的
 * 數值直接套 sRGB OETF 是錯的：等於把 D50 原色當成 sRGB 原色，顏色會偏且飽和
 * 區會被硬切。正確順序是：
 *
 *   ProPhoto linear → XYZ(D50) → Bradford 適應到 D65 → linear sRGB → sRGB OETF
 *
 * 這裡是純 Kotlin 矩陣數學（不碰 Android API），可在 JVM 單元測試直接驗證。
 * 僅 FAST 退路（Bitmap 8-bit）使用；SPECTRAL 走 native 引擎自己的 ProPhoto 路徑。
 */
object RawColorConvert {

    /** ProPhoto RGB linear → CIE XYZ (D50)。 */
    private val PROPHOTO_TO_XYZ_D50 = doubleArrayOf(
        0.7976749, 0.1351917, 0.0313534,
        0.2880402, 0.7118741, 0.0000857,
        0.0000000, 0.0000000, 0.8252100
    )

    /** Bradford chromatic adaptation：D50 → D65（行優先）。 */
    private val BRADFORD_D50_TO_D65 = doubleArrayOf(
        0.9555766, -0.0230393, 0.0631636,
        -0.0282895, 1.0099416, 0.0210077,
        0.0122982, -0.0204830, 1.3299098
    )

    /** CIE XYZ (D65) → linear sRGB（IEC 61966-2-1；行優先）。 */
    private val XYZ_D65_TO_SRGB = doubleArrayOf(
        3.2404542, -1.5371385, -0.4985314,
        -0.9692660, 1.8760108, 0.0415560,
        0.0556434, -0.2040259, 1.0572252
    )

    /** 合併矩陣：ProPhoto linear → linear sRGB（行優先 3x3）。 */
    val PROPHOTO_LINEAR_TO_SRGB_LINEAR: DoubleArray =
        multiply(XYZ_D65_TO_SRGB, multiply(BRADFORD_D50_TO_D65, PROPHOTO_TO_XYZ_D50))

    /** 套用 3x3 矩陣（行優先）到 RGB。 */
    fun applyMatrix(m: DoubleArray, r: Double, g: Double, b: Double): DoubleArray =
        doubleArrayOf(
            m[0] * r + m[1] * g + m[2] * b,
            m[3] * r + m[4] * g + m[5] * b,
            m[6] * r + m[7] * g + m[8] * b
        )

    /**
     * ProPhoto linear RGB → sRGB 8-bit 像素（0xFFRRGGBB，含 alpha）。
     * 線性矩陣後才做 sRGB OETF；負值/超界先 clamp 到 [0,1]（廣色域溢出）。
     */
    fun proPhotoLinearToSrgb8(r: Float, g: Float, b: Float): Int {
        val lin = applyMatrix(
            PROPHOTO_LINEAR_TO_SRGB_LINEAR,
            r.toDouble(), g.toDouble(), b.toDouble()
        )
        val sr = linearToSrgb8(lin[0])
        val sg = linearToSrgb8(lin[1])
        val sb = linearToSrgb8(lin[2])
        return (0xFF shl 24) or (sr shl 16) or (sg shl 8) or sb
    }

    /** linear [0,1] → sRGB OETF → 8-bit。 */
    fun linearToSrgb8(v: Double): Int {
        val c = v.coerceIn(0.0, 1.0)
        val s = if (c <= 0.0031308) 12.92 * c else 1.055 * Math.pow(c, 1.0 / 2.4) - 0.055
        return (s.coerceIn(0.0, 1.0) * 255.0 + 0.5).toInt()
    }

    /** 3x3 矩陣乘法（行優先）。 */
    fun multiply(a: DoubleArray, b: DoubleArray): DoubleArray {
        require(a.size == 9 && b.size == 9)
        val out = DoubleArray(9)
        for (row in 0 until 3) {
            for (col in 0 until 3) {
                var sum = 0.0
                for (k in 0 until 3) sum += a[row * 3 + k] * b[k * 3 + col]
                out[row * 3 + col] = sum
            }
        }
        return out
    }
}
