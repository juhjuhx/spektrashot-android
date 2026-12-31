package com.spektrashoot.app.render

import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * M01（#43 8217600072）：品質層級（對應既有 RenderTier 的 FAST / FULL）。
 */
enum class MemoryQualityTier { FAST, FULL }

/**
 * M01：一次操作／配置的不可變記憶體計畫。
 *
 * 欄位語意（誠實界線）：
 * - [javaBytes]：JVM heap（Bitmap / IntArray 等）。
 * - [nativeBytes]：native 端尖峰（例如 LibRaw demosaic image 8 B/px，decode 後釋放）。
 * - [gpuBytesOrUnknown]：`null` 代表沒有可觀測的 GPU 記憶體 API（不以 0 冒充已知）。
 * - [retainedBytes]：操作完成後仍持續持有的 native 記憶體（例如 packed float RGB 12 B/px）。
 *
 * [peakBytes] 使用 checked Long 加總（溢位回 [Long.MAX_VALUE]，一律視為拒絕），且把
 * **已知** 的 [gpuBytesOrUnknown]（非 null 且 > 0）一併計入；`null` 代表無公開 API 可
 * 觀測，不冒充 0（[gpuUnknown]），也不計入 [peakBytes]。
 * 20 B/px 只是 RAW ingress 的下界，不是 whole-pipeline 峰值。
 */
data class AllocationPlan(
    val stage: String,
    val width: Int,
    val height: Int,
    val javaBytes: Long,
    val nativeBytes: Long,
    val gpuBytesOrUnknown: Long?,
    val retainedBytes: Long,
    val qualityTier: MemoryQualityTier
) {
    val pixels: Long get() = checkedPixels(width, height)
    val gpuUnknown: Boolean get() = gpuBytesOrUnknown == null
    val peakBytes: Long get() = checkedSum4(javaBytes, nativeBytes, retainedBytes, gpuBytesOrUnknown ?: 0L)

    val valid: Boolean
        get() = stage.isNotBlank() &&
            width in 1..RawAdmissionPolicy.MAX_DIMENSION &&
            height in 1..RawAdmissionPolicy.MAX_DIMENSION &&
            javaBytes >= 0L && nativeBytes >= 0L && retainedBytes >= 0L &&
            (gpuBytesOrUnknown == null || gpuBytesOrUnknown >= 0L)

    companion object {
        fun checkedPixels(width: Int, height: Int): Long {
            if (width <= 0 || height <= 0) return 0L
            return try {
                Math.multiplyExact(width.toLong(), height.toLong())
            } catch (_: ArithmeticException) {
                Long.MAX_VALUE
            }
        }

        fun checkedSum3(a: Long, b: Long, c: Long): Long = checkedSum4(a, b, c, 0L)

        fun checkedSum4(a: Long, b: Long, c: Long, d: Long): Long = try {
            Math.addExact(Math.addExact(Math.addExact(a, b), c), d)
        } catch (_: ArithmeticException) {
            Long.MAX_VALUE
        }
    }
}

/**
 * M01：process-wide 記憶體預算租約（AutoCloseable）。
 *
 * 生命週期保證：
 * - 保留/釋放由 [MemoryBudgetController] 的單一 ledger 原子記帳，checked Long 算術。
 * - [resize] 原子調整（尖峰 native → sustained retained）；縮小是單一加減，
 *   不會有「先釋放、再重搶」被其他操作插隊的窗口。
 * - [close] 以 CAS 保證只執行一次（double-close 不會重複扣帳）。
 * - ownership 綁 [owner] + [generation]：較新 generation 出現後，舊租約不可再放大
 *   （[isSuperseded]），但仍可縮小與關閉。
 * - 呼叫端必須在 finally 或例外/取消路徑 close；[RawLinearInput.loadNative] 會在失敗時
 *   關閉傳入的租約（單一擁有權轉移）。
 */
class ReservationLease internal constructor(
    val owner: String,
    val generation: Long,
    val stage: String,
    val qualityTier: MemoryQualityTier,
    val width: Int,
    val height: Int,
    initialReservedBytes: Long,
    private val ceilingBytes: Long
) : AutoCloseable {
    private val bytes = AtomicLong(initialReservedBytes)
    private val closed = AtomicBoolean(false)

    val reservedBytes: Long get() = bytes.get()
    val isClosed: Boolean get() = closed.get()
    val isActive: Boolean get() = !closed.get() && bytes.get() > 0L
    val isSuperseded: Boolean get() = MemoryBudgetController.isGenerationSuperseded(owner, generation)

    /**
     * 原子 resize（peak → sustained）。縮小永遠成功；放大需仍在 ceiling 內且未被取代。
     * 已關閉或非正數回 false。
     */
    fun resize(newBytes: Long): Boolean =
        MemoryBudgetController.resizeLease(this, newBytes, ceilingBytes)

    /**
     * M01-R1 P0（#43 8240540694）：close 與 resize 在 MemoryBudgetController 的同一個
     * ledgerLock 下線性化（見 closeLease / resizeLease）—— closed 檢查、持有量讀取/清零、
     * ledger 扣減在同一個 critical section，不再有「resize 讀到 old、close 並行取走 old」
     * 造成隔壁租約被多扣，或 grow 在 close 後留下 phantom reservation 的競態。
     */
    override fun close() {
        MemoryBudgetController.closeLease(this)
    }

    internal fun isClosedFlag(): Boolean = closed.get()
    internal fun currentBytes(): Long = bytes.get()
    internal fun commitBytes(newBytes: Long) { bytes.set(newBytes) }
    internal fun markClosedIfOpen(): Boolean = closed.compareAndSet(false, true)
}

/**
 * R9.7 T03 — Process-level memory admission gate for large bitmap / native
 * buffer allocations.
 *
 * Prevents OOM by checking available JVM heap + device memory pressure
 * BEFORE allocating. Callers must invoke [canAllocateBitmap] or
 * [canAllocateNativeBuffer] before creating a Bitmap or native buffer of
 * significant size. If the budget is exceeded, the caller should skip
 * the allocation and degrade gracefully (e.g. reduce inSampleSize, use
 * strip/tile processing, or fall back to a smaller preview tier).
 *
 * This is a **supplement** to [RenderBackendPolicy] — it does not replace
 * the existing pixel-budget or cache-entry limits in [RenderCoordinator].
 *
 * Design rules (from AGENTS.md §2.2):
 * - No fabricated performance numbers. All thresholds are conservative.
 * - JVM testable: core logic is pure, no Context needed for admission
 *   computation. Context is only used to initialise [initialise] with
 *   actual memory values on real devices.
 */
object MemoryBudgetController {

    private const val TAG = "MemBudget"

    /**
     * JVM-safe logging: uses android.util.Log on Android,
     * System.err on JVM (unit tests, etc.).
     */
    private fun logInfo(msg: String) {
        try { android.util.Log.i(TAG, msg) } catch (e: Throwable) { System.err.println("[MemBudget] $msg") }
    }
    private fun logWarn(msg: String) {
        try { android.util.Log.w(TAG, msg) } catch (e: Throwable) { System.err.println("[MemBudget WARN] $msg") }
    }
    private fun logError(msg: String) {
        try { android.util.Log.e(TAG, msg) } catch (e: Throwable) { System.err.println("[MemBudget ERROR] $msg") }
    }

    /** JVM heap headroom ratio (0.0–1.0) below which large allocations are rejected. */
    private const val MIN_HEAP_HEADROOM_RATIO = 0.25

    /** Minimum free heap (bytes) required before allowing a bitmap allocation. */
    private const val MIN_FREE_HEAP_BYTES = 32L * 1024 * 1024 // 32 MB

    /** Safety margin factor: we only use a fraction of available heap for a single allocation. */
    private const val ALLOCATION_SAFETY_FACTOR = 0.5 // 50% of free heap

    /** Absolute ceiling for a single allocation — 128 MB (48MP ARGB_8888). */
    private const val ABSOLUTE_MAX_SINGLE_ALLOCATION_BYTES = 128L * 1024 * 1024

    /**
     * R97-M01：低記憶體裝置的上限。
     *
     * `ActivityManager.isLowRamDevice()` 代表**系統整體**記憶體吃緊（不只是
     * 本行程 heap），Android 對這類裝置常態回收背景程序。此時 128MB 的
     * 單次配置等於直接把自己推上 OOM 邊緣，因此收緊到 1/4。
     */
    private const val LOW_RAM_MAX_SINGLE_ALLOCATION_BYTES = 32L * 1024 * 1024

    /**
     * 連續 OOM 次數門檻：達到這個次數才收緊預算。
     *
     * R97-M02：這個常數過去只宣告不使用，實作在**第一次** OOM 就永久砍半，
     * 與 KDoc 描述的「N OOMs in a row」不符。一次瞬時 OOM（系統其他程序
     * 短暫搶記憶體）不該讓整個行程之後都用一半預算。
     */
    private const val OOM_TIGHTEN_THRESHOLD = 2
    private const val OOM_TIGHTEN_FACTOR = 0.5

    // -- State (JVM-safe, no Android deps in core logic) --

    private val lock = Any()
    @Volatile
    private var oomTightening = false

    /** 連續 OOM 計數；任何一次成功配置都會歸零。 */
    @Volatile
    private var consecutiveOomCount = 0

    /** 目前生效的單次配置上限（由 initialise 依裝置能力決定）。 */
    @Volatile
    private var maxSingleAllocationBytes: Long = ABSOLUTE_MAX_SINGLE_ALLOCATION_BYTES

    /** 最近一次 initialise 是否標記為低記憶體裝置。 */
    @Volatile
    private var lowRamDevice = false

    // -- M01：process-wide 預算 ledger（單一權威；lease 與 legacy RawReservation 共用）--

    private val ledgerLock = Any()
    private val ledgerReserved = AtomicLong(0L)
    private val latestGeneration = HashMap<String, Long>()

    /** 帳本不變式（ledger >= lease 持有量）被破壞的次數；正常恆為 0，不靜默吞 underflow。 */
    private val ledgerUnderflowViolations = AtomicLong(0L)

    /**
     * 目前實際生效的單次配置上限。
     *
     * 把「裝置上限」與「OOM 收緊」合成**單一**數字，避免兩處各自判斷
     * 造成重複砍半（先前 tightenedMax 與 maxSingleAllocationBytes 是兩個
     * 獨立概念，對外回報的 ceiling 不會反映收緊狀態）。
     */
    /**
     * R9.8-C4-02：目前生效的單次配置上限（位元組）。
     *
     * 對外公開是必要的：[ExportSessionPolicy] 要把「上限多少」寫進
     * 降級原因，否則使用者只看到 FAST，不知道門檻在哪。
     *
     * 先前我用正則去解析 [diagnosticsSnapshot] 的 `maxAlloc=NMB` 字串 ——
     * 那等於把診斷字串當 API 用，改個 key 就靜默失效。這裡直接給數字。
     */
    fun effectiveCeilingBytes(): Long = effectiveMaxSingleAllocationBytes()

    private fun effectiveMaxSingleAllocationBytes(): Long {
        val base = maxSingleAllocationBytes
        return if (oomTightening) (base * OOM_TIGHTEN_FACTOR).toLong() else base
    }

    /**
     * Initialise with actual device memory values.
     * Call from Application or ViewModel on start.
     */
    fun initialise(
        totalMemMb: Long = 0,
        isLowRamDevice: Boolean = false,
        deviceLocalHeapBytes: Long = 0L,
        availableMemMb: Long = 0L
    ) {
        synchronized(lock) {
            lowRamDevice = isLowRamDevice
            // M01：預算依可觀測 heap / available RAM / low-memory status / device limits 推導，
            // 不把裝置總 RAM 當成可用預算，也不讓任何非低 RAM 裝置一律拿固定 128MB。
            var ceiling = ABSOLUTE_MAX_SINGLE_ALLOCATION_BYTES
            if (deviceLocalHeapBytes > 0L) {
                ceiling = minOf(ceiling, deviceLocalHeapBytes / 4L)
            }
            if (totalMemMb > 0L) {
                val totalBytes = totalMemMb * 1024L * 1024L
                ceiling = minOf(ceiling, totalBytes / 8L)
            }
            if (availableMemMb > 0L) {
                val availableBytes = availableMemMb * 1024L * 1024L
                ceiling = minOf(ceiling, availableBytes / 4L)
            }
            if (isLowRamDevice) {
                ceiling = minOf(ceiling, LOW_RAM_MAX_SINGLE_ALLOCATION_BYTES)
            }
            maxSingleAllocationBytes = ceiling.coerceAtLeast(1L)
            // 重新初始化代表環境假設已更新，舊的收緊結論不再有效。
            oomTightening = false
            consecutiveOomCount = 0
        }
        logInfo(
            "initialise totalMemMb=$totalMemMb lowRam=$isLowRamDevice " +
                "deviceHeap=$deviceLocalHeapBytes availableMemMb=$availableMemMb -> maxSingleAlloc=" +
                "${maxSingleAllocationBytes / 1024 / 1024}MB"
        )
    }

    /**
     * R97-M01：從 Android 的 ActivityManager / MemoryInfo 實際初始化。
     *
     * 過去 [initialise] 沒有任何呼叫點，於是 `isLowRamDevice` 與
     * `totalMemMb` 是死參數：2GB 低階機與 16GB 旗艦拿到同一份預算。
     * 由 MainActivity 在啟動時呼叫此函式。
     */
    fun initialiseFromContext(context: android.content.Context) {
        try {
            val am = context.getSystemService(android.content.Context.ACTIVITY_SERVICE)
                as? android.app.ActivityManager
            val mi = android.app.ActivityManager.MemoryInfo()
            am?.getMemoryInfo(mi)
            val totalMb = if (am != null) mi.totalMem / (1024L * 1024L) else 0L
            val availableMb = if (am != null) mi.availMem / (1024L * 1024L) else 0L
            initialise(
                totalMemMb = totalMb,
                isLowRamDevice = am?.isLowRamDevice ?: false,
                deviceLocalHeapBytes = Runtime.getRuntime().maxMemory(),
                availableMemMb = availableMb
            )
        } catch (e: Throwable) {
            logWarn("initialiseFromContext failed: " + e.javaClass.name + ": " + e.message)
            initialise()
        }
    }

    /**
     * Core admission check: can we allocate [requestedBytes] for a bitmap?
     *
     * Returns true if the current JVM heap has enough free space AND the
     * requested size is within the maximum single-allocation limit.
     *
     * Pure function — no Android calls, JVM testable.
     */
    fun canAllocateBitmap(requestedBytes: Long): Boolean {
        if (requestedBytes <= 0L) return false
        val ceiling = effectiveMaxSingleAllocationBytes()
        if (requestedBytes > ceiling) {
            logWarn(
                "requested=$requestedBytes > effectiveMax=$ceiling " +
                    "(lowRam=$lowRamDevice oomTightening=$oomTightening) → reject"
            )
            return false
        }

        val freeHeap = java.lang.Runtime.getRuntime().freeMemory()
        val usedHeap = java.lang.Runtime.getRuntime().totalMemory() - freeHeap
        val maxHeap = java.lang.Runtime.getRuntime().maxMemory()
        val headroom = maxHeap - usedHeap

        if (headroom < MIN_FREE_HEAP_BYTES) {
            logWarn("headroom=${headroom / 1024 / 1024}MB < ${MIN_FREE_HEAP_BYTES / 1024 / 1024}MB → reject")
            return false
        }

        // Safety: only allocate up to ALLOCATION_SAFETY_FACTOR of the free headroom
        val safeBudget = (headroom * ALLOCATION_SAFETY_FACTOR).toLong()
        if (requestedBytes > safeBudget) {
            logWarn("requested=${requestedBytes / 1024 / 1024}MB > safeBudget=${safeBudget / 1024 / 1024}MB → reject")
            return false
        }

        return true
    }

    /**
     * Admission check for a Vulkan / native storage buffer allocation.
     * Uses the same heap headroom logic but with a more conservative threshold.
     */
    fun canAllocateNativeBuffer(requestedBytes: Long): Boolean {
        // Native buffers are harder to reclaim — use a stricter threshold
        return canAllocateBitmap(requestedBytes * 2) // double-check: requested * 2 <= safeBudget
    }

    // ------------------------------------------------------------------ M01 單一 ledger

    /** 目前 process-wide 已保留的位元組（lease + legacy 合計）。 */
    fun reservedBytes(): Long = ledgerReserved.get()

    /**
     * M01：以單一 process-wide ledger 取代／取得一份配置租約。
     *
     * 原子檢查 `reserved + plan.peakBytes <= ceilingBytes`（checked Long 加總），成功回傳
     * [ReservationLease]（初始持有 peakBytes）；任何不合法/超額/過期 generation/零預算
     * 一律回傳 null（呼叫端必須停止並誠實回報，不可自行跳過預算）。
     */
    fun reserve(
        plan: AllocationPlan,
        owner: String,
        generation: Long,
        ceilingBytes: Long = effectiveCeilingBytes()
    ): ReservationLease? {
        if (!plan.valid || owner.isBlank() || generation < 1L) return null
        if (ceilingBytes <= 0L) return null
        val peak = plan.peakBytes
        if (peak <= 0L || peak == Long.MAX_VALUE) return null
        synchronized(ledgerLock) {
            val latest = latestGeneration[owner] ?: Long.MIN_VALUE
            if (generation < latest) return null
            if (!tryReserveLocked(peak, ceilingBytes)) return null
            if (generation > latest) latestGeneration[owner] = generation
            return ReservationLease(
                owner = owner,
                generation = generation,
                stage = plan.stage,
                qualityTier = plan.qualityTier,
                width = plan.width,
                height = plan.height,
                initialReservedBytes = peak,
                ceilingBytes = ceilingBytes
            )
        }
    }

    /**
     * M01：宣告某 owner 進入新 generation（即使這次沒有成功保留）。
     * 之後舊 generation 的租約不可再放大，新保留也必須帶 >= generation。
     */
    fun supersede(owner: String, generation: Long) {
        if (owner.isBlank() || generation < 1L) return
        synchronized(ledgerLock) {
            val latest = latestGeneration[owner] ?: Long.MIN_VALUE
            if (generation > latest) latestGeneration[owner] = generation
        }
    }

    fun isGenerationSuperseded(owner: String, generation: Long): Boolean =
        synchronized(ledgerLock) {
            (latestGeneration[owner] ?: Long.MIN_VALUE) > generation
        }

    /**
     * 原子 resize（M01）：peak → sustained 縮小是單一差額加減（無先釋放再重搶的窗口）；
     * 放大需仍在 ceiling 內且未被新 generation 取代。
     */
    internal fun resizeLease(lease: ReservationLease, newBytes: Long, ceilingBytes: Long): Boolean {
        if (newBytes <= 0L) return false
        synchronized(ledgerLock) {
            if (lease.isClosedFlag()) return false
            val old = lease.currentBytes()
            if (newBytes == old) return true
            if (newBytes > old) {
                if (isGenerationSuperseded(lease.owner, lease.generation)) return false
                val delta = newBytes - old
                if (delta <= 0L || !tryReserveLocked(delta, ceilingBytes)) return false
                lease.commitBytes(newBytes)
                return true
            }
            val delta = old - newBytes
            val current = ledgerReserved.get()
            if (delta > current) {
                // 不靜默 clamp：不變式破壞時記錄違規並歸零帳本，讓診斷/測試看得到。
                ledgerUnderflowViolations.incrementAndGet()
                logError("ledger underflow on shrink: delta=$delta ledger=$current owner=${lease.owner} gen=${lease.generation}")
                ledgerReserved.set(0L)
            } else {
                ledgerReserved.set(current - delta)
            }
            lease.commitBytes(newBytes)
            return true
        }
    }

    /**
     * M01-R1 P0（#43 8240540694）：close 與 resize 共用 [ledgerLock] 的線性化點。
     * closed 檢查（CAS-once）、讀取並清零 lease 持有量、ledger 扣減全部在同一個 critical
     * section 內完成 —— resize/close 任意交錯都不會扣到別筆租約。underflow 不被 clamp
     * 吞掉：ledger < held 代表不變式破壞，記錄違規並歸零帳本。
     */
    internal fun closeLease(lease: ReservationLease) {
        synchronized(ledgerLock) {
            if (!lease.markClosedIfOpen()) return
            val held = lease.currentBytes()
            lease.commitBytes(0L)
            if (held <= 0L) return
            val current = ledgerReserved.get()
            if (held > current) {
                ledgerUnderflowViolations.incrementAndGet()
                logError("ledger underflow on close: held=$held ledger=$current owner=${lease.owner} gen=${lease.generation}")
                ledgerReserved.set(0L)
                return
            }
            ledgerReserved.set(current - held)
        }
    }

    internal fun releaseLedger(bytes: Long) {
        if (bytes <= 0L) return
        synchronized(ledgerLock) {
            val current = ledgerReserved.get()
            if (bytes > current) {
                ledgerUnderflowViolations.incrementAndGet()
                logError("ledger underflow on legacy release: bytes=$bytes ledger=$current")
                ledgerReserved.set(0L)
                return
            }
            ledgerReserved.set(current - bytes)
        }
    }

    private fun tryReserveLocked(bytes: Long, ceilingBytes: Long): Boolean {
        if (bytes <= 0L || ceilingBytes <= 0L) return false
        synchronized(ledgerLock) {
            val current = ledgerReserved.get()
            if (current >= ceilingBytes) return false
            val available = ceilingBytes - current
            if (bytes > available) return false
            val next = current + bytes
            if (next < 0L) return false
            ledgerReserved.set(next)
            return true
        }
    }

    /** 帳本 underflow 違規次數（正常應恆為 0；測試斷言用）。 */
    fun ledgerUnderflowViolationsForTesting(): Long = ledgerUnderflowViolations.get()

    /**
     * M01-R1：process-wide generation 配置器。同一 owner 的 generation 由單一權威遞增，
     * 不因 RenderCoordinator 重建而重置；新 generation 一出現即取代舊租約（舊租約不可再
     * 放大，但可縮小與關閉回收 —— 過期 close 照樣釋放）。
     */
    fun nextGeneration(owner: String): Long {
        if (owner.isBlank()) return 0L
        synchronized(ledgerLock) {
            val latest = latestGeneration[owner] ?: 0L
            val next = if (latest == Long.MAX_VALUE) Long.MAX_VALUE else latest + 1L
            latestGeneration[owner] = next
            return next
        }
    }

    /**
     * M01 legacy（unattributed）保留：只供 [RawAdmissionPolicy.RawReservation] 相容 shim
     * 與其既有測試使用；新程式碼一律走 [reserve] / [ReservationLease]。
     */
    fun tryReserveLegacy(bytes: Long, ceilingBytes: Long): Boolean = tryReserveLocked(bytes, ceilingBytes)

    fun releaseLegacy(bytes: Long) = releaseLedger(bytes)

    fun resetReservationsForTesting() {
        synchronized(ledgerLock) {
            ledgerReserved.set(0L)
            latestGeneration.clear()
            ledgerUnderflowViolations.set(0L)
        }
    }

    /**
     * Record that an OOM was caught. Tightens the budget for the next call.
     * Call from catch blocks that handle OutOfMemoryError.
     */
    fun onOutOfMemoryError(oome: OutOfMemoryError) {
        val shouldTighten: Boolean
        synchronized(lock) {
            consecutiveOomCount++
            shouldTighten = consecutiveOomCount >= OOM_TIGHTEN_THRESHOLD && !oomTightening
            if (shouldTighten) oomTightening = true
        }
        logError(
            "OOM caught (consecutive=$consecutiveOomCount, threshold=$OOM_TIGHTEN_THRESHOLD, " +
                "tightened=$shouldTighten): ${oome.message}"
        )
        // System.gc() is a best-effort hint — we don't rely on it
        System.gc()
    }

    /**
     * Reset OOM tightening after a successful allocation.
     * Call from a successful bitmap allocation that followed an OOM.
     */
    fun resetOomTightening() {
        synchronized(lock) {
            oomTightening = false
            consecutiveOomCount = 0
        }
    }

    /**
     * R97-M02：記錄一次成功的配置，把「連續 OOM」計數歸零。
     *
     * 沒有這個訊號，「連續」就退化成「累計」：一週內偶發的兩次 OOM 也會
     * 觸發收緊。呼叫端在 bitmap / native buffer 配置成功後呼叫一次。
     */
    fun noteAllocationSucceeded() {
        synchronized(lock) { consecutiveOomCount = 0 }
    }

    /**
     * Calculate the largest safe inSampleSize to keep a decode within budget.
     *
     * @param originalWidth source image width
     * @param originalHeight source image height
     * @param maxLongEdge maximum long edge allowed by RenderBackendPolicy
     * @return the smallest power-of-2 inSampleSize that keeps
     *         (originalWidth / sample) * (originalHeight / sample) * 4
     *         within [canAllocateBitmap]'s budget, or -1 if no budget allows
     *         even 1:1.
     */
    fun computeSafeInSampleSize(originalWidth: Int, originalHeight: Int, maxLongEdge: Int = 2560): Int {
        if (originalWidth <= 0 || originalHeight <= 0) return 1

        // R97-M01 修正：inSampleSize 是套在**原始尺寸**上的整數除數。
        // 舊實作先把寬高按 maxLongEdge 縮小、再用 sample=1 去算記憶體，
        // 於是 8000x6000 的來源回傳 sample=1 —— 呼叫端據此會解碼成完整
        // 8000x6000（約 192MB），長邊上限與記憶體預算同時被繞過。
        // 正確做法：先把 maxLongEdge 換算成「至少需要多大的 sample」。
        val longEdge = maxOf(originalWidth, originalHeight)
        var sample = 1
        while (longEdge / sample > maxLongEdge && sample < 64) {
            sample *= 2
        }

        // 再依記憶體預算繼續放大 sample（解碼後仍是 ARGB_8888 = 4 bytes/px）。
        while (sample < 64) {
            val adjustedW = originalWidth / sample
            val adjustedH = originalHeight / sample
            if (adjustedW <= 0 || adjustedH <= 0) return sample
            val bytes = adjustedW.toLong() * adjustedH.toLong() * 4L
            if (canAllocateBitmap(bytes)) return sample
            sample *= 2
        }

        // If even 64x downscale is too large, return 64 (caller will handle)
        return 64
    }

    /**
     * JVM-safe diagnostic snapshot for DiagnosticsSheet / logging.
     */
    fun diagnosticsSnapshot(): String {
        val free = java.lang.Runtime.getRuntime().freeMemory()
        val total = java.lang.Runtime.getRuntime().totalMemory()
        val max = java.lang.Runtime.getRuntime().maxMemory()
        val used = total - free
        return "heap used=${used / 1024 / 1024}MB free=${free / 1024 / 1024}MB " +
            "max=${max / 1024 / 1024}MB oomTightening=$oomTightening " +
            "consecutiveOom=$consecutiveOomCount lowRam=$lowRamDevice " +
            "minFree=${MIN_FREE_HEAP_BYTES / 1024 / 1024}MB safetyFactor=$ALLOCATION_SAFETY_FACTOR " +
            "maxAlloc=${maxSingleAllocationBytes / 1024 / 1024}MB " +
            "reserved=${ledgerReserved.get() / 1024 / 1024}MB"
    }

    /**
     * For JVM unit tests: reset OOM tightening.
     */
    fun resetForTesting() {
        synchronized(lock) {
            oomTightening = false
            consecutiveOomCount = 0
            maxSingleAllocationBytes = ABSOLUTE_MAX_SINGLE_ALLOCATION_BYTES
            lowRamDevice = false
        }
        resetReservationsForTesting()
    }

    /** For JVM unit tests: initialise without Android Context. */
    fun initialiseForTesting(
        totalMemMb: Long,
        isLowRamDevice: Boolean,
        deviceLocalHeapBytes: Long,
        availableMemMb: Long = 0L
    ) {
        initialise(totalMemMb, isLowRamDevice, deviceLocalHeapBytes, availableMemMb)
    }

    /** For JVM unit tests: the currently effective single-allocation ceiling. */
    fun maxSingleAllocationBytesForTesting(): Long = effectiveMaxSingleAllocationBytes()

    /**
     * For JVM unit tests: get current OOM tightening state.
     */
    /**
     * R9.8-C4-01：預算是否正處於「因連續 OOM 而收緊」的狀態。
     *
     * 這不是測試專用 —— 原生緩衝池的回收政策需要知道系統是不是已經在
     * 喊記憶體不夠，才知道該留多少。生產路徑呼叫 `...ForTesting()` 會
     * 讓「測試用」這個名字失去意義，也讓未來想刪測試鉤子的人踩到地雷。
     */
    fun isOomTighteningActive(): Boolean = oomTightening

    fun isOomTighteningActiveForTesting(): Boolean = oomTightening
}
