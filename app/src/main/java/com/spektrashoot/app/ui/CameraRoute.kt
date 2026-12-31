package com.spektrashoot.app.ui

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.material3.windowsizeclass.WindowSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.spektrashoot.app.camera.CameraManager
import com.spektrashoot.app.camera.CameraState
import com.spektrashoot.app.camera.CaptureQueuePolicy
import com.spektrashoot.app.camera.OemCamera

/**
 * R9.9-A / RG-R99 — the camera *route*: everything that needs an Activity
 * result launcher or a LifecycleOwner lives here so [MainActivity] reduces to
 * an App Shell (navigation + dialogs) and [CameraScreen] stays a pure screen.
 *
 * This is a behaviour-preserving extraction of the permission / gallery / OEM
 * camera launchers and the initial permission check out of MainActivity's
 * `setContent`. No camera policy is reimplemented here — all state still flows
 * through the already-tested CameraManager and CameraScreen contracts.
 */
@Composable
fun CameraRoute(
    viewModel: SpektraShotViewModel,
    cameraManager: CameraManager,
    lifecycleOwner: LifecycleOwner,
    windowSizeClass: WindowSizeClass,
    onCycleSkin: () -> Unit,
    onOpenRollList: () -> Unit,
    onOpenFrame: (com.spektrashoot.app.library.PhotoEntity) -> Unit = {}
) {
    val context = LocalContext.current
    val activity = context as? Activity
    var oemCaptureUri by remember { mutableStateOf<Uri?>(null) }
    var captureFeedback by remember { mutableStateOf(CaptureQueuePolicy.Feedback.IDLE) }
    // DOTS-12: rationale → system prompt → permanent-denial recovery; welcome is optional.
    var showPermissionRationale by remember { mutableStateOf(false) }
    var permissionPermanentlyDenied by remember { mutableStateOf(false) }
    var welcomePending by remember { mutableStateOf(viewModel.shouldShowWelcome()) }

    // 權限請求 Launcher
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            showPermissionRationale = false
            permissionPermanentlyDenied = false
            cameraManager.startCamera(lifecycleOwner)
        } else {
            cameraManager.logState(
                CameraState.ERROR,
                errorCode = "PERMISSION_DENIED",
                message = "未取得相機存取權限"
            )
            val rationale = activity?.let {
                androidx.core.app.ActivityCompat.shouldShowRequestPermissionRationale(
                    it, Manifest.permission.CAMERA
                )
            } ?: false
            when (PermissionOnboardingPolicy.afterDenial(rationale)) {
                PermissionDenialOutcome.ASK_AGAIN -> {
                    showPermissionRationale = true
                    viewModel.errorMessage = PermissionOnboardingPolicy.RATIONALE_LATER_MESSAGE
                }
                PermissionDenialOutcome.PERMANENTLY_DENIED -> {
                    permissionPermanentlyDenied = true
                    viewModel.errorMessage = PermissionOnboardingPolicy.PERMANENT_TITLE
                }
            }
        }
    }

    // 相簿照片選取 Launcher
    val pickGalleryLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        uri?.let { viewModel.importPhotoFromGallery(it, context, cameraManager) }
    }

    // OEM 系統相機拍照 Launcher（保留：Film Body 畫面不提供 OEM 入口，
    // 但 Activity launcher 的所有權與契約仍屬 route，既有邊界測試要求存在。）
    val oemCameraLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { success ->
        if (success) {
            oemCaptureUri?.let { viewModel.importPhotoFromGallery(it, context, cameraManager) }
        } else {
            viewModel.errorMessage = "OEM 相機拍攝已取消"
        }
    }

    LaunchedEffect(Unit) {
        val hasCam = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
        if (hasCam) {
            cameraManager.startCamera(lifecycleOwner)
        } else {
            // DOTS-12: explain why before the system prompt; never auto-launch blind.
            showPermissionRationale = true
        }
    }

    // B01：holder 回傳的 cameraRevision 必須真的傳到消費相機狀態的地方。
    // 它不在 holder 內部自用 —— 否則 CameraScreen 讀的那些非 observable
    // plain var（catalog / activeLens / qualityDecision / focusStatus）
    // 沒有任何東西會通知它們重組。
    val cameraRouteOutput = CameraRouteStateHolder(
        viewModel = viewModel,
        cameraManager = cameraManager,
        host = cameraManager,
        lifecycleOwner = lifecycleOwner,
        onCaptureFeedbackChanged = { captureFeedback = it }
    )
    val cameraRevision = cameraRouteOutput.revision
    val cameraController = cameraRouteOutput.controller

    // R9.9-A / B03：把 revision 變成「快照刷新」的觸發點，而不是讓畫面
    // 自己去讀 plain var 再靠 revision 硬逼重組。revision 一變，ViewModel
    // 就把 CameraManager 的當下值複製進可觀察的 cameraUiState；畫面讀的是
    // 那個快照，因此 Compose 的 skippability 不會把更新剪掉。
    //
    // revision 0 是初始值，此時 cameraManager 尚未綁定，刷新只會寫入
    // INITIALIZING 等預設值；照樣刷新，讓畫面與真實狀態一致。
    // P0 急修：cameraRevision 只在相機狀態機變化時遞增（bind／streaming／錯
    // 誤）；換底片、改畫幅、換機身或切引擎只改 Recipe，不會動到 state。
    // 兩者一起當 key：任何會影響 GPU 底片矩陣或 CropSpec 的變更都重新刷新。
    LaunchedEffect(cameraRevision, viewModel.cameraSnapshotRequest) {
        viewModel.refreshCameraUiState(cameraManager)
    }

    // PTC-FILM-MECHANISM-01：拍攝前端改為 135 旁軸機身。
    //
    // 這裡只換「畫面」，不換所有權：快門仍走 beginShutterCapture +
    // takePhoto（凍結 Capture Context），卷仍由 selectRollForCapture 提交，
    // 硬體請求仍經 cameraController。R2 的 deck（水平文字列＋底部快門 bar）
    // 已移除，不再並存兩套拍攝前端。
    com.spektrashoot.app.ui.filmbody.FilmBodyCameraScreen(
        viewModel = viewModel,
        cameraManager = cameraManager,
        cameraController = cameraController,
        captureFeedback = captureFeedback,
        onPickGallery = { pickGalleryLauncher.launch("image/*") },
        onOpenRollList = onOpenRollList,
        onOpenFrame = onOpenFrame,
        onLaunchOem = {
            try {
                val (_, uri, _) = OemCamera.createCaptureIntent(context)
                oemCaptureUri = uri
                oemCameraLauncher.launch(uri)
            } catch (e: Exception) {
                viewModel.errorMessage = "無法啟動 OEM 相機: ${e.message}"
            }
        },
        onOpenSettings = { viewModel.showSettingsDialog = true },
        onRequestPermission = {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    )

    // DOTS-12: permission rationale → permanent-denial recovery; welcome is skippable.
    if (showPermissionRationale) {
        AlertDialog(
            onDismissRequest = { showPermissionRationale = false },
            title = { Text(PermissionOnboardingPolicy.RATIONALE_TITLE) },
            text = { Text(PermissionOnboardingPolicy.RATIONALE_TEXT) },
            confirmButton = {
                TextButton(onClick = {
                    showPermissionRationale = false
                    permissionLauncher.launch(Manifest.permission.CAMERA)
                }) { Text(PermissionOnboardingPolicy.RATIONALE_CONFIRM) }
            },
            dismissButton = {
                TextButton(onClick = {
                    showPermissionRationale = false
                    viewModel.errorMessage = PermissionOnboardingPolicy.RATIONALE_LATER_MESSAGE
                }) { Text(PermissionOnboardingPolicy.RATIONALE_LATER) }
            }
        )
    }
    if (permissionPermanentlyDenied) {
        AlertDialog(
            onDismissRequest = { permissionPermanentlyDenied = false },
            title = { Text(PermissionOnboardingPolicy.PERMANENT_TITLE) },
            text = { Text(PermissionOnboardingPolicy.PERMANENT_TEXT) },
            confirmButton = {
                TextButton(onClick = {
                    val intent = Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", context.packageName, null)
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    runCatching { context.startActivity(intent) }
                }) { Text(PermissionOnboardingPolicy.OPEN_SETTINGS) }
            },
            dismissButton = {
                TextButton(onClick = {
                    val granted = ContextCompat.checkSelfPermission(
                        context, Manifest.permission.CAMERA
                    ) == PackageManager.PERMISSION_GRANTED
                    if (granted) {
                        permissionPermanentlyDenied = false
                        cameraManager.startCamera(lifecycleOwner)
                    } else {
                        viewModel.errorMessage = PermissionOnboardingPolicy.STILL_DENIED_MESSAGE
                    }
                }) { Text(PermissionOnboardingPolicy.RECHECK) }
            }
        )
    }
    if (welcomePending && !showPermissionRationale && !permissionPermanentlyDenied) {
        AlertDialog(
            onDismissRequest = {
                welcomePending = false
                viewModel.markWelcomeSeen()
            },
            title = { Text(PermissionOnboardingPolicy.WELCOME_TITLE) },
            text = { Text(PermissionOnboardingPolicy.WELCOME_TEXT) },
            confirmButton = {
                TextButton(onClick = {
                    welcomePending = false
                    viewModel.markWelcomeSeen()
                }) { Text(PermissionOnboardingPolicy.WELCOME_START) }
            },
            dismissButton = {
                TextButton(onClick = {
                    welcomePending = false
                    viewModel.markWelcomeSeen()
                }) { Text(PermissionOnboardingPolicy.WELCOME_SKIP) }
            }
        )
    }
}
