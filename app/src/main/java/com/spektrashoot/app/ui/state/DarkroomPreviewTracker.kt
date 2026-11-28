package com.spektrashoot.app.ui.state

import java.util.concurrent.atomic.AtomicLong

/**
 * R9.9-B — latest-wins gate for darkroom preview callbacks.
 *
 * A preview render is async. Slider drags fire many renders, and opening a
 * different photo may leave one still in flight. RenderCoordinator dedupes by
 * its own requestId, but that only covers requests that actually reach it —
 * a photo switch issues no render, so the coordinator cannot know the old
 * callback is now irrelevant. This tracker adds a ViewModel-level generation
 * plus a sourceKey identity check: a callback may write UI state only when its
 * token is still current AND its sourceKey matches the one requested.
 *
 * It is intentionally tiny and thread-safe (callbacks arrive on the main
 * thread via a Handler post; requests are issued on the UI thread): the
 * generation is monotonic and never wraps in any realistic session.
 */
class DarkroomPreviewTracker {
    data class Token(val generation: Long, val sourceKey: String)

    private val generation = AtomicLong(0L)
    @Volatile
    private var currentSourceKey: String? = null
    private val _supersededCount = AtomicLong(0L)

    val supersededCount: Long get() = _supersededCount.get()

    /** Issue a token for a new preview request on [sourceKey]. */
    fun request(sourceKey: String): Token {
        // A request issued while an earlier one may still be in flight
        // supersedes it — count it so the merge/dedup is observable.
        if (generation.get() > 0L && currentSourceKey != null) {
            _supersededCount.incrementAndGet()
        }
        currentSourceKey = sourceKey
        return Token(generation.incrementAndGet(), sourceKey)
    }

    /**
     * User opened a different photo (or cleared the darkroom). No new render is
     * issued, so bump the generation and change the identity to invalidate any
     * callback still in flight for the previous photo.
     */
    fun switchSource(sourceKey: String?) {
        currentSourceKey = sourceKey
        _supersededCount.incrementAndGet()
        generation.incrementAndGet()
    }

    /**
     * RG-R99-02: the darkroom was left (back / retake / import / clear).
     * Invalidate every in-flight callback: none of them may write UI state,
     * set the "no preview" screen, or clear a newer request's busy flag.
     * A later [request] starts a fresh generation with a new source identity.
     */
    fun clear() {
        currentSourceKey = null
        _supersededCount.incrementAndGet()
        generation.incrementAndGet()
    }

    /** True only when [token] is still the newest request for its source. */
    fun accept(token: Token, callbackSourceKey: String): Boolean {
        if (token.generation != generation.get()) return false
        if (currentSourceKey != token.sourceKey) return false
        if (callbackSourceKey != token.sourceKey) return false
        return true
    }
}
