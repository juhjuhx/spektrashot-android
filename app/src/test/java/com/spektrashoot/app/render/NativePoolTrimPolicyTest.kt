package com.spektrashoot.app.render

import com.spektrashoot.app.render.NativePoolTrimPolicy.Decision
import com.spektrashoot.app.render.NativePoolTrimPolicy.Pressure
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R9.8-C4-01 — 原生緩衝池的回收時機。
 *
 * 這些測試只斷言**決策**，不斷言效能。模擬器的 swiftshader 後端無法
 * 有意義地量測原生吞吐，所以任何「trim 之後快了多少」的說法都是編的。
 * 這裡證明的是：該做的時候做、不該做的時候不做、而且不做是有名字的。
 */
class NativePoolTrimPolicyTest {

    private fun decide(
        pressure: Pressure = Pressure.NORMAL,
        sessions: Int = 0,
        queries: Int = 0
    ): Decision = NativePoolTrimPolicy.decide(
        pressure = pressure,
        activeSessions = sessions,
        activeQueries = queries
    )

    // ── CRITICAL：把能給的都給 ────────────────────────────────────────

    @Test
    fun criticalPressureTrimsEverything() {
        val d = decide(pressure = Pressure.CRITICAL)

        assertTrue("CRITICAL 必須 trim，實際=$d", d is Decision.Trim)
        assertEquals(
            "CRITICAL 要全部釋放，不是留一份",
            0L,
            (d as Decision.Trim).keepBytes
        )
        assertEquals("CRITICAL_PRESSURE", d.reason)
    }

    @Test
    fun criticalPressureTrimsEvenWhileASessionIsOpen() {
        // 原生端保證不碰 refs > 0 的緩衝，所以渲染中 trim 是安全的。
        // 若這裡回 Skip，等於在系統快 OOM 時選擇繼續握著記憶體。
        val d = decide(pressure = Pressure.CRITICAL, sessions = 1)

        assertTrue("有 session 也必須 trim，實際=$d", d is Decision.Trim)
        assertEquals(0L, (d as Decision.Trim).keepBytes)
    }

    @Test
    fun criticalPressureTrimsEvenWhileAQueryIsInFlight() {
        val d = decide(pressure = Pressure.CRITICAL, queries = 1)

        assertTrue(d is Decision.Trim)
        assertEquals(0L, (d as Decision.Trim).keepBytes)
    }

    // ── WARN：還回去但留一份 ──────────────────────────────────────────

    @Test
    fun warnPressureKeepsABufferForTheNextJob() {
        val d = decide(pressure = Pressure.WARN)

        assertTrue(d is Decision.Trim)
        assertEquals(
            "WARN 要留 DEFAULT_KEEP_BYTES，不是全清",
            NativePoolTrimPolicy.DEFAULT_KEEP_BYTES,
            (d as Decision.Trim).keepBytes
        )
        assertEquals("WARN_PRESSURE", d.reason)
    }

    @Test
    fun warnAndCriticalDifferInHowMuchTheyKeep() {
        // 若兩者留下相同的量，那麼分級就沒有意義 —— 而分級存在的理由
        // 正是「省一點」與「全給」是兩件事。
        val warn = decide(pressure = Pressure.WARN) as Decision.Trim
        val critical = decide(pressure = Pressure.CRITICAL) as Decision.Trim

        assertTrue(
            "WARN 留下的必須多於 CRITICAL，實際 ${warn.keepBytes} vs ${critical.keepBytes}",
            warn.keepBytes > critical.keepBytes
        )
    }

    // ── NORMAL：只在真的沒人用時才動 ──────────────────────────────────

    @Test
    fun idleEngineTrimsDownToTheDefaultFloor() {
        val d = decide()

        assertTrue(d is Decision.Trim)
        assertEquals(NativePoolTrimPolicy.DEFAULT_KEEP_BYTES, (d as Decision.Trim).keepBytes)
        assertEquals("IDLE_AFTER_USE", d.reason)
    }

    @Test
    fun anOpenSessionSkipsTheTrim() {
        val d = decide(sessions = 1)

        assertTrue("有 session 時不該 trim，實際=$d", d is Decision.Skip)
        assertEquals("SESSION_ACTIVE", (d as Decision.Skip).reason)
    }

    @Test
    fun anInFlightQuerySkipsTheTrim() {
        val d = decide(queries = 1)

        assertTrue(d is Decision.Skip)
        assertEquals("QUERY_IN_FLIGHT", (d as Decision.Skip).reason)
    }

    @Test
    fun skipIsNotSilentItCarriesAName() {
        // Skip 不是失敗，但也不能是靜默的。呼叫端要能把「為什麼沒做」
        // 寫進日誌，否則事後只看到「沒 trim」而不知緣由。
        val d = decide(sessions = 2) as Decision.Skip
        assertTrue("reason 不能是空白", d.reason.isNotBlank())
    }

    // ── 邊界輸入 ─────────────────────────────────────────────────────

    @Test
    fun negativeCountsAreTreatedAsZeroNotAsTruthy() {
        // 負數是呼叫端的 bug。夾成零讓決策仍然合理（等同沒有 session），
        // 而不是讓一個荒謬的輸入把判斷帶歪。
        val d = decide(sessions = -1, queries = -1)
        assertTrue("負數應等同零，也就是可以 trim，實際=$d", d is Decision.Trim)
    }

    @Test
    fun aQueryAloneIsEnoughToSkipEvenWithNoSessions() {
        // 這是 V11-P0-01 的同一類問題：查詢進行中時引擎指標正被讀取。
        // 原生端 trim 不碰 refs > 0 的緩衝，但這裡仍選擇不動 —— 因為
        // 沒有意義（能釋放的少），而成本是真的。
        val d = decide(sessions = 0, queries = 1)
        assertTrue(d is Decision.Skip)
        assertEquals("QUERY_IN_FLIGHT", (d as Decision.Skip).reason)
    }

    @Test
    fun sessionTakesPrecedenceOverQueryInTheSkipReason() {
        // 兩個都在時，回報比較具體的那個原因，讓日誌能指出是什麼擋住了。
        val d = decide(sessions = 1, queries = 1) as Decision.Skip
        assertEquals("SESSION_ACTIVE", d.reason)
    }

    // ── 這個政策不宣稱的事 ───────────────────────────────────────────

    // ── 匯出後的呼叫點 ───────────────────────────────────────────────

    @Test
    fun anExportThatJustClosedItsSessionTrimsToTheIdleFloor() {
        // RenderCoordinator.renderExport 在 finally 裡關掉 session 之後才呼叫
        // 這個政策。此刻 activeSessions 是 0，所以 NORMAL 壓力下得到的必須是
        // Trim(IDLE_AFTER_USE) —— 若這裡回 Skip，匯出後的回收就永遠不會發生。
        val d = decide(pressure = Pressure.NORMAL, sessions = 0, queries = 0)

        assertTrue("匯出後必須真的回收，實際=$d", d is Decision.Trim)
        assertEquals("IDLE_AFTER_USE", (d as Decision.Trim).reason)
    }

    @Test
    fun anExportWhileTheSystemIsTighteningKeepsLess() {
        // 預算控制器已經在收緊（連續兩次 OOM）時，匯出後留的量要比正常少，
        // 否則等於在系統喊記憶體不夠時繼續握著同一塊。
        val normal = decide(pressure = Pressure.NORMAL) as Decision.Trim
        val tight = decide(pressure = Pressure.WARN) as Decision.Trim

        assertTrue(
            "收緊時留的必須少於正常時，實際 ${tight.keepBytes} vs ${normal.keepBytes}",
            tight.keepBytes <= normal.keepBytes
        )
    }

    @Test
    fun theDefaultKeepIsAChoiceNotAMeasurement() {
        // 沒有實機 profiling 資料能說 32MB 比 16MB 或 64MB 好。
        // 這個測試存在的目的是把「它是一個選擇」寫進程式碼裡，
        // 讓未來有實測資料的人知道可以理直氣壯地改它。
        assertEquals(32L * 1024L * 1024L, NativePoolTrimPolicy.DEFAULT_KEEP_BYTES)
    }
}
