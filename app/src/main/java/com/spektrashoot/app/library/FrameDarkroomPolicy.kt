package com.spektrashoot.app.library

import java.io.File

/**
 * R9.1 / P0-03 — Roll Frame → Darkroom 的誠實映射政策（純 Kotlin，可 JVM 測）。
 *
 * 實機回報：MainActivity.RollDetailScreen.onOpenFrame 原本只是一行 TODO
 * 錯誤訊息；點開一格無法進暗房，更無法把編輯後的成片存回原卷。
 *
 * 這個政策只負責「從 PhotoEntity 的欄位」決定：
 *  1. 是否真的有可讀的原始檔（沒有就誠實失敗，不開假格子）。
 *  2. 是否已有成片（有 → 續編，顯示成片；無 → 顯示原圖）。
 *  3. Recipe Snapshot 是否可用（空白 → null，不偽造）。
 *  4. 是否能把成片存回原卷（必須隸屬某卷且有格號）。
 *  5. 存回需要一個真實、非空、已落盤的匯出檔。
 *
 * Android 端的位圖解碼、DurableAssetStore 持久化、Room commit 由
 * SpektraShotViewModel 負責；這裡不含任何 Android 依賴。
 */
object FrameDarkroomPolicy {

    const val REASON_MISSING_ID = "MISSING_PHOTO_ID"
    const val REASON_NO_SOURCE = "NO_VALID_ORIGINAL_ASSET"
    const val SAVE_BACK_STATUS = "developed"

    /** 只放 PhotoEntity 會用到的欄位，避免把 Room entity 拖進純政策。 */
    data class FrameRef(
        val photoId: String,
        val rollId: String?,
        val frameNumber: Int,
        val originalPath: String?,
        val processedPath: String?,
        val recipeSnapshotJson: String?
    )

    sealed class OpenResult {
        data class Ready(
            val originalFile: File,
            val processedFile: File?,
            val recipeSnapshotJson: String?,
            val canSaveBack: Boolean,
            val reopeningEditedPhoto: Boolean
        ) : OpenResult()
        data class Failure(val reason: String) : OpenResult()
    }

    /** 存回原卷的目標（交給 FilmRollRepository.commitDevelopedFrame）。 */
    data class SaveBack(
        val rollId: String,
        val frameNumber: Int,
        val processedUri: String,
        val status: String
    )

    private fun usable(path: String?): File? {
        if (path.isNullOrBlank()) return null
        return try {
            val f = File(path)
            if (f.exists() && f.isFile && f.length() > 0L) f else null
        } catch (_: Throwable) {
            null
        }
    }

    fun resolve(frame: FrameRef): OpenResult {
        if (frame.photoId.isBlank()) return OpenResult.Failure(REASON_MISSING_ID)
        val original = usable(frame.originalPath)
            ?: return OpenResult.Failure(REASON_NO_SOURCE)
        val processed = usable(frame.processedPath)
        val canSaveBack = !frame.rollId.isNullOrBlank() && frame.frameNumber > 0
        return OpenResult.Ready(
            originalFile = original,
            processedFile = processed,
            recipeSnapshotJson = frame.recipeSnapshotJson?.takeIf { it.isNotBlank() },
            canSaveBack = canSaveBack,
            reopeningEditedPhoto = processed != null
        )
    }

    /** 暗房初次顯示的圖：續編用成片，首次開用原圖。 */
    fun displayPath(result: OpenResult.Ready): String =
        (result.processedFile ?: result.originalFile).absolutePath

    /**
     * 存回前的最後一道閘門：必須是真的非空匯出檔 + 真的隸屬卷/格號。
     * 回傳 null 代表「不可存回」，呼叫端不得寫入 Room。
     */
    fun saveBackFor(frame: FrameRef, exportFile: File): SaveBack? {
        val rollId = frame.rollId?.takeIf { it.isNotBlank() } ?: return null
        if (frame.frameNumber <= 0) return null
        val valid = try {
            exportFile.exists() && exportFile.isFile && exportFile.length() > 0L
        } catch (_: Throwable) {
            false
        }
        if (!valid) return null
        return SaveBack(rollId, frame.frameNumber, exportFile.absolutePath, SAVE_BACK_STATUS)
    }
}
