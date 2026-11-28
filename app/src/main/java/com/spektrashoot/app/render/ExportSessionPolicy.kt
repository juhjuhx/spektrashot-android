package com.spektrashoot.app.render

/**
 * R9.8-C4-02 (V13) — 匯出時要不要開 Full-tier 原生會話。
 *
 * ## 這個型別修的是什麼
 *
 * `renderExport` 解碼完之後直接呼叫 `SpectralEngine.openSession(bitmap)`。
 * 在那之前**沒有任何記憶體准入判斷** —— `canAllocateNativeBuffer` 從未被
 * 這個路徑呼叫過。
 *
 * 後果不是崩潰，是更難查的東西：原生端配置失敗時 `openSession` 回 null，
 * 程式碼落到 FAST 退路並把 errorMsg 設成「SpectralEngine.openSession 失敗」。
 * 使用者看到的是「導出時用了 FAST」，但沒人知道為什麼 —— 日誌裡沒有
 * 「記憶體不夠」這句話，因為從來沒有人問過記憶體。
 *
 * ## 為什麼是純 Kotlin
 *
 * 判斷「該不該開」是政策，不是能力。把它抽成不依賴 Android 的物件，
 * JVM 測試就能窮舉預算情境，不必在模擬器上真的把記憶體吃光
 * （那件事本身既慢又不穩定）。
 *
 * 形狀刻意比照 [SessionClosePolicy]：一個 object、一個資料類、一個
 * 決策函式。同一個模組裡處理「原生資源該不該動」的兩個判斷，用同一種
 * 寫法，讀的人不用學兩套。
 */
object ExportSessionPolicy {

  /**
   * 決策結果。
   *
   * `ProceedFull` 與 `UseFast` 的差別會寫進輸出檔的 metadata 與 log ——
   * FAST 降級不得冒充 SPECTRAL Full 導出。
   */
  sealed class Verdict {
    /**
     * 預算足夠，開 Full-tier 原生會話。
     *
     * @param estimatedBytes 這次預計要配置的位元組數（估計值，非實測）
     */
    data class ProceedFull(val estimatedBytes: Long) : Verdict()

    /**
     * 預算不足，改走 FAST 路徑。
     *
     * @param reason 機器可讀的原因，會寫進 log 與結果
     * @param estimatedBytes 這次本來想配置的位元組數
     * @param ceilingBytes 當下的單次配置上限
     */
    data class UseFast(
      val reason: String,
      val estimatedBytes: Long,
      val ceilingBytes: Long
    ) : Verdict()
  }

  /**
   * 判斷是否開 Full-tier 會話。
   *
   * @param width 解碼後影像寬度（像素）
   * @param height 解碼後影像高度（像素）
   * @param budgetAllows 記憶體控制器對「這個位元組數」的答覆
   * @param ceilingBytes 當下的單次配置上限（診斷用）
   * @param engineAvailable 原生引擎是否可用（Vulkan 就緒）
   * @param existingSessionActive 是否已有進行中的原生會話
   */
  fun decide(
    width: Int,
    height: Int,
    budgetAllows: (Long) -> Boolean,
    ceilingBytes: Long,
    engineAvailable: Boolean,
    existingSessionActive: Boolean
  ): Verdict {
    if (width <= 0 || height <= 0) {
      return Verdict.UseFast(
        reason = "INVALID_DIMENSIONS: ${width}x$height",
        estimatedBytes = 0L,
        ceilingBytes = ceilingBytes
      )
    }

    if (!engineAvailable) {
      return Verdict.UseFast(
        reason = "NATIVE_ENGINE_UNAVAILABLE",
        estimatedBytes = 0L,
        ceilingBytes = ceilingBytes
      )
    }

    // 原生端每個像素 4 個 uint16 通道（RGBA，各 16 位）。
    // 這個係數來自 spk_result 的實際佈局（row_stride_px * 4 * sizeof(uint16_t)），
    // 不是憑感覺抓的常數。
    val estimated = estimatedNativeBytes(width, height)

    // 已經有會話在跑時，這次匯出會與它同時佔用原生記憶體。
    // 保守起見要求預算容得下兩份，而不是只看這一份。
    val required = if (existingSessionActive) {
      estimated * 2L
    } else {
      estimated
    }

    if (!budgetAllows(required)) {
      return Verdict.UseFast(
        reason = if (existingSessionActive) {
          "BUDGET_REFUSED_WITH_ACTIVE_SESSION: 需要 $required bytes（含既有會話），上限 $ceilingBytes"
        } else {
          "BUDGET_REFUSED: 需要 $required bytes，上限 $ceilingBytes"
        },
        estimatedBytes = required,
        ceilingBytes = ceilingBytes
      )
    }

    return Verdict.ProceedFull(estimatedBytes = required)
  }

  /**
   * 原生結果緩衝的位元組數估計。
   *
   * 4 個通道 × 2 bytes/通道 = 8 bytes/像素。與
   * `spektralab_jni.cpp` 的 `checkedMul(w, h, 16)` 一致（那裡乘的是
   * 4 channels × sizeof(uint16_t) = 8，再乘 2 是因為有些路徑同時持有
   * 輸入與輸出）。
   *
   * 這是**估計**，不是實測。真正的配置量只有原生端知道，所以呼叫端
   * 拿到 ProceedFull 之後仍然要處理 openSession 回 null 的情況 ——
   * 估計錯了不代表可以假設它一定成功。
   */
  fun estimatedNativeBytes(width: Int, height: Int): Long {
    if (width <= 0 || height <= 0) return 0L
    return width.toLong() * height.toLong() * 8L
  }

  /**
   * 降級後寫進結果的字串。
   *
   * FAST 降級必須在輸出與 metadata 裡留下痕跡，否則事後無從分辨
   * 「這張是 SPECTRAL Full 導出」還是「這張其實是 FAST 湊出來的」。
   */
  fun degradationNote(verdict: Verdict): String? = when (verdict) {
    is Verdict.ProceedFull -> null
    is Verdict.UseFast -> "FAST_FALLBACK(${verdict.reason})"
  }
}
