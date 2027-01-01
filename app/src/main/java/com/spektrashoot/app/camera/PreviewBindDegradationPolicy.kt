package com.spektrashoot.app.camera

/**
 * P0 急修：CameraX 綁定降級階梯。
 *
 * 一次綁定包含必要 use case（Preview + ImageCapture）與可選功能（GPU 底片效果、
 * 即時分析）。可選功能與裝置／當下鏡頭組合不相容時只能降級它自己，不能讓整組
 * 綁定失敗、把原生預覽也一起黑掉。
 */
object PreviewBindDegradationPolicy {

    /** GPU 預覽效果無法加入綁定 → 降級為 CPU 即時底片預覽（保留即時分析）。 */
    const val REASON_GPU_PREVIEW_BIND_FAILED = "GPU_PREVIEW:BIND_FAILED"

    /** 即時分析也無法加入綁定 → 只留 Preview + ImageCapture 的原生預覽。 */
    const val REASON_LIVE_PREVIEW_BIND_FAILED = "LIVE_PREVIEW:BIND_FAILED"

    enum class Step { DROP_EFFECT, DROP_ANALYSIS }

    /**
     * 全組綁定失敗後的降級順序：
     *  1. 有 GPU 效果 → 先丟掉效果（保留即時分析 → CPU 即時底片預覽）
     *  2. 有即時分析 → 再丟掉分析（只留 Preview + ImageCapture → 原生預覽）
     *
     * 沒有任何可選功能時回傳空清單（呼叫端重拋主綁定的例外）。
     */
    fun steps(hasEffect: Boolean, hasAnalysis: Boolean): List<Step> {
        val steps = ArrayList<Step>(2)
        if (hasEffect) steps.add(Step.DROP_EFFECT)
        if (hasAnalysis) steps.add(Step.DROP_ANALYSIS)
        return steps
    }

    fun reasonFor(step: Step): String = when (step) {
        Step.DROP_EFFECT -> REASON_GPU_PREVIEW_BIND_FAILED
        Step.DROP_ANALYSIS -> REASON_LIVE_PREVIEW_BIND_FAILED
    }
}

/**
 * P0 急修（Android 16 BIND_FAIL）：CameraX 綁定候選策略。
 *
 * 舊降級流程重用了「已失敗的 use cases」，而且當 Preview + ImageCapture 這組
 * 必要組合本身就不被 CameraX 接受時（例如 Android 16 上自訂 ResolutionFilter
 * 的 PreviewConfig + ImageCaptureConfig 沒有可用 surface combination），
 * `steps(false, false)` 會回空清單，整個 session 直接 BIND_FAIL。
 *
 * 這裡改成有限的三個候選，每次都重新建立 use cases：
 *  1. [Kind.CURRENT_CONFIG]：保留現行設定（自訂 Preview / ImageCapture、
 *     手動 Camera2 interop、RAW / Ultra HDR、GPU 與分析）。
 *  2. [Kind.NO_OPTIONAL]：移除 GPU effect 與 ImageAnalysis，只留 Preview +
 *     ImageCapture。
 *  3. [Kind.STANDARD_JPEG]：全新 `Preview.Builder()` + `ImageCapture.Builder()`
 *     的標準 JPEG；不套自訂 ResolutionFilter、強制尺寸／比例、RAW / Ultra HDR、
 *     手動 Camera2 interop，完全交給 CameraX 協商。
 *
 * 同一輪只跑這三個候選，不循環重綁。
 */
object PreviewBindCandidatePolicy {
    const val REASON_STANDARD_JPEG_FALLBACK = "STANDARD_JPEG:FALLBACK"
    const val REASON_OPTIONAL_FEATURES_DROPPED = "PREVIEW_BIND:OPTIONAL_DROPPED"

    enum class Kind {
        CURRENT_CONFIG,
        NO_OPTIONAL,
        STANDARD_FEATURES,
        STANDARD_ANALYSIS,
        STANDARD_JPEG
    }

    data class Candidate(
        val kind: Kind,
        val includesEffect: Boolean,
        val includesAnalysis: Boolean,
        /** true = 現行自訂 use case 設定（候選 1／2）；false = 標準 JPEG 協商（候選 3）。 */
        val usesCurrentUseCaseConfig: Boolean,
        val standardJpeg: Boolean,
        val usesCustomResolutionFilter: Boolean,
        val usesForcedSizeOrAspect: Boolean,
        val usesRawOrUltraHdr: Boolean,
        val usesManualCamera2Interop: Boolean,
        val reason: String?
    )

    private fun currentConfig(hasEffect: Boolean, hasAnalysis: Boolean) = Candidate(
        kind = Kind.CURRENT_CONFIG,
        includesEffect = hasEffect,
        includesAnalysis = hasAnalysis,
        usesCurrentUseCaseConfig = true,
        standardJpeg = false,
        usesCustomResolutionFilter = true,
        usesForcedSizeOrAspect = true,
        usesRawOrUltraHdr = true,
        usesManualCamera2Interop = true,
        reason = null
    )

    private fun noOptional(reason: String?) = Candidate(
        kind = Kind.NO_OPTIONAL,
        includesEffect = false,
        includesAnalysis = false,
        usesCurrentUseCaseConfig = true,
        standardJpeg = false,
        usesCustomResolutionFilter = true,
        usesForcedSizeOrAspect = true,
        usesRawOrUltraHdr = true,
        usesManualCamera2Interop = true,
        reason = reason
    )

    /**
     * 標準 builder 協商，但保留 requested 的 analysis / GPU effect。
     * 自訂 ResolutionFilter／手動 interop／RAW 仍全部剝除，因此不會重蹈
     * vc90 標準 JPEG fallback 一次把即時效果與分析全丟掉的問題。
     */
    private fun standard(
        kind: Kind,
        includesEffect: Boolean,
        includesAnalysis: Boolean,
        reason: String?
    ) = Candidate(
        kind = kind,
        includesEffect = includesEffect,
        includesAnalysis = includesAnalysis,
        usesCurrentUseCaseConfig = false,
        standardJpeg = true,
        usesCustomResolutionFilter = false,
        usesForcedSizeOrAspect = false,
        usesRawOrUltraHdr = false,
        usesManualCamera2Interop = false,
        reason = reason
    )

    fun candidates(hasEffect: Boolean, hasAnalysis: Boolean): List<Candidate> {
        if (!hasEffect && !hasAnalysis) {
            return listOf(
                currentConfig(false, false),
                noOptional(null),
                standard(Kind.STANDARD_JPEG, false, false, REASON_STANDARD_JPEG_FALLBACK)
            )
        }
        val result = mutableListOf(currentConfig(hasEffect, hasAnalysis))
        if (hasEffect) {
            // 先保留兩項 requested 能力，只把自訂設定換成標準協商。
            result += standard(
                Kind.STANDARD_FEATURES,
                includesEffect = true,
                includesAnalysis = hasAnalysis,
                reason = null
            )
            if (hasAnalysis) {
                // GPU 綁定失敗時至少恢復 CPU 即時分析，不讓拍照 fallback
                // 直接吃掉整個取景效果。
                result += standard(
                    Kind.STANDARD_ANALYSIS,
                    includesEffect = false,
                    includesAnalysis = true,
                    reason = PreviewBindDegradationPolicy.REASON_GPU_PREVIEW_BIND_FAILED
                )
            }
        } else if (hasAnalysis) {
            result += standard(
                Kind.STANDARD_ANALYSIS,
                includesEffect = false,
                includesAnalysis = true,
                reason = null
            )
        }
        result += standard(Kind.STANDARD_JPEG, false, false, REASON_STANDARD_JPEG_FALLBACK)
        return result
    }
}

/** 一次候選嘗試所建立、實際交給 binder 的 use cases（可由測試注入假物件）。 */
data class PreviewBindAttemptUseCases<U>(
    val candidate: PreviewBindCandidatePolicy.Candidate,
    val useCases: U,
    val cleanup: () -> Unit = {}
)

fun interface PreviewBindAttemptFactory<U> {
    fun create(
        candidate: PreviewBindCandidatePolicy.Candidate,
        epoch: Long,
        attemptIndex: Int
    ): PreviewBindAttemptUseCases<U>
}

fun interface PreviewBindBinder<OWNER, SELECTOR, U, CAMERA> {
    fun bind(owner: OWNER, selector: SELECTOR, useCases: U): CAMERA
}

data class PreviewBindAttemptRecord(
    val index: Int,
    val kind: PreviewBindCandidatePolicy.Kind,
    val reason: String?,
    val succeeded: Boolean,
    val error: String? = null
)

sealed class PreviewBindRoundResult<U, CAMERA> {
    data class Bound<U, CAMERA>(
        val camera: CAMERA,
        val candidate: PreviewBindCandidatePolicy.Candidate,
        val useCases: U,
        val attempts: List<PreviewBindAttemptRecord>
    ) : PreviewBindRoundResult<U, CAMERA>()

    data class Exhausted<U, CAMERA>(
        val lastError: Throwable,
        val errors: List<Throwable>,
        val attempts: List<PreviewBindAttemptRecord>
    ) : PreviewBindRoundResult<U, CAMERA>()

    /** bind epoch 已在嘗試途中被換掉（切鏡／取消）：舊結果必須丟棄。 */
    data class Stale<U, CAMERA>(
        val epoch: Long,
        val attempts: List<PreviewBindAttemptRecord>,
        val cancelledAfterBind: Boolean
    ) : PreviewBindRoundResult<U, CAMERA>()
}

/**
 * 有限候選綁定執行器：每次嘗試都向 factory 要一組全新 use cases、交給注入的
 * binder；失敗立即 cleanup，絕不重用已失敗的 use cases。
 *
 * 呼叫端可把 CameraX 的 `provider.bindToLifecycle(...)` 包成 [PreviewBindBinder]，
 * JVM 測試則可注入假 binder / 假 factory 來檢查「實際建立的 use case 物件」與
 * epoch 取消行為。
 */
class PreviewBindRunner<OWNER, SELECTOR, U, CAMERA>(
    private val factory: PreviewBindAttemptFactory<U>,
    private val binder: PreviewBindBinder<OWNER, SELECTOR, U, CAMERA>,
    private val releaseCamera: (CAMERA) -> Unit = {},
    private val unbindAll: () -> Unit = {}
) {
    fun run(
        owner: OWNER,
        selector: SELECTOR,
        epoch: Long,
        candidates: List<PreviewBindCandidatePolicy.Candidate>,
        isCurrentEpoch: (Long) -> Boolean = { true }
    ): PreviewBindRoundResult<U, CAMERA> {
        val records = ArrayList<PreviewBindAttemptRecord>(candidates.size)
        val errors = ArrayList<Throwable>(candidates.size)
        var lastError: Throwable? = null
        var index = 0
        for (candidate in candidates) {
            if (!isCurrentEpoch(epoch)) {
                return PreviewBindRoundResult.Stale(epoch, records, cancelledAfterBind = false)
            }
            index++
            var attempt: PreviewBindAttemptUseCases<U>? = null
            try {
                attempt = factory.create(candidate, epoch, index)
                if (!isCurrentEpoch(epoch)) {
                    runCatching { attempt.cleanup() }
                    records.add(PreviewBindAttemptRecord(index, candidate.kind, candidate.reason, false, "STALE_EPOCH"))
                    return PreviewBindRoundResult.Stale(epoch, records, cancelledAfterBind = false)
                }
                val camera = binder.bind(owner, selector, attempt.useCases)
                if (!isCurrentEpoch(epoch)) {
                    runCatching { releaseCamera(camera) }
                    runCatching { attempt.cleanup() }
                    records.add(PreviewBindAttemptRecord(index, candidate.kind, candidate.reason, false, "STALE_EPOCH"))
                    return PreviewBindRoundResult.Stale(epoch, records, cancelledAfterBind = true)
                }
                records.add(PreviewBindAttemptRecord(index, candidate.kind, candidate.reason, true))
                return PreviewBindRoundResult.Bound(camera, candidate, attempt.useCases, records)
            } catch (e: Throwable) {
                lastError = e
                errors.add(e)
                records.add(
                    PreviewBindAttemptRecord(
                        index,
                        candidate.kind,
                        candidate.reason,
                        false,
                        e.message ?: e.javaClass.simpleName
                    )
                )
                runCatching { attempt?.cleanup() }
                runCatching { unbindAll() }
                if (!isCurrentEpoch(epoch)) {
                    return PreviewBindRoundResult.Stale(epoch, records, cancelledAfterBind = false)
                }
            }
        }
        return PreviewBindRoundResult.Exhausted(
            lastError = lastError ?: IllegalStateException("NO_BIND_CANDIDATES"),
            errors = errors,
            attempts = records
        )
    }
}
