package com.spektrashoot.app.finish

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.util.Log
import com.spektrashoot.app.model.CaptureAspectRatio
import com.spektrashoot.app.model.FilmRecipe
import com.spektrashoot.app.model.PaperAspectRatio
import com.spektrashoot.app.model.PaperFitMode
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * R8.3 輸出編排（Output Composition）。
 *
 * 為什麼不放在 Vulkan 光譜核心裡：
 *  Film Edge、日期印字、白/黑邊框、格號都**不是光學現象**。把它們塞進
 *  光譜顯影會導致：
 *    (1) 每次改邊框都要重跑全光譜顯影（數秒），
 *    (2) 邊框被當成負片面積參與 halation / grain 計算，數學上就錯，
 *    (3) Reprint 快取指紋被 UI 裝飾污染。
 *  所以這裡是獨立的「非破壞式」後處理：Native 只輸出乾淨的成片，
 *  邊框與印字在 Kotlin 端以 Canvas 疊上。
 *
 * 影像比例的職責分工：
 *  - 底片物理尺寸與顆粒尺度由 Native 依 [FilmRecipe.filmFormatMm] 決定。
 *  - 拍攝感光面裁切由 [CaptureAspectRatio] 與 CameraX ViewPort 決定。
 *  - 相紙比例與 Fit/Fill 由 [PaperAspectRatio]、[PaperFitMode] 決定，僅影響輸出編排。
 *  - [FilmFormatPreset] 保留舊配方相容映射，不作為感光面或相紙尺寸的唯一來源。
 */
object OutputComposition {

    private const val TAG = "SpektraOutputCompose"

    /** 支援的輸出構圖比例。 */
    enum class FilmFormatPreset(
        val id: String,
        val label: String,
        val aspectW: Float,
        val aspectH: Float
    ) {
        STOCK("stock", "原始比例", 0f, 0f),
        HALF_FRAME("half", "Half Frame 1:1.41", 1f, 1.414f),
        FRAME_35MM("35mm", "35mm 1:1.5", 1f, 1.5f),
        MEDIUM_645("645", "6x4.5", 4f, 5f),
        MEDIUM_66("6x6", "6x6", 1f, 1f),
        MEDIUM_67("6x7", "6x7", 6f, 7f);

        companion object {
            fun fromId(id: String?): FilmFormatPreset =
                values().firstOrNull { it.id == id } ?: STOCK
        }
    }

    /** 邊框樣式的可選值，對應 FilmRecipe.borderStyle。 */
    enum class BorderStyle(val id: String) {
        NONE("none"),
        WHITE("white"),
        BLACK("black"),
        FILM_GRAIN("film-grain");

        companion object {
            fun fromId(id: String?): BorderStyle =
                values().firstOrNull { it.id == id } ?: NONE
        }
    }

    /**
     * 對成片套用輸出編排。
     *
     * @param source Native 產生的乾淨成片（不會被修改；本函式建立新 Bitmap）
     * @param recipe 目前配方；決定邊框、日期、格號、構圖
     * @param captureTimeMs 拍攝時間，None 則用當前時間
     * @param frameNumber 起始格號；0 表示不顯示
     * @return 新的 Bitmap。若配方不需要任何修飾，**直接回傳 source**，
     *         呼叫方必須用 identity 判斷是否要 recycle。
     */
    fun compose(
        source: Bitmap,
        recipe: FilmRecipe,
        captureTimeMs: Long = System.currentTimeMillis(),
        frameNumber: Int = 0
    ): Bitmap {
        val paperAspect = PaperAspectRatio.fromId(recipe.paperAspectRatioId)
        val targetAspect = paperAspect.aspectRatioForSource(
            sourceWidth = source.width,
            sourceHeight = source.height,
            captureAspectRatioId = recipe.captureAspectRatioId,
            filmFormat = recipe.filmFormat
        )
        val fitMode = PaperFitMode.fromId(recipe.paperFitModeId)
        val currentAspect = source.width.toFloat() / source.height.toFloat()
        val wantsPaperLayout = targetAspect != null &&
            kotlin.math.abs(currentAspect - targetAspect) >= 0.001f
        val border = BorderStyle.fromId(recipe.borderStyle)
        val wantsBorder = border != BorderStyle.NONE
        val wantsDate = recipe.dateImprint
        val wantsEdge = recipe.filmEdge
        val wantsFrameNo = recipe.frameNumberOverlay && frameNumber > 0

        if (!wantsBorder && !wantsDate && !wantsEdge && !wantsFrameNo && !wantsPaperLayout) {
            return source // 零成本路徑：配方沒有任何輸出修飾
        }

        // 紙張 Fill 中心裁切；Fit 保留完整畫面並在紙張比例內留白。
        val cropped = when {
            !wantsPaperLayout -> source
            fitMode == PaperFitMode.FILL -> cropToAspect(source, targetAspect!!)
            else -> fitToAspect(source, targetAspect!!)
        }

        // 2) 邊框寬度：配方指定 > 0 就用指定值，否則依短邊比例給一個好看的值
        val shortSide = min(cropped.width, cropped.height)
        val baseBorder = if (recipe.borderWidthPx > 0) {
            recipe.borderWidthPx
        } else if (wantsBorder) {
            (shortSide * 0.035f).roundToInt().coerceAtLeast(8)
        } else 0

        // 3) Film Edge 需要上下額外空間放片邊資訊（廠牌、ISO、格號）
        val edgeH = if (wantsEdge) (shortSide * 0.045f).roundToInt().coerceAtLeast(18) else 0
        val padX = baseBorder
        val padTop = baseBorder + edgeH
        val padBottom = baseBorder + edgeH

        val outW = cropped.width + padX * 2
        val outH = cropped.height + padTop + padBottom

        val out = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)

        // 4) 底色：白邊/黑邊決定底板顏色；`none` 但仍要印字時用純黑
        val bgColor = when (border) {
            BorderStyle.WHITE -> Color.WHITE
            BorderStyle.BLACK, BorderStyle.FILM_GRAIN -> Color.BLACK
            BorderStyle.NONE -> Color.BLACK
        }
        canvas.drawColor(bgColor)

        if (border == BorderStyle.FILM_GRAIN && baseBorder > 0) {
            drawFilmGrainBorder(canvas, outW, outH, baseBorder, padTop, cropped.width, cropped.height)
        }

        val dst = Rect(padX, padTop, padX + cropped.width, padTop + cropped.height)
        canvas.drawBitmap(cropped, null, dst, Paint(Paint.FILTER_BITMAP_FLAG))

        val ink = if (border == BorderStyle.WHITE) Color.rgb(30, 30, 30) else Color.rgb(232, 232, 232)

        if (wantsEdge) {
            drawFilmEdge(canvas, outW, outH, edgeH, padTop, padBottom, ink, recipe, frameNumber)
        }

        if (wantsDate) {
            drawDateImprint(canvas, outW, outH, baseBorder, ink, recipe, captureTimeMs)
        }

        if (wantsFrameNo && !wantsEdge) {
            drawFrameNumber(canvas, outW, outH, baseBorder, ink, frameNumber)
        }

        if (cropped !== source) cropped.recycle()
        Log.d(
            TAG,
            "compose ${source.width}x${source.height} -> ${outW}x$outH " +
                "(paper=${paperAspect.id} fit=${fitMode.id} border=${border.id} edge=$wantsEdge date=$wantsDate)"
        )
        return out
    }

    /** 舊配方的實體底片比例對照；新配方使用獨立的 PaperAspectRatio。 */
    fun presetForRecipe(recipe: FilmRecipe): FilmFormatPreset {
        val key = recipe.filmFormat.lowercase(Locale.US).filter { it.isLetterOrDigit() }
        return when (key) {
            "half", "halfframe" -> FilmFormatPreset.HALF_FRAME
            "35mm", "135" -> FilmFormatPreset.FRAME_35MM
            "645", "6x45" -> FilmFormatPreset.MEDIUM_645
            "6x6" -> FilmFormatPreset.MEDIUM_66
            "6x7" -> FilmFormatPreset.MEDIUM_67
            else -> FilmFormatPreset.STOCK
        }
    }

    /** 中心裁切到指定構圖比例（保持最大可用面積，不變形）。 */
    fun cropToAspect(source: Bitmap, preset: FilmFormatPreset): Bitmap =
        if (preset == FilmFormatPreset.STOCK) source
        else cropToAspect(source, preset.aspectW / preset.aspectH)

    fun cropToAspect(source: Bitmap, targetAspect: Float): Bitmap {
        require(targetAspect.isFinite() && targetAspect > 0f)
        val current = source.width.toFloat() / source.height.toFloat()
        if (kotlin.math.abs(current - targetAspect) < 0.001f) return source

        return if (current > targetAspect) {
            val width = (source.height * targetAspect).roundToInt().coerceIn(1, source.width)
            val left = (source.width - width) / 2
            Bitmap.createBitmap(source, left, 0, width, source.height)
        } else {
            val height = (source.width / targetAspect).roundToInt().coerceIn(1, source.height)
            val top = (source.height - height) / 2
            Bitmap.createBitmap(source, 0, top, source.width, height)
        }
    }

    /** 完整保留來源像素，置中放入目標紙張比例的白色畫布。 */
    fun fitToAspect(source: Bitmap, targetAspect: Float): Bitmap {
        require(targetAspect.isFinite() && targetAspect > 0f)
        val current = source.width.toFloat() / source.height.toFloat()
        if (kotlin.math.abs(current - targetAspect) < 0.001f) return source

        val outputWidth: Int
        val outputHeight: Int
        if (current > targetAspect) {
            outputWidth = source.width
            outputHeight = (source.width / targetAspect).roundToInt().coerceAtLeast(source.height)
        } else {
            outputWidth = (source.height * targetAspect).roundToInt().coerceAtLeast(source.width)
            outputHeight = source.height
        }
        val output = Bitmap.createBitmap(outputWidth, outputHeight, Bitmap.Config.ARGB_8888)
        Canvas(output).apply {
            drawColor(Color.WHITE)
            drawBitmap(
                source,
                (outputWidth - source.width) / 2f,
                (outputHeight - source.height) / 2f,
                Paint(Paint.FILTER_BITMAP_FLAG)
            )
        }
        return output
    }

    private fun drawFilmEdge(
        canvas: Canvas,
        width: Int,
        height: Int,
        edgeH: Int,
        padTop: Int,
        padBottom: Int,
        ink: Int,
        recipe: FilmRecipe,
        frameNumber: Int
    ) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ink
            textSize = edgeH * 0.55f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        val margin = (edgeH * 0.6f)
        val topY = padTop - edgeH * 0.28f
        val bottomY = padTop + (height - padTop - padBottom) + edgeH * 0.72f

        val left = "SPEKTRASHOT · ${recipe.filmFormat} · ISO 400"
        canvas.drawText(left, margin, topY, paint)

        if (frameNumber > 0) {
            val label = String.format(Locale.US, "▸ %02d", frameNumber)
            val w = paint.measureText(label)
            canvas.drawText(label, width - margin - w, topY, paint)
        }

        // 下方片邊：模擬底片邊緣的製程文字
        paint.textSize = edgeH * 0.42f
        paint.typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
        val bottomLeft = "SPEKTRASHOT ${recipe.filmProfileId.uppercase(Locale.US)}"
        canvas.drawText(bottomLeft, margin, bottomY, paint)
        val right = String.format(Locale.US, "%dmm", recipe.filmFormatMm.roundToInt())
        canvas.drawText(right, width - margin - paint.measureText(right), bottomY, paint)
    }

    private fun drawFilmGrainBorder(
        canvas: Canvas,
        outW: Int,
        outH: Int,
        border: Int,
        padTop: Int,
        imgW: Int,
        imgH: Int
    ) {
        // 底片黑邊的類比質感：在邊框區域撒低對比雜點。
        val paint = Paint()
        val rnd = java.util.Random(0x5EEDL)
        val count = (outW * outH / 900).coerceIn(200, 6000)
        for (i in 0 until count) {
            val x = rnd.nextInt(outW)
            val y = rnd.nextInt(outH)
            val inImage = x >= border && x < border + imgW && y >= padTop && y < padTop + imgH
            if (inImage) continue
            val v = 18 + rnd.nextInt(40)
            paint.color = Color.rgb(v, v, v)
            canvas.drawRect(x.toFloat(), y.toFloat(), x + 1.6f, y + 1.6f, paint)
        }
    }

    private fun drawDateImprint(
        canvas: Canvas,
        outW: Int,
        outH: Int,
        border: Int,
        ink: Int,
        recipe: FilmRecipe,
        captureTimeMs: Long
    ) {
        val fmt = runCatching { SimpleDateFormat(recipe.dateFormat, Locale.US) }
            .getOrElse { SimpleDateFormat("yyyy-MM-dd", Locale.US) }
        val text = fmt.format(Date(captureTimeMs))

        // 傳統底片機的日期是橙紅色 LED 燒進底片，這裡保留那個特徵。
        val size = max(12f, outH * 0.032f)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = size
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            color = if (ink == Color.WHITE) Color.rgb(220, 90, 30) else Color.rgb(255, 150, 60)
            setShadowLayer(size * 0.12f, 0f, 0f, Color.BLACK)
        }
        val margin = max(border * 0.8f, outW * 0.015f)
        val y = outH - margin - size * 0.2f
        val w = paint.measureText(text)
        canvas.drawText(text, outW - margin - w, y, paint)
    }

    private fun drawFrameNumber(
        canvas: Canvas,
        outW: Int,
        outH: Int,
        border: Int,
        ink: Int,
        frameNumber: Int
    ) {
        val size = max(12f, outH * 0.03f)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ink
            textSize = size
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        val text = String.format(Locale.US, "%02d", frameNumber)
        val margin = max(border * 0.8f, outW * 0.015f)
        canvas.drawText(text, margin, outH - margin - size * 0.2f, paint)
    }

    /** 構圖比例對應的長寬比，供 UI 預覽框使用。 */
    fun aspectRatioFor(preset: FilmFormatPreset, fallbackW: Int, fallbackH: Int): Float {
        if (preset == FilmFormatPreset.STOCK) {
            return if (fallbackH > 0) fallbackW.toFloat() / fallbackH.toFloat() else 1f
        }
        return preset.aspectW / preset.aspectH
    }
}
