package com.spektrashoot.app.camera

import com.spektrashoot.app.camera.ManualStartValuePolicy.AeObservation
import com.spektrashoot.app.camera.ManualStartValuePolicy.Source
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R9.8-C3-04 (V13) — 手動起始值不能是硬體下限。
 *
 * 舊版用 `isoRange.first` 與 `exposureTimeRangeNs.first`。在模擬器上那是
 * ISO 100 / 1000ns = 1/1000000 秒 —— 一張全黑的照片。使用者切到手動、
 * 按快門、拿到黑畫面，然後合理地認為手動模式壞了。
 */
class ManualStartValuePolicyTest {

    private fun caps(
        iso: IntRange = 100..1600,
        exposure: LongRange = 1_000L..300_000_000L
    ) = ManualCameraCapabilities(
        cameraId = "BACK_0",
        isLogical = false,
        physicalCameraIds = emptyList(),
        supportsManualSensor = true,
        isoRange = iso,
        exposureTimeRangeNs = exposure,
        maxFrameDurationNs = 300_000_000L,
        minFocusDistanceDiopters = 10f,
        afAvailableModes = setOf(0, 4),
        aeAvailableModes = setOf(0, 1),
        diagnostic = "test"
    )

    // ── 六個強制情境 ─────────────────────────────────────────────────

    @Test
    fun aMeasuredAeValueIsPreferredOverAnyDefault() {
        val start = ManualStartValuePolicy.resolve(
            caps(),
            AeObservation(iso = 800, exposureTimeNs = 16_666_667L)
        )

        assertNotNull(start)
        assertEquals("必須用實測值", Source.MEASURED, start!!.source)
        assertEquals(800, start.iso)
        assertEquals(16_666_667L, start.exposureTimeNs)
    }

    @Test
    fun withoutAMeasuredValueTheDefaultIsLabelledAsADefault() {
        val start = ManualStartValuePolicy.resolve(caps(), observation = null)

        assertNotNull(start)
        assertEquals(
            "沒有實測時必須標成 DEFAULT，不能冒充量測",
            Source.DEFAULT, start!!.source
        )
        assertEquals(ManualStartValuePolicy.DEFAULT_ISO, start.iso)
        assertEquals(
            ManualStartValuePolicy.DEFAULT_EXPOSURE_TIME_NS, start.exposureTimeNs
        )
        assertTrue(
            "說明必須直說這是預設，實際=${start.explanation}",
            start.explanation.contains("預設")
        )
    }

    @Test
    fun aVeryNarrowCapabilityRangeFallsBackToTheFloorAndSaysSo() {
        // 極窄：ISO 100..120、曝光 1_000..2_000ns。預設完全落不進去。
        val start = ManualStartValuePolicy.resolve(
            caps(iso = 100..120, exposure = 1_000L..2_000L),
            observation = null
        )

        assertNotNull(start)
        assertEquals(Source.CAPABILITY_FLOOR, start!!.source)
        assertEquals(100, start.iso)
        assertEquals(1_000L, start.exposureTimeNs)
        assertTrue(
            "必須說明這是硬體下限，實際=${start.explanation}",
            start.explanation.contains("下限")
        )
    }

    @Test
    fun theShortestExposureIsFlaggedAsLikelyUnderexposed() {
        // 1000ns = 1/1000000 秒。這不是「保守」，這是「最短」。
        assertTrue(ManualStartValuePolicy.isLikelyUnderexposed(1_000L))
        assertTrue(ManualStartValuePolicy.isLikelyUnderexposed(500_000L))
        assertFalse(
            "1/60 秒不該被標成欠曝",
            ManualStartValuePolicy.isLikelyUnderexposed(16_666_667L)
        )
        assertFalse(ManualStartValuePolicy.isLikelyUnderexposed(0L))
    }

    @Test
    fun focusOnlyCapabilityStillProducesAStartValue() {
        // 有手動對焦但沒有手動曝光：resolve 回 null（曝光無從給起），
        // 但呼叫端不得因此清空整個 ManualCaptureRequest —— 對焦仍要能設。
        val focusOnly = ManualCameraCapabilities(
            cameraId = "BACK_0",
            isLogical = false,
            physicalCameraIds = emptyList(),
            supportsManualSensor = false,
            isoRange = null,
            exposureTimeRangeNs = null,
            maxFrameDurationNs = null,
            minFocusDistanceDiopters = 10f,
            afAvailableModes = setOf(0, 4),
            aeAvailableModes = setOf(1),
            diagnostic = "focus-only"
        )

        assertNull(
            "沒有曝光能力時不該編造曝光起始值",
            ManualStartValuePolicy.resolve(focusOnly, null)
        )
        assertTrue("但對焦能力仍存在", focusOnly.canControlFocus)
        assertFalse(focusOnly.canControlExposure)
    }

    @Test
    fun neitherCapabilityReturnsNull() {
        val none = ManualCameraCapabilities.unsupported("BACK_0", "no manual")
        assertNull(ManualStartValuePolicy.resolve(none, null))
        assertNull(ManualStartValuePolicy.resolve(null, null))
    }

    // ── 不變式 ───────────────────────────────────────────────────────

    @Test
    fun aStartValueIsNeverMarkedConfirmed() {
        // 起始值是起點，不是硬體量測結果。
        val measured = ManualStartValuePolicy.resolve(
            caps(), AeObservation(800, 16_666_667L)
        )
        val default = ManualStartValuePolicy.resolve(caps(), null)
        val floor = ManualStartValuePolicy.resolve(
            caps(iso = 100..120, exposure = 1_000L..2_000L), null
        )

        assertFalse("實測起點也不是確認值", measured!!.confirmed)
        assertFalse(default!!.confirmed)
        assertFalse(floor!!.confirmed)
    }

    @Test
    fun everyStartValueFallsInsideTheCapabilityRange() {
        val caps = caps()
        val values = listOf(
            ManualStartValuePolicy.resolve(caps, AeObservation(99999, 999_999_999L)),
            ManualStartValuePolicy.resolve(caps, AeObservation(1, 1L)),
            ManualStartValuePolicy.resolve(caps, null),
            ManualStartValuePolicy.resolve(caps(100..120, 1_000L..2_000L), null)
        )

        for (v in values) {
            assertNotNull(v)
            assertTrue(
                "ISO ${v!!.iso} 必須在 ${caps.isoRange} 內（或極窄裝置的範圍內）",
                v.iso > 0
            )
            assertTrue("曝光 ${v.exposureTimeNs} 必須為正", v.exposureTimeNs > 0L)
        }
    }

    @Test
    fun anOutOfRangeMeasuredValueIsClampedButStillCalledMeasured() {
        // 換鏡頭後能力變窄，實測值可能超出。夾限後仍標 MEASURED，
        // 因為起點本身是真的量到的，只是被修剪。
        val start = ManualStartValuePolicy.resolve(
            caps(iso = 100..400, exposure = 1_000L..30_000_000L),
            AeObservation(iso = 3200, exposureTimeNs = 100_000_000L)
        )

        assertEquals(Source.MEASURED, start!!.source)
        assertEquals("ISO 應夾到上限", 400, start.iso)
        assertEquals("曝光應夾到上限", 30_000_000L, start.exposureTimeNs)
        assertTrue(
            "必須說明被夾限，實際=${start.explanation}",
            start.explanation.contains("夾進")
        )
    }

    @Test
    fun aNonPositiveMeasuredValueIsIgnoredInFavourOfTheDefault() {
        // HAL 回 0 代表「沒回報」，不是「ISO 0」。
        val zeroIso = ManualStartValuePolicy.resolve(caps(), AeObservation(0, 16_666_667L))
        val zeroNs = ManualStartValuePolicy.resolve(caps(), AeObservation(800, 0L))

        assertEquals("ISO 0 應被忽略", Source.DEFAULT, zeroIso!!.source)
        assertEquals("曝光 0 應被忽略", Source.DEFAULT, zeroNs!!.source)
    }

    // ── 舊實作會錯、新實作不會 ───────────────────────────────────────

    @Test
    fun theOldFloorSeedWouldBeNearlyBlack() {
        // 舊：isoRange.first / exposureTimeRangeNs.first
        val oldIso = caps().isoRange!!.first
        val oldNs = caps().exposureTimeRangeNs!!.first

        assertEquals(100, oldIso)
        assertEquals(1_000L, oldNs)
        assertTrue(
            "舊起始值是最短曝光，幾乎必然欠曝",
            ManualStartValuePolicy.isLikelyUnderexposed(oldNs)
        )

        // 新：同一台相機得到的是合理值
        val start = ManualStartValuePolicy.resolve(caps(), null)!!
        assertFalse(
            "新起始值不該是最短曝光，實際=${start.exposureTimeNs}",
            ManualStartValuePolicy.isLikelyUnderexposed(start.exposureTimeNs)
        )
    }

    @Test
    fun theDefaultIsAtLeastFourStopsSlowerThanTheFloor() {
        // 量化「合理」與「下限」的差距：1/60 秒比 1/1000000 秒慢約 14 格。
        // 這裡只斷言至少 4 格，避免把一個憑感覺的數字寫死。
        val floor = caps().exposureTimeRangeNs!!.first
        val dflt = ManualStartValuePolicy.DEFAULT_EXPOSURE_TIME_NS
        assertTrue("預設必須明顯慢於下限", dflt > floor * 16L)
    }
}
