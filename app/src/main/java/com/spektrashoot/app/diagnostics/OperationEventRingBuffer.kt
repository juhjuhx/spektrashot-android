package com.spektrashoot.app.diagnostics

import java.util.ArrayDeque

/** Fixed vocabulary for local diagnostics; events cannot contain file paths or user text. */
enum class OperationEventName {
    APP_OPEN, CAMERA_DISCOVERY, CAMERA_BIND,
    ZOOM_REQUESTED, ZOOM_APPLIED, ZOOM_FAILED,
    FOCUS_REQUESTED, FOCUS_SUCCESS, FOCUS_FAILURE, FOCUS_CANCELLED,
    EXPOSURE_REQUESTED, EXPOSURE_APPLIED, EXPOSURE_FAILED,
    SHUTTER_PRESSED, IMAGE_CAPTURE, ORIGINAL_ASSET_PERSISTED, ORIGINAL_ASSET_FAILED,
    ROLL_CREATED, ROLL_SELECTED, ROLL_STATUS_CHANGED,
    FRAME_TRANSACTION_STARTED, FRAME_RESERVED, FRAME_COMMITTED, FRAME_COMMIT_FAILED,
    DARKROOM_SAVED, RENDER_PREVIEW_STARTED, RENDER_PREVIEW_FINISHED, RENDER_PREVIEW_FAILED,
    RENDER_EXPORT_STARTED, RENDER_EXPORT_FINISHED, RENDER_EXPORT_FAILED,
    EXPORT_VALIDATED, EXPORT_FAILED
}

enum class OperationEventOutcome { OBSERVED, STARTED, SUCCEEDED, FAILED, CANCELLED }

enum class OperationEventCode {
    NONE, UNSUPPORTED, NO_CAMERA, CAMERA_UNAVAILABLE, STORAGE_UNAVAILABLE,
    EMPTY_ASSET, PERSIST_FAILED, ROLL_UNAVAILABLE, FRAME_COMMIT_FAILED,
    DECODE_FAILED, RENDER_FAILED, EXPORT_FAILED, INVALID_OUTPUT, UNKNOWN
}

data class OperationTraceEvent(
    val timestampMs: Long,
    val event: OperationEventName,
    val outcome: OperationEventOutcome,
    val code: OperationEventCode
)

/** Thread-safe bounded ring; JSON output contains only timestamps and fixed enums. */
class OperationEventRingBuffer(private val capacity: Int = DEFAULT_CAPACITY) {
    companion object { const val DEFAULT_CAPACITY = 256 }

    init { require(capacity > 0) { "capacity must be positive" } }

    private val lock = Any()
    private val events = ArrayDeque<OperationTraceEvent>(capacity.coerceAtMost(16))
    private var dropped = 0L

    fun add(event: OperationTraceEvent) = synchronized(lock) {
        events.addLast(event)
        while (events.size > capacity) {
            events.removeFirst()
            dropped++
        }
    }

    fun restore(snapshot: List<OperationTraceEvent>, droppedCount: Long = 0L) = synchronized(lock) {
        events.clear()
        val retained = snapshot.takeLast(capacity)
        events.addAll(retained)
        dropped = droppedCount.coerceAtLeast(0L) + (snapshot.size - retained.size)
    }

    fun snapshot(): List<OperationTraceEvent> = synchronized(lock) { events.toList() }
    fun droppedCount(): Long = synchronized(lock) { dropped }

    fun toJsonArray(): String = synchronized(lock) {
        buildString {
            append('[')
            events.forEachIndexed { index, event ->
                if (index > 0) append(',')
                append("{\"timestampMs\":")
                append(event.timestampMs.coerceAtLeast(0L))
                append(",\"event\":\"")
                append(event.event.name)
                append("\",\"outcome\":\"")
                append(event.outcome.name)
                append("\",\"code\":\"")
                append(event.code.name)
                append("\"}")
            }
            append(']')
        }
    }
}
