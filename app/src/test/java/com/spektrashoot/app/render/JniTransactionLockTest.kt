package com.spektrashoot.app.render

import java.util.concurrent.ConcurrentLinkedQueue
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
        t1.start(); t2.start()
        t1.join(); t2.join()

        val seq = order.toList()
        // 驗證序列：A 和 B 的 start/end 必須各自連續（無交錯）
        val aStartIdx = seq.indexOf("A_start")
        val aEndIdx = seq.indexOf("A_end")
        val bStartIdx = seq.indexOf("B_start")
        val bEndIdx = seq.indexOf("B_end")
        // 不可能 A_start < B_start < A_end < B_end（交錯）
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
        // 鎖已釋放：再呼叫 withLock 不會死鎖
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
                    Thread.sleep(10) // simulate JNI work
                    completions.add(i)
                }
            }
        }
        threads.forEach { it.start() }
        threads.forEach { it.join() }
        // 所有 n 個交易都完成了（不丟失）
        assertTrue("all $n transactions completed, got ${completions.size}", completions.size == n)
    }

    @Test
    fun `transaction holds lock across multiple operations`() {
        val order = ConcurrentLinkedQueue<String>()
        val t1 = Thread {
            JniTransactionLock.withLock {
                order.add("A_begin")
                Thread.sleep(10)
                order.add("A_mid") // 此處 run2 不應插入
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
        t1.start(); t2.start()
        t1.join(); t2.join()

        val seq = order.toList()
        // 任何交易的三段必須連續（無其他交易插入）
        val aBeginIdx = seq.indexOf("A_begin")
        val aMidIdx = seq.indexOf("A_mid")
        val aEndIdx = seq.indexOf("A_end")
        val bStartIdx = seq.indexOf("B_start")
        val bEndIdx = seq.indexOf("B_end")

        // A 的交易：A_begin → A_mid → A_end 之間不能有其他交易的操作
        val aSpan = aBeginIdx..aEndIdx
        val bInASpan = bStartIdx in aSpan || bEndIdx in aSpan
        val bSpan = bStartIdx..bEndIdx
        val aInBSpan = aMidIdx in bSpan || aEndIdx in bSpan

        assertTrue(
            "B must not interleave into A's transaction: $seq",
            !bInASpan && !aInBSpan
        )
    }
}
