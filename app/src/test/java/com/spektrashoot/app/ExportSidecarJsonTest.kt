package com.spektrashoot.app

import com.spektrashoot.app.library.buildExportSidecarJson
import com.spektrashoot.app.library.escapeJsonString
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R97-C02 — durable atomic export: sidecar metadata must be real, parseable JSON.
 *
 * The previous sidecar was built by string concatenation, so any rollId, frame
 * path or source URI containing a quote, backslash, newline or control character
 * produced invalid JSON and the metadata could never be read back.
 */
class ExportSidecarJsonTest {

    @Test
    fun sidecar_is_parseable_json() {
        val json = buildExportSidecarJson(
            rollId = "roll-1",
            frameNumber = 3,
            sourceAssetUri = "/data/pictures/processed_3.jpg",
            outputPath = "/data/exports/roll-1/roll-1_frame_3.jpg",
            exportedAt = 1700000000000L
        )
        val obj = JSONObject(json)
        assertEquals("roll-1", obj.getString("rollId"))
        assertEquals(3, obj.getInt("frameNumber"))
        assertEquals("/data/pictures/processed_3.jpg", obj.getString("sourceAssetUri"))
        assertEquals("/data/exports/roll-1/roll-1_frame_3.jpg", obj.getString("outputPath"))
        assertEquals(1700000000000L, obj.getLong("exportedAt"))
        // R97-P0-03：v2 起記錄成品位元組數，讓身份驗證能偵測檔案被替換。
        assertEquals(2, obj.getInt("sidecarVersion"))
    }

    @Test
    fun sidecar_records_outputByteLength() {
        val json = buildExportSidecarJson(
            rollId = "roll-1",
            frameNumber = 3,
            sourceAssetUri = "/p/processed_3.jpg",
            outputPath = "/e/roll-1_frame_3.jpg",
            exportedAt = 1L,
            outputByteLength = 81920L
        )
        assertEquals(81920L, JSONObject(json).getLong("outputByteLength"))
    }

    @Test
    fun sidecar_byteLength_defaultsToZeroWhenUnknown() {
        val json = buildExportSidecarJson(
            rollId = "roll-1",
            frameNumber = 3,
            sourceAssetUri = "/p/processed_3.jpg",
            outputPath = "/e/roll-1_frame_3.jpg",
            exportedAt = 1L
        )
        // 0 代表「未記錄」；驗證端不得因此判定失敗（v1 相容路徑）。
        assertEquals(0L, JSONObject(json).getLong("outputByteLength"))
    }

    @Test
    fun sidecar_escapes_quotes_in_paths() {
        val json = buildExportSidecarJson(
            rollId = "roll\"quoted",
            frameNumber = 1,
            sourceAssetUri = "/a/b\"c.jpg",
            outputPath = "/d/e\"f.jpg",
            exportedAt = 1L
        )
        val obj = JSONObject(json)
        assertEquals("roll\"quoted", obj.getString("rollId"))
        assertEquals("/a/b\"c.jpg", obj.getString("sourceAssetUri"))
        assertEquals("/d/e\"f.jpg", obj.getString("outputPath"))
    }

    @Test
    fun sidecar_escapes_backslash_and_control_chars() {
        val json = buildExportSidecarJson(
            rollId = "roll\\back",
            frameNumber = 2,
            sourceAssetUri = "/a\nb\tc.jpg",
            outputPath = "/d/e.jpg",
            exportedAt = 2L
        )
        val obj = JSONObject(json)
        assertEquals("roll\\back", obj.getString("rollId"))
        assertEquals("/a\nb\tc.jpg", obj.getString("sourceAssetUri"))
    }

    @Test
    fun sidecar_handles_unicode_paths() {
        val json = buildExportSidecarJson(
            rollId = "膠卷一",
            frameNumber = 7,
            sourceAssetUri = "/sdcard/照片/成片_7.jpg",
            outputPath = "/sdcard/匯出/膠卷一_frame_7.jpg",
            exportedAt = 7L
        )
        val obj = JSONObject(json)
        assertEquals("膠卷一", obj.getString("rollId"))
        assertEquals("/sdcard/照片/成片_7.jpg", obj.getString("sourceAssetUri"))
    }

    @Test
    fun escapeJsonString_covers_specials() {
        assertEquals("plain", escapeJsonString("plain"))
        assertEquals("a\\\"b", escapeJsonString("a\"b"))
        assertEquals("a\\\\b", escapeJsonString("a\\b"))
        assertEquals("a\\nb", escapeJsonString("a\nb"))
        assertEquals("a\\rb", escapeJsonString("a\rb"))
        assertEquals("a\\tb", escapeJsonString("a\tb"))
        assertTrue(escapeJsonString("\u0001").startsWith("\\u"))
    }
}
