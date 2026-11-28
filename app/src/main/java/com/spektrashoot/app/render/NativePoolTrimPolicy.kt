package com.spektrashoot.app.render

/**
 * R9.8-C4-01 — 什麼時候把原生緩衝池還給系統。
 *
 * ## 為什麼需要一個政策，而不是直接呼叫 trim
 *
 * 原生端 `spk_trim_pool` 自己就保證「絕不釋放 refs > 0 的緩衝」——正在
 * 渲染中的 handle、或 `dispatch` 剛編碼完還握著的緩衝，都不會被動到。
 * 所以**安全**不是這個政策要解決的問題。
 *
 * 這個政策要回答的是**時機**：什麼情況下值得付一次走訪整個池子的成本，
 * 以及該留多少。
 *
 * 兩個極端都會出錯：
 *
 * - 每次匯出完都 trim(0)：下一次匯出要重新配置整個 scratch arena。桌機
 *   批次處理無所謂，但這是手機，而使用者通常是連拍。
 * - 從不 trim：`spk_engine_destroy` 那條路徑已經會清（見 `engine.cpp` 尾端
 *   「discrete backend must not retain a multi-GB scratch arena」），但那是
 *   關掉引擎的時候。App 在整個 session 期間只開一次引擎，所以「從不 trim」
 *   等於整個使用期間都握著那塊記憶體。
 *
 * ## 與既有機制的關係
 *
 * 這是 [MemoryBudgetController] 的**下游**動作，不是替代品。預算控制器在
 * 配置**之前**拒絕（admission，見 [ExportSessionPolicy]）；這裡是在配置
 * **之後**把用不到的還回去（reclaim）。前者防 OOM，後者防長期佔用。
 *
 * ## 為什麼是純 Kotlin
 *
 * 決策只依賴三個整數與一個壓力等級，不碰任何 Android 或 JNI 型別，所以
 * 可以在 JVM 測試裡逐條斷言。真正的 JNI 呼叫留在 `CameraManager` /
 * `RenderCoordinator` 那一側。
 */
object NativePoolTrimPolicy {

    /**
     * 壓力正常時保留的池子大小。
     *
     * 32MB 的由來：一幀 12MP 的四通道 uint16 是 96MB，但池子裡的多半是
     * 較小的中間緩衝（降採樣、LUT staging、tile 暫存）。留 32MB 讓下一次
     * 匯出不必從零開始配置，同時不會在 idle 時握著一整個 arena。
     *
     * 這個數字是**選擇**不是**量測**——沒有實機 profiling 資料可以說
     * 32MB 比 16MB 或 64MB 好。它是一個保守的中間值，任何時候都可以被
     * 實測推翻。
     */
    const val DEFAULT_KEEP_BYTES = 32L * 1024L * 1024L

    /** 記憶體壓力等級，對應原生端 `take_critical_pressure` 的兩種事件。 */
    enum class Pressure { NORMAL, WARN, CRITICAL }

    /**
     * 決策結果。
     *
     * [Skip] 不是「失敗」，是「現在不值得做」。把它與 [Trim] 分開，是為了
     * 讓呼叫端不會把「不需要」記成「做了」——那正是這個專案一路在修的
     * 那類謊言。
     */
    sealed class Decision {
        /** 現在不該 trim。`reason` 是給日誌與診斷用的機器可讀字串。 */
        data class Skip(val reason: String) : Decision()

        /** 呼叫 `trimPool(keepBytes)`。 */
        data class Trim(val keepBytes: Long, val reason: String) : Decision()
    }

    /**
     * @param pressure 目前的記憶體壓力。CRITICAL 來自原生的 critical 事件。
     * @param activeSessions 目前開啟的原生 session 數。
     * @param activeQueries 目前進行中的引擎查詢數（capabilities / memoryReport 等）。
     */
    fun decide(
        pressure: Pressure,
        activeSessions: Int,
        activeQueries: Int
    ): Decision {
        // 負數是呼叫端的 bug，不是「零」。夾成零讓決策仍然成立，
        // 而不是讓一個荒謬的輸入把整個判斷帶歪。
        val sessions = activeSessions.coerceAtLeast(0)
        val queries = activeQueries.coerceAtLeast(0)

        return when (pressure) {
            // 系統說快沒記憶體了。這不是「省一點」的時刻，是把能給的都給。
            // 原生端仍不會碰 refs > 0 的緩衝，所以這在渲染中也是安全的。
            Pressure.CRITICAL -> Decision.Trim(
                keepBytes = 0L,
                reason = "CRITICAL_PRESSURE"
            )

            // 警告等級：還回去，但留一份讓下一個工作階段不必從零開始。
            Pressure.WARN -> Decision.Trim(
                keepBytes = DEFAULT_KEEP_BYTES,
                reason = "WARN_PRESSURE"
            )

            // 壓力正常時，只有在真的沒有人在用引擎的情況下才值得動。
            //
            // 有 session 或查詢在跑的時候 trim 並不是不安全，而是**沒有意義**：
            // 池子裡那些緩衝正在被用，能釋放的本來就少，卻要付一次走訪
            // 整個池子的成本，還可能讓下一個配置重新長回來。
            Pressure.NORMAL -> when {
                sessions > 0 -> Decision.Skip("SESSION_ACTIVE")
                queries > 0 -> Decision.Skip("QUERY_IN_FLIGHT")
                else -> Decision.Trim(
                    keepBytes = DEFAULT_KEEP_BYTES,
                    reason = "IDLE_AFTER_USE"
                )
            }
        }
    }
}
