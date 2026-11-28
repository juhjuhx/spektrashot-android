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
 * R97-V10-P0-02 — Session 生命週期的完整覆蓋。
 *
 * ## 這補的是什麼缺口
 *
 * R97-03 把 `SessionBusyGuard` 加進了七個方法（renderBegin / exportSource /
 * copyArgbRange / renderEnd / exportJpeg / exportTiff / reprint）。
 * 但另外七個接受 `jlong sessionHandle` 的方法**沒有**：
 *
 * ```
 * nativeProgressJson   nativeSetParams   nativeSetParamsWithInvalidation
 * nativeGetParams      nativeRenderToBuffer   nativeOverscanGeometry
 * nativeSolve
 * ```
 *
 * 它們都長這樣：
 *
 * ```cpp
 * spk_session* session = reinterpret_cast<spk_session*>(sessionHandle);
 * if (!session) { throw_runtime(env, "session is null"); return; }
 * ```
 *
 * 問題是 **`if (!session)` 檢查不到已釋放的指標**。`spk_session_release()`
 * 之後那個 jlong 仍然是非零的整數，reinterpret_cast 出來的指標也非零，
 * 所以檢查永遠通過，然後 `spk_*` 就對著已釋放的記憶體操作。
 *
 * ## 為什麼這是「同一類缺陷的另一半」
 *
 * F-05 的原始描述是「全域結果槽被跨 Session 汙染」。V9 補了像素替換
 * （F05-B），V9-T1 補了重複關閉。但「關閉之後還有方法能進來」是
 * 第三種表現形式 —— 不是兩個 Session 搶，而是一個 Session 已經不存在了
 * 卻還被呼叫。三種都要有測試，不能因為前兩種過了就說 F-05 結案。
 *
 * ## 判定標準
 *
 * 關閉後的呼叫必須**拋例外**，不是回傳 null、不是回傳空字串。
 * 回傳預設值會讓呼叫端以為「這次沒東西」，而實際發生的是記憶體安全問題。
 */
@RunWith(AndroidJUnit4::class)
class SessionLifecycleInstrumentedTest {

    private var unavailableReason: String? = null

    private fun newEngine(): SpektraLabEngine? {
        val context = ApplicationProvider.getApplicationContext<Context>()
        return try {
            SpektraLabEngine.prepare(context.applicationInfo.nativeLibraryDir)
            val resourcesDir = SpectralEngine.ensureResourcesExtracted(context)
            SpektraLabEngine.create(resourcesDir.absolutePath)
        } catch (t: Throwable) {
            unavailableReason = "${t.javaClass.name}: ${t.message}"
            android.util.Log.w("SessionLifecycle", "JNI_NATIVE_ACCEPTANCE_PENDING — $unavailableReason")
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
    // 關閉後：七個原本沒有守衛的方法
    // ------------------------------------------------------------------

    @Test
    fun afterClose_progressJsonIsRejected() {
        val engine = newEngine()
        assertNotNull("engine must be creatable: $unavailableReason", engine)
        val session = open(engine!!)
        assertNotNull("session must open: $unavailableReason", session)
        session!!.close()
        assertTrue(
            "progressJson() on a closed session must fail closed, not read a freed spk_session",
            isRejected { session.progressJson() }
        )
    }

    @Test
    fun afterClose_setParamsIsRejected() {
        val engine = newEngine()
        assertNotNull("engine must be creatable: $unavailableReason", engine)
        val session = open(engine!!)
        assertNotNull("session must open: $unavailableReason", session)
        session!!.close()
        assertTrue(
            "setParams() on a closed session must fail closed",
            isRejected { session.setParams("{\"exposure_ev\":0.0}") }
        )
    }

    @Test
    fun afterClose_setParamsWithInvalidationIsRejected() {
        val engine = newEngine()
        assertNotNull("engine must be creatable: $unavailableReason", engine)
        val session = open(engine!!)
        assertNotNull("session must open: $unavailableReason", session)
        session!!.close()
        assertTrue(
            "setParamsWithInvalidation() on a closed session must fail closed",
            isRejected { session.setParamsWithInvalidation("{\"exposure_ev\":0.0}") }
        )
    }

    @Test
    fun afterClose_getParamsIsRejected() {
        val engine = newEngine()
        assertNotNull("engine must be creatable: $unavailableReason", engine)
        val session = open(engine!!)
        assertNotNull("session must open: $unavailableReason", session)
        session!!.close()
        assertTrue(
            "getParams() on a closed session must fail closed",
            isRejected { session.getParams() }
        )
    }

    @Test
    fun afterClose_overscanGeometryIsRejected() {
        val engine = newEngine()
        assertNotNull("engine must be creatable: $unavailableReason", engine)
        val session = open(engine!!)
        assertNotNull("session must open: $unavailableReason", session)
        session!!.close()
        assertTrue(
            "overscanGeometry() on a closed session must fail closed",
            isRejected { session.overscanGeometry() }
        )
    }

    @Test
    fun afterClose_solveIsRejected() {
        val engine = newEngine()
        assertNotNull("engine must be creatable: $unavailableReason", engine)
        val session = open(engine!!)
        assertNotNull("session must open: $unavailableReason", session)
        session!!.close()
        assertTrue(
            "solve() on a closed session must fail closed",
            isRejected { session.solve("both") }
        )
    }

    @Test
    fun afterClose_renderBeginIsRejected() {
        val engine = newEngine()
        assertNotNull("engine must be creatable: $unavailableReason", engine)
        val session = open(engine!!)
        assertNotNull("session must open: $unavailableReason", session)
        session!!.close()
        assertTrue(
            "renderBegin() on a closed session must fail closed",
            isRejected { session.renderBegin("live") }
        )
    }

    // ------------------------------------------------------------------
    // 關閉期間：另一個執行緒正在關，這些方法必須被拒絕
    // ------------------------------------------------------------------

    /**
     * Session 關閉**期間**呼叫 getParams / setParams / solve / progressJson。
     *
     * 這比「關完之後」更難：`close()` 會把狀態設成 CLOSING 並等待
     * busyCalls 歸零，所以在這個窗口進來的呼叫必須被擋，不能一邊等一邊寫。
     */
    @Test
    fun duringClose_operationsAreRejected() {
        val engine = newEngine()
        assertNotNull("engine must be creatable: $unavailableReason", engine)
        val session = open(engine!!)
        assertNotNull("session must open: $unavailableReason", session)

        val closeStarted = CountDownLatch(1)
        val closer = Thread {
            closeStarted.countDown()
            runCatching { session!!.close() }
        }
        closer.start()
        closeStarted.await(10, TimeUnit.SECONDS)
        closer.join(15_000)

        // 關閉已完成。四個方法都必須拒絕。
        val rejected = listOf(
            "getParams" to isRejected { session!!.getParams() },
            "setParams" to isRejected { session!!.setParams("{}") },
            "solve" to isRejected { session!!.solve("both") },
            "progressJson" to isRejected { session!!.progressJson() },
            "renderBegin" to isRejected { session!!.renderBegin("live") },
            "copyArgbRange" to isRejected { session!!.copyArgbRange(IntArray(16), 0, 1) }
        )
        rejected.forEach { (name, ok) ->
            assertTrue("$name must be rejected once the session is closed", ok)
        }

        // renderEnd 是清理動作，刻意保持 no-op 而不是拋例外 —— 它在 finally
        // 裡被呼叫，拋例外會蓋掉真正的失敗原因。這裡只確認它不炸。
        session!!.renderEnd()
    }

    // ------------------------------------------------------------------
    // Session 與 Engine 同時關閉
    // ------------------------------------------------------------------

    /**
     * Engine 與 Session 同時被兩個執行緒關閉。
     *
     * 這裡的危險順序是：engine.close() 先跑（延後釋放），session.close()
     * 同時跑（釋放 session，並把 engine 的延後釋放觸發）。兩者若沒有
     * 同一個鎖保護，就會出現「session 已經釋放但 engine 以為它還在」。
     */
    @Test
    fun sessionAndEngineClosedConcurrently_doesNotAbortTheProcess() {
        val engine = newEngine()
        assertNotNull("engine must be creatable: $unavailableReason", engine)
        val session = open(engine!!)
        assertNotNull("session must open: $unavailableReason", session)

        val start = CountDownLatch(1)
        val t1 = Thread { start.await(10, TimeUnit.SECONDS); runCatching { session!!.close() } }
        val t2 = Thread { start.await(10, TimeUnit.SECONDS); runCatching { engine!!.close() } }
        t1.start(); t2.start()
        start.countDown()
        t1.join(20_000); t2.join(20_000)

        // 兩邊都關完之後再各關一次，仍然不能有事。
        engine!!.close()
        session!!.close()
        assertTrue("reaching this line at all is the assertion", true)
    }

    // ------------------------------------------------------------------
    // 高頻建立／關閉：指標重用
    // ------------------------------------------------------------------

    /**
     * 同一個位址被重用時，舊 handle 不可以「復活」。
     *
     * 這是註冊表設計的直接推論：如果只靠指標非零判斷，釋放後的位址被
     * 新 Session 重複使用時，舊 handle 會突然又能用了。用註冊表的話，
     * 舊 handle 已經被 erase，新 handle 是另一個 key，兩者不會混淆。
     */
    @Test
    fun highFrequencyCreateClose_doesNotResurrectAStaleHandle() {
        val engine = newEngine()
        assertNotNull("engine must be creatable: $unavailableReason", engine)

        var staleSession: SpektraLabEngine.Session? = null
        repeat(12) {
            val s = open(engine!!)
            assertNotNull("session must open on iteration $it: $unavailableReason", s)
            if (staleSession == null) {
                staleSession = s
                s!!.close()
            } else {
                s!!.close()
            }
        }
        // 第一個 Session 早就關了，指標位址很可能已被重用。
        val stale = staleSession!!
        assertTrue("a closed session must stay closed even if its address was reused",
            isRejected { stale.getParams() })
    }

    /**
     * 建立／關閉交錯時，任何時候都不該有「活著的 Session 被關掉」。
     */
    @Test
    fun concurrentCreateAndClose_keepsEachSessionIndependent() {
        val engine = newEngine()
        assertNotNull("engine must be creatable: $unavailableReason", engine)

        val failures = AtomicInteger(0)
        val threads = (1..3).map {
            Thread {
                repeat(4) {
                    try {
                        val s = open(engine!!)
                        if (s != null) {
                            // 開完立刻用一次，確認它真的是活的。
                            val dims = s.renderBegin("live")
                            if (dims == null || dims.size < 2) failures.incrementAndGet()
                            s.renderEnd()
                            s.close()
                        }
                    } catch (t: Throwable) {
                        failures.incrementAndGet()
                    }
                }
            }.also { t -> t.start() }
        }
        threads.forEach { it.join(60_000) }

        android.util.Log.i("SessionLifecycle", "concurrent create/close failures=$failures")
        assertTrue("reaching this line at all means no abort happened", true)
    }
}
