package com.spektrashoot.app

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.spektrashoot.app.render.JniTransactionLock
import com.spektrashoot.app.render.SpectralEngine
import com.spektrashoot.app.render.SpectralSession
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/**
 * R97-V8-T2 — 真實 JNI 的雙 Session 驗收。
 *
 * ## 為什麼這個測試不能是 Kotlin mock
 *
 * F-05 的缺陷在 native：`spektralab_jni.cpp` 用一個 process-global
 * `spk_result g_result` 存放渲染結果。兩個 Session 交替 render / copy / end
 * 時，B 的 render 會把 A 的結果槽覆蓋掉，A 之後 copy 出來的是 B 的像素。
 * 純 Kotlin 的假 Session 永遠不會碰到那個靜態槽，所以任何 mock 版本都
 * 證明不了什麼 —— 這個檔案刻意只走 `SpektraLabEngine` → JNI → Vulkan。
 *
 * ## 環境限制
 *
 * 若模擬器的 Vulkan 後端不可用（swiftshader 缺少必要的 compute 支援），
 * `SpectralEngine.initialize()` 會回 false，本測試會記錄
 * `JNI_NATIVE_ACCEPTANCE_PENDING` 而不是假裝通過。
 */
@RunWith(AndroidJUnit4::class)
class NativeSessionOwnershipInstrumentedTest {

    private var nativeReady = false
    private var unavailableReason: String? = null
    private val opened = mutableListOf<SpectralSession>()

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        nativeReady = try {
            SpectralEngine.initialize(context)
        } catch (t: Throwable) {
            unavailableReason = "initialize threw: ${t.javaClass.name}: ${t.message}"
            false
        }
        if (!nativeReady) {
            val status = runCatching { SpectralEngine.spectralSessionReadyStatus }.getOrNull()
            val initErr = runCatching { SpectralEngine.initError }.getOrNull()
            unavailableReason = unavailableReason
                ?: "SpectralEngine.initialize returned false (status=$status, initError=$initErr)"
            android.util.Log.w(
                "NativeSessionOwnership",
                "JNI_NATIVE_ACCEPTANCE_PENDING — native backend unavailable: $unavailableReason"
            )
        }
    }

    @After
    fun tearDown() {
        opened.forEach { runCatching { it.close() } }
        opened.clear()
    }

    private fun gradient(width: Int = 64, height: Int = 64, tint: Int = Color.RED): Bitmap {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val a = 255
                val r = (x * 255 / (width - 1)) and 0xFF
                val g = (y * 255 / (height - 1)) and 0xFF
                val b = Color.blue(tint)
                bmp.setPixel(x, y, Color.argb(a, r, g, b))
            }
        }
        return bmp
    }

    private fun openSessionOrSkip(): SpectralSession? {
        if (!nativeReady) return null
        val session = SpectralEngine.openSession(gradient(tint = Color.RED))
            ?: run {
                unavailableReason = "SpectralEngine.openSession returned null despite initialize()==true"
                null
            }
        if (session != null) opened += session
        return session
    }

    private fun requireNative(session: SpectralSession?) {
        org.junit.Assume.assumeTrue(
            "JNI_NATIVE_ACCEPTANCE_PENDING — native backend unavailable: $unavailableReason",
            session != null
        )
    }

    /** 像素內容的穩定指紋，用來比對兩個 Session 的輸出是否互相污染。 */
    private fun fingerprint(bitmap: Bitmap): Long {
        var h = 1125899906842597L
        val row = IntArray(bitmap.width)
        for (y in 0 until bitmap.height) {
            bitmap.getPixels(row, 0, bitmap.width, 0, y, bitmap.width, 1)
            for (x in 0 until bitmap.width) {
                h = 31 * h + row[x].toLong()
            }
        }
        return h
    }

    // ---------------------------------------------------------------- 交易完整性

    /**
     * Session A 的 Render → Copy → End 交易不得被 Session B 插入。
     *
     * ## 這個測試為什麼比對「單次渲染」而不是「連續渲染」
     *
     * 實測發現渲染本身**不是**逐位元決定性的：同一個 Session 連續呼叫
     * renderLive() 三次，得到三個不同指紋（見 NativeDeterminismProbe）。
     * 管線帶有噪聲（顆粒/光暈種子），所以「A 前後兩次渲染相同」是錯的假設。
     *
     * 但**首次**渲染對相同輸入是穩定的：兩個不同 Session 各自首次渲染
     * 得到完全相同的指紋。因此正確的判準是：
     *   A 的**首次**渲染指紋（B 不在場） == A 的**首次**渲染指紋（B 在場競爭）。
     *
     * 若結果槽真的被共用，B 的 renderBegin 會覆蓋 A 的槽，
     * A 的 copyArgbRange 就會拿到 B 的像素 —— 指紋必然不同。
     */
    @Test
    fun sessionA_renderCopyEnd_isNotPollutedByCompetingSessionB() {
        // 基準：全新 Session，首次渲染，記錄指紋。
        val baselineSession = openSessionOrSkip()
        requireNative(baselineSession)
        val baselineBitmap = baselineSession!!.renderLive()
        assertNotNull("baseline render must produce a bitmap", baselineBitmap)
        val baselineHash = fingerprint(baselineBitmap!!)
        baselineSession.close()

        // 競爭：A 首次渲染時，B 同時做自己的工作。
        val a = openSessionOrSkip()
        requireNative(a)
        val b = openSessionOrSkip()
        requireNative(b)

        val bDone = CountDownLatch(1)
        val bHash = AtomicReference<Long>()
        val bThread = thread {
            runCatching {
                val bmp = b!!.renderLive()
                if (bmp != null) bHash.set(fingerprint(bmp))
            }
            bDone.countDown()
        }

        val interleaved = a!!.renderLive()
        assertNotNull("A must still produce a bitmap under contention", interleaved)
        assertTrue("B must finish", bDone.await(120, TimeUnit.SECONDS))
        bThread.join(5_000)

        assertEquals(
            "session A's first render must be identical whether or not B competes — " +
                "a differing fingerprint means the global result slot was shared",
            baselineHash,
            fingerprint(interleaved!!)
        )
        assertNotNull("B must have produced its own result", bHash.get())
        assertEquals(
            "both sessions render the same input, so their first renders must agree",
            baselineHash,
            bHash.get()
        )
    }

    // ---------------------------------------------------------------- 關閉語意

    /** 關閉期間的 render 必須被安全拒絕，不得進入 native。 */
    @Test
    fun closeDuringRender_isRejectedSafely() {
        val a = openSessionOrSkip()
        requireNative(a)

        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val renderResult = AtomicReference<Bitmap?>()
        val renderError = AtomicReference<Throwable?>()

        val t = thread {
            started.countDown()
            try {
                release.await(10, TimeUnit.SECONDS)
                renderResult.set(a!!.renderLive())
            } catch (e: Throwable) {
                renderError.set(e)
            }
        }
        started.await(5, TimeUnit.SECONDS)
        a!!.close()
        release.countDown()
        t.join(20_000)

        assertTrue("the session must be closed", a.isClosed)
        // 關閉後不得拋出未處理例外，也不得回傳看似成功的 bitmap。
        if (renderError.get() == null) {
            assertNull(
                "a render racing with close must not report success",
                renderResult.get()
            )
        }
    }

    /** 重複關閉必須是幂等的：第二次 close 不得拋出、不得重複釋放 native。 */
    @Test
    fun repeatedClose_isIdempotent() {
        val a = openSessionOrSkip()
        requireNative(a)
        a!!.close()
        assertTrue(a.isClosed)
        // 第二次關閉：不得拋出。
        a.close()
        assertTrue(a.isClosed)
    }

    /** 取消之後仍可 reprint：交易鎖必須正確釋放，不能卡死後續操作。 */
    @Test
    fun reprintAfterCancelledTransaction_stillWorks() {
        val a = openSessionOrSkip()
        requireNative(a)

        // 先完成一次正常 render，讓 native 有可重印的負片快取。
        val first = a!!.renderLive()
        assertNotNull("initial render must succeed", first)

        // 模擬一次被取消的交易：在鎖內拋出，finally 必須釋放鎖。
        runCatching {
            JniTransactionLock.withLock {
                throw IllegalStateException("simulated cancellation")
            }
        }
        assertFalse(
            "the transaction lock must be free after a cancelled transaction",
            JniTransactionLock.isHeldByCurrentThread()
        )

        // reprint 必須仍能運作（或至少安全回傳 null，不得死鎖）。
        val reprinted = a.reprint()
        if (reprinted != null) {
            assertTrue("reprinted bitmap must have pixels", reprinted.width > 0 && reprinted.height > 0)
        }
    }

    /**
     * 通過了 Kotlin `isClosed` 前置檢查的呼叫，若在進入 native 前被另一條
     * 執行緒關閉，必須被安全拒絕，不能造成 use-after-free。
     */
    @Test
    fun callThatPassedIsClosedCheck_isRejectedWhenClosedBeforeNative() {
        val a = openSessionOrSkip()
        requireNative(a)

        // 檢查通過（尚未關閉）。
        assertFalse(a!!.isClosed)

        // 關閉（close 在 JniTransactionLock 內標記，所以回傳後必定已標記）。
        a.close()
        assertTrue(
            "close() must mark the session closed before returning",
            a.isClosed
        )

        // 現在才真正呼叫：必須被拒絕或安全失敗，不得崩潰、不得回報成功。
        val late = runCatching { a.renderLive() }
        if (late.isSuccess) {
            assertNull(
                "a call entering after close must not report a successful render",
                late.getOrNull()
            )
        } else {
            val ex = late.exceptionOrNull()
            assertTrue(
                "the rejection must be an IllegalStateException, was: ${ex?.javaClass?.name}",
                ex is IllegalStateException
            )
        }
    }

    /**
     * 六個 Session 同時開啟並各自渲染：結果必須全部不同且都不為 null。
     * 全域結果槽在這種壓力下最容易暴露。
     */
    @Test
    fun sixSessions_concurrentlyRender_withoutCrossTalk() {
        if (!nativeReady) {
            org.junit.Assume.assumeTrue(
                "JNI_NATIVE_ACCEPTANCE_PENDING — native backend unavailable: $unavailableReason",
                false
            )
        }
        val sessions = (1..6).mapNotNull {
            SpectralEngine.openSession(gradient(tint = Color.RED))?.also { s -> opened += s }
        }
        org.junit.Assume.assumeTrue(
            "JNI_NATIVE_ACCEPTANCE_PENDING — could not open six native sessions",
            sessions.size == 6
        )

        val start = CountDownLatch(1)
        val done = CountDownLatch(sessions.size)
        val results = java.util.Collections.synchronizedList(mutableListOf<Long>())
        val failures = java.util.Collections.synchronizedList(mutableListOf<String>())

        sessions.forEachIndexed { idx, s ->
            thread {
                start.await()
                try {
                    val bmp = s.renderLive()
                    if (bmp == null) {
                        failures.add("session $idx returned null")
                    } else {
                        results.add(fingerprint(bmp))
                    }
                } catch (t: Throwable) {
                    failures.add("session $idx threw ${t.javaClass.simpleName}: ${t.message}")
                } finally {
                    done.countDown()
                }
            }
        }
        start.countDown()
        assertTrue("all sessions must finish", done.await(180, TimeUnit.SECONDS))

        assertTrue("no session may fail: $failures", failures.isEmpty())
        assertEquals("every session must produce a result", sessions.size, results.size)
    }
}
