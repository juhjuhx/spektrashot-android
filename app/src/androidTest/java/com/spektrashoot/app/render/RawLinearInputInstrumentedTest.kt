package com.spektrashoot.app.render

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.nio.ByteOrder

/**
 * B1-RAW-LINEAR: 真 DNG fixture 經 LibRaw JNI 解碼的實機/模擬器驗證。
 *
 * 需要 Android 裝置（androidTest）。未連接裝置時由 #43 標記 DEVICE_PENDING，
 * CI 於 hosted runner 不執行 instrumented tests。
 *
 * #43 8179431539 acceptance (c) 修正：
 *  - fixture 在 androidTest/assets → 可能只打進 test APK，先找 instrumentation.context，再退回 targetContext
 *  - direct ByteBuffer 的 float 讀取必須 order(ByteOrder.nativeOrder())
 *  - idata.filters 是 LibRaw packed CFA，不得假設 0=RGGB；sizes.flip 是 LibRaw flip，不是 EXIF 1..8
 *  - 新的單次消耗契約：loadNative 回傳 nativeHandle=0（LibRaw image 拷貝後已關閉）
 */
class RawLinearInputInstrumentedTest {

    private fun testAssets(): android.content.res.AssetManager =
        InstrumentationRegistry.getInstrumentation().context.assets

    private fun copyFixture(): File {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val out = File(ctx.cacheDir, "b1_linear_test_64x64.dng")
        val assetName = "dng/linear_test_64x64.dng"
        val source = try {
            testAssets().open(assetName)
        } catch (_: Throwable) {
            ctx.assets.open(assetName)
        }
        source.use { input ->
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
            // sizes.flip 是 LibRaw flip code（0..7），不是 EXIF orientation 1..8；只檢查語意範圍。
            assertTrue("LibRaw flip code must be in 0..8: ${raw.orientation}", raw.orientation in 0..8)
            // filters 是 LibRaw packed CFA（非 0=RGGB）；這支線性 DNG fixture 允許 0 或 packed 值。
            assertTrue("LibRaw filters must be non-negative packed CFA: ${raw.cfa}", raw.cfa >= 0)
            assertEquals(64 * 64 * 3 * 4L, raw.estimatedFloatRgbBytes)
            // 單次消耗契約：LibRaw image 已在 native copy 後關閉，回傳物件不再握有 native handle。
            assertEquals("native handle must be consumed (0) after loadNative", 0L, raw.nativeHandle)
            assertTrue("direct float buffer must be ready", raw.hasPixelBuffer())
            assertEquals(fixture.length(), raw.sourceFile.length())
            assertTrue("source sha256 must be 64 hex chars", raw.sourceSha256.length == 64)

            // Demosaiced linear pixels must be non-trivial and finite in [0,1].
            val fb = raw.directByteBuffer!!.duplicate()
                .order(ByteOrder.nativeOrder()).asFloatBuffer()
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
    fun twoLoadsOwnIndependentBuffersAndReleaseIsIdempotent() {
        val fixture = copyFixture()
        val a = RawLinearInput.loadNative(fixture)
        val b = RawLinearInput.loadNative(fixture)
        assertNotNull(a)
        assertNotNull(b)
        // 每次 loadNative 各自配置 direct buffer（不同物件、不同底層記憶體）且 handle 已消耗。
        assertTrue(a!!.directByteBuffer !== b!!.directByteBuffer)
        assertEquals(0L, a.nativeHandle)
        assertEquals(0L, b.nativeHandle)
        assertEquals(a.sourceSha256, b.sourceSha256)
        // idempotent release（0 與重複呼叫皆為 no-op，且不影響另一份 buffer）
        RawLinearInput.release(a.nativeHandle)
        RawLinearInput.release(b.nativeHandle)
        RawLinearInput.release(0L)
        RawLinearInput.release(b.nativeHandle)
        val fb = b.directByteBuffer!!.duplicate()
            .order(ByteOrder.nativeOrder()).asFloatBuffer()
        assertTrue("buffer B must still be readable after releases", fb.capacity() >= 64 * 64 * 3)
        assertTrue("buffer B must not be zeroed by releasing handle 0", fb.get(0).isFinite())
    }

    @Test
    fun interruptedThreadCancelsBeforeDecodeAndReturnsNull() {
        val fixture = copyFixture()
        Thread.currentThread().interrupt()
        val raw = try {
            RawLinearInput.loadNative(fixture)
        } finally {
            Thread.interrupted() // clear the flag for the rest of the suite
        }
        assertNull("cancelled load must not decode/allocate", raw)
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
    fun admissionRejectsOversizedGeometryBeforeNativeDecode() {
        // 用真實 fixture 檔頭幾何（64x64）＋極小 ceiling：必須在解碼前拒絕。
        val fixture = copyFixture()
        val geom = RawAdmissionPolicy.readGeometry(fixture)
        assertNotNull("real DNG fixture must expose TIFF geometry", geom)
        val est = RawAdmissionPolicy.estimatePeakBytes(geom!!.width, geom.height)
        val denied = RawAdmissionPolicy.decide(geom.width, geom.height, est - 1L)
        assertTrue(!denied.admitted)
        assertTrue(denied.reason!!.startsWith("RAW_ADMISSION:OVER_CEILING_"))
        val admitted = RawAdmissionPolicy.decide(geom.width, geom.height, est)
        assertTrue(admitted.admitted)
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
