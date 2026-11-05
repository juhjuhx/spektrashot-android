package com.spektrashoot.app.finish

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * R9.2 — 非破壞式 Post-Print Tone（相紙輸出之後的顯示域調整）。
 *
 * 三層成像模型刻意分離：
 *  - Film   = 曝光 / Push-Pull / DIR / 乳劑色彩密度（Native SpektraLab 光譜顯影）
 *  - Print  = 相紙 / 放大機曝光 / 濾色 / Preflash（Native reprint）
 *  - Post   = 亮度 / 對比 / 高光 / 陰影 / 曲線 / 飽和 / 色溫（本檔案，純 sRGB 顯示域）
 *
 * 這一層 **不進 Vulkan、不呼叫 spk_set_params、不重算負片**：
 * 只對已完成光譜顯影的 sRGB 像素做可逆的色調運算。因此調整亮度時只需重新套用
 * [PostPrintTonePolicy.applyToPixels] 到快取的成片 Bitmap，不必重新跑 SPECTRAL。
 *
 * 所有參數都存進 Recipe（見 FilmRecipe.postPrintToneJson），重開同一張照片可續編。
 * RGB 分離曲線預留給後續切片；本切片先提供 Master Tone Curve（[curvePoints]）。
 *
 * 刻意只依賴 org.json 與 kotlin.math → 可 JVM 單元測試，不依賴 Android Bitmap。
 */
data class PostPrintTone(
    val exposure: Float = 0f,        // 曝光（stops），-2..2
    val brightness: Float = 0f,      // 亮度，-1..1
    val contrast: Float = 0f,        // 對比，-1..1
    val highlights: Float = 0f,      // 高光，-1..1（負值壓暗亮部）
    val shadows: Float = 0f,         // 陰影，-1..1（正值提亮暗部）
    val whites: Float = 0f,          // 白場，-1..1
    val blacks: Float = 0f,          // 黑場，-1..1
    val saturation: Float = 0f,      // 飽和度，-1..1
    val vibrance: Float = 0f,        // 自然飽和度，-1..1
    val temperature: Float = 0f,     // 色溫，-1..1（正值偏暖）
    val tint: Float = 0f,            // 色調，-1..1
    /** Master Tone Curve 控制點（0..1 正規化，單調不減）；空陣列 = 線性不變。 */
    val curvePoints: List<Float> = emptyList(),
    /** R9 INT-03：R/G/B 分離曲線（selective port from Luna PR #12）。
     *  空陣列 = identity；舊配方 JSON 沒有這三個欄位時由 fromJsonString 補空。 */
    val redCurvePoints: List<Float> = emptyList(),
    val greenCurvePoints: List<Float> = emptyList(),
    val blueCurvePoints: List<Float> = emptyList()
) {
    fun toJsonString(): String {
        val o = JSONObject()
        o.put("exposure", exposure.toDouble())
        o.put("brightness", brightness.toDouble())
        o.put("contrast", contrast.toDouble())
        o.put("highlights", highlights.toDouble())
        o.put("shadows", shadows.toDouble())
        o.put("whites", whites.toDouble())
        o.put("blacks", blacks.toDouble())
        o.put("saturation", saturation.toDouble())
        o.put("vibrance", vibrance.toDouble())
        o.put("temperature", temperature.toDouble())
        o.put("tint", tint.toDouble())
        val arr = JSONArray()
        curvePoints.forEach { arr.put(it.toDouble()) }
        o.put("curvePoints", arr)
        o.put("redCurvePoints", channelArray(redCurvePoints))
        o.put("greenCurvePoints", channelArray(greenCurvePoints))
        o.put("blueCurvePoints", channelArray(blueCurvePoints))
        return o.toString()
    }

    private fun channelArray(points: List<Float>): JSONArray {
        val a = JSONArray()
        points.forEach { a.put(it.toDouble()) }
        return a
    }

    companion object {
        fun fromJsonString(json: String?): PostPrintTone {
            if (json.isNullOrBlank()) return PostPrintTone()
            return try {
                val o = JSONObject(json)
                val arr = o.optJSONArray("curvePoints")
                val points = if (arr != null) {
                    (0 until arr.length()).map { arr.optDouble(it, 0.0).toFloat() }
                } else {
                    emptyList()
                }
                fun channel(name: String): List<Float> {
                    val a = o.optJSONArray(name) ?: return emptyList()
                    return (0 until a.length()).map { a.optDouble(it, 0.0).toFloat() }
                }
                PostPrintTone(
                    exposure = o.optDouble("exposure", 0.0).toFloat(),
                    brightness = o.optDouble("brightness", 0.0).toFloat(),
                    contrast = o.optDouble("contrast", 0.0).toFloat(),
                    highlights = o.optDouble("highlights", 0.0).toFloat(),
                    shadows = o.optDouble("shadows", 0.0).toFloat(),
                    whites = o.optDouble("whites", 0.0).toFloat(),
                    blacks = o.optDouble("blacks", 0.0).toFloat(),
                    saturation = o.optDouble("saturation", 0.0).toFloat(),
                    vibrance = o.optDouble("vibrance", 0.0).toFloat(),
                    temperature = o.optDouble("temperature", 0.0).toFloat(),
                    tint = o.optDouble("tint", 0.0).toFloat(),
                    curvePoints = points,
                    redCurvePoints = channel("redCurvePoints"),
                    greenCurvePoints = channel("greenCurvePoints"),
                    blueCurvePoints = channel("blueCurvePoints")
                )
            } catch (e: Throwable) {
                // 壞資料不該讓暗房崩潰；誠實退回中性（無色調）。
                PostPrintTone()
            }
        }
    }
}

/**
 * Post-Print Tone 的純運算核心。
 *
 * 運算順序（全部在 0..1 正規化 sRGB 上）：
 *  exposure gain → 黑/白場 → contrast → brightness → shadows → highlights
 *  → saturation/vibrance → temperature/tint → Master Tone Curve → clamp → 8-bit。
 *
 * [isNeutral] 為真時 [applyToPixels] / [applyToArgb] 直接回傳原值，
 * 保證「沒有調整」時零 Bitmap 複製、零品質損失。
 */
object PostPrintTonePolicy {

    private const val EPS = 1e-4f

    fun clampTone(t: PostPrintTone): PostPrintTone {
        fun c(v: Float, lo: Float, hi: Float) = v.coerceIn(lo, hi)
        // 曲線控制點：先限制合法範圍，再強制單調不減（避免反曲造成亮度反轉）。
        fun clampCurve(points: List<Float>): List<Float> {
            var prev = 0f
            return points.map { v ->
                val x = c(if (v.isNaN()) 0f else v, 0f, 1f)
                val y = max(x, prev)
                prev = y
                y
            }
        }
        val points = clampCurve(t.curvePoints)
        return t.copy(
            exposure = c(sanitize(t.exposure), -2f, 2f),
            brightness = c(sanitize(t.brightness), -1f, 1f),
            contrast = c(sanitize(t.contrast), -1f, 1f),
            highlights = c(sanitize(t.highlights), -1f, 1f),
            shadows = c(sanitize(t.shadows), -1f, 1f),
            whites = c(sanitize(t.whites), -1f, 1f),
            blacks = c(sanitize(t.blacks), -1f, 1f),
            saturation = c(sanitize(t.saturation), -1f, 1f),
            vibrance = c(sanitize(t.vibrance), -1f, 1f),
            temperature = c(sanitize(t.temperature), -1f, 1f),
            tint = c(sanitize(t.tint), -1f, 1f),
            curvePoints = points,
            redCurvePoints = clampCurve(t.redCurvePoints),
            greenCurvePoints = clampCurve(t.greenCurvePoints),
            blueCurvePoints = clampCurve(t.blueCurvePoints)
        )
    }

    private fun sanitize(v: Float): Float = if (v.isNaN() || v.isInfinite()) 0f else v

    /** 均勻直線（或空）視為不變曲線，避免為「看起來有曲線其實沒調」做無謂運算。 */
    private fun isIdentityCurve(points: List<Float>): Boolean {
        if (points.isEmpty()) return true
        if (points.size == 1) return abs(points[0] - 0.5f) <= EPS
        val n = points.size - 1
        return points.indices.all { i -> abs(points[i] - i.toFloat() / n.toFloat()) <= EPS }
    }

    fun isNeutral(t: PostPrintTone): Boolean {
        val c = clampTone(t)
        return abs(c.exposure) <= EPS && abs(c.brightness) <= EPS &&
            abs(c.contrast) <= EPS && abs(c.highlights) <= EPS &&
            abs(c.shadows) <= EPS && abs(c.whites) <= EPS &&
            abs(c.blacks) <= EPS && abs(c.saturation) <= EPS &&
            abs(c.vibrance) <= EPS && abs(c.temperature) <= EPS &&
            abs(c.tint) <= EPS && isIdentityCurve(c.curvePoints) &&
            isIdentityCurve(c.redCurvePoints) && isIdentityCurve(c.greenCurvePoints) &&
            isIdentityCurve(c.blueCurvePoints)
    }

    /**
     * 由控制點建立 256 級 LUT；空 / 線性曲線回傳嚴格 identity（lut[i] == i）。
     * 輸出保證單調不減，避免色調曲線造成亮度反轉。
     */
    fun curveLut(points: List<Float>): IntArray {
        val lut = IntArray(256) { it }
        if (points.isEmpty() || isIdentityCurve(points)) return lut
        val p = clampTone(PostPrintTone(curvePoints = points)).curvePoints
        if (p.size < 2) return lut
        val n = p.size - 1
        for (i in 0..255) {
            val x = i.toFloat() / 255f * n
            val i0 = x.toInt().coerceIn(0, n)
            val i1 = min(i0 + 1, n)
            val f = x - i0
            val v = p[i0] + (p[i1] - p[i0]) * f
            lut[i] = (v * 255f).roundToInt().coerceIn(0, 255)
        }
        // 單調化
        for (i in 1..255) {
            if (lut[i] < lut[i - 1]) lut[i] = lut[i - 1]
        }
        return lut
    }

    fun applyToPixels(src: IntArray, tone: PostPrintTone): IntArray {
        if (isNeutral(tone)) return src.copyOf()
        val t = clampTone(tone)
        // R9 INT-03：Master 先作用於三通道，再各自套 R/G/B 分離曲線。
        // 四條曲線都由同一個 256 級單調 LUT 產生，Preview 與 Export 共用此純函式。
        val lut = curveLut(t.curvePoints)
        val lutR = curveLut(t.redCurvePoints)
        val lutG = curveLut(t.greenCurvePoints)
        val lutB = curveLut(t.blueCurvePoints)
        val gain = 2f.pow(t.exposure)
        val bp = t.blacks * 0.25f
        val wp = 1f - t.whites * 0.25f
        val denom = (wp - bp).let { if (abs(it) < EPS) 1f else it }
        val contrastFactor = 1f + t.contrast
        val out = IntArray(src.size)
        for (idx in src.indices) {
            val px = src[idx]
            val alpha = (px shr 24) and 0xff
            var r = ((px shr 16) and 0xff) / 255f
            var g = ((px shr 8) and 0xff) / 255f
            var b = (px and 0xff) / 255f

            // 1) 曝光 + 黑/白場
            r = (r * gain - bp) / denom
            g = (g * gain - bp) / denom
            b = (b * gain - bp) / denom
            // 2) 對比
            r = 0.5f + (r - 0.5f) * contrastFactor
            g = 0.5f + (g - 0.5f) * contrastFactor
            b = 0.5f + (b - 0.5f) * contrastFactor
            // 3) 亮度（加法，之後統一 clamp）
            r += t.brightness; g += t.brightness; b += t.brightness
            // 4) 陰影（暗部權重較高）/ 高光（亮部權重較高）
            if (t.shadows != 0f) {
                r += t.shadows * (1f - clamp01(r)).let { it * it }
                g += t.shadows * (1f - clamp01(g)).let { it * it }
                b += t.shadows * (1f - clamp01(b)).let { it * it }
            }
            if (t.highlights != 0f) {
                r += t.highlights * clamp01(r).let { it * it }
                g += t.highlights * clamp01(g).let { it * it }
                b += t.highlights * clamp01(b).let { it * it }
            }
            // 5) 飽和度 / 自然飽和度（以 Rec.709 luma 為中心）
            r = clamp01(r); g = clamp01(g); b = clamp01(b)
            if (t.saturation != 0f || t.vibrance != 0f) {
                val luma = 0.2126f * r + 0.7152f * g + 0.0722f * b
                val chroma = max(r, max(g, b)) - min(r, min(g, b))
                val factor = (1f + t.saturation + t.vibrance * (1f - clamp01(chroma)))
                    .coerceAtLeast(0f)
                r = luma + (r - luma) * factor
                g = luma + (g - luma) * factor
                b = luma + (b - luma) * factor
            }
            // 6) 色溫 / 色調（顯示域偏移，非實體色溫轉換）
            if (t.temperature != 0f || t.tint != 0f) {
                r += t.temperature * 0.08f - t.tint * 0.02f
                g += t.tint * 0.08f
                b -= t.temperature * 0.08f + t.tint * 0.02f
            }
            // 7) Master Tone Curve + R/G/B 分離曲線 + clamp + 8-bit
            val mr = lut[toByteIndex(r)]
            val mg = lut[toByteIndex(g)]
            val mb = lut[toByteIndex(b)]
            val ro = lutR[mr]
            val go = lutG[mg]
            val bo = lutB[mb]
            out[idx] = (alpha shl 24) or (ro shl 16) or (go shl 8) or bo
        }
        return out
    }

    fun applyToArgb(px: Int, tone: PostPrintTone): Int {
        if (isNeutral(tone)) return px
        return applyToPixels(intArrayOf(px), tone)[0]
    }

    private fun clamp01(v: Float): Float = v.coerceIn(0f, 1f)
    private fun toByteIndex(v: Float): Int = (clamp01(v) * 255f).roundToInt().coerceIn(0, 255)
}
