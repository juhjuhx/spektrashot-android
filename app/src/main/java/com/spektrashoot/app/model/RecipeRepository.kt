package com.spektrashoot.app.model

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * 本地底片配方倉庫。
 *
 * 使用 SharedPreferences 存放一份 JSON array，足夠小型配方庫使用，
 * 且不需要資料庫或雲端依賴。每筆配方帶 schemaVersion，可載入舊版資料。
 */
class RecipeRepository(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    data class SavedRecipe(
        val id: String,
        val name: String,
        val recipe: FilmRecipe,
        val createdAt: Long,
        val updatedAt: Long
    )

    private fun readArray(): JSONArray {
        val raw = prefs.getString(KEY_RECIPES, null) ?: return JSONArray()
        return try {
            JSONArray(raw)
        } catch (_: Throwable) {
            JSONArray()
        }
    }

    private fun writeArray(arr: JSONArray) {
        prefs.edit().putString(KEY_RECIPES, arr.toString()).apply()
    }

    fun list(): List<SavedRecipe> {
        val arr = readArray()
        val out = ArrayList<SavedRecipe>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val recipeJson = o.optString("recipeJson", null) ?: continue
            val recipe = try {
                FilmRecipe.fromJsonString(recipeJson)
            } catch (_: Throwable) {
                continue
            }
            out.add(
                SavedRecipe(
                    id = o.optString("id", recipe.recipeId),
                    name = o.optString("name", recipe.recipeName),
                    recipe = recipe,
                    createdAt = o.optLong("createdAt", 0L),
                    updatedAt = o.optLong("updatedAt", 0L)
                )
            )
        }
        return out.sortedByDescending { it.updatedAt }
    }

    fun recent(limit: Int = 5): List<SavedRecipe> = list().take(limit)

    fun save(recipe: FilmRecipe, name: String? = null): SavedRecipe {
        val now = System.currentTimeMillis()
        val finalName = (name ?: recipe.recipeName).ifBlank { "Untitled" }
        val id = recipe.recipeId.ifBlank { "recipe_${UUID.randomUUID()}" }

        val stored = recipe.copy(
            recipeId = id,
            recipeName = finalName
        )

        val arr = readArray()
        var index = -1
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optString("id", "") == id) {
                index = i
                break
            }
        }

        val entry = JSONObject().apply {
            put("id", id)
            put("name", finalName)
            put("recipeJson", stored.toJsonString())
            put("createdAt", if (index >= 0) arr.optJSONObject(index)?.optLong("createdAt", now) ?: now else now)
            put("updatedAt", now)
        }

        if (index >= 0) {
            arr.put(index, entry)
        } else {
            arr.put(entry)
        }
        writeArray(arr)

        return SavedRecipe(id, finalName, stored, now, now)
    }

    fun rename(id: String, newName: String): Boolean {
        val arr = readArray()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optString("id", "") == id) {
                val finalName = newName.ifBlank { "Untitled" }
                // P1-C (R7-F05): Sync internal recipe name with external display name
                val recipeJson = o.optString("recipeJson", null)
                val storedRecipe = recipeJson?.let { FilmRecipe.fromJsonString(it) }
                    ?.copy(recipeName = finalName)
                o.put("name", finalName)
                o.put("recipeJson", storedRecipe?.toJsonString() ?: o.optString("recipeJson"))
                o.put("updatedAt", System.currentTimeMillis())
                writeArray(arr)
                return true
            }
        }
        return false
    }

    fun duplicate(id: String, newName: String? = null): SavedRecipe? {
        val arr = readArray()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optString("id", "") == id) {
                val recipeJson = o.optString("recipeJson", null) ?: return null
                val base = try {
                    FilmRecipe.fromJsonString(recipeJson)
                } catch (_: Throwable) {
                    return null
                }
                val newId = "recipe_${UUID.randomUUID()}"
                val copy = base.copy(
                    recipeId = newId,
                    recipeName = newName ?: "${base.recipeName} Copy"
                )
                return save(copy, copy.recipeName)
            }
        }
        return null
    }

    fun delete(id: String): Boolean {
        val arr = readArray()
        var removed = false
        val out = JSONArray()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optString("id", "") == id) {
                removed = true
            } else {
                out.put(o)
            }
        }
        if (removed) writeArray(out)
        return removed
    }

    fun load(id: String): FilmRecipe? {
        return list().firstOrNull { it.id == id }?.recipe
    }

    companion object {
        private const val PREFS_NAME = "spektrashoot_recipes"
        private const val KEY_RECIPES = "saved_recipes_v2"
    }
}
