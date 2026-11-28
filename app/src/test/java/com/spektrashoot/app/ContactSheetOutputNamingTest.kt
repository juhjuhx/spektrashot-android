package com.spektrashoot.app

import com.spektrashoot.app.library.ContactSheetOutputNaming
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R97-C05 — Contact Sheet 輸出檔名必須確定性。
 *
 * 歷史缺陷：每頁檔名是 `sheet_${System.currentTimeMillis()}_p$pageIndex.jpg`。
 * 同一個頁面重試一次就多一個新檔，磁碟上留下一堆無法對應到頁碼的孤兒；
 * 「這頁是否已輸出」也無法由檔名判斷，只能靠資料庫，於是資料庫與磁碟
 * 一旦不同步就出現「狀態說已匯出、檔案其實不在」。
 */
class ContactSheetOutputNamingTest {

    @Test
    fun pageFileNameIsDeterministic() {
        val a = ContactSheetOutputNaming.pageFileName("roll-1", 1)
        val b = ContactSheetOutputNaming.pageFileName("roll-1", 1)
        assertEquals(a, b)
        assertEquals("sheet_roll-1_p1.jpg", a)
    }

    @Test
    fun differentPagesGetDifferentNames() {
        val p1 = ContactSheetOutputNaming.pageFileName("roll-1", 1)
        val p2 = ContactSheetOutputNaming.pageFileName("roll-1", 2)
        assertFalse(p1 == p2)
    }

    @Test
    fun differentRollsGetDifferentNames() {
        val a = ContactSheetOutputNaming.pageFileName("roll-A", 1)
        val b = ContactSheetOutputNaming.pageFileName("roll-B", 1)
        assertFalse(a == b)
    }

    @Test
    fun pageFileNameIsStableAcrossRetries() {
        // 重試必須落在同一個路徑，否則每次重試都多一個孤兒檔。
        val first = ContactSheetOutputNaming.pageFileName("roll-9", 3)
        val retried = ContactSheetOutputNaming.pageFileName("roll-9", 3)
        assertEquals(first, retried)
    }

    @Test
    fun pageFileNameSanitisesUnsafeRollId() {
        // rollId 可能含路徑分隔符或空白；檔名不得因此逃出輸出目錄。
        val name = ContactSheetOutputNaming.pageFileName("a/b c", 2)
        assertFalse(name.contains("/"))
        assertFalse(name.contains(" "))
        assertTrue(name.endsWith("_p2.jpg"))
    }

    @Test
    fun partialNameIsDistinctFromFinal() {
        val final = ContactSheetOutputNaming.pageFileName("roll-1", 1)
        val partial = ContactSheetOutputNaming.pagePartialFileName("roll-1", 1)
        assertFalse(final == partial)
        assertEquals("$final.partial", partial)
    }

    @Test
    fun pageNumberIsOneBasedInName() {
        // 檔名與 ContactSheetPageResult 的 pageIndex 對齊（1-based），
        // 避免「第 0 頁」這種對不上資料庫索引的命名。
        assertTrue(ContactSheetOutputNaming.pageFileName("r", 1).contains("_p1"))
        assertTrue(ContactSheetOutputNaming.pageFileName("r", 12).contains("_p12"))
    }
}
