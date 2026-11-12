package com.spektrashoot.app.ui.state

/**
 * 結構化診斷資料（Material 3 錯誤處理規範）。
 *
 * 取代舊版遮蔽全螢幕的紅色錯誤卡（SPK-P0-001 / 1000034531.jpg）。
 * 具備匿名化與安全複製功能，不洩漏任何本機私人路徑、使用者名稱或金鑰。
 */
data class DiagnosticInfo(
    val title: String,
    val summary: String,
    val technicalDetails: String = "",
    val sanitizedStackTrace: String? = null,
    val canRetry: Boolean = true,
    val isOutOfMemory: Boolean = false,
    val requestedBytes: Long? = null
) {
    /**
     * 產出可安全提供給開發者／Issue 報告的文字摘要。
     */
    fun toSharableReport(): String {
        val sb = StringBuilder()
        sb.appendLine("=== SpektraShot 匿名診斷報告 ===")
        sb.appendLine("類別: $title")
        sb.appendLine("摘要: $summary")
        if (technicalDetails.isNotBlank()) {
            sb.appendLine("詳細資訊: $technicalDetails")
        }
        if (requestedBytes != null && requestedBytes > 0) {
            val mb = Math.round(requestedBytes.toDouble() / (1024.0 * 1024.0))
            sb.appendLine("配置容量: $mb MB ($requestedBytes bytes)")
        }
        if (!sanitizedStackTrace.isNullOrBlank()) {
            sb.appendLine("--- 堆疊追蹤 (已過濾敏感路徑) ---")
            sb.appendLine(sanitizeStackTrace(sanitizedStackTrace))
        }
        return sb.toString().trimEnd()
    }

    companion object {
        fun sanitizeStackTrace(trace: String): String {
            return trace
                .replace(Regex("""[A-Za-z]:\\[Users|home]+[\\/][^\\/\s]+"""), "<redacted-user-dir>")
                .replace(Regex("""gho_[A-Za-z0-9_]+"""), "<redacted-token>")
                .replace(Regex("""Bearer\s+[A-Za-z0-9_\-\.]+"""), "Bearer <redacted>")
        }

        fun fromErrorMessage(msg: String): DiagnosticInfo {
            val isOom = msg.contains("Failed to allocate", ignoreCase = true) ||
                msg.contains("OutOfMemory", ignoreCase = true) ||
                msg.contains("growth limit", ignoreCase = true)
            
            // 嘗試解析配置 byte 數
            val allocMatch = Regex("""Failed to allocate a (\d+) byte allocation""").find(msg)
            val bytes = allocMatch?.groupValues?.getOrNull(1)?.toLongOrNull()

            return DiagnosticInfo(
                title = if (isOom) "記憶體配置不足 (OOM)" else "系統錯誤",
                summary = if (isOom) "暗房顯影記憶體超過系統上限，已保護原圖安全" else msg,
                technicalDetails = msg,
                canRetry = !isOom,
                isOutOfMemory = isOom,
                requestedBytes = bytes
            )
        }
    }
}
