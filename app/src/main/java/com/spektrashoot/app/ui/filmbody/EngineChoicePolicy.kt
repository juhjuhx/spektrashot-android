package com.spektrashoot.app.ui.filmbody

import com.spektrashoot.app.model.EngineType

/**
 * P0 急修（UI 切片）：引擎（FAST 快顯／FULL 完整光譜）的可選性。
 *
 * 規則（P0 工單第 2 項）：「換底片即更新 FAST 預覽；FULL 只在可用時可選」。
 * FULL 不可用時不可選、且要說明原因，不顯示一個按了沒反應的選項。
 */
object EngineChoicePolicy {

    data class Choice(
        val engine: EngineType,
        val label: String,
        val enabled: Boolean,
        val selected: Boolean,
        val reason: String?
    )

    fun choices(
        activeEngine: EngineType,
        vulkanAvailable: Boolean,
        vulkanInitError: String?
    ): List<Choice> {
        val fullEnabled = vulkanAvailable
        val fullReason = if (vulkanAvailable) null
        else "FULL 不可用：" + (vulkanInitError?.takeIf { it.isNotBlank() } ?: "未找到支援的 Vulkan 裝置")
        return listOf(
            Choice(
                engine = EngineType.FAST,
                label = "FAST 快顯",
                enabled = true,
                selected = activeEngine == EngineType.FAST,
                reason = null
            ),
            Choice(
                engine = EngineType.SPECTRAL,
                label = "FULL 完整光譜",
                enabled = fullEnabled,
                selected = activeEngine == EngineType.SPECTRAL,
                reason = fullReason
            )
        )
    }

    /** 換底片後 FAST 預覽是否應該立即更新（runtime 已由 cameraSnapshotRequest 刷新）。 */
    fun fastPreviewFollowsStock(): Boolean = true
}
