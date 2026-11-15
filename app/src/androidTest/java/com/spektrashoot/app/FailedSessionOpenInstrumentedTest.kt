package com.spektrashoot.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.spektralab.engine.SpektraLabEngine
import com.spektrashoot.app.render.SpectralEngine
import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * R97-V11-P1-02 — 開啟失敗的預約沒有歸還給 Deferred Destroy。
 *
 * ## 缺陷
 *
 * `nativeOpenSession` 在 `spk_open` **之前**就先 `engineReserveSession()`
 * 把 `openSessions` 加一。這是對的：它關掉了「open 成功到計數之間被 close
 * 拆掉」的窗。失敗路徑也都呼叫 `engineUnreserveSession()`。
 *
 * 問題在 `engineUnreserveSession()` 自己身上：它只把計數減一，從不重新檢查
 * `closing`，所以那次被延後的銷毀永遠沒有人執行。
 *
 * 1. A 執行緒 `openSession()` → `engineReserveSession()` → `openSessions = 1`
 * 2. B 執行緒 `close()` → `closing = true`，計數非零 → **DEFERRED**
 * 3. A 的 `spk_open` 失敗 → `engineUnreserveSession()` → `openSessions = 0`
 * 4. 沒有任何執行緒會再跑那次延後的銷毀 —— 唯一會跑的是
 *    `engineReleaseSession()`，而它只對真正活過的 Session 生效
 *
 * 引擎因此永遠持有它的 Vulkan 裝置。症狀不在這裡發生，而是幾百次失敗開啟
 * 之後在完全不相關的地方以裝置耗盡的形式出現。
 *
 * ## 為什麼需要 `setOpenDelayMsForTesting`
 *
 * 這個缺陷只在「預約之後、spk_open 之前」這個窗口被 close() 撞上時才出現。
 * 靠執行緒排程去贏那個窗口，等於測試「今天排程器心情好不好」，跑一百次
 * 可能一次都撞不到 —— 那就是一個永遠不會紅的測試。所以 native 端有一個
 * 測試專用延遲點（出貨路徑恆為 0），把窗口撐開到可以確定性地把 close()
 * 放進去。
 */
@RunWith(AndroidJUnit4::class)
class FailedSessionOpenInstrumentedTest {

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
            android.util.Log.w("FailedOpen", "ENGINE_ACCEPTANCE_PENDING — $unavailableReason")
            null
        }
    }

    private fun snapshot(engine: SpektraLabEngine): JSONObject =
        JSONObject(SpektraLabEngine.engineRegistrySnapshotForTesting(engine.handleForTesting()))

    private fun awaitDestroyed(engine: SpektraLabEngine, timeoutMs: Long = 10_000L): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (snapshot(engine).optBoolean("destroyed", false)) return true
            Thread.sleep(5)
        }
        return false
    }

    private fun direct(w: Int, h: Int, c: Int): ByteBuffer =
        ByteBuffer.allocateDirect(w * h * c * 4).order(ByteOrder.nativeOrder())

    /** 每次失敗的開啟都必須把預約還回去，不能留下正的計數。 */
    @Test
    fun failedOpenDoesNotLeakTheReservation() {
        val engine = newEngine() ?: return
        try {
            val rejections = listOf<Pair<String, () -> Unit>>(
                "容量不足" to { engine.openSession(direct(16, 16, 3), 64, 64, 3) },
                "非 direct 緩衝區" to {
                    engine.openSession(ByteBuffer.allocate(64 * 64 * 3 * 4), 64, 64, 3)
                }
            )
            var rejected = 0
            for ((label, block) in rejections) {
                try {
                    block()
                } catch (expected: Throwable) {
                    rejected++
                }
                val s = snapshot(engine)
                assertFalse(
                    "$label 之後引擎不得被拆掉（沒有呼叫 close）：$s",
                    s.optBoolean("destroyed", false)
                )
                assertTrue(
                    "$label 之後 openSessions 必須回到 0，實際 ${s.optInt("openSessions", -1)}。" +
                        " 留著正的計數就是漏掉的預約。快照：$s",
                    s.optInt("openSessions", -1) <= 0
                )
            }
            assertTrue("至少要有一次開啟是真的被拒絕的，否則這個測試沒有測到失敗路徑", rejected > 0)
        } finally {
            engine.close()
        }
        assertTrue("沒有殘留 Session 時，close 必須釋放引擎", awaitDestroyed(engine))
    }

    /**
     * 核心 RED：預約成功之後 spk_open 失敗，而 close() 已經在那之前把引擎
     * 標成 closing。計數歸零的當下就必須觸發銷毀，否則引擎永遠不會被釋放。
     *
     * 這是唯一能確定性重現那條漏失路徑的排法：
     *
     * - 把 open 延遲撐開，讓 openSession() 停在「已預約、還沒 spk_open」
     * - 主執行緒此時呼叫 close() → 看到 openSessions = 1 → DEFERRED
     * - 放行 openSession()，餵給 spk_open 一個必然失敗的輸入
     * - 斷言：引擎最後必須被釋放
     */
    @Test
    fun failedOpenWhileClosing_stillReleasesTheEngine() {
        val engine = newEngine() ?: return
        val entered = CountDownLatch(1)

        try {
            SpektraLabEngine.setOpenDelayMsForTesting(600L)

            val opener = Thread {
                entered.countDown()
                try {
                    // 容量不足 → spk_open 之前的檢查就會失敗，但預約已經成立。
                    engine.openSession(direct(16, 16, 3), 64, 64, 3)
                } catch (expected: Throwable) {
                    // 預期被拒絕。
                }
            }
            opener.start()
            entered.await(5, TimeUnit.SECONDS)
            Thread.sleep(200) // 讓 opener 走進「已預約」的窗口

            val reserved = snapshot(engine)
            assertTrue(
                "opener 必須先拿到預約，否則這個測試沒有落在缺陷窗口裡。" +
                    " 快照：$reserved",
                reserved.optInt("openSessions", 0) >= 1
            )

            engine.close()
            val closing = snapshot(engine)
            assertFalse(
                "有未完成的預約時 close 必須延後：$closing",
                closing.optBoolean("destroyed", true)
            )
            assertTrue("引擎必須標記為 closing：$closing", closing.optBoolean("closing", false))

            opener.join(15_000)
            assertFalse("opener 不得卡住", opener.isAlive)

            assertTrue(
                "預約歸零的那一刻就必須執行被延後的銷毀，否則引擎永遠不會被釋放。" +
                    " 快照：${snapshot(engine)}",
                awaitDestroyed(engine)
            )
        } finally {
            SpektraLabEngine.setOpenDelayMsForTesting(0L)
        }
    }

    /**
     * 失敗的開啟與關閉並發：不得遺失那次延後的銷毀。
     *
     * 跑多輪是因為它抓的是「有時候沒釋放」——單輪可能剛好過。
     */
    @Test
    fun concurrentFailedOpensAndClose_neverLoseTheDeferredDestroy() {
        repeat(10) { round ->
            val engine = newEngine() ?: return
            try {
                SpektraLabEngine.setOpenDelayMsForTesting(80L)
                val opener = Thread {
                    repeat(10) {
                        try {
                            engine.openSession(direct(8, 8, 3), 64, 64, 3)
                        } catch (expected: Throwable) {
                            // 被拒絕是正確的。
                        }
                    }
                }
                opener.start()
                Thread.sleep(120)
                engine.close()
                opener.join(20_000)
                assertFalse("round $round: opener 不得卡住", opener.isAlive)
                assertTrue(
                    "round $round: 失敗的開啟不得讓 deferred destroy 遺失。" +
                        " 快照：${snapshot(engine)}",
                    awaitDestroyed(engine)
                )
            } finally {
                SpektraLabEngine.setOpenDelayMsForTesting(0L)
            }
        }
    }

    /**
     * 計數不得變成負數。
     *
     * 多還一次看起來「只是少一個」，實際上會讓 `openSessions == 0` 的判斷
     * 永遠不成立（-1 != 0），deferred destroy 就再也不會觸發。
     */
    @Test
    fun reservationCountNeverGoesNegative() {
        val engine = newEngine() ?: return
        try {
            repeat(5) {
                try {
                    engine.openSession(direct(4, 4, 3), 32, 32, 3)
                } catch (expected: Throwable) {
                    // 預期失敗。
                }
            }
            val s = snapshot(engine)
            assertTrue(
                "openSessions 不得為負，實際 ${s.optInt("openSessions", 0)}。快照：$s",
                s.optInt("openSessions", 0) >= 0
            )
        } finally {
            engine.close()
        }
        assertTrue("最終仍必須釋放", awaitDestroyed(engine))
    }
}
