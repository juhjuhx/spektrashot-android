package com.spektrashoot.app.ui.filmbody

/**
 * PTC-FILM-MECHANISM-01 — 旁軸機身裝片／上弦／過片的**唯一狀態機**。
 *
 * 設計界線（不可越過）：
 * 1. 這裡只描述「使用者眼前那部相機的機械狀態」，不碰 CameraX、Room、JNI。
 *    真正的快門意圖與底片卷提交仍走既有 ViewModel 的單一所有者。
 * 2. 每個狀態邊緣只產生**一個** [Cue]，由呼叫端在狀態變化當下派送一次；
 *    不得在 Composable body 或每次重組時重播聲音／震動。
 * 3. 未提交的裝片動作（開背、入卷、拉片頭）不寫入持久化狀態。
 *    程序重啟後回到 [Bay.Closed]，不會產生空卷、不會遺失任何底片。
 * 4. 半按、快門釋放、寫入成功是三件不同的事：分別是 [Cue.HalfPress]、
 *    [Cue.Shutter]、[Cue.Confirm]。寫入失敗是 [Cue.Reject]，不是快門聲。
 *
 * 純 Kotlin（無 android import）以便 JVM 測試直接驗證事件序列。
 */

/** 背蓋／暗盒的機械位置。 */
enum class Bay {
    /** 背蓋合上並上鎖。 */
    Closed,

    /** 解扣、背蓋開啟，暗盒為空。 */
    Open,

    /** 暗盒已插入並落座（尚未拉片頭）。 */
    Seated,

    /** 片頭已拉過收片軸，可以合蓋。 */
    Threaded,
}

/** 一個可辨識的機械回饋事件。每個對應獨立的音色與觸感，不是同一個 Click。 */
enum class Cue {
    /** 退片／開背解扣：短促金屬勾簧。 */
    Unlock,

    /** 背蓋轉到定位：空腔較鬆的單拍。 */
    DoorOpen,

    /** 裝卷入槽：低沉落座、較重短擊。 */
    Seat,

    /** 片頭拉到收片軸：短紙擦與輕 tick。 */
    Thread,

    /** 合背：兩段卡榫，前輕後重。 */
    Latch,

    /** 半按：單輕段短行程，不是成片聲。 */
    HalfPress,

    /** 快門釋放：壓下＋回彈兩段簾幕。 */
    Shutter,

    /** 過片棘輪：跨齒時的單一低幅 tick。 */
    Tick,

    /** 撥桿回到止擋：一聲止擋。 */
    EndStop,

    /** 回捲摩擦：柔和連續，取消即停。 */
    Rewind,

    /** 回捲收尾。 */
    RewindStop,

    /** 動作不合法／寫入失敗：鈍阻，不是成功音。 */
    Reject,

    /** 寫入成功且格數已增：克制的確認音，與快門聲不同。 */
    Confirm,
}

/** 一次狀態轉移：新狀態 + 該邊緣要派送的 cue（可為 null）。 */
data class Step(val next: Bay, val cue: Cue? = null)

/** 裝片儀式 + 上弦狀態。全部為 UI 端暫態，不持久化。 */
data class FilmBodyState(
    val bay: Bay = Bay.Closed,
    /** 已插入暗盒對應的卷；null = 暗盒為空。 */
    val loadedRollId: String? = null,
    /** 已上弦（可拍）。 */
    val cocked: Boolean = false,
    /** 上一個機械動作造成的待處理錯誤訊息（例如「片頭未拉過」）。 */
    val hint: String? = null,
    /** 手動過片：拍完一格需要撥桿才進下一格。預設 SAFE AUTO（false），
     * 使用者明確選 Manual 才保留；程序恢復亦以 false 為 fallback，避免
     * 裝片後第一格卡住無法拍攝。 */
    val manualAdvance: Boolean = false,
    /** 快門按到底但尚未寫入完成。 */
    val exposing: Boolean = false,
    /** 機身型號：rf=旁軸（Graphite），hf=半格（Pentax-style 輕巧窄身）。 */
    val bodyVariant: String = "rf",
    /** 半格機身成對索引：frame 1+2=pair 1，3+4=pair 2，奇數最後格保持單獨 pair。 */
    val pairIndex: Int = 0,
)

/** 狀態機的純函式介面。所有不合法動作回傳原狀態 + [Cue.Reject]。 */
object FilmBodyMechanism {

    const val HINT_NEED_ROLL = "暗盒是空的：先選一卷再裝入"
    const val HINT_NOT_SEATED = "先插入暗盒"
    const val HINT_NOT_THREADED = "片頭還沒拉過收片軸"
    const val HINT_ALREADY_COCKED = "已上弦"
    const val HINT_NEED_WIND = "先撥桿過片"

    /** 解扣開背。 */
    fun unlock(s: FilmBodyState): Pair<FilmBodyState, Cue?> = when (s.bay) {
        Bay.Closed -> s.copy(bay = Bay.Open, cocked = false, loadedRollId = null, hint = null) to Cue.Unlock
        else -> s to null
    }

    /** 暗盒落座：必須先開背且指定卷。 */
    fun seat(s: FilmBodyState, rollId: String?): Pair<FilmBodyState, Cue?> = when {
        s.bay != Bay.Open -> s.copy(hint = HINT_NOT_SEATED) to Cue.Reject
        rollId.isNullOrBlank() -> s.copy(hint = HINT_NEED_ROLL) to Cue.Reject
        else -> s.copy(bay = Bay.Seated, loadedRollId = rollId, hint = null) to Cue.Seat
    }

    /** 拉片頭過收片軸。 */
    fun thread(s: FilmBodyState): Pair<FilmBodyState, Cue?> = when (s.bay) {
        Bay.Seated -> s.copy(bay = Bay.Threaded, hint = null) to Cue.Thread
        Bay.Open -> s.copy(hint = HINT_NOT_SEATED) to Cue.Reject
        Bay.Closed -> s.copy(hint = HINT_NOT_SEATED) to Cue.Reject
        Bay.Threaded -> s to null
    }

    /** 合背上鎖 → 上弦可拍。這是唯一允許把卷變成拍攝卷的邊緣。 */
    fun latch(s: FilmBodyState): Pair<FilmBodyState, Cue?> = when (s.bay) {
        Bay.Threaded -> s.copy(bay = Bay.Closed, cocked = true, hint = null) to Cue.Latch
        Bay.Seated -> s.copy(hint = HINT_NOT_THREADED) to Cue.Reject
        else -> s.copy(hint = HINT_NOT_THREADED) to Cue.Reject
    }

    /** 半途放棄：回到合蓋空機，不新增空卷、不動任何底片。 */
    fun abandon(s: FilmBodyState): Pair<FilmBodyState, Cue?> =
        if (s.bay == Bay.Closed) s to null
        else FilmBodyState(manualAdvance = s.manualAdvance) to Cue.EndStop

    /** 半按：鎖定測光。不改變快門是否可用。 */
    fun halfPress(s: FilmBodyState): Pair<FilmBodyState, Cue?> = when {
        s.bay != Bay.Closed -> s.copy(hint = HINT_NOT_THREADED) to Cue.Reject
        else -> s to Cue.HalfPress
    }

    /**
     * 快門按到底。回傳 [ready] = true 才可送出既有拍攝意圖；
     * busy／未上弦／未裝卷一律回 [Cue.Reject]，**不會**重送。
     *
     * 單拍模式（rollId == null）：不檢查剩餘格數，不檢查裝卷，
     * 快門可直接釋放。F01 P0：直出拍攝不必先裝卷或上弦。
     */
    fun pressShutter(s: FilmBodyState, busy: Boolean, remaining: Int, rollId: String? = s.loadedRollId): Pair<FilmBodyState, Cue?> = when {
        s.exposing -> s to null
        busy -> s to Cue.Reject
        s.bay != Bay.Closed && rollId != null ->
            s.copy(hint = HINT_NEED_ROLL) to Cue.Reject
        rollId == null && s.bay != Bay.Closed ->
            s.copy(hint = HINT_NEED_ROLL) to Cue.Reject
        rollId != null && !s.cocked ->
            s.copy(hint = HINT_NEED_WIND) to Cue.Reject
        rollId != null && remaining <= 0 ->
            s.copy(hint = "本卷已拍完：請回捲換卷") to Cue.Reject
        else -> s.copy(exposing = true, hint = null) to Cue.Shutter
    }

    /** 寫入成功：格數由既有管線增加；手動模式需撥桿才能再拍。
     *
     * 半格成對索引：frame 1+2=pair 1，3+4=pair 2，奇數最後格保持單獨 pair。
     * pairIndex = (exposedCount + 1) / 2（整除，向下）。
     */
    fun committed(s: FilmBodyState, bodyVariant: String = "rf", exposedCount: Int = 0, manualAdvance: Boolean = s.manualAdvance): Pair<FilmBodyState, Cue?> =
        s.copy(
            exposing = false,
            cocked = !manualAdvance,
            manualAdvance = manualAdvance,
            hint = null,
            bodyVariant = bodyVariant,
            pairIndex = if (bodyVariant == "hf") (exposedCount + 1) / 2 else 0,
        ) to Cue.Confirm

    /**
     * 寫入失敗：格數不增加（由既有管線負責），但**快門已確實釋放**，
     * 所以機械上必須重新撥桿。這裡不假裝「沒拍過」，也不自動補拍。
     */
    fun failed(s: FilmBodyState, message: String): Pair<FilmBodyState, Cue?> =
        s.copy(exposing = false, cocked = false, hint = message) to Cue.Reject

    /** 撥桿過片：手動模式解下一格。跨齒出 [Cue.Tick]，回到止擋出 [Cue.EndStop]。 */
    fun wind(s: FilmBodyState, remaining: Int): Pair<FilmBodyState, Cue?> = when {
        s.bay != Bay.Closed -> s to Cue.Reject
        s.cocked -> s.copy(hint = HINT_ALREADY_COCKED) to Cue.Reject
        remaining <= 0 -> s.copy(hint = "本卷已拍完") to Cue.Reject
        else -> s.copy(cocked = true, hint = null) to Cue.Tick
    }

    /** 撥桿回彈止擋（視覺回位）。 */
    fun windReturn(s: FilmBodyState): Pair<FilmBodyState, Cue?> =
        if (s.cocked) s to Cue.EndStop else s to null

    /** 回捲＝封卷，不是刪除。 */
    fun rewind(s: FilmBodyState): Pair<FilmBodyState, Cue?> = when {
        s.bay != Bay.Closed -> s to Cue.Reject
        else -> s.copy(cocked = false, hint = null) to Cue.Rewind
    }

    fun rewindStop(s: FilmBodyState): Pair<FilmBodyState, Cue?> = s to Cue.RewindStop

    /** 程序重啟後的安全還原：機械狀態全部歸零，已提交的卷由 ViewModel 還原。 */
    fun restore(): FilmBodyState = FilmBodyState()
}

/**
 * A1-CAPTURE-CONTROLS：拍攝終態純 reducer（唯一 terminal authority）。
 *
 * 一次快門只產生一個 terminal，且只在 durable 結果（成功）或明確失敗後
 * 發出一次。photoId 不匹配（晚到事件）一律忽略。UI 不得再用 live
 * rollMode / feedback enum 推進機械。
 */
object CaptureTerminalReducer {

    data class Terminal(
        val photoId: String,
        val isFilmRoll: Boolean,
        val reason: String?,
    )

    data class State(
        val pendingPhotoId: String? = null,
        val terminal: Terminal? = null,
    ) {
        val idle: Boolean get() = pendingPhotoId == null && terminal == null
    }

    /**
     * A1: 已有 pending 或尚有未消費 terminal 時一律拒絕登記，回 State 不變且
     * [accepted] = false。未消費的 terminal 不得被新登記覆蓋——它必須先被 UI
     * 消費，否則機械與 UI 會各自看到不同的拍攝結果。
     */
    fun register(state: State, photoId: String): Pair<State, Boolean> =
        if (state.pendingPhotoId != null || state.terminal != null) state to false
        else state.copy(pendingPhotoId = photoId) to true

    /**
     * 唯一 terminal 出口：photoId 必須等於 pending，匹配才清 pending 並發出
     * 一次 terminal；否則忽略（晚到事件不得覆蓋新的拍攝）。
     * 回 true 表示本次呼叫產生了新 terminal。
     */
    fun finish(state: State, photoId: String, isFilmRoll: Boolean, reason: String?): Pair<State, Boolean> {
        val pending = state.pendingPhotoId ?: return state to false
        if (pending != photoId) return state to false
        return state.copy(pendingPhotoId = null, terminal = Terminal(photoId, isFilmRoll, reason)) to true
    }

    /** UI 消費 terminal 一次；只有 photoId 相符才清掉並回 true。 */
    fun consume(state: State, photoId: String): Pair<State, Boolean> {
        val t = state.terminal ?: return state to false
        if (t.photoId != photoId) return state to false
        return state.copy(terminal = null) to true
    }
}

/**
 * A1: 快門 admission 與機械轉移的唯一順序。
 *
 * admission 必須先於任何機械狀態變更（exposing / cocked）決定；被拒絕時
 * 回傳原本的 [body] 與 [Cue.Reject]，機械維持原狀，不得留下無法回收的
 * exposing 狀態。
 */
object ShutterAdmission {
    data class Plan(
        val body: FilmBodyState,
        val cue: Cue?,
        val proceed: Boolean,
    )

    fun plan(
        body: FilmBodyState,
        shutterStep: Pair<FilmBodyState, Cue?>,
        admitted: Boolean,
    ): Plan = when {
        shutterStep.second != Cue.Shutter -> Plan(shutterStep.first, shutterStep.second, false)
        admitted -> Plan(shutterStep.first, shutterStep.second, true)
        else -> Plan(body, Cue.Reject, false)
    }
}

/** 刻度輪（EV／快門／ISO）的 detent：同刻度不重播，限頻。 */
object DetentPolicy {
    /** 每秒最多播放的刻度音數，避免快速掃刻度時的連續轟鳴。 */
    const val MAX_PER_SECOND = 12

    /** 只有真的跨過一格才發聲。 */
    fun shouldPlay(previousStop: Int, nextStop: Int): Boolean = previousStop != nextStop

    /** 依 detent 間距給節距：越靠邊界越鈍，避免連續音。 */
    fun pitchScale(stopFromCenter: Int): Float = when {
        stopFromCenter <= 0 -> 1f
        stopFromCenter >= 6 -> 0.72f
        else -> 1f - stopFromCenter * 0.045f
    }
}
