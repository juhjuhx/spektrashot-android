package com.spektrashoot.app

import com.spektrashoot.app.library.ActiveRollPolicy
import com.spektrashoot.app.library.FilmRollStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R9.5-C1-S2 / F-02 / F-04 — 「瀏覽卷」與「設為拍攝中卷」分離的純政策回歸。
 *
 * 稽核 F-02：`openRoll(rollId)` 是讀取詳細資料，卻無條件把 activeRollId 改成
 * 正在看的卷；`FilmRollScreen.LaunchedEffect(rollId)` 每次進 Roll Detail 就觸發。
 * 失敗路徑：拍 A 卷 → 點進 B 卷看照片 → 返回相機後續拍攝全部記到 B 卷。
 *
 * 稽核 F-04：`recordPhoto(photo)`（單張匯入／轉卷入口）不帶 rollId，
 * `ensureActiveRoll` 用 `getActiveRolls().firstOrNull()`（ORDER BY createdAt DESC）
 * 隱性選「最新建立的卷」，與快門路徑 honor activeRollId 的語意不一致。
 *
 * 這裡把 ownership 決策抽成 [ActiveRollPolicy]（純 Kotlin，無 Android 依賴），
 * 讓 ViewModel 只需讀政策 + 存 SharedPreferences，行為可在 JVM 上被驗證。
 */
class ActiveRollOwnershipTest {

    private fun roll(id: String, status: String, remaining: Int) =
        ActiveRollPolicy.RollState(id, status, remaining)

    // ---------- F-02: browsing must NOT change the capture roll ----------

    @Test
    fun `browsing roll B keeps the active capture roll A`() {
        val state = ActiveRollPolicy.Ownership(
            captureRollId = "A",
            viewingRollId = null,
            mode = ActiveRollPolicy.MODE_ROLL
        )
        val afterBrowse = ActiveRollPolicy.onViewRoll(state, "B")
        assertEquals("viewing B must not change the capture roll", "A", afterBrowse.captureRollId)
        assertEquals("B", afterBrowse.viewingRollId)
    }

    @Test
    fun `only an explicit select changes the capture roll`() {
        val state = ActiveRollPolicy.Ownership(
            captureRollId = "A", viewingRollId = "B", mode = ActiveRollPolicy.MODE_ROLL
        )
        val afterSelect = ActiveRollPolicy.onSelectForCapture(state, "B")
        assertEquals("B", afterSelect.captureRollId)
        assertEquals("explicit selection also sets the viewing roll", "B", afterSelect.viewingRollId)
    }

    @Test
    fun `returning to camera after browsing B still captures to A`() {
        val rolls = listOf(
            roll("A", FilmRollStatus.EXPOSING, 20),
            roll("B", FilmRollStatus.NEW, 36)
        )
        var state = ActiveRollPolicy.Ownership("A", null, ActiveRollPolicy.MODE_ROLL)
        state = ActiveRollPolicy.onViewRoll(state, "B")          // 點進 B 卷看照片
        state = ActiveRollPolicy.onCloseRollScreens(state)      // 返回相機
        assertEquals("browsing then closing must still capture to A", "A",
            ActiveRollPolicy.resolveCaptureRollId(state, rolls))
        assertEquals("closing the roll screens clears the viewing state", null, state.viewingRollId)
    }

    // ---------- F-04: explicit rollId for every entry ----------

    @Test
    fun `recordPhoto uses the explicit active roll, never the newest roll`() {
        val rolls = listOf(
            roll("newest_Z", FilmRollStatus.EXPOSING, 30),
            roll("active_A", FilmRollStatus.EXPOSING, 20),
            roll("older_M", FilmRollStatus.NEW, 36)
        )
        // 即使 Z 是「最新建立的卷」，明確指定 A 就必須寫 A。
        assertEquals("active_A", ActiveRollPolicy.resolveCaptureRollId(
            ActiveRollPolicy.Ownership("active_A", null, ActiveRollPolicy.MODE_ROLL), rolls
        ))
    }

    @Test
    fun `no explicit roll never silently auto-selects another roll`() {
        val rolls = listOf(
            roll("newest_Z", FilmRollStatus.EXPOSING, 30),
            roll("older_A", FilmRollStatus.NEW, 36)
        )
        val result = ActiveRollPolicy.resolveCaptureRollId(
            ActiveRollPolicy.Ownership(null, null, ActiveRollPolicy.MODE_ROLL), rolls
        )
        assertEquals("must refuse to guess a roll", null, result)
    }

    @Test
    fun `import honors an explicit target roll and does not join the active roll`() {
        // 跨卷匯入指定卷 B，即使正在拍 A，也必須寫 B。
        val target = "B"
        assertEquals("B", ActiveRollPolicy.resolveImportRollId(
            explicitRollId = target,
            activeRollId = "A",
            rolls = listOf(roll("A", FilmRollStatus.EXPOSING, 20), roll("B", FilmRollStatus.NEW, 36))
        ))
    }

    @Test
    fun `import without explicit target is rejected rather than joining active roll`() {
        assertEquals(null, ActiveRollPolicy.resolveImportRollId(
            explicitRollId = null,
            activeRollId = "A",
            rolls = listOf(roll("A", FilmRollStatus.EXPOSING, 20))
        ))
    }

    // ---------- restart / full-roll safety ----------

    @Test
    fun `restart restores exactly the persisted roll, never a different active roll`() {
        val rolls = listOf(
            roll("A", FilmRollStatus.EXPOSING, 20),
            roll("B", FilmRollStatus.NEW, 36)
        )
        val restored = ActiveRollPolicy.restoreCaptureRoll(
            persistedRollId = "A", rolls = rolls
        )
        assertEquals("A", restored)
    }

    @Test
    fun `restart does not silently pick another roll when persisted roll is full`() {
        val rolls = listOf(
            roll("A", FilmRollStatus.FULL, 0),   // 上次拍攝卷已滿
            roll("B", FilmRollStatus.NEW, 36)
        )
        val restored = ActiveRollPolicy.restoreCaptureRoll(
            persistedRollId = "A", rolls = rolls
        )
        assertEquals("full persisted roll must not be silently replaced by B", null, restored)
    }

    @Test
    fun `restart does not silently pick another roll when persisted roll is missing`() {
        val rolls = listOf(roll("B", FilmRollStatus.NEW, 36))
        assertEquals(null, ActiveRollPolicy.restoreCaptureRoll("A", rolls))
    }

    @Test
    fun `a roll that is archived or finished cannot become capture roll`() {
        listOf(
            FilmRollStatus.FULL, FilmRollStatus.FINISHED_EARLY,
            FilmRollStatus.AWAITING_DEVELOPMENT, FilmRollStatus.DEVELOPING,
            FilmRollStatus.DEVELOPED, FilmRollStatus.ARCHIVED, FilmRollStatus.ERROR
        ).forEach { status ->
            assertFalse(
                "status $status must be rejected as capture roll",
                ActiveRollPolicy.isSelectable(roll("X", status, 36))
            )
        }
    }

    @Test
    fun `single-shot mode has no capture roll`() {
        val state = ActiveRollPolicy.Ownership("A", null, ActiveRollPolicy.MODE_SINGLE)
        assertEquals(null, ActiveRollPolicy.resolveCaptureRollId(state, emptyList()))
        assertFalse(ActiveRollPolicy.shouldJoinRollOnCapture(state))
    }

    @Test
    fun `multi-roll data stays separated`() {
        val rolls = listOf(
            roll("A", FilmRollStatus.EXPOSING, 20),
            roll("B", FilmRollStatus.EXPOSING, 15),
            roll("C", FilmRollStatus.NEW, 36)
        )
        val a = ActiveRollPolicy.resolveCaptureRollId(
            ActiveRollPolicy.Ownership("A", null, ActiveRollPolicy.MODE_ROLL), rolls)
        val b = ActiveRollPolicy.resolveCaptureRollId(
            ActiveRollPolicy.Ownership("B", null, ActiveRollPolicy.MODE_ROLL), rolls)
        val c = ActiveRollPolicy.resolveCaptureRollId(
            ActiveRollPolicy.Ownership("C", null, ActiveRollPolicy.MODE_ROLL), rolls)
        assertEquals(listOf("A", "B", "C"), listOf(a, b, c))
        assertTrue("three rolls must remain distinct", setOf(a, b, c).size == 3)
    }
}
