package com.spektrashoot.app.library

import java.util.concurrent.atomic.AtomicLong

/**
 * F-21-03 — 拍攝與瀏覽計數分離（純 Kotlin，可 JVM 測）。
 *
 * 缺陷：`currentRoll`（Detail 畫面的卷）同時被拿來顯示拍攝卷剩餘格數，
 * `hasResumableRoll()` 又優先讀 `currentRoll`；瀏覽 B 卷會覆蓋 A 卷計數。
 * 非同步 `loadRollDetail` 的過期回呼會把舊卷內容蓋到新卷上。
 *
 * 修復：
 *  - [captureCounters] 只從 captureRollId 對應的 Roll 取資料；
 *  - [hasResumableRoll] 只看 captureRollId，忽略 Detail；
 *  - 每次 `requestDetail` 發一個單調 generation token，`acceptDetail` 只接受
 *    最新 generation，過期回呼一律丟棄（stale callback guard）。
 */
object CaptureBrowseStatePolicy {

    data class RollState(
        val rollId: String,
        val status: String,
        val exposed: Int,
        val remaining: Int
    )

    /** Detail 畫面目前正在顯示的卷（可為 null = 回到相機）。 */
    data class DetailState(val rollId: String?, val roll: RollState?)

    data class Counters(val exposed: Int, val remaining: Int)

    /** 拍攝卷計數：唯一來源是 captureRollId 對應的 Roll，不用 Detail。 */
    fun captureCounters(
        captureRollId: String?,
        detail: DetailState,
        rolls: Map<String, RollState>
    ): Counters {
        val id = captureRollId ?: return Counters(0, 0)
        val roll = rolls[id] ?: return Counters(0, 0)
        return Counters(roll.exposed, roll.remaining)
    }

    /** 只看拍攝卷；瀏覽中的 currentRoll 完全不影響。 */
    fun hasResumableRoll(
        captureRollId: String?,
        detail: DetailState,
        rolls: Map<String, RollState>
    ): Boolean {
        val id = captureRollId ?: return false
        val roll = rolls[id] ?: return false
        return FilmRollStatus.isActive(roll.status) && roll.remaining > 0
    }

    /** 每個 ViewModel 實例持有一個；避免 static 狀態跨實例污染。 */
    class Tracker {
        private val generation = AtomicLong(0)
        @Volatile private var currentDetailRollId: String? = null

        /** 發出一次非同步 detail 請求，回傳該請求的 generation token。 */
        fun requestDetail(rollId: String): Long {
            currentDetailRollId = rollId
            return generation.incrementAndGet()
        }

        /** 只有最新 generation 的回呼可以寫入 UI 狀態。 */
        fun acceptDetail(token: Long, rollId: String): Boolean {
            if (token != generation.get()) return false
            currentDetailRollId = rollId
            return true
        }

        fun closeDetail() {
            // 讓所有仍在路上的舊回呼失效。
            generation.incrementAndGet()
            currentDetailRollId = null
        }

        val currentDetailRollIdValue: String? get() = currentDetailRollId
    }
}
