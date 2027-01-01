package com.spektrashoot.app.camera

import com.spektrashoot.app.ui.state.ControlStatus
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * R11 A：RAW/DNG 控制（zoom / crop、AE compensation）的純 Kotlin 規劃與回讀驗證。
 *
 * 設計原則：
 *  - 所有能力都來自「同一個 camera ID」的 Camera2 characteristics；
 *    沒有 range 就明示不支援，不做樂觀假設。
 *  - 請求值與 CaptureResult 實測值分開；只有實測回讀符合才算 CONFIRMED。
 *  - AE_MODE_OFF（手動曝光）與 EV 互斥；衝突時明示 EV_BLOCKED_BY_AE_OFF。
 *  - 每個控制都保留明確失敗原因，不把未套用冒充成已套用。
 */
data class RawSize(val width: Int, val height: Int) {
    val area: Long get() = width.toLong() * height.toLong()
}

/**
 * 同一個 camera ID 的可觀測 Camera2 能力。
 *
 * 注意：logical multi-camera 的 camera ID 仍是 logical ID；可觀測的是這個
 * ID 上 HAL 回報的能力，不能保證底層哪一顆 physical sensor 正在輸出。
 */
data class RawDngCameraFacts(
    val cameraId: String,
    val lensFacing: Int? = null,
    val isLogical: Boolean = false,
    val physicalCameraIds: List<String> = emptyList(),
    val hasRawCapability: Boolean = false,
    val rawSizes: List<RawSize> = emptyList(),
    val hasJpegSizes: Boolean = false,
    val sensorOrientation: Int = 0,
    val zoomMinRatio: Float? = null,
    val zoomMaxRatio: Float? = null,
    val zoomRatioKeySupported: Boolean = false,
    val maxDigitalZoom: Float? = null,
    val activeArrayLeft: Int = 0,
    val activeArrayTop: Int = 0,
    val activeArrayWidth: Int? = null,
    val activeArrayHeight: Int? = null,
    val evLower: Int? = null,
    val evUpper: Int? = null,
    val evStep: Float? = null,
    val aeModeOffSupported: Boolean = false,
    val isoRange: IntRange? = null,
    val exposureTimeRangeNs: LongRange? = null,
    val hasFlash: Boolean = false,
    val diagnostic: String = ""
) {
    val hasUsableZoomRatioRange: Boolean
        get() {
            val lo = zoomMinRatio
            val hi = zoomMaxRatio
            return zoomRatioKeySupported && lo != null && hi != null &&
                lo.isFinite() && hi.isFinite() && lo > 0f && hi >= lo
        }

    val hasUsableCropFallback: Boolean
        get() {
            val w = activeArrayWidth
            val h = activeArrayHeight
            return w != null && h != null && w > 0 && h > 0
        }

    /** 同一個 camera ID 可觀測的 zoom 範圍；null = 無法保證任何 zoom。 */
    val observableZoomRange: ClosedFloatingPointRange<Float>?
        get() = when {
            hasUsableZoomRatioRange -> zoomMinRatio!!..zoomMaxRatio!!
            hasUsableCropFallback && maxDigitalZoom != null &&
                maxDigitalZoom.isFinite() && maxDigitalZoom >= 1f -> 1f..maxDigitalZoom
            else -> null
        }

    val hasUsableEvRange: Boolean
        get() {
            val lower = evLower
            val upper = evUpper
            val step = evStep
            return lower != null && upper != null && step != null &&
                step.isFinite() && step > 0f && upper >= lower
        }
}

/** 一次 DNG 擷取要求的控制。evIndex 若有值優先於 evOffsetEv。 */
data class RawDngControlRequest(
    val zoomRatio: Float? = null,
    val evOffsetEv: Float? = null,
    val evIndex: Int? = null
)

data class RawCropRect(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
}

object RawDngControlPolicy {
    const val ZOOM_UNSUPPORTED = "DNG_ZOOM_UNSUPPORTED"
    const val ZOOM_INVALID_REQUEST = "DNG_ZOOM_INVALID_REQUEST"
    const val ZOOM_READBACK_MISSING = "DNG_ZOOM_READBACK_MISSING"
    const val ZOOM_READBACK_DIVERGED = "DNG_ZOOM_READBACK_DIVERGED"
    const val EV_UNSUPPORTED = "DNG_EV_UNSUPPORTED"
    const val EV_INVALID_REQUEST = "DNG_EV_INVALID_REQUEST"
    const val EV_BLOCKED_BY_AE_OFF = "DNG_EV_BLOCKED_BY_AE_OFF"
    const val EV_INDEX_OUT_OF_RANGE = "DNG_EV_INDEX_OUT_OF_RANGE"
    const val EV_READBACK_MISSING = "DNG_EV_READBACK_MISSING"
    const val EV_READBACK_DIVERGED = "DNG_EV_READBACK_DIVERGED"
    const val EV_AE_OFF_CONFLICT = "DNG_EV_AE_OFF_CONFLICT"

    private const val ZOOM_EPSILON = 0.01f
    private const val CROP_TOLERANCE_PX = 1

    enum class ZoomBackend { NONE, CONTROL_ZOOM_RATIO, CROP_REGION }

    data class ZoomPlan(
        val requestedRatio: Float,
        val actualRatio: Float,
        val backend: ZoomBackend,
        val clamped: Boolean,
        val crop: RawCropRect? = null,
        val rangeMin: Float,
        val rangeMax: Float
    )

    data class EvPlan(
        val requestedOffsetEv: Float,
        val index: Int,
        val appliedEv: Float,
        val lower: Int,
        val upper: Int,
        val step: Float,
        val clamped: Boolean,
        val quantized: Boolean
    )

    data class Plan(
        val zoom: ZoomPlan? = null,
        val ev: EvPlan? = null,
        val failure: String? = null,
        val notes: List<String> = emptyList()
    )

    enum class ControlState {
        NOT_REQUESTED,
        CONFIRMED,
        READBACK_MISSING,
        READBACK_DIVERGED,
        REJECTED
    }

    data class ControlCheck(val state: ControlState, val reason: String? = null, val detail: String? = null) {
        val isFailure: Boolean
            get() = state == ControlState.READBACK_MISSING ||
                state == ControlState.READBACK_DIVERGED ||
                state == ControlState.REJECTED
    }

    data class Observed(
        val zoomRatio: Float? = null,
        val cropRect: RawCropRect? = null,
        val evIndex: Int? = null,
        val aeMode: Int? = null
    )

    data class Verification(
        val zoom: ControlCheck = ControlCheck(ControlState.NOT_REQUESTED),
        val ev: ControlCheck = ControlCheck(ControlState.NOT_REQUESTED),
        val failure: String? = null,
        val notes: List<String> = emptyList()
    )

    /**
     * 依同一 camera ID 的事實規劃 zoom/EV。任何被要求但無法保證的控制
     * 都以 failure 明示，不回傳「部分成功」假裝全部套用。
     */
    fun plan(
        facts: RawDngCameraFacts,
        request: RawDngControlRequest,
        manualPlan: ManualCapturePlanner.Plan? = null
    ): Plan {
        val notes = ArrayList<String>()
        val zoom = if (request.zoomRatio != null) {
            zoomPlan(facts, request.zoomRatio, notes) ?: return Plan(
                failure = zoomFailure(facts, request.zoomRatio),
                notes = notes
            )
        } else null

        val wantsEv = request.evOffsetEv != null || request.evIndex != null
        if (wantsEv && manualPlan?.useManualExposure == true) {
            return Plan(
                zoom = null,
                ev = null,
                failure = "$EV_BLOCKED_BY_AE_OFF: manual exposure AE_MODE_OFF active",
                notes = notes + "ev=blocked(AE_MODE_OFF)"
            )
        }
        val ev = if (wantsEv) {
            evPlan(facts, request, notes) ?: return Plan(
                zoom = null,
                ev = null,
                failure = evFailure(facts, request),
                notes = notes
            )
        } else null
        return Plan(zoom = zoom, ev = ev, failure = null, notes = notes)
    }

    private fun zoomPlan(facts: RawDngCameraFacts, requested: Float?, notes: MutableList<String>): ZoomPlan? {
        if (requested == null || requested.isNaN() || requested <= 0f || requested.isInfinite()) return null
        val range = facts.observableZoomRange ?: return null
        val clampedRatio = requested.coerceIn(range.start, range.endInclusive)
        val clamped = abs(clampedRatio - requested) > 1e-4f
        val backend = if (facts.hasUsableZoomRatioRange) {
            ZoomBackend.CONTROL_ZOOM_RATIO
        } else {
            ZoomBackend.CROP_REGION
        }
        val crop = if (backend == ZoomBackend.CROP_REGION) {
            cropFor(facts, range.start, clampedRatio) ?: return null
        } else null
        val plan = ZoomPlan(
            requestedRatio = requested,
            actualRatio = clampedRatio,
            backend = backend,
            clamped = clamped,
            crop = crop,
            rangeMin = range.start,
            rangeMax = range.endInclusive
        )
        notes.add(
            "zoom=$requested->$clampedRatio(${backend.name}" +
                (if (clamped) ",clamped" else "") + ")"
        )
        return plan
    }

    private fun zoomFailure(facts: RawDngCameraFacts, requested: Float?): String = when {
        requested == null || requested.isNaN() || requested <= 0f || requested.isInfinite() ->
            "$ZOOM_INVALID_REQUEST: requested=$requested"
        else -> "$ZOOM_UNSUPPORTED(camera=${facts.cameraId}): " +
            "zoomRatioRange=${facts.zoomMinRatio}..${facts.zoomMaxRatio}, " +
            "maxDigitalZoom=${facts.maxDigitalZoom}, crop=${facts.activeArrayWidth}x${facts.activeArrayHeight}"
    }

    private fun cropFor(facts: RawDngCameraFacts, minRatio: Float, ratio: Float): RawCropRect? {
        val w = facts.activeArrayWidth ?: return null
        val h = facts.activeArrayHeight ?: return null
        if (w <= 0 || h <= 0 || ratio <= 0f) return null
        val cropW = (w / ratio).roundToInt().coerceIn(1, w)
        val cropH = (h / ratio).roundToInt().coerceIn(1, h)
        val left = facts.activeArrayLeft + (w - cropW) / 2
        val top = facts.activeArrayTop + (h - cropH) / 2
        return RawCropRect(left, top, left + cropW, top + cropH)
    }

    private fun evPlan(facts: RawDngCameraFacts, request: RawDngControlRequest, notes: MutableList<String>): EvPlan? {
        if (!facts.hasUsableEvRange) return null
        val lower = facts.evLower!!
        val upper = facts.evUpper!!
        val step = facts.evStep!!
        val index = when {
            request.evIndex != null -> {
                if (request.evIndex !in lower..upper) return null
                request.evIndex
            }
            request.evOffsetEv != null -> {
                val offset = request.evOffsetEv
                if (offset.isNaN() || offset.isInfinite()) return null
                val raw = (offset / step).roundToInt()
                raw.coerceIn(lower, upper)
            }
            else -> return null
        }
        val appliedEv = index * step
        val requestedOffset = request.evOffsetEv ?: appliedEv
        val rawIndex = if (request.evOffsetEv != null) {
            (request.evOffsetEv / step).roundToInt()
        } else index
        val clamped = index != rawIndex || (index == lower && rawIndex < lower) || (index == upper && rawIndex > upper)
        val quantized = abs(appliedEv - requestedOffset) > 1e-4f
        val plan = EvPlan(
            requestedOffsetEv = requestedOffset,
            index = index,
            appliedEv = appliedEv,
            lower = lower,
            upper = upper,
            step = step,
            clamped = clamped,
            quantized = quantized
        )
        notes.add(
            "ev=$requestedOffset->${appliedEv}EV(index=$index,step=$step" +
                (if (clamped) ",clamped" else "") +
                (if (quantized) ",quantized" else "") + ")"
        )
        return plan
    }

    private fun evFailure(facts: RawDngCameraFacts, request: RawDngControlRequest): String = when {
        request.evIndex != null && facts.hasUsableEvRange &&
            request.evIndex !in facts.evLower!!..facts.evUpper!! ->
            "$EV_INDEX_OUT_OF_RANGE: requested=${request.evIndex}, " +
                "supported=${facts.evLower}..${facts.evUpper}"
        request.evOffsetEv?.let { it.isNaN() || it.isInfinite() } == true ||
            (request.evIndex == null && request.evOffsetEv == null) ->
            "$EV_INVALID_REQUEST: offset=${request.evOffsetEv}, index=${request.evIndex}"
        else -> "$EV_UNSUPPORTED(camera=${facts.cameraId}): " +
            "range=${facts.evLower}..${facts.evUpper}, step=${facts.evStep}"
    }

    /**
     * 用 CaptureResult 的實測值驗證計畫。請求的是 A 卻回報 B，明示 diverged；
     * HAL 沒回報該欄位，明示 missing，不猜測已套用。
     */
    fun verify(
        plan: Plan,
        observed: Observed,
        manualPlan: ManualCapturePlanner.Plan? = null
    ): Verification {
        val zoomCheck = verifyZoom(plan.zoom, observed)
        val evCheck = verifyEv(plan.ev, observed, manualPlan)
        val failures = ArrayList<String>()
        if (zoomCheck.isFailure) failures.add(zoomCheck.reason ?: ZOOM_READBACK_DIVERGED)
        if (evCheck.isFailure) failures.add(evCheck.reason ?: EV_READBACK_DIVERGED)
        val notes = ArrayList<String>()
        if (zoomCheck.state != ControlState.NOT_REQUESTED) {
            notes.add("zoom=${zoomCheck.state}" + (zoomCheck.detail?.let { "($it)" } ?: ""))
        }
        if (evCheck.state != ControlState.NOT_REQUESTED) {
            notes.add("ev=${evCheck.state}" + (evCheck.detail?.let { "($it)" } ?: ""))
        }
        return Verification(
            zoom = zoomCheck,
            ev = evCheck,
            failure = if (failures.isEmpty()) null else failures.joinToString("; "),
            notes = notes
        )
    }

    private fun verifyZoom(zoom: ZoomPlan?, observed: Observed): ControlCheck {
        if (zoom == null) return ControlCheck(ControlState.NOT_REQUESTED)
        return when (zoom.backend) {
            ZoomBackend.CONTROL_ZOOM_RATIO -> {
                val got = observed.zoomRatio
                when {
                    got == null || got.isNaN() -> ControlCheck(
                        ControlState.READBACK_MISSING,
                        "$ZOOM_READBACK_MISSING: requested=${zoom.actualRatio} backend=CONTROL_ZOOM_RATIO"
                    )
                    abs(got - zoom.actualRatio) <= ZOOM_EPSILON -> ControlCheck(
                        ControlState.CONFIRMED,
                        detail = "observed=$got"
                    )
                    else -> ControlCheck(
                        ControlState.READBACK_DIVERGED,
                        "$ZOOM_READBACK_DIVERGED: requested=${zoom.actualRatio} observed=$got",
                        "observed=$got"
                    )
                }
            }
            ZoomBackend.CROP_REGION -> {
                val got = observed.cropRect
                val expected = zoom.crop
                when {
                    got == null -> ControlCheck(
                        ControlState.READBACK_MISSING,
                        "$ZOOM_READBACK_MISSING: requested=${zoom.actualRatio} backend=CROP_REGION"
                    )
                    expected == null -> ControlCheck(
                        ControlState.REJECTED,
                        "$ZOOM_UNSUPPORTED: crop plan missing"
                    )
                    cropMatches(expected, got) -> ControlCheck(
                        ControlState.CONFIRMED,
                        detail = "crop=[${got.left},${got.top},${got.right},${got.bottom}]"
                    )
                    else -> ControlCheck(
                        ControlState.READBACK_DIVERGED,
                        "$ZOOM_READBACK_DIVERGED: expected=${cropLabel(expected)} observed=${cropLabel(got)}",
                        "observed=${cropLabel(got)}"
                    )
                }
            }
            ZoomBackend.NONE -> ControlCheck(
                ControlState.REJECTED,
                "$ZOOM_UNSUPPORTED: backend=NONE"
            )
        }
    }

    private fun cropMatches(expected: RawCropRect, observed: RawCropRect): Boolean =
        abs(expected.left - observed.left) <= CROP_TOLERANCE_PX &&
            abs(expected.top - observed.top) <= CROP_TOLERANCE_PX &&
            abs(expected.right - observed.right) <= CROP_TOLERANCE_PX &&
            abs(expected.bottom - observed.bottom) <= CROP_TOLERANCE_PX

    private fun cropLabel(r: RawCropRect): String = "[${r.left},${r.top},${r.right},${r.bottom}]"

    private fun verifyEv(
        ev: EvPlan?,
        observed: Observed,
        manualPlan: ManualCapturePlanner.Plan?
    ): ControlCheck {
        if (ev == null) return ControlCheck(ControlState.NOT_REQUESTED)
        if (manualPlan?.useManualExposure == true) {
            return ControlCheck(
                ControlState.REJECTED,
                "$EV_BLOCKED_BY_AE_OFF: manual exposure AE_MODE_OFF active"
            )
        }
        if (observed.aeMode == ManualCapturePlanner.AE_MODE_OFF) {
            return ControlCheck(
                ControlState.REJECTED,
                "$EV_AE_OFF_CONFLICT: CaptureResult AE_MODE=OFF while EV requested"
            )
        }
        val got = observed.evIndex
        return when {
            got == null -> ControlCheck(
                ControlState.READBACK_MISSING,
                "$EV_READBACK_MISSING: requested=$ev.index"
            )
            got == ev.index -> ControlCheck(
                ControlState.CONFIRMED,
                detail = "observed=$got"
            )
            else -> ControlCheck(
                ControlState.READBACK_DIVERGED,
                "$EV_READBACK_DIVERGED: requested=${ev.index} observed=$got",
                "observed=$got"
            )
        }
    }

    fun summarize(plan: Plan, verification: Verification): String {
        if (plan.zoom == null && plan.ev == null) return "controls=auto"
        val parts = ArrayList<String>()
        plan.zoom?.let { z ->
            parts.add(
                "zoom=${z.actualRatio}[${z.backend.name}" +
                    (if (z.clamped) ",clamped" else "") + "," +
                    verification.zoom.state.name + "]"
            )
        }
        plan.ev?.let { e ->
            parts.add(
                "ev=${e.appliedEv}(index=${e.index}" +
                    (if (e.quantized) ",quantized" else "") + "," +
                    verification.ev.state.name + "]"
            )
        }
        return parts.joinToString(";")
    }
}

/**
 * 跨請求保存的 DNG 控制狀態（requested/confirmed 分開、epoch 守門）。
 *
 * 這個類別是 CameraManager 用在 DNG 路徑上的狀態機；所有讀回都帶
 * callback epoch，rebind 後舊回讀一律回 [ReadbackOutcome.Stale] 且不改狀態。
 */
class RawDngControlState {
    var epoch: Long = -1L
        private set
    var cameraId: String? = null
        private set
    var facts: RawDngCameraFacts? = null
        private set

    var plannedZoom: RawDngControlPolicy.ZoomPlan? = null
        private set
    var plannedEv: RawDngControlPolicy.EvPlan? = null
        private set
    var zoomStatus: ControlStatus = ControlStatus.IDLE
        private set
    var evStatus: ControlStatus = ControlStatus.IDLE
        private set
    var zoomFailureReason: String? = null
        private set
    var evFailureReason: String? = null
        private set
    var confirmedZoomRatio: Float? = null
        private set
    var confirmedEvIndex: Int? = null
        private set
    var lastReadbackFailure: String? = null
        private set

    fun bind(newEpoch: Long, cameraId: String?, facts: RawDngCameraFacts? = null) {
        if (newEpoch != epoch || cameraId != this.cameraId) {
            clearAll()
        }
        epoch = newEpoch
        this.cameraId = cameraId
        this.facts = facts
    }

    fun reset() {
        clearAll()
        epoch = -1L
        cameraId = null
        facts = null
    }

    private fun clearAll() {
        plannedZoom = null
        plannedEv = null
        zoomStatus = ControlStatus.IDLE
        evStatus = ControlStatus.IDLE
        zoomFailureReason = null
        evFailureReason = null
        confirmedZoomRatio = null
        confirmedEvIndex = null
        lastReadbackFailure = null
    }

    data class RequestResult(
        val accepted: Boolean,
        val reason: String? = null,
        val appliedValue: Float? = null,
        val clamped: Boolean = false,
        val note: String = ""
    )

    fun requestZoom(requestedRatio: Float): RequestResult {
        val f = facts
        if (cameraId == null || f == null) {
            plannedZoom = null
            zoomStatus = ControlStatus.UNSUPPORTED
            zoomFailureReason = "${RawDngControlPolicy.ZOOM_UNSUPPORTED}: camera facts unavailable"
            return RequestResult(false, zoomFailureReason)
        }
        val plan = RawDngControlPolicy.plan(
            f,
            RawDngControlRequest(zoomRatio = requestedRatio),
            manualPlan = null
        )
        val zoom = plan.zoom
        if (plan.failure != null || zoom == null) {
            plannedZoom = null
            zoomStatus = if (plan.failure?.startsWith(RawDngControlPolicy.ZOOM_INVALID_REQUEST) == true) {
                ControlStatus.FAILED
            } else ControlStatus.UNSUPPORTED
            zoomFailureReason = plan.failure
                ?: "${RawDngControlPolicy.ZOOM_UNSUPPORTED}: camera=${f.cameraId}"
            return RequestResult(false, zoomFailureReason)
        }
        plannedZoom = zoom
        zoomStatus = ControlStatus.PENDING
        zoomFailureReason = null
        return RequestResult(
            accepted = true,
            reason = null,
            appliedValue = zoom.actualRatio,
            clamped = zoom.clamped,
            note = plan.notes.joinToString(";")
        )
    }

    fun requestEv(offsetEv: Float, manualExposureActive: Boolean): RequestResult {
        if (manualExposureActive) {
            plannedEv = null
            evStatus = ControlStatus.UNSUPPORTED
            evFailureReason = RawDngControlPolicy.EV_BLOCKED_BY_AE_OFF
            return RequestResult(false, evFailureReason)
        }
        val f = facts
        if (cameraId == null || f == null) {
            plannedEv = null
            evStatus = ControlStatus.UNSUPPORTED
            evFailureReason = "${RawDngControlPolicy.EV_UNSUPPORTED}: camera facts unavailable"
            return RequestResult(false, evFailureReason)
        }
        val plan = RawDngControlPolicy.plan(
            f,
            RawDngControlRequest(evOffsetEv = offsetEv),
            manualPlan = null
        )
        val ev = plan.ev
        if (plan.failure != null || ev == null) {
            plannedEv = null
            evStatus = if (plan.failure?.startsWith(RawDngControlPolicy.EV_INVALID_REQUEST) == true) {
                ControlStatus.FAILED
            } else ControlStatus.UNSUPPORTED
            evFailureReason = plan.failure
                ?: "${RawDngControlPolicy.EV_UNSUPPORTED}: camera=${f.cameraId}"
            return RequestResult(false, evFailureReason)
        }
        plannedEv = ev
        evStatus = ControlStatus.PENDING
        evFailureReason = null
        return RequestResult(
            accepted = true,
            reason = null,
            appliedValue = ev.appliedEv,
            clamped = ev.clamped,
            note = plan.notes.joinToString(";")
        )
    }

    /** 目前要帶進 DngCaptureSession 的控制請求（沒有要求時為空）。 */
    fun currentRequest(): RawDngControlRequest = RawDngControlRequest(
        zoomRatio = plannedZoom?.requestedRatio,
        evIndex = plannedEv?.index
    )

    sealed class ReadbackOutcome {
        /** epoch 已變：舊回讀丟棄，不改任何狀態。 */
        data object Stale : ReadbackOutcome()
        data object NothingRequested : ReadbackOutcome()
        data class Evaluated(
            val verification: RawDngControlPolicy.Verification,
            val zoomConfirmed: Float?,
            val evConfirmedIndex: Int?,
            val failureReason: String?,
            val note: String
        ) : ReadbackOutcome()
    }

    fun applyReadback(
        callbackEpoch: Long,
        observed: RawDngControlPolicy.Observed,
        manualPlan: ManualCapturePlanner.Plan? = null
    ): ReadbackOutcome {
        if (callbackEpoch != epoch) {
            return ReadbackOutcome.Stale
        }
        val z = plannedZoom
        val e = plannedEv
        if (z == null && e == null) return ReadbackOutcome.NothingRequested
        val plan = RawDngControlPolicy.Plan(zoom = z, ev = e, failure = null)
        val verification = RawDngControlPolicy.verify(plan, observed, manualPlan)
        if (z != null) {
            when (verification.zoom.state) {
                RawDngControlPolicy.ControlState.CONFIRMED -> {
                    zoomStatus = ControlStatus.CONFIRMED
                    zoomFailureReason = null
                    confirmedZoomRatio = z.actualRatio
                }
                RawDngControlPolicy.ControlState.NOT_REQUESTED -> Unit
                else -> {
                    zoomStatus = ControlStatus.FAILED
                    zoomFailureReason = verification.zoom.reason
                    plannedZoom = null
                }
            }
        }
        if (e != null) {
            when (verification.ev.state) {
                RawDngControlPolicy.ControlState.CONFIRMED -> {
                    evStatus = ControlStatus.CONFIRMED
                    evFailureReason = null
                    confirmedEvIndex = e.index
                }
                RawDngControlPolicy.ControlState.NOT_REQUESTED -> Unit
                else -> {
                    evStatus = ControlStatus.FAILED
                    evFailureReason = verification.ev.reason
                    plannedEv = null
                }
            }
        }
        lastReadbackFailure = verification.failure
        return ReadbackOutcome.Evaluated(
            verification = verification,
            zoomConfirmed = if (verification.zoom.state == RawDngControlPolicy.ControlState.CONFIRMED) {
                confirmedZoomRatio
            } else null,
            evConfirmedIndex = if (verification.ev.state == RawDngControlPolicy.ControlState.CONFIRMED) {
                confirmedEvIndex
            } else null,
            failureReason = verification.failure,
            note = verification.notes.joinToString(";")
        )
    }

    /** 擷取本身失敗（含 timeout/rejected）：epoch 內才把待驗控制標成 FAILED。 */
    fun applyCaptureFailure(callbackEpoch: Long, reason: String): Boolean {
        if (callbackEpoch != epoch) return false
        if (plannedZoom != null) {
            zoomStatus = ControlStatus.FAILED
            zoomFailureReason = reason
            plannedZoom = null
        }
        if (plannedEv != null) {
            evStatus = ControlStatus.FAILED
            evFailureReason = reason
            plannedEv = null
        }
        lastReadbackFailure = reason
        return true
    }
}
