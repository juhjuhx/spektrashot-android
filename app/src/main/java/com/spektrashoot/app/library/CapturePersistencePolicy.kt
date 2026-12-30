package com.spektrashoot.app.library

/**
 * T-02 / F-21-07 — 曝光資料持久化與提交的單一決策政策（純 Kotlin，可 JVM 測）。
 *
 * 不變式：**CAPTURED → DURABLE_ORIGINAL → ROOM_COMMIT / RECOVERABLE_PENDING**。
 * 任何 Frame Commit 拒絕（第一階段容量閘門、第二階段 canExpose、交易內容量
 * 競爭 Rejected、Roll 封存/移除、SQLite Constraint/Rollback、process death、
 * Pending metadata 寫入失敗）都不得默默留下只有 Cache 的原圖。
 *
 * 這個物件把「每個失敗點該做什麼」集中成一個決策表，讓 production 的
 * [FilmRollUseCase.captureWithoutDevelopment] 只需照 [Outcome] 執行，
 * 不會再出現「某道閘門直接 return、忘了持久化」的漏網之魚。
 */
object CapturePersistencePolicy {

    data class Context(
        val photoId: String,
        val rollId: String?,
        val recipeSnapshotJson: String,
        val recipeSignature: String,
        val capturedAtMs: Long
    )

    /** 拒絕可能發生的階段。 */
    enum class Stage {
        FIRST_CAPACITY_GATE,   // ViewModel/UseCase 交易前粗閘門
        SECOND_CAN_EXPOSE,     // UseCase repository.canExpose()
        ROOM_COMMIT_REJECTED,  // AtomicFrameCommitter 回 Rejected（容量競爭 / ABORT）
        ROOM_COMMIT_EXCEPTION  // SQLite Constraint / rollback / 其他例外
    }

    data class Outcome(
        val commit: Boolean = false,
        /** 是否還需要把 cache 原圖搬到持久區（若已 DURABLE_ORIGINAL 則否）。 */
        val needsDurableSave: Boolean,
        /** 是否需要建立可恢復的 Pending 記錄。 */
        val needsPendingRecord: Boolean = true,
        /** 是否直接沿用已持久的原圖（不無條件複製第二份）。 */
        val reuseExistingDurable: Boolean = false,
        /** 原圖是否（必須）被保留 — 不變式，任何失敗都不得刪除。 */
        val durableOriginalKept: Boolean = true,
        /** 持久化失敗時不得回報「原圖已安全保存」。 */
        val mayReportSavedWithoutDurable: Boolean = false,
        /** 不得自動轉投其他卷。 */
        val autoRedirectToOtherRoll: Boolean = false,
        /** 不得刪除未關聯原圖。 */
        val deleteUnassociatedOriginal: Boolean = false,
        val retryable: Boolean = true,
        val reason: String? = null,
        val photoId: String = "",
        val recoveryStatus: String = "RECOVERABLE_PENDING"
    )

    fun happyPathOrder(): List<String> =
        listOf("CAPTURED", "DURABLE_ORIGINAL", "ROOM_COMMIT")

    /** 成功 Commit 的 outcome。 */
    fun committed(photoId: String): Outcome = Outcome(
        commit = true, needsDurableSave = false, needsPendingRecord = false,
        photoId = photoId, recoveryStatus = "COMMITTED"
    )

    /** 任一階段的拒絕：一律要求可恢復 Pending，且視情況補做持久化。 */
    fun onReject(
        stage: Stage,
        reason: String,
        context: Context,
        durableOriginalAlready: Boolean
    ): Outcome = Outcome(
        commit = false,
        needsDurableSave = !durableOriginalAlready,
        needsPendingRecord = true,
        reuseExistingDurable = durableOriginalAlready,
        durableOriginalKept = true,
        mayReportSavedWithoutDurable = false,
        autoRedirectToOtherRoll = false,
        deleteUnassociatedOriginal = false,
        retryable = true,
        reason = reason,
        photoId = context.photoId,
        recoveryStatus = "RECOVERABLE_PENDING"
    )

    /** 持久化後、Room Commit 前 process death：直接以既有持久檔建立恢復記錄。 */
    fun onProcessDeath(context: Context, durableOriginalAlready: Boolean): Outcome = Outcome(
        commit = false,
        needsDurableSave = !durableOriginalAlready,
        needsPendingRecord = true,
        reuseExistingDurable = durableOriginalAlready,
        durableOriginalKept = true,
        mayReportSavedWithoutDurable = false,
        autoRedirectToOtherRoll = false,
        deleteUnassociatedOriginal = false,
        retryable = true,
        reason = "PROCESS_DEATH_BEFORE_ROOM_COMMIT",
        photoId = context.photoId
    )

    /** Pending metadata 寫入失敗：原圖仍持久，但不得謊報「已安全保存」，可重試。 */
    fun onMetadataFailure(context: Context, durableOriginalAlready: Boolean): Outcome = Outcome(
        commit = false,
        needsDurableSave = !durableOriginalAlready,
        needsPendingRecord = true,
        reuseExistingDurable = durableOriginalAlready,
        durableOriginalKept = true,
        mayReportSavedWithoutDurable = false,
        autoRedirectToOtherRoll = false,
        deleteUnassociatedOriginal = false,
        retryable = true,
        reason = "PENDING_METADATA_WRITE_FAILED",
        photoId = context.photoId
    )

    /** 持久化本身失敗：絕不回報已保存，也不 Commit。 */
    fun onDurableFailure(reason: String): Outcome = Outcome(
        commit = false,
        needsDurableSave = true,
        needsPendingRecord = false,
        durableOriginalKept = false,
        mayReportSavedWithoutDurable = false,
        retryable = true,
        reason = reason
    )

    /**
     * 交易內容量競爭：只剩一格、兩個快門同時提交 → 只有一筆 Commit 成功，
     * 其餘全部變成 RECOVERABLE_PENDING（不轉投 B、不刪除、各自不同 photoId）。
     */
    fun resolveConcurrentLastFrame(capacityRemaining: Int, contexts: List<Context>): List<Outcome> {
        var committed = 0
        return contexts.map { c ->
            if (committed < capacityRemaining) {
                committed++
                committed(c.photoId)
            } else {
                onReject(
                    Stage.ROOM_COMMIT_REJECTED,
                    "ROLL_FULL_OR_NOT_EXPOSABLE", c, durableOriginalAlready = true
                )
            }
        }
    }

    /**
     * C1-C：可靠的 JSON 字串編碼，支援跳脫反斜線、引號、換行、控制字元、Unicode 及異常檔名。
     */
    fun escapeJson(s: String?): String {
        if (s == null) return "null"
        val sb = StringBuilder("\"")
        for (c in s) {
            when (c) {
                '\\' -> sb.append("\\\\")
                '"' -> sb.append("\\\"")
                '\b' -> sb.append("\\b")
                '\u000c' -> sb.append("\\f")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> {
                    if (c.code in 0x00..0x1F) {
                        sb.append(String.format(java.util.Locale.US, "\\u%04x", c.code))
                    } else {
                        sb.append(c)
                    }
                }
            }
        }
        sb.append("\"")
        return sb.toString()
    }

    /**
     * Pending Metadata：至少含 Photo ID、原目標卷、配方快照識別、原圖路徑、
     * 檔案長度、失敗原因與恢復狀態；明確標記不得刪除。
     *
     * R5/B01 additive optional fields: one captureId/photoId pairs the durable
     * original (role=orig) with an optional durable native JPEG companion
     * (role=comp).  Each side records path + byte size + SHA-256 + role, and a
     * partial failure carries an explicit `partialReason`.  Defaults keep the
     * v1 JSON shape (old readers ignore unknown fields; new readers parse v1).
     */
    fun metadata(
        context: Context,
        originalPath: String,
        sizeBytes: Long,
        reason: String,
        recoveryStatus: String,
        kind: String = "RECOVERABLE_PENDING",
        originalSha256: String? = null,
        companionId: String? = null,
        companionPath: String? = null,
        companionSizeBytes: Long? = null,
        companionSha256: String? = null,
        partialReason: String? = null,
        phase: String? = null
    ): String {
        fun js(s: String?) = escapeJson(s)
        val sb = StringBuilder("{")
        sb.append("\"kind\":${js(kind)},")
        sb.append("\"photoId\":${js(context.photoId)},")
        sb.append("\"originalRollId\":${js(context.rollId)},")
        sb.append("\"recipeSignature\":${js(context.recipeSignature)},")
        sb.append("\"recipeSnapshotJson\":${js(context.recipeSnapshotJson)},")
        sb.append("\"originalPath\":${js(originalPath)},")
        sb.append("\"originalRole\":\"orig\",")
        sb.append("\"sizeBytes\":$sizeBytes,")
        if (originalSha256 != null) sb.append("\"originalSha256\":${js(originalSha256)},")
        if (companionPath != null) {
            sb.append("\"companionId\":${js(companionId ?: context.photoId)},")
            sb.append("\"companionPath\":${js(companionPath)},")
            sb.append("\"companionRole\":\"comp\",")
            if (companionSizeBytes != null) sb.append("\"companionSizeBytes\":$companionSizeBytes,")
            if (companionSha256 != null) sb.append("\"companionSha256\":${js(companionSha256)},")
        }
        if (partialReason != null) sb.append("\"partialReason\":${js(partialReason)},")
        if (phase != null) sb.append("\"phase\":${js(phase)},")
        sb.append("\"capturedAtMs\":${context.capturedAtMs},")
        sb.append("\"reason\":${js(reason)},")
        sb.append("\"recoveryStatus\":${js(recoveryStatus)},")
        sb.append("\"action\":\"MARK_ONLY_NO_DELETE\",")
        sb.append("\"claimable\":true,")
        sb.append("\"reassociateable\":true,")
        sb.append("\"exportable\":true,")
        sb.append("\"detectedAt\":${System.currentTimeMillis()}")
        sb.append("}")
        return sb.toString()
    }
}
