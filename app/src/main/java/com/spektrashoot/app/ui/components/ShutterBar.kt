package com.spektrashoot.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.ui.semantics.*
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.spektrashoot.app.camera.CaptureQueuePolicy
import com.spektrashoot.app.ui.LocalCameraSkin
import java.io.File

/**
 * 固定操作快門控制列（SPK-P1-007）。
 *
 * 規格不變式：
 * 1. 永遠固定置於畫面底部導覽列上方，保證快門在任何模式下均可輕易觸及。
 * 2. 左側縮圖 (52dp) 提供最近照片預覽或相簿入口。
 * 3. 中央快門 (78dp) 具備觸覺回饋、點擊變色與佇列進度顯示。
 * 4. 右側翻轉鏡頭 (52dp) 支援前後鏡切換。
 */
@Composable
fun ShutterBar(
    recentPhotoFile: File?,
    captureFeedback: CaptureQueuePolicy.Feedback,
    onShutterClick: () -> Unit,
    onPickGallery: () -> Unit,
    onSwitchCamera: () -> Unit,
    modifier: Modifier = Modifier,
    haptics: Boolean = true,
    galleryLabel: String = "匯入照片",
    ready: Boolean = true,
    motion: Boolean = true
) {
    val skin = LocalCameraSkin.current
    val haptic = LocalHapticFeedback.current

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        // 左側：最近照片縮圖 / 相簿匯入 (52dp)
        Box(
            modifier = Modifier
                .size(52.dp)
                .clip(CircleShape)
                .background(skin.surfaceColor)
                .border(1.dp, skin.surfaceHighlightColor, CircleShape)
                .clickable { onPickGallery() },
            contentAlignment = Alignment.Center
        ) {
            if (recentPhotoFile != null && recentPhotoFile.exists()) {
                AsyncImage(
                    model = recentPhotoFile,
                    contentDescription = galleryLabel,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop
                )
            } else {
                Icon(
                    imageVector = Icons.Default.PhotoLibrary,
                    contentDescription = galleryLabel,
                    tint = skin.onSurfaceColor,
                    modifier = Modifier.size(24.dp)
                )
            }
        }

        // 中央：大型快門按鈕 (78dp)
        Box(
            modifier = Modifier
                .size(78.dp)
                .clip(CircleShape)
                .border(3.dp, skin.shutterOuterColor, CircleShape)
                .padding(5.dp)
                .clip(CircleShape)
                .background(
                    if (!ready) skin.secondaryTextColor
                else if (captureFeedback == CaptureQueuePolicy.Feedback.PRESSED) skin.accentColor
                    else skin.shutterInnerColor
                )
                .semantics {
                    contentDescription = "快門"
                    stateDescription = if (!ready && !CaptureQueuePolicy.isBusy(captureFeedback)) "未就緒" else when (captureFeedback) {
                        CaptureQueuePolicy.Feedback.IDLE -> "就緒"
                        CaptureQueuePolicy.Feedback.PRESSED -> "拍攝中"
                        CaptureQueuePolicy.Feedback.SAVING -> "寫入中"
                        CaptureQueuePolicy.Feedback.COMMITTED -> "已寫入"
                        CaptureQueuePolicy.Feedback.FAILED -> "拍攝失敗"
                    }
                }
                .clickable(role = Role.Button, enabled = ready && !CaptureQueuePolicy.isBusy(captureFeedback)) {
                    if (haptics) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onShutterClick()
                },
            contentAlignment = Alignment.Center
        ) {
            if (motion && CaptureQueuePolicy.isBusy(captureFeedback)) {
                CircularProgressIndicator(
                    modifier = Modifier.size(36.dp),
                    color = skin.backgroundColor,
                    strokeWidth = 3.dp
                )
            }
        }

        // 右側：前後鏡頭切換 (52dp)
        Box(
            modifier = Modifier
                .size(52.dp)
                .clip(CircleShape)
                .background(skin.surfaceColor)
                .border(1.dp, skin.surfaceHighlightColor, CircleShape)
                .clickable(enabled = !CaptureQueuePolicy.isBusy(captureFeedback)) { onSwitchCamera() },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Default.Cameraswitch,
                contentDescription = "翻轉鏡頭",
                tint = skin.onSurfaceColor,
                modifier = Modifier.size(24.dp)
            )
        }
    }
}
