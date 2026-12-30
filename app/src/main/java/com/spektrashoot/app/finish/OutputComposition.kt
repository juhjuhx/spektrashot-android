package com.spektrashoot.app.finish

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.util.Log
import com.spektrashoot.app.model.FilmRecipe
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
 * Film Format 的職責分工：
 *  - 光學物理（片幅比例、顆粒尺度）由 Native 依 [FilmRecipe.filmFormatMm] 決定。
 *  - [FilmFormatPreset] 只決定「輸出畫面的構圖裁切」，例如 Half Frame 是
 *    2:3 的直立窄幅、6x7 是 6:7 的近方幅。兩者刻意分離。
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
        val preset = presetForRecipe(recipe)
        // R9.1：使用者選的輸出比例（獨立於 filmFormatMm 的物理片幅）。
        // C1-LIVE-PREVIEW：裁切不再在這裡另算。取景器 overlay、即時預覽視窗與
        // 成片都從 [cropSpecFor] 取得同一份 CropSpec（片幅 + 輸出比例合成結果），
        // 因此預覽畫幅與實際輸出的像素裁切不可能分岐。
        val cropSpec = cropSpecFor(recipe, source.width, source.height)
        val border = BorderStyle.fromId(recipe.borderStyle)
        val wantsBorder = border != BorderStyle.NONE
        val wantsDate = recipe.dateImprint
        val wantsEdge = recipe.filmEdge
        val wantsFrameNo = recipe.frameNumberOverlay && frameNumber > 0
        val wantsCrop = cropSpec.requiresCrop

        if (!wantsBorder && !wantsDate && !wantsEdge && !wantsFrameNo && !wantsCrop) {
            return source // 零成本路徑：配方沒有任何輸出修飾
        }

        // 1) 構圖裁切（非破壞：從 source 讀，寫到新 Bitmap）
        // 裁切矩形完全來自共用 CropSpec（先片幅再輸出比例的中間結果，已是最終矩形）。
        // 所有中間 Bitmap 記入 created，統一在繪製完成後各回收一次，避免
        // 重複 recycle 或在 drawBitmap 之前就回收來源。
        val created = mutableListOf<Bitmap>()
        var working = source
        if (cropSpec.requiresCrop) {
            val r = cropSpec.cropRect
            if (r.width > 0 && r.height > 0 &&
                (r.width != working.width || r.height != working.height)) {
                val next = Bitmap.createBitmap(working, r.left, r.top, r.width, r.height)
                created.add(next); working = next
            }
        }
        val cropped = working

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

        // 中間裁切 Bitmap 統一回收（out 有自己的像素，source 由呼叫端回收）。
        created.forEach { if (!it.isRecycled) it.recycle() }
        Log.d(
            TAG,
            "compose ${source.width}x${source.height} -> ${outW}x$outH " +
                "(preset=${preset.id} border=${border.id} edge=$wantsEdge date=$wantsDate)"
        )
        return out
    }

    /** 依配方推斷構圖比例；配方未指定時看 filmFormatMm。 */
    fun presetForRecipe(recipe: FilmRecipe): FilmFormatPreset {
        // Frame 比例直接由感光介質尺寸決定，這比使用者手動選更不容易錯。
        return when (val mm = recipe.filmFormatMm) {
            in 0.1f..20f -> FilmFormatPreset.HALF_FRAME
            in 20.1f..40f -> FilmFormatPreset.FRAME_35MM
            in 40.1f..60f -> FilmFormatPreset.MEDIUM_66
            in 60.1f..65f -> FilmFormatPreset.MEDIUM_645
            else -> FilmFormatPreset.MEDIUM_67
        }
    }

    /**
     * C1-LIVE-PREVIEW — 配方的權威裁切規格。
     *
     * 取景器 overlay（ViewfinderOverlay）、即時底片預覽（LiveFilmPreview）與
     * 成片 compose / 匯出都呼叫這一個入口，統一由
     * [CropSpec.calculate] → [AspectRatioPolicy.centerCropForAspect] 產出。
     * 不在任何一端重寫幾何，也不在 UI 端另算第二次裁切。
     */
    fun cropSpecFor(recipe: FilmRecipe, sourceWidth: Int, sourceHeight: Int): CropSpec {
        val preset = presetForRecipe(recipe)
        val option = AspectRatioPolicy.fromId(recipe.outputAspectRatio)
        return CropSpec.calculate(
            sourceWidth = sourceWidth,
            sourceHeight = sourceHeight,
            targetOption = option,
            filmFormatAspectW = if (preset == FilmFormatPreset.STOCK) 0f else preset.aspectW,
            filmFormatAspectH = if (preset == FilmFormatPreset.STOCK) 0f else preset.aspectH
        )
    }

    /**
     * A02 — preview / export 一致性檢查。
     *
     * Preview 端的 source 是 CameraManager.previewFrameWidth/Height（ImageAnalysis
     * 影格，例如 640×480），export 端是最終解碼的來源尺寸（例如 4000×3000）。
     * 兩者尺寸可以不同，但同一份 [cropSpecFor] 產生的 normalizedCropRect 必須在
     * [AspectRatioPolicy.CROP_EPSILON] 內一致 —— 這就是「預覽與輸出同一塊 sensor ROI」
     * 的可執行驗證。CameraX Preview ViewPort 只把同一 normalizedCropRect 縮放到
     * Preview stream 解析度，不會改寫來源照片位元組。
     */
    fun previewExportCropConsistent(
        previewSpec: CropSpec,
        exportSpec: CropSpec,
        tolerance: Float = AspectRatioPolicy.CROP_EPSILON
    ): Boolean {
        if (previewSpec.sourceWidth <= 0 || previewSpec.sourceHeight <= 0) return false
        if (exportSpec.sourceWidth <= 0 || exportSpec.sourceHeight <= 0) return false
        if (exportSpec.cropRect.width > exportSpec.sourceWidth ||
            exportSpec.cropRect.height > exportSpec.sourceHeight
        ) return false
        if (previewSpec.cropRect.width > previewSpec.sourceWidth ||
            previewSpec.cropRect.height > previewSpec.sourceHeight
        ) return false
        // AspectRatioPolicy 以整數像素取整；preview 影格（例如 640×480）每邊少於
        // 1px 的量化誤差換算成 normalized 約 1/480，必須納入容差，否則同一個
        // 食譜在不同解析度會被誤判為不一致。
        val allowed = tolerance +
            1f / previewSpec.sourceWidth.coerceAtMost(previewSpec.sourceHeight) +
            1f / exportSpec.sourceWidth.coerceAtMost(exportSpec.sourceHeight)
        val p = previewSpec.normalizedCropRect
        val e = exportSpec.normalizedCropRect
        return kotlin.math.abs(p.left - e.left) <= allowed &&
            kotlin.math.abs(p.top - e.top) <= allowed &&
            kotlin.math.abs(p.width - e.width) <= allowed &&
            kotlin.math.abs(p.height - e.height) <= allowed
    }

    /**
     * 中心裁切到指定片幅比例（保持最大可用面積，不變形）。
     *
     * R97-V8-T3 — 幾何一律委派給 [centerCropForAspect]。
     *
     * 這裡原本自己算了一份中心裁切，且 epsilon 用 0.01f，而
     * [AspectRatioPolicy.centerCrop] 用 0.0001f。後果是分歧區間寬達 1%：
     * 4030×4000 的來源在 1:1 片幅下，取景器導引顯示要裁、這裡卻原樣返回，
     * 成片比導引寬 30 像素。片幅預設（FilmFormatPreset）本來就是不同的
     * 產品概念 —— 它決定「這卷底片是什麼片幅」，保留；但**幾何**只有一份。
     */
    fun cropToAspect(source: Bitmap, preset: FilmFormatPreset): Bitmap {
        if (preset == FilmFormatPreset.STOCK) return source
        val rect = centerCropForAspect(source.width, source.height, preset.aspectW, preset.aspectH)
        if (rect.left == 0 && rect.top == 0 && rect.width == source.width && rect.height == source.height) {
            return source
        }
        return Bitmap.createBitmap(source, rect.left, rect.top, rect.width, rect.height)
    }

    /**
     * 純幾何：把 [srcW]×[srcH] 中心裁切成 [aspectW]:[aspectH]。
     *
     * 與 [AspectRatioPolicy.centerCrop] 共用同一套規則與同一個 epsilon，
     * 差別只在比例以浮點數傳入（片幅預設用 1f/1.414f 這種非整數比，
     * 無法用 [AspectRatioPolicy.Option] 表達）。裁切矩形保證落在來源內。
     */
    fun centerCropForAspect(srcW: Int, srcH: Int, aspectW: Float, aspectH: Float): AspectRatioPolicy.CropRect =
        AspectRatioPolicy.centerCropForAspect(srcW, srcH, aspectW, aspectH)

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
