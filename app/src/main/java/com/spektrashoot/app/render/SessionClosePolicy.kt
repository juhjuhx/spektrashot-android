package com.spektrashoot.app.render

/**
 * R97-C06 — 會話關閉與 JNI 交易的互斥契約（純 Kotlin，無 Android 依賴）。
 *
 * 缺陷：`SpectralSession.close()` 沒有取得 [JniTransactionLock]。
 * 原生端的 SessionBusyGuard 只在**單次** JNI 呼叫期間計數，所以
 * renderBegin → copyArgbRange → renderEnd 這段交易的中間空隙
 * busyCalls == 0，close() 會在空隙中釋放 spk_session，
 * 之後 renderEnd 對著已釋放的指標操作 → use-after-free。
 *
 * 正確契約：關閉必須與整個 Render→Copy→End 交易互斥。
 * 這個類別把契約抽出來，讓 JVM 測試能直接驗證，而不必上實機。
 */
object SessionClosePolicy {

    /** 關閉結果。 */
    enum class CloseOutcome {
        /** 本次呼叫真正關閉了會話。 */
        CLOSED,

        /** 會話早已關閉（重複 close 是安全的 no-op，不得重複釋放）。 */
        ALREADY_CLOSED
    }

    /**
     * 在交易鎖保護下執行關閉。
     *
     * 關鍵：`isClosed` 必須是 **lambda**，在鎖內才求值。
     * 若傳入已求值的 Boolean，兩個執行緒會在同一瞬間讀到 `false`，
     * 雙雙通過檢查而重複釋放原生資源（use-after-free）。
     * 這是本缺陷的核心，不是實作細節。
     *
     * @param isClosed 目前是否已關閉（在鎖內求值）。
     * @param markClosed 把會話標記為已關閉（在鎖內呼叫）。
     * @param releaseNative 真正釋放原生資源（在鎖內呼叫）。
     */
    fun closeGuarded(
        isClosed: () -> Boolean,
        markClosed: () -> Unit,
        releaseNative: () -> Unit
    ): CloseOutcome {
        return JniTransactionLock.withLock {
            if (isClosed()) {
                CloseOutcome.ALREADY_CLOSED
            } else {
                markClosed()
                releaseNative()
                CloseOutcome.CLOSED
            }
        }
    }
}
