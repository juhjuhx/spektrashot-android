package com.spektrashoot.app.camera

/**
 * R5 / B3(i) — CameraX `OUTPUT_FORMAT_RAW_JPEG` 雙回呼結果彙整器（純 Kotlin，JVM 可測）。
 *
 * CameraX 1.6.2 的雙輸出 `takePicture(rawOptions, jpegOptions, executor, callback)`
 * 會對每個格式各呼叫一次 callback，**順序不保證**（RAW 先或 JPEG 先），
 * 失敗時也可能只回來其中一個。本類別負責：
 *   - 接受任意順序的 RAW / JPEG 成功回呼；
 *   - 重複回呼（同格式第二次）直接忽略，不誤判完成；
 *   - 逾時（deadline）確定性收斂：只有 RAW 成功時回報 RAW_ONLY（部分成功，
 *     保留 RAW 原檔）；只有 JPEG 成功時回報 JPEG_ONLY；兩者皆無 → FAILED；
 *   - 錯誤回呼：根據目前已有的另一格式結果，收斂成 RAW_ONLY / JPEG_ONLY / FAILED。
 *
 * 執行緒安全：所有入口皆 `@Synchronized`，terminal 只會被回報一次（之後回 null）。
 * [Terminal.error] 為非 null 時代表部分成功或失敗的誠實原因。
 */
class RawJpegCaptureTracker(
    private val expectJpeg: Boolean,
    private val deadlineMs: Long = DEADLINE_MS
) {

    enum class Outcome {
        /** 仍在等待（不應出現在 [Terminal] 中）。 */
        PENDING,
        /** 要求的格式全部到齊且非空。 */
        COMPLETE,
        /** 只拿到 RAW（JPEG 缺失或失敗）；保留 RAW 原檔，屬部分成功。 */
        RAW_ONLY,
        /** 只拿到 JPEG（RAW 缺失或失敗）；RAW 目標失敗，JPEG 不冒充 RAW。 */
        JPEG_ONLY,
        /** 兩者皆無。 */
        FAILED
    }

    data class Terminal(
        val outcome: Outcome,
        val reason: String? = null
    )

    private var rawSaved = false
    private var jpegSaved = false
    private var finished = false

    val isFinished: Boolean
        @Synchronized get() = finished

    val effectiveDeadlineMs: Long get() = deadlineMs

    /** CameraX 回呼 `OutputFileResults.getImageFormat() == ImageFormat.RAW_SENSOR`。 */
    @Synchronized
    fun onRawSaved(): Terminal? = when {
        finished -> null
        rawSaved -> null // 重複回呼：忽略
        else -> {
            rawSaved = true
            if (!expectJpeg) finish(Outcome.COMPLETE) else finishIfComplete()
        }
    }

    /** CameraX 回呼 `OutputFileResults.getImageFormat() == ImageFormat.JPEG`。 */
    @Synchronized
    fun onJpegSaved(): Terminal? = when {
        finished -> null
        !expectJpeg -> null
        jpegSaved -> null // 重複回呼：忽略
        else -> {
            jpegSaved = true
            finishIfComplete()
        }
    }

    /** CameraX `OnImageSavedCallback.onError` 或任何擷取層錯誤。 */
    @Synchronized
    fun onFailure(reason: String): Terminal? {
        if (finished) return null
        return when {
            rawSaved && jpegSaved -> finish(Outcome.COMPLETE)
            rawSaved -> finish(Outcome.RAW_ONLY, "JPEG_FAILED: $reason")
            jpegSaved -> finish(Outcome.JPEG_ONLY, "RAW_FAILED: $reason")
            else -> finish(Outcome.FAILED, reason)
        }
    }

    /** 逾時（由呼叫端 `Handler.postDelayed` 觸發）。 */
    @Synchronized
    fun onTimeout(): Terminal? {
        if (finished) return null
        return when {
            rawSaved && jpegSaved -> finish(Outcome.COMPLETE)
            expectJpeg && rawSaved -> finish(Outcome.RAW_ONLY, "DEADLINE_MISSING_JPEG")
            expectJpeg && jpegSaved -> finish(Outcome.JPEG_ONLY, "DEADLINE_MISSING_RAW")
            !expectJpeg && rawSaved -> finish(Outcome.COMPLETE)
            !expectJpeg && jpegSaved -> finish(Outcome.JPEG_ONLY, "DEADLINE_UNEXPECTED_JPEG_ONLY")
            else -> finish(Outcome.FAILED, "DEADLINE")
        }
    }

    private fun finishIfComplete(): Terminal? = when {
        expectJpeg && rawSaved && jpegSaved -> finish(Outcome.COMPLETE)
        expectJpeg && jpegSaved && !rawSaved -> null
        else -> null
    }

    private fun finish(outcome: Outcome, reason: String? = null): Terminal {
        finished = true
        return Terminal(outcome, reason)
    }

    companion object {
        /** 雙輸出的預設 deadline（毫秒）；逾時才由 [onTimeout] 收斂，不提前假成功。 */
        const val DEADLINE_MS = 8_000L
    }
}
