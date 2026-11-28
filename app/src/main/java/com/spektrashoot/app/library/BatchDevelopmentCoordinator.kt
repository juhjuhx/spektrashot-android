package com.spektrashoot.app.library

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Environment
import android.util.Log
import androidx.work.*
import androidx.work.ListenableWorker
import com.spektrashoot.app.camera.RawInputModule
import com.spektrashoot.app.finish.OutputComposition
import com.spektrashoot.app.model.EngineType
import com.spektrashoot.app.model.FilmRecipe
import com.spektrashoot.app.model.RecipeRepository
import com.spektrashoot.app.render.RenderCoordinator
import com.spektrashoot.app.render.renderExportAwait
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * R8.2 Batch Development Pipeline (m01425 §4).
 *
 * A "development roll" is a film roll that has been fully exposed (FULL / FINISHED_EARLY /
 * AWAITING_DEVELOPMENT) and is now being processed by the SpektraLab spectral engine
 * frame-by-frame in a persistent background task.
 *
 * Design constraints (see ADR-004):
 *  - One roll = one WorkManager unique work ("devroll_<rollId>"), max concurrent = 1.
 *  - JNI global result slot is shared; parallel runs would overwrite each other.
 *  - Each frame result is written to PhotoEntity.renderStatus before the next frame runs.
 *  - Process-death recovery: WorkManager persists the spec; on restart the worker re-reads
 *    PhotoEntity rows with renderStatus != "developed" and continues from there.
 *  - Failed frames are marked "failed" but the roll continues; all-failed → roll ERROR.
 *  - Per-frame Native render via RenderCoordinator.renderExportAwait (suspend adapter).
 *  - Original JPEG is NEVER overwritten; output goes to a per-frame unique path.
 *  - Roll status: all success → DEVELOPED, partial → PARTIALLY_DEVELOPED, all fail → ERROR.
 */
/** Persistent output directory for developed frames (filesDir — survives cache trim and app restart). */
private fun developmentOutputDir(context: Context): File {
    val root = context.getExternalFilesDir(Environment.DIRECTORY_PICTURES)
        ?: context.filesDir
    val dir = File(root, BatchDevelopmentCoordinator.DEV_OUTPUT_SUBDIR)
    if (!dir.exists()) dir.mkdirs()
    return dir
}

class BatchDevelopmentCoordinator(private val context: Context) {

    companion object {
        private const val TAG = "BatchDevelopmentCoordinator"
        const val WORK_TAG_PREFIX = "devroll_"
        const val DEV_OUTPUT_SUBDIR = "SpektraShot/developed"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * Enqueue (or keep) batch development for the given roll.
     * Idempotent: if an active/queued work already exists for this roll, returns false
     * (ExistingWorkPolicy.KEEP — repeated clicks do not cancel an in-flight development).
     *
     * @return true if a new work was enqueued; false if one is already pending/running.
     */
    fun enqueue(rollId: String, recipe: FilmRecipe): Boolean {
        val workName = WORK_TAG_PREFIX + rollId
        val existing = WorkManager.getInstance(context)
            .getWorkInfosForUniqueWork(workName).get()
        if (existing.any { it.state.isFinished.not() }) {
            Log.w(TAG, "enqueue: roll $rollId already has active work; skipping (KEEP)")
            return false
        }

        val input = Data.Builder()
            .putString("rollId", rollId)
            .putString("recipeId", recipe.recipeId)
            .putString("recipeName", recipe.recipeName)
            .build()

        val request = OneTimeWorkRequestBuilder<CoroutineWorkerCompat>()
            .setInputData(input)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 10L, TimeUnit.SECONDS)
            .addTag(workName)
            .build()

        WorkManager.getInstance(context)
            .enqueueUniqueWork(workName, ExistingWorkPolicy.KEEP, request)

        Log.i(TAG, "enqueue: roll $rollId queued (recipe=${recipe.recipeName}, policy=KEEP)")
        return true
    }

    /** Cancel pending batch development for a roll. */
    fun cancel(rollId: String) {
        WorkManager.getInstance(context)
            .cancelUniqueWork(WORK_TAG_PREFIX + rollId)
        Log.i(TAG, "cancel: roll $rollId")
    }

    /**
     * M2：該卷是否有「尚未結束」的顯影 work。
     * 供 UI 在進入 Roll Detail（或 process death 後重建 ViewModel）時判斷
     * 是否需要重新掛上進度觀察，避免對沒有 work 的卷開啟無限輪詢 Flow。
     * 呼叫端須在 Dispatchers.IO（內部對 ListenableFuture 用 .get()）。
     */
    fun hasActiveWork(rollId: String): Boolean {
        val infos = WorkManager.getInstance(context)
            .getWorkInfosForUniqueWork(WORK_TAG_PREFIX + rollId).get()
        return infos.any { it.state.isFinished.not() }
    }

    /**
     * Observe progress for a roll. Emits [BatchProgressState] every 500 ms
     * until the work reaches a terminal state.
     */
    fun observeProgress(rollId: String): Flow<BatchProgressState> = flow {
        val wm = WorkManager.getInstance(context)
        val workName = WORK_TAG_PREFIX + rollId
        while (true) {
            // getWorkInfosForUniqueWork(...).get() 是阻塞呼叫（WorkManager 無
            // 對應 suspend）；flowOn(Dispatchers.IO) 讓輪詢跑在 IO，collect
            // 端仍留在 Main 更新 Compose state。
            val infos = wm.getWorkInfosForUniqueWork(workName).get()
            val info = infos.firstOrNull()
            if (info != null) {
                val state = BatchProgressState.fromWorkInfo(info, rollId)
                emit(state)
                if (state.isTerminal) return@flow
            }
            delay(500)
        }
    }.flowOn(Dispatchers.IO)

    fun close() { scope.cancel() }
}

// ── CoroutineWorker (must be public + no-arg constructor via WorkManager) ───────────────

class CoroutineWorkerCompat(
    context: Context,
    params: WorkerParameters
) : androidx.work.CoroutineWorker(context, params) {

    companion object {
        private const val TAG = "CoroutineWorkerCompat"
        const val PROGRESS_TOTAL    = "dev_total"
        const val PROGRESS_DONE     = "dev_completed"
        const val PROGRESS_FAILED   = "dev_failed"
        const val PROGRESS_STATE    = "dev_state"
        /** M1-C：至少一格降級為 FAST 時為 true，讓 UI 能誠實顯示品質差異。 */
        const val PROGRESS_FAST     = "dev_fast_fallback"
    }

    private enum class FrameOutcome { SUCCESS, SUCCESS_FAST, FAILED }

    override suspend fun doWork(): ListenableWorker.Result {
        val rollId = inputData.getString("rollId")
            ?: return ListenableWorker.Result.failure(
                Data.Builder().putString("error", "missing rollId").build()
            )
        val recipeId  = inputData.getString("recipeId") ?: ""

        Log.i(TAG, "doWork: roll=$rollId recipeId=$recipeId")

        val db       = FilmRollDatabase.getInstance(applicationContext)
        val repo     = FilmRollRepository(db, applicationContext)
        val recipeRepo = RecipeRepository(applicationContext)

        val roll = repo.getRoll(rollId)
            ?: return ListenableWorker.Result.failure(
                Data.Builder().putString("error", "roll not found").build()
            )

        // Load the development recipe. If missing, fall back to a default SPECTRAL recipe
        // so that we never silently skip development.
        val recipe = (if (recipeId.isNotBlank()) recipeRepo.load(recipeId) else null)
            ?: FilmRecipe(
                recipeName = "Batch Dev $rollId",
                engineType = EngineType.SPECTRAL
            )

        val photos = repo.getPhotosByRoll(rollId)
        // M1-A：recover 過濾必須把 developed_fast 也視為完成，否則已產出的
        // FAST 成片會被當成 pending 重跑並覆蓋。開發中斷（developing）則需重試。
        val pending = photos.filter {
            !DevelopmentStatusPolicy.isTerminalDeveloped(it.renderStatus)
        }
        val total      = photos.size
        val alreadyDone = photos.count { DevelopmentStatusPolicy.isTerminalDeveloped(it.renderStatus) }

        Log.i(TAG, "doWork: total=$total alreadyDone=$alreadyDone pending=${pending.size}")

        if (pending.isEmpty()) {
            repo.completeDevelopment(rollId)
            val out = Data.Builder()
                .putInt(PROGRESS_TOTAL, total)
                .putInt(PROGRESS_DONE, total)
                .putInt(PROGRESS_FAILED, 0)
                .putString(PROGRESS_STATE, DevelopmentStatusPolicy.finalWorkState(FilmRollStatus.DEVELOPED))
                .putBoolean(PROGRESS_FAST, photos.any { it.renderStatus == DevelopmentStatusPolicy.FRAME_DEVELOPED_FAST })
                .build()
            setProgress(out)
            return ListenableWorker.Result.success(out)
        }

        // Transition roll to DEVELOPING
        repo.startDevelopment(rollId, recipeId)

        // M1-D：batch worker 自己 new 的 RenderCoordinator 有專屬 executor + native
        // session，必須在結束時 shutdown，否則每次顯影都洩漏一條執行緒。
        val renderCoordinator = RenderCoordinator(applicationContext)
        var failed    = 0
        var completed = alreadyDone
        var newlySucceeded = 0
        var anyFastFallback = photos.any { it.renderStatus == DevelopmentStatusPolicy.FRAME_DEVELOPED_FAST }

        try {
            // M1-B：frames 一次性載入（舊版每格 getFramesByRoll = O(n²) DB 讀取）。
            val framesByNumber = repo.getFramesByRoll(rollId).associateBy { it.frameNumber }
            Log.d(TAG, "doWork: preloaded ${framesByNumber.size} frame rows")

            for (photo in pending) {
                if (isStopped) {
                    Log.w(TAG, "doWork: isStopped=true, suspending at frame ${photo.frameNumber}; " +
                        "completed frames preserved, remaining frames recoverable on restart")
                    return ListenableWorker.Result.retry()
                }

                val outcome = developFrame(
                    rollId = rollId,
                    photo = photo,
                    recipe = recipe,
                    framesByNumber = framesByNumber,
                    repo = repo,
                    renderCoordinator = renderCoordinator,
                    total = total,
                    completed = completed,
                    failed = failed
                )

                when (outcome) {
                    FrameOutcome.SUCCESS -> { newlySucceeded++; completed++ }
                    FrameOutcome.SUCCESS_FAST -> {
                        newlySucceeded++; completed++; anyFastFallback = true
                    }
                    FrameOutcome.FAILED -> failed++
                }

                setProgress(
                    Data.Builder()
                        .putInt(PROGRESS_TOTAL, total)
                        .putInt(PROGRESS_DONE, completed)
                        .putInt(PROGRESS_FAILED, failed)
                        .putString(PROGRESS_STATE, "in_progress")
                        .putBoolean(PROGRESS_FAST, anyFastFallback)
                        .build()
                )
                Log.d(TAG, "frame ${photo.frameNumber} outcome=$outcome ($completed/$total)")
            }
        } finally {
            // 顯影結束（成功、失敗或 isStopped retry）都釋放 executor / native session。
            renderCoordinator.shutdown()
        }

        // ── Roll status：由純函式真相表決定，不再散落在 worker 分支 ──
        val newStatus = DevelopmentStatusPolicy.rollStatus(
            totalFrames = total,
            alreadyDone = alreadyDone,
            newlySucceeded = newlySucceeded,
            newlyFailed = failed,
            anyFastFallback = anyFastFallback
        )

        when (newStatus) {
            FilmRollStatus.DEVELOPED -> {
                repo.completeDevelopment(rollId)
                Log.i(TAG, "doWork: roll $rollId fully DEVELOPED (completed=$completed failed=$failed fastFallback=$anyFastFallback)")
            }
            FilmRollStatus.PARTIALLY_DEVELOPED -> {
                repo.updateRollStatus(rollId, FilmRollStatus.PARTIALLY_DEVELOPED)
                Log.w(TAG, "doWork: roll $rollId PARTIALLY_DEVELOPED (completed=$completed failed=$failed fastFallback=$anyFastFallback)")
            }
            FilmRollStatus.ERROR -> {
                repo.finishRollWithError(rollId)
                Log.e(TAG, "doWork: roll $rollId ALL $failed frames failed; marking ERROR")
            }
            else -> {}
        }

        val out = Data.Builder()
            .putInt(PROGRESS_TOTAL, total)
            .putInt(PROGRESS_DONE, completed)
            .putInt(PROGRESS_FAILED, failed)
            .putString(PROGRESS_STATE, DevelopmentStatusPolicy.finalWorkState(newStatus))
            .putBoolean(PROGRESS_FAST, anyFastFallback)
            .build()

        return if (DevelopmentStatusPolicy.isSuccessOutcome(newStatus)) {
            ListenableWorker.Result.success(out)
        } else {
            ListenableWorker.Result.failure(out)
        }
    }

    /** 單格顯影：回傳結果而非直接改計數，讓 doWork 的真相表保持單純。 */
    private suspend fun developFrame(
        rollId: String,
        photo: PhotoEntity,
        recipe: FilmRecipe,
        framesByNumber: Map<Int, RollFrameEntity>,
        repo: FilmRollRepository,
        renderCoordinator: RenderCoordinator,
        total: Int,
        completed: Int,
        failed: Int
    ): FrameOutcome {
        val sourcePath = photo.originalAssetUri
        if (sourcePath.isNullOrBlank()) {
            Log.w(TAG, "frame ${photo.frameNumber}: no originalAssetUri; marking failed")
            repo.updateFrameRenderStatus(rollId, photo.frameNumber, DevelopmentStatusPolicy.FRAME_FAILED)
            return FrameOutcome.FAILED
        }

        val sourceFile = File(sourcePath)
        if (!sourceFile.exists() || !sourceFile.canRead()) {
            Log.w(TAG, "frame ${photo.frameNumber}: source unreadable ($sourcePath); marking failed")
            repo.updateFrameRenderStatus(rollId, photo.frameNumber, DevelopmentStatusPolicy.FRAME_FAILED)
            return FrameOutcome.FAILED
        }

        // ── M4-D RawInput 邊界（R8.4 硬性要求）──
        // 只有通過 TIFF/DNG 標頭檢查的檔案才會被標為 RawInput。DNG 由平台
        // DngCreator metadata 解碼成 sRGB 再套用底片配方（RAW_STAGE_SRGB_DECODE），
        // 誠實註記「線性 Sensor RAW → 自訂 ISP」仍是 DEVICE_PENDING，
        // 絕不把 OEM ISP 處理過的 JPEG 或 sRGB decode 說成線性 RAW。
        // RenderCoordinator.renderExport 內部用 BitmapFactory.decodeFile 解碼；
        // 對 DNG 而言這是平台 sRGB 解碼器，不是線性 RAW 輸入。
        val rawProbe = RawInputModule.probe(sourceFile)
        val pipelineStage = RawInputModule.describePipelineStage(rawProbe)
        when (rawProbe) {
            is RawInputModule.ProbeResult.ValidDng -> Log.i(
                TAG,
                "frame ${photo.frameNumber}: RawInput=ValidDng ${rawProbe.width}x${rawProbe.height} " +
                    "bitDepth=${rawProbe.bitDepth} stage=$pipelineStage " +
                    "(平台 sRGB 解碼；線性 RAW ISP = DEVICE_PENDING，非線性 RAW 輸入)"
            )
            is RawInputModule.ProbeResult.Unreadable -> {
                Log.w(TAG, "frame ${photo.frameNumber}: RawInput unreadable (${rawProbe.reason}); marking failed")
                repo.updateFrameRenderStatus(rollId, photo.frameNumber, DevelopmentStatusPolicy.FRAME_FAILED)
                return FrameOutcome.FAILED
            }
            is RawInputModule.ProbeResult.NotDng -> {
                // 一般 JPEG / 非 RAW 來源：正常光譜顯影路徑，不做任何 RAW 宣稱。
                Log.d(TAG, "frame ${photo.frameNumber}: RawInput=NotDng(${rawProbe.reason}) stage=$pipelineStage")
            }
        }

        val outDir = developmentOutputDir(applicationContext)
        // Per-frame unique temp output path — never overwrite the original JPEG.
        val tempOut = File(outDir, "tmp_${rollId}_f${photo.frameNumber}_${UUID.randomUUID()}.jpg")
        val finalOut = File(outDir, "${rollId}_frame_${photo.frameNumber}.jpg")

        repo.updateFrameRenderStatus(rollId, photo.frameNumber, DevelopmentStatusPolicy.FRAME_DEVELOPING)
        setProgress(
            Data.Builder()
                .putInt(PROGRESS_TOTAL, total)
                .putInt(PROGRESS_DONE, completed)
                .putInt(PROGRESS_FAILED, failed)
                .putString(PROGRESS_STATE, "developing_frame_${photo.frameNumber}")
                .build()
        )

        // ── Real Native spectral render per frame ──
        val result = renderCoordinator.renderExportAwait(sourceFile, recipe, tempOut)

        val spectralRequested = recipe.engineType == EngineType.SPECTRAL
        val actuallySpectralFull = result.engine == EngineType.SPECTRAL &&
            result.tier == RenderCoordinator.RenderTier.SPECTRAL_FULL

        if (!result.success) {
            // DNG 來源若因平台解碼器不支援而失敗，必須誠實標記 DEVICE_PENDING，
            // 不得降級成「假成功」或把 JPEG 冒充 RAW。
            val pendingHint = if (rawProbe is RawInputModule.ProbeResult.ValidDng) {
                " / RAW 線性 ISP = DEVICE_PENDING (stage=$pipelineStage)"
            } else ""
            Log.w(TAG, "frame ${photo.frameNumber}: native render failed: " +
                "${result.error ?: "unknown"}$pendingHint")
            repo.updateFrameRenderStatus(rollId, photo.frameNumber, DevelopmentStatusPolicy.FRAME_FAILED)
            tempOut.delete()
            return FrameOutcome.FAILED
        }

        if (spectralRequested && !actuallySpectralFull) {
            Log.w(TAG, "frame ${photo.frameNumber}: FAST fallback used (engine=${result.engine} tier=${result.tier}); " +
                "NOT recorded as SPECTRAL_FULL")
        }

        // ── 驗證輸出非空且可解碼 ──
        if (!tempOut.exists() || tempOut.length() == 0L) {
            Log.w(TAG, "frame ${photo.frameNumber}: output JPEG is empty; marking failed")
            repo.updateFrameRenderStatus(rollId, photo.frameNumber, DevelopmentStatusPolicy.FRAME_FAILED)
            tempOut.delete()
            return FrameOutcome.FAILED
        }
        val decoded = BitmapFactory.decodeFile(tempOut.absolutePath)
        if (decoded == null) {
            Log.w(TAG, "frame ${photo.frameNumber}: output JPEG undecodable; marking failed")
            repo.updateFrameRenderStatus(rollId, photo.frameNumber, DevelopmentStatusPolicy.FRAME_FAILED)
            tempOut.delete()
            return FrameOutcome.FAILED
        }
        decoded.recycle()

        // ── Output Composition（邊框 / 日期 / 齒孔 / 裁切）──
        // M1-A 關鍵修復：無論配方是否需要 composition，都必須產出 finalOut。
        // 舊版只在 composition 分支寫 finalOut，導致「預設 STOCK 配方」時
        // finalOut 不存在 → 每一格都被誤判 failed → 整卷零成片。
        val aspectOption = com.spektrashoot.app.finish.AspectRatioPolicy.fromId(
            recipe.outputAspectRatio
        )
        val needsAspectCrop = aspectOption != com.spektrashoot.app.finish.AspectRatioPolicy.Option.STOCK &&
            com.spektrashoot.app.finish.AspectRatioPolicy.needsOutputCrop(aspectOption)
        val tone = com.spektrashoot.app.finish.PostPrintTone.fromJsonString(recipe.postPrintToneJson)
        val needsTone = !com.spektrashoot.app.finish.PostPrintTonePolicy.isNeutral(tone)
        val needsComposition = recipe.filmEdge || recipe.dateImprint ||
            recipe.borderStyle != "none" || recipe.frameNumberOverlay || needsAspectCrop ||
            needsTone ||
            OutputComposition.presetForRecipe(recipe) != OutputComposition.FilmFormatPreset.STOCK

        var finalReady = false
        if (needsComposition) {
            try {
                val sourceBmp = BitmapFactory.decodeFile(tempOut.absolutePath)
                if (sourceBmp != null) {
                    val composed = OutputComposition.compose(
                        source = sourceBmp,
                        recipe = recipe,
                        captureTimeMs = photo.captureTimestamp,
                        frameNumber = photo.frameNumber
                    )
                    // R9.2：整卷批次顯影沿用 Recipe Snapshot 的 Post-Print Tone，
                    // 在 OutputComposition 之後、單次 JPEG 編碼之前套用。
                    val toned = com.spektrashoot.app.finish.PostPrintToneRenderer.apply(composed, tone)
                    FileOutputStream(finalOut).use { out ->
                        toned.compress(Bitmap.CompressFormat.JPEG, 95, out)
                    }
                    if (toned !== composed) toned.recycle()
                    if (composed !== sourceBmp) sourceBmp.recycle()
                    composed.recycle()
                    finalReady = finalOut.exists() && finalOut.length() > 0L
                }
            } catch (e: Exception) {
                Log.w(TAG, "frame ${photo.frameNumber}: output composition failed: ${e.message}", e)
            }
            if (!finalReady) {
                // 合成失敗 → 退回原始 native 輸出，仍然是一張可用的成片。
                finalReady = tempOut.renameTo(finalOut)
            }
        } else {
            // 無輸出修飾：直接把 tempOut 搬成 finalOut（零重編碼）。
            finalReady = tempOut.renameTo(finalOut)
        }
        // 清理任何殘留的 temp（renameTo 成功後 tempOut 已不存在）。
        if (tempOut.exists()) tempOut.delete()

        if (!finalReady || !finalOut.exists() || finalOut.length() == 0L) {
            Log.w(TAG, "frame ${photo.frameNumber}: final output missing/empty; marking failed")
            repo.updateFrameRenderStatus(rollId, photo.frameNumber, DevelopmentStatusPolicy.FRAME_FAILED)
            finalOut.delete()
            return FrameOutcome.FAILED
        }

        // ── M1-B：原子提交 processedAssetUri + renderStatus（photos + roll_frames）──
        val renderStatus = DevelopmentStatusPolicy.frameRenderStatus(
            success = true,
            spectralRequested = spectralRequested,
            actuallySpectralFull = actuallySpectralFull
        )
        repo.commitDevelopedFrame(
            rollId = rollId,
            frameNumber = photo.frameNumber,
            processedUri = finalOut.absolutePath,
            renderStatus = renderStatus
        )

        // framesByNumber 已預載入；保留引用避免「預載入但完全未用」的誤解，
        // 若日後需要 frame-level metadata（例如 recipeSnapshotJson）可直接取用。
        @Suppress("UNUSED_VARIABLE")
        val frameRow = framesByNumber[photo.frameNumber]

        return if (renderStatus == DevelopmentStatusPolicy.FRAME_DEVELOPED_FAST) {
            FrameOutcome.SUCCESS_FAST
        } else {
            FrameOutcome.SUCCESS
        }
    }
}

// ── Progress state ───────────────────────────────────────────────────────────────────────

data class BatchProgressState(
    val rollId: String,
    val state: BatchState,
    val totalFrames: Int = 0,
    val completedFrames: Int = 0,
    val failedFrames: Int = 0,
    val lastMessage: String = "",
    /** M1-C：至少一格降級為 FAST，UI 應顯示「品質降級」而非「完整光譜顯影」。 */
    val fastFallback: Boolean = false,
) {
    enum class BatchState {
        PENDING, RUNNING, PAUSED, COMPLETED, FAILED, CANCELLED, UNKNOWN
    }

    val isTerminal: Boolean
        get() = state in listOf(BatchState.COMPLETED, BatchState.FAILED, BatchState.CANCELLED)

    val progressFraction: Float
        get() = if (totalFrames == 0) 0f else completedFrames.toFloat() / totalFrames

    companion object {
        fun fromWorkInfo(info: androidx.work.WorkInfo, rollId: String): BatchProgressState {
            val state = when (info.state) {
                androidx.work.WorkInfo.State.ENQUEUED  -> BatchState.PENDING
                androidx.work.WorkInfo.State.RUNNING   -> BatchState.RUNNING
                androidx.work.WorkInfo.State.BLOCKED   -> BatchState.PAUSED
                androidx.work.WorkInfo.State.SUCCEEDED -> BatchState.COMPLETED
                androidx.work.WorkInfo.State.FAILED    -> BatchState.FAILED
                androidx.work.WorkInfo.State.CANCELLED -> BatchState.CANCELLED
                else -> BatchState.UNKNOWN
            }
            val progress = info.progress
            return BatchProgressState(
                rollId = rollId,
                state = state,
                totalFrames = progress.getInt(CoroutineWorkerCompat.PROGRESS_TOTAL, 0),
                completedFrames = progress.getInt(CoroutineWorkerCompat.PROGRESS_DONE, 0),
                failedFrames = progress.getInt(CoroutineWorkerCompat.PROGRESS_FAILED, 0),
                lastMessage = progress.getString(CoroutineWorkerCompat.PROGRESS_STATE) ?: "",
                fastFallback = progress.getBoolean(CoroutineWorkerCompat.PROGRESS_FAST, false) ||
                    info.outputData.getBoolean(CoroutineWorkerCompat.PROGRESS_FAST, false)
            )
        }
    }
}
