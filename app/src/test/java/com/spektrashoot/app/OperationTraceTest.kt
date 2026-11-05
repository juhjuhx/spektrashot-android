package com.spektrashoot.app

import com.spektrashoot.app.diagnostics.OperationTrace
import org.junit.Assert.*
import org.junit.Test

/**
 * R9.1 / DIAG-11 — 操作事件 ring buffer 的誠實性測試。
 *
 * 預設關閉；只存「事件類別 / 動作 / 結果 / 簡碼」，不存照片內容、
 * token、絕對路徑或 PII。滿了要誠實回報 droppedEntries，不能把截斷
 * 的追蹤當完整。
 */
class OperationTraceTest {

    @org.junit.Before fun reset() {
        OperationTrace.setEnabled(false)
        OperationTrace.clear()
    }

    @Test fun `disabled by default and add is a no-op`() {
        assertFalse(OperationTrace.enabled)
        assertFalse(OperationTrace.mark("camera", "bind", "success"))
        assertEquals(0, OperationTrace.size())
    }

    @Test fun `enabled buffer records and can be disabled again without clearing`() {
        OperationTrace.setEnabled(true)
        assertTrue(OperationTrace.mark("camera", "bind", "success"))
        assertEquals(1, OperationTrace.size())
        OperationTrace.setEnabled(false)
        assertFalse(OperationTrace.mark("camera", "focus", "success"))
        assertEquals(1, OperationTrace.size()) // 停用不清既有
    }

    @Test fun `ring keeps only newest and reports dropped entries`() {
        OperationTrace.setEnabled(true)
        repeat(140) { i -> OperationTrace.mark("camera", "frame_$i", "success") }
        assertEquals(128, OperationTrace.size())
        assertTrue(OperationTrace.droppedCount() >= 12)
        val j = OperationTrace.dumpJson()
        assertEquals(128, j.getInt("count"))
        assertTrue(j.getBoolean("traceTruncated"))
        val arr = j.getJSONArray("entries")
        assertTrue(arr.getString(0).contains("frame_12")) // 最舊被丟棄
        assertTrue(arr.getString(127).contains("frame_139"))
    }

    @Test fun `dumpJson marks not-truncated when under cap`() {
        OperationTrace.setEnabled(true)
        OperationTrace.mark("camera", "bind", "success")
        val j = OperationTrace.dumpJson()
        assertFalse(j.getBoolean("traceTruncated"))
        assertEquals(0, j.getInt("droppedEntries"))
        assertEquals(1, j.getInt("count"))
    }

    @Test fun `clear resets entries and dropped counter`() {
        OperationTrace.setEnabled(true)
        repeat(140) { OperationTrace.mark("camera", "bind", "success") }
        OperationTrace.clear()
        assertEquals(0, OperationTrace.size())
        assertEquals(0L, OperationTrace.droppedCount())
        assertEquals(0, OperationTrace.dumpJson().getInt("droppedEntries"))
    }

    @Test fun `detail code never leaks absolute paths`() {
        OperationTrace.setEnabled(true)
        OperationTrace.mark("storage", "save", "failure", "/data/user/0/com.spektrashoot/files/secret.jpg")
        val s = OperationTrace.dumpJson().getJSONArray("entries").getString(0)
        assertFalse(s.contains("/data/"))
        assertFalse(s.contains("secret.jpg"))
        assertTrue(s.contains("REDACTED"))
    }

    @Test fun `detail code never leaks token-like values`() {
        OperationTrace.setEnabled(true)
        // 合成佔位字串（非真實憑證）：含 gho_ 前綴但刻意摻入底線打斷連續英數，
        // 讓它觸發去識別化 regex，同時不會被任何密鑰掃描誤判為真 token。
        OperationTrace.mark("auth", "check", "failure", "gho_FAKE_FOR_REDACT_UNIT_TEST")
        val s = OperationTrace.dumpJson().getJSONArray("entries").getString(0)
        assertFalse(s.contains("gho_"))
        assertTrue(s.contains("REDACTED"))
    }

    @Test fun `blank event or result is rejected`() {
        OperationTrace.setEnabled(true)
        assertFalse(OperationTrace.mark("", "bind", "success"))
        assertFalse(OperationTrace.mark("camera", "", "success"))
        assertFalse(OperationTrace.mark("camera", "bind", ""))
        assertEquals(0, OperationTrace.size())
    }

    @Test fun `category and action length are bounded`() {
        OperationTrace.setEnabled(true)
        OperationTrace.mark("camera", "x".repeat(500), "success")
        val s = OperationTrace.dumpJson().getJSONArray("entries").getString(0)
        assertTrue(s.length < 200)
    }
}
