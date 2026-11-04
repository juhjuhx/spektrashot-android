package com.spektrashoot.app.perf

import java.util.concurrent.atomic.AtomicLong

/**
 * R9-30: bounded, opt-in in-memory trace buffer.
 *
 * R8's [com.spektrashoot.app.perf.PerfLog] used an always-on, unbounded
 * ConcurrentLinkedQueue — every capture accumulated JSON objects for the
 * entire process lifetime. This buffer:
 *  - is OFF until [setEnabled](true) (an explicit user action in Diagnostics),
 *  - keeps at most [maxEntries] JSON strings (oldest dropped first),
 *  - never allocates JSON objects when disabled (add() returns immediately),
 *  - honestly reports how many entries were dropped so an exported trace is
 *    never mistaken for a complete one.
 *
 * Pure Kotlin (no Android classes) so the whole policy is JVM-testable.
 * Thread-safe: a single lock guards the ring, the enabled flag and counters.
 */
class PerfTraceBuffer(private val maxEntries: Int) {

    init {
        require(maxEntries > 0) { "maxEntries must be positive, got $maxEntries" }
    }

    private val lock = Any()
    private val ring = ArrayDeque<String>(maxEntries.coerceAtMost(16))
    private var isEnabled = false
    private val dropped = AtomicLong(0L)

    /** Current opt-in state. Volatile so UI reads see the latest value. */
    val enabled: Boolean
        get() = synchronized(lock) { isEnabled }

    /**
     * Enable/disable tracing. Disabling does NOT discard already collected
     * entries (the user may still want to export them); only new adds stop.
     */
    fun setEnabled(value: Boolean) {
        synchronized(lock) { isEnabled = value }
    }

    /**
     * Append a pre-serialised JSON object. Returns false (and allocates
     * nothing) when tracing is disabled or the caller passed a blank string.
     */
    fun add(jsonObjectText: String): Boolean {
        if (jsonObjectText.isBlank()) return false
        synchronized(lock) {
            if (!isEnabled) return false
            ring.addLast(jsonObjectText)
            while (ring.size > maxEntries) {
                ring.removeFirst()
                dropped.incrementAndGet()
            }
        }
        return true
    }

    fun size(): Int = synchronized(lock) { ring.size }

    /** Number of entries evicted since the last [clear] (or buffer creation). */
    fun droppedCount(): Long = dropped.get()

    /** Snapshot of retained entries, oldest → newest. */
    fun entries(): List<String> = synchronized(lock) { ring.toList() }

    /** Serialise retained entries as a JSON array string. */
    fun dumpJsonArray(): String = synchronized(lock) {
        buildString {
            append('[')
            ring.forEachIndexed { i, e ->
                if (i > 0) append(',')
                append(e)
            }
            append(']')
        }
    }

    /** Start a fresh trace session; keeps the current enabled state. */
    fun clear() {
        synchronized(lock) { ring.clear() }
        dropped.set(0L)
    }
}
