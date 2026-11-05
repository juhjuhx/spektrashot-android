package com.spektrashoot.app.diagnostics

import org.json.JSONArray
import org.json.JSONObject
import java.util.ArrayDeque
import java.util.concurrent.atomic.AtomicLong

/**
 * R9.1 / DIAG-11 — 本機操作事件 ring buffer（opt-in、容量有界、無 PII）。
 *
 * 為什麼獨立於 PerfTraceBuffer：效能追蹤記的是 render timings；這裡記的是
 * 「使用者可操作的相機功能」的事件链（鏡頭綁定 / 對焦 / 曝光 / 快門 /
 * 原圖持久化 / 卷建立 / Frame 預留與提交 / 顯影 / 匯出）。兩者都 opt-in，
 * 但用途不同，故分開導出。
 *
 * 隱私不變式：只接受「簡碼」，[sanitize] 會把任何絕對路徑、token-like
 * 字串、過長文字轉成 REDACTED。預設 NO photo content / token / private path /
 * PII 進報告。預設關閉，[setEnabled] 是唯一入口。
 */
object OperationTrace {

    const val MAX_ENTRIES = 128
    private const val REDACTED = "REDACTED"
    private const val MAX_FIELD = 48

    private val lock = Any()
    private val events = ArrayDeque<String>(MAX_ENTRIES)
    private val dropped = AtomicLong(0L)

    @Volatile private var isEnabled = false
    val enabled: Boolean get() = isEnabled

    fun setEnabled(value: Boolean) { isEnabled = value }

    /**
     * 記錄一筆事件。回傳是否真的寫入（停用/非法欄位 → false，零配置成本）。
     * [detail] 會被 [sanitize] 去識別化。
     */
    fun mark(category: String, action: String, result: String, detail: String = ""): Boolean {
        if (!isEnabled) return false
        if (category.isBlank() || action.isBlank() || result.isBlank()) return false
        val entry = JSONObject().apply {
            put("t", System.currentTimeMillis())
            put("c", category.take(MAX_FIELD))
            put("a", action.take(MAX_FIELD))
            put("r", result.take(MAX_FIELD))
            put("d", sanitize(detail))
        }.toString()
        synchronized(lock) {
            if (events.size >= MAX_ENTRIES) {
                events.removeFirst()
                dropped.incrementAndGet()
            }
            events.addLast(entry)
        }
        return true
    }

    /**
     * 去識別化：絕對路徑（/ 或 \ 開頭或含磁碟機代號）、token-like 值、
     * 過長文字一律 REDACTED。只保留簡碼 / 數字 / 狀態字串。
     */
    fun sanitize(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        val s = raw.trim()
        val looksPrivate = s.contains("/") || s.contains("\\") ||
            s.contains(":") || s.length > MAX_FIELD ||
            Regex("(gho_|ghp_|github_pat_|Bearer |password|token=|secret)", RegexOption.IGNORE_CASE)
                .containsMatchIn(s)
        return if (looksPrivate) REDACTED else s.take(MAX_FIELD)
    }

    fun size(): Int = synchronized(lock) { events.size }
    fun droppedCount(): Long = dropped.get()
    fun entries(): List<String> = synchronized(lock) { events.toList() }

    fun dumpJson(): JSONObject = synchronized(lock) {
        JSONObject().apply {
            put("enabled", isEnabled)
            put("count", events.size)
            put("maxEntries", MAX_ENTRIES)
            put("droppedEntries", dropped.get())
            put("traceTruncated", dropped.get() > 0L)
            put("privacy", "NO photo content / token / absolute path / PII; short codes only")
            put("entries", JSONArray(events.toList()))
        }
    }

    fun clear() {
        synchronized(lock) { events.clear() }
        dropped.set(0L)
    }
}
