package com.spektrashoot.app.ui.state

import com.spektrashoot.app.model.EngineType

/**
 * R11 follow-up：引擎顯示以實際狀態為準，不把「請求」當成「已生效」。
 *
 * - 暗房標題顯示最近一次真實渲染回報的引擎（[EngineType]）；runtime fallback
 *   成 FAST 時不可仍寫「完整光譜」。
 * - 相機頁引擎選擇徽章在 Vulkan 不可用時只能顯示 FAST，避免使用者以為
 *   SPECTRAL 已可用。
 */
object EngineDisplayPolicy {

    fun darkroomEngineLabel(actualEngine: EngineType): String =
        if (actualEngine == EngineType.SPECTRAL) "完整光譜" else "FAST 快顯"

    fun cameraSelectorEngine(
        requestedEngine: EngineType,
        vulkanAvailable: Boolean
    ): EngineType =
        if (requestedEngine == EngineType.SPECTRAL && vulkanAvailable) {
            EngineType.SPECTRAL
        } else {
            EngineType.FAST
        }

    fun cameraSelectorLabel(
        requestedEngine: EngineType,
        vulkanAvailable: Boolean
    ): String = if (cameraSelectorEngine(requestedEngine, vulkanAvailable) == EngineType.SPECTRAL) {
        "SPECTRAL"
    } else {
        "FAST"
    }

    fun isSpectralBadge(
        requestedEngine: EngineType,
        vulkanAvailable: Boolean
    ): Boolean = cameraSelectorEngine(requestedEngine, vulkanAvailable) == EngineType.SPECTRAL
}
