package com.spektrashoot.app.camera

import com.spektrashoot.app.ui.state.ControlStatus
import com.spektrashoot.app.ui.state.EvState
import com.spektrashoot.app.ui.state.ZoomState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R97-07 — 相機控制狀態：要求值與確認值必須分離。
 *
 * 缺陷（R9.7 實際源碼）：CameraManager.setZoomRatio() 在呼叫
 * cameraControl.setZoomRatio() 之後**直接把 zoomRatio 設成要求值**，
 * setEvOffset() 同樣直接把 evIndex 設成要求 index。於是 UI 顯示的
 * 「3.0x」「+1.5 EV」其實是**要求值**，不是硬體確認值：
 *
 *  - 硬體拒絕、夾限、或尚未套用時，UI 仍宣稱已達成。
 *  - 這直接違反 CameraControlPolicy 自己寫的不變式：
 *    「不支援就是 UNSUPPORTED、查詢失敗不謊報、倍率必夾在裝置回報的 min/max」。
 *
 * CameraUiState 早就定義了 requestedRatio / confirmedRatio / status 三件套，
 * 但沒有任何程式碼填充它（cameraUiState 從未被賦值）。這個 policy 補上
 * 由真實值推導狀態的那一段，並可純 JVM 驗證。
 */
class CameraControlStatePolicyTest {

    // ------------------------------------------------------------ Zoom

    @Test
    fun zoomConfirmedWhenRequestedMatchesHardware() {
        val s = CameraControlStatePolicy.zoomState(
            requestedRatio = 2.0f,
            confirmedRatio = 2.0f,
            minRatio = 1.0f,
            maxRatio = 5.0f
        )
        assertEquals(ControlStatus.CONFIRMED, s.status)
        assertEquals(2.0f, s.confirmedRatio, 0.001f)
    }

    @Test
    fun zoomPendingWhenRequestedDiffersFromConfirmed() {
        // 已送出要求、硬體尚未回報 → PENDING，不得顯示為已達成。
        val s = CameraControlStatePolicy.zoomState(
            requestedRatio = 3.0f,
            confirmedRatio = 1.0f,
            minRatio = 1.0f,
            maxRatio = 5.0f
        )
        assertEquals(ControlStatus.PENDING, s.status)
        assertEquals(1.0f, s.confirmedRatio, 0.001f)
        assertEquals(3.0f, s.requestedRatio, 0.001f)
    }

    @Test
    fun zoomUnsupportedWhenRangeIsDegenerate() {
        val s = CameraControlStatePolicy.zoomState(
            requestedRatio = 1.0f,
            confirmedRatio = 1.0f,
            minRatio = 1.0f,
            maxRatio = 1.0f
        )
        assertEquals(ControlStatus.UNSUPPORTED, s.status)
        assertFalse("退化範圍不得宣稱可用", s.isUsable)
    }

    @Test
    fun zoomRequestIsClampedToHardwareRange() {
        // 要求 99x 但硬體上限 5x → 要求值本身就要被夾住，不得留下 99。
        val s = CameraControlStatePolicy.zoomState(
            requestedRatio = 99.0f,
            confirmedRatio = 5.0f,
            minRatio = 1.0f,
            maxRatio = 5.0f
        )
        assertEquals(5.0f, s.requestedRatio, 0.001f)
        assertEquals(ControlStatus.CONFIRMED, s.status)
    }

    @Test
    fun zoomConfirmedBeyondRangeIsClamped() {
        // 硬體回報超出範圍的值（廠商實作瑕疵）→ 夾回範圍，不顯示不可能的倍率。
        val s = CameraControlStatePolicy.zoomState(
            requestedRatio = 1.0f,
            confirmedRatio = 12.0f,
            minRatio = 1.0f,
            maxRatio = 5.0f
        )
        assertEquals(5.0f, s.confirmedRatio, 0.001f)
    }

    // -------------------------------------------------------------- EV

    @Test
    fun evConfirmedWhenIndicesMatch() {
        val s = CameraControlStatePolicy.evState(
            requestedIndex = 3,
            confirmedIndex = 3,
            step = 0.5f,
            lowerIndex = -6,
            upperIndex = 6,
            supported = true
        )
        assertEquals(ControlStatus.CONFIRMED, s.status)
        assertEquals(1.5f, s.confirmedEvOffset, 0.001f)
    }

    @Test
    fun evPendingWhenIndicesDiffer() {
        val s = CameraControlStatePolicy.evState(
            requestedIndex = 4,
            confirmedIndex = 0,
            step = 0.5f,
            lowerIndex = -6,
            upperIndex = 6,
            supported = true
        )
        assertEquals(ControlStatus.PENDING, s.status)
    }

    @Test
    fun evUnsupportedWhenHardwareSaysSo() {
        // 不支援就是 UNSUPPORTED，不能顯示假滑桿。
        val s = CameraControlStatePolicy.evState(
            requestedIndex = 0,
            confirmedIndex = 0,
            step = 0f,
            lowerIndex = 0,
            upperIndex = 0,
            supported = false
        )
        assertEquals(ControlStatus.UNSUPPORTED, s.status)
        assertFalse(s.isUsable)
    }

    @Test
    fun evUnsupportedWhenStepIsZero() {
        // step == 0 無法換算 EV，即使 supported=true 也不可用。
        val s = CameraControlStatePolicy.evState(
            requestedIndex = 2,
            confirmedIndex = 2,
            step = 0f,
            lowerIndex = -6,
            upperIndex = 6,
            supported = true
        )
        assertEquals(ControlStatus.UNSUPPORTED, s.status)
    }

    @Test
    fun evRequestIsClampedToHardwareRange() {
        val s = CameraControlStatePolicy.evState(
            requestedIndex = 99,
            confirmedIndex = 6,
            step = 0.5f,
            lowerIndex = -6,
            upperIndex = 6,
            supported = true
        )
        assertEquals(6, s.requestedIndex)
        assertEquals(ControlStatus.CONFIRMED, s.status)
    }

    // ------------------------------------------------------------ Lens

    @Test
    fun lensConfirmedOnlyWhenBoundCameraMatchesRequest() {
        val confirmed = CameraControlStatePolicy.isLensConfirmed(
            requestedCameraId = "2",
            confirmedCameraId = "2"
        )
        val pending = CameraControlStatePolicy.isLensConfirmed(
            requestedCameraId = "2",
            confirmedCameraId = "0"
        )
        assertTrue(confirmed)
        assertFalse(pending)
    }

    @Test
    fun lensWithoutRequestIsNotConfirmed() {
        // 沒有要求就不該宣稱任何鏡頭已確認。
        assertFalse(CameraControlStatePolicy.isLensConfirmed(null, "0"))
    }

    // ------------------------------------------------------ State shape

    @Test
    fun zoomStateTypeMatchesCameraUiState() {
        val s: ZoomState = CameraControlStatePolicy.zoomState(2f, 2f, 1f, 5f)
        assertTrue(s.isUsable)
        assertEquals(1f, s.minRatio, 0.001f)
        assertEquals(5f, s.maxRatio, 0.001f)
    }

    @Test
    fun evStateTypeMatchesCameraUiState() {
        val s: EvState = CameraControlStatePolicy.evState(2, 2, 0.5f, -6, 6, true)
        assertTrue(s.isUsable)
        assertEquals(-3f, s.minEv, 0.001f)
        assertEquals(3f, s.maxEv, 0.001f)
    }
}
