package com.spektrashoot.app.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * P0 #107 lane C：鏡頭／補光／閃光的要求被拒絕時必須有明示原因，不得靜默 return。
 */
class ControlRequestPolicyTest {

    private fun cameraManagerSource(): String {
        val roots = listOf(
            File("app/src/main/java/com/spektrashoot/app/camera/CameraManager.kt"),
            File("src/main/java/com/spektrashoot/app/camera/CameraManager.kt")
        )
        return roots.first { it.isFile }.readText().replace("\r\n", "\n")
    }

    @Test
    fun lensBlockedReasonsAreExplicit() {
        assertEquals(ControlRequestPolicy.LENS_NOT_EXPOSED, ControlRequestPolicy.lensBlockedReason(exposed = false, fellBack = false))
        assertEquals(ControlRequestPolicy.LENS_FELL_BACK, ControlRequestPolicy.lensBlockedReason(exposed = true, fellBack = true))
        assertNull(ControlRequestPolicy.lensBlockedReason(exposed = true, fellBack = false))
    }

    @Test
    fun torchBlockedReasonsDistinguishUnsupportedFromBusy() {
        assertEquals(ControlRequestPolicy.TORCH_NO_FLASH, ControlRequestPolicy.torchBlockedReason(hasFlash = false, pendingCaptures = 0))
        assertEquals(ControlRequestPolicy.TORCH_BUSY, ControlRequestPolicy.torchBlockedReason(hasFlash = true, pendingCaptures = 1))
        assertNull(ControlRequestPolicy.torchBlockedReason(hasFlash = true, pendingCaptures = 0))
    }

    @Test
    fun flashBlockedReasonsCoverUnsupportedTorchAndManualExposure() {
        assertEquals(ControlRequestPolicy.FLASH_NO_FLASH, ControlRequestPolicy.flashBlockedReason(hasFlash = false, torchOn = true, manualExposure = true))
        assertEquals(ControlRequestPolicy.FLASH_TORCH_ON, ControlRequestPolicy.flashBlockedReason(hasFlash = true, torchOn = true, manualExposure = false))
        assertEquals(ControlRequestPolicy.FLASH_MANUAL_EXPOSURE, ControlRequestPolicy.flashBlockedReason(hasFlash = true, torchOn = false, manualExposure = true))
        assertNull(ControlRequestPolicy.flashBlockedReason(hasFlash = true, torchOn = false, manualExposure = false))
    }

    @Test
    fun reasonsAreDistinctNonEmptyHumanStrings() {
        val reasons = listOf(
            ControlRequestPolicy.LENS_NOT_EXPOSED,
            ControlRequestPolicy.LENS_FELL_BACK,
            ControlRequestPolicy.LENS_BUSY_LATCHED,
            ControlRequestPolicy.TORCH_NO_FLASH,
            ControlRequestPolicy.TORCH_BUSY,
            ControlRequestPolicy.FLASH_NO_FLASH,
            ControlRequestPolicy.FLASH_TORCH_ON,
            ControlRequestPolicy.FLASH_MANUAL_EXPOSURE
        )
        assertEquals(reasons.size, reasons.toSet().size)
        assertTrue(reasons.all { it.isNotBlank() })
    }

    @Test
    fun lensReadbackNamesRequestedAndBoundIds() {
        val both = ControlRequestPolicy.lensReadback("2", "3")
        assertTrue(both.contains("要求=2"))
        assertTrue(both.contains("實際=3"))
        assertTrue(ControlRequestPolicy.lensReadback(null, null).contains("未知"))
        assertTrue(ControlRequestPolicy.lensReadback(null, "0").contains("要求=預設"))
    }

    @Test
    fun evRequestOnDngPathUsesSameCameraIdInsteadOfUnconditionalBlock() {
        val cm = cameraManagerSource()
        // R11 A：DNG 路徑不再無條件擋 EV；改走實際 camera ID 的 Camera2 range。
        assertFalse(cm.contains("controlNote = \"EV 未套用：RAW/DNG 路徑\""))
        val ev = cm.indexOf("fun setEvOffset(")
        val dng = cm.indexOf("if (qualityDecision?.requiresDngPath == true) {", ev)
        val routed = cm.indexOf("requestDngEv(offsetEv)", ev)
        assertTrue("DNG EV route must precede the CameraX request", ev >= 0 && dng > ev && dng < routed)
        // AE_MODE_OFF 與 EV 仍互斥且明示阻擋。
        assertTrue(cm.contains("dngControlState.requestEv(offsetEv, manualExposureActive = true)"))
        assertTrue(cm.contains("requestEv(offsetEv, manualExposureActive = false)"))
    }

    @Test
    fun cameraManagerRoutesBlockedControlsThroughThePolicy() {
        val cm = cameraManagerSource()
        assertTrue(cm.contains("ControlRequestPolicy.lensBlockedReason(cameraId in exposedIds, result.fellBack)"))
        assertTrue(cm.contains("ControlRequestPolicy.torchBlockedReason(hasFlash, pendingCaptures)"))
        assertTrue(cm.contains("ControlRequestPolicy.flashBlockedReason("))
        // 舊的靜默 return 已移除。
        assertTrue(!cm.contains("if (pendingCaptures != 0 || cameraId !in exposedIds || result.fellBack) return"))
        assertTrue(!cm.contains("if (!hasFlash || pendingCaptures != 0) return"))
        assertTrue(!cm.contains("if (!hasFlash || isTorchOn || previewManualPlan.applyExposure) return currentFlashMode"))
        // 拍攝寫入中的鏡頭要求會延後補套用（不丟失）。
        assertTrue(cm.contains("private var pendingLensId: String? = null"))
        assertTrue(cm.contains("private fun tryApplyPendingLens()"))
        assertTrue(cm.contains("mainHandler.post { tryApplyPendingLens() }"))
        val select = cm.indexOf("fun selectLens(cameraId: String?)")
        val latch = cm.indexOf("pendingLensId = cameraId")
        assertTrue(select >= 0 && latch > select)
    }
}
