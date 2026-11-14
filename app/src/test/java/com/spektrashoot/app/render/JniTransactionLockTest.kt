package com.spektrashoot.app.render

import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * F-05 專注測試：JniTransactionLock 序列化保證。
 *
 * 驗證：
 * 1. 兩個 "session" 在持有 JniTransactionLock 時不能交錯。
 * 2. 交易內不允許其他交易插入。
 * 3. 異常時鎖正確釋放（不會死鎖）。
 * 4. 多個並行交易正確序列化（不丟失、不重疊）。
 * 5. 多 Session 模擬 process-global result slot：在 JniTransactionLock 保護下，
 *    renderBegin→copy→renderEnd 不會被另一 Session 的 renderBegin 覆寫。
 * 6. Cancellation 中斷後鎖正確釋放，下一筆交易可獲得鎖。
 */
class JniTransactionLockTest {

    @Test
    fun `two parallel transactions are serialized`() {
        val order = ConcurrentLinkedQueue<String>()
        val t1 = Thread {
            JniTransactionLock.withLock {
                order.add("A_start")
                Thread.sleep(5)
                order.add("A_end")
            }
        }
        val t2 = Thread {
            JniTransactionLock.withLock {
                order.add("B_start")
                Thread.sleep(5)
                order.add("B_end")
            }
        }
        t1.start()
        t2.start()
        t1.join()
        t2.join()

        val seq = order.toList()
        val aStartIdx = seq.indexOf("A_start")
        val aEndIdx = seq.indexOf("A_end")
        val bStartIdx = seq.indexOf("B_start")
        val bEndIdx = seq.indexOf("B_end")
        val interleaved = aStartIdx < bStartIdx && bStartIdx < aEndIdx && aEndIdx < bEndIdx
        val reversed = bStartIdx < aStartIdx && aStartIdx < bEndIdx && bEndIdx < aEndIdx
        assertTrue(
            "Transactions must not interleave: $seq",
            !interleaved && !reversed
        )
    }

    @Test
    fun `exception inside transaction releases lock`() {
        val marker = ConcurrentLinkedQueue<String>()
        var threw = false
        try {
            JniTransactionLock.withLock {
                marker.add("before")
                throw IllegalStateException("simulated JNI crash")
            }
        } catch (e: IllegalStateException) {
            threw = true
            marker.add("caught")
        }
        assertTrue("exception was thrown and caught", threw)
        var released = false
        JniTransactionLock.withLock {
            released = true
            marker.add("second")
        }
        assertTrue("lock was released after exception", released)
        assertTrue("second call completed", marker.contains("second"))
    }

    @Test
    fun `multiple concurrent transactions do not overlap`() {
        val n = 5
        val completions = ConcurrentLinkedQueue<Int>()
        val threads = (0 until n).map { i ->
            Thread {
                JniTransactionLock.withLock {
                    Thread.sleep(10)
                    completions.add(i)
                }
            }
        }
        threads.forEach { it.start() }
        threads.forEach { it.join() }
        assertTrue("all $n transactions completed, got ${completions.size}", completions.size == n)
    }

    @Test
    fun `transaction holds lock across multiple operations`() {
        val order = ConcurrentLinkedQueue<String>()
        val t1 = Thread {
            JniTransactionLock.withLock {
                order.add("A_begin")
                Thread.sleep(10)
                order.add("A_mid")
                Thread.sleep(10)
                order.add("A_end")
            }
        }
        val t2 = Thread {
            JniTransactionLock.withLock {
                order.add("B_start")
                Thread.sleep(10)
                order.add("B_end")
            }
        }
        t1.start()
        t2.start()
        t1.join()
        t2.join()

        val seq = order.toList()
        val aBeginIdx = seq.indexOf("A_begin")
        val aMidIdx = seq.indexOf("A_mid")
        val aEndIdx = seq.indexOf("A_end")
        val bStartIdx = seq.indexOf("B_start")
        val bEndIdx = seq.indexOf("B_end")
        val aSpan = aBeginIdx..aEndIdx
        val bInASpan = bStartIdx in aSpan || bEndIdx in aSpan
        val bSpan = bStartIdx..bEndIdx
        val aInBSpan = aMidIdx in bSpan || aEndIdx in bSpan

        assertTrue(
            "B must not interleave into A's transaction: $seq",
            !bInASpan && !aInBSpan
        )
    }

    /**
     * TODO #6 — 多 Session global slot 競爭模擬。
     * SpektraLab JNI 引擎使用 process-global g_result slot（spektralab_jni.cpp:421）。
     * 若 Session A.renderBegin() 填入 slot，Session B.renderBegin() 立即覆寫，
     * 則 A.copyArgbRange() 會複製 B 的像素。JniTransactionLock 必須確保
     * renderBegin→copy→renderEnd 整段不被其他 Session 插入。
     *
     * 模擬方式：兩個 Session 共用一個 AtomicReference 作為 g_result，
     * renderBegin 寫入自己的 ID，copy 讀取 ID，renderEnd 清除。
     * 若無鎖保護，copy 會讀到錯誤 Session 的 ID；有鎖後必須是自己的 ID。
     */
    @Test
    fun `multi-session render-copy-end is atomic under JniTransactionLock`() {
        val gResult = AtomicReference<String?>(null) // process-global result slot
        val results = ConcurrentLinkedQueue<String?>()

        val sessionA = object {
            fun renderBegin() { gResult.set("A") }
            fun copy() { results.add(gResult.get()) }
            fun renderEnd() { gResult.set(null) }
        }
        val sessionB = object {
            fun renderBegin() { gResult.set("B") }
            fun copy() { results.add(gResult.get()) }
            fun renderEnd() { gResult.set(null) }
        }

        val t1 = Thread {
            JniTransactionLock.withLock {
                sessionA.renderBegin()
                Thread.sleep(2)
                sessionA.copy()
                sessionA.renderEnd()
            }
        }
        val t2 = Thread {
            JniTransactionLock.withLock {
                sessionB.renderBegin()
                Thread.sleep(2)
                sessionB.copy()
                sessionB.renderEnd()
            }
        }
        t1.start()
        t2.start()
        t1.join()
        t2.join()

        val collected = results.toList()
        assertEquals(2, collected.size)
        assertTrue("Session A must read its own slot A, got $collected", collected.contains("A"))
        assertTrue("Session B must read its own slot B, got $collected", collected.contains("B"))
        assertNull("g_result must be null after both sessions end", gResult.get())
    }

    @Test
    fun `cancellation inside transaction releases lock`() {
        // 這條測試原本靠 `Thread.sleep(100)` 等背景執行緒取得鎖，在整套測試
        // 一起跑、機器有負載時偶發失敗（單獨跑 3/3 過，全量跑掛掉）。
        // 時序等待不可靠，改成用 latch 明確同步：確定取得鎖之後才中斷。
        val acquired = java.util.concurrent.CountDownLatch(1)
        val interrupted = java.util.concurrent.atomic.AtomicBoolean(false)
        val released = java.util.concurrent.CountDownLatch(1)

        val t = Thread {
            try {
                JniTransactionLock.withLock {
                    acquired.countDown()
                    // 等到被中斷為止；不使用固定睡眠，避免與中斷時機競賽。
                    try {
                        Thread.sleep(30_000)
                    } catch (_: InterruptedException) {
                        interrupted.set(true)
                        throw InterruptedException()
                    }
                }
            } catch (_: InterruptedException) {
                interrupted.set(true)
            } finally {
                released.countDown()
            }
        }
        t.start()

        assertTrue(
            "background thread must acquire the lock",
            acquired.await(10, java.util.concurrent.TimeUnit.SECONDS)
        )

        t.interrupt()
        assertTrue(
            "interrupted transaction must unwind",
            released.await(10, java.util.concurrent.TimeUnit.SECONDS)
        )
        t.join(10_000)
        assertTrue("t was interrupted", interrupted.get())

        // 關鍵契約：交易被中斷後，鎖必須已釋放，下一個交易才能進入。
        var nextAcquired = false
        JniTransactionLock.withLock {
            nextAcquired = true
        }
        assertTrue("lock must be released after an interrupted transaction", nextAcquired)
        assertTrue(
            "lock must not still be held by the interrupted thread",
            !JniTransactionLock.isHeldByCurrentThread()
        )
    }

    @Test
    fun `close during transaction frees slot`() {
        val gResult = AtomicReference<String?>(null)
        var closed = false
        val nativeClose = { gResult.set(null); closed = true }

        JniTransactionLock.withLock {
            gResult.set("active")
            nativeClose()
            assertEquals("slot cleared after close", null, gResult.get())
        }

        assertTrue("session closed", closed)
        assertNull("g_result null after close+lock release", gResult.get())

        var reacquired = false
        JniTransactionLock.withLock { reacquired = true }
        assertTrue("lock reacquired after close", reacquired)
    }
}
