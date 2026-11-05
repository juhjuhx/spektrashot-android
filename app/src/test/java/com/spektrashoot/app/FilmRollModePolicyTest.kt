package com.spektrashoot.app

import com.spektrashoot.app.library.FilmRollModePolicy
import com.spektrashoot.app.library.FilmRollPresetCatalogue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R9.1 / P0-01 — Film Roll ↔ Camera 模式的純政策測試。
 *
 * 回歸目標（實機回報）：`switchCaptureMode()` 沒有任何 UI 呼叫者，
 * `captureMode` 每次重開 App 重置 SingleShot，`createRoll` 容量寫死 36
 * 沒有 135/120 預設可選，而且 SingleShot 路徑 `recordPhotoToRoll()`
 * 會錯把單張照片加入作用中的底片卷。
 *
 * 把決策抽成純 Kotlin 政策，讓「重啟恢復 / 預設容量 / 模式隔離」
 * 能在 JVM 上被驗證，而不依賴 Android SharedPreferences 或 Compose。
 */
class FilmRollModePolicyTest {

    @Test
    fun `restore keeps FilmRoll mode when an active roll still exists`() {
        val r = FilmRollModePolicy.restore(
            rawMode = FilmRollModePolicy.MODE_ROLL,
            rawRollId = "roll_123",
            activeRollExists = true
        )
        assertEquals(FilmRollModePolicy.MODE_ROLL, r.mode)
        assertEquals("roll_123", r.activeRollId)
        assertFalse("有可拍攝卷時不應降回 SingleShot", r.fellBackToSingle)
    }

    @Test
    fun `restore falls back to SingleShot when FilmRoll mode has no active roll`() {
        val r = FilmRollModePolicy.restore(
            rawMode = FilmRollModePolicy.MODE_ROLL,
            rawRollId = "roll_gone",
            activeRollExists = false
        )
        assertEquals(FilmRollModePolicy.MODE_SINGLE, r.mode)
        assertTrue("卷已不存在時必須誠實降回 SingleShot", r.fellBackToSingle)
        assertNotNull("降級必須帶原因", r.reason)
    }

    @Test
    fun `restore defaults to SingleShot when nothing was persisted`() {
        val r = FilmRollModePolicy.restore(null, null, true)
        assertEquals(FilmRollModePolicy.MODE_SINGLE, r.mode)
        assertEquals(null, r.activeRollId)
        assertFalse(r.fellBackToSingle)
    }

    @Test
    fun `restore rejects an unknown mode string`() {
        val r = FilmRollModePolicy.restore("BogusMode", "roll_123", true)
        assertEquals(FilmRollModePolicy.MODE_SINGLE, r.mode)
        assertFalse(r.fellBackToSingle)
    }

    @Test
    fun `135 36 and 120 6x6 12 are both selectable with the correct capacities`() {
        val presets = FilmRollModePolicy.selectablePresets()
        val p135 = presets.firstOrNull { it.id == "135_36" }
        val p120 = presets.firstOrNull { it.id == "120_6x6_12" }
        assertNotNull("135 36 格必須可選", p135)
        assertNotNull("120 6×6 12 格必須可選", p120)
        assertEquals(36, p135!!.defaultCapacity)
        assertEquals(12, p120!!.defaultCapacity)
        assertEquals("6x6", p120.filmFormat)
    }

    @Test
    fun `resolvePreset falls back to 135 36 for an unknown id`() {
        val p = FilmRollModePolicy.resolvePreset("no_such_preset")
        assertEquals("135_36", p.id)
        assertEquals(36, p.defaultCapacity)
        assertEquals(FilmRollPresetCatalogue.all.first { it.id == "135_36" }, p)
    }

    @Test
    fun `resolvePreset honors an explicit 120 6x6 12 selection`() {
        val p = FilmRollModePolicy.resolvePreset("120_6x6_12")
        assertEquals("120_6x6_12", p.id)
        assertEquals(12, p.defaultCapacity)
    }

    @Test
    fun `SingleShot must never join the active roll`() {
        assertFalse(
            "單張模式不得把照片加入作用中底片卷",
            FilmRollModePolicy.shouldJoinRollOnCapture(FilmRollModePolicy.MODE_SINGLE)
        )
        assertTrue(
            "底片卷模式才把快門寫入 Frame",
            FilmRollModePolicy.shouldJoinRollOnCapture(FilmRollModePolicy.MODE_ROLL)
        )
    }

    @Test
    fun `canResume rejects completed archived error or zero remaining rolls`() {
        assertTrue(FilmRollModePolicy.canResume("NEW", 36))
        assertTrue(FilmRollModePolicy.canResume("EXPOSING", 5))
        assertFalse(FilmRollModePolicy.canResume("DEVELOPED", 12))
        assertFalse(FilmRollModePolicy.canResume("ARCHIVED", 12))
        assertFalse(FilmRollModePolicy.canResume("ERROR", 12))
        assertFalse("滿卷不可繼續拍攝", FilmRollModePolicy.canResume("EXPOSING", 0))
        assertFalse(FilmRollModePolicy.canResume(null, 36))
    }

    @Test
    fun `rollBanner shows name and honest remaining capacity`() {
        val b = FilmRollModePolicy.rollBanner("我的底片卷", capacity = 36, exposed = 3, remaining = 33)
        assertTrue("必須顯示卷名", b!!.contains("我的底片卷"))
        assertTrue("必須顯示剩餘格數", b.contains("33"))
        assertTrue("必須顯示總容量", b.contains("36"))
        assertEquals(null, FilmRollModePolicy.rollBanner(null, 36, 0, 36))
    }

    @Test
    fun `preference keys are stable and distinct`() {
        assertEquals("capture_mode", FilmRollModePolicy.PREF_CAPTURE_MODE)
        assertEquals("active_roll_id", FilmRollModePolicy.PREF_ACTIVE_ROLL_ID)
        assertTrue(FilmRollModePolicy.PREF_CAPTURE_MODE != FilmRollModePolicy.PREF_ACTIVE_ROLL_ID)
    }
}
