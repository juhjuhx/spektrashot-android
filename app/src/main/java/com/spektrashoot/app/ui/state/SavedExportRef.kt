package com.spektrashoot.app.ui.state

import android.net.Uri
import java.security.MessageDigest

/**
 * R9.9-B / R06 — 匯出來源的不可變身份。
 *
 * 取代全域可變的 `lastSavedMediaUri` / `lastSavedMediaMimeType`：每次匯出
 * 在提交瞬間凍結一份 `SavedExportRef`，之後的分享與回呼都只針對這一份
 * 身份。舊匯出的 URI 仍可分享，但不得覆蓋新選圖；失敗不重用舊 URI；
 * 遲到回呼不得污染 active share/畫面。
 *
 * [rendition] 區分原片（ORIGINAL，不依賴 recipe 改色）與渲染成片（RENDERED，
 * 必須與凍結的 recipe digest 相符）。[frozenRecipeDigest] 是提交時 recipe JSON
 * 的穩定摘要，讓晚到回呼能判斷配方是否已被後續更動覆蓋。
 */
data class SavedExportRef(
    val exportId: Long,
    val photoId: String,
    val sourceKey: String,
    val frozenRecipeDigest: String,
    val rendition: Rendition,
    val uri: Uri? = null,
    val mime: String,
) {
    /** 是否與給定的匯出身份相符（用於 gate 分享與回呼）。 */
    fun matches(exportId: Long, photoId: String): Boolean =
        this.exportId == exportId && this.photoId == photoId

    /** 是否與給定的 recipe 摘要相符（用於判斷配方是否已漂移）。 */
    fun recipeMatches(digest: String): Boolean = frozenRecipeDigest == digest
}

/** 匯出成片的兩種呈現形式。 */
enum class Rendition {
    /** 原片：不經過 recipe 改色，rendition 身份與 sourceKey / 原檔綁定。 */
    ORIGINAL,
    /** 渲染成片：經過 recipe 合成，rendition 必須與 frozenRecipeDigest 相符。 */
    RENDERED,
}

/** 將 recipe JSON 序列化後計算穩定摘要，作為 SavedExportRef 的 recipe 身份識別。 */
fun frozenRecipeDigest(recipeJson: String): String {
    val digest = MessageDigest.getInstance("SHA-256")
    digest.update(recipeJson.toByteArray(Charsets.UTF_8))
    return digest.digest().joinToString("") { "%02x".format(it) }
}
