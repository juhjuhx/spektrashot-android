package com.spektrashoot.app.ui.filmbody

import com.spektrashoot.app.camera.PreviewEvidencePolicy
import com.spektrashoot.app.camera.PreviewEvidencePolicy.Evidence
import com.spektrashoot.app.model.EngineType
import com.spektrashoot.app.render.LiveFilmPreview

/**
 * P0 #107 lane D（UI 接真狀態）：取景狀態的誠實呈現。
 *
 * 鐵則（#107 lane A 契約）：
 *  - `ui.previewEvidence == NONE / STREAM_ONLY` 時，原生預覽只有串流狀態、沒有像素證據，
 *    **不可宣稱「即時底片」已生效**——此時標籤一律是「原生預覽（無即時底片效果）」。
 *  - `ui.previewStage` 只描述綁定層（NATIVE_ONLY / WITH_ANALYSIS / WITH_GPU），不是像素證據；
 *    兩者分開顯示，不互相冒充。
 *  - `ui.controlNote` 非空時，代表鏡頭／變焦／EV／閃光等控制被拒或未支援，必須讓使用者看得到。
 */
object PreviewStatusPolicy {

    const val STAGE_NATIVE = "NATIVE_ONLY"
    const val STAGE_ANALYSIS = "WITH_ANALYSIS"
    const val STAGE_GPU = "WITH_GPU"

    data class Status(
        /** 取景層（綁定層級）的人話。 */
        val stageLabel: String,
        /** 像素證據的人話（來自 runtime PreviewEvidencePolicy.label）。 */
        val evidenceLabel: String,
        /** 即時預覽標籤：只有真影格證據才可能出現「即時底片預覽」。 */
        val liveLabel: String,
        /** 目前標籤是否宣稱「即時底片」已生效。 */
        val claimsLiveFilm: Boolean
    ) {
        /** 控制列上顯示的一行：層級 + 證據。 */
        val line: String get() = "$stageLabel · $evidenceLabel"
    }

    fun stageLabel(stageName: String): String = when (stageName) {
        STAGE_GPU -> "取景層：GPU 底片預覽"
        STAGE_ANALYSIS -> "取景層：分析幀即時預覽"
        else -> "取景層：原生預覽"
    }

    fun evidenceLabel(evidence: Evidence): String = PreviewEvidencePolicy.label(evidence)

    /**
     * 即時預覽標籤。沒有真影格證據（NONE / STREAM_ONLY）時一律不可宣稱即時底片，
     * 即使 `liveActive && effectApplied` 為 true 也一樣——串流狀態不等於像素。
     */
    fun liveLabel(
        engine: EngineType,
        liveActive: Boolean,
        effectApplied: Boolean,
        evidence: Evidence,
        previewEnabled: Boolean = true
    ): String {
        if (!previewEnabled) return LiveFilmPreview.UNAVAILABLE_LABEL
        if (!PreviewEvidencePolicy.isFrameEvidence(evidence)) {
            return LiveFilmPreview.UNAVAILABLE_LABEL
        }
        // R11 C：即時預覽只會套 FAST 色彩矩陣（CPU 分析幀或 GPU effect）。即使使用者
        // 要求 FULL/SPECTRAL，也不能把 requested engine 當成預覽已走光譜而顯示
        // 「近似」；有實際效果證據時一律以 FAST 呈現，否則維持原生預覽。
        val previewEngine = if (effectApplied) EngineType.FAST else engine
        return LiveFilmPreview.plan(previewEngine, liveActive, effectApplied).previewLabel
    }

    fun claimsLiveFilm(label: String): Boolean = label.contains(LiveFilmPreview.LIVE_LABEL)

    fun status(
        engine: EngineType,
        stageName: String,
        evidence: Evidence,
        liveActive: Boolean,
        effectApplied: Boolean,
        previewEnabled: Boolean = true
    ): Status {
        val label = liveLabel(engine, liveActive, effectApplied, evidence, previewEnabled)
        return Status(
            stageLabel = stageLabel(stageName),
            evidenceLabel = evidenceLabel(evidence),
            liveLabel = label,
            claimsLiveFilm = claimsLiveFilm(label)
        )
    }

    /** `ui.controlNote` 非空時的控制原因列；空字串代表沒有被拒的控制。 */
    fun controlNoteLine(note: String?): String? =
        note?.takeIf { it.isNotBlank() }?.let { "控制未套用：$it" }

    /**
     * 補光（torch）按鈕是否可操作：必須有硬體、不在寫入中；
     * 已點亮時仍可關閉。無補光燈時停用（不假裝可切）。
     */
    fun torchEnabled(busy: Boolean, hasFlash: Boolean, torchOn: Boolean): Boolean =
        !busy && (hasFlash || torchOn)
}
