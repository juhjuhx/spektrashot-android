package com.spektrashoot.app.ui.filmbody

/**
 * P0 急修（UI 切片）：把綁定降級／錯誤、鏡頭焦段、曝光控制與換底片引擎的
 * 呈現規則抽成純函式，讓「要求值不得冒充確認值」「不支援不得假裝生效」
 * 這兩條鐵則可以在 JVM 上斷言，而不是埋在 Composable 的字串拼接裡。
 *
 * 本檔只讀 runtime 已凍結的契約欄位：
 *  - `CameraUiState.previewDegradedReason`（"GPU_PREVIEW:BIND_FAILED" /
 *    "LIVE_PREVIEW:BIND_FAILED"）
 *  - `CameraUiState.bindError`
 *  - `cameraManager.retryPreview()`
 */
object CameraFeedbackPolicy {

    const val DEGRADED_GPU_PREVIEW = "GPU_PREVIEW:BIND_FAILED"
    const val DEGRADED_LIVE_PREVIEW = "LIVE_PREVIEW:BIND_FAILED"
    const val DEGRADED_STANDARD_JPEG = "STANDARD_JPEG:FALLBACK"
    const val DEGRADED_GPU_FIRST_FRAME_TIMEOUT = "GPU_PREVIEW:FIRST_FRAME_TIMEOUT"
    const val DEGRADED_OPTIONAL_DROPPED = "PREVIEW_BIND:OPTIONAL_DROPPED"

    /** 降級原因的人話；未知代碼也要說清楚，不能吞掉。 */
    fun degradedLabel(reason: String?): String? {
        if (reason == null) return null
        return when (reason) {
            DEGRADED_GPU_PREVIEW -> "GPU 底片預覽不可用 · 已降級（CPU 即時預覽）"
            DEGRADED_LIVE_PREVIEW -> "即時分析不可用 · 已降級（原生預覽）"
            DEGRADED_STANDARD_JPEG -> "已降級為標準 JPEG 取景（相機可拍，重試可恢復完整設定）"
            DEGRADED_GPU_FIRST_FRAME_TIMEOUT -> "GPU 預覽首幀逾時 · 已降級（CPU 即時預覽）"
            DEGRADED_OPTIONAL_DROPPED -> "已降級：移除非必要預覽功能（相機可拍，重試可恢復）"
            else -> "預覽降級：$reason"
        }
    }

    /**
     * 綁定例外只留第一行、去掉類名與堆疊、壓成單行並限長。
     * 完整堆疊只進 logcat 診斷，不覆蓋取景窗。
     */
    fun sanitizeBindError(bindError: String?): String? {
        val raw = bindError?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val firstLine = raw.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: return null
        val singleLine = firstLine.replace(Regex("\\s+"), " ")
        val colon = singleLine.indexOf(": ")
        val head = if (colon > 0) singleLine.substring(0, colon) else ""
        val withoutClass = if (head.matches(Regex("[A-Za-z_$][A-Za-z0-9_$.]*"))) {
            singleLine.substring(colon + 2).trim()
        } else {
            singleLine
        }
        val safe = withoutClass.ifEmpty { singleLine }
        return if (safe.length <= 80) safe else safe.take(79) + "…"
    }

    /**
     * 錯誤條內容（降級優先於綁定失敗，因為兩者可同時存在）。
     * null 代表沒有可見錯誤。
     */
    fun bannerText(degradedReason: String?, bindError: String?): String? {
        degradedLabel(degradedReason)?.let { return it }
        return sanitizeBindError(bindError)?.let { "相機尚未就緒／重試：$it" }
    }

    /**
     * 重試按鈕是否可用。降級或綁定失敗都要能重試；沒有錯誤時不顯示按鈕，
     * 而不是顯示一個沒用的鈕。
     */
    fun retryEnabled(degradedReason: String?, bindError: String?): Boolean =
        !degradedReason.isNullOrBlank() || !bindError.isNullOrBlank()

    /**
     * 綁定失敗時取景窗的文案。不可只說「黑屏」：要說明是綁定失敗、可重試。
     * 降級不是失敗，原生 Preview 仍在串流，文案要區分。
     */
    /**
     * 串流可見但幾何未確認時的**細提示**（edge banner），不遮住原生 Preview。
     * 回傳 null 代表不需要提示。
     */
    fun geometryBannerText(geometryReady: Boolean, bindError: String?, degradedReason: String?): String? {
        if (geometryReady) return null
        if (sanitizeBindError(bindError) != null) return "相機尚未就緒／重試"
        return "取景幾何確認中（畫面可見，先不拍攝）"
    }

    /**
     * 快門是否可按：必須同時有「相機狀態可拍」與「幾何已確認（finder.ready）」。
     * 幾何未確認時禁止拍攝，並回傳原因——不靠遮罩假裝擋住。
     */
    fun shootBlockReason(cameraReady: Boolean, finderReady: Boolean): String? = when {
        !cameraReady -> "相機尚未就緒／重試"
        !finderReady -> "取景幾何未確認（可看不可拍）"
        else -> null
    }

    fun shootEnabled(cameraReady: Boolean, finderReady: Boolean): Boolean =
        shootBlockReason(cameraReady, finderReady) == null

    fun finderStatusText(
        cameraStateName: String,
        geometryReady: Boolean,
        degradedReason: String?,
        bindError: String?
    ): String? {
        if (cameraStateName == "CAMERA_PERMISSION_REQUESTED") return null
        if (sanitizeBindError(bindError) != null) return "相機尚未就緒／重試"
        if (!geometryReady) return "取景幾何確認中…"
        if (!degradedReason.isNullOrBlank()) return degradedLabel(degradedReason)
        return null
    }

    /** 重試必須真的走 cameraManager.retryPreview()，不是只改 UI 旗標。 */
    fun retryAction(): String = "retryPreview"
}
