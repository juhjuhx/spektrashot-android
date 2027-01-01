package com.spektrashoot.app.render

import com.spektrashoot.app.model.FilmPreset
import com.spektrashoot.app.ui.state.ControlStatus

/**
 * DOTS-02 GPU PREVIEW 的型別化契約（vc41）。
 *
 * CameraX `CameraEffect` + `SurfaceProcessor` 只在 FAST 即時預覽路徑使用；
 * 狀態由 [GpuPreviewStatus] 誠實回報：
 * - [GpuPreviewStatus.ACTIVE] 才算「GPU 即時底片」生效；
 * - [GpuPreviewStatus.UNAVAILABLE] / [GpuPreviewStatus.FAILED] 一律退回既有
 *   ImageAnalysis CPU 路徑，不宣稱 GPU。
 */
enum class GpuPreviewStatus {
    IDLE,
    ACTIVE,
    UNAVAILABLE,
    FAILED;

    val isGpuActive: Boolean get() = this == ACTIVE
}

object GpuPreviewPolicy {
    const val TARGET_PREVIEW_ONLY = "PREVIEW"
    const val MODE_GPU = "GPU_SURFACE_PROCESSOR"
    const val MODE_CPU = "CPU_IMAGE_ANALYSIS"
    const val REASON_GL_UNAVAILABLE = "GPU_PREVIEW:GL_UNAVAILABLE"
    const val REASON_PROCESSOR_FAILED = "GPU_PREVIEW:PROCESSOR_FAILED"
    const val REASON_ENGINE_NOT_FAST = "GPU_PREVIEW:ENGINE_NOT_FAST"

    /** GPU 尚未失敗（且不是已被判定不可用）時才掛上 CameraEffect。 */
    fun shouldAttach(status: GpuPreviewStatus): Boolean =
        status != GpuPreviewStatus.FAILED && status != GpuPreviewStatus.UNAVAILABLE

    /** 誠實模式標籤：只有 ACTIVE 才能寫 GPU_SURFACE_PROCESSOR。 */
    fun modeLabel(status: GpuPreviewStatus): String =
        if (status == GpuPreviewStatus.ACTIVE) MODE_GPU else MODE_CPU

    fun clampStrength(strength: Float): Float = strength.coerceIn(0f, 1f)

    /**
     * 3x3 列主序 (row-major) 底片矩陣 → GLSL mat3 上傳用行主序 (column-major) 9 值。
     * 目標是讓 shader 的 `M * rgb` 等於 GlesFilmRenderer 的 3x3 矩陣乘法。
     */
    fun matrixColumns(matrix: FloatArray): FloatArray {
        require(matrix.size >= 9) { "film matrix must be 3x3" }
        return floatArrayOf(
            matrix[0], matrix[3], matrix[6],
            matrix[1], matrix[4], matrix[7],
            matrix[2], matrix[5], matrix[8]
        )
    }

    /** 與 GlesFilmRenderer 相同的混色公式輸入：回傳 (GLSL 欄主序矩陣, 夾住的強度)。 */
    fun blendInputs(preset: FilmPreset, strength: Float?): Pair<FloatArray, Float> =
        matrixColumns(preset.matrix) to clampStrength(strength ?: preset.strength)
}

data class FlashReadbackMapping(
    val requestedMode: Int,
    val confirmedMode: Int,
    val status: ControlStatus,
    val reason: String?
)

/**
 * vc91：A 路 readback → UI 的誠實映射。
 * 未提供的欄位只能用安全預設；requested 永不冒充 confirmed。
 */
object Vc91ReadbackPolicy {
    const val UNKNOWN_CONFIRMED_MODE = -1
    const val DEFAULT_PREVIEW_STAGE = "NATIVE_ONLY"

    fun mapFlash(
        requestedMode: Int?,
        currentFlashMode: Int,
        confirmedMode: Int?,
        rawStatus: ControlStatus?,
        reason: String?,
        finderReady: Boolean,
        bindEpoch: Long
    ): FlashReadbackMapping {
        var status = rawStatus ?: ControlStatus.IDLE
        var confirmed = confirmedMode ?: UNKNOWN_CONFIRMED_MODE
        // finder/readback 不在可用 epoch：不可把預設值或舊回讀當成確認。
        if (!finderReady || bindEpoch < 0L) {
            confirmed = UNKNOWN_CONFIRMED_MODE
            if (status == ControlStatus.CONFIRMED) status = ControlStatus.INCONCLUSIVE
        }
        if (status == ControlStatus.CONFIRMED && confirmed < 0) {
            status = ControlStatus.INCONCLUSIVE
        }
        return FlashReadbackMapping(
            requestedMode = requestedMode ?: currentFlashMode,
            confirmedMode = confirmed,
            status = status,
            reason = reason
        )
    }

    fun previewRequestedStage(raw: String?, fallback: String = DEFAULT_PREVIEW_STAGE): String =
        raw?.takeIf { it.isNotBlank() } ?: fallback.ifBlank { DEFAULT_PREVIEW_STAGE }
}
