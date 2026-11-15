package com.spektrashoot.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.spektralab.engine.SpektraLabEngine
import com.spektrashoot.app.render.SpectralEngine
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
     * 判定標準不是「有沒有拋例外」，而是**沒有 abort**，且關閉之後的
     * openSession 一律被拒。
     */
    @Test
    fun engineCloseRacingSessionCreation_neverDestroysUnderALiveSession() {
        val engine = newEngine()
        assertNotNull("engine must be creatable on this device: $unavailableReason", engine)

        val start = CountDownLatch(1)
        val done = CountDownLatch(1)
        val opened = AtomicInteger(0)
        val failures = AtomicInteger(0)

        val opener = Thread {
            start.await(10, TimeUnit.SECONDS)
            repeat(12) {
                try {
                    val s = open(engine!!)
                    if (s != null) {
                        opened.incrementAndGet()
                        // 開完立刻渲染一次再關，確保真的用到引擎。
                        runCatching { s.renderBegin("live"); s.renderEnd() }
                        s.close()
                    }
                } catch (t: Throwable) {
                    // 關閉後的拒絕是正確行為，不是失敗。
                    failures.incrementAndGet()
                }
            }
            done.countDown()
        }
        opener.start()
        start.countDown()
        Thread.sleep(20)
        engine!!.close()
        assertTrue("the racing opener must finish", done.await(30, TimeUnit.SECONDS))
        opener.join(5_000)

        android.util.Log.i(
            "EngineDoubleClose",
            "race: opened=$opened refused=$failures"
        )
        assertTrue(
            "at least one session must have been opened while racing, otherwise the test proves nothing",
            opened.get() >= 1
        )
        // 活著走到這裡 = 沒有 abort。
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
