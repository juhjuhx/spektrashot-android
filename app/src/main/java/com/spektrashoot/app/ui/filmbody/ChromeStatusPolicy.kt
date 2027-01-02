package com.spektrashoot.app.ui.filmbody

import com.spektrashoot.app.model.EngineType
import com.spektrashoot.app.ui.state.EngineDisplayPolicy

/**
 * G2：相機頁「狀態可讀」單一純邏輯來源（JVM 可測，無 Compose 依賴）。
 *
 * 契約：
 * 1. 引擎永遠以「實際回報」為準，requested 只作為括號內的期望值；
 *    fallback 時必須寫出回退原因，不得把 requested 當成已生效。
 * 2. 渲染狀態（載入中 / FAILED / timeout / unsupported）一律給人類可讀字串，
 *    且不覆蓋既有的 shootReason（那是快門封鎖原因，另一件事）。
 * 3. 本檔不新增第二層 UI；它只產生給 R5 狀態列與 R5Panel.SETTINGS 的單行文字。
 *
 * 與既有 policy 的分工：
 * - EngineDisplayPolicy：requested/actual 的引擎名稱。
 * - FinderControlUiPolicy：取景層降級短標、EV/閃燈/測光的單一控制行。
 * - ChromeStatusPolicy（本檔）：把上面兩者收斂成「一行講清楚現在發生什麼」。
 */
object ChromeStatusPolicy {

    const val NO_REASON = "未回報原因"

    /** 引擎一行：`引擎：<actual>（要求 <requested>）`；fallback 時附原因。 */
    fun engineLine(
        requestedEngine: EngineType?,
        actualEngine: EngineType,
        fallbackReason: String?,
        applyStatus: String? = null,
        applyReason: String? = null,
        tier: String? = null
    ): String {
        val actual = EngineDisplayPolicy.darkroomEngineLabel(actualEngine)
        val tierSuffix = tier?.takeIf { it.isNotBlank() }?.let { " · 層級 $it" } ?: ""
        if (requestedEngine == null) {
            // 尚未渲染過：只說實際（目前）引擎，不假稱 requested 已生效。
            return "引擎：$actual（尚未渲染）$tierSuffix"
        }
        val requested = EngineDisplayPolicy.darkroomEngineLabel(requestedEngine)
        if (requestedEngine == actualEngine) {
            val apply = applyNote(applyStatus, applyReason)
            return "引擎：$actual（要求 $requested）$apply$tierSuffix"
        }
        val reason = fallbackReason?.takeIf { it.isNotBlank() } ?: NO_REASON
        return "引擎：$actual（要求 $requested，已回退：$reason）$tierSuffix"
    }

    /**
     * FAST 套用結果的附註：只有非 APPLIED 才說話（APPLIED 是常態，不占版面）。
     */
    fun applyNote(applyStatus: String?, applyReason: String?): String {
        if (applyStatus == null) return ""
        if (applyStatus == APPLY_APPLIED) return ""
        val reason = applyReason?.takeIf { it.isNotBlank() }
        return if (reason == null) " · $applyStatus" else " · $applyStatus：$reason"
    }

    /**
     * 渲染／載入狀態一行。優先序：busy > 明確錯誤 > 套用失敗 > 逾時 > 未套用。
     * 全部都不成立時回 null（不占版面）。
     */
    fun renderStateLine(
        busy: Boolean,
        errorMessage: String?,
        applyStatus: String?,
        applyReason: String?,
        degradedReason: String?
    ): String? {
        if (busy) return "處理中…"
        errorMessage?.takeIf { it.isNotBlank() }?.let { return "失敗：$it" }
        if (applyStatus == APPLY_FAILED) {
            val reason = applyReason?.takeIf { it.isNotBlank() } ?: NO_REASON
            return "套用失敗：$reason"
        }
        if (degradedReason != null && degradedReason.contains(TIMEOUT_TOKEN)) {
            val short = FinderControlUiPolicy.degradedShortLabel(degradedReason)
            return if (short == "預覽降級") "逾時：$degradedReason" else "逾時 · $short"
        }
        if (applyStatus == APPLY_IDENTITY) return "未套用底片（identity）"
        return null
    }

    /**
     * 不支援原因集合：把散落在各控制列的原因收成一份清單（空 = 全部支援）。
     * 呼叫端負責去重與顯示；本函式不改變任何控制狀態。
     */
    fun unsupportedReasons(
        controlNote: String?,
        evReason: String?,
        flashReason: String?,
        torchReason: String?,
        lensReason: String?,
        engineReason: String?
    ): List<String> = listOfNotNull(
        controlNote,
        evReason,
        flashReason,
        torchReason,
        lensReason,
        engineReason
    ).map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinct()

    fun unsupportedLine(reasons: List<String>): String? =
        if (reasons.isEmpty()) null else "不支援：" + reasons.joinToString("；")

    const val APPLY_APPLIED = "APPLIED"
    const val APPLY_FAILED = "FAILED"
    const val APPLY_IDENTITY = "IDENTITY"
    const val TIMEOUT_TOKEN = "TIMEOUT"
}
