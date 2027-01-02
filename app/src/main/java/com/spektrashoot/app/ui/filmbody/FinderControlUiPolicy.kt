package com.spektrashoot.app.ui.filmbody

import com.spektrashoot.app.camera.CameraControlPolicy
import com.spektrashoot.app.camera.FlashMode
import com.spektrashoot.app.camera.FlashModePolicy
import com.spektrashoot.app.ui.state.ControlStatus
import com.spektrashoot.app.ui.state.EvState
import com.spektrashoot.app.ui.state.ManualControlDisplay

/**
 * vc91 UI 切片：把「取景單一短狀態列」「閃燈／常亮獨立控制」「EV requested vs
 * confirmed vs 點測光」的呈現規則抽成純函式，讓 JVM 可斷言，Composable 只負責
 * 綁定，不自行拼字串、不新增平行狀態。
 *
 * 鐵則：
 *  - 要求值不得冒充確認值（EV／閃燈／常亮都一樣）。
 *  - 點測光不是已確認 EV：它顯示在自己的位置，不寫進 EV 數值。
 *  - 降級只給短狀態；長文與重試收在可展開詳情，不遮取景。
 */
object FinderControlUiPolicy {

    // ── 1) 取景單一短狀態列 ────────────────────────────────────────────

    /** 降級／綁定失敗的「短」標籤（取景狀態列用；長文留給展開詳情）。 */
    fun degradedShortLabel(reason: String?): String? = when {
        reason == null -> null
        reason == CameraFeedbackPolicy.DEGRADED_GPU_PREVIEW -> "預覽降級 · CPU 即時"
        reason == CameraFeedbackPolicy.DEGRADED_LIVE_PREVIEW -> "預覽降級 · 原生"
        reason == CameraFeedbackPolicy.DEGRADED_STANDARD_JPEG -> "預覽降級 · 標準 JPEG"
        reason == CameraFeedbackPolicy.DEGRADED_GPU_FIRST_FRAME_TIMEOUT -> "預覽降級 · GPU 逾時"
        reason == CameraFeedbackPolicy.DEGRADED_OPTIONAL_DROPPED -> "預覽降級 · 功能移除"
        else -> "預覽降級"
    }

    /** 取景唯一的短狀態列。null 代表沒有需要顯示的狀態。 */
    fun finderStatusLine(
        cameraStateName: String,
        geometryReady: Boolean,
        degradedReason: String?,
        bindError: String?,
        shootBlockReason: String?,
        busy: Boolean
    ): String? {
        if (cameraStateName == "CAMERA_PERMISSION_REQUESTED") return null
        if (CameraFeedbackPolicy.sanitizeBindError(bindError) != null) return "相機尚未就緒 · 可重試"
        if (!geometryReady) return "取景幾何確認中…"
        if (!degradedReason.isNullOrBlank()) return degradedShortLabel(degradedReason)
        if (busy) return "寫入中…"
        return shootBlockReason?.takeIf { it.isNotBlank() }
    }

    /** 展開詳情：完整降級說明／綁定錯誤／重試提示。 */
    fun degradationDetail(degradedReason: String?, bindError: String?): String? {
        val degraded = CameraFeedbackPolicy.degradedLabel(degradedReason)
        val bind = CameraFeedbackPolicy.sanitizeBindError(bindError)?.let { "相機尚未就緒／重試：$it" }
        return listOfNotNull(degraded, bind).takeIf { it.isNotEmpty() }?.joinToString("\n")
    }

    /** 是否需要「詳情／重試」展開入口。 */
    fun degradationExpandable(degradedReason: String?, bindError: String?): Boolean =
        !degradedReason.isNullOrBlank() || !bindError.isNullOrBlank()

    // ── 2) 底片選擇狀態：選中／套用中／已套用／原生降級 ────────────────

    /** 底片選擇列的狀態標籤（純讀回；不自行宣告已套用）。 */
    fun filmSelectionState(
        selectedName: String,
        previewEnabled: Boolean,
        effectApplied: Boolean,
        applying: Boolean,
        degradedReason: String?
    ): String = when {
        applying -> "套用中：$selectedName"
        !previewEnabled -> "已選：$selectedName · 預覽關"
        effectApplied -> "已套用：$selectedName"
        degradedReason != null -> "原生降級：$selectedName"
        else -> "已選：$selectedName"
    }

    // ── 3) 預覽開關：requested enabled + busy（不再被 hasFastPreview 卡死）──

    /**
     * 開關是否可點。只受 busy 影響：關掉或尚無首幀時仍可再開。
     * 實際效果狀態由 [previewEffectLabel] 獨立呈現，不混進 enabled 判斷。
     */
    fun previewToggleEnabled(busy: Boolean): Boolean = !busy

    /** 實際效果狀態（獨立於開關）：關閉／原生／即時底片 FAST。 */
    fun previewEffectLabel(previewEnabled: Boolean, liveLabel: String): String =
        if (!previewEnabled) "即時底片：關閉" else liveLabel

    // ── 4) EV：requested / confirmed / status / reason；點測光分開 ─────

    /** EV 數值（確認值為主，要求值另標，原因明示）；點測光不寫入此字串。 */
    fun evReadbackLine(ev: EvState): String {
        if (!ev.isUsable) return "EV 不可用（本鏡頭無 AE 補償）"
        val confirmed = CameraControlPolicy.evLabel(ev.confirmedIndex, ev.step)
        val suffix = ManualControlDisplay.statusSuffix(ev.status)
        val requested = ev.requestedEvOffset
        val confirmedEv = ev.confirmedEvOffset
        val requestedNote = if (kotlin.math.abs(requested - confirmedEv) > 0.001f)
            String.format(java.util.Locale.US, " · 要求 %+.1f EV", requested) else ""
        val reason = ev.reason?.takeIf { it.isNotBlank() }?.let { " · 原因：$it" } ?: ""
        return "$confirmed$suffix$requestedNote$reason"
    }

    /** EV 是否處於失敗／被拒（顯示原因、不得冒充已確認）。 */
    fun evFailed(ev: EvState): Boolean =
        ev.status == ControlStatus.FAILED || ev.status == ControlStatus.UNSUPPORTED

    /** EV 歸零按鈕是否可用。 */
    fun evResetEnabled(busy: Boolean, ev: EvState): Boolean =
        !busy && ev.isUsable && (ev.requestedIndex != 0 || ev.confirmedIndex != 0)

    /** 點測光（AE 鎖）的說明；與 EV 補償明確分開。 */
    fun meteringLine(lockSupported: Boolean, locked: Boolean?, dngPath: Boolean): String = when {
        dngPath -> "點測光：RAW/DNG 路徑停用"
        !lockSupported -> "點測光：本鏡頭不支援 AE 鎖"
        locked == true -> "點測光：AE 已鎖（點按按鈕解除）"
        else -> "點測光：點按取景測光 · 不等於 EV"
    }

    /** 點測光按鈕是否可用。 */
    fun meteringEnabled(busy: Boolean, lockSupported: Boolean, dngPath: Boolean): Boolean =
        !busy && lockSupported && !dngPath

    /** 手動 AE 接管時 EV／閃燈的阻擋原因（明確寫出，不靜默）。 */
    fun manualAeBlockReason(manualExposureActive: Boolean, manualOverride: String?): String? =
        when {
            manualExposureActive -> "手動曝光已接管：EV 與閃燈不可用"
            else -> manualOverride
        }

    // ── 5) 閃燈 OFF/AUTO/ON 與常亮 torch 各自獨立，讀真回讀 ────────────

    /** 閃燈三態的實際回讀模式（confirmed 優先，requested 其次；未知 fail-closed AUTO）。 */
    fun flashEffectiveMode(flashConfirmedMode: Int, flashRequestedMode: Int): FlashMode =
        if (flashConfirmedMode >= 0) FlashMode.from(flashConfirmedMode)
        else FlashMode.from(flashRequestedMode)

    /** 閃燈是否真的確認（-1 = 尚未回讀）。 */
    fun flashConfirmed(flashConfirmedMode: Int): Boolean = flashConfirmedMode >= 0

    /** 閃燈狀態列：要求 vs 確認 + status + reason。 */
    fun flashLine(
        hasFlash: Boolean,
        flashRequestedMode: Int,
        flashConfirmedMode: Int,
        flashStatus: ControlStatus,
        flashReason: String?,
        manualExposureActive: Boolean,
        torchOn: Boolean
    ): String = when {
        !hasFlash -> "閃燈：本鏡頭無閃燈"
        manualExposureActive -> "閃燈：手動曝光接管，不可用"
        torchOn -> "閃燈：常亮中（拍照閃燈停用）"
        else -> {
            val req = FlashModePolicy.label(FlashMode.from(flashRequestedMode))
            val conf = if (flashConfirmedMode >= 0)
                FlashModePolicy.label(FlashMode.from(flashConfirmedMode)) else null
            val suffix = ManualControlDisplay.statusSuffix(flashStatus)
            val confNote = if (conf != null) " · 確認 $conf" else ""
            val reason = flashReason?.takeIf { it.isNotBlank() }?.let { " · 原因：$it" } ?: ""
            "閃燈 $req$suffix$confNote$reason"
        }
    }

    /** 閃燈 OFF/AUTO/ON 按鈕是否可用（busy、無燈、手動 AE、常亮中皆停用）。 */
    fun flashControlEnabled(
        busy: Boolean,
        hasFlash: Boolean,
        manualExposureActive: Boolean,
        torchOn: Boolean
    ): Boolean = !busy && hasFlash && !manualExposureActive && !torchOn

    /** 閃燈下一模式（三態循環的單一權威仍是 FlashModePolicy）。 */
    fun nextFlashMode(current: Int): Int = FlashModePolicy.nextCameraXValue(current)

    /** 直接指定 FlashMode 對應的 CameraX 值（OFF/AUTO/ON 三顆獨立入口）。 */
    fun flashModeValue(mode: FlashMode): Int = mode.toCameraXValue()

    /** 常亮 torch 是否開啟（真回讀）；控制按鈕獨立於閃燈。 */
    fun torchControlEnabled(busy: Boolean, hasFlash: Boolean, torchOn: Boolean): Boolean =
        PreviewStatusPolicy.torchEnabled(busy, hasFlash, torchOn)

    // ── 6) 狀態列可達性文字（窄螢幕／大字體仍單行可讀）─────────────────

    /** 給螢幕閱讀器的完整狀態描述。 */
    fun statusAccessibilityLabel(line: String?, expanded: Boolean, detail: String?): String = buildString {
        append(line ?: "取景狀態正常")
        if (detail != null) append(if (expanded) "，已展開詳情" else "，可展開詳情")
    }


}
