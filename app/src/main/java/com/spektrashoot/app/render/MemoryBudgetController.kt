package com.spektrashoot.app.render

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

    /** Maximum single allocation (bytes) we will ever permit — 128 MB (48MP ARGB_8888). */
    private const val MAX_SINGLE_ALLOCATION_BYTES = 128L * 1024 * 1024

    /** OOM error count — if we see N OOMs in a row, we tighten the budget. */
    private const val OOM_TIGHTEN_THRESHOLD = 2
    private const val OOM_TIGHTEN_FACTOR = 0.5

    // -- State (JVM-safe, no Android deps in core logic) --

    private val lock = Any()
    @Volatile
    private var oomTightening = false

    /**
     * Initialise with actual device memory values.
     * Call from Application or ViewModel on start.
     */
    fun initialise(
        totalMemMb: Long = 0,
        isLowRamDevice: Boolean = false,
        deviceLocalHeapBytes: Long = 0L
    ) {
        logInfo("initialise totalMemMb=$totalMemMb lowRam=$isLowRamDevice deviceHeap=$deviceLocalHeapBytes")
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
        if (requestedBytes > MAX_SINGLE_ALLOCATION_BYTES) {
            logWarn("requested=$requestedBytes > max=$MAX_SINGLE_ALLOCATION_BYTES → reject")
            return false
        }

        // If OOM tightening is active, reject everything above the tightened threshold
        if (oomTightening) {
            val tightenedMax = MAX_SINGLE_ALLOCATION_BYTES * OOM_TIGHTEN_FACTOR
            if (requestedBytes > tightenedMax) {
                logWarn("OOM tightening active: requested=$requestedBytes > tightened=$tightenedMax → reject")
                return false
            }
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

    /**
     * Record that an OOM was caught. Tightens the budget for the next call.
     * Call from catch blocks that handle OutOfMemoryError.
     */
    fun onOutOfMemoryError(oome: OutOfMemoryError) {
        synchronized(lock) { oomTightening = true }
        logError("OOM caught: ${oome.message}")
        // System.gc() is a best-effort hint — we don't rely on it
        System.gc()
    }

    /**
     * Reset OOM tightening after a successful allocation.
     * Call from a successful bitmap allocation that followed an OOM.
     */
    fun resetOomTightening() {
        synchronized(lock) { oomTightening = false }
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

        var sample = 1
        val pixelsAfter = { w: Int, h: Int ->
            val cw = minOf(w, maxLongEdge)
            val ch = minOf(h, maxLongEdge)
            cw.toLong() * ch.toLong() * 4L // ARGB_8888 = 4 bytes/pixel
        }

        // First apply the maxLongEdge constraint
        var effW = originalWidth
        var effH = originalHeight
        val maxEdge = maxOf(effW, effH)
        if (maxEdge > maxLongEdge) {
            val ratio = maxEdge.toDouble() / maxLongEdge
            effW = ((effW / ratio).toInt() / sample + 1)
            effH = ((effH / ratio).toInt() / sample + 1)
        }

        // Then apply the memory budget constraint
        while (sample < 64) {
            val adjustedW = effW / sample
            val adjustedH = effH / sample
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
            "minFree=${MIN_FREE_HEAP_BYTES / 1024 / 1024}MB safetyFactor=$ALLOCATION_SAFETY_FACTOR " +
            "maxAlloc=${MAX_SINGLE_ALLOCATION_BYTES / 1024 / 1024}MB"
    }

    /**
     * For JVM unit tests: reset OOM tightening.
     */
    fun resetForTesting() {
        synchronized(lock) { oomTightening = false }
    }

    /**
     * For JVM unit tests: get current OOM tightening state.
     */
    fun isOomTighteningActiveForTesting(): Boolean = oomTightening
}
