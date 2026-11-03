package com.spektrashoot.app.render

import android.graphics.Bitmap
import android.util.Log
import app.spektralab.engine.SpektraLabEngine
import com.spektrashoot.app.model.FilmRecipe
import java.io.File

/**
 * 代表單張影像的 SpektraLab 光譜渲染會話。
 * 負責設定底片/相紙/顆粒/光暈物理參數，並驅動 Vulkan Compute 管線。
 */
class SpectralSession(
    private val nativeSession: SpektraLabEngine.Session,
    val sourceWidth: Int,
    val sourceHeight: Int
) : AutoCloseable {

    companion object {
        private const val TAG = "SpectralSession"
    }

    private var _closed = false
    val isClosed: Boolean get() = _closed

    /**
     * 套用光譜底片配方參數至 C++ 核心。
     */
    fun applyRecipe(recipe: FilmRecipe) {
        check(!isClosed) { "Session 已關閉" }
        val json = recipe.toSpektraLabParamsJson()
        nativeSession.setParams(json)
    }

    /**
     * 執行沖印放大機曝光與濾鏡計算 (spk_solve)。
     */
    fun solve(target: String = "both"): String? {
        check(!isClosed) { "Session 已關閉" }
        return try {
            nativeSession.solve(target)
        } catch (e: Throwable) {
            Log.w(TAG, "solve 失敗: ${e.message}")
            null
        }
    }

    /**
     * 回傳上一次渲染的 Trace JSON (trace_id, stage timing, output dimensions, status)。
     */
    fun lastTraceJson(): String? {
        check(!isClosed) { "Session 已關閉" }
        return try {
            nativeSession.getLastTrace()
        } catch (e: Throwable) {
            Log.w(TAG, "lastTraceJson 失敗: ${e.message}")
            null
        }
    }

    /**
     * 渲染 "live" 快速預覽 tier (預設長邊約 1600px)。
     * 回傳 ARGB_8888 Bitmap。
     */
    fun renderLive(): Bitmap? {
        return renderTierToBitmap("live")
    }

    /**
     * 使用 reprint 路徑 (重用已快取的負片，僅重新沖印)。
     * nativeReprint 將結果存入 global result slot，此處直接複製，不重跑 spk_render。
     */
    fun reprint(tier: String = "live"): Bitmap? {
        check(!isClosed) { "Session 已關閉" }
        val dims = nativeSession.reprint(tier)
        if (dims == null || dims.size < 2) return null
        val w = dims[0]
        val h = dims[1]
        if (w <= 0 || h <= 0) return null
        return copyCurrentResultToBitmap(w, h)
    }

    /**
     * 共用的 Bitmap 複製 (不呼叫 renderBegin)。
     */
    private fun copyCurrentResultToBitmap(w: Int, h: Int): Bitmap? {
        try {
            val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val chunkRows = 256.coerceAtMost(h)
            val buffer = IntArray(w * chunkRows)
            var row = 0
            while (row < h) {
                val currentChunk = chunkRows.coerceAtMost(h - row)
                val expectedPixels = currentChunk * w
                val copiedCount = nativeSession.copyArgbRange(buffer, row, currentChunk)
                if (copiedCount <= 0 || copiedCount < expectedPixels) {
                    Log.e(TAG, "copyCurrentResultToBitmap: partial copy at row $row (expected $expectedPixels, got $copiedCount)")
                    return null
                }
                bitmap.setPixels(buffer, 0, w, 0, row, w, currentChunk)
                row += currentChunk
            }
            return bitmap
        } catch (e: Throwable) {
            Log.e(TAG, "copyCurrentResultToBitmap 異常: ${e.message}", e)
            return null
        } finally {
            nativeSession.renderEnd()
        }
    }

    /**
     * 渲染 "preview" 中等品質 tier (預設長邊約 3400px)。
     */
    fun renderPreview(): Bitmap? {
        return renderTierToBitmap("preview")
    }

    /**
     * 渲染 "full" 原解析度 tier 為 Bitmap。
     */
    fun renderFull(): Bitmap? {
        return renderTierToBitmap("full")
    }

    private fun renderTierToBitmap(tier: String): Bitmap? {
        check(!isClosed) { "Session 已關閉" }
        val dims = nativeSession.renderBegin(tier) ?: return null
        val w = dims[0]
        val h = dims[1]
        if (w <= 0 || h <= 0) {
            nativeSession.renderEnd()
            return null
        }

        try {
            val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val chunkRows = 256.coerceAtMost(h)
            val buffer = IntArray(w * chunkRows)

            var row = 0
            while (row < h) {
                val currentChunk = chunkRows.coerceAtMost(h - row)
                val expectedPixels = currentChunk * w
                val copiedCount = nativeSession.copyArgbRange(buffer, row, currentChunk)
                if (copiedCount <= 0) {
                    Log.e(TAG, "renderTierToBitmap: copyArgbRange failed at row $row (expected $expectedPixels px, got $copiedCount)")
                    return null
                }
                if (copiedCount < expectedPixels) {
                    Log.e(TAG, "renderTierToBitmap: partial copy at row $row (expected $expectedPixels px, got $copiedCount)")
                    return null
                }

                bitmap.setPixels(buffer, 0, w, 0, row, w, currentChunk)
                row += currentChunk
            }
            return bitmap
        } catch (e: Throwable) {
            Log.e(TAG, "renderTierToBitmap 異常: ${e.message}", e)
            return null
        } finally {
            nativeSession.renderEnd()
        }
    }

    /**
     * 直接由 Native 引擎以 4:4:4 高畫質串流輸出至指定 JPEG 檔案。
     * 自動寫入 sRGB ICC Profile 與 EXIF 標記。
     * @return [寬, 高, 渲染耗時ms, 總耗時ms]，若失敗回傳 null。
     */
    fun exportJpeg(targetFile: File, quality: Int = 95, tier: String = "full"): IntArray? {
        check(!isClosed) { "Session 已關閉" }
        try {
            val targetDir = targetFile.parentFile
            if (targetDir != null && !targetDir.exists()) targetDir.mkdirs()

            val stats = nativeSession.exportJpeg(targetFile.absolutePath, quality, 0, tier)
            if (stats != null && targetFile.exists() && targetFile.length() > 0) {
                return stats
            }
        } catch (e: Throwable) {
            Log.e(TAG, "exportJpeg 失敗: ${e.message}", e)
        }
        return null
    }

    override fun close() {
        if (!isClosed) {
            _closed = true
            try {
                nativeSession.close()
            } catch (e: Throwable) {
                Log.w(TAG, "關閉 session 異常: ${e.message}")
            }
        }
    }
}

