package com.spektrashoot.app.camera

/**
 * R9.8-C3-05 (V13) — 預覽要不要跟著手動值走。
 *
 * ## 這個型別修的是什麼
 *
 * 到 C3-04 為止，手動設定只影響**下一次拍照**。使用者在預覽裡看到的
 * 永遠是自動曝光的畫面，按快門卻得到手動曝光的結果 —— 預覽與成片
 * 不一致。這是相機 App 最基本的一致性要求。
 *
 * ## 為什麼不能無條件套用
 *
 * 預覽是連續的：要維持 30fps，每幀最多 33ms。使用者把快門拉到 1/3 秒
 * （333ms）時，把 `SENSOR_EXPOSURE_TIME` 直接套到預覽上會發生兩件事之一：
 *
 * 1. 相機 HAL 拒絕這個組合，整個 session 重建失敗 → 黑畫面。
 * 2. HAL 接受但每幀要等 333ms → 預覽掉到 3fps，操作起來像當機。
 *
 * 兩種結果都比「預覽維持自動、只有成片用手動」更糟。所以這裡的規則是
 * **分開判斷**：曝光太長就只套對焦，並誠實回報預覽沒有套用曝光。
 *
 * ## 對焦為什麼可以無條件套
 *
 * `CONTROL_AF_MODE_OFF` + `LENS_FOCUS_DISTANCE` 不會影響幀率 —— 它只是
 * 把鏡頭固定在一個位置。這正是手動對焦使用者要的所見即所得。
 *
 * ## 與 AeObservationRecorder 的關係
 *
 * 一旦預覽套了 `CONTROL_AE_MODE_OFF`，AE 就不再收斂，記錄器也收不到
 * 新的可信值。這是預期行為：使用者已經離開自動模式，不需要新測光。
 * 切回 AUTO 時會重新綁定，AE 恢復。
 */
object PreviewManualPolicy {

  /**
   * 預覽能接受的曝光上限：1/30 秒。
   *
   * 30fps 的每幀預算是 33.3ms，取 1/30 秒正好是那個預算。比這更長的
   * 曝光必然拖慢預覽。
   */
  const val PREVIEW_MAX_EXPOSURE_NS = 33_333_333L

  /**
   * 預覽要套用的鍵。
   *
   * @param applyExposure 是否把手動曝光套到預覽
   * @param applyFocus 是否把手動對焦套到預覽
   * @param reason 說明為什麼某一項沒有套用；兩項都套用時為 null
   */
  data class Plan(
    val applyExposure: Boolean,
    val iso: Int?,
    val exposureTimeNs: Long?,
    val applyFocus: Boolean,
    val focusDiopters: Float?,
    val reason: String?
  ) {
    /** 有沒有任何鍵要套。 */
    val isEmpty: Boolean get() = !applyExposure && !applyFocus

    /**
     * 預覽與成片是否一致。
     *
     * false 代表使用者看到的畫面與按下快門得到的成片不同 —— UI 必須
     * 明確告訴他，不能讓他以為自己看到的就是結果。
     */
    val matchesCapture: Boolean
      get() = reason == null
  }

  /**
   * 依手動計畫算出預覽該套什麼。
   *
   * @param manualPlan 快門會送出的計畫；null 代表沒有手動要求
   */
  fun plan(manualPlan: ManualCapturePlanner.Plan?): Plan {
    if (manualPlan == null) return noManual()

    val wantsExposure = manualPlan.useManualExposure
    val wantsFocus = manualPlan.useManualFocus
    if (!wantsExposure && !wantsFocus) return noManual()

    // 曝光：只有短到預覽跑得動才套。
    val exposureNs = manualPlan.exposureTimeNs
    val exposureFits = wantsExposure &&
      exposureNs != null &&
      exposureNs > 0L &&
      exposureNs <= PREVIEW_MAX_EXPOSURE_NS

    // 對焦：不影響幀率，能力允許就套。
    val focusApplies = wantsFocus && manualPlan.focusDiopters != null

    if (!exposureFits && !focusApplies) {
      // 兩項都套不了。最誠實的結果是什麼都不改，並說明原因。
      return Plan(
        applyExposure = false,
        iso = null,
        exposureTimeNs = null,
        applyFocus = false,
        focusDiopters = null,
        reason = if (wantsExposure) {
          "EXPOSURE_TOO_LONG_FOR_PREVIEW: ${exposureNs ?: 0L}ns 超過預覽上限 " +
            "${PREVIEW_MAX_EXPOSURE_NS}ns，預覽維持自動曝光"
        } else {
          "PREVIEW_UNSUPPORTED"
        }
      )
    }

    return Plan(
      applyExposure = exposureFits,
      iso = if (exposureFits) manualPlan.iso else null,
      exposureTimeNs = if (exposureFits) exposureNs else null,
      applyFocus = focusApplies,
      focusDiopters = if (focusApplies) manualPlan.focusDiopters else null,
      // 只有在「使用者真的要求了曝光、但預覽吃不下」時才回報降級。
      // 沒有曝光要求時 exposureFits 也是 false —— 那不是降級，是本來
      // 就沒有這一項。把兩者混為一談會讓純手動對焦的使用者看到一句
      // 「曝光過長」的警告，而他從頭到尾沒碰過曝光。
      reason = when {
        !wantsExposure -> null
        exposureFits -> null
        else -> "EXPOSURE_TOO_LONG_FOR_PREVIEW: ${exposureNs ?: 0L}ns 超過預覽上限 " +
          "${PREVIEW_MAX_EXPOSURE_NS}ns；對焦已套用，曝光維持自動"
      }
    )
  }

  private fun noManual() = Plan(
    applyExposure = false,
    iso = null,
    exposureTimeNs = null,
    applyFocus = false,
    focusDiopters = null,
    reason = null
  )

  /**
   * 曝光是否長到預覽吃不下。
   *
   * UI 用這個在滑杆旁邊提示：超過這個值之後，預覽不再等於成片。
   */
  fun exceedsPreviewBudget(exposureTimeNs: Long?): Boolean =
    exposureTimeNs != null && exposureTimeNs > PREVIEW_MAX_EXPOSURE_NS
}
