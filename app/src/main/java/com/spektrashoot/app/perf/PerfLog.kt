package com.spektrashoot.app.perf

import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * 效能紀錄器：所有時間以毫秒計，全部在本機累積，不上傳。
 * 每張影像紀錄：解析度、格式、預設、耗時、峰值記憶體、GPU 錯誤、完整性檢查。
 */
object PerfLog {

    private const val TAG = "SpektraShotPerf"
    private val entries = ConcurrentLinkedQueue<JSONObject>()

    fun mark(event: String, detail: String = "") {
        val e = JSONObject()
        e.put("t", System.currentTimeMillis())
        e.put("event", event)
        if (detail.isNotEmpty()) e.put("detail", detail)
        entries.add(e)
        Log.i(TAG, "$event $detail")
    }

    fun recordImage(
        width: Int,
        height: Int,
        format: String,
        preset: String,
        renderMs: Long,
        peakMemBytes: Long,
        gpuError: String?,
        integrityOk: Boolean,
        note: String = ""
    ) {
        val e = JSONObject()
        e.put("t", System.currentTimeMillis())
        e.put("type", "image")
        e.put("width", width)
        e.put("height", height)
        e.put("megapixels", (width.toLong() * height) / 1_000_000.0)
        e.put("format", format)
        e.put("preset", preset)
        e.put("renderMs", renderMs)
        e.put("peakMemBytes", peakMemBytes)
        e.put("gpuError", gpuError ?: "none")
        e.put("integrityOk", integrityOk)
        if (note.isNotEmpty()) e.put("note", note)
        entries.add(e)
        Log.i(TAG, e.toString())
    }

    fun dumpJson(): String {
        val arr = JSONArray()
        entries.forEach { arr.put(it) }
        val root = JSONObject()
        root.put("generatedAtMs", System.currentTimeMillis())
        root.put("count", entries.size)
        root.put("entries", arr)
        return root.toString(2)
    }

    fun exportToFile(dir: File): File {
        dir.mkdirs()
        val f = File(dir, "spektrashoot_perf_${System.currentTimeMillis()}.json")
        f.writeText(dumpJson())
        return f
    }

    fun clear() = entries.clear()
}
