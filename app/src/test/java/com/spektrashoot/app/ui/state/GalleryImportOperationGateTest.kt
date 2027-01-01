package com.spektrashoot.app.ui.state

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * R11 C：#43 import race。
 *
 * 真實 [GalleryImportOperationGate] + [DarkroomPreviewTracker] 的可控延遲測試：
 * A 匯入 IO 暫停 → retake／開始 B → 恢復 A，A 的完成／失敗回呼都不能改 B 的
 * busy、resultPhoto、畫面或 darkroom token。
 */
class GalleryImportOperationGateTest {

    private data class UiState(
        val isProcessing: Boolean = false,
        val resultPhoto: String? = null,
        val resultRoute: String? = null,
        val errorMessage: String? = null
    )

    @Test
    fun retakeDuringImportInvalidatesLateSuccessAndFailureCallbacks() {
        val gate = GalleryImportOperationGate()
        val tracker = DarkroomPreviewTracker()
        val state = UiState(isProcessing = true)
        val a = gate.begin(tracker)
        val tokenA = gate.bindAndRequestPreview(a, "source-A", tracker)
        assertNotNull(tokenA)

        // A 的 IO 在背景暫停；主執行緒此時 retake（clearFrameEdit）。
        val paused = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val attemptedUiMutation = AtomicBoolean(false)
        val lateAccept = AtomicBoolean(true)
        val lateRun = AtomicBoolean(true)
        val worker = Thread {
            paused.countDown()
            resume.await(5, TimeUnit.SECONDS)
            lateAccept.set(gate.acceptPreviewCallback(a, "source-A", tracker, tokenA!!))
            lateRun.set(gate.runIfActive(a) { attemptedUiMutation.set(true) })
        }
        worker.start()
        assertTrue(paused.await(5, TimeUnit.SECONDS))

        gate.invalidateAndClear(tracker)
        val afterRetake = state.copy(isProcessing = false, resultPhoto = null, resultRoute = null)
        resume.countDown()
        worker.join(5000)

        assertFalse("A 晚到的成功回呼不得改 UI", attemptedUiMutation.get())
        assertFalse("A 的 token 在 retake 後必須無效", lateAccept.get())
        assertFalse("A 的操作在 retake 後不得執行 UI 回呼", lateRun.get())
        assertEquals(UiState(isProcessing = false), afterRetake)
    }

    @Test
    fun importBReplacesAAndALateCompletionCannotOverwriteB() {
        val gate = GalleryImportOperationGate()
        val tracker = DarkroomPreviewTracker()
        var state = UiState(isProcessing = true)
        val a = gate.begin(tracker)
        val tokenA = gate.bindAndRequestPreview(a, "source-A", tracker)!!

        // 進 B：B 建立新 generation，tracker 清掉 A。
        val b = gate.begin(tracker)
        assertTrue(b > a)
        val tokenB = gate.bindAndRequestPreview(b, "source-B", tracker)!!
        assertFalse("B 開始後 A 已失效", gate.isActive(a))
        assertFalse("A 的舊 token 不可再通過", tracker.accept(tokenA, "source-A"))

        // A 晚到：先嘗試成功回呼。
        assertFalse(gate.acceptPreviewCallback(a, "source-A", tracker, tokenA))
        val ranA = gate.runIfActive(a) {
            state = state.copy(
                isProcessing = false,
                resultPhoto = "source-A",
                resultRoute = "Darkroom"
            )
        }
        assertFalse(ranA)
        assertTrue("B 仍在處理中，busy 不可被 A 清掉", state.isProcessing)
        assertNull(state.resultPhoto)
        assertNull(state.resultRoute)

        // A 晚到的失敗回呼也不得寫 error 或清 busy。
        val failureRan = gate.runIfActive(a) {
            state = state.copy(isProcessing = false, errorMessage = "A failed")
        }
        assertFalse(failureRan)
        assertNull(state.errorMessage)

        // B 的成功回呼仍有效，且只有 B 能寫入狀態。
        assertTrue(gate.acceptPreviewCallback(b, "source-B", tracker, tokenB))
        assertTrue(gate.runIfActive(b) {
            state = state.copy(
                isProcessing = false,
                resultPhoto = "source-B",
                resultRoute = "Darkroom"
            )
        })
        assertEquals(UiState(isProcessing = false, resultPhoto = "source-B", resultRoute = "Darkroom"), state)
    }

    @Test
    fun cancelAndFailurePathsDoNotClearNewBusy() {
        val gate = GalleryImportOperationGate()
        val tracker = DarkroomPreviewTracker()
        var busy = false
        var error: String? = null

        val b = gate.begin(tracker)
        busy = true
        // A 是舊操作，晚到的取消／失敗回呼被丢棄。
        val a = -1L
        assertFalse(gate.runIfActive(a) {
            busy = false
            error = "old failed"
        })
        assertTrue(busy)
        assertNull(error)

        // 真正屬於 B 的失敗才可結束 busy 並回報。
        assertTrue(gate.runIfActive(b) {
            busy = false
            error = "B failed"
        })
        assertFalse(busy)
        assertEquals("B failed", error)
    }

    @Test
    fun staleOperationCannotRequestFreshPreviewTokenAfterInvalidate() {
        val gate = GalleryImportOperationGate()
        val tracker = DarkroomPreviewTracker()
        val a = gate.begin(tracker)
        val tokenA = gate.bindAndRequestPreview(a, "source-A", tracker)
        assertNotNull(tokenA)
        assertTrue(gate.acceptPreviewCallback(a, "source-A", tracker, tokenA!!))

        gate.invalidateAndClear(tracker)
        assertNull(gate.bindAndRequestPreview(a, "source-A", tracker))
        assertFalse(gate.isActive(a))
        assertFalse(tracker.accept(tokenA, "source-A"))

        // 新操作仍可正常綁定與取得 token。
        val b = gate.begin(tracker)
        val tokenB = gate.bindAndRequestPreview(b, "source-B", tracker)
        assertNotNull(tokenB)
        assertTrue(gate.acceptPreviewCallback(b, "source-B", tracker, tokenB!!))
        assertEquals("source-B", gate.activeSourceKey(b))
        assertTrue(gate.matches(b, "source-B"))
        assertFalse(gate.matches(b, "source-A"))
    }

    @Test
    fun concurrentInvalidationFromMainThreadBlocksLateWorkerSuccess() {
        val gate = GalleryImportOperationGate()
        val tracker = DarkroomPreviewTracker()
        val state = UiState(isProcessing = true)
        val a = gate.begin(tracker)
        val tokenA = gate.bindAndRequestPreview(a, "source-A", tracker)!!
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val lateSuccessApplied = AtomicInteger(0)
        val worker = Thread {
            started.countDown()
            release.await(5, TimeUnit.SECONDS)
            gate.runIfActive(a) {
                lateSuccessApplied.incrementAndGet()
                state.copy(isProcessing = false, resultPhoto = "A")
            }
            if (gate.acceptPreviewCallback(a, "source-A", tracker, tokenA)) {
                lateSuccessApplied.incrementAndGet()
            }
        }
        worker.start()
        assertTrue(started.await(5, TimeUnit.SECONDS))

        // 使用者離開／重拍後再開始新匯入 B。
        gate.invalidateAndClear(tracker)
        val b = gate.begin(tracker)
        val tokenB = gate.bindAndRequestPreview(b, "source-B", tracker)!!
        release.countDown()
        worker.join(5000)

        assertEquals(0, lateSuccessApplied.get())
        assertTrue(gate.acceptPreviewCallback(b, "source-B", tracker, tokenB))
    }
}
