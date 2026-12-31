package com.spektrashoot.app.render

import android.graphics.Bitmap
import android.util.Log
import app.spektralab.engine.SpektraLabEngine
import com.spektrashoot.app.model.FilmRecipe
import java.io.File

/**
 * 代表單張影像的 SpektraLab 光譜渲染會話。
 * 負責設定底片/相紙/顆粒/光暈物理參數，並驅動 Vulkan Compute 管線。
 *
 * [sourceEncoding] 在開會話時由 ingress 固定（bitmap → SRGB_ENCODED；
 * LibRaw 線性 float → PROPHOTO_LINEAR），所有 applyRecipe* 路徑都把它寫進
 * `input_color_space` / `input_cctf_decoding`，配方本身不得覆寫。
 */
class SpectralSession(
    private val nativeSession: SpektraLabEngine.Session,
    val sourceWidth: Int,
    val sourceHeight: Int,
    val sourceEncoding: SourceEncoding = SourceEncoding.DEFAULT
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
        val json = recipe.toSpektraLabParamsJson(sourceEncoding)
        nativeSession.setParams(json)
        lastInvalidationJson = null
        lastInvalidationAsked = false
    }

    /**
     * U03b：把 render policy 決定的分帶執行設定送給 native。
     *
     * 三鍵（striped／strip_rows／strip_budget_bytes）在 native schema 皆為
     * `live`：走 `apply_live_delta`，不重建管線、不改動任何像素、不讓負片
     * 失效；因此不進配方 params JSON，也不碰 [lastInvalidationJson]。
     * OFF（[StripedExecutionPolicy.StripedExecution.striped] 為 false）時
     * 不送任何 delta —— 舊路徑的 native 預設完全不變。
     *
     * @return 是否真的送出 delta
     */
    fun applyStripedExecution(execution: StripedExecutionPolicy.StripedExecution): Boolean {
        check(!isClosed) { "Session 已關閉" }
        if (!execution.striped) return false
        return JniTransactionLock.withLock {
            try {
                nativeSession.setParams(execution.toDeltaJson())
                true
            } catch (t: Throwable) {
                Log.w(TAG, "applyStripedExecution 失敗: ${t.message}")
                false
            }
        }
    }

    // --- R8-F03 / P1-A：Native 失效資訊 -------------------------------------

    private var lastInvalidationJson: String? = null
    private var lastInvalidationAsked = false

    /**
     * 重新套用配方，同時取得 Native 對「這批參數是否讓負片失效」的權威回答。
     *
     * `spk_set_params` 的 out_json 是 `{"invalidated": ..., "params": {...}}`，
     * 這裡只取 `invalidated`。回傳 true 表示**不能**走 reprint，
     * 必須重跑完整底片顯影。
     */
    fun applyRecipeWithInvalidation(recipe: FilmRecipe): Boolean {
        check(!isClosed) { "Session 已關閉" }
        val json = recipe.toSpektraLabParamsJson(sourceEncoding)
        val reply = try {
            nativeSession.setParamsWithInvalidation(json)
        } catch (t: Throwable) {
            Log.w(TAG, "setParamsWithInvalidation 失敗，改用 setParams: ${t.message}")
            nativeSession.setParams(json)
            null
        }
        lastInvalidationJson = reply
        lastInvalidationAsked = true
        return parseInvalidated(reply)
    }

    /**
     * 取得「上一次 applyRecipe 之後，負片是否已失效」。
     *
     * 只有在已經問過 Native 的情況下才有答案；沒問過時回傳 false，
     * 讓呼叫端退回舊的 Kotlin 指紋判斷，而不是誤判成「一定失效」。
     */
    fun checkNativeInvalidation(): Boolean {
        if (isClosed) return true
        if (!lastInvalidationAsked) return false
        return parseInvalidated(lastInvalidationJson)
    }

    /** Native 回覆的原始 JSON，供診斷匯出使用。 */
    fun lastNativeInvalidationJson(): String? = lastInvalidationJson

    private fun parseInvalidated(json: String?): Boolean {
        if (json.isNullOrBlank()) return false
        return try {
            // 回覆很小且只取一個布林值，不為此引入 JSON 相依。
            val idx = json.indexOf("\"invalidated\"")
            if (idx < 0) return false
            val after = json.substring(idx)
            val colon = after.indexOf(':')
            if (colon < 0) return false
            val value = after.substring(colon + 1).trimStart()
            value.startsWith("true") || value.startsWith("1")
        } catch (t: Throwable) {
            Log.w(TAG, "invalidated 解析失敗: ${t.message}")
            false
        }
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
     * 若該 Session 尚無有效負片，Native 會拋出例外，回傳 null 讓呼叫端改走完整 render。
     */
    fun reprint(tier: String = "live"): Bitmap? {
        check(!isClosed) { "Session 已關閉" }
        // F-05：reprint 路徑同樣有 Reprint→Copy→End 交易，必須持有 JniTransactionLock。
        return JniTransactionLock.withLock {
            try {
                val dims = nativeSession.reprint(tier) ?: return@withLock null
                if (dims.size < 2) return@withLock null
                val w = dims[0]
                val h = dims[1]
                if (w <= 0 || h <= 0) {
                    nativeSession.renderEnd()
                    null
                } else {
                    copyCurrentResultToBitmap(w, h)
                }
            } catch (t: Throwable) {
                Log.w(TAG, "reprint 失敗，改用完整 render: ${t.message}")
                null
            }
        }
    }

    /**
     * 共用的 Bitmap 複製 (不呼叫 renderBegin)。
     * F-05：renderEnd() 必須在 JniTransactionLock 內呼叫，確保整個交易原子。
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
        // F-05：整個 Render→Copy→End 交易持有 process-level JniTransactionLock，
        // 防止其他 Session 在 renderBegin 與 copyArgbRange 之間插入自己的 renderBegin。
        return JniTransactionLock.withLock {
            try {
                val dims = nativeSession.renderBegin(tier) ?: return@withLock null
                val w = dims[0]
                val h = dims[1]
                if (w <= 0 || h <= 0) {
                    nativeSession.renderEnd()
                    null
                } else {
                    copyCurrentResultToBitmap(w, h)
                }
            } catch (e: Throwable) {
                Log.e(TAG, "renderTierToBitmap 異常: ${e.message}", e)
                // 若 renderBegin 成功但複製階段拋出，仍需釋放 result slot
                try { nativeSession.renderEnd() } catch (_: Throwable) {}
                null
            }
        }
    }

    /**
     * 直接由 Native 引擎以 4:4:4 高畫質串流輸出至指定 JPEG 檔案。
     * 自動寫入 sRGB ICC Profile 與 EXIF 標記。
     * @return [寬, 高, 渲染耗時ms, 總耗時ms]，若失敗回傳 null。
     */
    fun exportJpeg(targetFile: File, quality: Int = 95, tier: String = "full"): IntArray? {
        check(!isClosed) { "Session 已關閉" }
        // F-05：exportJpeg 寫入 process-global result slot（renderBegin/copy/end 交易）。
        // 整個 native exportJpeg 呼叫必須在 JniTransactionLock 內原子執行，
        // 防止平行 BatchDevelopmentCoordinator Session 交錯覆蓋彼此的輸出。
        return JniTransactionLock.withLock {
            try {
                val targetDir = targetFile.parentFile
                if (targetDir != null && !targetDir.exists()) targetDir.mkdirs()

                val stats = nativeSession.exportJpeg(targetFile.absolutePath, quality, 0, tier)
                if (stats != null && targetFile.exists() && targetFile.length() > 0) {
                    return@withLock stats
                }
            } catch (e: Throwable) {
                Log.e(TAG, "exportJpeg 失敗: ${e.message}", e)
            }
            return@withLock null
        }
    }

    /**
     * R97-C06：關閉必須與整個 Render→Copy→End 交易互斥。
     *
     * 原生 SessionBusyGuard 只在**單次** JNI 呼叫期間計數，交易中間的空隙
     * busyCalls == 0。若 close() 在那個空隙釋放 spk_session，之後的
     * renderEnd / copyArgbRange 就會對著已釋放的指標操作（use-after-free）。
     *
     * 因此關閉整段（重檢 isClosed、標記、釋放）都放進 JniTransactionLock，
     * 並在鎖內重檢，避免兩個執行緒同時通過檢查而重複釋放。
     */
    override fun close() {
        SessionClosePolicy.closeGuarded(
            // R97-C06: lambda，在鎖內求值。傳入已求值的 Boolean 會讓並發 close
            // 雙雙看到 false 而重複釋放原生資源。
            isClosed = { isClosed },
            markClosed = { _closed = true },
            releaseNative = {
                try {
                    nativeSession.close()
                } catch (e: Throwable) {
                    Log.w(TAG, "關閉 session 異常: ${e.message}")
                }
            }
        )
    }
}

