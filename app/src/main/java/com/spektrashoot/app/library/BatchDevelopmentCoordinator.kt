package com.spektrashoot.app.library

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Environment
import android.util.Log
import androidx.work.*
import androidx.work.ListenableWorker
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
/** Persistent output directory for developed frames (NOT cacheDir — survives cache trim). */
private fun developmentOutputDir(context: Context): File {
    val root = context.getExternalFilesDir(Environment.DIRECTORY_PICTURES)
        ?: context.cacheDir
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
     * Observe progress for a roll. Emits [BatchProgressState] every 500 ms
     * until the work reaches a terminal state.
     */
    fun observeProgress(rollId: String): Flow<BatchProgressState> = flow {
        val wm = WorkManager.getInstance(context)
        val workName = WORK_TAG_PREFIX + rollId
        while (true) {
            val infos = wm.getWorkInfosForUniqueWork(workName).get()
            val info = infos.firstOrNull()
            if (info != null) {
                val state = BatchProgressState.fromWorkInfo(info, rollId)
                emit(state)
                if (state.isTerminal) return@flow
            }
            delay(500)
        }
    }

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
    }

    override suspend fun doWork(): ListenableWorker.Result {
        val rollId = inputData.getString("rollId")
            ?: return ListenableWorker.Result.failure(
                Data.Builder().putString("error", "missing rollId").build()
            )
        val recipeId  = inputData.getString("recipeId") ?: ""

        Log.i(TAG, "doWork: roll=$rollId recipeId=$recipeId")

        val db       = FilmRollDatabase.getInstance(applicationContext)
        val repo     = FilmRollRepository(db)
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
        val pending = photos.filter {
            it.renderStatus != "developed"
        }
        val total      = photos.size
        val alreadyDone = total - pending.size

        Log.i(TAG, "doWork: total=$total alreadyDone=$alreadyDone pending=${pending.size}")

        if (pending.isEmpty()) {
            repo.completeDevelopment(rollId)
            val out = Data.Builder()
                .putInt(PROGRESS_TOTAL, total)
                .putInt(PROGRESS_DONE, total)
                .putInt(PROGRESS_FAILED, 0)
                .putString(PROGRESS_STATE, "completed")
                .build()
            setProgress(out)
            return ListenableWorker.Result.success(out)
        }

        // Transition roll to DEVELOPING
        repo.startDevelopment(rollId, recipeId)

        val renderCoordinator = RenderCoordinator(applicationContext)

        var failed    = 0
        var completed = alreadyDone
        var anyFastFallback = false

        for (photo in pending) {
            if (isStopped) {
                Log.w(TAG, "doWork: isStopped=true, suspending at frame ${photo.frameNumber}; " +
                    "completed frames preserved, remaining frames recoverable on restart")
                return ListenableWorker.Result.retry()
            }

            val sourcePath = photo.originalAssetUri
            if (sourcePath.isNullOrBlank()) {
                Log.w(TAG, "frame ${photo.frameNumber}: no originalAssetUri; marking failed")
                repo.updateFrameRenderStatus(rollId, photo.frameNumber, "failed")
                failed++
                continue
            }

            val sourceFile = File(sourcePath)
            if (!sourceFile.exists() || !sourceFile.canRead()) {
                Log.w(TAG, "frame ${photo.frameNumber}: source unreadable ($sourcePath); marking failed")
                repo.updateFrameRenderStatus(rollId, photo.frameNumber, "failed")
                failed++
                continue
            }

            // Per-frame unique temp output path — never overwrite the original JPEG.
            val tempOut = File(
                developmentOutputDir(applicationContext),
                "tmp_${rollId}_f${photo.frameNumber}_${UUID.randomUUID()}.jpg"
            )

            repo.updateFrameRenderStatus(rollId, photo.frameNumber, "developing")

            setProgress(
                Data.Builder()
                    .putInt(PROGRESS_TOTAL, total)
                    .putInt(PROGRESS_DONE, completed)
                    .putInt(PROGRESS_FAILED, failed)
                    .putString(PROGRESS_STATE, "developing_frame_${photo.frameNumber}")
                    .build()
            )

            // ── Real Native spectral render per frame (TASK 2/3) ──
            val result = renderCoordinator.renderExportAwait(sourceFile, recipe, tempOut)

            // If the coroutine was cancelled during render, the adapter drops the result;
            // suspendCancellableCoroutine will throw CancellationException here.
            if (!result.success) {
                Log.w(TAG, "frame ${photo.frameNumber}: native render failed: ${result.error ?: "unknown"}")
                // SPECTRAL failure must NOT be silently marked as success.
                repo.updateFrameRenderStatus(rollId, photo.frameNumber, "failed")
                failed++
                tempOut.deleteRecursively()
                continue
            }

            // FAST fallback detection: SPECTRAL requested but engine/tier downgraded.
            // Record different engine + status metadata; do NOT claim SPECTRAL_FULL success.
            if (recipe.engineType == EngineType.SPECTRAL &&
                (result.engine != EngineType.SPECTRAL || result.tier != RenderCoordinator.RenderTier.SPECTRAL_FULL)) {
                anyFastFallback = true
                Log.w(TAG, "frame ${photo.frameNumber}: FAST fallback used (engine=${result.engine} tier=${result.tier}); " +
                    "NOT recorded as SPECTRAL_FULL")
            }

            // Verify JPEG non-empty and decodable.
            if (tempOut.length() == 0L) {
                Log.w(TAG, "frame ${photo.frameNumber}: output JPEG is empty; marking failed")
                repo.updateFrameRenderStatus(rollId, photo.frameNumber, "failed")
                failed++
                tempOut.deleteRecursively()
                continue
            }

            val decoded = BitmapFactory.decodeFile(tempOut.absolutePath)
            if (decoded == null) {
                Log.w(TAG, "frame ${photo.frameNumber}: output JPEG undecodable; marking failed")
                repo.updateFrameRenderStatus(rollId, photo.frameNumber, "failed")
                failed++
                tempOut.deleteRecursively()
                continue
            }
            decoded.recycle()

            // ── Output Composition (border / date / edge / crop) ──
            // Applied AFTER native spectral render, non-destructively on the result bitmap.
            val finalOut = File(
                developmentOutputDir(applicationContext),
                "${rollId}_frame_${photo.frameNumber}.jpg"
            )

            var composedOk = true
            if (recipe.filmEdge || recipe.dateImprint ||
                recipe.borderStyle != "none" || recipe.frameNumberOverlay ||
                OutputComposition.presetForRecipe(recipe) != OutputComposition.FilmFormatPreset.STOCK) {
                try {
                    val sourceBmp = BitmapFactory.decodeFile(tempOut.absolutePath)
                    if (sourceBmp != null) {
                        val composed = OutputComposition.compose(
                            source = sourceBmp,
                            recipe = recipe,
                            captureTimeMs = photo.captureTimestamp,
                            frameNumber = photo.frameNumber
                        )
                        FileOutputStream(finalOut).use { out ->
                            composed.compress(Bitmap.CompressFormat.JPEG, 95, out)
                        }
                        if (composed !== sourceBmp) sourceBmp.recycle()
                        composed.recycle()
                    } else {
                        composedOk = false
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "frame ${photo.frameNumber}: output composition failed: ${e.message}", e)
                    composedOk = false
                }
            }

            if (!composedOk) {
                // Fallback: move the raw native output as-is.
                tempOut.renameTo(finalOut)
                tempOut.deleteRecursively()
            } else {
                tempOut.deleteRecursively()
            }

            if (!finalOut.exists() || finalOut.length() == 0L) {
                Log.w(TAG, "frame ${photo.frameNumber}: final output missing/empty; marking failed")
                repo.updateFrameRenderStatus(rollId, photo.frameNumber, "failed")
                failed++
                finalOut.deleteRecursively()
                continue
            }

            // ── Room transaction: persist output URI + developed status ──
            val relPath = finalOut.absolutePath
            repo.updateFrameRenderStatus(rollId, photo.frameNumber, "developed")

            // Update PhotoEntity.processedAssetUri (REPLACE via insertPhoto)
            val updatedPhoto = photo.copy(
                processedAssetUri = relPath,
                renderStatus = "developed"
            )
            db.filmRollDao().insertPhoto(updatedPhoto)

            // Update RollFrameEntity.processedAssetReference + renderStatus
            val frames = repo.getFramesByRoll(rollId)
            val matchingFrame = frames.find { it.frameNumber == photo.frameNumber }
            matchingFrame?.let { frame ->
                db.filmRollDao().insertFrame(
                    frame.copy(
                        processedAssetReference = relPath,
                        renderStatus = "developed"
                    )
                )
            }

            completed++

            setProgress(
                Data.Builder()
                    .putInt(PROGRESS_TOTAL, total)
                    .putInt(PROGRESS_DONE, completed)
                    .putInt(PROGRESS_FAILED, failed)
                    .putString(PROGRESS_STATE, "in_progress")
                    .build()
            )
            Log.d(TAG, "frame ${photo.frameNumber} developed ($completed/$total)")
        }

        // ── Roll status: truthful, not fake-success ──
        val newlyDeveloped = completed - alreadyDone
        val newStatus = when {
            failed == 0 && newlyDeveloped > 0 -> FilmRollStatus.DEVELOPED
            failed == 0 && newlyDeveloped == 0 -> FilmRollStatus.DEVELOPED // all were already done
            newlyDeveloped > 0 -> FilmRollStatus.PARTIALLY_DEVELOPED
            else -> FilmRollStatus.ERROR
        }

        when (newStatus) {
            FilmRollStatus.DEVELOPED -> {
                repo.completeDevelopment(rollId)
                Log.i(TAG, "doWork: roll $rollId fully DEVELOPED (completed=$completed failed=$failed)")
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

        val finalState = when (newStatus) {
            FilmRollStatus.DEVELOPED -> "completed"
            FilmRollStatus.PARTIALLY_DEVELOPED -> "partially_completed"
            else -> "failed"
        }

        val out = Data.Builder()
            .putInt(PROGRESS_TOTAL, total)
            .putInt(PROGRESS_DONE, completed)
            .putInt(PROGRESS_FAILED, failed)
            .putString(PROGRESS_STATE, finalState)
            .putBoolean("fastFallback", anyFastFallback)
            .build()

        return when (newStatus) {
            FilmRollStatus.ERROR -> ListenableWorker.Result.failure(out)
            else -> ListenableWorker.Result.success(out)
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
                lastMessage = progress.getString(CoroutineWorkerCompat.PROGRESS_STATE) ?: ""
            )
        }
    }
}
