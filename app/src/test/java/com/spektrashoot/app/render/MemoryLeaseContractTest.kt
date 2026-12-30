package com.spektrashoot.app.render

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * M01（#43 8217600072）RED→GREEN 契約測試：
 *  - process-wide 單一預算 ledger：並行 2 個保留不可超額、原子 peak→sustained、double-close、
 *    過期 generation、失敗/取消 rollback
 *  - 昂貴 native decode **之前** 已保留；probe 幾何與輸出尺寸不一致即停止
 *  - malformed 尺寸 / 零預算 / 溢位一律拒絕
 *  - 12/24/50MP 准入或明確拒絕（總額不得超 ceiling；不得分別准入卻總額超標）
 *  - 預算由可觀測 heap / available RAM / low-memory 狀態推導，不盲等同裝置總 RAM
 */
class MemoryLeaseContractTest {

    @Before
    fun setUp() {
        MemoryBudgetController.resetForTesting()
    }

    @After
    fun tearDown() {
        MemoryBudgetController.resetForTesting()
    }

    private fun plan(width: Int, height: Int, stage: String = "raw_ingress"): AllocationPlan =
        RawAdmissionPolicy.allocationPlan(width, height, stage)
            ?: error("allocationPlan($width,$height) unexpectedly null")

    private fun ledger(): Long = MemoryBudgetController.reservedBytes()

    private fun tmpFile(name: String, bytes: ByteArray): File {
        val file = File.createTempFile(name, ".bin")
        file.deleteOnExit()
        FileOutputStream(file).use { it.write(bytes) }
        return file
    }

    /** 最小有效 little-endian TIFF：ImageWidth(256)=w, ImageLength(257)=h。 */
    private fun minimalTiff(width: Int, height: Int): ByteArray {
        val buf = ByteBuffer.allocate(8 + 2 + 12 * 2 + 4).order(ByteOrder.LITTLE_ENDIAN)
        buf.put('I'.code.toByte()).put('I'.code.toByte())
        buf.putShort(42)
        buf.putInt(8)
        buf.putShort(2)
        buf.putShort(256); buf.putShort(4); buf.putInt(1); buf.putInt(width)
        buf.putShort(257); buf.putShort(4); buf.putInt(1); buf.putInt(height)
        buf.putInt(0)
        return buf.array()
    }

    private fun readRepoFile(mainRel: String): String {
        val candidates = listOf(
            "app/src/main/$mainRel",
            "../app/src/main/$mainRel",
            "../../app/src/main/$mainRel"
        )
        return candidates.map { File(it) }.firstOrNull { it.isFile }
            ?.readText()
            ?: error("找不到原始檔 $mainRel (cwd=${File(".").absolutePath})")
    }

    // ── 1. 並行 2 個保留不可超額 ──────────────────────────────────────

    @Test
    fun concurrentTwoReservationsCannotExceedCeiling() {
        val p = plan(1000, 1000) // peak = 20 B/px * 1,000,000 = 20,000,000
        assertEquals(20_000_000L, p.peakBytes)
        val ceiling = 30_000_000L

        val first = MemoryBudgetController.reserve(p, "p", 1L, ceiling)
        assertNotNull(first)
        assertEquals(20_000_000L, ledger())
        // 第二個保留（同 owner 新 generation）必須被拒，總額不得超 ceiling。
        assertNull(MemoryBudgetController.reserve(p, "p", 2L, ceiling))
        assertNull(MemoryBudgetController.reserve(p, "other", 1L, ceiling))
        assertEquals(20_000_000L, ledger())

        first!!.close()
        assertEquals(0L, ledger())
        val second = MemoryBudgetController.reserve(p, "other", 1L, ceiling)
        assertNotNull(second)
        second!!.close()
        assertEquals(0L, ledger())
    }

    @Test
    fun concurrentThreadsOnlyOneReservationSucceeds() {
        val p = plan(1000, 1000)
        val ceiling = 30_000_000L
        val threads = 4
        val barrier = CountDownLatch(threads)
        val success = AtomicInteger(0)
        val leases = ConcurrentLinkedQueue<ReservationLease>()
        val pool = Executors.newFixedThreadPool(threads)
        repeat(threads) { i ->
            pool.execute {
                try {
                    barrier.countDown()
                    barrier.await(5, TimeUnit.SECONDS)
                    val lease = MemoryBudgetController.reserve(p, "race-$i", 1L, ceiling)
                    if (lease != null) {
                        success.incrementAndGet()
                        leases.add(lease)
                    }
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                }
            }
        }
        pool.shutdown()
        assertTrue(pool.awaitTermination(15, TimeUnit.SECONDS))
        assertEquals(1, success.get())
        assertEquals(20_000_000L, ledger())
        leases.forEach { it.close() }
        assertEquals(0L, ledger())
    }

    // ── 2. 昂貴 decode 前已保留；幾何不一致即停止（結構＋行為） ──────────

    @Test
    fun reserveHappensBeforeNativeDecodeAndGeometryMismatchStops() {
        val raw = readRepoFile("java/com/spektrashoot/app/render/RawLinearInput.kt")
        val start = raw.indexOf("fun loadNative(")
        val end = raw.indexOf("fun release(handle: Long)")
        assertTrue("loadNative body missing", start >= 0 && end > start)
        val body = raw.substring(start, end)
        val reserveIdx = body.indexOf("MemoryBudgetController.reserve(")
        val nativeIdx = body.indexOf("handle = nativeLoadRawLinear(")
        assertTrue("reserve must exist in loadNative", reserveIdx >= 0)
        assertTrue("native decode must exist in loadNative", nativeIdx >= 0)
        assertTrue("M01: reserve must happen BEFORE native decode", reserveIdx < nativeIdx)
        // copy 後才原子縮到 sustained
        val copyIdx = body.indexOf("nativeCopyLinearRgb(")
        val resizeIdx = body.indexOf("activeLease.resize(sustained)")
        assertTrue("copy must exist", copyIdx >= 0)
        assertTrue("atomic shrink must exist", resizeIdx >= 0)
        assertTrue("shrink must happen after copy", copyIdx < resizeIdx)
        // 幾何不一致即停止（probe vs lease、probe vs native 輸出）
        assertTrue(body.contains("activeLease.width != geom.width"))
        assertTrue(body.contains("w != geom.width || h != geom.height"))
        // finally 保證 rollback
        assertTrue(body.contains("if (!handedOff) lease?.close()"))
        assertFalse("old release-then-reacquire window must be gone",
            body.contains("RawReservation.release(peakReserved)"))
        assertFalse(body.contains("RawReservation.tryReserve"))

        val rc = readRepoFile("java/com/spektrashoot/app/render/RenderCoordinator.kt")
        assertTrue(rc.contains("private fun reserveRawLease("))
        assertTrue(rc.contains("MemoryBudgetController.reserve("))
        assertEquals(3, Regex("RawLinearInput\\.loadNative\\(sourceFile, lease, geom\\)").findAll(rc).count())
    }

    // ── 3. 原子 peak → sustained ──────────────────────────────────────

    @Test
    fun atomicShrinkPeakToSustainedHasNoReacquireWindow() {
        val p = plan(100, 100) // native 80,000 + retained 120,000 = peak 200,000
        assertEquals(80_000L, p.nativeBytes)
        assertEquals(120_000L, p.retainedBytes)
        assertEquals(200_000L, p.peakBytes)
        val ceiling = 220_000L

        val lease = MemoryBudgetController.reserve(p, "p", 1L, ceiling)!!
        assertEquals(200_000L, ledger())
        assertEquals(200_000L, lease.reservedBytes)

        assertTrue(lease.resize(120_000L))
        assertEquals(120_000L, ledger())
        assertEquals(120_000L, lease.reservedBytes)

        // 剩餘 100,000：另一個 120,000 必須被拒（若舊版先釋放再重搶會出現 200,000 空窗）。
        assertNull(MemoryBudgetController.reserve(plan(100, 100), "other", 1L, ceiling))
        val other = MemoryBudgetController.reserve(
            AllocationPlan("other", 10, 10, 0L, 50_000L, null, 50_000L, MemoryQualityTier.FAST),
            "other", 1L, ceiling
        )
        assertNotNull(other)
        assertEquals(220_000L, ledger())
        // 放大受限於 ceiling
        assertFalse(lease.resize(200_000L))
        assertEquals(120_000L, lease.reservedBytes)
        // 縮小到 0 之外皆可
        assertTrue(lease.resize(10_000L))
        assertEquals(110_000L, ledger())

        other!!.close()
        lease.close()
        assertEquals(0L, ledger())
        assertFalse(lease.resize(1L))
    }

    // ── 4. double-close 安全 ─────────────────────────────────────────

    @Test
    fun doubleCloseIsIdempotentAndNeverSubtractsOtherLeases() {
        val a = MemoryBudgetController.reserve(plan(100, 100), "a", 1L, 1_000_000L)!!
        val b = MemoryBudgetController.reserve(plan(50, 50), "b", 1L, 1_000_000L)!!
        assertEquals(200_000L + 50_000L, ledger())

        a.close()
        a.close()
        a.close()
        assertEquals(50_000L, ledger())
        assertTrue(a.isClosed)
        assertFalse(a.isActive)
        assertFalse(a.resize(1_000L))
        assertTrue(b.isActive)

        b.close()
        b.close()
        assertEquals(0L, ledger())
    }

    // ── 5. 失敗 / 取消 / interrupt rollback ───────────────────────────

    @Test
    fun failedLoadRollsBackLeaseAndReleasesReservation() {
        val tiff = tmpFile("m01", minimalTiff(100, 100))
        // 無 preReservedLease：loadNative 自行 probe 幾何 → reserve → native（host 無 native lib
        // 或 synthetic TIFF decode 失敗）→ null，finally 必須關閉 lease。
        assertNull(RawLinearInput.loadNative(tiff))
        assertEquals(0L, ledger())
    }

    @Test
    fun passedLeaseIsClosedOnLoadFailureAndInterrupt() {
        val tiff = tmpFile("m01b", minimalTiff(100, 100))
        val geom = RawAdmissionPolicy.readGeometry(tiff)
        assertNotNull(geom)
        assertEquals(100, geom!!.width)
        assertEquals(100, geom.height)

        val lease = MemoryBudgetController.reserve(plan(100, 100), "caller", 1L, 1_000_000L)!!
        assertEquals(200_000L, ledger())
        assertNull(RawLinearInput.loadNative(tiff, lease, geom))
        assertTrue("failed load must close passed lease", lease.isClosed)
        assertEquals(0L, ledger())

        // interrupt：decode 前即拒絕，不保留
        Thread.currentThread().interrupt()
        try {
            assertNull(RawLinearInput.loadNative(tiff))
            assertEquals(0L, ledger())
        } finally {
            Thread.interrupted()
        }

        // cancel 在 decide 層先拒
        val cancelled = RawAdmissionPolicy.decide(
            width = 4000, height = 3000,
            ceilingBytes = Long.MAX_VALUE, cancelled = true,
            reservedBytes = RawAdmissionPolicy.RawReservation.currentBytes()
        )
        assertFalse(cancelled.admitted)
        assertEquals(RawAdmissionPolicy.REASON_CANCELLED, cancelled.reason)
    }

    // ── 6. malformed 尺寸 / 溢位 ──────────────────────────────────────

    @Test
    fun malformedDimensionsAndOverflowAreRejected() {
        assertNull(RawAdmissionPolicy.allocationPlan(0, 100))
        assertNull(RawAdmissionPolicy.allocationPlan(-1, 100))
        assertNull(RawAdmissionPolicy.allocationPlan(100, 0))
        assertNull(RawAdmissionPolicy.allocationPlan(RawAdmissionPolicy.MAX_DIMENSION + 1, 10))

        val blankStage = AllocationPlan("", 100, 100, 0L, 1L, null, 1L, MemoryQualityTier.FULL)
        assertFalse(blankStage.valid)
        assertNull(MemoryBudgetController.reserve(blankStage, "p", 1L, 1_000_000L))

        val negative = AllocationPlan("s", 100, 100, -1L, 0L, null, 0L, MemoryQualityTier.FULL)
        assertFalse(negative.valid)
        assertNull(MemoryBudgetController.reserve(negative, "p", 1L, 1_000_000L))

        val overflow = AllocationPlan(
            "s", 100, 100, Long.MAX_VALUE, Long.MAX_VALUE, null, Long.MAX_VALUE, MemoryQualityTier.FULL
        )
        assertEquals(Long.MAX_VALUE, overflow.peakBytes)
        assertNull(MemoryBudgetController.reserve(overflow, "p", 1L, Long.MAX_VALUE))

        // owner 空白 / generation < 1
        assertNull(MemoryBudgetController.reserve(plan(100, 100), "", 1L, 1_000_000L))
        assertNull(MemoryBudgetController.reserve(plan(100, 100), "p", 0L, 1_000_000L))
        assertEquals(0L, ledger())
    }

    // ── 7. 零預算 ────────────────────────────────────────────────────

    @Test
    fun zeroBudgetIsRejected() {
        val p = plan(100, 100)
        assertNull(MemoryBudgetController.reserve(p, "p", 1L, 0L))
        assertNull(MemoryBudgetController.reserve(p, "p", 1L, -5L))
        val zero = AllocationPlan("s", 100, 100, 0L, 0L, null, 0L, MemoryQualityTier.FULL)
        assertTrue(zero.valid)
        assertEquals(0L, zero.peakBytes)
        assertNull(MemoryBudgetController.reserve(zero, "p", 1L, 1_000_000L))
        assertEquals(0L, ledger())
    }

    // ── 8. 12 / 24 / 50MP 准入或明確拒絕 ──────────────────────────────

    @Test
    fun twelveMegapixelAdmittedOrExplicitlyRefused() {
        val p12 = plan(4000, 3000)
        assertEquals(240_000_000L, p12.peakBytes) // 8+12 = 20 B/px
        assertNull(MemoryBudgetController.reserve(p12, "p12", 1L, 128L * 1024 * 1024))

        val lease = MemoryBudgetController.reserve(p12, "p12", 2L, 1024L * 1024 * 1024)
        assertNotNull(lease)
        assertEquals(240_000_000L, ledger())
        assertTrue(lease!!.resize(144_000_000L)) // sustained 12 B/px
        assertEquals(144_000_000L, ledger())
        lease.close()
        assertEquals(0L, ledger())
    }

    @Test
    fun twentyFourAndFiftyMegapixelAdmittedOnlyWithinRealCeiling() {
        val p24 = plan(6000, 4000)
        assertEquals(480_000_000L, p24.peakBytes)
        assertNull(MemoryBudgetController.reserve(p24, "p24", 1L, 128L * 1024 * 1024))
        val lease24 = MemoryBudgetController.reserve(p24, "p24", 2L, 1024L * 1024 * 1024)
        assertNotNull(lease24)
        lease24!!.close()

        val p50 = plan(8165, 6120)
        val pixels = 8165L * 6120L
        assertEquals(pixels * 20L, p50.peakBytes)
        assertTrue(p50.peakBytes > 990_000_000L)
        assertTrue(p50.gpuUnknown)
        assertNull(p50.gpuBytesOrUnknown)
        assertNull(MemoryBudgetController.reserve(p50, "p50", 1L, 512L * 1024 * 1024))

        val ceiling = 1_100_000_000L
        val lease50 = MemoryBudgetController.reserve(p50, "p50", 2L, ceiling)
        assertNotNull(lease50)
        assertEquals(p50.peakBytes, ledger())
        // 不得「分別准入」而總額超標：50MP 已佔用後，12MP 必須被拒。
        assertNull(MemoryBudgetController.reserve(plan(4000, 3000), "p12", 1L, ceiling))
        assertTrue(ledger() <= ceiling)
        lease50!!.close()
        assertEquals(0L, ledger())
    }

    // ── 9. 世代 / ownership ──────────────────────────────────────────

    @Test
    fun staleGenerationCannotReserveOrGrowButCanShrink() {
        val a = MemoryBudgetController.reserve(plan(100, 100), "p", 1L, 1_000_000L)!!
        assertFalse(a.isSuperseded)
        MemoryBudgetController.supersede("p", 2L)
        assertTrue(a.isSuperseded)
        assertTrue(MemoryBudgetController.isGenerationSuperseded("p", 1L))

        assertNull(MemoryBudgetController.reserve(plan(100, 100), "p", 1L, 1_000_000L))
        assertTrue(a.resize(120_000L))
        assertFalse(a.resize(200_000L))
        assertEquals(120_000L, ledger())

        val b = MemoryBudgetController.reserve(plan(10, 10), "p", 2L, 1_000_000L)
        assertNotNull(b)
        assertEquals(120_000L + 2_000L, ledger())
        a.close()
        b!!.close()
        assertEquals(0L, ledger())
    }

    // ── 10. 預算推導（可觀測 heap / available / low-memory） ─────────

    @Test
    fun budgetIsDerivedFromObservableLimitsNotDeviceTotalBlindly() {
        val mb = 1024L * 1024L
        MemoryBudgetController.resetForTesting()
        MemoryBudgetController.initialiseForTesting(16384, false, 512 * mb, 0)
        assertEquals(128 * mb, MemoryBudgetController.effectiveCeilingBytes())

        // 裝置總 RAM 512MB → total/8 = 64MB（不是無條件 128MB）
        MemoryBudgetController.resetForTesting()
        MemoryBudgetController.initialiseForTesting(512, false, 512 * mb, 0)
        assertEquals(64 * mb, MemoryBudgetController.effectiveCeilingBytes())

        // heap 64MB → heap/4 = 16MB
        MemoryBudgetController.resetForTesting()
        MemoryBudgetController.initialiseForTesting(16384, false, 64 * mb, 0)
        assertEquals(16 * mb, MemoryBudgetController.effectiveCeilingBytes())

        // available RAM 64MB → available/4 = 16MB
        MemoryBudgetController.resetForTesting()
        MemoryBudgetController.initialiseForTesting(16384, false, 512 * mb, 64)
        assertEquals(16 * mb, MemoryBudgetController.effectiveCeilingBytes())

        // low-memory 裝置上限 32MB
        MemoryBudgetController.resetForTesting()
        MemoryBudgetController.initialiseForTesting(16384, true, 512 * mb, 0)
        assertEquals(32 * mb, MemoryBudgetController.effectiveCeilingBytes())

        // 實際 reserve 使用此 ceiling：512MB 總 RAM（64MB ceiling）拒絕 12MP（240MB）
        MemoryBudgetController.resetForTesting()
        MemoryBudgetController.initialiseForTesting(512, false, 512 * mb, 0)
        assertNull(MemoryBudgetController.reserve(plan(4000, 3000), "p", 1L))
    }

    // ── 11. AllocationPlan 數值語意 ──────────────────────────────────

    @Test
    fun allocationPlanSplitsTransientNativeAndRetainedHonestly() {
        val p = plan(4000, 3000)
        assertEquals("raw_ingress", p.stage)
        assertEquals(4000, p.width)
        assertEquals(3000, p.height)
        assertEquals(0L, p.javaBytes)
        assertEquals(96_000_000L, p.nativeBytes)    // 8 B/px transient
        assertEquals(144_000_000L, p.retainedBytes) // 12 B/px retained
        assertNull(p.gpuBytesOrUnknown)             // unknown, never fake 0
        assertTrue(p.gpuUnknown)
        assertEquals(MemoryQualityTier.FULL, p.qualityTier)
        assertEquals(p.peakBytes, p.nativeBytes + p.retainedBytes)
        assertEquals(
            RawAdmissionPolicy.estimatePeakBytes(4000, 3000),
            p.peakBytes
        )
    }
}
