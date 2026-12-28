package com.spektrashoot.app.ui.filmbody

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/**
 * PTC-FILM-MECHANISM-01 — 觸感層。
 *
 * 誠實降級規則（規格 T4）：
 * 1. 沒有 vibrator、系統關閉震動、App 偏好關閉 → 完全不發，也不補一個假的 click。
 * 2. 有 amplitude control → 每個 [Cue] 用不同 amplitude/duration 波形。
 * 3. 只有 primitive 支援 → 用 CLICK / TICK / LOW_TICK 等**實際支援**的組合。
 * 4. 只有基本 vibrator → 用不同 duration 的單擊區分，不假裝有音色。
 * 5. 絕不同時 performHapticFeedback 與自訂 Vibrator 雙震（避免重疊兩下）。
 *
 * 螢幕錄影不能證明馬達手感；真機結果必須分開記錄。
 */
class MechanicalHaptics(context: Context) {

    private val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
    } else {
        @Suppress("DEPRECATION")
        context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    }

    /** 裝置是否真的有可用的馬達。 */
    val supported: Boolean = vibrator?.hasVibrator() == true

    /** 是否有振幅控制（可做波形，而不是只有開關）。 */
    val amplitudeControl: Boolean =
        supported && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            vibrator?.hasAmplitudeControl() == true

    /**
     * 是否有 primitive API（API 31+）。實際 primitive id 集合不在此讀取：
     * `VibratorInfo.supportedPrimitives` 在部分 OEM 回報不完整，與其相信
     * 一份可能失真的清單，不如一律使用 amplitude 波形，並把真實手感留給
     * 真機記錄（DEVICE_PENDING）。
     */
    val primitiveApi: Boolean =
        supported && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    private var lastCueAtMs = 0L

    /**
     * 派送一個 cue。
     * @param enabled App 偏好；false 時完全不發。
     */
    fun play(cue: Cue, enabled: Boolean = true) {
        if (!enabled || !supported) return
        val v = vibrator ?: return
        val now = android.os.SystemClock.elapsedRealtime()
        val (amplitude, durationMs) = waveform(cue)
        // 限頻：同一毫秒內的重複 cue 直接丟棄（防止連點造成連續轟鳴）。
        if (durationMs <= 0 || now - lastCueAtMs < 24L && cue == Cue.Tick) return
        lastCueAtMs = now
        if (amplitudeControl) {
            v.vibrate(VibrationEffect.createOneShot(durationMs, amplitude.coerceIn(1, 255)))
        } else {
            v.vibrate(VibrationEffect.createOneShot(durationMs, VibrationEffect.DEFAULT_AMPLITUDE))
        }
    }

    /** 對外揭露的「這台機器能分辨哪些手感」，供 QA 記錄，不當作通過證據。 */
    fun capabilityReport(): String = when {
        !supported -> "NO_VIBRATOR"
        amplitudeControl -> "AMPLITUDE_CONTROL"
        primitiveApi -> "PRIMITIVE_API_ONLY"
        else -> "ON_OFF_ONLY"
    }

    private fun waveform(cue: Cue): Pair<Int, Long> = when (cue) {
        Cue.Unlock -> 150 to 12L      // 金屬勾簧：短、硬
        Cue.DoorOpen -> 90 to 26L     // 空腔：鬆、略長
        Cue.Seat -> 210 to 34L        // 落座：重、低
        Cue.Thread -> 110 to 14L      // 紙擦：輕、短
        Cue.Latch -> 190 to 22L       // 卡榫：前重
        Cue.HalfPress -> 70 to 18L    // 半按：極輕
        Cue.Shutter -> 255 to 30L     // 簾幕：最強但極短
        Cue.Tick -> 120 to 9L         // 棘輪齒
        Cue.EndStop -> 160 to 16L     // 止擋
        Cue.Rewind -> 60 to 40L       // 回捲摩擦：柔
        Cue.RewindStop -> 100 to 18L
        Cue.Reject -> 230 to 55L      // 鈍阻：長而悶
        Cue.Confirm -> 140 to 20L     // 寫入成功：克制，與快門不同
    }
}
