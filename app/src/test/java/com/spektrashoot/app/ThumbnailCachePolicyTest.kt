package com.spektrashoot.app

import com.spektrashoot.app.library.ThumbnailCachePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R9-30: Contact Sheet can import content:// URIs into filesDir/sheet_sources.
 * That directory had NO bound and grew once per distinct URI for the life of
 * the app. The prune plan must be deterministic, keep the newest files, and
 * never propose deleting anything when under budget.
 *
 * Plan semantics (oldest -> newest order in both lists):
 *  - keep  = survivors (all files that remain)
 *  - delete= evicted files (the oldest ones)
 *  - byteReduction = sum of deleted file sizes
 */
class ThumbnailCachePolicyTest {

    @Test
    fun `under both budgets nothing is pruned`() {
        val files = listOf(
            CacheFile("a.jpg", 100L, 10L),
            CacheFile("b.jpg", 100L, 20L)
        )
        val plan = ThumbnailCachePolicy.prunePlan(files, maxEntries = 8, maxBytes = 1000L)
        assertEquals(listOf("a.jpg", "b.jpg"), plan.keep)
        assertTrue(plan.delete.isEmpty())
        assertEquals(0L, plan.byteReduction)
    }

    @Test
    fun `exactly at the entry budget is not pruned`() {
        val files = (1..4).map { CacheFile("f$it.jpg", 100L, it.toLong()) }
        val plan = ThumbnailCachePolicy.prunePlan(files, maxEntries = 4, maxBytes = 100000L)
        assertTrue(plan.delete.isEmpty())
        assertEquals(4, plan.keep.size)
    }

    @Test
    fun `over the entry budget deletes the oldest and keeps the newest`() {
        val files = (1..6).map { CacheFile("f$it.jpg", 100L, it.toLong()) }
        val plan = ThumbnailCachePolicy.prunePlan(files, maxEntries = 4, maxBytes = 100000L)
        assertEquals(listOf("f3.jpg", "f4.jpg", "f5.jpg", "f6.jpg"), plan.keep)
        assertEquals(listOf("f1.jpg", "f2.jpg"), plan.delete)
        assertEquals(200L, plan.byteReduction)
    }

    @Test
    fun `over the byte budget deletes oldest until under budget`() {
        // 4 files x 300 bytes = 1200 > 700. Two must go to reach 600.
        val files = (1..4).map { CacheFile("f$it.jpg", 300L, it.toLong()) }
        val plan = ThumbnailCachePolicy.prunePlan(files, maxEntries = 100, maxBytes = 700L)
        assertEquals(listOf("f1.jpg", "f2.jpg"), plan.delete)
        assertEquals(listOf("f3.jpg", "f4.jpg"), plan.keep)
        assertEquals(600L, plan.byteReduction)
    }

    @Test
    fun `newest file is always retained even when it alone exceeds the byte budget`() {
        val files = listOf(
            CacheFile("old.jpg", 100L, 1L),
            CacheFile("new.jpg", 5000L, 2L)
        )
        val plan = ThumbnailCachePolicy.prunePlan(files, maxEntries = 100, maxBytes = 1000L)
        assertEquals(listOf("new.jpg"), plan.keep)
        assertEquals(listOf("old.jpg"), plan.delete)
    }

    @Test
    fun `empty directory yields an empty plan`() {
        val plan = ThumbnailCachePolicy.prunePlan(
            emptyList<ThumbnailCachePolicy.CacheEntry>(), maxEntries = 8, maxBytes = 1000L
        )
        assertTrue(plan.keep.isEmpty())
        assertTrue(plan.delete.isEmpty())
        assertEquals(0L, plan.byteReduction)
    }

    @Test
    fun `equal timestamps keep a stable name order so the plan is deterministic`() {
        val files = listOf(
            CacheFile("c.jpg", 100L, 5L),
            CacheFile("a.jpg", 100L, 5L),
            CacheFile("b.jpg", 100L, 5L)
        )
        val plan = ThumbnailCachePolicy.prunePlan(files, maxEntries = 1, maxBytes = 100000L)
        assertEquals(listOf("c.jpg"), plan.keep) // sorted (ts, name) -> a,b,c; newest = c
        assertEquals(listOf("a.jpg", "b.jpg"), plan.delete)
    }

    private data class CacheFile(
        override val name: String,
        override val sizeBytes: Long,
        override val lastModified: Long
    ) : ThumbnailCachePolicy.CacheEntry
}
