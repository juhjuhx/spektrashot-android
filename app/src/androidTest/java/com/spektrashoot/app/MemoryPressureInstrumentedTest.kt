package com.spektrashoot.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.spektrashoot.app.render.MemoryBudgetController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * R97-V9-T4 — ART heap 的**程式內**量測（模擬器可跑的那一半）。
 *
 * ## 這不是實機驗收
 *
 * `SPK-P0-001` 的原始失敗發生在實機：高解析度連續顯影時 ART heap 被
 * bitmap 撐爆。模擬器的 `memoryClass` 與 ART heap 上限和實機不同，
 * 所以這裡**綠燈不代表實機不會 OOM**。
 *
 * 這是**單向證據**：
 *  - 模擬器紅燈 → 真缺陷，可直接判紅（比實機更嚴格）
 *  - 模擬器綠燈 → 不充分，`SPK-P0-001` 維持 `IMPLEMENTED_UNVERIFIED`
 *
 * 實機協議見 `AUDIT_HANDOFF/R97_ENGINEERING_PREVIEW/ART_OOM_DEVICE_PROTOCOL.md`。
 *
 * ## 這裡真正驗什麼
 *
 * 在**真實 ART heap** 上（不是 JVM 假物件）：
 *  1. `computeSafeInSampleSize` 對 12/24/50MP 回傳的 sample 是否真的
 *     讓解碼位元組數落在上限內 —— 這是舊實作最嚴重的那個洞
 *     （8000×6000 曾回傳 sample=1，約 192MB）
 *  2. 那個 sample 下**真的配置一個 Bitmap**，看 ART 會不會 OOM。
 *     這是 JVM 測試做不到的：JVM 沒有 Bitmap，也沒有 ART heap 上限。
 *  3. 連續配置後 heap 是否回落（沒有洩漏）
 *  4. OOM 注入 → 收緊 → 上限真的變小 → reset 後回復
 */
@RunWith(AndroidJUnit4::class)
class MemoryPressureInstrumentedTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Before
    fun setUp() {
        MemoryBudgetController.initialiseFromContext(context)
        MemoryBudgetController.resetOomTightening()
    }

    private fun usedHeapBytes(): Long {
        val rt = Runtime.getRuntime()
        return rt.totalMemory() - rt.freeMemory()
    }

    private fun mb(bytes: Long): Long = bytes / (1024L * 1024L)

    /**
     * 三檔解析度：算出來的 sample 必須讓「解碼後位元組數」落在
     * `effectiveMaxSingleAllocationBytes()` 之內。
     *
     * 這一條若紅，代表呼叫端會拿到一個註定爆掉的 sample —— 那正是
     * 舊版 `computeSafeInSampleSize` 的缺陷。
     */
    @Test
    fun everyResolutionGetsASampleWhoseDecodedSizeFitsTheBudget() {
        val resolutions = listOf(
            Triple("12MP", 4000, 3000),
            Triple("24MP", 6000, 4000),
            Triple("50MP", 8160, 6120)
        )
        val ceiling = MemoryBudgetController.maxSingleAllocationBytesForTesting()
        assertTrue("the device ceiling must be positive, was $ceiling", ceiling > 0L)

        for ((label, w, h) in resolutions) {
            val sample = MemoryBudgetController.computeSafeInSampleSize(w, h, maxLongEdge = 2560)
            assertTrue("$label: sample must be >= 1, was $sample", sample >= 1)

            val decodedW = w / sample
            val decodedH = h / sample
            val decodedBytes = decodedW.toLong() * decodedH.toLong() * 4L

            assertTrue(
                "$label ($w x $h): sample=$sample gives ${decodedW}x$decodedH " +
                    "= ${mb(decodedBytes)}MB, which exceeds the ${mb(ceiling)}MB ceiling. " +
                    "The caller would decode straight into an OOM.",
                decodedBytes <= ceiling
            )

            // 長邊上限也必須被尊重 —— 舊實作只顧其中一個。
            val longEdge = maxOf(decodedW, decodedH)
            assertTrue(
                "$label: decoded long edge $longEdge must be <= 2560 after sampling",
                longEdge <= 2560
            )
        }
    }

    /**
     * 真的配置。這是本 class 存在的核心理由：JVM 測試無法證明
     * ART 撐得住那個 sample，只有真的 `Bitmap.createBitmap` 才算數。
     */
    @Test
    fun theComputedSampleCanActuallyBeAllocatedOnArtHeap() {
        val cases = listOf(Triple("12MP", 4000, 3000), Triple("50MP", 8160, 6120))

        for ((label, w, h) in cases) {
            val sample = MemoryBudgetController.computeSafeInSampleSize(w, h, maxLongEdge = 2560)
            val decodedW = (w / sample).coerceAtLeast(1)
            val decodedH = (h / sample).coerceAtLeast(1)

            val before = usedHeapBytes()
            var bmp: android.graphics.Bitmap? = null
            try {
                bmp = android.graphics.Bitmap.createBitmap(
                    decodedW, decodedH, android.graphics.Bitmap.Config.ARGB_8888
                )
                assertEquals("$label: allocated width", decodedW, bmp.width)
                assertEquals("$label: allocated height", decodedH, bmp.height)
                assertEquals(
                    "$label: byte count must be width*height*4",
                    decodedW.toLong() * decodedH.toLong() * 4L,
                    bmp.byteCount.toLong()
                )
            } finally {
                bmp?.recycle()
            }
            val after = usedHeapBytes()
            // 不要求 heap 立刻縮回（GC 時機不定），只要求沒有失控成長。
            assertTrue(
                "$label: heap grew by ${mb(after - before)}MB during a " +
                    "${mb(decodedW.toLong() * decodedH.toLong() * 4L)}MB allocation — " +
                    "that is not explainable by the allocation alone",
                after - before < 8L * 1024 * 1024
            )
        }
    }

    /**
     * 連續配置 5 次（模擬「連續顯影 5 張」），每次回收，
     * heap 不得單調上升。
     */
    @Test
    fun fiveConsecutiveAllocationsDoNotLeakHeap() {
        val w = 1600
        val h = 1200
        val baseline = usedHeapBytes()

        repeat(5) { i ->
            var bmp: android.graphics.Bitmap? = null
            try {
                bmp = android.graphics.Bitmap.createBitmap(
                    w, h, android.graphics.Bitmap.Config.ARGB_8888
                )
                assertTrue("round $i: bitmap must be non-empty", bmp.byteCount > 0)
            } finally {
                bmp?.recycle()
            }
        }

        val after = usedHeapBytes()
        val growth = after - baseline
        assertTrue(
            "5 consecutive ${w}x$h allocations grew the heap by ${mb(growth)}MB; " +
                "a leak would keep climbing. baseline=${mb(baseline)}MB after=${mb(after)}MB",
            growth < 32L * 1024 * 1024
        )
    }

    /**
     * OOM 注入 → 收緊真的生效 → 上限變小；reset 後回復。
     *
     * ## 為什麼是「兩次」而不是「一次」
     *
     * `OOM_TIGHTEN_THRESHOLD = 2` 這個常數以前**宣告了卻沒用**，程式在
     * 第一次 OOM 就收緊。R97-M01 的修復讓它真的生效：一次偶發 OOM 不該
     * 讓整個 App 永久降級，連續兩次才是真的記憶體壓力。
     *
     * 我第一版把斷言寫成「一次就要收緊」，結果紅了 —— 那是照著**舊行為**
     * 寫的斷言，不是照著修正後的行為。錯的是測試。
     */
    @Test
    fun oomTighteningNeedsTwoConsecutiveOomsThenResetRestoresIt() {
        val original = MemoryBudgetController.maxSingleAllocationBytesForTesting()
        assertFalse(
            "must start un-tightened",
            MemoryBudgetController.isOomTighteningActiveForTesting()
        )

        // 第一次：偶發，不該收緊。
        MemoryBudgetController.onOutOfMemoryError(OutOfMemoryError("first, isolated"))
        assertFalse(
            "a single isolated OOM must NOT tighten — the threshold is 2, " +
                "and honouring it is what stops one bad frame from degrading the whole session",
            MemoryBudgetController.isOomTighteningActiveForTesting()
        )
        assertEquals(
            "the ceiling must be unchanged after one OOM",
            original, MemoryBudgetController.maxSingleAllocationBytesForTesting()
        )

        // 第二次連續：現在才收緊。
        MemoryBudgetController.onOutOfMemoryError(OutOfMemoryError("second, consecutive"))
        assertTrue(
            "two consecutive OOMs must tighten",
            MemoryBudgetController.isOomTighteningActiveForTesting()
        )
        val tightened = MemoryBudgetController.maxSingleAllocationBytesForTesting()
        assertTrue(
            "tightened ceiling $tightened must be smaller than the original $original",
            tightened < original
        )

        MemoryBudgetController.resetOomTightening()
        assertFalse(
            "reset must clear the tightening",
            MemoryBudgetController.isOomTighteningActiveForTesting()
        )
        assertEquals(
            "reset must restore the original ceiling",
            original, MemoryBudgetController.maxSingleAllocationBytesForTesting()
        )
    }

    /**
     * 「連續」不等於「累計」：中間若有一次成功配置，計數必須歸零。
     * 沒有這個訊號，一週內偶發的兩次 OOM 也會觸發收緊。
     */
    @Test
    fun aSuccessfulAllocationBreaksTheConsecutiveChain() {
        assertFalse(MemoryBudgetController.isOomTighteningActiveForTesting())

        MemoryBudgetController.onOutOfMemoryError(OutOfMemoryError("first"))
        MemoryBudgetController.noteAllocationSucceeded() // 中間成功了
        MemoryBudgetController.onOutOfMemoryError(OutOfMemoryError("second, but not consecutive"))

        assertFalse(
            "a success between two OOMs must break the chain — otherwise the counter " +
                "is cumulative and any two OOMs in a week would degrade the session",
            MemoryBudgetController.isOomTighteningActiveForTesting()
        )
    }

    /** 記錄裝置實際基線，讓報告能附上可比較的數字。 */
    @Test
    fun deviceBaselineIsRecorded() {
        val am = context.getSystemService(android.content.Context.ACTIVITY_SERVICE)
            as android.app.ActivityManager
        val rt = Runtime.getRuntime()
        val info = "device=${android.os.Build.MODEL} sdk=${android.os.Build.VERSION.SDK_INT} " +
            "memoryClass=${am.memoryClass}MB largeMemoryClass=${am.largeMemoryClass}MB " +
            "isLowRam=${am.isLowRamDevice} " +
            "maxHeap=${mb(rt.maxMemory())}MB totalHeap=${mb(rt.totalMemory())}MB " +
            "ceiling=${mb(MemoryBudgetController.maxSingleAllocationBytesForTesting())}MB " +
            "snapshot=${MemoryBudgetController.diagnosticsSnapshot()}"
        android.util.Log.i("MemoryPressure", info)
        println("MEMORY_BASELINE $info")

        assertTrue("memoryClass must be reported", am.memoryClass > 0)
        assertTrue("max heap must be positive", rt.maxMemory() > 0L)
    }
}
