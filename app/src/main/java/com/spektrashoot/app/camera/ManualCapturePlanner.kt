package com.spektrashoot.app.camera

/**
 * R9.8-C3-03 — 一次手動曝光的請求內容。
 *
 * 這個型別刻意不含任何 `CaptureRequest.Key`。把 Key 物件帶進來會讓它
 * 只能在 instrumentation 測試裡建構（JVM 的 android.jar 是 stub，
 * `CaptureRequest.CONTROL_AE_MODE` 這種 `Key<Integer>` 靜態欄位在
 * 單元測試裡讀不到），於是「該不該關閉 AE」這個決策就永遠無法被
 * 純邏輯測試釘住。
 *
 * 決策留在 [ManualCapturePlanner]，套用留給 [DngCaptureSession]。
 */
data class ManualCaptureRequest(
    /** 手動 ISO；null = 不指定。 */
    val iso: Int? = null,
    /** 手動曝光時間（奈秒）；null = 不指定。 */
    val exposureTimeNs: Long? = null,
    /** 手動對焦屈光度；null = 不指定。 */
    val focusDiopters: Float? = null
) {
    val isEmpty: Boolean
        get() = iso == null && exposureTimeNs == null && focusDiopters == null

    /** 手動曝光需要 ISO 與曝光時間同時在場 —— 只給一半無法關閉 AE。 */
    val wantsManualExposure: Boolean
        get() = iso != null && exposureTimeNs != null

    val wantsManualFocus: Boolean
        get() = focusDiopters != null

    companion object {
        val NONE = ManualCaptureRequest()
    }
}

/**
 * 把 [ManualCaptureRequest] 翻成「要送哪些值」的計畫。
 *
 * 這是 C3 唯一決定相機行為的地方，所以它必須能被純 JVM 測試完整覆蓋。
 * 產出的欄位是純量（Int/Long/Float/Boolean），套用到 `CaptureRequest`
 * 的工作由呼叫端逐項執行。
 */
object ManualCapturePlanner {

    /**
     * CONTROL_AE_MODE 的兩個值。複製到這裡是為了讓驗證器能在純 JVM
     * 測試裡比較；`assertConstantsMatchPlatform()` 會對照真平台常數。
     */
    const val AE_MODE_OFF = 0
    const val AE_MODE_ON = 1

    /**
     * CONTROL_AF_MODE 的兩個值。AF_MODE_OFF = 0 表示關閉自動對焦，
     * 由 LENS_FOCUS_DISTANCE 決定焦距。
     */
    const val AF_MODE_OFF = 0
    const val AF_MODE_CONTINUOUS_PICTURE = 4

    /**
     * 一次擷取的完整計畫。
     *
     * @property useManualExposure true 時呼叫端必須送 CONTROL_AE_MODE_OFF
     *   加上 [iso] 與 [exposureTimeNs]；false 時送 CONTROL_AE_MODE_ON。
     * @property useManualFocus true 時送 CONTROL_AF_MODE_OFF 加 [focusDiopters]。
     * @property frameDurationNs 手動曝光時必須一併送出的幀長。Camera2 要求
     *   它不小於曝光時間，否則 request 會被判為不合法。
     */
    data class Plan(
        val useManualExposure: Boolean,
        val iso: Int?,
        val exposureTimeNs: Long?,
        val frameDurationNs: Long?,
        val useManualFocus: Boolean,
        val focusDiopters: Float?,
        /** 為什麼沒能採用手動值；null = 全部照做。 */
        val downgradeReason: String?
    ) {
        val isFullyManual: Boolean
            get() = useManualExposure && useManualFocus
    }

    /**
     * 規劃一次擷取。
     *
     * 規則：
     *  1. 沒有能力 → 全部自動，並記下原因。**不拋例外**：拍得到一張自動
     *     照片比因為 UI 狀態過期而整張失敗好。
     *  2. 只給了 ISO 或只給了曝光時間 → 兩者都退回自動。Camera2 沒有
     *     「半手動曝光」這種東西：AE_MODE_OFF 之下兩個值都必須在場。
     *  3. 對焦獨立判斷 —— 手動曝光 + 自動對焦是合法的組合。
     *  4. 幀長取 `max(曝光時間, 請求的幀長)`，因為曝光時間不可能短於
     *     感測器實際讀出的時間。
     */
    fun plan(
        caps: ManualCameraCapabilities?,
        request: ManualCaptureRequest,
        requestedFrameDurationNs: Long? = null
    ): Plan {
        if (request.isEmpty) {
            return Plan(
                useManualExposure = false,
                iso = null,
                exposureTimeNs = null,
                frameDurationNs = null,
                useManualFocus = false,
                focusDiopters = null,
                downgradeReason = null
            )
        }
        if (caps == null) {
            return autoOnly("NO_CAPABILITIES: 尚未取得相機能力，改為自動曝光")
        }

        // --- 曝光 ---
        var useManualExposure = false
        var iso: Int? = null
        var exposureNs: Long? = null
        var frameNs: Long? = null
        var reason: String? = null

        if (request.iso != null || request.exposureTimeNs != null) {
            if (!request.wantsManualExposure) {
                reason = "HALF_EXPOSURE_REQUEST: 只給了 ISO 或曝光時間其中一項，" +
                    "AE_MODE_OFF 需要兩者同時在場，改為自動曝光"
            } else {
                when (val verdict = ManualExposurePolicy.evaluateExposure(
                    caps, request.iso, request.exposureTimeNs
                )) {
                    is ManualExposurePolicy.Verdict.Exact -> {
                        useManualExposure = true
                        iso = verdict.iso
                        exposureNs = verdict.exposureTimeNs
                    }
                    is ManualExposurePolicy.Verdict.Clamped -> {
                        useManualExposure = true
                        iso = verdict.iso
                        exposureNs = verdict.exposureTimeNs
                        reason = "EXPOSURE_CLAMPED: 已夾限到硬體範圍"
                    }
                    is ManualExposurePolicy.Verdict.Rejected -> {
                        reason = "EXPOSURE_DOWNGRADED: ${verdict.reason}"
                    }
                }
            }
        }

        if (useManualExposure && exposureNs != null) {
            // 曝光時間不可能短於幀長；取兩者的較大值。
            val requested = requestedFrameDurationNs ?: exposureNs
            frameNs = maxOf(requested, exposureNs)
        }

        // --- 對焦（獨立於曝光）---
        var useManualFocus = false
        var focusDiopters: Float? = null
        if (request.focusDiopters != null) {
            when (val verdict = ManualExposurePolicy.evaluateFocus(caps, request.focusDiopters)) {
                is ManualExposurePolicy.FocusVerdict.Exact -> {
                    useManualFocus = true
                    focusDiopters = verdict.diopters
                }
                is ManualExposurePolicy.FocusVerdict.Clamped -> {
                    useManualFocus = true
                    focusDiopters = verdict.diopters
                    if (reason == null) reason = "FOCUS_CLAMPED: 已夾限到最近對焦距離"
                }
                is ManualExposurePolicy.FocusVerdict.Rejected -> {
                    if (reason == null) reason = "FOCUS_DOWNGRADED: ${verdict.reason}"
                }
            }
        }

        return Plan(
            useManualExposure = useManualExposure,
            iso = iso,
            exposureTimeNs = exposureNs,
            frameDurationNs = frameNs,
            useManualFocus = useManualFocus,
            focusDiopters = focusDiopters,
            downgradeReason = reason
        )
    }

    private fun autoOnly(reason: String) = Plan(
        useManualExposure = false,
        iso = null,
        exposureTimeNs = null,
        frameDurationNs = null,
        useManualFocus = false,
        focusDiopters = null,
        downgradeReason = reason
    )
}

/**
 * R9.8-C3-03 — 硬體到底有沒有照做。
 *
 * 送出去的是請求，回來的是事實。這個 object 只接受「從 CaptureResult
 * 讀出來的實際值」，不接受請求值 —— 拿請求值來驗證請求值等於沒有驗證。
 */
object ManualCaptureResultVerifier {

    /** 從一次 capture 讀回的實際值。缺的欄位是 null，不是 0。 */
    data class Observed(
        val aeMode: Int?,
        val iso: Int?,
        val exposureTimeNs: Long?,
        val afMode: Int?,
        val focusDiopters: Float?
    )

    sealed class Verdict {
        /** 請求的每一項都被硬體回報的值證實。 */
        data class Confirmed(
            val iso: Int,
            val exposureTimeNs: Long,
            val focusDiopters: Float?
        ) : Verdict()

        /** 硬體回報的值與請求不同；`details` 說明差在哪。 */
        data class Diverged(val details: String) : Verdict()

        /** CaptureResult 缺少必要欄位，無法判斷。 */
        data class Inconclusive(val reason: String) : Verdict()
    }

    /**
     * 比對計畫與實測。
     *
     * 容忍度：ISO 必須完全相同（感測器增益是整數檔位）；曝光時間允許
     * 1% 誤差，因為 HAL 會把請求對齊到自己的時鐘刻度；對焦屈光度允許
     * 0.01 的差，因為 HAL 會量化到步進值。超出容忍度就是沒照做。
     */
    fun verify(plan: ManualCapturePlanner.Plan, observed: Observed): Verdict {
        if (!plan.useManualExposure && !plan.useManualFocus) {
            return Verdict.Inconclusive("PLAN_IS_AUTO: 這次擷取沒有手動要求")
        }

        if (plan.useManualExposure) {
            val aeMode = observed.aeMode
                ?: return Verdict.Inconclusive("AE_MODE_MISSING: CaptureResult 沒有 CONTROL_AE_MODE")
            if (aeMode != ManualCapturePlanner.AE_MODE_OFF) {
                return Verdict.Diverged(
                    "AE_MODE_NOT_OFF: 請求手動曝光，但 CONTROL_AE_MODE=$aeMode"
                )
            }
            val iso = observed.iso
                ?: return Verdict.Inconclusive("ISO_MISSING: CaptureResult 沒有 SENSOR_SENSITIVITY")
            val exposureNs = observed.exposureTimeNs
                ?: return Verdict.Inconclusive("EXPOSURE_MISSING: CaptureResult 沒有 SENSOR_EXPOSURE_TIME")

            val requestedIso = plan.iso!!
            if (iso != requestedIso) {
                return Verdict.Diverged("ISO_DIVERGED: 請求 $requestedIso，實測 $iso")
            }
            val requestedNs = plan.exposureTimeNs!!
            val tolerance = (requestedNs / 100L).coerceAtLeast(1L)
            if (kotlin.math.abs(exposureNs - requestedNs) > tolerance) {
                return Verdict.Diverged(
                    "EXPOSURE_DIVERGED: 請求 ${requestedNs}ns，實測 ${exposureNs}ns（容許 ±${tolerance}ns）"
                )
            }
        }

        if (plan.useManualFocus) {
            val afMode = observed.afMode
                ?: return Verdict.Inconclusive("AF_MODE_MISSING: CaptureResult 沒有 CONTROL_AF_MODE")
            if (afMode != ManualCapturePlanner.AF_MODE_OFF) {
                return Verdict.Diverged(
                    "AF_MODE_NOT_OFF: 請求手動對焦，但 CONTROL_AF_MODE=$afMode"
                )
            }
            val diopters = observed.focusDiopters
                ?: return Verdict.Inconclusive(
                    "FOCUS_MISSING: CaptureResult 沒有 LENS_FOCUS_DISTANCE"
                )
            val requested = plan.focusDiopters!!
            if (kotlin.math.abs(diopters - requested) > 0.01f) {
                return Verdict.Diverged(
                    "FOCUS_DIVERGED: 請求 $requested，實測 $diopters"
                )
            }
        }

        return Verdict.Confirmed(
            iso = plan.iso ?: 0,
            exposureTimeNs = plan.exposureTimeNs ?: 0L,
            focusDiopters = if (plan.useManualFocus) plan.focusDiopters else null
        )
    }
}
