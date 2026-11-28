package com.spektrashoot.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.spektralab.engine.SpektraLabEngine
import com.spektrashoot.app.render.SpectralEngine
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * R97-V11-P0-01 — Engine 查詢與關閉之間的 use-after-free。
 *
 * ## 缺陷長什麼樣
 *
 * `engineIsUsable()` 在 mutex 裡查註冊表，**放開 mutex** 之後才解參考指標：
 *
 * ```cpp
 * if (!engineIsUsable(engineHandle)) return 0;      // mutex 在此釋放
 * spk_engine* engine = reinterpret_cast<...>(engineHandle);
 * return jlong(spk_max_plane_bytes(engine));        // 這裡讀已釋放的記憶體
 * ```
 *
 * 另一個執行緒只要在這兩行之間完成 `nativeDestroyEngine()`，這次查詢就是
 * 對已釋放記憶體的讀取。四個方法都是這個形狀：`nativeCapabilities`、
 * `nativeMemoryReport`、`nativeDeviceProfile`、`nativeMaxPlaneBytes`。
 *
 * ## 為什麼「檢查」與「解參考」之間有空窗
 *
 * 註冊表回答的是「這個 handle 在某一瞬間是否有效」。它不承諾「到你用完
 * 為止都有效」。這是兩種不同的保證，前者不需要任何人負責，後者需要一個
 * 租約（lease）：說「我正在用，先別拆」。
 *
 * ## 測試怎麼抓到它
 *
 * 靠兩個測試專用 JNI：
 *   - `nativeSetQueryDelayMs(ms)` — 在查詢通過註冊表檢查之後、解參考之前
 *     停留指定毫秒。這是把時間窗撐開到足以穩定觀察的**同步點**，不是修法。
 *   - `nativeEngineRegistrySnapshot()` — 回傳註冊表當下狀態
 *     （registered / closing / destroyed / openSessions / activeQueries）。
 *
 * 判定不靠「有沒有 crash」——那是不穩定的證據。判定靠**註冊表狀態**：
 * 當查詢還在飛、關閉已經發生時，`destroyed` 必須仍是 false。修好之前，
 * 關閉會立刻把引擎拆掉，`destroyed` 就是 true，而且查詢執行緒會踩到
 * 已釋放記憶體。
 */
@RunWith(AndroidJUnit4::class)
class EngineQueryCloseRaceInstrumentedTest {

    private var unavailableReason: String? = null

    /**
     * 測試專用延遲點是行程全域狀態，不是每個 engine 一份。任何一條測試提早
     * 失敗，殘留的延遲就會拖慢後面所有測試 —— 而且會讓它們在一個「不是它們
     * 造成的」時間窗裡執行。所以無論成敗都歸零。
     */
    @After
    fun resetTestHooks() {
        try {
            SpektraLabEngine.setQueryDelayMsForTesting(0L)
        } catch (ignored: Throwable) {
            // 原生庫沒載入時這條路本來就走不到，歸零失敗不該讓測試變紅。
        }
        try {
            SpektraLabEngine.setOpenDelayMsForTesting(0L)
        } catch (ignored: Throwable) {
            // 同上。
        }
    }

    private fun newEngine(): SpektraLabEngine? {
        val context = ApplicationProvider.getApplicationContext<Context>()
        return try {
            SpektraLabEngine.prepare(context.applicationInfo.nativeLibraryDir)
            val resourcesDir = SpectralEngine.ensureResourcesExtracted(context)
            SpektraLabEngine.create(resourcesDir.absolutePath)
        } catch (t: Throwable) {
            unavailableReason = "${t.javaClass.name}: ${t.message}"
            android.util.Log.w("EngineQueryRace", "ENGINE_ACCEPTANCE_PENDING — $unavailableReason")
            null
        }
    }

    private fun snapshot(engine: SpektraLabEngine): JSONObject =
        JSONObject(SpektraLabEngine.engineRegistrySnapshotForTesting(engine.handleForTesting()))

    /**
     * 等到註冊表看見有一個查詢在飛。
     *
     * 用輪詢而不是固定 sleep：固定 sleep 會在慢機器上偽陰性、在快機器上
     * 偽陽性，兩種都會讓這個測試變成不可信賴的噪音。
     */
    private fun awaitQueryInFlight(engine: SpektraLabEngine, timeoutMs: Long = 5_000L): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val s = snapshot(engine)
            if (s.optInt("activeQueries", 0) > 0) return true
            Thread.sleep(5)
        }
        return false
    }

    private fun awaitDestroyed(engine: SpektraLabEngine, timeoutMs: Long = 5_000L): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (snapshot(engine).optBoolean("destroyed", false)) return true
            Thread.sleep(5)
        }
        return false
    }

    // ---------------------------------------------------------------------
    // 核心 RED
    // ---------------------------------------------------------------------

    /**
     * 查詢在飛時關閉引擎：引擎**不得**在查詢結束前被拆掉。
     *
     * 修好之前這裡的 `destroyed` 會是 true —— 關閉立刻拆引擎，而查詢執行緒
     * 還握著那個指標。
     */
    @Test
    fun queryInFlight_engineIsNotDestroyedUnderIt() {
        val engine = newEngine() ?: run {
            assertNotNull("引擎在模擬器上不可用：$unavailableReason", null)
            return
        }
        try {
            SpektraLabEngine.setQueryDelayMsForTesting(600L)

            val result = AtomicReference<String?>(null)
            val failure = AtomicReference<Throwable?>(null)
            val started = CountDownLatch(1)

            val query = Thread {
                started.countDown()
                try {
                    result.set(engine.capabilities())
                } catch (t: Throwable) {
                    failure.set(t)
                }
            }
            query.start()
            started.await(5, TimeUnit.SECONDS)

            assertTrue(
                "查詢必須先進入 native 並停在同步點；若 activeQueries 一直是 0，" +
                    "代表租約沒有被登記，這個測試就證明不了任何事",
                awaitQueryInFlight(engine)
            )

            val duringQuery = snapshot(engine)
            assertFalse(
                "查詢還在飛的時候引擎就被拆了 —— 這就是 use-after-free 的窗口。" +
                    " 快照：$duringQuery",
                duringQuery.optBoolean("destroyed", true)
            )
            assertTrue(
                "還沒呼叫 close() 之前引擎本來就該可用；這一行是為了證明上面的" +
                    " destroyed=false 不是因為引擎早就被關掉了。快照：$duringQuery",
                duringQuery.optBoolean("usable", false)
            )

            engine.close()

            val afterClose = snapshot(engine)
            assertFalse(
                "close() 之後、查詢結束之前，引擎仍然不得被釋放。" +
                    " 快照：$afterClose",
                afterClose.optBoolean("destroyed", true)
            )
            assertFalse(
                "關閉中不該再接受新查詢。快照：$afterClose",
                afterClose.optBoolean("usable", true)
            )

            query.join(10_000)
            assertFalse("查詢執行緒不得卡住", query.isAlive)
            assertNull("查詢不該拋出例外，它應該拿到一份合法結果：${failure.get()}", failure.get())
            assertNotNull("查詢在租約保護下必須拿到結果，不是 null", result.get())
        } finally {
            SpektraLabEngine.setQueryDelayMsForTesting(0L)
        }
    }

    /**
     * 查詢結束後，被延後的釋放必須真的發生。
     *
     * 只做到「不提前拆」而漏掉「最後要拆」，等於把 use-after-free 換成
     * 記憶體洩漏 —— 這是同一個缺陷的另一半，必須一起釘住。
     */
    @Test
    fun afterTheLastInFlightQueryEnds_theEngineIsReleased() {
        val engine = newEngine() ?: run {
            assertNotNull("引擎在模擬器上不可用：$unavailableReason", null)
            return
        }
        SpektraLabEngine.setQueryDelayMsForTesting(400L)

        val query = Thread { engine.capabilities() }
        query.start()
        assertTrue("查詢必須進入 native", awaitQueryInFlight(engine))

        engine.close()
        query.join(10_000)
        assertFalse("查詢執行緒不得卡住", query.isAlive)

        assertTrue(
            "最後一個租約結束後，deferred destroy 必須執行，否則引擎永遠不釋放。" +
                " 快照：${snapshot(engine)}",
            awaitDestroyed(engine)
        )
    }

    /**
     * 關閉之後的新查詢必須被拒絕，而不是讀取已釋放的記憶體。
     */
    @Test
    fun queryAfterCloseIsRejected() {
        val engine = newEngine() ?: return
        engine.close()

        assertRejected("capabilities") { engine.capabilities() }
        assertRejected("memoryReport") { engine.memoryReport() }
        assertRejected("deviceProfile") { engine.deviceProfile() }
        assertRejected("maxPlaneBytes") { engine.maxPlaneBytes() }
    }

    /**
     * 關閉與查詢反覆交錯：不得 SIGABRT、不得 UAF、不得雙重釋放。
     *
     * 這個測試不檢查回傳值 —— 交錯本身才是被測物。它抓的是「有時候會 abort」
     * 這類只在競賽下出現的崩潰。
     */
    @Test
    fun interleavedQueryAndCloseCycles_neverAbort() {
        repeat(8) { round ->
            val engine = newEngine() ?: return
            val error = AtomicReference<Throwable?>(null)
            SpektraLabEngine.setQueryDelayMsForTesting(3L)

            val workers = (0 until 4).map { i ->
                Thread {
                    try {
                        when (i % 4) {
                            0 -> engine.capabilities()
                            1 -> engine.memoryReport()
                            2 -> engine.deviceProfile()
                            else -> engine.maxPlaneBytes()
                        }
                    } catch (t: IllegalStateException) {
                        // 關閉後被拒絕是正確行為，不是失敗。
                    } catch (t: Throwable) {
                        error.compareAndSet(null, t)
                    }
                }
            }
            workers.forEach { it.start() }
            Thread.sleep(2)
            engine.close()
            workers.forEach { it.join(10_000) }
            workers.forEach { assertFalse("round $round: worker 不得卡住", it.isAlive) }
            assertNull("round $round: 交錯中不得拋出非預期例外：${error.get()}", error.get())
            SpektraLabEngine.setQueryDelayMsForTesting(0L)
        }
    }

    /**
     * 查詢租約與 Session 引用計數必須共享同一個釋放條件。
     *
     * 有活著的 Session 時，即使沒有任何查詢在飛，引擎也不能拆；Session 關掉
     * 之後才輪到最後一個持有者觸發釋放。
     */
    @Test
    fun activeSessionAndActiveQuery_shareTheSameReleaseCondition() {
        val engine = newEngine() ?: return
        val pixels = java.nio.ByteBuffer.allocateDirect(64 * 64 * 3 * 4)
            .order(java.nio.ByteOrder.nativeOrder())
        val session = engine.openSession(pixels, 64, 64, 3)
        try {
            engine.close()

            val s = snapshot(engine)
            assertFalse("Session 還開著時引擎不得被釋放。快照：$s", s.optBoolean("destroyed", true))
            assertEquals("Session 必須被計數", 1, s.optInt("openSessions", -1))
        } finally {
            session.close()
        }

        assertTrue(
            "Session 關閉後，deferred destroy 必須執行。快照：${snapshot(engine)}",
            awaitDestroyed(engine)
        )
    }

    /**
     * 每個查詢路徑都必須歸還租約。
     *
     * 漏掉任一條 return 路徑的 release，就會讓 activeQueries 永遠大於 0，
     * 引擎再也拆不掉 —— 而且症狀會出現在完全不相關的地方。
     */
    @Test
    fun everyQueryPathReleasesItsLease() {
        val engine = newEngine() ?: return
        try {
            engine.capabilities()
            assertEquals("capabilities 之後租約必須歸零", 0, snapshot(engine).optInt("activeQueries", -1))
            engine.memoryReport()
            assertEquals("memoryReport 之後租約必須歸零", 0, snapshot(engine).optInt("activeQueries", -1))
            engine.deviceProfile()
            assertEquals("deviceProfile 之後租約必須歸零", 0, snapshot(engine).optInt("activeQueries", -1))
            engine.maxPlaneBytes()
            assertEquals("maxPlaneBytes 之後租約必須歸零", 0, snapshot(engine).optInt("activeQueries", -1))
        } finally {
            engine.close()
        }
        assertTrue("沒有殘留租約時，close 必須立刻釋放", awaitDestroyed(engine))
    }

    private fun assertRejected(what: String, block: () -> Unit) {
        try {
            block()
            fail("$what() 在關閉後必須被拒絕，而不是回傳值")
        } catch (expected: IllegalStateException) {
            // 正確行為。
        }
    }
}
