package com.spektrashoot.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.spektrashoot.app.camera.ManualCameraCapabilities
import com.spektrashoot.app.camera.ManualExposurePolicy
import com.spektrashoot.app.camera.ShutterSliderScale
import com.spektrashoot.app.ui.LocalCameraSkin
import com.spektrashoot.app.ui.state.ControlStatus
import com.spektrashoot.app.ui.state.ManualControlDisplay
import com.spektrashoot.app.ui.state.ManualControlState
import com.spektrashoot.app.ui.state.ManualMode

/**
 * R9.8-C3-04 — 手動曝光／對焦控制面板（Material 3）。
 *
 * 規格不變式（每一條都對應一個已經踩過的缺陷）：
 *
 * 1. **選項由能力產生，不寫死。** ISO 與快門的滑桿範圍來自
 *    [ManualCameraCapabilities]，不是 `100..6400` 這種猜測值。硬體上限
 *    3200 卻顯示到 6400，使用者會拉到一個每次都失敗的值。
 * 2. **requested 與 confirmed 分開顯示。** 這和 `ZoomEVControl` 對
 *    requestedRatio/confirmedRatio 的處理是同一條規則（R97-07 的教訓）：
 *    把要求值當成確認值顯示，等於謊報硬體狀態。
 * 3. **不支援時說清楚原因。** `UNSUPPORTED` / `PARTIAL` 顯示
 *    [ManualExposurePolicy.Availability] 對應的說明，不顯示灰掉的假滑桿。
 * 4. **滑桿重用 [LabeledValueSlider]**，不另寫一套觸控與排版，
 *    這樣字型放大與中文長標籤的處理不會出現第二份分岔實作。
 */
@Composable
fun ManualControlPanel(
    state: ManualControlState,
    onModeChange: (ManualMode) -> Unit,
    onIsoChange: (Int) -> Unit,
    onExposureChange: (Long) -> Unit,
    onFocusChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    /**
     * R9.8-C3-05 (V13)：預覽實際套用了什麼。
     *
     * 與 [state] 是兩件事 —— state 描述「拍照會用什麼」，這裡描述
     * 「畫面現在是什麼」。兩者不一致時必須明說，否則使用者以為
     * 看到的畫面就是成片。
     */
    previewPlan: com.spektrashoot.app.camera.PreviewManualPolicy.Plan =
        com.spektrashoot.app.camera.PreviewManualPolicy.plan(null)
) {
    val skin = LocalCameraSkin.current
    val caps = state.capabilities

    val previewNotice = ManualControlDisplay.previewNotice(previewPlan)

    // P1-3：ISO／快門不支援時整個面板停用（含「手動」切換），並顯示原因。
    // 過去只藏滑桿，切換仍可按下去，使用者切到 MANUAL 只看到一片失敗。
    val panelEnabled = ManualControlPanelPolicy.isEnabled(state)
    val panelDisabledReason = ManualControlPanelPolicy.disabledReason(state)

    // R9.8-C3-04b：起點是量出來的還是我們挑的，使用者有權知道。
    // 放在預覽說明下面、模式切換上面 —— 它解釋的是「這些數字哪來的」，
    // 屬於整體語境而不是某個滑桿的細節。
    val startProvenance = ManualControlDisplay.startProvenance(state.exposure)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 2.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        // R9.8-C3-05 (V13)：預覽與成片不一致時必須明說。
        // 放在最上面，因為它改變的是「你現在看到的畫面是什麼意思」，
        // 而不是某一個滑桿的細節。
        if (previewNotice != null) {
            Text(
                text = previewNotice,
                color = skin.secondaryTextColor,
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace
            )
        }

        if (startProvenance != null) {
            Text(
                text = startProvenance,
                color = skin.secondaryTextColor,
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace
            )
        }

        // 模式切換：只有在硬體真的有手動能力時才顯示 MANUAL 選項。
        // 沒能力時連切換都不給，避免使用者切過去只看到一片失敗。
        if (state.hasAnyManualControl && panelEnabled) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "曝光模式",
                    color = skin.secondaryTextColor,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace
                )
                FilterChip(
                    selected = state.mode == ManualMode.AUTO,
                    enabled = panelEnabled,
                    onClick = { if (panelEnabled) onModeChange(ManualMode.AUTO) },
                    label = { Text("自動") }
                )
                FilterChip(
                    selected = state.mode == ManualMode.MANUAL,
                    enabled = panelEnabled,
                    onClick = { if (panelEnabled) onModeChange(ManualMode.MANUAL) },
                    label = { Text("手動") }
                )
            }
        }

        if (!state.hasAnyManualControl) {
            Text(
                text = noControlExplanation(state),
                color = skin.secondaryTextColor,
                style = MaterialTheme.typography.labelSmall
            )
            return@Column
        }

        // P1-3：曝光能力不完整時，整片停用並說清楚原因。
        // 滑桿、切換、手動模式全部不可操作；不顯示一個按下去只會失敗的面板。
        if (!panelEnabled) {
            if (panelDisabledReason != null) {
                Text(
                    text = panelDisabledReason,
                    color = skin.secondaryTextColor,
                    style = MaterialTheme.typography.labelSmall
                )
            }
            return@Column
        }

        if (state.mode == ManualMode.MANUAL && caps != null) {
            val exposureAvailability = state.exposureAvailability
            if (exposureAvailability == ManualExposurePolicy.Availability.AVAILABLE &&
                caps.isoRange != null && caps.exposureTimeRangeNs != null
            ) {
                val isoRange = caps.isoRange
                LabeledValueSlider(
                    label = "ISO (${isoRange.first}~${isoRange.last})",
                    value = state.exposure.requestedIso?.toFloat() ?: isoRange.first.toFloat(),
                    onValueChange = { onIsoChange(it.toInt()) },
                    valueRange = isoRange.first.toFloat()..isoRange.last.toFloat(),
                    valueDisplay = ManualControlDisplay.iso(state.exposure),
                    activeColor = skin.primaryColor
                )
                val expRange = caps.exposureTimeRangeNs
                // 快門用對數刻度（R9.8-C3-04c）。線性奈米秒映射會把
                // 1/8000～1/60 這六格壓進軌道最左邊的 5.5%，剩下 94% 只涵蓋
                // 1/60～1/3，使用者根本選不到 1/125 還是 1/250。
                // 滑桿本身傳的是 0f..1f 的位置，換算交給 ShutterSliderScale。
                val currentExpNs = state.exposure.requestedExposureTimeNs ?: expRange.first
                LabeledValueSlider(
                    label = "快門 (${ManualExposurePolicy.formatShutter(expRange.first)}~${ManualExposurePolicy.formatShutter(expRange.last)})",
                    value = ShutterSliderScale.positionOf(expRange.first, expRange.last, currentExpNs),
                    onValueChange = { position ->
                        onExposureChange(
                            ShutterSliderScale.exposureAtPosition(expRange.first, expRange.last, position)
                        )
                    },
                    valueRange = 0f..1f,
                    valueDisplay = ManualControlDisplay.shutter(state.exposure),
                    activeColor = skin.accentColor
                )
            } else {
                Text(
                    text = "手動曝光：${availabilityExplanation(exposureAvailability)}",
                    color = skin.secondaryTextColor,
                    style = MaterialTheme.typography.labelSmall
                )
            }

            val focusAvailability = state.focusAvailability
            val maxDiopters = caps.minFocusDistanceDiopters
            if (ManualControlPanelPolicy.isFocusEnabled(state) && maxDiopters != null) {
                LabeledValueSlider(
                    label = "對焦 (最近 ${"%.2f".format(1f / maxDiopters)}m)",
                    value = state.focus.requestedDiopters ?: 0f,
                    onValueChange = onFocusChange,
                    valueRange = 0f..maxDiopters,
                    valueDisplay = ManualControlDisplay.focus(state.focus),
                    activeColor = skin.primaryColor
                )
            } else {
                Text(
                    text = ManualControlPanelPolicy.focusDisabledReason(state)
                        ?: "手動對焦：${availabilityExplanation(focusAvailability)}",
                    color = skin.secondaryTextColor,
                    style = MaterialTheme.typography.labelSmall
                )
            }

            // 診斷訊息：REJECTED / FAILED 時把原因顯示出來，否則使用者
            // 只會看到值沒變，卻不知道為什麼。
            val message = state.exposure.message ?: state.focus.message
            if (message != null) {
                Text(
                    text = message,
                    color = skin.errorColor,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace
                )
            }
        }
    }
}

private fun noControlExplanation(state: ManualControlState): String {
    val caps = state.capabilities
        ?: return "手動控制：尚未讀到鏡頭能力"
    return when {
        !caps.supportsManualSensor && !caps.canControlFocus ->
            "手動控制：此鏡頭不支援（無 MANUAL_SENSOR，亦無 AF_MODE_OFF）"
        !caps.supportsManualSensor ->
            "手動曝光：此鏡頭不支援（無 MANUAL_SENSOR）；手動對焦亦不可用"
        else ->
            "手動控制：能力不完整（${caps.diagnostic}）"
    }
}

private fun availabilityExplanation(availability: ManualExposurePolicy.Availability): String =
    when (availability) {
        ManualExposurePolicy.Availability.AVAILABLE -> "可用"
        ManualExposurePolicy.Availability.PARTIAL -> "硬體部分支援，但缺少必要範圍"
        ManualExposurePolicy.Availability.UNSUPPORTED -> "此鏡頭不支援"
    }
