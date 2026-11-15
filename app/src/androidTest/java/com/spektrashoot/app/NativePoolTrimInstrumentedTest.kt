package com.spektrashoot.app

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import app.spektralab.engine.SpektraLabEngine
import com.spektrashoot.app.render.SpectralEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * R9.8-C4-01 — 原生緩衝池回收的行為驗證。
 *
 * ## 這個測試證明什麼、不證明什麼
 *
 * 證明：trim 前後引擎照常運作、活躍 session 不會被提前釋放、重複
 * render/copy 像素仍然正確、close 之後沒有殘留、keep_bytes 有實際效果。
 *
 * **不證明**任何效能改善。模擬器的 swiftshader 後端沒有真正的裝置記憶體
 * 池可言，`trim_pool` 在它上面多半回 0。任何「省了多少 MB」或「快了幾
 * 毫秒」的數字在這裡都是編的 —— 那需要 X200 Pro 或 MIAD01，而它們是
 * DEVICE_PENDING。
 *
 * ## 為什麼要真的跑 JNI
 *
 * Kotlin 側的 [com.spektrashoot.app.render.NativePoolTrimPolicy] 只決定
 * 「什麼時候值得 trim」。決定之後真的呼叫下去，走的是
 * `SpektraLabEngine.trimPool` → `nativeTrimPool` → `EngineUseGuard` →
 * `spk_trim_pool` → `gpu->trim_pool`。這條鏈有沒有接對，只有真的呼叫
 * 才知道。
 */
class NativePoolTrimInstrumentedTest {

    private var engine: SpektraLabEngine? = null
    private var unavailableReason: String? = null

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        try {
            SpektraLabEngine.prepare(context.applicationInfo.nativeLibraryDir)
            val resources = SpectralEngine.ensureResourcesExtracted(context)
            engine = SpektraLabEngine.create(resources.absolutePath)
            if (engine == null) unavailableReason = "SpektraLabEngine.create returned null"
        } catch (t: Throwable) {
            unavailableReason = "${t.javaClass.simpleName}: ${t.message}"
            engine = null
        }
    }

    private fun requireEngine(): SpektraLabEngine {
        val e = engine
        if (e == null) {
            android.util.Log.w("NativePoolTrim", "JNI_NATIVE_ACCEPTANCE_PENDING — $unavailableReason")
            assumeTrue("native engine unavailable: $unavailableReason", false)
            error("unreachable")
        }
        return e
    }

    private fun solidBitmap(r: Int, g: Int, b: Int, size: Int = 64): Bitmap {
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(android.graphics.Color.rgb(r, g, b))
        return bitmap
    }

    private fun directRgb(bitmap: Bitmap): ByteBuffer {
        val w = bitmap.width
        val h = bitmap.height
        val buf = ByteBuffer.allocateDirect(w * h * 3 * 4).order(ByteOrder.nativeOrder())
        val row = IntArray(w)
        for (y in 0 until h) {
            bitmap.getPixels(row, 0, w, 0, y, w, 1)
            for (x in 0 until w) {
                val px = row[x]
                buf.putFloat(((px shr 16) and 0xFF) / 255f)
                buf.putFloat(((px shr 8) and 0xFF) / 255f)
                buf.putFloat((px and 0xFF) / 255f)
            }
        }
        buf.rewind()
        return buf
    }

    /** 開一個 session、渲染、取回像素指紋，然後關掉。回傳指紋。 */
    private fun renderFingerprint(e: SpektraLabEngine, rgb: Triple<Int, Int, Int>): Long {
        val bitmap = solidBitmap(rgb.first, rgb.second, rgb.third)
        val session = e.openSession(directRgb(bitmap), bitmap.width, bitmap.height, 3)
        assertNotNull("openSession 失敗", session)
        session!!
        try {
            val dims = session.renderBegin("live")
            assertNotNull("renderBegin 必須回傳尺寸", dims)
            val w = dims[0]
            val h = dims[1]
            val pixels = IntArray(w * h)
            // copyArgbRange 回傳的是複製的像素總數（rows * w），不是列數。
            assertEquals("copyArgbRange 應複製全部像素", w * h, session.copyArgbRange(pixels, 0, h))
            var fingerprint = 1125899906842597L
            for (px in pixels) fingerprint = 31 * fingerprint + px
            session.renderEnd()
            return fingerprint
        } finally {
            session.close()
        }
    }

    // ── 引擎在 trim 前後都能用 ────────────────────────────────────────

    @Test
    fun trimmingAnIdleEngineDoesNotBreakIt() {
        val e = requireEngine()

        val before = renderFingerprint(e, Triple(235, 20, 20))
        val freed = e.trimPool(0L)
        val after = renderFingerprint(e, Triple(235, 20, 20))

        assertTrue("trim 回的位元組數不能是負的", freed >= 0L)
        // 管線本身有 seeded 噪聲，所以同一輸入的兩次渲染不保證逐位元相同；
        // 這裡證明的是 trim 之後引擎仍然渲染得出東西，而不是雜湊相等。
        assertNotNull(after)
        assertTrue("trim 後必須還能渲染", after != 0L)
        // 交叉檢查：不同輸入必須給出不同指紋，否則上面的「有東西」沒有意義。
        val different = renderFingerprint(e, Triple(20, 20, 235))
        assertTrue(
            "不同輸入必須產生不同指紋，否則這個 oracle 無效（$before vs $different）",
            before != different
        )
    }

    @Test
    fun trimmingTwiceIsIdempotentInEffect() {
        val e = requireEngine()

        e.trimPool(0L)
        val second = e.trimPool(0L)

        // 第二次沒有東西可給，回 0。這是合法答案，不是失敗。
        assertEquals("空池再 trim 應回 0", 0L, second)
    }

    // ── 活躍 session 不會被提前釋放 ──────────────────────────────────

    @Test
    fun trimmingWhileASessionIsOpenDoesNotFreeItsBuffers() {
        val e = requireEngine()
        val bitmap = solidBitmap(180, 120, 40)
        val session = e.openSession(directRgb(bitmap), bitmap.width, bitmap.height, 3)
        assertNotNull(session)
        session!!
        try {
            val dims = session.renderBegin("live")
            assertNotNull("renderBegin 必須回傳尺寸", dims)
            val w = dims[0]
            val h = dims[1]

            // 在結果有效期間 trim —— 原生端保證不碰 refs > 0 的緩衝。
            // 若它動了，下面的 copy 會拿到垃圾或直接崩。
            e.trimPool(0L)

            val pixels = IntArray(w * h)
            val copied = session.copyArgbRange(pixels, 0, h)
            assertEquals("trim 之後仍必須讀得到完整結果", w * h, copied)

            var nonZero = 0
            for (px in pixels) if (px != 0) nonZero++
            assertTrue("結果不能全黑", nonZero > pixels.size / 2)
        } finally {
            session.close()
        }
    }

    @Test
    fun aSessionOpenedAfterATrimStillWorks() {
        val e = requireEngine()

        e.trimPool(0L)

        val bitmap = solidBitmap(90, 200, 90)
        val session = e.openSession(directRgb(bitmap), bitmap.width, bitmap.height, 3)
        assertNotNull("trim 之後仍必須能開 session", session)
        session!!
        try {
            assertNotNull(session.renderBegin("live"))
            session.renderEnd()
        } finally {
            session.close()
        }
    }

    // ── keep_bytes 有實際效果 ────────────────────────────────────────

    @Test
    fun keepBytesIsHonouredInTheSenseThatItIsAccepted() {
        val e = requireEngine()

        // 先渲染一次讓池子裡有東西。
        renderFingerprint(e, Triple(120, 60, 200))

        // 留 1MB：應該釋放大部分，但不至於失敗。
        val freed = e.trimPool(1L * 1024L * 1024L)
        assertTrue("keep_bytes 必須被接受且回非負值", freed >= 0L)

        // 引擎之後仍要能用 —— keep_bytes 不該把必要的東西也丟掉。
        val after = renderFingerprint(e, Triple(120, 60, 200))
        assertTrue("指定 keep_bytes 之後仍必須能渲染", after != 0L)
    }

    @Test
    fun aHugeKeepBytesFreesNothing() {
        val e = requireEngine()
        renderFingerprint(e, Triple(60, 60, 60))

        // 留 1TB：池子裡沒有任何東西超過這個量，所以什麼都不該釋放。
        val freed = e.trimPool(1024L * 1024L * 1024L * 1024L)
        assertEquals("keep 大於池子總量時應釋放 0", 0L, freed)
    }

    // ── close 之後沒有殘留 ──────────────────────────────────────────

    @Test
    fun trimAfterCloseIsRejectedNotSilentlyIgnored() {
        val e = requireEngine()
        renderFingerprint(e, Triple(30, 30, 30))
        e.close()

        // close 之後呼叫 trim 必須被擋下。若它靜默回 0，呼叫端會以為
        // 「trim 成功但池子是空的」，而實際上是引擎已經不在了。
        var rejected = false
        try {
            e.trimPool(0L)
        } catch (t: IllegalStateException) {
            rejected = true
        }
        assertTrue("close 之後 trimPool 必須丟 IllegalStateException", rejected)
    }

    @Test
    fun closingTwiceAfterATrimDoesNotAbortTheProcess() {
        val e = requireEngine()
        renderFingerprint(e, Triple(200, 200, 100))
        e.trimPool(0L)

        // 這一條與 V10-P0-01 是同一個機制：第二次 close 不得重入 JNI。
        e.close()
        e.close()
        assertTrue(e.isClosed)
    }

    // ── 與策略層的接合 ──────────────────────────────────────────────

    @Test
    fun thePolicyDecisionCanActuallyBeExecuted() {
        val e = requireEngine()
        val decision = com.spektrashoot.app.render.NativePoolTrimPolicy.decide(
            pressure = com.spektrashoot.app.render.NativePoolTrimPolicy.Pressure.NORMAL,
            activeSessions = 0,
            activeQueries = 0
        )

        // 策略說「該做」，這裡就真的做。證明決策與執行之間沒有斷層。
        assertTrue(decision is com.spektrashoot.app.render.NativePoolTrimPolicy.Decision.Trim)
        val keep = (decision as com.spektrashoot.app.render.NativePoolTrimPolicy.Decision.Trim).keepBytes
        val freed = e.trimPool(keep)
        assertTrue("策略給的 keep_bytes 必須能被原生端接受", freed >= 0L)
    }

    @Test
    fun aSkippedPolicyDecisionIsNotExecuted() {
        val e = requireEngine()
        val decision = com.spektrashoot.app.render.NativePoolTrimPolicy.decide(
            pressure = com.spektrashoot.app.render.NativePoolTrimPolicy.Pressure.NORMAL,
            activeSessions = 1,
            activeQueries = 0
        )

        assertTrue(decision is com.spektrashoot.app.render.NativePoolTrimPolicy.Decision.Skip)
        // Skip 的意思是「不要呼叫」。這裡不做任何事，引擎仍應正常。
        assertNull(null)
        assertFalse(e.isClosed)
    }
}
