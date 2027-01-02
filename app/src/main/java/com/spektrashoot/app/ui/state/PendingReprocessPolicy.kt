package com.spektrashoot.app.ui.state

/**
 * R9.9-G0：匯出期間被取消的 80ms debounce reprocess 補排政策。
 *
 * 使用者拖動 slider 後立即匯出時，savePhotoToGallery 會先取消 pendingReprocess，
 * 避免它中途 detachActiveExport 殺掉已凍結的匯出 snapshot。匯出三條結尾路徑
 * （成片成功/失敗、原片）必須在結束後只補排一次，且僅限：
 * - 提交時確實有被延後的 pending reprocess；
 * - 照片、配方 digest、preview generation 仍與提交時相同（換圖/離頁/取消丟棄）；
 * - 目前沒有另一個更新鮮的 pending reprocess（不重複排程）。
 */
data class PendingReprocessTicket(
    val photoId: String,
    val recipeDigest: String,
    val previewGeneration: Int,
)

object PendingReprocessPolicy {
    const val DEBOUNCE_MS = 80L

    fun freeze(
        photoId: String,
        recipeDigest: String,
        previewGeneration: Int,
    ): PendingReprocessTicket = PendingReprocessTicket(
        photoId = photoId,
        recipeDigest = recipeDigest,
        previewGeneration = previewGeneration,
    )

    fun shouldReschedule(
        hadPendingAtSubmit: Boolean,
        ticket: PendingReprocessTicket,
        currentPhotoId: String?,
        currentRecipeDigest: String,
        currentPreviewGeneration: Int,
        alreadyScheduled: Boolean,
        cancelled: Boolean = false,
    ): Boolean {
        if (!hadPendingAtSubmit || alreadyScheduled || cancelled) return false
        if (currentPhotoId == null || currentPhotoId != ticket.photoId) return false
        if (currentRecipeDigest != ticket.recipeDigest) return false
        if (currentPreviewGeneration != ticket.previewGeneration) return false
        return true
    }
}

/**
 * 可控時鐘的 80ms debounce 控制器（純 Kotlin，JVM 可測 slider→立即匯出→取消/換圖）。
 * 正式 ViewModel 以 Handler 包裝 schedule/cancel；測試以 fake clock 推進時間。
 */
class PendingReprocessController(
    private val clockMs: () -> Long,
    private val schedule: (Runnable, Long) -> Unit,
    private val cancel: (Runnable) -> Unit,
    private val task: () -> Unit,
    private val debounceMs: Long = PendingReprocessPolicy.DEBOUNCE_MS,
) {
    private var pending: Runnable? = null
    private var scheduledAtMs: Long? = null
    private var ticket: PendingReprocessTicket? = null

    fun hasPending(): Boolean = pending != null

    /** 最新一次 pending 的預定觸發時間（測試可檢查沿用 80ms 機制）。 */
    fun dueAtMs(): Long? = scheduledAtMs?.plus(debounceMs)

    fun schedule(ticket: PendingReprocessTicket) {
        pending?.let(cancel)
        this.ticket = ticket
        scheduledAtMs = clockMs()
        val runnable = Runnable {
            pending = null
            scheduledAtMs = null
            this.ticket = null
            task()
        }
        pending = runnable
        schedule.invoke(runnable, debounceMs)
    }

    /** 匯出提交瞬間取消 debounce，回傳提交時是否有 pending 與其凍結 ticket。 */
    fun suspendForExport(): Pair<Boolean, PendingReprocessTicket?> {
        val hadPending = pending != null
        val frozen = if (hadPending) ticket else null
        pending?.let(cancel)
        pending = null
        scheduledAtMs = null
        ticket = null
        return hadPending to frozen
    }

    /** 匯出結束（成功/失敗/原片）只補排一次。 */
    fun resumeAfterExport(
        hadPendingAtSubmit: Boolean,
        ticket: PendingReprocessTicket?,
        currentPhotoId: String?,
        currentRecipeDigest: String,
        currentPreviewGeneration: Int,
        cancelled: Boolean = false,
    ): Boolean {
        if (ticket == null) return false
        if (!PendingReprocessPolicy.shouldReschedule(
                hadPendingAtSubmit = hadPendingAtSubmit,
                ticket = ticket,
                currentPhotoId = currentPhotoId,
                currentRecipeDigest = currentRecipeDigest,
                currentPreviewGeneration = currentPreviewGeneration,
                alreadyScheduled = pending != null,
                cancelled = cancelled,
            )
        ) return false
        schedule(ticket)
        return true
    }

    fun cancelPending() {
        pending?.let(cancel)
        pending = null
        scheduledAtMs = null
        ticket = null
    }
}
