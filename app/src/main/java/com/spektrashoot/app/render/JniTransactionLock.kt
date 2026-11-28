package com.spektrashoot.app.render

import java.util.concurrent.locks.ReentrantLock

/**
 * F-05 fix — process-level JNI transaction lock.
 *
 * SpektraLab's native engine uses a process-global result slot:
 * renderBegin fills the slot, copyArgbRange reads from it,
 * renderEnd releases it. Individual JNI calls are already
 * synchronized on [SpektraLabEngine.Session.RENDER_LOCK], but
 * the multi-call Render → Copy → End TRANSACTION is NOT atomic:
 *
 *   Session A: renderBegin (slot = A's pixels)
 *   Session B: renderBegin (slot = B's pixels)  ← A's result lost
 *   Session A: copyArgbRange (copies B's pixels into A's bitmap!)
 *   Session A: renderEnd (releases B's slot, not A's)
 *
 * This lock is held across the ENTIRE render→copy→end sequence
 * so that no other Session can interleave between the calls.
 *
 * Usage:
 *   JniTransactionLock.withLock {
 *       session.renderBegin(tier)
 *       copyPixels()
 *       session.renderEnd()
 *   }
 *
 * @see com.spektrashoot.app.render.SpectralSession
 */
object JniTransactionLock {
    private val lock = ReentrantLock()

    /**
     * Acquire the process-level JNI transaction lock.
     * Caller must release by calling [release].
     */
    fun acquire() {
        lock.lock()
    }

    /**
     * Release the process-level JNI transaction lock.
     */
    fun release() {
        lock.unlock()
    }

    /**
     * R97-C06 — 嘗試在 [timeoutMs] 內取得交易鎖。
     *
     * 供契約測試判定「某一刻鎖是否被持有」用：若另一執行緒正持有鎖，
     * 這裡會逾時並回傳 false。生產路徑不使用此方法。
     */
    fun tryAcquire(timeoutMs: Long): Boolean =
        lock.tryLock(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS)

    /**
     * R97-C06 — 目前執行緒是否持有交易鎖。
     *
     * 供契約測試判定某段程式碼「是否真的在鎖內執行」用，
     * 讓測試不依賴執行緒時序（時序型測試會假通過）。生產路徑不使用。
     */
    fun isHeldByCurrentThread(): Boolean = lock.isHeldByCurrentThread

    /**
     * Execute [block] under the process-level JNI transaction lock.
     * The lock is held for the entire duration of [block] and
     * released in a finally clause, even if [block] throws.
     *
     * This is NOT inline (a public inline function cannot access private
     * properties); the compiler inlines the call site, so the lock is
     * still held atomically without a lambda allocation cost that
     * would matter here (the call is a simple sequential block).
     */
    fun <R> withLock(block: () -> R): R {
        lock.lock()
        try {
            return block()
        } finally {
            lock.unlock()
        }
    }
}
