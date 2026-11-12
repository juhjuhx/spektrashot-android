package com.spektrashoot.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.spektrashoot.app.camera.CameraControlPolicy
import com.spektrashoot.app.ui.LocalCameraSkin
import com.spektrashoot.app.ui.state.ControlStatus
import com.spektrashoot.app.ui.state.EvState
import com.spektrashoot.app.ui.state.ZoomState

/**
 * 變焦與曝光補償綜合控制面板（SPK-P1-006 / SPK-P1-007）。
 *
 * 規格不變式：
 * 1. 嚴格分離 requestedRatio 與 confirmedRatio，滑桿要求值不等同確認值。
 * 2. 顯示硬體真實狀態：PENDING 顯示「套用中…」、FAILED 顯示「變焦異常」。
 * 3. EV 不支援時顯示明確停用說明，不顯示假滑桿。
 * 4. 滑桿重用統一的 [LabeledValueSlider]，保證無障礙觸控與中文不截斷。
 */
@Composable
fun ZoomEVControl(
    zoomState: ZoomState,
    evState: EvState,
    onZoomChange: (Float) -> Unit,
    onEvChange: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val skin = LocalCameraSkin.current

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 2.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        // 變焦控制
        if (zoomState.isUsable) {
            val statusSuffix = when (zoomState.status) {
                ControlStatus.PENDING -> " (套用中…)"
                ControlStatus.FAILED -> " (失敗)"
                else -> ""
            }
            val display = "${CameraControlPolicy.zoomLabel(zoomState.confirmedRatio)}$statusSuffix"
            LabeledValueSlider(
                label = "數位變焦 (${CameraControlPolicy.zoomLabel(zoomState.minRatio)}~${CameraControlPolicy.zoomLabel(zoomState.maxRatio)})",
                value = zoomState.requestedRatio,
                onValueChange = onZoomChange,
                valueRange = zoomState.minRatio..zoomState.maxRatio,
                valueDisplay = display,
                activeColor = skin.primaryColor
            )
        } else {
            Text(
                text = "變焦：裝置未提供連續變焦範圍",
                color = skin.secondaryTextColor,
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.padding(vertical = 4.dp)
            )
        }

        // 曝光補償控制
        if (evState.isUsable) {
            val statusSuffix = when (evState.status) {
                ControlStatus.PENDING -> " (調整中…)"
                ControlStatus.FAILED -> " (失敗)"
                else -> ""
            }
            val display = "${CameraControlPolicy.evLabel(evState.confirmedIndex, evState.step)}$statusSuffix"
            LabeledValueSlider(
                label = "曝光補償",
                value = evState.requestedEvOffset,
                onValueChange = onEvChange,
                valueRange = evState.minEv..evState.maxEv,
                valueDisplay = display,
                activeColor = skin.accentColor
            )
        } else {
            Text(
                text = "曝光補償：本鏡頭不支援（自動 AE）",
                color = skin.secondaryTextColor,
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.padding(vertical = 4.dp)
            )
        }
    }
}
