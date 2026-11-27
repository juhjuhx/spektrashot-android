package com.spektrashoot.app.library

import java.util.UUID

/**
 * Issue #35 — ported from PR #12 (`8ebeb946c2712ba785862b576a01bdf16ab294ef`).
 *
 * Roll 原圖匯出命名與 MIME policy；不把來源 URI/私有路徑寫入相簿名稱。
 * The current candidate's "save original" path hardcodes `.jpg` / `image/jpeg`,
 * which mislabels DNG sources and leaks private path fragments into the display
 * name. This policy derives the real extension/MIME and sanitizes the name.
 */
object RollOriginalExportPolicy {

    fun extension(assetUri: String?, sourceMimeType: String?): String {
        val leaf = assetUri
            ?.substringBefore('?')
            ?.substringAfterLast('/')
            .orEmpty()
        val pathExtension = leaf.substringAfterLast('.', "").lowercase()
        if (pathExtension in setOf("dng", "jpg", "jpeg")) {
            return if (pathExtension == "jpeg") "jpg" else pathExtension
        }
        return if (sourceMimeType.orEmpty().contains("dng", ignoreCase = true)) "dng" else "jpg"
    }

    fun mimeType(extension: String): String =
        if (extension.equals("dng", ignoreCase = true)) "image/x-adobe-dng" else "image/jpeg"

    fun displayName(
        rollId: String,
        frameNumber: Int,
        extension: String,
        uniqueSuffix: String = UUID.randomUUID().toString()
    ): String {
        val safeRoll = rollId.replace(Regex("[^A-Za-z0-9_-]"), "_").take(40).ifBlank { "roll" }
        val safeExtension = if (extension.equals("dng", ignoreCase = true)) "dng" else "jpg"
        val safeSuffix = uniqueSuffix.replace(Regex("[^A-Za-z0-9_-]"), "_").take(32)
            .ifBlank { UUID.randomUUID().toString() }
        return "SpektraShot_${safeRoll}_F${frameNumber.coerceAtLeast(0).toString().padStart(3, '0')}_orig_${safeSuffix}.${safeExtension}"
    }
}
