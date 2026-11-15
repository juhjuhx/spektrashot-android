package com.spektrashoot.app.camera

/**
 * R9.8-C3-01 — 把「使用者要求的手動值」與「硬體允許的區間」對齊。
 *
 * 這個 object 只做算術與判定，不碰 Android API，所以整個決策表都能在
 * 純 JVM 測試裡釘住。
 *
 * ## 為什麼夾限與拒絕要分開
 *
 * 兩者看起來都是「值不能送出去」，但對使用者是相反的意思：
 *
 *  - **夾限（clamp）**：值在物理上說得通，只是超出這台相機的範圍。
 *    例如在 ISO 上限 3200 的鏡頭上要 6400。合理回應是把它壓到 3200
 *    並告訴使用者「已夾限」——他要的是「盡量高」。
 *  - **拒絕（reject）**：值本身不合法，或這台相機根本沒有那個能力。
 *    例如 ISO = 0、曝光時間 = 0、在固定對焦鏡頭上要手動對焦。
 *    夾到某個數字等於替他決定一個他沒要求的東西。
 *
 * 混為一談的後果是把「不支援」顯示成「已套用到邊界值」，
 * 使用者會以為功能正常。
 */
object ManualExposurePolicy {

    /** 一次手動曝光要求的判定結果。 */
    sealed class Verdict {
        /** 可以原值送出。 */
        data class Exact(val iso: Int, val exposureTimeNs: Long) : Verdict()

        /** 被夾到硬體範圍邊界；`iso`/`exposureTimeNs` 是實際要送出的值。 */
        data class Clamped(
            val iso: Int,
            val exposureTimeNs: Long,
            val isoClamped: Boolean,
            val exposureClamped: Boolean
        ) : Verdict()

        /** 不能送；`reason` 是給診斷與 UI 的短句。 */
        data class Rejected(val reason: String) : Verdict()
    }

    /** 對焦要求的判定結果。與 [Verdict] 分開，因為兩者的參數沒有共用意義。 */
    sealed class FocusVerdict {
        /** 可以原值送出。 */
        data class Exact(val diopters: Float) : FocusVerdict()

        /** 被夾到 [0, minFocusDistanceDiopters]。 */
        data class Clamped(val diopters: Float, val wasBeyondNearest: Boolean) : FocusVerdict()

        /** 不能送。 */
        data class Rejected(val reason: String) : FocusVerdict()
    }

    /**
     * 判定一次 ISO + 曝光時間要求。
     *
     * @param caps 該 Camera ID 的能力事實
     * @param requestedIso 使用者要求的 ISO；null = 沒有要求（沿用自動）
     * @param requestedExposureTimeNs 使用者要求的曝光時間（奈秒）；null = 沒有要求
     */
    fun evaluateExposure(
        caps: ManualCameraCapabilities,
        requestedIso: Int?,
        requestedExposureTimeNs: Long?
    ): Verdict {
        if (!caps.canControlExposure) {
            return Verdict.Rejected(unsupportedExposureReason(caps))
        }
        val isoRange = caps.isoRange!!
        val expRange = caps.exposureTimeRangeNs!!

        if (requestedIso == null && requestedExposureTimeNs == null) {
            return Verdict.Rejected("NO_REQUEST: 沒有指定 ISO 或曝光時間")
        }
        requestedIso?.let {
            if (it <= 0) return Verdict.Rejected("ISO_NOT_POSITIVE: ISO 必須為正，得到 $it")
        }
        requestedExposureTimeNs?.let {
            if (it <= 0L) return Verdict.Rejected("EXPOSURE_NOT_POSITIVE: 曝光時間必須為正，得到 $it")
        }

        val iso = requestedIso ?: isoRange.first
        val exposureNs = requestedExposureTimeNs ?: expRange.first

        val isoClamped = iso < isoRange.first || iso > isoRange.last
        val expClamped = exposureNs < expRange.first || exposureNs > expRange.last

        val finalIso = iso.coerceIn(isoRange.first, isoRange.last)
        val finalExp = exposureNs.coerceIn(expRange.first, expRange.last)

        // 夾限後仍要檢查上限幀長：某些 HAL 的 SENSOR_INFO_EXPOSURE_TIME_RANGE
        // 上限比 SENSOR_INFO_MAX_FRAME_DURATION 還長，直接送出會被
        // CaptureRequest 拒絕或導致無限等待。以較嚴格者為準。
        val frameCap = caps.maxFrameDurationNs
        if (frameCap != null && finalExp > frameCap) {
            val capped = finalExp.coerceAtMost(frameCap)
            return Verdict.Clamped(
                iso = finalIso,
                exposureTimeNs = capped,
                isoClamped = isoClamped,
                exposureClamped = true
            )
        }

        return if (isoClamped || expClamped) {
            Verdict.Clamped(
                iso = finalIso,
                exposureTimeNs = finalExp,
                isoClamped = isoClamped,
                exposureClamped = expClamped
            )
        } else {
            Verdict.Exact(iso = finalIso, exposureTimeNs = finalExp)
        }
    }

    /**
     * 判定一次手動對焦要求。
     *
     * 屈光度（diopter）= 1 / 公尺。0 = 無限遠，數值越大 = 越近。
     * 合法區間是 `[0, minFocusDistanceDiopters]`。
     */
    fun evaluateFocus(
        caps: ManualCameraCapabilities,
        requestedDiopters: Float
    ): FocusVerdict {
        if (!caps.canControlFocus) {
            return FocusVerdict.Rejected(unsupportedFocusReason(caps))
        }
        if (requestedDiopters.isNaN()) {
            return FocusVerdict.Rejected("FOCUS_NOT_A_NUMBER")
        }
        if (requestedDiopters < 0f) {
            return FocusVerdict.Rejected("FOCUS_NEGATIVE: 屈光度不得為負，得到 $requestedDiopters")
        }
        val maxDiopters = caps.minFocusDistanceDiopters!!
        return if (requestedDiopters > maxDiopters) {
            FocusVerdict.Clamped(diopters = maxDiopters, wasBeyondNearest = true)
        } else {
            FocusVerdict.Exact(diopters = requestedDiopters)
        }
    }

    /**
     * 給 UI 用的「這個控制現在該顯示什麼」。
     *
     * 與 `ControlStatus` 對齊，但不 import UI 套件 —— camera 套件不該
     * 依賴 ui 套件，否則 policy 測試會被 Compose 拉進來。
     */
    enum class Availability {
        /** 可以手動控制。 */
        AVAILABLE,

        /** 硬體支援 MANUAL_SENSOR，但缺少必要範圍，無法安全送出。 */
        PARTIAL,

        /** 硬體沒有這個能力。 */
        UNSUPPORTED
    }

    fun exposureAvailability(caps: ManualCameraCapabilities): Availability = when {
        caps.canControlExposure -> Availability.AVAILABLE
        caps.supportsManualSensor -> Availability.PARTIAL
        else -> Availability.UNSUPPORTED
    }

    fun focusAvailability(caps: ManualCameraCapabilities): Availability = when {
        caps.canControlFocus -> Availability.AVAILABLE
        caps.afAvailableModes.contains(ManualCameraCapabilities.AF_MODE_OFF) -> Availability.PARTIAL
        else -> Availability.UNSUPPORTED
    }

    /**
     * 把奈秒顯示成攝影師看得懂的字串。
     *
     * `16666667` 對應 1/60s，但直接印出來沒有人能換算。放在 camera 套件
     * 而不是 UI 套件，是因為「快門怎麼表示」是攝影領域知識，而且這樣
     * 就能在純 JVM 測試裡釘住格式，不必把 Compose 拉進單元測試。
     */
    fun formatShutter(nanos: Long): String {
        if (nanos <= 0L) return "—"
        val seconds = nanos / 1_000_000_000.0
        return if (seconds >= 1.0) {
            "%.1fs".format(seconds)
        } else {
            "1/%.0fs".format(1.0 / seconds)
        }
    }

    private fun unsupportedExposureReason(caps: ManualCameraCapabilities): String = when {
        !caps.supportsManualSensor ->
            "MANUAL_SENSOR_UNSUPPORTED: ${caps.cameraId} 沒有 REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR"
        !caps.aeAvailableModes.contains(ManualCameraCapabilities.AE_MODE_OFF) ->
            "AE_MODE_OFF_UNSUPPORTED: ${caps.cameraId} 的 CONTROL_AE_AVAILABLE_MODES 不含 OFF"
        caps.isoRange == null ->
            "ISO_RANGE_MISSING: ${caps.cameraId} 未回報 SENSOR_INFO_SENSITIVITY_RANGE"
        else ->
            "EXPOSURE_RANGE_MISSING: ${caps.cameraId} 未回報 SENSOR_INFO_EXPOSURE_TIME_RANGE"
    }

    private fun unsupportedFocusReason(caps: ManualCameraCapabilities): String = when {
        !caps.afAvailableModes.contains(ManualCameraCapabilities.AF_MODE_OFF) ->
            "AF_MODE_OFF_UNSUPPORTED: ${caps.cameraId} 的 CONTROL_AF_AVAILABLE_MODES 不含 OFF"
        caps.minFocusDistanceDiopters == null ->
            "FOCUS_DISTANCE_MISSING: ${caps.cameraId} 未回報 LENS_INFO_MINIMUM_FOCUS_DISTANCE"
        else ->
            "FIXED_FOCUS_LENS: ${caps.cameraId} 的 minFocusDistance=0，無法手動對焦"
    }
}
