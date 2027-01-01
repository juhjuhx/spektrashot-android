package com.spektrashoot.app.ui.state

import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * R11 C：相簿匯入操作的單一 generation gate。
 *
 * 匯入是非同步 IO（複製、持久化、解碼、寫 Room、渲染預覽）。使用者在 IO
 * 期間重拍、離開暗房、開始新匯入或拍新照片時，舊操作必須整體失效：
 *  - 舊操作不能在失效後取得新的 darkroom preview token；
 *  - 舊操作的成功／失敗回呼不能改 busy、resultPhoto、resultRoute 或畫面；
 *  - 新操作永遠取代舊操作（每個 operation id 只允許最新的那一個）。
 *
 * 所有會改動 active operation 與 [DarkroomPreviewTracker] 的組合動作都在
 * 同一個 monitor 內完成，避免「檢查 active → 取得 token」之間被 invalidation
 * 插入而讓舊操作重新拿到有效 token。
 */
class GalleryImportOperationGate {

    data class Active(val id: Long, val sourceKey: String? = null)

    private val sequence = AtomicLong(0L)
    private val active = AtomicReference<Active?>(null)

    /** 開始一個新匯入操作，同時讓舊 preview callback 全部過期。 */
    @Synchronized
    fun begin(tracker: DarkroomPreviewTracker): Long {
        val id = sequence.incrementAndGet()
        active.set(Active(id))
        tracker.clear()
        return id
    }

    @Synchronized
    fun bindSource(id: Long, sourceKey: String): Boolean {
        val current = active.get() ?: return false
        if (current.id != id) return false
        active.set(Active(id, sourceKey))
        return true
    }

    /** 操作失效（重拍／離開暗房／新拍攝／開啟其他照片／ViewModel 清除）。 */
    @Synchronized
    fun invalidate() {
        active.set(null)
    }

    @Synchronized
    fun invalidateAndClear(tracker: DarkroomPreviewTracker) {
        active.set(null)
        tracker.clear()
    }

    /**
     * 綁定來源並取得 preview token；只有仍是最新操作時才成功。
     * 若期間已被 retake／新匯入失效，回傳 null，呼叫端不得再排渲染或寫 UI。
     */
    @Synchronized
    fun bindAndRequestPreview(
        id: Long,
        sourceKey: String,
        tracker: DarkroomPreviewTracker
    ): DarkroomPreviewTracker.Token? {
        val current = active.get() ?: return null
        if (current.id != id) return null
        active.set(Active(id, sourceKey))
        return tracker.request(sourceKey)
    }

    /** 套用成功／失敗回呼前同時核對匯入 operation 與 darkroom preview token。 */
    @Synchronized
    fun acceptPreviewCallback(
        id: Long,
        sourceKey: String,
        tracker: DarkroomPreviewTracker,
        token: DarkroomPreviewTracker.Token
    ): Boolean {
        val current = active.get() ?: return false
        if (current.id != id) return false
        if (current.sourceKey != sourceKey) return false
        return tracker.accept(token, sourceKey)
    }

    fun isActive(id: Long): Boolean {
        val current = active.get() ?: return false
        return current.id == id
    }

    fun matches(id: Long, sourceKey: String): Boolean {
        val current = active.get() ?: return false
        return current.id == id && current.sourceKey == sourceKey
    }

    fun activeSourceKey(id: Long): String? {
        val current = active.get() ?: return null
        return if (current.id == id) current.sourceKey else null
    }

    /**
     * 僅在 [id] 仍為最新操作時執行 [block]。回傳 block 是否被執行，
     * 讓 UI 回呼（main thread）能明確知道舊操作已被丟棄。
     */
    @Synchronized
    fun runIfActive(id: Long, block: () -> Unit): Boolean {
        val current = active.get() ?: return false
        if (current.id != id) return false
        block()
        return true
    }
}
