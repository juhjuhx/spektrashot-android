package com.spektrashoot.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.spektralab.engine.SpektraLabEngine
import com.spektrashoot.app.render.SpectralEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * R97-V10-P0-01 — Engine 生命週期：重複關閉與提前釋放。
 *
 * ## 這跟 Session 重複關閉是**兩個不同的缺陷**
 *
 * V9 修的是 `SpektraLabEngine.Session.close()`（session 指標釋放兩次）。
 * 這裡是上一層：`SpektraLabEngine.close()` 本身。
 *
 * ```java
 * private final long handle;          // final，永不歸零
 * public void close() {
 *     if (handle != 0) {              // 永遠為真
 *         nativeDestroyEngine(handle);
 *     }
 * }
 * ```
 *
 * 呼叫兩次 → `spk_engine_destroy()` 對同一個指標跑兩次。native 端
 * `nativeDestroyEngine` 也只有 `if (handle)`，沒有註冊表可查，所以照樣放行。
 *
 * ## 為什麼「指標非零」不能當作「還活著」
 *
 * 這正是這批測試要釘住的事：`handle != 0` 在物件被釋放之後仍然成立。
 * 用 raw pointer 的非零性判斷有效性，等於用「門牌號碼還在」判斷「房子還在」。
 * 判斷有效性的唯一可靠來源是**註冊表**：誰被登記過、誰已經被註銷。
 *
 * ## 為什麼要單獨一個測試類別
 *
 * 修好之前，這些測試會讓原生程序直接 abort（`Process crashed.`），
 * 整批 instrumentation 結果會一起消失。所以用 `-e class` 單獨跑，
 * 讓 RED 證據被隔離在一個獨立的 `am instrument` 呼叫裡。
 * 修好之後它們就留在整套裡，作為回歸防線。
 */
@RunWith(AndroidJUnit4::class)
class EngineDoubleCloseInstrumentedTest {

    private var unavailableReason: String? = null

    private fun newEngine(): SpektraLabEngine? {
        val context = ApplicationProvider.getApplicationContext<Context>()
        return try {
            SpektraLabEngine.prepare(context.applicationInfo.nativeLibraryDir)
            val resourcesDir = SpectralEngine.ensureResourcesExtracted(context)
            SpektraLabEngine.create(resourcesDir.absolutePath)
        } catch (t: Throwable) {
            unavailableReason = "${t.javaClass.name}: ${t.message}"
            android.util.Log.w("EngineDoubleClose", "ENGINE_ACCEPTANCE_PENDING — $unavailableReason")
            null
        }
    }

    private fun solidBitmap(r: Int, g: Int, b: Int, size: Int = 32): Bitmap {
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        for (y in 0 until size) for (x in 0 until size) {
            bmp.setPixel(x, y, Color.argb(255, r, g, b))
        }
        return bmp
    }

    private fun directRgb(bitmap: Bitmap): ByteBuffer {
        val w = bitmap.width
        val h = bitmap.height
        val buffer = ByteBuffer.allocateDirect(w * h * 3 * 4).order(ByteOrder.nativeOrder())
        val floats = buffer.asFloatBuffer()
        val row = IntArray(w)
        for (y in 0 until h) {
            bitmap.getPixels(row, 0, w, 0, y, w, 1)
            for (x in 0 until w) {
                val c = row[x]
                floats.put(((c shr 16) and 0xFF) / 255.0f)
                floats.put(((c shr 8) and 0xFF) / 255.0f)
                floats.put((c and 0xFF) / 255.0f)
            }
        }
        buffer.rewind()
        return buffer
    }

    private fun open(engine: SpektraLabEngine, bitmap: Bitmap = solidBitmap(200, 60, 60)) =
        engine.openSession(directRgb(bitmap), bitmap.width, bitmap.height, 3)

    private fun isRejected(block: () -> Unit): Boolean =
        try {
            block()
            false
        } catch (t: Throwable) {
            true
        }

    // ------------------------------------------------------------------
    // 重複關閉
    // ------------------------------------------------------------------

    /**
     * **RED 主線**：關兩次。修好前這裡就是程序 abort 的地方。
     */
    @Test
    fun closeTwice_doesNotAbortTheProcess() {
        val engine = newEngine()
        assertNotNull("engine must be creatable on this device: $unavailableReason", engine)
        engine!!.close()
        engine.close()
        // 活著走到這裡就是通過 —— 修好前這一行根本執行不到。
        assertTrue("reaching this line at all is the assertion", true)
    }

    @Test
    fun closeThreeTimes_doesNotAbortTheProcess() {
        val engine = newEngine()
        assertNotNull("engine must be creatable on this device: $unavailableReason", engine)
        engine!!.close()
        engine.close()
        engine.close()
        assertTrue("reaching this line at all is the assertion", true)
    }

    // ------------------------------------------------------------------
    // 關閉後的方法必須安全拒絕
    // ------------------------------------------------------------------

    @Test
    fun afterClose_capabilitiesIsRejected() {
        val engine = newEngine()
        assertNotNull("engine must be creatable on this device: $unavailableReason", engine)
        engine!!.close()
        assertTrue(
            "capabilities() on a closed engine must fail closed, not read freed memory",
            isRejected { engine.capabilities() }
        )
    }

    @Test
    fun afterClose_memoryReportIsRejected() {
        val engine = newEngine()
        assertNotNull("engine must be creatable on this device: $unavailableReason", engine)
        engine!!.close()
        assertTrue(
            "memoryReport() on a closed engine must fail closed, not read freed memory",
            isRejected { engine.memoryReport() }
        )
    }

    @Test
    fun afterClose_openSessionIsRejected() {
        val engine = newEngine()
        assertNotNull("engine must be creatable on this device: $unavailableReason", engine)
        engine!!.close()
        val bmp = solidBitmap(64, 64, 64)
        assertTrue(
            "openSession() on a closed engine must be refused before it reaches the native side",
            isRejected { engine.openSession(directRgb(bmp), bmp.width, bmp.height, 3) }
        )
    }

    // ------------------------------------------------------------------
    // 不能在有活動 Session 時提前釋放
    // ------------------------------------------------------------------

    /**
     * 關閉 Engine 時仍有活動 Session —— Engine 的底層資源**不可以**在這時候被釋放。
     *
     * 這是任務單裡最容易被寫錯的一條：如果 close() 無條件 destroy，
     * 下面那行 `renderBegin` 就是對已釋放引擎的呼叫。
     */
    @Test
    fun engineCloseWithActiveSession_doesNotFreeTheSessionUnderneath() {
        val engine = newEngine()
        assertNotNull("engine must be creatable on this device: $unavailableReason", engine)
        val session = open(engine!!)
        assertNotNull("session must open on this device: $unavailableReason", session)

        engine.close()

        // Session 仍然可用：Engine 的實際釋放被延後到最後一個 Session 關閉。
        val dims = session!!.renderBegin("live")
        assertNotNull("renderBegin must still work while the session is open", dims)
        assertTrue("render must produce dimensions", dims.size >= 2 && dims[0] > 0 && dims[1] > 0)
        session.renderEnd()
        session.close()

        // 兩邊都關完之後再關一次，仍然不能有事。
        engine.close()
    }

    @Test
    fun engineCloseDefersUntilTheLastSessionCloses() {
        val engine = newEngine()
        assertNotNull("engine must be creatable on this device: $unavailableReason", engine)
        val first = open(engine!!)
        val second = open(engine)
        assertNotNull("both sessions must open: $unavailableReason", first)
        assertNotNull("both sessions must open: $unavailableReason", second)

        engine.close()

        // 關掉第一個，第二個還要用。
        first!!.close()
        val dims = second!!.renderBegin("live")
        assertNotNull("the surviving session must still render after the engine was closed", dims)
        second.renderEnd()
        second.close()

        engine.close()
    }

    // ------------------------------------------------------------------
    // 競爭
    // ------------------------------------------------------------------

    /**
     * 一邊關 Engine、一邊開 Session：任何時刻都不可以出現
     * 「Engine 已釋放但 Session 還在被使用」。
     *
     * ## V19-01 — 為什麼拿掉 `Thread.sleep(20)` 與 `opened >= 1`
     *
     * 原本的判準是「在 20ms 窗口內至少搶贏一次排程」，那是**在測作業系統的
     * 執行緒排程**，不是測 native 記憶體安全。實測證據：
     *
     * - `Thread.sleep(20)` → logcat `race: opened=1 refused=11`，通過
     * - `Thread.sleep(0)`  → logcat `race: opened=0 refused=12`，斷言失敗
     * - 兩次都**沒有** SIGSEGV / SIGABRT / Scudo ERROR / FORTIFY 訊息
     *
     * 也就是說：失敗的那次，native 端完全安全，只是 opener 執行緒還沒被排到
     * 就被關掉了。把「必須至少搶贏一次排程」當成安全不變式是錯的 —— 它會讓
     * 一個正確的實作在慢機器上隨機變紅，也會讓一個錯誤的實作在快機器上通過。
     *
     * 真正要釘住的不變式是這四條：
     *   1. 沒有 use-after-free
     *   2. 沒有 double-free
     *   3. 不提前銷毀仍被使用的 Engine
     *   4. Close 後的新請求被安全拒絕
     *
     * 現在用 latch 決定性控制順序：先確定**至少一個 Session 已經開好並在渲染**，
     * 才關 Engine。這樣測試證明的是「關閉時確實有活著的 Session」，
     * 而不是「我們剛好搶贏了排程」。
     */
    @Test
    fun engineCloseRacingSessionCreation_neverDestroysUnderALiveSession() {
        val engineOrNull = newEngine()
        assertNotNull("engine must be creatable on this device: $unavailableReason", engineOrNull)
        val engine = engineOrNull!!

        val sessionOpened = CountDownLatch(1)
        val engineClosed = CountDownLatch(1)
        val done = CountDownLatch(1)
        val opened = AtomicInteger(0)
        val refused = AtomicInteger(0)
        val renderErrors = AtomicInteger(0)

        val opener = Thread {
            // 決定性：第一個 Session 開好並 render 過，才放行關閉。
            val first = try {
                open(engine).also {
                    opened.incrementAndGet()
                    sessionOpened.countDown()
                }
            } catch (t: Throwable) {
                sessionOpened.countDown()
                refused.incrementAndGet()
                null
            }

            // 等 Engine 關掉之後，繼續嘗試開新的 Session —— 這些必須被安全拒絕。
            engineClosed.await(30, TimeUnit.SECONDS)
            repeat(11) {
                try {
                    val s = open(engine)
                    if (s != null) {
                        opened.incrementAndGet()
                        runCatching { s.renderBegin("live"); s.renderEnd() }
                        s.close()
                    }
                } catch (t: Throwable) {
                    refused.incrementAndGet()
                }
            }

            // 第一個 Session 橫跨整個關閉過程，最後才關。
            if (first != null) {
                try {
                    first.renderBegin("live")
                    first.renderEnd()
                } catch (t: Throwable) {
                    renderErrors.incrementAndGet()
                }
                first.close()
            }
            done.countDown()
        }
        opener.start()

        assertTrue(
            "the first session must open before we race the close",
            sessionOpened.await(30, TimeUnit.SECONDS)
        )
        assertTrue(
            "at least one session must be open when the engine is closed, otherwise this test proves nothing",
            opened.get() >= 1
        )

        engine.close()
        engineClosed.countDown()

        assertTrue("the racing opener must finish", done.await(30, TimeUnit.SECONDS))
        opener.join(5_000)

        android.util.Log.i(
            "EngineDoubleClose",
            "deterministic race: opened=$opened refused=$refused renderErrors=$renderErrors"
        )

        // 不變式 1/2/3：整個過程沒有 abort —— 走到這裡就代表沒有。
        assertEquals("no render may fail on a session that outlives the engine close", 0, renderErrors.get())
        // 不變式 4：關閉後的請求全部被拒絕，沒有一次成功。
        assertEquals(
            "every openSession after close must be refused; none may succeed",
            1,
            opened.get()
        )
        assertTrue("post-close opens must actually have been attempted", refused.get() >= 1)
        assertTrue("reaching this line at all is the assertion", true)
    }

    /**
     * 兩個執行緒同時關閉同一個 Engine。
     */
    @Test
    fun concurrentCloseFromTwoThreads_doesNotAbortTheProcess() {
        val engine = newEngine()
        assertNotNull("engine must be creatable on this device: $unavailableReason", engine)

        val start = CountDownLatch(1)
        val threads = (1..2).map {
            Thread {
                start.await(10, TimeUnit.SECONDS)
                runCatching { engine!!.close() }
            }.also { t -> t.start() }
        }
        start.countDown()
        threads.forEach { it.join(15_000) }

        engine!!.close()
        assertTrue("reaching this line at all is the assertion", true)
    }
}
