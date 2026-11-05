package com.spektrashoot.app.diagnostics

import android.content.Context
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject

/** Persists a bounded, privacy-safe operation ring locally for diagnostics export. */
object OperationEventTrace {
    private const val PREFS_NAME = "spektrashot_operation_trace"
    private const val EVENTS_KEY = "events"
    private const val DROPPED_KEY = "dropped"
    private const val CAPACITY = OperationEventRingBuffer.DEFAULT_CAPACITY

    private val lock = Any()
    private val buffers = mutableMapOf<String, OperationEventRingBuffer>()
    private val lastPersistElapsedMs = mutableMapOf<OperationEventName, Long>()

    fun record(
        context: Context,
        event: OperationEventName,
        outcome: OperationEventOutcome = OperationEventOutcome.OBSERVED,
        code: OperationEventCode = OperationEventCode.NONE
    ) {
        runCatching {
            synchronized(lock) {
                val app = context.applicationContext
                val prefs = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                val buffer = bufferFor(app, prefs)
                buffer.add(OperationTraceEvent(System.currentTimeMillis(), event, outcome, code))
                if (shouldPersist(event)) persist(buffer, prefs)
            }
        }
    }

    fun snapshot(context: Context): JSONObject = synchronized(lock) {
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val buffer = bufferFor(app, prefs)
        persist(buffer, prefs)
        JSONObject()
            .put("schemaVersion", 1)
            .put("capacity", CAPACITY)
            .put("droppedCount", buffer.droppedCount())
            .put("events", JSONArray(buffer.toJsonArray()))
    }

    private fun persist(buffer: OperationEventRingBuffer, prefs: android.content.SharedPreferences) {
        prefs.edit()
            .putString(EVENTS_KEY, buffer.toJsonArray())
            .putLong(DROPPED_KEY, buffer.droppedCount())
            .apply()
    }

    private fun shouldPersist(event: OperationEventName): Boolean {
        val interval = when (event) {
            OperationEventName.ZOOM_REQUESTED,
            OperationEventName.ZOOM_APPLIED,
            OperationEventName.EXPOSURE_REQUESTED,
            OperationEventName.EXPOSURE_APPLIED,
            OperationEventName.RENDER_PREVIEW_STARTED,
            OperationEventName.RENDER_PREVIEW_FINISHED -> 1_000L
            else -> return true
        }
        val now = SystemClock.elapsedRealtime()
        val previous = lastPersistElapsedMs[event]
        if (previous != null && now - previous < interval) return false
        lastPersistElapsedMs[event] = now
        return true
    }

    private fun bufferFor(context: Context, prefs: android.content.SharedPreferences): OperationEventRingBuffer {
        buffers[context.packageName]?.let { return it }
        val buffer = OperationEventRingBuffer(CAPACITY)
        val restored = mutableListOf<OperationTraceEvent>()
        val encoded = runCatching { prefs.getString(EVENTS_KEY, "[]") }.getOrNull()
        runCatching {
            val array = JSONArray(encoded ?: "[]")
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val event = enumValue<OperationEventName>(item.optString("event")) ?: continue
                val outcome = enumValue<OperationEventOutcome>(item.optString("outcome")) ?: continue
                val code = enumValue<OperationEventCode>(item.optString("code")) ?: OperationEventCode.UNKNOWN
                val timestamp = item.optLong("timestampMs", -1L)
                if (timestamp >= 0L) restored += OperationTraceEvent(timestamp, event, outcome, code)
            }
        }
        buffer.restore(restored, runCatching { prefs.getLong(DROPPED_KEY, 0L) }.getOrDefault(0L))
        buffers[context.packageName] = buffer
        return buffer
    }

    private inline fun <reified T : Enum<T>> enumValue(value: String): T? =
        runCatching { enumValueOf<T>(value) }.getOrNull()
}
