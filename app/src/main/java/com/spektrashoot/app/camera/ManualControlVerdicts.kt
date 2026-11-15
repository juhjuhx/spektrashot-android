package com.spektrashoot.app.camera

/**
 * R9.8-C3-02 (V13) — 曝光與對焦各自判斷，不再共用一個結論。
 *
 * ## 這個型別修的是什麼
 *
 * `ManualCaptureResultVerifier.verify()` 回傳**單一** `Verdict`。於是這個
 * 情況會出錯：
 *
 *   - 使用者要求 ISO 800 + 對焦 0.5 屈光度。
 *   - 硬體照做了 ISO 800，但 `LENS_FOCUS_DISTANCE` 回報的值差了 0.2。
 *   - 驗證器回 `Diverged("FOCUS_DIVERGED: ...")`。
 *   - `DngCaptureSession` 把它變成 `Failure("MANUAL_NOT_APPLIED: ...")`。
 *   - UI 收到「手動曝光失敗」—— 但曝光其實完全正確。
 *
 * 使用者於是去調 ISO，真正壞掉的對焦永遠沒被修。這是把「有一項失敗」
 * 講成「全部失敗」，與 R97-07 相反方向的同一類錯誤。
 *
 * ## 修法
 *
 * 兩個控制各自有結論，且各自可以獨立是 `CONFIRMED` / `DIVERGED` /
 * `INCONCLUSIVE` / `NOT_REQUESTED`。一項失敗不再抹掉另一項的成功。
 *
 * ## 為什麼保留單一 verdict 的舊型別
 *
 * `ManualCaptureResultVerifier.Verdict` 仍被 `ManualCapturePlannerTest`
 * 的 23 條測試使用。新增 `PerControl` 而不是改寫它，讓既有契約保持不變，
 * 新契約並存 —— 之後若要刪舊的，是獨立的一次清理。
 */
object ManualControlVerdicts {

  /** 單一控制（曝光或對焦）的結論。 */
  sealed class ControlVerdict {
    /** 硬體回報的值與請求相符。 */
    data class Confirmed(val observedValue: String) : ControlVerdict()

    /** 硬體回報的值與請求不同。`details` 說明差在哪。 */
    data class Diverged(val details: String) : ControlVerdict()

    /** CaptureResult 缺欄位，無法判斷。 */
    data class Inconclusive(val reason: String) : ControlVerdict()

    /** 這次快門沒有要求這一項。 */
    object NotRequested : ControlVerdict()

    val isConfirmed: Boolean get() = this is Confirmed
    val isFailure: Boolean get() = this is Diverged

    /** 需要告訴使用者的字串；成功與未要求時為 null。 */
    val problemMessage: String?
      get() = when (this) {
        is Diverged -> details
        is Inconclusive -> "無法證實（$reason）"
        else -> null
      }
  }

  /** 一次快門的完整結論：兩個控制各自獨立。 */
  data class PerControl(
    val exposure: ControlVerdict,
    val focus: ControlVerdict
  ) {
    /** 有沒有任何一項是「有要求但沒做到」。 */
    val anyRequestedControlFailed: Boolean
      get() = (exposure is ControlVerdict.Diverged) || (focus is ControlVerdict.Diverged)

    /** 有沒有任何一項「有要求且被證實」。 */
    val anyRequestedControlConfirmed: Boolean
      get() = exposure.isConfirmed || focus.isConfirmed

    /**
     * 這次快門該不該整體算失敗。
     *
     * 只有當「每一項被要求的控制都失敗」時才算失敗。一項成功一項失敗
     * 是部分成功 —— 照片要留下，但 UI 必須說出哪一項沒做到。
     */
    val isTotalFailure: Boolean
      get() {
        val requested = listOfNotNull(
          exposure.takeIf { it !is ControlVerdict.NotRequested },
          focus.takeIf { it !is ControlVerdict.NotRequested }
        )
        return requested.isNotEmpty() && requested.all { it is ControlVerdict.Diverged }
      }
  }

  /**
   * 由 planner 的計畫與實測值算出逐項結論。
   *
   * 與舊 `verify()` 的差別：這裡不會因為對焦失敗就讓曝光的結論消失。
   */
  fun evaluate(
    plan: ManualCapturePlanner.Plan,
    observed: ManualCaptureResultVerifier.Observed
  ): PerControl {
    val exposure = if (!plan.useManualExposure) {
      ControlVerdict.NotRequested
    } else {
      evaluateExposure(plan, observed)
    }
    val focus = if (!plan.useManualFocus) {
      ControlVerdict.NotRequested
    } else {
      evaluateFocus(plan, observed)
    }
    return PerControl(exposure, focus)
  }

  private fun evaluateExposure(
    plan: ManualCapturePlanner.Plan,
    observed: ManualCaptureResultVerifier.Observed
  ): ControlVerdict {
    val aeMode = observed.aeMode
      ?: return ControlVerdict.Inconclusive("AE_MODE_MISSING")
    if (aeMode != ManualCapturePlanner.AE_MODE_OFF) {
      return ControlVerdict.Diverged("AE_MODE_NOT_OFF: 請求手動曝光，但 CONTROL_AE_MODE=$aeMode")
    }
    val iso = observed.iso ?: return ControlVerdict.Inconclusive("ISO_MISSING")
    val exposureNs = observed.exposureTimeNs
      ?: return ControlVerdict.Inconclusive("EXPOSURE_MISSING")

    val requestedIso = plan.iso ?: return ControlVerdict.Inconclusive("PLAN_ISO_MISSING")
    if (iso != requestedIso) {
      return ControlVerdict.Diverged("ISO_DIVERGED: 請求 $requestedIso，實測 $iso")
    }
    val requestedNs = plan.exposureTimeNs
      ?: return ControlVerdict.Inconclusive("PLAN_EXPOSURE_MISSING")
    // HAL 會把曝光對齊到自己的時鐘刻度，容許 1%。
    val tolerance = (requestedNs / 100L).coerceAtLeast(1L)
    if (kotlin.math.abs(exposureNs - requestedNs) > tolerance) {
      return ControlVerdict.Diverged(
        "EXPOSURE_DIVERGED: 請求 ${requestedNs}ns，實測 ${exposureNs}ns（容許 ±${tolerance}ns）"
      )
    }
    return ControlVerdict.Confirmed("iso=$iso exposure=${exposureNs}ns")
  }

  private fun evaluateFocus(
    plan: ManualCapturePlanner.Plan,
    observed: ManualCaptureResultVerifier.Observed
  ): ControlVerdict {
    val afMode = observed.afMode ?: return ControlVerdict.Inconclusive("AF_MODE_MISSING")
    if (afMode != ManualCapturePlanner.AF_MODE_OFF) {
      return ControlVerdict.Diverged("AF_MODE_NOT_OFF: 請求手動對焦，但 CONTROL_AF_MODE=$afMode")
    }
    val diopters = observed.focusDiopters
      ?: return ControlVerdict.Inconclusive("FOCUS_MISSING")
    val requested = plan.focusDiopters ?: return ControlVerdict.Inconclusive("PLAN_FOCUS_MISSING")
    // HAL 會量化到步進值，容許 0.01 屈光度。
    if (kotlin.math.abs(diopters - requested) > 0.01f) {
      return ControlVerdict.Diverged("FOCUS_DIVERGED: 請求 $requested，實測 $diopters")
    }
    return ControlVerdict.Confirmed("focus=$diopters")
  }

  /**
   * 把逐項結論壓成一行 `note`，供既有 `manualControlNote` 欄位使用。
   *
   * 格式刻意保留 `manual=` 前綴，因為舊的解析與測試都靠它；新增的是
   * 逐項細節，讓 log 與 UI 都能看出是哪一項。
   */
  fun summarize(perControl: PerControl): String {
    val parts = mutableListOf<String>()
    when (val e = perControl.exposure) {
      is ControlVerdict.Confirmed -> parts += "exposure=confirmed"
      is ControlVerdict.Diverged -> parts += "exposure=diverged"
      is ControlVerdict.Inconclusive -> parts += "exposure=inconclusive"
      ControlVerdict.NotRequested -> {}
    }
    when (val f = perControl.focus) {
      is ControlVerdict.Confirmed -> parts += "focus=confirmed"
      is ControlVerdict.Diverged -> parts += "focus=diverged"
      is ControlVerdict.Inconclusive -> parts += "focus=inconclusive"
      ControlVerdict.NotRequested -> {}
    }
    if (parts.isEmpty()) return "manual=auto"
    val overall = when {
      perControl.anyRequestedControlFailed -> "manual=partial"
      perControl.anyRequestedControlConfirmed -> "manual=confirmed"
      else -> "manual=inconclusive"
    }
    return "$overall(${parts.joinToString(",")})"
  }
}
