package com.spektrashoot.app.render

/**
 * RAW 線性色域轉換（#43 8179431539 acceptance 項目 c；B3(ii) 色域契約核對）。
 *
 * LibRaw 0.22.x `convert_to_rgb()` 對 `output_color = 4` 套用
 * `LibRaw_constants::prophoto_rgb`（src/tables/colorconst.cpp），把 linear sRGB(D65)
 * 轉成 ProPhoto primaries（D50 原色經 Bradford 適應到 D65）。LibRaw 的 ICC 描述字串
 * 稱它 "ProPhoto D65"，但那不是另一個矩陣：與標準 ProPhoto(D50 primaries) →
 * Bradford D50→D65 的差 < 3e-5（[LIBRAW_PROPHOTO_FROM_SRGB] 與本檔合併矩陣
 * [PROPHOTO_LINEAR_TO_SRGB_LINEAR] 互為逆矩陣，由 JVM 測試核對）。
 *
 * 因此正確順序是：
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

    /**
     * LibRaw `out_rgb[3]`（`LibRaw_constants::prophoto_rgb`，src/tables/colorconst.cpp
     * 0.22.x）：linear sRGB(D65) → ProPhoto（D65 適應）。列優先。
     * 與本檔 D50 鏈的合併矩陣互為逆矩陣（JVM 測試以 1e-3 容差核對）。
     */
    val LIBRAW_PROPHOTO_FROM_SRGB: DoubleArray = doubleArrayOf(
        0.529317, 0.330092, 0.140588,
        0.098368, 0.873465, 0.028169,
        0.016879, 0.117663, 0.865457
    )

    /** 合併矩陣：ProPhoto linear → linear sRGB（行優先 3x3）。 */
    val PROPHOTO_LINEAR_TO_SRGB_LINEAR: DoubleArray =
        multiply(XYZ_D65_TO_SRGB, multiply(BRADFORD_D50_TO_D65, PROPHOTO_TO_XYZ_D50))

    /** 3x3 矩陣反轉（列優先；奇異矩陣回傳零矩陣）。 */
    fun inverse(m: DoubleArray): DoubleArray {
        require(m.size == 9)
        val a = m[0]; val b = m[1]; val c = m[2]
        val d = m[3]; val e = m[4]; val f = m[5]
        val g = m[6]; val h = m[7]; val i = m[8]
        val det = a * (e * i - f * h) - b * (d * i - f * g) + c * (d * h - e * g)
        if (Math.abs(det) < 1e-12) return DoubleArray(9)
        val inv = 1.0 / det
        return doubleArrayOf(
            (e * i - f * h) * inv, (c * h - b * i) * inv, (b * f - c * e) * inv,
            (f * g - d * i) * inv, (a * i - c * g) * inv, (c * d - a * f) * inv,
            (d * h - e * g) * inv, (b * g - a * h) * inv, (a * e - b * d) * inv
        )
    }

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
