package com.spektrashoot.app.library

import android.content.Context
import android.util.Log
import com.spektrashoot.app.model.FilmRecipe
import com.spektrashoot.app.model.FilmStockCatalogue
import com.spektrashoot.app.model.PhotoResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * R8.1 — Film Roll 的使用案例層。
 *
 * 為什麼要有這一層，而不是讓 ViewModel 直接呼叫 [FilmRollRepository]：
 *
 * 1. **Frame 編號是業務規則。** 「下一格是第幾格」、「拍到第 36 格算滿卷」
 *    這些判斷需要讀取當前卷狀態。散落在 ViewModel 裡會出現
 *    「拍攝流程用一種算法、Roll 詳情頁用另一種」的不一致。
 *
 * 2. **要能自動建立卷。** 使用者第一次拍攝時還沒有任何卷，
 *    不該被迫先去建卷。這裡負責「若無 active roll 就自動開一卷」。
 *
 * 3. **要把 [PhotoResult] 轉成 [PhotoEntity]。** ViewModel 不該知道
 *    `sourceKey` 怎麼拆、`processedFile` 可能不存在要回退到 `originalFile`。
 *
 * 這個類別**不**操作渲染。它只讀 [PhotoResult] 已經算好的結果。
 */
class FilmRollUseCase(
    context: Context,
    private val repository: FilmRollRepository
) {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** 一卷理論上的最大格數（用於「卷滿」提示）。 */
    fun maxFramesFor(filmFormat: String): Int = when (filmFormat.lowercase()) {
        "half-frame", "half_frame" -> 72   // 半格一卷拍兩倍
        "medium-format", "645" -> 16
        "6x6" -> 12
        "6x7" -> 10
        else -> 36                          // 35mm 標準
    }

    /**
     * 取得或建立目前可用的卷。
     *
     * 若已有 active roll 就直接用；否則以目前的底片與配方開一卷新的。
     * 名稱用日期，使用者之後可改名——這比強迫取名好，
     * 因為拍攝當下使用者只想要快門。
     */
    suspend fun ensureActiveRoll(recipe: FilmRecipe): FilmRollEntity {
        val active = repository.getActiveRolls()
        val current = active.firstOrNull()
        if (current != null) return current

        val rollId = "roll_${System.currentTimeMillis()}"
        val formatLabel = formatLabelFor(recipe.filmFormatMm)
        val now = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
            .format(java.util.Date())
        // FilmRecipe 本身沒有 ISO 欄位——ISO 屬於底片本身，由 FilmStock 提供。
        val boxIso = FilmStockCatalogue.byId(recipe.filmProfileId)?.boxIso ?: 400
        repository.createRoll(
            rollId = rollId,
            rollName = "$now ${recipe.filmProfileId}",
            filmStock = recipe.filmProfileId,
            iso = boxIso,
            filmFormat = formatLabel,
            recipeId = recipe.recipeId
        )
        Log.i(TAG, "自動建立底片卷 $rollId (${recipe.filmProfileId}, $formatLabel)")
        return repository.getRoll(rollId)
            ?: error("建立底片卷後無法讀回 $rollId")
    }

    /**
     * 把一次拍攝或匯入的結果存進底片卷。
     *
     * @return 實際寫入的 Frame 編號；失敗回 null（呼叫端不應因此中斷拍攝流程）
     */
    suspend fun recordPhoto(photo: PhotoResult): Int? {
        val recipe = photo.recipe ?: return null
        return try {
            val roll = ensureActiveRoll(recipe)
            val nextFrame = repository.getFramesByRoll(roll.rollId)
                .maxOfOrNull { it.frameNumber }
                ?.plus(1)
                ?: 1

            // 成片優先；沒有成片（渲染失敗）就用原圖，至少不丟失使用者的拍攝。
            val processed = photo.processedFile ?: photo.originalFile
            val original = photo.originalFile ?: photo.processedFile

            repository.addPhotoToRoll(
                rollId = roll.rollId,
                photoId = photo.id,
                frameNumber = nextFrame,
                originalAssetUri = original?.absolutePath,
                processedAssetUri = processed?.absolutePath,
                recipeSnapshot = recipe,
                captureTimestamp = photo.timestampMs,
                renderStatus = if (photo.processedFile != null) "rendered" else "raw_only",
                width = 0,
                height = 0,
                mimeType = "image/jpeg",
                fileSize = processed?.length() ?: 0L
            )

            // 第一格自動當封面
            if (roll.coverImageUri.isNullOrBlank()) {
                processed?.absolutePath?.let {
                    repository.updateRollCover(roll.rollId, it, nextFrame)
                }
            }
            Log.i(TAG, "已加入第 $nextFrame 格到 ${roll.rollId}")
            nextFrame
        } catch (e: Throwable) {
            // 底片卷寫入失敗不應讓使用者失去剛拍的照片。
            Log.e(TAG, "加入底片卷失敗: ${e.message}", e)
            null
        }
    }

    /** 建立新卷（UI 明確要求）。 */
    fun createRoll(
        name: String,
        filmStock: String,
        iso: Int,
        filmFormat: String,
        recipeId: String?,
        onDone: (String?) -> Unit
    ) {
        scope.launch {
            val rollId = "roll_${System.currentTimeMillis()}"
            val err = try {
                repository.createRoll(rollId, name, filmStock, iso, filmFormat, recipeId)
                null
            } catch (e: Throwable) {
                Log.e(TAG, "建立底片卷失敗: ${e.message}", e)
                e.message ?: "建立失敗"
            }
            withContext(Dispatchers.Main) { onDone(if (err == null) rollId else null) }
        }
    }

    fun renameRoll(rollId: String, newName: String, onDone: (Boolean) -> Unit) {
        val trimmed = newName.trim()
        if (trimmed.isEmpty()) {
            onDone(false)
            return
        }
        scope.launch {
            val ok = try {
                repository.renameRoll(rollId, trimmed); true
            } catch (e: Throwable) {
                Log.e(TAG, "改名失敗: ${e.message}", e); false
            }
            withContext(Dispatchers.Main) { onDone(ok) }
        }
    }

    fun loadRolls(onResult: (List<FilmRollEntity>) -> Unit) {
        scope.launch {
            val rolls = try {
                repository.getAllRolls()
            } catch (e: Throwable) {
                Log.e(TAG, "讀取底片卷失敗: ${e.message}", e)
                emptyList()
            }
            withContext(Dispatchers.Main) { onResult(rolls) }
        }
    }

    fun loadRollDetail(rollId: String, onResult: (FilmRollEntity?, List<PhotoEntity>) -> Unit) {
        scope.launch {
            val roll = try { repository.getRoll(rollId) } catch (e: Throwable) {
                Log.e(TAG, "讀取卷 $rollId 失敗: ${e.message}", e); null
            }
            val photos = try { repository.getPhotosByRoll(rollId) } catch (e: Throwable) {
                Log.e(TAG, "讀取卷 $rollId 照片失敗: ${e.message}", e); emptyList()
            }
            withContext(Dispatchers.Main) { onResult(roll, photos) }
        }
    }

    /**
     * 把 `filmFormatMm` 映射成可讀的片幅名稱。
     * 這裡刻意只做標籤，不做實際裁切——裁切屬於
     * [com.spektrashoot.app.finish.OutputComposition]（ADR-001）。
     */
    fun formatLabelFor(filmFormatMm: Float): String = when {
        filmFormatMm in 0.1f..20f -> "half-frame"
        filmFormatMm in 20.1f..40f -> "35mm"
        filmFormatMm in 40.1f..60f -> "6x6"
        filmFormatMm in 60.1f..65f -> "645"
        filmFormatMm > 65f -> "6x7"
        else -> "35mm"
    }

    fun close() {
        scope.cancel()
        repository.close()
    }

    private companion object {
        const val TAG = "FilmRollUseCase"
    }
}
