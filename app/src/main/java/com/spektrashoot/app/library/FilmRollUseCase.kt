package com.spektrashoot.app.library

import android.content.Context
import android.os.Environment
import android.util.Log
import com.spektrashoot.app.model.FilmRecipe
import com.spektrashoot.app.model.FilmStockCatalogue
import com.spektrashoot.app.model.PhotoResult
import java.io.File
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
 * 2. **容量強制執行在資料層。** [FilmRollRepository.reserveNextFrame] 在
 *    DB 層讀取最大 frameNumber + 1，確保不重複編號；UseCase 負責
 *    「預約 → 寫入 Photo+Frame → 更新卷計數」的原子流程。
 *
 * 3. **要能自動建立卷。** 使用者第一次拍攝時還沒有任何卷，
 *    不該被迫先去建卷。這裡負責「若無 active roll 就自動開一卷」。
 *
 * 4. **拍攝與顯影分離。** Film Roll 模式下，拍攝只寫原始檔與 Frame 中繼資料，
 *    不執行 SPECTRAL 顯影。顯影是獨立的 Batch Development 流程。
 *
 * 5. **要把 [PhotoResult] 轉成 [PhotoEntity]。** ViewModel 不該知道
 *    `sourceKey` 怎麼拆、`processedFile` 可能不存在要回退到 `originalFile`。
 *
 * 這個類別**不**操作渲染。它只讀 [PhotoResult] 已經算好的結果。
 */
sealed interface CaptureWithoutDevelopmentResult {
    data class Committed(val frameNumber: Int) : CaptureWithoutDevelopmentResult
    data class Failed(val reason: String, val recoverableFile: File?) : CaptureWithoutDevelopmentResult
}

class FilmRollUseCase(
    context: Context,
    private val repository: FilmRollRepository
) {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val TAG = "FilmRollUseCase"

    private val durableAssetStore = DurableAssetStore(
        cacheRoot = appContext.cacheDir,
        externalPicturesRoot = appContext.getExternalFilesDir(Environment.DIRECTORY_PICTURES),
        appFilesRoot = appContext.filesDir
    )

    /** 一卷理論上的最大格數（用於「卷滿」提示）。 */
    fun maxFramesFor(filmFormat: String): Int = when (filmFormat.lowercase()) {
        "half-frame", "half_frame" -> 72   // 半格一卷拍兩倍
        "medium-format", "645" -> 16
        "6x6" -> 12
        "6x7" -> 10
        "6x9" -> 8
        else -> 36                          // 35mm 標準
    }

    /**
     * 取得或建立目前可用的卷。
     *
     * 若已有 active roll（NEW/LOADED/EXPOSING）就直接用；否則以目前的底片與配方開一卷新的。
     * 名稱用日期，使用者之後可改名——這比強迫取名好，
     * 因為拍攝當下使用者只想要快門。
     *
     * 新卷初始狀態為 [FilmRollStatus.NEW]。
     */
    suspend fun ensureActiveRoll(recipe: FilmRecipe): FilmRollEntity {
        val active = repository.getActiveRolls()
        val current = active.firstOrNull()
        if (current != null) return current

        val rollId = "roll_${System.currentTimeMillis()}"
        val formatLabel = FilmRollPresetCatalogue.labelForFormatMm(recipe.filmFormatMm)
        val now = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
            .format(java.util.Date())
        // FilmRecipe 本身沒有 ISO 欄位——ISO 屬於底片本身，由 FilmStock 提供。
        val boxIso = FilmStockCatalogue.byId(recipe.filmProfileId)?.boxIso ?: 400
        val preset = FilmRollPresetCatalogue.defaultFor(formatLabel)
        repository.createRoll(
            rollId = rollId,
            rollName = "$now ${recipe.filmProfileId}",
            filmStock = recipe.filmProfileId,
            iso = boxIso,
            filmFormat = formatLabel,
            recipeId = recipe.recipeId,
            capacity = preset.defaultCapacity,
            presetId = preset.id
        )
        Log.i(TAG, "自動建立底片卷 $rollId (${recipe.filmProfileId}, $formatLabel, capacity=${preset.defaultCapacity})")
        return repository.getRoll(rollId)
            ?: error("建立底片卷後無法讀回 $rollId")
    }

    /**
     * 把一次拍攝或匯入的結果存進底片卷。
     *
     * 這是「拍攝與顯影分離」後的寫入路徑：
     * - 檢查卷容量（剩餘格數 > 0）
     *   原子預約下一個 frameNumber
     *   寫入 PhotoEntity + RollFrameEntity（Room Transaction 由 Repository 保證）
     *   更新卷的 exposedCount / remainingCount / status
     *
     * @return 實際寫入的 Frame 編號；若卷已滿或失敗回 null（呼叫端不應因此中斷拍攝流程）
     */
    suspend fun recordPhoto(photo: PhotoResult): Int? {
        val recipe = photo.recipe ?: return null
        return try {
            val roll = ensureActiveRoll(recipe)

            // 容量檢查：若卷已滿或狀態不可拍攝，拒絕寫入
            val can = repository.canExpose(roll.rollId)
            if (!can.first) {
                Log.w(TAG, "底片卷 ${roll.rollId} 已滿或不可拍攝（剩餘 ${can.second}）")
                return null
            }

            // 原子預約下一個格號
            val reservation = repository.reserveNextFrame(roll.rollId) ?: return null
            val nextFrame = reservation.first
            val remainingAfter = reservation.second

            // 成片優先；沒有成片（渲染失敗）就用原圖，至少不丟失使用者的拍攝。
            // M4-A：先持久化再記進 DB；同一檔案（渲染失敗時 original==processed）
            // 只複製一次，兩個 URI 指向同一個永久檔。
            val rawProcessed = photo.processedFile ?: photo.originalFile
            val rawOriginal = photo.originalFile ?: photo.processedFile
            val original = when (val stored = durableAssetStore.persist(rawOriginal, "orig")) {
                is DurableAssetStore.Result.Stored -> stored.file
                is DurableAssetStore.Result.Failed -> {
                    Log.e(TAG, stored.reason)
                    return null
                }
            }
            val processed = if (rawProcessed == null ||
                (rawOriginal != null && rawProcessed.absolutePath == rawOriginal.absolutePath)
            ) {
                if (rawProcessed == null) null else original
            } else {
                when (val stored = durableAssetStore.persist(rawProcessed, "proc")) {
                    is DurableAssetStore.Result.Stored -> stored.file
                    is DurableAssetStore.Result.Failed -> {
                        // 原圖已安全保存；沖印副本失敗時仍保留可沖印的原圖格。
                        Log.w(TAG, "成片持久化失敗，保留原圖並以 raw-only 入卷：${stored.reason}")
                        null
                    }
                }
            }

            repository.addPhotoToRoll(
                rollId = roll.rollId,
                photoId = photo.id,
                frameNumber = nextFrame,
                originalAssetUri = original.absolutePath,
                processedAssetUri = processed?.absolutePath,
                recipeSnapshot = recipe,
                captureTimestamp = photo.timestampMs,
                renderStatus = if (photo.processedFile != null && processed != null) "rendered" else "raw_only",
                width = 0,
                height = 0,
                mimeType = "image/jpeg",
                fileSize = processed?.length() ?: original.length(),
                cameraId = roll.cameraId,
                lensId = roll.lensId
            )

            // 第一格自動當封面
            if (roll.coverImageUri.isNullOrBlank()) {
                processed?.absolutePath?.let {
                    repository.updateRollCover(roll.rollId, it, nextFrame)
                }
            }

            // 若剩餘格數歸零，自動標記為 FULL（卷滿）
            val updatedRoll = repository.getRoll(roll.rollId)
            if (updatedRoll != null && updatedRoll.remainingCount <= 0) {
                repository.finishRoll(roll.rollId, early = false)
                Log.i(TAG, "底片卷 ${roll.rollId} 已滿（${updatedRoll.capacity}/${updatedRoll.capacity}），自動標記 FULL")
            }

            Log.i(TAG, "已加入第 $nextFrame 格到 ${roll.rollId}（剩餘 $remainingAfter）")
            nextFrame
        } catch (e: Throwable) {
            // 底片卷寫入失敗不應讓使用者失去剛拍的照片。
            Log.e(TAG, "加入底片卷失敗: ${e.message}", e)
            null
        }
    }

    /**
     * Film Roll Capture Mode 專用：不執行 SPECTRAL 顯影，只寫原始檔與 Frame 中繼資料。
     *
     * 流程：
     *   Camera Capture → Persist Original → Commit Frame Metadata → Advance Counter → Return to Camera
     *
     * @param originalFile 相機輸出的原始 JPEG/DNG 檔（可位於 cacheDir；
     *                     本函式會先搬移到永久儲存位置再寫入 DB）
     * @param recipe 當前配方（用於 Recipe Snapshot）
     * @param cameraId 實際使用的相機 ID（可選）
     * @param lensId 實際使用的鏡頭 ID（可選）
     * @return 實際寫入的 Frame 編號；失敗回 null
     */
    suspend fun captureWithoutDevelopment(
        originalFile: File,
        recipe: FilmRecipe,
        cameraId: String? = null,
        lensId: String? = null,
        captureTimestampMs: Long = System.currentTimeMillis(),
        rollId: String? = null
    ): CaptureWithoutDevelopmentResult {
        // 即使卷滿或後續 Room 寫入失敗，也先留下可恢復的原圖。
        val persistedOriginal = when (val stored = durableAssetStore.persist(originalFile, "orig")) {
            is DurableAssetStore.Result.Stored -> stored.file
            is DurableAssetStore.Result.Failed -> {
                Log.e(TAG, stored.reason)
                return CaptureWithoutDevelopmentResult.Failed(stored.reason, stored.source)
            }
        }

        return try {
            val roll = if (rollId.isNullOrBlank()) {
                ensureActiveRoll(recipe)
            } else {
                repository.getRoll(rollId)
                    ?: return CaptureWithoutDevelopmentResult.Failed(
                        "原圖已安全保存，但指定的底片卷已不存在；請選擇其他卷。",
                        persistedOriginal
                    )
            }
            val can = repository.canExpose(roll.rollId)
            if (!can.first) {
                val reason = "原圖已安全保存，但此底片卷已滿或不可拍攝；請收卷或換卷後再拍。"
                Log.w(TAG, "底片卷 ${roll.rollId} 不可拍攝（剩餘 ${can.second}）")
                return CaptureWithoutDevelopmentResult.Failed(reason, persistedOriginal)
            }

            val reservation = repository.reserveNextFrame(roll.rollId)
                ?: return CaptureWithoutDevelopmentResult.Failed(
                    "原圖已安全保存，但無法預約底片格；請重試或選擇其他底片卷。",
                    persistedOriginal
                )
            val nextFrame = reservation.first

            repository.addPhotoToRoll(
                rollId = roll.rollId,
                photoId = "capture_${java.util.UUID.randomUUID()}",
                frameNumber = nextFrame,
                originalAssetUri = persistedOriginal.absolutePath,
                processedAssetUri = null,
                recipeSnapshot = recipe,
                captureTimestamp = captureTimestampMs,
                renderStatus = "raw_only",
                width = 0,
                height = 0,
                mimeType = if (persistedOriginal.name.lowercase().endsWith(".dng")) "image/dng" else "image/jpeg",
                fileSize = persistedOriginal.length(),
                cameraId = cameraId ?: roll.cameraId,
                lensId = lensId ?: roll.lensId,
                iso = recipe.iso,
                shutterSpeed = recipe.shutterSpeed
            )

            if (roll.coverImageUri.isNullOrBlank()) {
                repository.updateRollCover(roll.rollId, persistedOriginal.absolutePath, nextFrame)
            }

            val updatedRoll = repository.getRoll(roll.rollId)
            if (updatedRoll != null && updatedRoll.remainingCount <= 0) {
                repository.finishRoll(roll.rollId, early = false)
                Log.i(TAG, "底片卷 ${roll.rollId} 已滿，自動標記 FULL")
            }

            Log.i(TAG, "Film Roll Capture: 第 $nextFrame 格寫入已持久保存的原始檔 ${persistedOriginal.name}（未顯影）")
            CaptureWithoutDevelopmentResult.Committed(nextFrame)
        } catch (e: Throwable) {
            Log.e(TAG, "Film Roll Capture 寫入失敗: ${e.message}", e)
            CaptureWithoutDevelopmentResult.Failed(
                "原圖已安全保存，但底片格寫入失敗；可保留此原圖並重試。",
                persistedOriginal
            )
        }
    }

    /** 載入卷（NEW → LOADED），標記相機與鏡頭。 */
    fun loadRoll(
        rollId: String,
        cameraId: String? = null,
        lensId: String? = null,
        onDone: (Boolean) -> Unit
    ) {
        scope.launch {
            val ok = try {
                repository.loadRoll(rollId, cameraId, lensId)
                true
            } catch (e: Throwable) {
                Log.e(TAG, "載入底片卷失敗: ${e.message}", e)
                false
            }
            withContext(Dispatchers.Main) { onDone(ok) }
        }
    }

    /** 開始曝光（LOADED → EXPOSING）。 */
    fun startExposing(rollId: String, onDone: (Boolean) -> Unit) {
        scope.launch {
            val ok = try {
                repository.startExposing(rollId)
                true
            } catch (e: Throwable) {
                Log.e(TAG, "開始曝光失敗: ${e.message}", e)
                false
            }
            withContext(Dispatchers.Main) { onDone(ok) }
        }
    }

    /** 收卷（EXPOSING → FULL / FINISHED_EARLY → AWAITING_DEVELOPMENT）。 */
    fun finishRoll(rollId: String, early: Boolean = false, onDone: (Boolean) -> Unit) {
        scope.launch {
            val ok = try {
                repository.finishRoll(rollId, early)
                true
            } catch (e: Throwable) {
                Log.e(TAG, "收卷失敗: ${e.message}", e)
                false
            }
            withContext(Dispatchers.Main) { onDone(ok) }
        }
    }

    /** 開始批次顯影（AWAITING_DEVELOPMENT → DEVELOPING）。 */
    fun startDevelopment(rollId: String, recipeId: String, onDone: (Boolean) -> Unit) {
        scope.launch {
            val ok = try {
                repository.startDevelopment(rollId, recipeId)
                true
            } catch (e: Throwable) {
                Log.e(TAG, "開始顯影失敗: ${e.message}", e)
                false
            }
            withContext(Dispatchers.Main) { onDone(ok) }
        }
    }

    /** 封存卷（DEVELOPED → ARCHIVED）。 */
    fun archiveRoll(rollId: String, onDone: (Boolean) -> Unit) {
        scope.launch {
            val ok = try {
                repository.archiveRoll(rollId)
                true
            } catch (e: Throwable) {
                Log.e(TAG, "封存底片卷失敗: ${e.message}", e)
                false
            }
            withContext(Dispatchers.Main) { onDone(ok) }
        }
    }

    /** 建立新卷（UI 明確要求）。 */
    fun createRoll(
        name: String,
        filmStock: String,
        iso: Int,
        filmFormat: String,
        recipeId: String?,
        capacity: Int = 36,
        presetId: String? = null,
        cameraId: String? = null,
        lensId: String? = null,
        onDone: (String?) -> Unit
    ) {
        scope.launch {
            val rollId = "roll_${System.currentTimeMillis()}"
            val err = try {
                repository.createRoll(rollId, name, filmStock, iso, filmFormat, recipeId, capacity = capacity, presetId = presetId, cameraId = cameraId, lensId = lensId)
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

    fun loadExposableRolls(onResult: (List<FilmRollEntity>) -> Unit) {
        scope.launch {
            val rolls = try {
                repository.getExposableRolls()
            } catch (e: Throwable) {
                Log.e(TAG, "讀取可拍底片卷失敗: ${e.message}", e)
                emptyList()
            }
            withContext(Dispatchers.Main) { onResult(rolls) }
        }
    }

    fun loadRollDetail(rollId: String, onResult: (FilmRollEntity?, List<com.spektrashoot.app.library.PhotoEntity>) -> Unit) {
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
    fun formatLabelFor(filmFormatMm: Float): String = FilmRollPresetCatalogue.labelForFormatMm(filmFormatMm)

    /** 釋放 scope；由容器（ViewModel/Application）在結束時呼叫。 */
    fun close() {
        scope.cancel()
        repository.close()
    }
}
