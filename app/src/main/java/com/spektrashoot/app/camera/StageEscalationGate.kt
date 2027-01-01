package com.spektrashoot.app.camera

/**
 * P0 #107 r6 — 串流升層的延後閘門（純 Kotlin，JVM 行為測試）。
 *
 * 分層取景在串流起來後逐層升級（NATIVE_ONLY → WITH_ANALYSIS → WITH_GPU）。舊版
 * 只看回呼當下的 pendingCaptures 就把 previewStage 前進並 post 重綁；若快門在
 * post 之後、runnable 執行前才被 admit，`bindPreviewAndCapture()` 會直接 return，
 * 結果「層已前進、實際沒綁、也沒有下一次重試」（因為串流一直是 STREAMING，不會
 * 再有回呼）。本閘門把「要不要升、要不要延後」集中成純狀態：
 *
 *  - [request]：串流回呼時問。拍攝在途（pendingCaptures != 0）→ 記下要升的層、回
 *    null（不前進、不重綁）；可拍 → 清除 latch、回傳現在要綁的層。
 *  - [onSlotReleased]：capture slot 釋放後問。仍有拍攝在途 → 保留 latch、回 null；
 *    已清空 → 清 latch 並回傳要補綁的層（呼叫端只綁這一次）。
 *  - [clear]：重綁 / 釋放時失效 latch。
 *
 * 每次 request/onSlotReleased 都重新核對「下一層」是否仍是要升的層，避免舊的
 * 延後要求在層已改變後重複升級。
 */
class StageEscalationGate {

    /** 被拍攝打斷而延後的目標層；null = 沒有待辦。 */
    var pending: PreviewStagePolicy.Stage? = null
        private set

    /**
     * 串流回呼時呼叫：回傳現在就可以綁的下一層；null = 不綁（已到頂，或拍攝在途已
     * 記下 latch）。
     */
    fun request(current: PreviewStagePolicy.Stage, pendingCaptures: Int): PreviewStagePolicy.Stage? {
        val next = PreviewStagePolicy.next(current) ?: return null
        if (pendingCaptures != 0) {
            pending = next
            return null
        }
        pending = null
        return next
    }

    /**
     * capture slot 釋放後呼叫：回傳要補綁的層（只一次）；null = 沒有待辦、仍在拍、
     * 或層已改到不再相符（此時清掉過期 latch）。
     */
    fun onSlotReleased(current: PreviewStagePolicy.Stage, pendingCaptures: Int): PreviewStagePolicy.Stage? {
        val latched = pending ?: return null
        if (pendingCaptures != 0) return null
        pending = null
        if (PreviewStagePolicy.next(current) != latched) return null
        return latched
    }

    /** 重綁 / 釋放：失效待辦。 */
    fun clear() {
        pending = null
    }
}
