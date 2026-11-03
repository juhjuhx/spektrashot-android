package com.spektrashoot.app.library

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/**
 * R8.2 Contact Sheet 合成器。
 *
 * 這是「排版」不是「顯影」。它只讀已經渲染好的成片（processedAssetUri）或
 * 快取縮圖，**絕不** 重新執行 SpektraLab 的光譜計算 —— 一張 36 格的
 * Contact Sheet 若重跑 36 次全光譜顯影，會讓平板卡住數分鐘，
 * 而且結果與原本的成片不一致。
 *
 * 記憶體策略（見 R8-F06 / P1-B）：
 *  - 逐格解碼並套用 inSampleSize，任何時刻最多只有 1 張原尺寸 Bitmap 在記憶體。
 *  - 縮圖先畫進目標格子大小的 Bitmap，隨即 recycle 來源。
 *  - 最終畫布尺寸硬性上限 [MAX_SHEET_PIXELS]（約 50MP），超過即縮放。
 */
class ContactSheetCompositor(private val context: Context) {

    companion object {
        private const val TAG = "SpektraContactSheet"

        /** 輸出畫布的像素上限，避免 4x6 大圖在低階機種直接 OOM。 */
        const val MAX_SHEET_PIXELS = 50_000_000L

        /** 每格邊距與標籤高度（以縮圖尺寸為基準的比例）。 */
        private const val CELL_GAP_RATIO = 0.06f
        private const val LABEL_RATIO = 0.16f
        private const val HEADER_RATIO = 0.09f
    }

    /**
     * 合成一張 Contact Sheet。
     *
     * @param frames 依 Frame 順序排列的照片；`null` 的 photo 代表缺片，會畫成空格。
     * @param config 版式設定（欄、列、縮圖尺寸、要顯示哪些標籤）
     * @param sheetTitle 標頭主標題（通常是卷名）
     * @param filmLabel 標頭副標（底片名 + ISO）
     * @param outputFile 目標檔案，由呼叫方決定（建議放入 app 專屬外部目錄）
     */
    fun compose(
        frames: List<ContactSheetFrame>,
        config: ContactSheetConfig,
        sheetTitle: String,
        filmLabel: String,
        outputFile: File
    ): ContactSheetResult {
        val cols = config.columns.coerceIn(1, 12)
        val rows = config.rows.coerceIn(1, 12)
        val cell = config.thumbnailSizePx.coerceIn(64, 1200)

        val gap = (cell * CELL_GAP_RATIO).toInt().coerceAtLeast(2)
        val labelH = if (config.includeFrameNumber || config.includeDate) {
            (cell * LABEL_RATIO).toInt().coerceAtLeast(12)
        } else 0
        val headerH = (cell * HEADER_RATIO).toInt().coerceAtLeast(28)
        val pad = gap * 2

        val cellW = cell + gap * 2
        val cellH = cell + labelH + gap * 2
        var width = pad * 2 + cellW * cols
        var height = headerH + pad * 3 + cellH * rows

        // 硬性像素上限：等比縮到 MAX_SHEET_PIXELS 以內。
        val requested = width.toLong() * height.toLong()
        if (requested > MAX_SHEET_PIXELS) {
            val scale = kotlin.math.sqrt(MAX_SHEET_PIXELS.toDouble() / requested.toDouble())
            width = (width * scale).toInt().coerceAtLeast(320)
            height = (height * scale).toInt().coerceAtLeast(320)
            Log.i(TAG, "Contact sheet 縮放至 ${width}x$height（原始需求 ${requested}px）")
        }

        val sheet = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(sheet)
        canvas.drawColor(Color.WHITE)

        drawHeader(canvas, width, headerH, pad, sheetTitle, filmLabel, config, frames.size, cols * rows)

        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = max(9f, cell * 0.09f)
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
        }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = max(1f, cell * 0.006f)
            color = Color.argb(90, 0, 0, 0)
        }
        val emptyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.rgb(238, 238, 238)
        }
        val emptyText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(150, 150, 150)
            textSize = max(9f, cell * 0.12f)
            textAlign = Paint.Align.CENTER
        }

        val totalSlots = cols * rows
        for (slot in 0 until totalSlots) {
            val col = slot % cols
            val row = slot / cols
            val left = pad + col * cellW + gap
            val top = headerH + pad * 2 + row * cellH

            val frame = frames.getOrNull(slot)
            val photoRect = Rect(left, top, left + cell, top + cell)

            if (frame == null || frame.sourcePath == null) {
                canvas.drawRect(RectF(photoRect), emptyPaint)
                canvas.drawRect(RectF(photoRect), borderPaint)
                canvas.drawText(
                    frame?.frameLabel ?: "—",
                    photoRect.exactCenterX(),
                    photoRect.exactCenterY() + emptyText.textSize / 3,
                    emptyText
                )
            } else {
                drawThumbnail(canvas, frame.sourcePath, photoRect, borderPaint)
            }

            if (labelH > 0) {
                var tx = left.toFloat()
                val ty = (top + cell + labelH * 0.75f)
                if (config.includeFrameNumber) {
                    val label = frame?.frameLabel ?: "${slot + 1}"
                    canvas.drawText(label, tx, ty, textPaint)
                    tx += textPaint.measureText(label) + textPaint.textSize * 0.8f
                }
                if (config.includeDate && frame != null) {
                    val d = SimpleDateFormat("MM-dd", Locale.US).format(Date(frame.capturedAt))
                    canvas.drawText(d, tx, ty, textPaint)
                }
            }
        }

        outputFile.parentFile?.mkdirs()
        var ok = false
        FileOutputStream(outputFile).use { fos ->
            ok = sheet.compress(Bitmap.CompressFormat.JPEG, 92, fos)
        }
        sheet.recycle()

        Log.i(TAG, "Contact sheet -> ${outputFile.name} ${width}x$height ok=$ok")
        return ContactSheetResult(
            file = outputFile,
            width = width,
            height = height,
            slotCount = totalSlots,
            filledCount = frames.count { it.sourcePath != null },
            success = ok
        )
    }

    private fun drawHeader(
        canvas: Canvas,
        width: Int,
        headerH: Int,
        pad: Int,
        title: String,
        filmLabel: String,
        config: ContactSheetConfig,
        frameCount: Int,
        slotCount: Int
    ) {
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = headerH * 0.42f
            typeface = Typeface.create(Typeface.DEFAULT_BOLD, Typeface.BOLD)
        }
        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.DKGRAY
            textSize = headerH * 0.28f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
        }
        canvas.drawText(title, (pad * 2).toFloat(), headerH * 0.52f, titlePaint)

        val parts = mutableListOf<String>()
        if (config.includeFilmName && filmLabel.isNotBlank()) parts += filmLabel
        if (config.includeRollName) parts += "$frameCount/$slotCount frames"
        if (config.includeDate) {
            parts += SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        }
        if (parts.isNotEmpty()) {
            val sub = parts.joinToString("  ·  ")
            canvas.drawText(sub, (pad * 2).toFloat(), headerH * 0.86f, subPaint)
        }

        val rule = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            strokeWidth = max(1f, headerH * 0.04f)
        }
        canvas.drawLine(
            (pad * 2).toFloat(),
            headerH.toFloat(),
            (width - pad * 2).toFloat(),
            headerH.toFloat(),
            rule
        )
    }

    /** 解碼 -> 取樣 -> 逐格繪製，來源 Bitmap 立即回收。 */
    private fun drawThumbnail(canvas: Canvas, path: String, dest: Rect, borderPaint: Paint) {
        val file = File(path)
        if (!file.exists()) {
            canvas.drawRect(RectF(dest), borderPaint)
            return
        }
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, opts)
        val target = dest.width().coerceAtLeast(1)
        var sample = 1
        while (opts.outWidth / (sample * 2) >= target ||
            opts.outHeight / (sample * 2) >= target * 4
        ) {
            sample *= 2
        }
        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        val src = try {
            BitmapFactory.decodeFile(path, decodeOpts)
        } catch (e: OutOfMemoryError) {
            Log.w(TAG, "縮圖解碼 OOM: $path")
            null
        }
        if (src == null) {
            canvas.drawRect(RectF(dest), borderPaint)
            return
        }

        // 等比置中裁切，保持格子比例一致，不讓直幅照片被壓扁。
        val srcRatio = src.width.toFloat() / src.height.toFloat()
        val dstRatio = dest.width().toFloat() / dest.height().toFloat()
        val srcRect: Rect
        if (srcRatio > dstRatio) {
            val w = (src.height * dstRatio).toInt().coerceAtLeast(1)
            val x = (src.width - w) / 2
            srcRect = Rect(x, 0, x + w, src.height)
        } else {
            val h = (src.width / dstRatio).toInt().coerceAtLeast(1)
            val y = (src.height - h) / 2
            srcRect = Rect(0, y, src.width, y + h)
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(src, srcRect, dest, paint)
        canvas.drawRect(RectF(dest), borderPaint)
        src.recycle()
    }
}

/** 單格資料：sourcePath 為 null 表示缺片。 */
data class ContactSheetFrame(
    val frameNumber: Int,
    val sourcePath: String?,
    val capturedAt: Long
) {
    val frameLabel: String
        get() = String.format(Locale.US, "%02d", frameNumber)
}

data class ContactSheetResult(
    val file: File,
    val width: Int,
    val height: Int,
    val slotCount: Int,
    val filledCount: Int,
    val success: Boolean
) {
    val missingCount: Int get() = slotCount - filledCount
    fun toUri(): Uri = Uri.fromFile(file)
}
