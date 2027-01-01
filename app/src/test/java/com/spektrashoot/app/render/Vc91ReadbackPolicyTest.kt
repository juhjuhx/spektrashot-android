package com.spektrashoot.app.render

import com.spektrashoot.app.ui.state.ControlStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * vc91-C：A 路 readback 欄位未提供/不可用時只能是安全預設，
 * requested 不得冒充 confirmed；previewRequestedStage 不得捏造。
 */
class Vc91ReadbackPolicyTest {

    @Test
    fun missingAFieldsStaySafeDefaultsWithoutFabricatedConfirmation() {
        val mapped = Vc91ReadbackPolicy.mapFlash(
            requestedMode = null,
            currentFlashMode = 2,
            confirmedMode = null,
            rawStatus = null,
            reason = null,
            finderReady = false,
            bindEpoch = -1L
        )
        assertEquals(2, mapped.requestedMode)
        assertEquals(-1, mapped.confirmedMode)
        assertEquals(ControlStatus.IDLE, mapped.status)
        assertNull(mapped.reason)
    }

    @Test
    fun confirmedStatusWithoutConfirmedModeIsDowngradedToInconclusive() {
        val mapped = Vc91ReadbackPolicy.mapFlash(
            requestedMode = 3,
            currentFlashMode = 1,
            confirmedMode = null,
            rawStatus = ControlStatus.CONFIRMED,
            reason = "FLASH_READBACK_MISSING",
            finderReady = true,
            bindEpoch = 12L
        )
        assertEquals(3, mapped.requestedMode)
        assertEquals(-1, mapped.confirmedMode)
        assertEquals(ControlStatus.INCONCLUSIVE, mapped.status)
        assertEquals("FLASH_READBACK_MISSING", mapped.reason)
    }

    @Test
    fun unavailableFinderEpochCannotConfirmEvenWithStaleConfirmedMode() {
        val noFinder = Vc91ReadbackPolicy.mapFlash(
            requestedMode = 1,
            currentFlashMode = 1,
            confirmedMode = 2,
            rawStatus = ControlStatus.CONFIRMED,
            reason = "STALE",
            finderReady = false,
            bindEpoch = 9L
        )
        assertEquals(-1, noFinder.confirmedMode)
        assertEquals(ControlStatus.INCONCLUSIVE, noFinder.status)

        val badEpoch = Vc91ReadbackPolicy.mapFlash(
            requestedMode = 1,
            currentFlashMode = 1,
            confirmedMode = 2,
            rawStatus = ControlStatus.CONFIRMED,
            reason = "STALE",
            finderReady = true,
            bindEpoch = -1L
        )
        assertEquals(-1, badEpoch.confirmedMode)
        assertEquals(ControlStatus.INCONCLUSIVE, badEpoch.status)
    }

    @Test
    fun readyFinderReadbackPassesConfirmedValuesThrough() {
        val mapped = Vc91ReadbackPolicy.mapFlash(
            requestedMode = 3,
            currentFlashMode = 2,
            confirmedMode = 3,
            rawStatus = ControlStatus.CONFIRMED,
            reason = null,
            finderReady = true,
            bindEpoch = 5L
        )
        assertEquals(3, mapped.requestedMode)
        assertEquals(3, mapped.confirmedMode)
        assertEquals(ControlStatus.CONFIRMED, mapped.status)
    }

    @Test
    fun previewStageFallsBackToNativeOnlyWhenMissing() {
        assertEquals("NATIVE_ONLY", Vc91ReadbackPolicy.previewRequestedStage(null))
        assertEquals("NATIVE_ONLY", Vc91ReadbackPolicy.previewRequestedStage("   "))
        assertEquals("WITH_GPU", Vc91ReadbackPolicy.previewRequestedStage("WITH_GPU"))
    }
}
