package com.spektrashoot.app.ui.filmbody

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.SoundPool
import com.spektrashoot.app.R

/**
 * PTC-FILM-MECHANISM-01 — 音效層。
 *
 * 規則（規格 T4）：
 * 1. SoundPool 預載全部 14 個原創 OGG（見 design/filmbody/audio/make_audio.py）。
 * 2. 使用 USAGE_ASSISTANCE_SONIFICATION，跟隨系統「觸控音效／靜音」。
 * 3. 使用者關閉聲音、系統靜音、或資源載入失敗 → 靜默，**不阻擋拍攝**。
 * 4. 刻度音限頻：同一 detent 不重播；快速掃刻度最多 [DetentPolicy.MAX_PER_SECOND] 次。
 * 5. 離開頁面／進入背景釋放 SoundPool（[release]），不常駐。
 */
class MechanicalSounds(context: Context) {

    private val app = context.applicationContext

    private val pool: SoundPool? = try {
        SoundPool.Builder()
            .setMaxStreams(3)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            .build()
    } catch (t: Throwable) {
        null
    }

    /** 是否成功載入任何樣本。false 時全部操作靜默，功能不變。 */
    var loaded: Boolean = false
        private set

    private val ids = HashMap<Cue, Int>()
    private var lastDetentStop: Int? = null
    private var detentWindowStart = 0L
    private var detentCount = 0

    init {
        load()
    }

    private fun load() {
        val p = pool ?: return
        val map = listOf(
            Cue.Unlock to R.raw.fb_unlock,
            Cue.DoorOpen to R.raw.fb_door_open,
            Cue.Seat to R.raw.fb_seat,
            Cue.Thread to R.raw.fb_thread,
            Cue.Latch to R.raw.fb_latch,
            Cue.HalfPress to R.raw.fb_half_press,
            Cue.Shutter to R.raw.fb_shutter,
            Cue.Tick to R.raw.fb_tick,
            Cue.EndStop to R.raw.fb_end_stop,
            Cue.Rewind to R.raw.fb_rewind,
            Cue.RewindStop to R.raw.fb_rewind_stop,
            Cue.Reject to R.raw.fb_reject,
            Cue.Confirm to R.raw.fb_confirm,
        )
        var ok = 0
        for ((cue, res) in map) {
            val id = runCatching { p.load(app, res, 1) }.getOrNull() ?: continue
            if (id != 0) { ids[cue] = id; ok++ }
        }
        // fb_detent 只在刻度輪使用，單獨載入以便限頻邏輯隔離。
        runCatching { p.load(app, R.raw.fb_detent, 1) }.getOrNull()?.let { if (it != 0) detentId = it }
        loaded = ok > 0
    }

    private var detentId = 0

    /** 派送一個 cue。enabled=false 時完全靜默。 */
    fun play(cue: Cue, enabled: Boolean = true, pitch: Float = 1f) {
        if (!enabled || !loaded) return
        val p = pool ?: return
        val id = ids[cue] ?: return
        runCatching {
            val stream = p.play(id, volumeFor(cue), volumeFor(cue), 0, 0, pitch.coerceIn(0.5f, 2f))
            if (stream == 0) { /* 超過 maxStreams：丟棄，不排隊 */ }
        }
    }

    /**
     * 刻度輪：只有真的跨格才發聲，且每秒上限 [DetentPolicy.MAX_PER_SECOND]。
     * 回傳是否真的播放（供測試斷言）。
     */
    fun detent(previousStop: Int?, nextStop: Int, enabled: Boolean = true): Boolean {
        if (!enabled || !loaded || detentId == 0) return false
        if (previousStop != null && !DetentPolicy.shouldPlay(previousStop, nextStop)) return false
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - detentWindowStart > 1000L) { detentWindowStart = now; detentCount = 0 }
        if (detentCount >= DetentPolicy.MAX_PER_SECOND) return false
        detentCount++
        lastDetentStop = nextStop
        val p = pool ?: return false
        val pitch = DetentPolicy.pitchScale(kotlin.math.abs(nextStop))
        runCatching { p.play(detentId, 0.55f, 0.55f, 0, 0, pitch) }
        return true
    }

    /** 系統是否允許觸控／介面音效（讀取實際 AudioManager，不假設）。 */
    fun systemAllows(manager: AudioManager?): Boolean {
        val m = manager ?: return true
        return runCatching {
            m.getStreamVolume(AudioManager.STREAM_SYSTEM) > 0
        }.getOrDefault(true)
    }

    private fun volumeFor(cue: Cue): Float = when (cue) {
        Cue.Shutter -> 0.85f
        Cue.Seat, Cue.Latch, Cue.Reject -> 0.7f
        Cue.Tick -> 0.5f
        Cue.HalfPress, Cue.Thread -> 0.45f
        else -> 0.6f
    }

    /** 離頁／進背景釋放全部資源。 */
    fun release() {
        ids.clear()
        loaded = false
        runCatching { pool?.release() }
    }
}
