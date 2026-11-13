package com.spektrashoot.app

import com.spektrashoot.app.library.CaptureBrowseStatePolicy
import com.spektrashoot.app.library.FilmRollStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * F-21-03 — 拍攝與瀏覽計數分離。
 *
 * 缺陷：`currentRoll`（Detail 畫面的卷）同時被拿來顯示拍攝卷的剩餘格數，
 * `hasResumableRoll()` 又優先讀 `currentRoll`；瀏覽 B 卷會覆蓋 A 卷計數。
 * 非同步 `loadRollDetail` 的過期回呼也會把舊卷內容蓋到新卷上。
 *
 * 修復：capture counters 只從 activeRollId 對應的 Roll 取；
 * `hasResumableRoll` 只看 captureRoll；detail 回呼帶 generation token，
 * 過期結果一律丟棄。
 */
class CaptureBrowseStateTest {

    private fun roll(id: String, status: String, exposed: Int, remaining: Int) =
        CaptureBrowseStatePolicy.RollState(id, status, exposed, remaining)

    @Test
    fun `browsing B does not overwrite capture roll A remaining frames`() {
        val rolls = mapOf(
            "A" to roll("A", FilmRollStatus.EXPOSING, 10, 26),
            "B" to roll("B", FilmRollStatus.NEW, 0, 36)
        )
        val detail = CaptureBrowseStatePolicy.DetailState("B", rolls["B"])
        // 即使 currentRoll = B，capture counters 仍須來自 A。
        val counters = CaptureBrowseStatePolicy.captureCounters(
            captureRollId = "A", detail = detail, rolls = rolls
        )
        assertEquals(10, counters.exposed)
        assertEquals(26, counters.remaining)
    }

    @Test
    fun `currentRoll detail reflects the browsed roll, not the capture roll`() {
        val rolls = mapOf(
            "A" to roll("A", FilmRollStatus.EXPOSING, 10, 26),
            "B" to roll("B", FilmRollStatus.FULL, 36, 0)
        )
        val detail = CaptureBrowseStatePolicy.DetailState("B", rolls["B"])
        val c = CaptureBrowseStatePolicy.captureCounters("A", detail, rolls)
        assertEquals("capture counters come from A", 26, c.remaining)
        assertEquals("detail still describes B", "B", detail.rollId)
        assertEquals(36, detail.roll!!.exposed)
    }

    @Test
    fun `hasResumableRoll uses capture roll, never the browsed currentRoll`() {
        val rolls = mapOf(
            "A" to roll("A", FilmRollStatus.FULL, 36, 0),      // 拍攝卷已滿
            "B" to roll("B", FilmRollStatus.NEW, 0, 36)        // 瀏覽卷可拍
        )
        assertFalse("full capture roll must NOT look resumable just because B is browsed",
            CaptureBrowseStatePolicy.hasResumableRoll("A", CaptureBrowseStatePolicy.DetailState("B", rolls["B"]), rolls))
        assertTrue("an exposable capture roll is resumable regardless of the viewed roll",
            CaptureBrowseStatePolicy.hasResumableRoll("B", CaptureBrowseStatePolicy.DetailState("A", rolls["A"]), rolls))
    }

    @Test
    fun `stale detail callback is discarded after a fast A to B switch`() {
        // 使用者快速 A→B 瀏覽：B 的請求先回，A 的舊回呼後到 → 必須丟棄 A。
        val policy = CaptureBrowseStatePolicy.Tracker()
        policy.requestDetail("A")          // generation 1
        val bToken = policy.requestDetail("B") // generation 2 (最新)
        val aToken = 1L
        assertFalse("A's stale callback must be rejected", policy.acceptDetail(aToken, "A"))
        assertTrue("B's callback must be accepted", policy.acceptDetail(bToken, "B"))
        assertEquals("B", policy.currentDetailRollIdValue)
    }

    @Test
    fun `returning to camera clears detail but keeps capture counters source`() {
        val rolls = mapOf("A" to roll("A", FilmRollStatus.EXPOSING, 5, 31))
        val policy = CaptureBrowseStatePolicy.Tracker()
        val t = policy.requestDetail("B")
        policy.acceptDetail(t, "B")
        policy.closeDetail()
        val counters = CaptureBrowseStatePolicy.captureCounters(
            "A", CaptureBrowseStatePolicy.DetailState(null, null), rolls
        )
        assertEquals(5, counters.exposed)
        assertEquals(31, counters.remaining)
        assertEquals(null, policy.currentDetailRollIdValue)
    }

    @Test
    fun `restart with no capture roll yields zero counters, not a browsed roll`() {
        val rolls = mapOf("B" to roll("B", FilmRollStatus.NEW, 0, 36))
        val c = CaptureBrowseStatePolicy.captureCounters(
            null, CaptureBrowseStatePolicy.DetailState("B", rolls["B"]), rolls
        )
        assertEquals(0, c.exposed)
        assertEquals(0, c.remaining)
    }
}
