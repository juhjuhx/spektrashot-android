package com.spektrashoot.app.ui

import com.spektrashoot.app.camera.QualityMode

/**
 * DOTS-13（R5-B）— 設定面板的純文字/狀態策略。
 *
 * 沿用既有「設定與關於」面板（[DiagnosticsDialog]），不新增第二個設定畫面：
 * 拍攝品質、快門回饋（觸感/音效/動態）與儲存位置說明都集中在同一處。
 * 純 JVM 可測，不含 Android 相依。
 */
object SettingsPanelPolicy {

    /** 原片（App 專屬外部目錄下的相對路徑；移除 App 會清除，需靠匯出保存）。 */
    const val ORIGINALS_SUBPATH = "SpektraShot/originals"

    /** 成片匯出路徑（MediaStore，Pictures/SpektraShot）。 */
    const val EXPORTS_LABEL = "Pictures/SpektraShot"

    /** 品質模式的誠實顯示名稱（不承諾未支援的能力）。 */
    fun qualityLabel(mode: QualityMode): String = when (mode) {
        QualityMode.AUTO -> "自動（預設 JPEG）"
        QualityMode.MAX_QUALITY -> "最高畫質"
        QualityMode.RAW -> "RAW（DNG）"
        QualityMode.RAW_PLUS_JPEG -> "RAW + JPEG"
        QualityMode.MANUAL -> "手動"
        QualityMode.MAX_RESOLUTION -> "最高解析度 RAW"
        QualityMode.ULTRA_HDR -> "Ultra HDR"
    }

    /**
     * 下一個可用的品質模式（循環）；目前模式不在可用清單時取下一個名單中的最後一個，
     * 清單為空時維持不變（不會假裝切換成功）。
     */
    fun nextQualityMode(current: QualityMode, available: List<QualityMode>): QualityMode {
        if (available.isEmpty()) return current
        val idx = available.indexOf(current)
        if (idx < 0) return available.last()
        return available[(idx + 1) % available.size]
    }

    /** 可用空間的人類可讀格式；負值代表查不到 → 誠實顯示「未知」。 */
    fun formatBytes(bytes: Long): String {
        if (bytes < 0L) return "未知"
        val gb = bytes.toDouble() / (1024.0 * 1024.0 * 1024.0)
        if (gb >= 1.0) {
            return String.format(java.util.Locale.US, "%.1f GB", gb)
        }
        val mb = bytes.toDouble() / (1024.0 * 1024.0)
        return String.format(java.util.Locale.US, "%.0f MB", mb)
    }

    /** 儲存位置摘要：原片與成片分開講清楚，避免把「匯出到相簿」誤當成原片備份。 */
    fun storageSummary(freeBytes: Long): String =
        "原片：App 專屬 $ORIGINALS_SUBPATH（移除 App 會清除，請用匯出保存）\n" +
            "成片：$EXPORTS_LABEL（MediaStore）\n" +
            "可用空間：${formatBytes(freeBytes)}"
}
