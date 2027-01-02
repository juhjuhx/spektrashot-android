package com.spektrashoot.app.ui.filmbody

import com.spektrashoot.app.camera.FlashMode
import com.spektrashoot.app.ui.state.ControlStatus
import com.spektrashoot.app.ui.state.EvState
import com.spektrashoot.app.ui.state.ManualControlDisplay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * vc91 B（UI）：取景單一短狀態列、底片狀態、預覽開關可再開、EV 與點測光分開、
 * 閃燈／常亮獨立且只讀真回讀。
 */
class FinderControlUiPolicyTest {

    // ── 1) 取景單一短狀態列 ──────────────────────────────────────────

    @Test
    fun finderStatusLineIsSingleShortLinePerState() {
        assertEquals(
            "幾何未確認 → 短狀態",
            "取景幾何確認中…",
            FinderControlUiPolicy.finderStatusLine(
                "STREAMING", geometryReady = false, degradedReason = null,
                bindError = null, shootBlockReason = null, busy = false
            )
        )
        assertEquals(
            "降級只給短標籤，不是長文",
            "預覽降級 · 標準 JPEG",
            FinderControlUiPolicy.finderStatusLine(
                "STREAMING", geometryReady = true,
                degradedReason = CameraFeedbackPolicy.DEGRADED_STANDARD_JPEG,
                bindError = null, shootBlockReason = null, busy = false
            )
        )
        assertEquals(
            "綁定失敗 → 可重試短句",
            "相機尚未就緒 · 可重試",
            FinderControlUiPolicy.finderStatusLine(
                "STREAMING", geometryReady = true, degradedReason = null,
                bindError = "java.lang.IllegalStateException: bind failed", shootBlockReason = null, busy = false
            )
        )
        assertNull(
            "權限請求中不顯示取景狀態",
            FinderControlUiPolicy.finderStatusLine(
                "CAMERA_PERMISSION_REQUESTED", geometryReady = false, degradedReason = null,
                bindError = null, shootBlockReason = null, busy = false
            )
        )
    }

    @Test
    fun degradedDetailIsExpandableAndShortLabelNeverHidesDetail() {
        val detail = FinderControlUiPolicy.degradationDetail(
            CameraFeedbackPolicy.DEGRADED_GPU_PREVIEW, "bind failed"
        )
        assertNotNull("降級時必有可展開詳情", detail)
        assertTrue("詳情含降級說明", detail!!.contains(CameraFeedbackPolicy.degradedLabel(
            CameraFeedbackPolicy.DEGRADED_GPU_PREVIEW
        ).orEmpty()))
        assertTrue("詳情含綁定錯誤", detail.contains("bind failed"))
        assertTrue(
            "有降級／綁定錯誤時可展開",
            FinderControlUiPolicy.degradationExpandable(CameraFeedbackPolicy.DEGRADED_GPU_PREVIEW, null)
        )
        assertFalse(
            "正常時不可展開",
            FinderControlUiPolicy.degradationExpandable(null, null)
        )
        assertTrue(
            "詳情入口有可達性描述",
            FinderControlUiPolicy.statusAccessibilityLabel("預覽降級", expanded = false, detail = "x")
                .contains("可展開詳情")
        )
    }

    // ── 2) 底片選擇狀態 ─────────────────────────────────────────────

    @Test
    fun filmSelectionShowsSelectedApplyingAppliedAndNativeFallback() {
        assertEquals(
            "已選（預覽關）",
            "已選：Gold · 預覽關",
            FinderControlUiPolicy.filmSelectionState("Gold", previewEnabled = false,
                effectApplied = false, applying = false, degradedReason = null)
        )
        assertEquals(
            "套用中",
            "套用中：Gold",
            FinderControlUiPolicy.filmSelectionState("Gold", previewEnabled = true,
                effectApplied = false, applying = true, degradedReason = null)
        )
        assertEquals(
            "已套用",
            "已套用：Gold",
            FinderControlUiPolicy.filmSelectionState("Gold", previewEnabled = true,
                effectApplied = true, applying = false, degradedReason = null)
        )
        assertEquals(
            "原生降級",
            "原生降級：Gold",
            FinderControlUiPolicy.filmSelectionState("Gold", previewEnabled = true,
                effectApplied = false, applying = false,
                degradedReason = CameraFeedbackPolicy.DEGRADED_STANDARD_JPEG)
        )
    }

    // ── 3) 預覽開關：關掉後仍可再開（不再被 hasFastPreview 卡死） ─────

    @Test
    fun previewToggleIsReEnableableWhenNoFastPreview() {
        assertTrue("非 busy 時即使沒有 FAST 預覽也可再開", FinderControlUiPolicy.previewToggleEnabled(busy = false))
        assertFalse("busy 時停用", FinderControlUiPolicy.previewToggleEnabled(busy = true))
        assertEquals(
            "關閉時實際效果狀態獨立呈現",
            "即時底片：關閉",
            FinderControlUiPolicy.previewEffectLabel(previewEnabled = false, liveLabel = "原始預覽")
        )
        assertEquals(
            "開啟時顯示實際回讀標籤",
            "即時底片",
            FinderControlUiPolicy.previewEffectLabel(previewEnabled = true, liveLabel = "即時底片")
        )
    }

    @Test
    fun chromeToggleIsGatedByPreviewToggleEnabledAndBusyNotHasFastPreview() {
        val chrome = readRepoFile("java/com/spektrashoot/app/ui/components/CameraFirstChromeR5.kt")
        assertTrue(
            "開關 enabled 不得含 hasFastPreview",
            chrome.contains("enabled = state.previewToggleEnabled && !state.busy")
        )
        assertFalse(
            "hasFastPreview 不得再作為開關 enabled 條件",
            chrome.contains("enabled = !state.busy && state.hasFastPreview")
        )
        val screen = readRepoFile("java/com/spektrashoot/app/ui/filmbody/FilmBodyCameraScreen.kt")
        assertTrue(
            "screen 以 FinderControlUiPolicy 計算開關",
            screen.contains("previewToggleEnabled = FinderControlUiPolicy.previewToggleEnabled(busy)")
        )
        assertTrue(
            "screen 實際效果狀態獨立於開關",
            screen.contains("filmStateLabel = FinderControlUiPolicy.filmSelectionState(")
        )
    }

    // ── 4) EV：requested/confirmed/status/reason；點測光分開 ──────────

    @Test
    fun evReadbackSeparatesRequestedConfirmedStatusAndReason() {
        val pending = EvState(
            requestedIndex = 2, confirmedIndex = 0, step = 1f,
            lowerIndex = -3, upperIndex = 3, status = ControlStatus.PENDING
        )
        val line = FinderControlUiPolicy.evReadbackLine(pending)
        assertTrue("顯示確認值", line.contains("0.0 EV") || line.contains("0"))
        assertTrue("要求值另標", line.contains("要求 +2.0 EV"))
        assertTrue("狀態後綴", line.contains("(套用中…)"))

        val failed = EvState(
            requestedIndex = 1, confirmedIndex = 0, step = 1f,
            lowerIndex = -3, upperIndex = 3, status = ControlStatus.FAILED,
            reason = "EV 未套用：RAW/DNG 路徑"
        )
        val failedLine = FinderControlUiPolicy.evReadbackLine(failed)
        assertTrue("失敗原因明示", failedLine.contains("原因：EV 未套用：RAW/DNG 路徑"))
        assertTrue("失敗不得冒充已確認", FinderControlUiPolicy.evFailed(failed))
        assertTrue("確認值仍是 0 而非要求值 1", failedLine.trimStart().startsWith("0.0 EV"))
    }

    @Test
    fun tapMeteringIsSeparateFromEvAndNeverClaimsConfirmedEv() {
        val line = FinderControlUiPolicy.meteringLine(lockSupported = true, locked = false, dngPath = false)
        assertTrue("點測光明示不等於 EV", line.contains("不等於 EV"))
        assertFalse("點測光字串不含 EV 數值", line.contains("+"))
        assertEquals(
            "DNG 路徑停用",
            "點測光：RAW/DNG 路徑停用",
            FinderControlUiPolicy.meteringLine(true, false, dngPath = true)
        )
        assertEquals(
            "鎖定中",
            "點測光：AE 已鎖（點按按鈕解除）",
            FinderControlUiPolicy.meteringLine(true, locked = true, dngPath = false)
        )
        assertFalse(
            "DNG 路徑測光按鈕停用",
            FinderControlUiPolicy.meteringEnabled(busy = false, lockSupported = true, dngPath = true)
        )
    }

    @Test
    fun evResetEnabledOnlyWhenUsableAndNotAlreadyZero() {
        val atZero = EvState(requestedIndex = 0, lowerIndex = -3, upperIndex = 3)
        assertFalse("已在 0 時歸零停用", FinderControlUiPolicy.evResetEnabled(busy = false, atZero))
        assertTrue("偏離 0 時可歸零", FinderControlUiPolicy.evResetEnabled(
            busy = false, EvState(requestedIndex = 2, lowerIndex = -3, upperIndex = 3)
        ))
        assertTrue("requested=0 但 confirmed 非 0 仍可歸零", FinderControlUiPolicy.evResetEnabled(
            busy = false, EvState(requestedIndex = 0, confirmedIndex = 2, lowerIndex = -3, upperIndex = 3)
        ))
        assertFalse("busy 時停用", FinderControlUiPolicy.evResetEnabled(
            busy = true, EvState(requestedIndex = 2, lowerIndex = -3, upperIndex = 3)
        )) 
    }

    @Test
    fun manualAeBlockReasonIsExplicit() {
        assertEquals(
            "手動曝光接管時明示阻擋原因",
            "手動曝光已接管：EV 與閃燈不可用",
            FinderControlUiPolicy.manualAeBlockReason(manualExposureActive = true, manualOverride = null)
        )
        assertNull(
            "未接管且無 override 時不顯示",
            FinderControlUiPolicy.manualAeBlockReason(manualExposureActive = false, manualOverride = null)
        )
    }

    // ── 5) 閃燈 OFF/AUTO/ON 與常亮 torch 獨立、讀真回讀 ───────────────

    @Test
    fun flashLineReadsConfirmedStatusAndReasonWithoutFaking() {
        val line = FinderControlUiPolicy.flashLine(
            hasFlash = true, flashRequestedMode = FlashMode.OFF.toCameraXValue(),
            flashConfirmedMode = FlashMode.OFF.toCameraXValue(),
            flashStatus = ControlStatus.CONFIRMED, flashReason = null,
            manualExposureActive = false, torchOn = false
        )
        assertTrue("已確認 OFF", line.contains("OFF"))
        assertTrue("確認值明示", line.contains("確認 OFF"))
        assertFalse("已確認不帶套用中／失敗後綴", line.contains("套用中") || line.contains("失敗"))

        val pending = FinderControlUiPolicy.flashLine(
            hasFlash = true, flashRequestedMode = FlashMode.ON.toCameraXValue(),
            flashConfirmedMode = FlashMode.OFF.toCameraXValue(),
            flashStatus = ControlStatus.PENDING, flashReason = null,
            manualExposureActive = false, torchOn = false
        )
        assertTrue("要求 ON", pending.contains("ON"))
        assertTrue("要求與確認分開顯示", pending.contains("確認 OFF"))
        assertTrue("套用中後綴", pending.contains("(套用中…)"))

        val failed = FinderControlUiPolicy.flashLine(
            hasFlash = true, flashRequestedMode = FlashMode.ON.toCameraXValue(), flashConfirmedMode = -1,
            flashStatus = ControlStatus.FAILED, flashReason = "FLASH_UNSUPPORTED",
            manualExposureActive = false, torchOn = false
        )
        assertTrue("失敗原因", failed.contains("FLASH_UNSUPPORTED"))
        assertFalse("尚未確認時不得顯示已確認", failed.contains("已確認"))

        assertTrue(
            "無閃燈時明示",
            FinderControlUiPolicy.flashLine(
                hasFlash = false, flashRequestedMode = 0, flashConfirmedMode = -1,
                flashStatus = ControlStatus.IDLE, flashReason = null,
                manualExposureActive = false, torchOn = false
            ).contains("無閃燈")
        )
        assertFalse(
            "手動曝光接管時閃燈停用",
            FinderControlUiPolicy.flashControlEnabled(
                busy = false, hasFlash = true, manualExposureActive = true, torchOn = false
            )
        )
        assertFalse(
            "常亮中拍照閃燈停用",
            FinderControlUiPolicy.flashControlEnabled(
                busy = false, hasFlash = true, manualExposureActive = false, torchOn = true
            )
        )
        assertTrue(
            "可用的閃燈按鈕可點",
            FinderControlUiPolicy.flashControlEnabled(
                busy = false, hasFlash = true, manualExposureActive = false, torchOn = false
            )
        )
        assertEquals(
            "effective mode 讀 confirmed 優先",
            FlashMode.ON,
            FinderControlUiPolicy.flashEffectiveMode(
                flashConfirmedMode = FlashMode.ON.toCameraXValue(),
                flashRequestedMode = FlashMode.OFF.toCameraXValue()
            )
        )
        assertEquals(
            "無 confirmed 時退回 requested",
            FlashMode.AUTO,
            FinderControlUiPolicy.flashEffectiveMode(
                flashConfirmedMode = -1,
                flashRequestedMode = FlashMode.AUTO.toCameraXValue()
            )
        )
        assertTrue("confirmed>=0 才算已確認", FinderControlUiPolicy.flashConfirmed(flashConfirmedMode = 0))
        assertFalse("confirmed=-1 未確認", FinderControlUiPolicy.flashConfirmed(flashConfirmedMode = -1))
    }

    @Test
    fun torchControlIsIndependentFromFlashAndUsesReadback() {
        assertTrue("無 busy 且有閃燈可切常亮", FinderControlUiPolicy.torchControlEnabled(false, true, false))
        assertFalse("busy 時停用", FinderControlUiPolicy.torchControlEnabled(true, true, false))
        assertTrue("常亮中仍可關閉", FinderControlUiPolicy.torchControlEnabled(false, false, true))
        assertFalse("無燈且未開時停用", FinderControlUiPolicy.torchControlEnabled(false, false, false))
    }

    // ── 6) 源碼契約：UI 消費真回讀、不再有重疊字 ────────────────────

    @Test
    fun screenConsumesRealReadbackAndRemovesOverlappingFinderTexts() {
        val screen = readRepoFile("java/com/spektrashoot/app/ui/filmbody/FilmBodyCameraScreen.kt")
        assertTrue("EV reason 進 UI", screen.contains("FinderControlUiPolicy.evReadbackLine(ui.exposure)"))
        assertTrue("閃燈讀 requested", screen.contains("flashRequestedMode = ui.finder.flashRequestedMode"))
        assertTrue("閃燈讀 confirmed", screen.contains("flashConfirmedMode = ui.finder.flashConfirmedMode"))
        assertTrue("閃燈讀 status", screen.contains("flashStatus = ui.finder.flashStatus"))
        assertTrue("閃燈讀 reason", screen.contains("flashReason = ui.finder.flashReason"))
        assertTrue("手動 AE 阻擋原因", screen.contains("ui.manualExposureActive"))
        assertTrue("點測光與 EV 分開", screen.contains("FinderControlUiPolicy.meteringLine("))
        assertFalse("不再在取景疊單拍模式長文", screen.contains("單拍模式 · 開背裝卷可拍整卷"))
        assertFalse("不再在取景疊幾何長文", screen.contains("val geoText = CameraFeedbackPolicy.finderStatusText("))
        assertFalse("不再在取景疊 feedbackBanner", screen.contains("val feedbackBanner = CameraFeedbackPolicy.bannerText("))
        assertFalse("不再在取景疊 why 文字", screen.contains("val why = when {"))
        assertTrue(
            "重試走既有 cameraManager.retryPreview()",
            screen.contains("retryPreview = { cameraManager.retryPreview() }")
        )
    }

    private fun readRepoFile(rel: String): String {
        val candidates = listOf(
            "app/src/main/$rel",
            "../app/src/main/$rel",
            "../../app/src/main/$rel"
        )
        val file = candidates.map { File(it) }.firstOrNull { it.isFile }
            ?: error("missing source file: $rel")
        return file.readText()
    }
}
