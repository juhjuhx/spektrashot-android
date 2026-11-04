package com.spektrashoot.app.library

/**
 * R9-30: bounded, deterministic prune plan for Contact Sheet thumbnail caches.
 *
 * [ContactSheetRepository.materializeContentUri] copies content:// URIs into
 * filesDir/sheet_sources and reuses them by name. Nothing ever removed them,
 * so the directory grew once per distinct source URI for the entire lifetime
 * of the app. This object computes WHICH files to evict; the repository owns
 * the actual File.delete() (pure Kotlin here, no android classes → JVM test).
 *
 * Invariant: the single newest file is ALWAYS kept, even if it alone exceeds
 * the byte budget — deleting it would break the sheet the user is composing.
 * Oldest (by lastModified, then name for tie-stability) is evicted first.
 */
object ThumbnailCachePolicy {

    const val DEFAULT_MAX_ENTRIES = 64
    const val DEFAULT_MAX_BYTES = 16L * 1024 * 1024 // 16 MiB

    /** Minimal view of a cache file — lets the policy be tested without Android. */
    interface CacheEntry {
        val name: String
        val sizeBytes: Long
        val lastModified: Long
    }

    data class PrunePlan(
        /** Names that survive, oldest → newest. */
        val keep: List<String>,
        /** Names to delete, oldest → newest. */
        val delete: List<String>,
        val byteReduction: Long
    )

    /**
     * Compute the eviction plan. Pure/deterministic: same input → same output.
     *
     * Algorithm:
     *  1. sort all entries oldest → newest by (lastModified, name);
     *  2. determine how many to evict so that BOTH budgets are satisfied:
     *     - entry budget: keep at most maxEntries (but at least 1);
     *     - byte budget: keep removing oldest while total > maxBytes
     *       (but always leave at least the newest 1);
     *  3. the first `evictCount` sorted entries are `delete`, the rest `keep`.
     */
    fun prunePlan(
        entries: List<CacheEntry>,
        maxEntries: Int = DEFAULT_MAX_ENTRIES,
        maxBytes: Long = DEFAULT_MAX_BYTES
    ): PrunePlan {
        if (entries.isEmpty()) return PrunePlan(emptyList(), emptyList(), 0L)
        require(maxEntries > 0) { "maxEntries must be positive" }
        require(maxBytes >= 0L) { "maxBytes must be non-negative" }

        val sorted = entries.sortedWith(compareBy<CacheEntry> { it.lastModified }.thenBy { it.name })
        val totalBytes = sorted.sumOf { it.sizeBytes.coerceAtLeast(0L) }
        val minKeep = 1 // never delete the newest file

        // Evict at least enough to satisfy the entry budget.
        var evictCount = (sorted.size - maxEntries).coerceAtLeast(0)

        // Then keep evicting oldest while the remaining bytes still exceed budget.
        fun bytesAfterEvicting(n: Int): Long =
            sorted.drop(n).sumOf { it.sizeBytes.coerceAtLeast(0L) }

        while (sorted.size - evictCount > minKeep &&
            bytesAfterEvicting(evictCount) > maxBytes
        ) {
            evictCount++
        }

        val evicted = sorted.take(evictCount)
        val kept = sorted.drop(evictCount)
        return PrunePlan(
            keep = kept.map { it.name },
            delete = evicted.map { it.name },
            byteReduction = evicted.sumOf { it.sizeBytes.coerceAtLeast(0L) }
        )
    }
}
