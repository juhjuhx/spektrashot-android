package com.spektrashoot.app.camera

/**
 * R9.8-C3-04 (V13) — 切到手動時的起始值。
 *
 * ## 這個型別修的是什麼
 *
 * 舊版用能力區間的下限當起始值：
 *
 * ```kotlin
 * val isoSeed = caps?.isoRange?.first        // 100
 * val expSeed = caps?.exposureTimeRangeNs?.first  // 1000ns = 1/1000000 秒
 * ```
 *
 * 1000ns 不是「保守的起始值」，它是**硬體能給的最短曝光**。在正常室內
 * 光線下，這個組合幾乎必然嚴重欠曝 —— 使用者切到手動、按快門、拿到一張
 * 近乎全黑的照片，然後合理地認為「手動模式壞了」。
 *
 * 下限是能力邊界，不是合理的曝光。這兩件事被混為一談。
 *
 * ## 三層來源，依可信度排序
 *
 * 1. **實測的 Auto Exposure 結果**（`Source.MEASURED`）：上一次自動曝光
 *    真的用了 ISO 800 / 1/60 秒，那就是這台相機在當前光線下算出來的答案。
 *    使用者切到手動通常是為了微調，起點就該在那裡。
 * 2. **明確標示的預設**（`Source.DEFAULT`）：沒有任何實測時用一個「像話」
 *    的組合，並且**在 UI 上標明它是預設**，不冒充量測。
 * 3. **能力下限**（`Source.CAPABILITY_FLOOR`）：連預設都落不進能力範圍
 *    （例如區間極窄的裝置）時才退回下限，並說明原因。
 *
 * ## 不變式
 *
 * - 起始值一律標成 `CONFIRMED = false`。它是起點，不是硬體量測。
 * - 一律夾進真實能力範圍。超出範圍的值會讓滑杆停在顯示不出來的位置。
 * - 絕不把 `DEFAULT` 講成 `MEASURED`。兩者在使用者眼中的意義完全不同。
 */
object ManualStartValuePolicy {

  /** 起始值的來源。UI 必須照這個顯示，不能一律講成「量測值」。 */
  enum class Source {
    /** 來自一次真實的自動曝光結果。 */
    MEASURED,

    /** 我們挑的合理預設，不是這台相機量出來的。 */
    DEFAULT,

    /** 預設也落不進能力範圍，只能退回下限。 */
    CAPABILITY_FLOOR
  }

  /**
   * 一次自動曝光的觀測值。
   *
   * @param iso 硬體回報的 SENSOR_SENSITIVITY
   * @param exposureTimeNs 硬體回報的 SENSOR_EXPOSURE_TIME
   */
  data class AeObservation(val iso: Int, val exposureTimeNs: Long)

  /**
   * 起始值。
   *
   * @param confirmed 一律 false —— 這是起點，不是確認值
   * @param explanation 給使用者看的一句話，說明這個值從哪來
   */
  data class StartValue(
    val iso: Int,
    val exposureTimeNs: Long,
    val source: Source,
    val confirmed: Boolean = false,
    val explanation: String
  )

  /**
   * 常見的合理預設：ISO 400、1/60 秒。
   *
   * 為什麼是這組：室內一般照明下，多數手機在 ISO 400 / 1/60 能得到可用的
   * 曝光；它既不貼近下限（會全黑），也不貼近上限（會滿是雜訊）。
   * 這是一個**工程判斷**，不是量測結果 —— 所以它永遠標成 DEFAULT。
   */
  const val DEFAULT_ISO = 400
  const val DEFAULT_EXPOSURE_TIME_NS = 16_666_667L // 1/60 秒

  /**
   * 算出起始值。
   *
   * @param caps 這台相機的手動能力；null 時回 null（呼叫端不該顯示手動 UI）
   * @param observation 最近一次可信的自動曝光結果；沒有就傳 null
   */
  fun resolve(
    caps: ManualCameraCapabilities?,
    observation: AeObservation? = null
  ): StartValue? {
    val isoRange = caps?.isoRange ?: return null
    val exposureRange = caps?.exposureTimeRangeNs ?: return null

    // ── 第一層：實測值 ──
    //
    // 即使有實測值也要夾進範圍：換鏡頭後能力可能不同，而實測值可能來自
    // 另一顆鏡頭。夾限時仍然標 MEASURED，因為起點本身是真的量到的，
    // 只是被能力邊界修剪過。
    if (observation != null &&
      observation.iso > 0 && observation.exposureTimeNs > 0L
    ) {
      val iso = observation.iso.coerceIn(isoRange.first, isoRange.last)
      val ns = observation.exposureTimeNs.coerceIn(exposureRange.first, exposureRange.last)
      val clamped = iso != observation.iso || ns != observation.exposureTimeNs
      return StartValue(
        iso = iso,
        exposureTimeNs = ns,
        source = Source.MEASURED,
        explanation = if (clamped) {
          "以上次自動曝光的實測值為起點（已夾進這顆鏡頭的能力範圍）"
        } else {
          "以上次自動曝光的實測值為起點"
        }
      )
    }

    // ── 第二層：合理預設 ──
    if (DEFAULT_ISO in isoRange && DEFAULT_EXPOSURE_TIME_NS in exposureRange) {
      return StartValue(
        iso = DEFAULT_ISO,
        exposureTimeNs = DEFAULT_EXPOSURE_TIME_NS,
        source = Source.DEFAULT,
        explanation = "以常見室內設定為起點（ISO $DEFAULT_ISO、1/60 秒）；這是預設值，不是這台相機的量測結果"
      )
    }

    // ── 第三層：能力下限 ──
    //
    // 只有在預設落不進範圍時才走這裡。這是誠實的退讓，不是理想解 ——
    // 所以說明文字要直說「這是硬體下限，可能需要調整」。
    val isoFloor = isoRange.first
    val nsFloor = exposureRange.first
    return StartValue(
      iso = isoFloor,
      exposureTimeNs = nsFloor,
      source = Source.CAPABILITY_FLOOR,
      explanation = "這顆鏡頭的能力範圍容不下常見設定，退回硬體下限" +
        "（ISO $isoFloor、${formatShutterForExplanation(nsFloor)}）；可能需要手動調整"
    )
  }

  /**
   * 最短曝光是否短到「幾乎必然欠曝」。
   *
   * 用來在 UI 上提示使用者：如果你把快門拉到最左邊，那不是「最保守」，
   * 那是「最短」。1/1000 秒以內就算。
   */
  fun isLikelyUnderexposed(exposureTimeNs: Long): Boolean =
    exposureTimeNs > 0L && exposureTimeNs < 1_000_000L // 短於 1/1000 秒

  private fun formatShutterForExplanation(nanos: Long): String = when {
    nanos <= 0L -> "—"
    nanos >= 1_000_000_000L -> String.format("%.1f 秒", nanos / 1_000_000_000.0)
    else -> String.format("1/%.0f 秒", 1_000_000_000.0 / nanos)
  }
}
