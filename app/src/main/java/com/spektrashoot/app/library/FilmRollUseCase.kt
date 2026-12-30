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
 * 2. **容量與格號由單一交易決定（R9.5-C1 / F-01）。** 拍攝提交走
 *    [FilmRollRepository.addPhotoToRoll] → [AtomicFrameCommitter]，在
 *    `RoomDatabase.withTransaction` 內由實際 roll_frames 列數算出格號、
 *    ABORT 寫入、重算 exposedCount，取代舊版交易外的 read-modify-write。
 *    UseCase 只負責持久原檔與讀取交易結果（Committed / Rejected）。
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
class FilmRollUseCase(
    context: Context,
    private val repository: FilmRollRepository
) {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val TAG = "FilmRollUseCase"

    /**
     * R9.1 / P0-02：把落在 cacheDir 的拍攝檔複製到 app 專屬外部 Pictures 永久目錄。
     *
     * CameraManager.takePhoto() 寫入 cacheDir/camera_captures，
     * importPhotoFromGallery() 寫入 cacheDir/imported。過去這兩個路徑直接
     * 記進 Room，系統清 cache 後整卷原始檔消失（Batch Development 與
     * Contact Sheet 一併失效）。
     *
     * **舊實作的致命缺陷**：外部目錄不可用 / 複製失敗 / 長度不符 / catch 時
     * 一律「回傳來源」，呼叫端無從區分「永久檔」與「會被清掉的 cache 檔」，
     * 於是把 cache 路徑當永久成功寫入 Room。R9.1 改為統一呼叫
     * [DurableAssetStore.save]，結果顯式化為 [DurableSaveResult]：
     * 只有 Success 且通過 [DurableAssetStore.canCommit] 才允許 Frame Commit。
     *
     * 失敗時保留來源（recentPhotoFile / resultPhoto 仍可參考、可重試），
     * **絕不刪除來源**，並由呼叫端顯示明確錯誤，不再謊報「原始照片已保存」。
     */
    private fun persistAsset(
        source: File?,
        role: String,
        stamp: Long = System.currentTimeMillis()
    ): DurableSaveResult =
        DurableAssetStore.save(
            source = source,
            cacheRoot = appContext.cacheDir,
            externalPicturesRoot = appContext.getExternalFilesDir(Environment.DIRECTORY_PICTURES),
            role = role,
            stamp = stamp,
            appFilesRoot = appContext.filesDir
        )

    /** R5/B01：伴生 JPEG 的持久化結果；expected=false 時 file=null, failureReason=null。 */
    private data class CompanionPersist(val file: File?, val failureReason: String?)

    /**
     * R5/B01：把同一個 captureId 的原生 JPEG 伴生檔持久化（role="comp"）。
     *
     * 新命名由已持久原檔的檔名推導（<orig-stem>_comp.jpg），所以「同 stamp
     * 不同 captureId」的兩張照片不會因為 stamp 相同而互相配錯；舊版
     * frame_<stamp>_comp.jpg 只在沒有 owner 可推導時保留作為 fallback。
     * 失敗回明確理由，保留 RAW、不把 cache 路徑寫進 DB、也不假造第二檔。
     */
    private fun persistCompanionDetailed(
        companionJpeg: File?,
        stamp: Long,
        ownerDurable: File? = null
    ): CompanionPersist {
        if (companionJpeg == null) return CompanionPersist(null, null) // RAW_ONLY/JPEG_ONLY：沒有預期第二檔
        if (!companionJpeg.exists() || !companionJpeg.isFile || companionJpeg.length() <= 0L) {
            return CompanionPersist(null, "COMPANION_SOURCE_MISSING_OR_EMPTY")
        }
        val preferred = ownerDurable?.nameWithoutExtension?.let { "$it" + "_comp." + companionJpeg.extension.ifEmpty { "jpg" } }
        val result = DurableAssetStore.save(
            source = companionJpeg,
            cacheRoot = appContext.cacheDir,
            externalPicturesRoot = appContext.getExternalFilesDir(Environment.DIRECTORY_PICTURES),
            role = "comp",
            stamp = stamp,
            appFilesRoot = appContext.filesDir,
            preferredNameOverride = preferred
        )
        return if (DurableAssetStore.canCommit(result, appContext.cacheDir)) {
            CompanionPersist((result as DurableSaveResult.Success).file, null)
        } else {
            val why = (result as? DurableSaveResult.Failure)?.reason ?: "DURABLE_ASSET_VERIFY_FAILED"
            Log.w(TAG, "JPEG 伴生檔持久化失敗：$why")
            CompanionPersist(null, "COMPANION_DURABLE_SAVE_FAILED: $why")
        }
    }

    private fun persistCompanion(companionJpeg: File?, stamp: Long, ownerDurable: File? = null): File? =
        persistCompanionDetailed(companionJpeg, stamp, ownerDurable).file

    private fun refOf(id: String, role: String, file: File): DurableAssetRef =
        DurableAssetRef(
            id = id,
            role = role,
            path = file.absolutePath,
            sizeBytes = file.length(),
            sha256 = try { DurableAssetStore.sha256Hex(file) } catch (_: Throwable) { "" }
        )

    private fun pendingDir(): File {
        val root = appContext.getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: appContext.filesDir
        return File(root, PendingCapturePolicy.PENDING_SUBDIR).apply { mkdirs() }
    }

    /**
     * R5/B01：第一道閘門前的 precommit journal（no-clobber 原子發布）。
     * 記錄本次 captureId 的原 RAW 與可選 JPEG 伴生檔（path/size/SHA256/role）
     * 及任何明確 partial 原因，作為 process death / cancel / exception 的
     * 可恢復紀錄。DB 成功後只清這份本次 journal，不刪任何檔案。
     */
    private fun writePrecommitJournal(
        photoId: String,
        rollId: String?,
        recipeSnapshotJson: String,
        recipeSignature: String,
        capturedAtMs: Long,
        original: File,
        companion: File?,
        partialReason: String?
    ): File? {
        val journal = File(pendingDir(), PendingCapturePolicy.precommitJournalName(original))
        val content = CapturePersistencePolicy.metadata(
            context = CapturePersistencePolicy.Context(
                photoId = photoId,
                rollId = rollId,
                recipeSnapshotJson = recipeSnapshotJson,
                recipeSignature = recipeSignature,
                capturedAtMs = capturedAtMs
            ),
            originalPath = original.absolutePath,
            sizeBytes = original.length(),
            reason = "PRECOMMIT_DURABLE_BEFORE_ROOM_COMMIT",
            recoveryStatus = "PRECOMMIT",
            originalSha256 = try { DurableAssetStore.sha256Hex(original) } catch (_: Throwable) { null },
            companionId = photoId,
            companionPath = companion?.absolutePath,
            companionSizeBytes = companion?.length(),
            companionSha256 = companion?.let { try { DurableAssetStore.sha256Hex(it) } catch (_: Throwable) { null } },
            partialReason = partialReason,
            phase = "PRECOMMIT"
        )
        val published = PendingCapturePolicy.writeMetadataSafely(journal, content)
        if (published == null) Log.w(TAG, "precommit journal 發布失敗（不刪任何檔）：${journal.name}")
        return published
    }

    /** 只刪本嘗試自己發布的 journal，且驗 photoId + originalPath 後才刪。 */
    private suspend fun clearOwnJournal(journal: File?, photoId: String, originalPath: String) {
        kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
            if (PendingCapturePolicy.deleteOwnJournal(journal, photoId, originalPath)) {
                Log.i(TAG, "DB 成功後已清除本次 precommit metadata（不刪檔）：${journal?.name}")
            }
        }
    }

    /** R5/B01：單張持久化結果；partialReason 表示預期雙檔但只有一個 durable。 */
    data class SingleSaveOutcome(
        val photo: PhotoEntity?,
        val failureReason: String?,
        val partialReason: String? = null,
        val original: DurableAssetRef? = null,
        val companion: DurableAssetRef? = null,
        val pendingResult: PendingCapturePolicy.PendingSaveResult? = null
    ) {
        val isSuccess: Boolean get() = photo != null && failureReason == null
        val hasPartialFailure: Boolean get() = partialReason != null
    }

    /**
     * R5/B01 — 單張持久化（與 roll 同一資料契約）：
     *  1. 先持久原 RAW，再持久可選原生 JPEG 伴生檔（重用已 durable 檔、no-clobber），
     *     兩者都在任何閘門之前；
     *  2. 寫 precommit journal（photoId + 兩檔 path/size/SHA256/role + partialReason）；
     *  3. insertSingle；成功 → 只清本次 journal，不刪檔；
     *  4. 拒絕 / cancel / exception / process death → 保留兩檔；
     *  5. commit race 用 NonCancellable readback：成功或 unknown 都不刪任何檔。
     */
    suspend fun saveSingleWithOutcome(
        source: File,
        id: String,
        recipe: String,
        at: Long,
        camera: String?,
        companionFile: File? = null,
        captureContext: CaptureContextPolicy.Context? = null
    ): SingleSaveOutcome = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val saved = persistAsset(source, "orig", stamp = at)
        if (!DurableAssetStore.canCommit(saved, appContext.cacheDir)) {
            val why = (saved as? DurableSaveResult.Failure)?.reason ?: "DURABLE_ASSET_VERIFY_FAILED"
            return@withContext SingleSaveOutcome(null, why)
        }
        val file = (saved as DurableSaveResult.Success).file
        val origRef = refOf(id, "orig", file)

        // 伴生檔：在任何閘門/插入之前持久化，且綁定 owner 原檔名稱。
        val compDetail = persistCompanionDetailed(companionFile, at, file)
        val companion = compDetail.file
        val partial = if (companionFile != null && companion == null) {
            compDetail.failureReason ?: "COMPANION_NOT_DURABLE"
        } else null
        val compRef = companion?.let { refOf(id, "comp", it) }

        val pendingCtx: CaptureContextPolicy.Context = captureContext
            ?: CaptureContextPolicy.freeze(
                mode = CaptureContextPolicy.Mode.SINGLE_SHOT,
                rollId = null,
                photoId = id,
                recipeSignature = "",
                cameraId = camera,
                lensId = null,
                capturedAtMs = at,
                recipeSnapshotJson = recipe
            )
        val journal = writePrecommitJournal(
            photoId = id, rollId = pendingCtx.rollId, recipeSnapshotJson = pendingCtx.recipeSnapshotJson,
            recipeSignature = pendingCtx.recipeSignature, capturedAtMs = at,
            original = file, companion = companion, partialReason = partial
        )

        val photo = PhotoEntity(id, null, 0, file.absolutePath, null, recipe, at,
            renderStatus = "raw_only", fileSize = file.length(), sha256 = origRef.sha256,
            cameraId = camera, mimeType = if (file.extension.equals("dng", true)) "image/dng" else "image/jpeg",
            companionJpegAssetUri = companion?.absolutePath)

        try {
            repository.insertSingle(photo)
            clearOwnJournal(journal, id, file.absolutePath)
            SingleSaveOutcome(photo, null, partial, origRef, compRef)
        } catch (e: kotlinx.coroutines.CancellationException) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                val readback = runCatching { repository.getPhotoById(id) }
                val existing = readback.getOrNull()
                if (existing != null) {
                    // commit 已成功：清本次 journal、保留兩檔。
                    clearOwnJournal(journal, id, file.absolutePath)
                } else {
                    // 尚未成功或 unknown：保留兩檔 + journal，並建立 pending metadata。
                    persistPendingCapture(
                        originalFile = source, captureContext = pendingCtx,
                        reason = "SINGLE_INSERT_CANCELLED",
                        alreadyDurable = file,
                        companionSource = companionFile,
                        companionAlreadyDurable = companion,
                        partialReason = partial
                    )
                }
            }
            throw e
        } catch (e: Throwable) {
            val readback = kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                runCatching { repository.getPhotoById(id) }
            }
            val existing = readback.getOrNull()
            if (existing != null) {
                // commit race：DB 已有此 photoId → 成功，清本次 journal，不刪檔。
                clearOwnJournal(journal, id, file.absolutePath)
                SingleSaveOutcome(existing, null, partial, origRef, compRef)
            } else {
                // 失敗或 readback unknown：兩檔 + journal 一律保留。
                val pending = kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                    runCatching {
                        persistPendingCapture(
                            originalFile = source, captureContext = pendingCtx,
                            reason = "SINGLE_INSERT_FAILED: ${e.message}",
                            alreadyDurable = file,
                            companionSource = companionFile,
                            companionAlreadyDurable = companion,
                            partialReason = partial
                        )
                    }.getOrNull()
                }
                SingleSaveOutcome(null, "SINGLE_INSERT_FAILED: ${e.message}", partial, origRef, compRef, pending)
            }
        }
    }

    /** 持久化失敗的明確原因（供 ViewModel 顯示，不再以 null 混充成功）。 */
    suspend fun saveSingle(source: File, id: String, recipe: String, at: Long,
                           camera: String?, companionFile: File? = null): PhotoEntity {
        val outcome = saveSingleWithOutcome(source, id, recipe, at, camera, companionFile)
        return outcome.photo ?: error(outcome.failureReason ?: "SINGLE_INSERT_FAILED")
    }

    data class CaptureOutcome(
        val frameNumber: Int?,
        val failureReason: String?,
        val pendingResult: PendingCapturePolicy.PendingSaveResult? = null,
        /** R5/B01：預期雙檔但只有一個 durable 時的明確原因；null = 無 partial。 */
        val partialReason: String? = null,
        val original: DurableAssetRef? = null,
        val companion: DurableAssetRef? = null
    ) {
        val isSuccess: Boolean get() = frameNumber != null && failureReason == null
        /** 不得單憑 RAW 成功或 JPEG 失敗就宣稱雙檔完整。 */
        val hasPartialFailure: Boolean get() = partialReason != null
        val dualAssetComplete: Boolean get() = isSuccess && companion != null && partialReason == null
    }

    /**
     * T-02 / B-05 / C1-C：為一次被拒絕的曝光建立**可恢復 Pending 記錄**。
     *
     * 接受 [alreadyDurable]：若原圖已在持久區（originals / pending_captures），
     * 直接以該檔建立恢復記錄，**不無條件複製第二份**（符合 T-02 要求）。
     * 若傳入的是 cacheDir 來源，則先用既有 [DurableAssetStore] 搬到持久區。
     *
     * Metadata 含 Photo ID、原目標卷、配方快照識別 + 完整 JSON、原圖路徑、
     * 檔案長度、失敗原因、恢復狀態、claimable/reassociateable/exportable。
     * **不自動改投他卷、不刪除未關聯原圖、持久化失敗不謊報已保存。**
     *
     * @return [PendingCapturePolicy.PendingSaveResult]：明確區分
     *  - DurableWithMetadata（成功寫入 metadata，RECOVERABLE_PENDING）
     *  - DurableUnindexed（原圖已持久但 metadata 失敗，DURABLE_UNINDEXED）
     *  - DurableSaveFailed（持久化本身失敗）
     */
    suspend fun persistPendingCapture(
        originalFile: java.io.File,
        captureContext: com.spektrashoot.app.library.CaptureContextPolicy.Context,
        reason: String,
        recoveryStatus: String = "RECOVERABLE_PENDING",
        alreadyDurable: java.io.File? = null,
        /** R5/B01：可選的原生 JPEG 伴生檔（cache 暫存），與原 RAW 在同一次 pending 中一起持久化。 */
        companionSource: java.io.File? = null,
        /** R5/B01：呼叫端已持久化的伴生檔（重用，不複製第二份）。 */
        companionAlreadyDurable: java.io.File? = null,
        /** R5/B01：若呼叫端已判定 partial，沿用該明確原因。 */
        partialReason: String? = null
    ): PendingCapturePolicy.PendingSaveResult {
        val picturesRoot = appContext.getExternalFilesDir(Environment.DIRECTORY_PICTURES)
        val internalRoot = appContext.filesDir
        val pendingDir = java.io.File(
            picturesRoot ?: internalRoot,
            PendingCapturePolicy.PENDING_SUBDIR
        ).apply { mkdirs() }

        val durable: java.io.File = if (alreadyDurable != null &&
            DurableAssetStore.isValidDurableAsset(alreadyDurable, appContext.cacheDir)
        ) {
            alreadyDurable // 直接沿用，不複製第二份
        } else {
            val result = DurableAssetStore.save(
                source = originalFile,
                cacheRoot = appContext.cacheDir,
                externalPicturesRoot = picturesRoot,
                role = "pending",
                stamp = captureContext.capturedAtMs,
                appFilesRoot = internalRoot,
                targetDirOverride = pendingDir
            )
            if (!DurableAssetStore.canCommit(result, appContext.cacheDir)) {
                val failReason = (result as? DurableSaveResult.Failure)?.reason ?: reason
                Log.e(TAG, "Pending Capture 持久化失敗：$failReason（來源保留 ${originalFile.absolutePath}）")
                return PendingCapturePolicy.PendingSaveResult.DurableSaveFailed(failReason)
            }
            (result as DurableSaveResult.Success).file
        }

        // R5/B01：伴生檔在同一次 pending 中持久化（重用已 durable、no-clobber、綁 owner 檔名）。
        val durableCompanion: java.io.File? = when {
            companionAlreadyDurable != null &&
                DurableAssetStore.isValidDurableAsset(companionAlreadyDurable, appContext.cacheDir) ->
                companionAlreadyDurable
            companionSource != null -> {
                val compResult = DurableAssetStore.save(
                    source = companionSource,
                    cacheRoot = appContext.cacheDir,
                    externalPicturesRoot = picturesRoot,
                    role = "comp",
                    stamp = captureContext.capturedAtMs,
                    appFilesRoot = internalRoot,
                    preferredNameOverride = durable.nameWithoutExtension + "_comp." +
                        companionSource.extension.ifEmpty { "jpg" }
                )
                if (DurableAssetStore.canCommit(compResult, appContext.cacheDir)) {
                    (compResult as DurableSaveResult.Success).file
                } else {
                    Log.w(TAG, "Pending 伴生 JPEG 持久化失敗：${(compResult as? DurableSaveResult.Failure)?.reason}")
                    null
                }
            }
            else -> null
        }
        val effectivePartial = if (durableCompanion == null && (companionSource != null || partialReason != null)) {
            partialReason ?: "COMPANION_NOT_DURABLE"
        } else null

        // C1-C：以 temp + flush + 驗證 + 安全發布（atomic rename）寫入 metadata
        val metadataFile = java.io.File(pendingDir, PendingCapturePolicy.metadataName(durable))
        val origSha = try { DurableAssetStore.sha256Hex(durable) } catch (_: Throwable) { null }
        val compSha = durableCompanion?.let {
            try { DurableAssetStore.sha256Hex(it) } catch (_: Throwable) { null }
        }
        val metadataContent = CapturePersistencePolicy.metadata(
            context = CapturePersistencePolicy.Context(
                photoId = captureContext.photoId,
                rollId = captureContext.rollId,
                recipeSnapshotJson = captureContext.recipeSnapshotJson,
                recipeSignature = captureContext.recipeSignature,
                capturedAtMs = captureContext.capturedAtMs
            ),
            originalPath = durable.absolutePath,
            sizeBytes = durable.length(),
            reason = reason,
            recoveryStatus = recoveryStatus,
            originalSha256 = origSha,
            companionId = captureContext.photoId,
            companionPath = durableCompanion?.absolutePath,
            companionSizeBytes = durableCompanion?.length(),
            companionSha256 = compSha,
            partialReason = effectivePartial
        )

        val published = PendingCapturePolicy.writeMetadataSafely(metadataFile, metadataContent)
        return if (published != null) {
            Log.i(TAG, "Pending Capture 已保存：${durable.name}（原因 $reason，metadata 已安全發布" +
                "，沿用既有持久檔=${alreadyDurable != null}，不刪除、不換卷）")
            PendingCapturePolicy.PendingSaveResult.DurableWithMetadata(
                durable, published, recoveryStatus, durableCompanion, effectivePartial
            )
        } else {
            Log.w(TAG, "Pending Capture metadata 寫入失敗（原圖仍已持久保存於 ${durable.absolutePath}，標記為 DURABLE_UNINDEXED）")
            PendingCapturePolicy.PendingSaveResult.DurableUnindexed(
                durable, "PENDING_METADATA_WRITE_FAILED",
                companionFile = durableCompanion,
                partialReason = effectivePartial
            )
        }
    }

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
     * R9.5-C1-S2 / F-04：新增 [rollId] 參數。單張匯入／轉卷路徑過去不帶
     * rollId，導致 `ensureActiveRoll()` 用 `firstOrNull()`（最新建立的卷）
     * 隱性選卷，與快門路徑 honor activeRollId 的語意不一致。
     * 現在**必須明確指定卷**；null 一律拒絕寫入，不自動挑選另一卷。
     *
     * @return 實際寫入的 Frame 編號；若卷已滿或失敗回 null（呼叫端不應因此中斷拍攝流程）
     */
    suspend fun recordPhoto(photo: PhotoResult, rollId: String?): Int? {
        val recipe = photo.recipe ?: return null
        if (rollId == null) {
            Log.w(TAG, "recordPhoto 缺少明確 rollId，拒絕隱性選卷（F-04）")
            return null
        }
        return try {
            val roll = repository.getRoll(rollId)
                ?: run {
                    Log.w(TAG, "指定的卷 $rollId 不存在，拒絕寫入")
                    return null
                }

            // 容量檢查：若卷已滿或狀態不可拍攝，拒絕寫入
            val can = repository.canExpose(roll.rollId)
            if (!can.first) {
                Log.w(TAG, "底片卷 ${roll.rollId} 已滿或不可拍攝（剩餘 ${can.second}）")
                return null
            }

            // R9.5-C1 / F-01：不再於交易外 reserveNextFrame。格號由
            // AtomicFrameCommitter 在同一個 Room transaction 內決定並回傳。
            // 交易前的容量檢查僅作為快速閘門，真正檢查在 committer 內重做。

            // 成片優先；沒有成片（渲染失敗）就用原圖，至少不丟失使用者的拍攝。
            // R9.1 / P0-02：durable save THEN Frame Commit；同一檔案
            // （渲染失敗時 original==processed）只複製一次，兩個 URI 指向同一永久檔。
            val rawProcessed = photo.processedFile ?: photo.originalFile
            val rawOriginal = photo.originalFile ?: photo.processedFile
            val originalResult = persistAsset(rawOriginal, "orig")
            val processedResult = if (rawProcessed != null && rawOriginal != null &&
                rawProcessed.absolutePath == rawOriginal.absolutePath
            ) originalResult else persistAsset(rawProcessed, "proc")

            // 兩者都必須是已驗證的持久檔，否則中止 Commit（不消耗容量、來源保留）。
            if (!DurableAssetStore.canCommit(originalResult, appContext.cacheDir) ||
                !DurableAssetStore.canCommit(processedResult, appContext.cacheDir)
            ) {
                val reason = (originalResult as? DurableSaveResult.Failure)?.reason
                    ?: (processedResult as? DurableSaveResult.Failure)?.reason
                    ?: "DURABLE_ASSET_VERIFY_FAILED"
                Log.e(TAG, "原圖持久化失敗（$reason），中止 Frame Commit")
                return null
            }
            val original = (originalResult as DurableSaveResult.Success).file
            val processed = (processedResult as DurableSaveResult.Success).file

            val result = repository.addPhotoToRoll(
                rollId = roll.rollId,
                photoId = photo.id,
                // frameNumber 由 AtomicFrameCommitter 在交易內決定，這裡不傳。
                originalAssetUri = original.absolutePath,
                processedAssetUri = processed.absolutePath,
                recipeSnapshot = recipe,
                captureTimestamp = photo.timestampMs,
                renderStatus = if (photo.processedFile != null) "rendered" else "raw_only",
                width = 0,
                height = 0,
                mimeType = "image/jpeg",
                fileSize = processed.length(),
                cameraId = roll.cameraId,
                lensId = roll.lensId
            )

            // 明確判定交易結果：Rejected 不得當成成功。
            val committed = result as? FrameCommitResult.Committed ?: run {
                Log.w(TAG, "Frame Commit 被拒絕：${(result as FrameCommitResult.Rejected).reason}")
                return null
            }
            val nextFrame = committed.frameNumber

            // 封面已由 committer 在同一交易內設定（第一格、僅空白時）。
            // 若剩餘格數歸零，自動標記為 FULL（卷滿）
            val updatedRoll = repository.getRoll(roll.rollId)
            if (updatedRoll != null && updatedRoll.remainingCount <= 0) {
                repository.finishRoll(roll.rollId, early = false)
                Log.i(TAG, "底片卷 ${roll.rollId} 已滿（${updatedRoll.capacity}/${updatedRoll.capacity}），自動標記 FULL")
            }

            Log.i(TAG, "已加入第 $nextFrame 格到 ${roll.rollId}（剩餘 ${updatedRoll?.remainingCount ?: 0}）")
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
     * @return [CaptureOutcome]：frameNumber 非 null 表示已 Commit；失敗帶明確原因。
     */
    suspend fun captureWithoutDevelopment(
        originalFile: java.io.File,
        recipe: FilmRecipe,
        cameraId: String? = null,
        lensId: String? = null,
        rollId: String? = null,
        /**
         * R9.5-C1 / F-01：由呼叫端（ViewModel）以單調序號產生唯一 photoId 傳入。
         */
        photoId: String = "capture_${java.util.UUID.randomUUID()}",
        /** T-01：快門當下凍結的完整配方 JSON；非 null 時寫入 DB 一律用它。 */
        frozenRecipeJson: String? = null,
        /** T-02：凍結的 Capture Context；提供時所有拒絕都能建立 Pending 記錄。 */
        captureContext: com.spektrashoot.app.library.CaptureContextPolicy.Context? = null,
        /**
         * R5/B01：同一 captureId 的 JPEG 伴生檔（CameraX RAW+JPEG，cache 暫存）。
         * 與 RAW 都在第一道閘門之前持久化（<orig-stem>_comp.jpg），路徑寫入
         * PhotoEntity.companionJpegAssetUri；未提供時是正常 RAW_ONLY，不假造。
         * 預期有但持久化失敗 → partialReason 明示，且保留已 durable 的那一檔。
         */
        companionJpeg: File? = null
    ): CaptureOutcome {
        // T-02 統一流徑：CAPTURED → DURABLE_ORIGINAL + COMPANION → PRECOMMIT JOURNAL → ROOM_COMMIT / RECOVERABLE_PENDING。
        // 所有拒絕都走同一個 recover()；不允許任何閘門在持久化前直接 return。
        val pendingCtx = captureContext
        val captureStamp = captureContext?.capturedAtMs ?: System.currentTimeMillis()
        // 讓 catch（SQLite rollback / constraint）也能沿用同一份持久原圖/伴生檔，
        // 不重複複製第二份。
        var durableOriginal: java.io.File? = null
        var durableCompanion: File? = null
        var partialReason: String? = null
        var originalRef: DurableAssetRef? = null
        var companionRef: DurableAssetRef? = null

        /** 任一拒絕：以已持久原 RAW + 可選伴生檔建立可恢復記錄，明確回報，不換卷、不刪除。 */
        suspend fun recover(reason: String, durable: java.io.File?): CaptureOutcome {
            val comp = durableCompanion
            val part = partialReason
            val pendingRes = if (pendingCtx != null && durable != null) {
                kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                    persistPendingCapture(
                        originalFile = originalFile,
                        captureContext = pendingCtx,
                        reason = reason,
                        alreadyDurable = durable,
                        companionSource = if (comp == null) companionJpeg else null,
                        companionAlreadyDurable = comp,
                        partialReason = part
                    )
                }
            } else null
            if (durable != null && originalRef == null) originalRef = refOf(photoId, "orig", durable)
            if (comp != null && companionRef == null) companionRef = refOf(photoId, "comp", comp)
            return CaptureOutcome(null, reason, pendingRes, part, originalRef, companionRef)
        }

        return try {
            // ── 階段 1：原圖先完成持久化（唯一持久化入口，避免重複複製）──
            val persisted = persistAsset(originalFile, "orig", stamp = captureStamp)
            if (!DurableAssetStore.canCommit(persisted, appContext.cacheDir)) {
                val reason = (persisted as? DurableSaveResult.Failure)?.reason
                    ?: "DURABLE_ASSET_VERIFY_FAILED"
                Log.e(TAG, "原圖持久化失敗（$reason），中止 Frame Commit：${originalFile.name}")
                // 持久化失敗：絕不回報「原圖已安全保存」。
                return CaptureOutcome(null, reason)
            }
            val durable = (persisted as DurableSaveResult.Success).file
            durableOriginal = durable
            originalRef = refOf(photoId, "orig", durable)

            // R5/B01：伴生 JPEG 也必須在第一道閘門之前持久化（不可等容量閘之後才做）。
            // 綁定 owner 原檔名（不是只靠 stamp），重用已 durable 檔，no-clobber。
            durableCompanion = persistCompanion(companionJpeg, captureStamp, durable)
            partialReason = if (companionJpeg != null && durableCompanion == null) {
                "COMPANION_NOT_DURABLE"
            } else null
            companionRef = durableCompanion?.let { refOf(photoId, "comp", it) }

            // 第一道閘門前的 precommit journal（process death / cancel / reject 皆可恢復）。
            val journal: File? = writePrecommitJournal(
                photoId = photoId,
                rollId = pendingCtx?.rollId ?: rollId,
                recipeSnapshotJson = pendingCtx?.recipeSnapshotJson ?: frozenRecipeJson ?: "",
                recipeSignature = pendingCtx?.recipeSignature ?: recipe.recipeId,
                capturedAtMs = captureStamp,
                original = durable,
                companion = durableCompanion,
                partialReason = partialReason
            )

            // ── 階段 2：所有閘門；任何拒絕都以 durable(+companion) 建立 Pending ──
            val roll = if (rollId != null) {
                repository.getRoll(rollId)
                    ?: return recover("SELECTED_ROLL_NOT_FOUND", durable)
            } else {
                ensureActiveRoll(recipe)
            }

            // 第一階段容量閘門（凍結 context 的原目標卷）；拒絕也以 durable 恢復。
            if (captureContext != null) {
                val firstGate = com.spektrashoot.app.library.CaptureContextPolicy.commitDecision(
                    captureContext,
                    mapOf(roll.rollId to com.spektrashoot.app.library.CaptureContextPolicy.RollState(
                        roll.rollId, roll.status, roll.remainingCount
                    ))
                )
                if (!firstGate.allowed) {
                    return recover(firstGate.reason ?: "FIRST_CAPACITY_GATE_REJECTED", durable)
                }
            }

            // 第二階段 canExpose() 拒絕（舊版在持久化前直接 return，會只剩 cache）。
            val can = repository.canExpose(roll.rollId)
            if (!can.first) {
                Log.w(TAG, "底片卷 ${roll.rollId} 已滿或不可拍攝（剩餘 ${can.second}）")
                return recover("ROLL_FULL_OR_NOT_EXPOSABLE", durable)
            }

            // ── 階段 3：Room Transaction Commit ──
            // R5/B01：只把已持久路徑寫進 Room；伴生檔已在階段 1 持久化。
            val result = repository.addPhotoToRoll(
                rollId = roll.rollId,
                photoId = photoId,
                originalAssetUri = durable.absolutePath,
                processedAssetUri = null,
                recipeSnapshot = recipe,
                captureTimestamp = System.currentTimeMillis(),
                renderStatus = "raw_only",
                width = 0,
                height = 0,
                mimeType = if (durable.name.lowercase().endsWith(".dng")) "image/dng" else "image/jpeg",
                fileSize = durable.length(),
                sha256 = originalRef?.sha256,
                cameraId = cameraId,
                lensId = lensId,
                iso = recipe.iso,
                shutterSpeed = recipe.shutterSpeed,
                frozenRecipeJson = frozenRecipeJson,
                companionJpegAssetUri = durableCompanion?.absolutePath
            )

            val rejectedReason = (result as? FrameCommitResult.Rejected)?.reason
            if (rejectedReason != null) {
                // B01：交易內容量競爭 / ABORT / rollback。不得刪除已持久伴生檔或原 RAW；
                // 以 NonCancellable readback 確認是否有 commit race 成功。
                val readback = kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                    runCatching { repository.getPhotoById(photoId) }
                }
                val existing = readback.getOrNull()
                if (existing != null) {
                    // commit race 成功：清本次 journal，不刪任何檔。
                    clearOwnJournal(journal, photoId, durable.absolutePath)
                    CaptureOutcome(existing.frameNumber.takeIf { it > 0 } ?: 1, null, null, partialReason, originalRef, companionRef)
                } else {
                    // 拒絕或 readback unknown：兩檔與 journal 一律保留，建 pending。
                    return recover(rejectedReason, durable)
                }
            } else {
                val nextFrame = (result as FrameCommitResult.Committed).frameNumber

                // DB 成功後只清本次 precommit metadata，不刪檔。
                clearOwnJournal(journal, photoId, durable.absolutePath)

                val updatedRoll = repository.getRoll(roll.rollId)
                if (updatedRoll != null && updatedRoll.remainingCount <= 0) {
                    repository.finishRoll(roll.rollId, early = false)
                    Log.i(TAG, "底片卷 ${roll.rollId} 已滿，自動標記 FULL")
                }

                Log.i(TAG, "Film Roll Capture: 第 $nextFrame 格寫入原始檔 ${durable.name}（未顯影）")
                CaptureOutcome(nextFrame, null, null, partialReason, originalRef, companionRef)
            }
        } catch (e: Throwable) {
            // C1-D：結構化並發 — CancellationException 不得被當作普通失敗吞沒
            if (e is kotlinx.coroutines.CancellationException) {
                // B01：取消前先 NonCancellable readback；成功/unknown 都不刪兩檔。
                val existing = kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                    runCatching { repository.getPhotoById(photoId) }.getOrNull()
                }
                if (existing == null && pendingCtx != null && durableOriginal != null) {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                        persistPendingCapture(
                            originalFile = originalFile,
                            captureContext = pendingCtx,
                            reason = "COROUTINE_CANCELLED_BEFORE_ROOM_COMMIT",
                            alreadyDurable = durableOriginal,
                            companionSource = if (durableCompanion == null) companionJpeg else null,
                            companionAlreadyDurable = durableCompanion,
                            partialReason = partialReason
                        )
                    }
                }
                throw e
            }
            // SQLite Constraint / rollback / 其他例外 → 以 NonCancellable readback 判定
            // commit race；成功/unknown 都不刪任何檔，失敗則沿用已持久兩檔建立恢復記錄。
            Log.e(TAG, "Film Roll Capture 寫入失敗: ${e.message}", e)
            val existing = kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                runCatching { repository.getPhotoById(photoId) }.getOrNull()
            }
            if (existing != null) {
                CaptureOutcome(existing.frameNumber.takeIf { it > 0 } ?: 1, null, null, partialReason, originalRef, companionRef)
            } else {
                recover("FRAME_COMMIT_FAILED: ${e.message}", durableOriginal)
            }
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
     * B01a — 真正的 pending / precommit recovery 掃描入口（production）。
     *
     * 掃描外部與內部兩個持久 pending 根目錄中的 `*.pending.json` /
     * `*.precommit.pending.json`，逐檔呼叫
     * [PendingCapturePolicy.verifyRecoveryMetadata]（含 persistentRoots、cacheRoot、
     * checkFilesOnDisk=true），回傳明確的 LEGACY / RECOVERABLE / VERIFIED / INVALID(reason)。
     * **只讀不改**：不建立、不改寫、不刪除任何原檔或 metadata（mark only）。
     */
    suspend fun scanPendingRecovery(): PendingRecoveryReport = withContext(Dispatchers.IO) {
        val pictures = appContext.getExternalFilesDir(Environment.DIRECTORY_PICTURES)
        val scanRoots = listOfNotNull(
            pictures?.let { File(it, PendingCapturePolicy.PENDING_SUBDIR) },
            File(appContext.filesDir, PendingCapturePolicy.PENDING_SUBDIR)
        ).map { it.absoluteFile }.distinctBy { it.absolutePath }
        val persistentRoots = listOfNotNull(
            pictures?.let { File(it, CaptureAssetPolicy.ORIGINALS_SUBDIR) },
            pictures?.let { File(it, PendingCapturePolicy.PENDING_SUBDIR) },
            File(appContext.filesDir, CaptureAssetPolicy.ORIGINALS_SUBDIR),
            File(appContext.filesDir, PendingCapturePolicy.PENDING_SUBDIR)
        ).map { it.absoluteFile }.distinctBy { it.absolutePath }
        scanPendingRecoveryRoots(
            scanRoots = scanRoots,
            persistentRoots = persistentRoots,
            cacheRoot = appContext.cacheDir,
            checkFilesOnDisk = true
        )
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

/** B01a — pending/precommit recovery 掃描結果狀態。 */
enum class PendingRecoveryStatus { LEGACY, RECOVERABLE, VERIFIED, INVALID }

data class PendingRecoveryEntry(
    val metadataPath: String,
    val status: PendingRecoveryStatus,
    val reason: String? = null,
    val pair: PendingCapturePolicy.VerifiedPair? = null,
    val expectedPhotoId: String? = null
) {
    val metadataFileName: String get() = File(metadataPath).name
}

data class PendingRecoveryReport(val entries: List<PendingRecoveryEntry>) {
    val total: Int get() = entries.size
    val legacyCount: Int get() = entries.count { it.status == PendingRecoveryStatus.LEGACY }
    val recoverableCount: Int get() = entries.count { it.status == PendingRecoveryStatus.RECOVERABLE }
    val verifiedCount: Int get() = entries.count { it.status == PendingRecoveryStatus.VERIFIED }
    val invalidCount: Int get() = entries.count { it.status == PendingRecoveryStatus.INVALID }

    fun summary(): String = buildString {
        append("total=").append(total)
        append(" legacy=").append(legacyCount)
        append(" recoverable=").append(recoverableCount)
        append(" verified=").append(verifiedCount)
        append(" invalid=").append(invalidCount)
        if (invalidCount > 0) {
            append(" invalidReasons=[")
            append(entries.filter { it.status == PendingRecoveryStatus.INVALID }
                .joinToString(",") { "${it.metadataFileName}:${it.reason ?: "UNKNOWN"}" })
            append("]")
        }
    }
}

private val PRE_COMMIT_METADATA_SUFFIX = ".precommit" + PendingCapturePolicy.METADATA_EXT

/**
 * 若 metadata 檔名本身是 `<photoId>.pending.json` / `<photoId>.precommit.pending.json`
 * （dot-less photoId），帶入 expectedPhotoId 做交叉檢查；canonical `<原檔名>.pending.json`
 * 的內層含副檔名，不從檔名猜 photoId（回 null）。
 */
internal fun expectedPhotoIdFromPendingMetadataFileName(fileName: String): String? {
    val stem = when {
        fileName.endsWith(PRE_COMMIT_METADATA_SUFFIX) -> fileName.removeSuffix(PRE_COMMIT_METADATA_SUFFIX)
        fileName.endsWith(PendingCapturePolicy.METADATA_EXT) ->
            fileName.removeSuffix(PendingCapturePolicy.METADATA_EXT)
        else -> return null
    }
    if (stem.isBlank() || stem.contains('.') || stem.contains('/') || stem.contains('\\')) return null
    return stem
}

/**
 * B01a — 可注入 scanRoots / persistentRoots / cacheRoot 的 recovery 掃描核心（JVM-testable）。
 * 只讀：`readText()` 與 `listFiles()`，不刪不改任何檔案或 metadata。
 */
fun scanPendingRecoveryRoots(
    scanRoots: List<File>,
    persistentRoots: List<File> = scanRoots,
    cacheRoot: File? = null,
    checkFilesOnDisk: Boolean = true
): PendingRecoveryReport {
    val metadataFiles = scanRoots
        .filter { it.isDirectory }
        .flatMap { root ->
            root.listFiles()?.filter {
                it.isFile && it.name.endsWith(PendingCapturePolicy.METADATA_EXT)
            } ?: emptyList()
        }
        .map { it.absoluteFile }
        .distinctBy { it.path }
        .sortedBy { it.path }
    val entries = metadataFiles.map { metadataFile ->
        val text = try {
            metadataFile.readText()
        } catch (_: Throwable) {
            return@map PendingRecoveryEntry(
                metadataPath = metadataFile.absolutePath,
                status = PendingRecoveryStatus.INVALID,
                reason = "METADATA_READ_FAILED"
            )
        }
        val expectedPhotoId = expectedPhotoIdFromPendingMetadataFileName(metadataFile.name)
        when (val check = PendingCapturePolicy.verifyRecoveryMetadata(
            metadataText = text,
            expectedPhotoId = expectedPhotoId,
            persistentRoots = persistentRoots,
            cacheRoot = cacheRoot,
            checkFilesOnDisk = checkFilesOnDisk
        )) {
            is PendingCapturePolicy.RecoveryVerification.Invalid -> PendingRecoveryEntry(
                metadataPath = metadataFile.absolutePath,
                status = PendingRecoveryStatus.INVALID,
                reason = check.reason,
                expectedPhotoId = expectedPhotoId
            )
            is PendingCapturePolicy.RecoveryVerification.Valid -> {
                val pair = check.pair
                val legacyDigestNull = pair.original.sha256 == null ||
                    (pair.companion != null && pair.companion.sha256 == null)
                val status = when {
                    legacyDigestNull -> PendingRecoveryStatus.LEGACY
                    pair.partialReason != null ||
                        pair.phase == "PRECOMMIT" ||
                        pair.recoveryStatus == "PRECOMMIT" ||
                        metadataFile.name.endsWith(PRE_COMMIT_METADATA_SUFFIX) ->
                        PendingRecoveryStatus.RECOVERABLE
                    else -> PendingRecoveryStatus.VERIFIED
                }
                PendingRecoveryEntry(
                    metadataPath = metadataFile.absolutePath,
                    status = status,
                    pair = pair,
                    expectedPhotoId = expectedPhotoId
                )
            }
        }
    }
    return PendingRecoveryReport(entries)
}
