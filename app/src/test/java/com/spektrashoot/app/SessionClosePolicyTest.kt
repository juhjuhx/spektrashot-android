package com.spektrashoot.app

import com.spektrashoot.app.render.JniTransactionLock
import com.spektrashoot.app.render.SessionClosePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * R97-C06 — 關閉必須與 Render→Copy→End 交易互斥。
 *
 * 這些測試直接驗證契約，不需要實機：缺陷的本質是鎖的範圍，
 * 不是 Android API 的行為。
 */
class SessionClosePolicyTest {

    @Test
    fun closeWhileTransactionHeld_waitsForTransaction() {
        val events = mutableListOf<String>()
        val txHeld = CountDownLatch(1)
        val closeStarted = CountDownLatch(1)

        val tx = Thread {
            JniTransactionLock.withLock {
                events += "tx-start"
                txHeld.countDown()
                // 模擬 render→copy→end 之間的長交易
                Thread.sleep(250)
                events += "tx-end"
            }
        }
        tx.start()
        assertTrue(txHeld.await(2, TimeUnit.SECONDS))

        val closer = Thread {
            closeStarted.countDown()
            SessionClosePolicy.closeGuarded(
                isClosed = { false },
                markClosed = { events += "mark-closed" },
                releaseNative = { events += "release-native" }
            )
        }
        closer.start()
        assertTrue(closeStarted.await(2, TimeUnit.SECONDS))
        closer.join(3000)
        tx.join(3000)

        // 關閉必須發生在交易結束之後：release-native 不能插在 tx-start 與 tx-end 之間。
        val txEndIndex = events.indexOf("tx-end")
        val releaseIndex = events.indexOf("release-native")
        assertTrue("release should happen after tx-end, events=$events", releaseIndex > txEndIndex)
    }

    @Test
    fun doubleCloseReleasesNativeExactlyOnce() {
        val releases = AtomicInteger(0)
        var closed = false

        repeat(5) {
            SessionClosePolicy.closeGuarded(
                isClosed = { closed },
                markClosed = { closed = true },
                releaseNative = { releases.incrementAndGet() }
            )
        }
        assertEquals(1, releases.get())
        assertTrue(closed)
    }

    @Test
    fun closeOutcomeDistinguishesFirstAndRepeat() {
        var closed = false
        val first = SessionClosePolicy.closeGuarded(
            isClosed = { closed },
            markClosed = { closed = true },
            releaseNative = {}
        )
        val second = SessionClosePolicy.closeGuarded(
            isClosed = { closed },
            markClosed = { closed = true },
            releaseNative = {}
        )
        assertEquals(SessionClosePolicy.CloseOutcome.CLOSED, first)
        assertEquals(SessionClosePolicy.CloseOutcome.ALREADY_CLOSED, second)
    }

    @Test
    fun isClosedIsEvaluatedWhileLockIsHeld() {
        // 這是本缺陷的決定性判準：若 isClosed 在取鎖前就被求值（舊缺陷），
        // 這裡會看到 isHeldByCurrentThread() == false。不依賴執行緒時序。
        var evaluatedInsideLock = false
        SessionClosePolicy.closeGuarded(
            isClosed = {
                evaluatedInsideLock = JniTransactionLock.isHeldByCurrentThread()
                false
            },
            markClosed = {},
            releaseNative = {}
        )
        assertTrue(
            "isClosed 必須在交易鎖內求值，否則並發 close 會重複釋放原生資源",
            evaluatedInsideLock
        )
    }

    @Test
    fun markClosedAndReleaseRunWhileLockIsHeld() {
        var markInsideLock = false
        var releaseInsideLock = false
        SessionClosePolicy.closeGuarded(
            isClosed = { false },
            markClosed = { markInsideLock = JniTransactionLock.isHeldByCurrentThread() },
            releaseNative = { releaseInsideLock = JniTransactionLock.isHeldByCurrentThread() }
        )
        assertTrue("markClosed 必須在鎖內", markInsideLock)
        assertTrue("releaseNative 必須在鎖內", releaseInsideLock)
    }

    @Test
    fun concurrentCloseReleasesNativeExactlyOnce() {
        val releases = AtomicInteger(0)
        val markCalls = AtomicInteger(0)
        val closed = java.util.concurrent.atomic.AtomicBoolean(false)
        val start = CountDownLatch(1)

        val threads = (1..8).map {
            Thread {
                start.await()
                SessionClosePolicy.closeGuarded(
                    isClosed = { closed.get() },
                    markClosed = { closed.set(true); markCalls.incrementAndGet() },
                    releaseNative = { releases.incrementAndGet() }
                )
            }
        }
        threads.forEach { it.start() }
        start.countDown()
        threads.forEach { it.join(5000) }

        assertEquals("native must be released exactly once", 1, releases.get())
        assertEquals("mark must happen exactly once", 1, markCalls.get())
    }

    @Test
    fun transactionLockIsReentrant() {
        // 同一執行緒在交易中再次取鎖不得死鎖（reprint 內部可能嵌套）。
        var depth = 0
        JniTransactionLock.withLock {
            depth++
            JniTransactionLock.withLock { depth++ }
        }
        assertEquals(2, depth)
    }

    @Test
    fun transactionLockIsReleasedAfterException() {
        try {
            JniTransactionLock.withLock<Unit> { throw IllegalStateException("boom") }
        } catch (_: IllegalStateException) {
        }
        // 若鎖沒釋放，這裡會永遠卡住；用另一執行緒 + timeout 驗證。
        val done = CountDownLatch(1)
        Thread {
            JniTransactionLock.withLock { done.countDown() }
        }.start()
        assertTrue("lock must be released after exception", done.await(3, TimeUnit.SECONDS))
    }
}
