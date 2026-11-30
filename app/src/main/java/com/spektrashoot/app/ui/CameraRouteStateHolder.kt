package com.spektrashoot.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.compose.ui.platform.LocalContext
import com.spektrashoot.app.camera.CameraManager
import com.spektrashoot.app.camera.CameraState
import com.spektrashoot.app.camera.CaptureQueuePolicy
import com.spektrashoot.app.camera.CaptureResultIdentity
import com.spektrashoot.app.ui.state.applyManualOutcome
import com.spektrashoot.app.ui.state.ManualControlTransitions
import com.spektrashoot.app.ui.SpektraShotViewModel

/**
 * R9.9-A — 路線層相機狀態持有者。
 *
 * 將 CameraScreen 內的 DisposableEffect / LaunchedEffect 回呼註冊、
 * 狀態同步與事件分派遷移到這裡，讓 CameraScreen 回歸為純畫面（pure screen）。
 *
 * 負責四件事：
 * 1. 註冊／解除 CameraManager.onStateChanged / onCaptureFeedbackChanged /
 *    onManualCaptureReport / onManualCaptureResult（Compose 退出時還原）。
 * 2. 將手動拍攝結果透過 CaptureResultIdentity 比對後，寫入 viewModel.manualState
 *    並清除 latestManualCapture。
 * 3. 生命週期 ON_STOP 失效手動狀態，ON_START 重新探測手動能力。
 * 4. 攝影機修訂（cameraRevision）變化時重新探測手動能力。
 *
 * 所有狀態寫入都經由 viewModel 的 mutableStateOf 屬性，Compose 會追蹤並重組。
 */
@Composable
fun CameraRouteStateHolder(
    viewModel: SpektraShotViewModel,
    cameraManager: CameraManager,
    lifecycleOwner: LifecycleOwner?,
    onCaptureFeedbackChanged: (CaptureQueuePolicy.Feedback) -> Unit
) {
    val context = LocalContext.current
    var cameraRevision by remember { mutableStateOf<Int>(0) }

    // ──────────────────────────────────────────────────────────────
    // 1. CameraManager 回呼註冊（Compose 退出時還原）
    // ──────────────────────────────────────────────────────────────
    DisposableEffect(cameraManager) {
        val previousStateChanged = cameraManager.onStateChanged
        val previousFeedback = cameraManager.onCaptureFeedbackChanged
        val previousManualReport = cameraManager.onManualCaptureReport
        val previousManualResult = cameraManager.onManualCaptureResult

        cameraManager.onStateChanged = { _: CameraState ->
            cameraRevision++
        }
        cameraManager.onCaptureFeedbackChanged = { feedback ->
            onCaptureFeedbackChanged(feedback)
        }
        cameraManager.onManualCaptureReport = { report ->
            val ctx = report.context
            val currentCamera = cameraManager.boundCameraFacts.boundCameraId
                ?: cameraManager.boundCameraFacts.requestedCameraId
                ?: ""
            val verdict = CaptureResultIdentity.match(
                resultContext = ctx,
                latestContext = viewModel.latestManualCapture,
                currentCameraId = currentCamera
            )
            if (!CaptureResultIdentity.isApplicable(verdict)) {
                android.util.Log.i(
                    "CameraRouteStateHolder",
                    "手動結果丟棄: capture#${ctx.captureId} verdict=$verdict " +
                        "（result camera=${ctx.cameraId} current=$currentCamera）"
                )
            } else {
                val outcome = report.outcome
                viewModel.manualState = applyManualOutcome(
                    state = viewModel.manualState,
                    outcome = outcome,
                    generation = ctx.requestGeneration,
                    wantsExposure = ctx.wantsManualExposure,
                    wantsFocus = ctx.wantsManualFocus,
                    plannedIso = ctx.plannedIso,
                    plannedExposureTimeNs = ctx.plannedExposureTimeNs,
                    plannedFocusDiopters = ctx.plannedFocusDiopters
                )
            }
            // 這次快門結束，之後不再有等待中的結果。
            if (viewModel.latestManualCapture?.captureId == ctx.captureId) {
                viewModel.latestManualCapture = null
            }
        }
        cameraManager.onManualCaptureResult = previousManualResult

        onDispose {
            cameraManager.onStateChanged = previousStateChanged
            cameraManager.onCaptureFeedbackChanged = previousFeedback
            cameraManager.onManualCaptureReport = previousManualReport
            cameraManager.onManualCaptureResult = previousManualResult
        }
    }

    // ──────────────────────────────────────────────────────────────
    // 2. 生命週期：ON_STOP 失效手動狀態；ON_START 重新探測能力
    // ──────────────────────────────────────────────────────────────
    DisposableEffect(lifecycleOwner) {
        if (lifecycleOwner == null) return@DisposableEffect onDispose { }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                androidx.lifecycle.Lifecycle.Event.ON_STOP ->
                    viewModel.manualState =
                        ManualControlTransitions.invalidate(viewModel.manualState)
                androidx.lifecycle.Lifecycle.Event.ON_START ->
                    cameraManager.probeManualCapabilities { caps ->
                        viewModel.manualState = if (caps == null) {
                            ManualControlTransitions.invalidate(viewModel.manualState)
                        } else {
                            ManualControlTransitions.bindCapabilities(viewModel.manualState, caps)
                        }
                    }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // ──────────────────────────────────────────────────────────────
    // 3. 讀取 revision 以建立訂閱關係；變化時重新探測手動能力
    // ──────────────────────────────────────────────────────────────
    @Suppress("UNUSED_VARIABLE")
    val observedRevision = cameraRevision

    LaunchedEffect(cameraRevision) {
        cameraManager.probeManualCapabilities { caps ->
            viewModel.manualState = if (caps == null) {
                ManualControlTransitions.invalidate(viewModel.manualState)
            } else {
                ManualControlTransitions.bindCapabilities(viewModel.manualState, caps)
            }
            if (caps != null && !caps.canControlExposure) {
                cameraManager.setManualCaptureRequest(
                    com.spektrashoot.app.camera.ManualCaptureRequest.NONE
                )
            }
        }
    }
}
