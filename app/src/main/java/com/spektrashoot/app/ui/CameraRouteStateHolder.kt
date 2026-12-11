package com.spektrashoot.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import com.spektrashoot.app.camera.CameraCallbackHost
import com.spektrashoot.app.camera.CaptureQueuePolicy

/**
 * R9.9-A — 路線層相機狀態持有者（Compose 轉接層）。
 *
 * 這裡只做三件事：把 Compose 的訂閱生命週期接到 [CameraRouteController]、
 * 把 `cameraRevision` 變成可觀察狀態、以及把 revision 交回呼叫端。
 * 所有決策都在 controller 裡（純 Kotlin、可 JVM 測試）。
 *
 * ## B01：revision 必須真的交出去
 *
 * 上一版把 `cameraRevision` 留在 holder 內部自己讀，於是 [CameraScreen] 仍在
 * 讀 `cameraManager.catalog` / `activeLens` / `qualityDecision` 這些 **非
 * observable 的 plain var**，卻沒有任何東西通知它重組 —— 鏡頭切換、品質模式、
 * 對焦狀態的變化不會更新畫面（手動狀態沒變時尤其明顯）。
 *
 * 現在 revision 由 holder 回傳，呼叫端再往下傳給真正消費相機狀態的地方，
 * 訂閱關係因此是顯式的、不會被 Compose 的 skippability 剪掉。
 *
 * @return 目前相機修訂號；每次 `CameraState` 變更 +1。
 */
@Composable
fun CameraRouteStateHolder(
    viewModel: SpektraShotViewModel,
    host: CameraCallbackHost,
    lifecycleOwner: LifecycleOwner?,
    onCaptureFeedbackChanged: (CaptureQueuePolicy.Feedback) -> Unit
): Int {
    var revision by remember { mutableIntStateOf(0) }

    // controller 需要讀寫 ViewModel 的狀態；用 lambda 取得「當下值」而不是
    // 在建立時快照，避免 controller 拿著過期的 manualState。
    val controller = remember(host) {
        CameraRouteController(
            host = host,
            latestCapture = { viewModel.latestManualCapture },
            clearLatestCapture = { id ->
                if (viewModel.latestManualCapture?.captureId == id) {
                    viewModel.latestManualCapture = null
                }
            },
            manualState = { viewModel.manualState },
            setManualState = { viewModel.manualState = it },
            onCaptureFeedback = onCaptureFeedbackChanged,
            onRevision = { revision = it }
        )
    }

    // 1. 回呼安裝／還原。離開 Compose 時還原成「先前那個」，不是 null。
    DisposableEffect(controller) {
        controller.install()
        onDispose { controller.restore() }
    }

    // 2. 生命週期：ON_STOP 失效手動世代；ON_START 重新探測能力。
    //
    // 用 ON_STOP 而不是 ON_PAUSE —— CameraX 在 STOP 才真正拆 session，
    // ON_PAUSE 後回來的畫面常常還是同一個 session，提前作廢只會讓使用者
    // 每次下拉通知欄就丟掉確認值。
    DisposableEffect(controller, lifecycleOwner) {
        if (lifecycleOwner == null) return@DisposableEffect onDispose { }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> controller.onLifecycleStop()
                Lifecycle.Event.ON_START -> controller.onLifecycleStart()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // 3. 鏡頭／綁定變更後重新探測手動能力。
    // revision 0 是初始狀態，能力由 ON_START 探測，不重複送。
    LaunchedEffect(controller, revision) {
        if (revision > 0) controller.onCameraChanged()
    }

    return revision
}
