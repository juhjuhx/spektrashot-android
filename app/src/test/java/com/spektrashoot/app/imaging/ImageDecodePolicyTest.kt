package com.spektrashoot.app.imaging

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P1-2 — ImageDecoder 非 ARGB_8888 的安全轉換與記憶體准入。
 *
 * 舊程式碼只轉 `HARDWARE`，其餘非 ARGB_8888 直接放行；而且 catch 到 OOM
 * 沒有回報給 MemoryBudgetController，連續 OOM 的收緊收不到訊號。
 */
class ImageDecodePolicyTest {

    @Test
    fun onlyArgb8888NeedsNoConversion() {
        val plan = ImageDecodePolicy.planFor(ImageDecodePolicy.DecodedConfig.ARGB_8888)
        assertFalse(plan.needsConversion)
        assertEquals(ImageDecodePolicy.DecodedConfig.ARGB_8888, plan.target)
    }

    @Test
    fun everyOtherConfigIsConvertedToArgb8888() {
        val others = listOf(
            ImageDecodePolicy.DecodedConfig.HARDWARE,
            ImageDecodePolicy.DecodedConfig.RGB_565,
            ImageDecodePolicy.DecodedConfig.RGBA_F16,
            ImageDecodePolicy.DecodedConfig.OTHER,
            null
        )
        for (config in others) {
            val plan = ImageDecodePolicy.planFor(config)
            assertTrue("config=$config 必須轉換，不可原樣放行", plan.needsConversion)
            assertEquals(
                "config=$config 的目標必須是 ARGB_8888",
                ImageDecodePolicy.DecodedConfig.ARGB_8888,
                plan.target
            )
        }
    }

    @Test
    fun estimatedBytesUsesFourBytesPerPixel() {
        assertEquals(4L, ImageDecodePolicy.estimatedBytes(1, 1))
        assertEquals(4_000_000L, ImageDecodePolicy.estimatedBytes(1000, 1000))
        assertEquals(4L * 4000L * 3000L, ImageDecodePolicy.estimatedBytes(4000, 3000))
    }

    @Test
    fun estimatedBytesRejectsInvalidDimensions() {
        assertEquals(0L, ImageDecodePolicy.estimatedBytes(0, 100))
        assertEquals(0L, ImageDecodePolicy.estimatedBytes(100, 0))
        assertEquals(0L, ImageDecodePolicy.estimatedBytes(-1, 100))
    }

    @Test
    fun nextSampleDoublesUpToTheCap() {
        assertEquals(2, ImageDecodePolicy.nextSample(1))
        assertEquals(4, ImageDecodePolicy.nextSample(2))
        assertEquals(64, ImageDecodePolicy.nextSample(32))
        assertEquals(0, ImageDecodePolicy.nextSample(64))
        assertEquals(0, ImageDecodePolicy.nextSample(128))
        assertEquals(0, ImageDecodePolicy.nextSample(0))
    }

    @Test
    fun canRetryFollowsNextSample() {
        assertTrue(ImageDecodePolicy.canRetry(1))
        assertTrue(ImageDecodePolicy.canRetry(32))
        assertFalse(ImageDecodePolicy.canRetry(64))
        assertFalse(ImageDecodePolicy.canRetry(0))
    }

    @Test
    fun admitAcceptsWhenBudgetAllows() {
        val admission = ImageDecodePolicy.admit(
            config = ImageDecodePolicy.DecodedConfig.RGB_565,
            width = 100,
            height = 100,
            sample = 1,
            canAllocate = { true }
        )
        assertTrue(admission is ImageDecodePolicy.Admission.Accept)
        assertTrue(
            "RGB_565 即使預算允許也必須標記要轉換",
            (admission as ImageDecodePolicy.Admission.Accept).needsConversion
        )
    }

    @Test
    fun admitRetriesWithDoubledSampleWhenBudgetRejects() {
        val admission = ImageDecodePolicy.admit(
            config = ImageDecodePolicy.DecodedConfig.ARGB_8888,
            width = 4000,
            height = 3000,
            sample = 2,
            canAllocate = { false }
        )
        assertTrue(admission is ImageDecodePolicy.Admission.Retry)
        val retry = admission as ImageDecodePolicy.Admission.Retry
        assertEquals(4, retry.sample)
        assertTrue(retry.reason.contains("MEMORY_REJECTED"))
    }

    @Test
    fun admitGivesUpAtMaxSample() {
        val admission = ImageDecodePolicy.admit(
            config = ImageDecodePolicy.DecodedConfig.ARGB_8888,
            width = 4000,
            height = 3000,
            sample = 64,
            canAllocate = { false }
        )
        assertTrue(admission is ImageDecodePolicy.Admission.GiveUp)
        assertTrue(
            (admission as ImageDecodePolicy.Admission.GiveUp).reason.contains("MEMORY_REJECTED_AT_MAX_SAMPLE")
        )
    }

    @Test
    fun admitGivesUpOnInvalidDimensions() {
        val admission = ImageDecodePolicy.admit(
            config = ImageDecodePolicy.DecodedConfig.ARGB_8888,
            width = 0,
            height = 0,
            sample = 1,
            canAllocate = { true }
        )
        assertTrue(admission is ImageDecodePolicy.Admission.GiveUp)
        assertTrue(
            (admission as ImageDecodePolicy.Admission.GiveUp).reason.contains("INVALID_DIMENSIONS")
        )
    }

    @Test
    fun admitPassesTheExactByteEstimateToTheBudgetQuery() {
        var seen = -1L
        ImageDecodePolicy.admit(
            config = ImageDecodePolicy.DecodedConfig.ARGB_8888,
            width = 100,
            height = 200,
            sample = 1,
            canAllocate = { bytes ->
                seen = bytes
                true
            }
        )
        assertEquals(100L * 200L * 4L, seen)
    }

    @Test
    fun reportOutOfMemoryForwardsToTheHook() {
        var forwarded: OutOfMemoryError? = null
        val oome = OutOfMemoryError("decode failed")
        ImageDecodePolicy.reportOutOfMemory({ forwarded = it }, oome)
        assertEquals(oome, forwarded)
    }
}
