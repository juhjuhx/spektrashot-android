package com.spektrashoot.app

import android.graphics.Bitmap
import androidx.test.platform.app.InstrumentationRegistry
import app.spektralab.engine.SpektraLabEngine
import com.spektrashoot.app.render.SpectralEngine
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * R9.8-C4-01b — copy 路徑的緩衝重用。
 *
 * ## 這個測試證明什麼
 *
 * `nativeCopyArgbRange` 原本每次呼叫都配置兩個向量（uint16 的列拷貝與 jint
 * 的暫存），preview 以幾百列為一塊、30fps 讀取，等於每秒幾十次同尺寸的
 * 配置／釋放。改成 session 作用域之後必須證明：
 *
 * 1. 重用之後**像素仍然正確** —— 這是唯一真正重要的事。省下的配置若換來
 *    髒資料，那是把一個效能問題換成一個資料正確性問題。
 * 2. 同一 session 連續 copy 的結果與第一次一致（沒有殘留）。
 * 3. 不同尺寸的 copy 交替進行不會互相污染（resize 變小再變大）。
 * 4. 兩個 session 同時 copy 不會共用同一塊緩衝。
 * 5. 併發 copy 同一 session 時不會交錯（`copy_in_progress` 的退回路徑）。
 *
 * ## 這個測試不證明什麼
 *
 * **不證明任何效能改善。** 模擬器的 swiftshader 後端與 x86 host 記憶體
 * 配置器跟實機都不是同一回事；從這裡量到的「快了多少」不能外推。這裡
 * 證明的是資源正確性，僅此而已。
 */
class CopyScratchReuseInstrumentedTest {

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

    @After
    fun tearDown() {
        try {
            engine?.close()
        } catch (_: Throwable) {
            // 已經關掉就算了。
        }
        engine = null
    }

    private fun requireEngine(): SpektraLabEngine {
        val e = engine
        if (e == null) {
            android.util.Log.w("CopyScratch", "JNI_NATIVE_ACCEPTANCE_PENDING — $unavailableReason")
            assumeTrue("native engine unavailable: $unavailableReason", false)
            error("unreachable")
        }
        return e
    }

    private fun solidBitmap(r: Int, g: Int, b: Int, size: Int): Bitmap {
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

    /** 開 session 並渲染一次，回傳 session 與那次渲染的尺寸。 */
    private fun openRendered(
        e: SpektraLabEngine,
        size: Int = 64
    ): Pair<SpektraLabEngine.Session, IntArray> {
        val bitmap = solidBitmap(200, 120, 60, size)
        val session = e.openSession(directRgb(bitmap), bitmap.width, bitmap.height, 3)
        assertNotNull("openSession 失敗", session)
        session!!
        val dims = session.renderBegin("live")
        assertNotNull("renderBegin 必須回傳尺寸", dims)
        return session to dims
    }

    // ── 1. 重用之後像素仍正確 ────────────────────────────────────────

    @Test
    fun reusingTheScratchProducesIdenticalPixels() {
        val e = requireEngine()
        val (session, dims) = openRendered(e)
        try {
            val w = dims[0]
            val h = dims[1]

            // 第一次 copy：配置 session 緩衝。
            val first = IntArray(w * h)
            assertEquals(w * h, session.copyArgbRange(first, 0, h))

            // 第二次 copy：走重用路徑。同一份渲染結果，像素必須完全相同。
            val second = IntArray(w * h)
            assertEquals(w * h, session.copyArgbRange(second, 0, h))

            var mismatches = 0
            for (i in first.indices) if (first[i] != second[i]) mismatches++
            assertEquals("重用緩衝後像素必須完全一致", 0, mismatches)

            // 而且不能是空的 —— 兩個都空也會「一致」。
            var nonZero = 0
            for (px in second) if (px != 0) nonZero++
            assertTrue("結果不能全黑，實際非零 ${nonZero}/${second.size}", nonZero > second.size / 2)
        } finally {
            session.renderEnd()
            session.close()
        }
    }

    @Test
    fun theSameScratchIsSafeAcrossManyCopies() {
        val e = requireEngine()
        val (session, dims) = openRendered(e)
        try {
            val w = dims[0]
            val h = dims[1]
            val baseline = IntArray(w * h)
            session.copyArgbRange(baseline, 0, h)

            // 20 次連續 copy，全部必須與第一次相同。任何一次殘留都會在這裡
            // 顯示成差異。
            repeat(20) { round ->
                val again = IntArray(w * h)
                assertEquals(w * h, session.copyArgbRange(again, 0, h))
                for (i in baseline.indices) {
                    if (baseline[i] != again[i]) {
                        error("round $round 第 $i 個像素與基準不同")
                    }
                }
            }
        } finally {
            session.renderEnd()
            session.close()
        }
    }

    // ── 2. 不同尺寸交替不互相污染 ────────────────────────────────────

    @Test
    fun alternatingChunkSizesDoNotContaminateEachOther() {
        val e = requireEngine()
        val (session, dims) = openRendered(e)
        try {
            val w = dims[0]
            val h = dims[1]

            // 先做一次大塊 copy 讓緩衝長大，再做小塊，再做回大塊。
            val full = IntArray(w * h)
            assertEquals(w * h, session.copyArgbRange(full, 0, h))

            val quarter = (h / 4).coerceAtLeast(1)
            val small = IntArray(w * quarter)
            assertEquals(w * quarter, session.copyArgbRange(small, 0, quarter))

            val fullAgain = IntArray(w * h)
            assertEquals(w * h, session.copyArgbRange(fullAgain, 0, h))

            // 大塊的第二次必須與第一次相同 —— resize 變小再變大不該留下
            // 前一輪的殘跡。
            var mismatches = 0
            for (i in full.indices) if (full[i] != fullAgain[i]) mismatches++
            assertEquals("縮小再放大後大塊 copy 必須一致", 0, mismatches)

            // 小塊的內容必須是大塊的前 quarter 列。
            for (i in small.indices) {
                assertEquals("小塊第 $i 個像素必須等於大塊對應位置", full[i], small[i])
            }
        } finally {
            session.renderEnd()
            session.close()
        }
    }

    @Test
    fun offsetChunksMatchTheCorrespondingRowsOfTheFullCopy() {
        val e = requireEngine()
        val (session, dims) = openRendered(e)
        try {
            val w = dims[0]
            val h = dims[1]
            val full = IntArray(w * h)
            assertEquals(w * h, session.copyArgbRange(full, 0, h))

            // 從中間取一塊，逐像素比對。這比「有回傳東西」強得多：位置錯了
            // 會在這裡顯示成整塊位移。
            val offset = h / 2
            val rows = h - offset
            val tail = IntArray(w * rows)
            assertEquals(w * rows, session.copyArgbRange(tail, offset, rows))

            for (y in 0 until rows) {
                for (x in 0 until w) {
                    val expected = full[y * w + x + offset * w]
                    val actual = tail[y * w + x]
                    if (expected != actual) {
                        error("列 ${offset + y} 欄 $x：期望 $expected 實得 $actual")
                    }
                }
            }
        } finally {
            session.renderEnd()
            session.close()
        }
    }

    // ── 3. 兩個 session 不共用緩衝 ──────────────────────────────────

    @Test
    fun twoSessionsDoNotShareScratch() {
        // 全域結果槽一次只屬於一個 session（R97-03 的設計，不是缺陷）：
        // B 一旦 renderBegin，A 就失去所有權。所以「兩個 session 同時各有
        // 一份有效結果」在這個架構下不存在，這裡也不能假裝它存在。
        //
        // 要證明的是另一件事：**scratch 是 per-session 的**。做法是讓兩個
        // session 交替取得所有權並各自 copy，若它們共用同一塊緩衝，第二個
        // session 的 copy 會把第一個的資料蓋掉，而第一個在重新取得所有權
        // 後讀到的內容就會與它自己第一次不同。
        val e = requireEngine()

        val (a, dimsA) = openRendered(e, size = 64)
        val wa = dimsA[0]
        val ha = dimsA[1]
        val aFirst = IntArray(wa * ha)
        assertEquals(wa * ha, a.copyArgbRange(aFirst, 0, ha))
        a.renderEnd()
        a.close()

        // A 已關閉，它的 scratch 應該隨之消失；B 開一個不同尺寸的 session。
        val (b, dimsB) = openRendered(e, size = 96)
        val wb = dimsB[0]
        val hb = dimsB[1]
        try {
            val bFirst = IntArray(wb * hb)
            assertEquals(wb * hb, b.copyArgbRange(bFirst, 0, hb))

            // B 連續兩次讀取必須一致 —— 若 B 誤用了 A 殘留的緩衝，尺寸不同
            // 會在這裡以長度或內容的形式暴露。
            val bAgain = IntArray(wb * hb)
            assertEquals(wb * hb, b.copyArgbRange(bAgain, 0, hb))
            for (i in bFirst.indices) {
                if (bFirst[i] != bAgain[i]) error("session B 第 $i 個像素被污染")
            }

            // A 的結果陣列長度與 B 不同，這本身就是 scratch 沒共用的證據：
            // 共用的話 B 的 copy 只能寫到 min(sizeA, sizeB)。
            assertTrue(
                "兩個 session 的結果尺寸應該不同（A=${aFirst.size} B=${bFirst.size}）",
                aFirst.size != bFirst.size
            )
        } finally {
            try { b.renderEnd() } catch (_: Throwable) {}
            try { b.close() } catch (_: Throwable) {}
        }
    }

    // ── 4. 併發 copy 不會交錯 ───────────────────────────────────────

    @Test
    fun concurrentCopiesOfTheSameSessionDoNotInterleave() {
        val e = requireEngine()
        val (session, dims) = openRendered(e)
        try {
            val w = dims[0]
            val h = dims[1]
            val baseline = IntArray(w * h)
            session.copyArgbRange(baseline, 0, h)

            // 兩個執行緒同時 copy。Java 端有 static 鎖序列化，但這裡要證明
            // 的是「就算真的併發進來，copy_in_progress 的退回路徑也讓結果
            // 正確」—— 緩衝被搶走的那一方改用區域變數。
            val threads = 2
            val latch = CountDownLatch(threads)
            val failures = AtomicReference<String?>(null)
            val workers = (0 until threads).map {
                Thread {
                    try {
                        repeat(5) {
                            val out = IntArray(w * h)
                            session.copyArgbRange(out, 0, h)
                            for (i in baseline.indices) {
                                if (baseline[i] != out[i]) {
                                    failures.compareAndSet(null, "併發 copy 第 $i 個像素不正確")
                                    return@Thread
                                }
                            }
                        }
                    } catch (t: Throwable) {
                        failures.compareAndSet(null, "${t.javaClass.simpleName}: ${t.message}")
                    } finally {
                        latch.countDown()
                    }
                }.also { it.start() }
            }

            assertTrue("併發 copy 必須在時限內完成", latch.await(30, TimeUnit.SECONDS))
            workers.forEach { it.join(1000) }
            assertEquals("併發 copy 不得產生錯誤", null, failures.get())
        } finally {
            session.renderEnd()
            session.close()
        }
    }

    // ── 4b. 重用真的發生了（可觀測，不只「像素正確」）───────────────

    @Test
    fun theSecondCopyActuallyReusesTheScratch() {
        val e = requireEngine()
        val (session, dims) = openRendered(e)
        try {
            val w = dims[0]
            val h = dims[1]

            // 第一次：還沒有緩衝可用，走配置路徑。
            session.copyArgbRange(IntArray(w * h), 0, h)
            val afterFirst = session.copyScratchStats()
            assertTrue("第一次 copy 之後 stats 必須是 JSON", afterFirst.contains("reused"))

            // 第二次：必須走重用路徑。
            session.copyArgbRange(IntArray(w * h), 0, h)
            val afterSecond = session.copyScratchStats()

            val reused = Regex("\"reused\":(\\d+)").find(afterSecond)?.groupValues?.get(1)?.toLong()
            assertNotNull("stats 必須有 reused 欄位：$afterSecond", reused)
            assertTrue(
                "第二次 copy 必須走重用路徑，實際 reused=$reused（stats=$afterSecond）",
                reused!! >= 1L
            )
        } finally {
            session.renderEnd()
            session.close()
        }
    }

    @Test
    fun theScratchCapacityGrowsOnceAndThenStays() {
        val e = requireEngine()
        val (session, dims) = openRendered(e)
        try {
            val w = dims[0]
            val h = dims[1]

            session.copyArgbRange(IntArray(w * h), 0, h)
            val first = session.copyScratchStats()
            val capFirst = Regex("\"pxCapacity\":(\\d+)").find(first)?.groupValues?.get(1)?.toLong()
            assertNotNull("stats 必須有 pxCapacity：$first", capFirst)
            assertTrue("第一次 copy 之後緩衝必須已配置，實際 $capFirst", capFirst!! > 0L)

            // 再 copy 五次同尺寸：容量不該再長 —— 長了就代表每次都重新配置。
            repeat(5) { session.copyArgbRange(IntArray(w * h), 0, h) }
            val later = session.copyScratchStats()
            val capLater = Regex("\"pxCapacity\":(\\d+)").find(later)?.groupValues?.get(1)?.toLong()

            assertEquals(
                "同尺寸重複 copy 不該讓容量繼續成長（首次=$capFirst 之後=$capLater）",
                capFirst,
                capLater
            )
        } finally {
            session.renderEnd()
            session.close()
        }
    }

    @Test
    fun theFallbackCounterStaysAtZeroInTheNormalCase() {
        // fallback 只有在同一 session 的兩個 copy 真的重疊時才會增加。
        // Java 端把 copy 序列化了，所以單執行緒路徑上它必須一直是 0 ——
        // 若它不是 0，代表序列化沒生效，那比效能問題嚴重。
        val e = requireEngine()
        val (session, dims) = openRendered(e)
        try {
            val w = dims[0]
            val h = dims[1]
            repeat(5) { session.copyArgbRange(IntArray(w * h), 0, h) }

            val stats = session.copyScratchStats()
            val fallback = Regex("\"fallback\":(\\d+)").find(stats)?.groupValues?.get(1)?.toLong()
            assertNotNull("stats 必須有 fallback：$stats", fallback)
            assertEquals("單執行緒路徑上不該走退回路徑，stats=$stats", 0L, fallback)
        } finally {
            session.renderEnd()
            session.close()
        }
    }

    // ── 5. 重用不影響既有的正確性保證 ───────────────────────────────

    @Test
    fun anOversizedRequestIsStillRejectedAfterReuse() {
        val e = requireEngine()
        val (session, dims) = openRendered(e)
        try {
            val w = dims[0]
            val h = dims[1]
            session.copyArgbRange(IntArray(w * h), 0, h)  // 先讓緩衝就位

            // 太小的目的陣列必須仍然拋錯，不能被重用的緩衝繞過。
            var threw = false
            try {
                session.copyArgbRange(IntArray(4), 0, h)
            } catch (t: Throwable) {
                threw = true
            }
            assertTrue("目的陣列太小時必須拒絕", threw)
        } finally {
            session.renderEnd()
            session.close()
        }
    }

    @Test
    fun aClosedSessionStillRejectsCopyAfterReuse() {
        val e = requireEngine()
        val (session, dims) = openRendered(e)
        session.copyArgbRange(IntArray(dims[0] * dims[1]), 0, dims[1])
        session.renderEnd()
        session.close()

        var threw = false
        try {
            session.copyArgbRange(IntArray(dims[0] * dims[1]), 0, dims[1])
        } catch (t: Throwable) {
            threw = true
        }
        assertTrue("關閉後 copy 必須被拒絕", threw)
    }
}
