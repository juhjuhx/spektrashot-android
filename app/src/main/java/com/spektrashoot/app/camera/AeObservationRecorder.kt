package com.spektrashoot.app.camera

import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult

/**
 * R9.8-C3-04 (V13) — 記住最近一次「可信的」自動曝光結果。
 *
 * ## 為什麼需要這個
 *
 * 切到手動模式時的起始值應該是「這台相機在當前光線下算出來的答案」，
 * 而不是硬體下限。答案就在自動曝光裡：相機已經幫我們測好了 ISO 與快門，
 * 只是從來沒有人把它記下來。
 *
 * ## 什麼算「可信」
 *
 * 只收 `CONTROL_AE_STATE == CONVERGED` 的結果。
 *
 * 自動曝光在收斂前會一路調整：剛開預覽時可能是 ISO 3200 / 1/15，
 * 兩百毫秒後變成 ISO 400 / 1/60。把中間值當成「這台相機的答案」，
 * 使用者一切到手動就會拿到一張過曝兩格的照片，而且完全不知道為什麼。
 * 收斂後的值才是相機自己認可的曝光。
 *
 * ## 為什麼不放進 CameraManager
 *
 * 這個類別不碰相機生命週期、不發請求、不持有 Session —— 它只是接住
 * 每一幀的 `TotalCaptureResult` 並記下最新的一組數值。把它獨立出來，
 * JVM 測試就能餵假的 `CaptureResult` 進去驗證收斂過濾是否正確，
 * 不必開相機。
 */
class AeObservationRecorder {

  @Volatile
  private var latest: ManualStartValuePolicy.AeObservation? = null

  @Volatile
  private var latestConverged: ManualStartValuePolicy.AeObservation? = null

  /** 最近一次收到的觀測值（不論是否收斂），供診斷用。 */
  fun lastSeen(): ManualStartValuePolicy.AeObservation? = latest

  /**
   * 最近一次**收斂後**的觀測值。
   *
   * 這是切換到手動模式時應該採用的起點。沒有可信值時回 null，
   * 呼叫端必須退回 [ManualStartValuePolicy] 的 DEFAULT，而不是自己猜。
   */
  fun trusted(): ManualStartValuePolicy.AeObservation? = latestConverged

  /** 清掉記錄。換鏡頭、重新綁定時呼叫 —— 舊鏡頭的曝光不代表新鏡頭。 */
  fun reset() {
    latest = null
    latestConverged = null
  }

  /**
   * 接住一幀結果。
   *
   * 只有收斂後的值會被記成 trusted。ISO 或曝光時間缺一不可 ——
   * 部分 HAL 不回報 `SENSOR_SENSITIVITY`，那種情況下我們什麼都不知道，
   * 不該拿半組數字去湊一組起始值。
   */
  fun onCaptureResult(result: CaptureResult?) {
    if (result == null) return
    val iso = result.get(CaptureResult.SENSOR_SENSITIVITY)
    val exposureNs = result.get(CaptureResult.SENSOR_EXPOSURE_TIME)
    if (iso == null || exposureNs == null || iso <= 0 || exposureNs <= 0L) return

    val observation = ManualStartValuePolicy.AeObservation(iso = iso, exposureTimeNs = exposureNs)
    latest = observation

    val aeState = result.get(CaptureResult.CONTROL_AE_STATE)
    if (aeState == CaptureResult.CONTROL_AE_STATE_CONVERGED) {
      latestConverged = observation
    }
  }

  /**
   * 給 Preview 用的 CaptureCallback。
   *
   * 用 `onCaptureCompleted` 而不是 `onCaptureProgressed`：進度回呼可能
   * 只帶部分欄位，而且一幀會呼叫很多次 —— 記一個「正在調整中」的值
   * 比不記還糟。
   */
  fun previewCallback(): CameraCaptureSession.CaptureCallback =
    object : CameraCaptureSession.CaptureCallback() {
      override fun onCaptureCompleted(
        session: CameraCaptureSession,
        request: CaptureRequest,
        result: TotalCaptureResult
      ) {
        onCaptureResult(result)
      }
    }
}
