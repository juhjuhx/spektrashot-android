package com.spektrashoot.app.render

import android.util.Log
import com.spektrashoot.app.model.EngineType
import com.spektrashoot.app.model.FilmRecipe
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File

/**
 * R8.2 Task 2 — Cancellable suspend adapter around [RenderCoordinator.renderExport].
 *
 * [RenderCoordinator.renderExport] runs the render on its internal [renderExecutor] and
 * posts the result to the Main Handler via a callback. This adapter converts that
 * callback into a Kotlin coroutine so the Batch Development worker can await each
 * frame render sequentially with [isActive] cancellation awareness.
 *
 * Cancellation semantics (see ADR-004):
 * - Cancelling the coroutine prevents the result from being published to the worker,
 *   but does NOT stop the native executor work already in flight —
 *   RenderCoordinator has no true native cancellation (no spk_cancel / no abort token
 *   passed to SpectralEngine). This is a documented limitation, not a fake capability.
 * - A cancelled render must not publish a stale result; the worker checks
 *   [kotlinx.coroutines.CoroutineScope.isActive] before consuming [BatchExportResult].
 * - Output file + native resources cleanup is owned by the executor that started
 *   the work; see BatchDevelopmentCoordinator for per-frame temp-file handling.
 *
 * @param source  Source asset file (must exist and be readable before calling).
 * @param recipe  Development recipe (engineType must be SPECTRAL for spectral full).
 * @param target  Per-frame unique temp output path — never overwrite an existing original.
 */
data class BatchExportResult(
    val success: Boolean,
    val engine: EngineType,
    val tier: RenderCoordinator.RenderTier,
    val elapsedMs: Long,
    val error: String?
)

suspend fun RenderCoordinator.renderExportAwait(
    source: File,
    recipe: FilmRecipe,
    target: File
): BatchExportResult = suspendCancellableCoroutine { continuation ->
    val tag = "RenderExportAwait"
    if (!source.exists()) {
        val result = BatchExportResult(
            success = false,
            engine = EngineType.FAST,
            tier = RenderCoordinator.RenderTier.FAST,
            elapsedMs = 0L,
            error = "來源檔案不存在: ${source.path}"
        )
        continuation.resume(result, null)
        return@suspendCancellableCoroutine
    }

    renderExport(source, recipe, target) { success, actualEngine, elapsedMs, errorMsg, tier ->
        if (continuation.isActive) {
            val result = BatchExportResult(
                success = success,
                engine = actualEngine,
                tier = tier,
                elapsedMs = elapsedMs,
                error = errorMsg
            )
            continuation.resume(result, null)
        } else {
            Log.w(tag, "renderExport result dropped: coroutine cancelled; " +
                "target=$target engine=$actualEngine tier=$tier")
        }
    }
}
