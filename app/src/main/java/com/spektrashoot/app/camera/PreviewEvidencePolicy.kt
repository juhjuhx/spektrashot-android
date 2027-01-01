package com.spektrashoot.app.camera

/**
 * P0 #107 lane A（第 2 項）：取景「實際看到像素」的證據分級。
 *
 * `PreviewView.StreamState.STREAMING` 只是 CameraX 的串流狀態，不代表畫面上真的有可用像素
 * （GPU effect 掛上但沒有 swap、或 effect 輸出全黑時，串流狀態仍是 STREAMING）。
 * 因此本政策把「串流狀態」與「真實影格證據」分開：
 *
 * - [Evidence.NONE]：尚未綁定或串流未起。
 * - [Evidence.STREAM_ONLY]：只有串流狀態（原生 Preview 路徑唯一的可觀察訊號，仍不是像素證據）。
 * - [Evidence.ANALYSIS_FRAME]：分析器已交付當次 bind epoch 的影格（CPU 即時預覽的像素來源）。
 * - [Evidence.GPU_FRAME]：GPU 效果處理器已回報首幀輸出（FilmPreviewEffect.onGpuPreviewActive）。
 *
 * 只有 [isFrameEvidence] 為 true 時才可宣稱「首幀已收到」。
 */
object PreviewEvidencePolicy {

    enum class Evidence {
        NONE,
        STREAM_ONLY,
        ANALYSIS_FRAME,
        GPU_FRAME
    }

    fun evidence(
        streaming: Boolean,
        analysisFrameSeen: Boolean,
        gpuFrameSeen: Boolean
    ): Evidence = when {
        gpuFrameSeen -> Evidence.GPU_FRAME
        analysisFrameSeen -> Evidence.ANALYSIS_FRAME
        streaming -> Evidence.STREAM_ONLY
        else -> Evidence.NONE
    }

    /** 是否已有真正的像素級首幀證據（不是只有串流狀態）。 */
    fun isFrameEvidence(evidence: Evidence): Boolean =
        evidence == Evidence.ANALYSIS_FRAME || evidence == Evidence.GPU_FRAME

    fun label(evidence: Evidence): String = when (evidence) {
        Evidence.GPU_FRAME -> "GPU 首幀已輸出"
        Evidence.ANALYSIS_FRAME -> "分析幀已到達"
        Evidence.STREAM_ONLY -> "原生預覽串流中（僅串流狀態，尚無像素證據）"
        Evidence.NONE -> "尚無取景證據"
    }

    /**
     * P0 #107：拍照是否被解鎖。分析（CPU 即時預覽）或 GPU 底片預覽失敗只降級「可選功能」，
     * 不得鎖住拍照 —— 這裡的條件刻意不含 analysis / gpu 狀態。
     */
    fun captureUnblocked(
        streaming: Boolean,
        hasImageCapture: Boolean,
        hasCamera: Boolean,
        previewGeometryConfirmed: Boolean
    ): Boolean = streaming && hasImageCapture && hasCamera && previewGeometryConfirmed
}
