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

    /**
     * 點引擎 chip 時是否真的切換。
     * 明確選取：已選中早退（點已選的 FAST 不再反轉成 FULL）、停用項不可觸發；
     * 只有「未選中且可用」才 toggle（ViewModel 不需改）。
     */
    fun shouldToggle(activeEngine: EngineType, choice: Choice): Boolean =
        choice.enabled && activeEngine != choice.engine

    /** 換底片後 FAST 預覽是否應該立即更新（runtime 已由 cameraSnapshotRequest 刷新）。 */
    fun fastPreviewFollowsStock(): Boolean = true
}
