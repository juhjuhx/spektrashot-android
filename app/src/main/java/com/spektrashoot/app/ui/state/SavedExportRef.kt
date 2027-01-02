package com.spektrashoot.app.ui.state

import android.net.Uri
import com.spektrashoot.app.model.FilmRecipe
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject

/**
 * R9.9-B / R06 — 匯出來源的不可變身份。
 *
 * 取代全域可變的 `lastSavedMediaUri` / `lastSavedMediaMimeType`：每次匯出
 * 在提交瞬間凍結一份 `SavedExportRef`，之後的分享與回呼都只針對這一份
 * 身份。舊匯出的 URI 仍可分享，但不得覆蓋新選圖；失敗不重用舊 URI；
 * 遲到回呼不得污染 active share/畫面。
 *
 * [rendition] 區分原片（ORIGINAL，不依賴 recipe 改色）與渲染成片（RENDERED，
 * 必須與凍結的 recipe digest 相符）。[frozenRecipeDigest] 是提交時 recipe 的
 * canonical 摘要，讓晚到回呼與分享能判斷配方是否已被後續更動覆蓋。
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
    /**
     * 單一身份判定：照片、來源、rendition 與 showOriginal 必須相符；
     * RENDERED 額外要求 canonical recipe digest 相符，ORIGINAL 不依賴 recipe。
     */
    fun matchesCurrent(
        photoId: String?,
        sourceKey: String?,
        showOriginal: Boolean,
        currentRecipeDigest: String,
    ): Boolean {
        if (photoId == null || this.photoId != photoId) return false
        if (sourceKey == null || this.sourceKey != sourceKey) return false
        val expectedRendition = if (showOriginal) Rendition.ORIGINAL else Rendition.RENDERED
        if (rendition != expectedRendition) return false
        return if (rendition == Rendition.RENDERED) {
            frozenRecipeDigest == currentRecipeDigest
        } else {
            true
        }
    }

    /**
     * R9.9-G0：分享只認本次已發布的 SavedExportRef（URI/MIME/rendition/photoId/
     * exportId），不再由 live showOriginal/preview 推導。
     *
     * - ORIGINAL：只要 photoId + sourceKey 相符即可分享（不依賴當下 recipe digest）。
     * - RENDERED：還要求凍結的 canonical recipe digest 與當前相同。
     * - compareOriginal / showOriginal 等暫態顯示旗標完全不參與判定。
     */
    fun matchesPublishedShare(
        photoId: String?,
        sourceKey: String?,
        currentRecipeDigest: String,
    ): Boolean {
        if (photoId == null || this.photoId != photoId) return false
        if (sourceKey == null || this.sourceKey != sourceKey) return false
        return if (rendition == Rendition.RENDERED) {
            frozenRecipeDigest == currentRecipeDigest
        } else {
            true
        }
    }
}

/** 匯出成片的兩種呈現形式。 */
enum class Rendition {
    /** 原片：不經過 recipe 改色，rendition 身份與 sourceKey / 原檔綁定。 */
    ORIGINAL,
    /** 渲染成片：經過 recipe 合成，rendition 必須與 frozenRecipeDigest 相符。 */
    RENDERED,
}

/**
 * 不影響最終成像的 recipe 欄位：識別名稱與 schema/engine 版本字串。
 * canonical digest 排除它們，避免配方改名、版本字串造成假性漂移；
 * 其餘欄位（含輸出合成與色調）全部保留，任何可能改變成片的欄位都會改變 digest。
 */
private val NON_OPTICAL_RECIPE_KEYS = setOf(
    "recipeId",
    "recipeName",
    "schemaVersion",
    "engineVersion",
)

/** base provenance 額外排除 post-print tone，避免 tone-only 變更更動 native 基底身份。 */
private val BASE_RECIPE_EXCLUDED_KEYS = NON_OPTICAL_RECIPE_KEYS + "postPrintToneJson"

/** 將 recipe JSON 解析後遞迴排序 key、排除非光學欄位，產生穩定的 canonical JSON。 */
fun canonicalRecipeJson(recipeJson: String): String =
    canonicalizeJsonValue(JSONObject(recipeJson), NON_OPTICAL_RECIPE_KEYS)

/**
 * B02b review2 — native 基底 provenance 的 canonical JSON。
 *
 * 除了一般的非光學欄位外，再排除 `postPrintToneJson`：tone 只屬於最後的
 * shareable preview，不改變 Native 基底成片；因此 tone-only 變更必須讓 full
 * canonical digest 改變、base digest 保持不變。
 */
fun canonicalBaseRecipeJson(recipeJson: String): String =
    canonicalizeJsonValue(JSONObject(recipeJson), BASE_RECIPE_EXCLUDED_KEYS)

private fun canonicalizeJsonValue(
    value: Any?,
    excludedKeys: Set<String>,
): String = when (value) {
    null, JSONObject.NULL -> "null"
    is JSONObject -> {
        val keys = value.keys().asSequence()
            .filterNot { it in excludedKeys }
            .sorted()
            .toList()
        keys.joinToString(prefix = "{", postfix = "}", separator = ",") { key ->
            JSONObject.quote(key) + ":" + canonicalizeJsonValue(value.opt(key), excludedKeys)
        }
    }
    is JSONArray -> (0 until value.length()).joinToString(prefix = "[", postfix = "]") { index ->
        canonicalizeJsonValue(value.opt(index), excludedKeys)
    }
    is String -> JSONObject.quote(value)
    is Boolean, is Number -> value.toString()
    else -> JSONObject.quote(value.toString())
}

/** 對 canonical JSON 計算 SHA-256 十六進位摘要。 */
fun frozenRecipeDigest(recipeJson: String): String =
    sha256Hex(canonicalRecipeJson(recipeJson))

/** 提交匯出與分享比對共用同一個 canonical 摘要函數。 */
fun canonicalRecipeDigest(recipe: FilmRecipe): String =
    frozenRecipeDigest(recipe.toJsonString())

/** B02b review2 — native 基底摘要：full digest 排除 postPrintTone 後的結果。 */
fun baseRecipeDigest(recipe: FilmRecipe): String =
    sha256Hex(canonicalBaseRecipeJson(recipe.toJsonString()))

private fun sha256Hex(input: String): String {
    val digest = MessageDigest.getInstance("SHA-256")
    digest.update(input.toByteArray(Charsets.UTF_8))
    return digest.digest().joinToString("") { "%02x".format(it) }
}
