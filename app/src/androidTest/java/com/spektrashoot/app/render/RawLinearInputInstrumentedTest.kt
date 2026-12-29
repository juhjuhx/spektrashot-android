package com.spektrashoot.app.render

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * B1-RAW-LINEAR: 真 DNG fixture 經 LibRaw JNI 解碼的實機/模擬器驗證。
 *
 * 需要 Android 裝置（androidTest）。未連接裝置時由 #43 標記 DEVICE_PENDING，
 * CI 於 hosted runner 不執行 instrumented tests。
 */
class RawLinearInputInstrumentedTest {

    private fun copyFixture(): File {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val out = File(ctx.cacheDir, "b1_linear_test_64x64.dng")
        ctx.assets.open("dng/linear_test_64x64.dng").use { input ->
            out.outputStream().use { output -> input.copyTo(output) }
        }
        return out
    }

    @Test
    fun realDngDecodesThroughLibRawWithLinearProPhotoMetadata() {
        val fixture = copyFixture()
        val raw = RawLinearInput.loadNative(fixture)
        assertNotNull("RawLinearInput.loadNative must decode the real DNG", raw)
        raw!!
        try {
            assertEquals(64, raw.width)
            assertEquals(64, raw.height)
            assertEquals("ProPhoto-RGB-linear", raw.colorSpace)
            assertEquals("linear", raw.transferTag)
            assertEquals(1, raw.orientation)
            assertEquals(512, raw.black)
            assertEquals(16383, raw.white)
            assertEquals(0, raw.cfa) // RGGB
            assertEquals(64 * 64 * 3 * 4L, raw.estimatedFloatRgbBytes)
            assertTrue("native handle must be non-zero", raw.nativeHandle != 0L)
            assertTrue("direct float buffer must be ready", raw.hasPixelBuffer())
            assertEquals(fixture.length(), raw.sourceFile.length())

            // Demosaiced linear pixels must be non-trivial and finite in [0,1].
            val fb = raw.directByteBuffer!!.duplicate().asFloatBuffer()
            var min = Float.MAX_VALUE
            var max = -Float.MAX_VALUE
            var sum = 0.0
            var nonZero = 0
            val n = 64 * 64 * 3
            for (i in 0 until n) {
                val v = fb.get(i)
                assertTrue("pixel must be finite", !v.isNaN() && !v.isInfinite())
                assertTrue("linear value must be in [0,1]: $v", v >= -0.001f && v <= 1.001f)
                min = minOf(min, v)
                max = maxOf(max, v)
                sum += v
                if (v > 0.0001f) nonZero++
            }
            assertTrue("decoded pixels must not be all black", nonZero > n / 10)
            assertTrue("decoded pixels must have range", max > min + 0.05f)
            assertTrue("decoded mean must be positive", sum / n > 0.001)
        } finally {
            RawLinearInput.release(raw.nativeHandle)
        }
    }

    @Test
    fun nativeHandleIsIndependentPerLoadAndDoubleReleaseIsSafe() {
        val fixture = copyFixture()
        val a = RawLinearInput.loadNative(fixture)
        val b = RawLinearInput.loadNative(fixture)
        assertNotNull(a)
        assertNotNull(b)
        assertTrue(a!!.nativeHandle != b!!.nativeHandle)
        RawLinearInput.release(a.nativeHandle)
        RawLinearInput.release(b.nativeHandle)
        // Double release must not crash or close another handle.
        RawLinearInput.release(a.nativeHandle)
        RawLinearInput.release(0L)
        assertTrue(true)
    }

    @Test
    fun missingFileFailsHonestlyWithNull() {
        val missing = File("/nonexistent/definitely_not_a_raw.dng")
        assertNull(RawLinearInput.loadNative(missing))
    }

    @Test
    fun corruptedDngFailsHonestlyWithNull() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val bad = File(ctx.cacheDir, "b1_corrupt.dng")
        bad.writeBytes(ByteArray(256) { 0x4A })
        assertNotNull(bad)
        assertNull(RawLinearInput.loadNative(bad))
    }

    @Test
    fun linearBufferOpensExistingSpectralSessionWhenVulkanIsAvailable() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val initialized = SpectralEngine.initialize(ctx)
        assumeTrue("Vulkan spectral engine unavailable on this device/runner", initialized)
        val fixture = copyFixture()
        val raw = RawLinearInput.loadNative(fixture)
        assertNotNull(raw)
        raw!!
        try {
            val session = SpectralEngine.openSessionFromLinear(
                raw.directByteBuffer!!, raw.width, raw.height
            )
            assertNotNull("openSessionFromLinear must accept the LibRaw buffer", session)
            session!!.close()
        } finally {
            RawLinearInput.release(raw.nativeHandle)
        }
    }
}
