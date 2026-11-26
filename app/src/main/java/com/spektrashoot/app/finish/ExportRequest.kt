package com.spektrashoot.app.finish

import com.spektrashoot.app.library.FrameDarkroomPolicy
import com.spektrashoot.app.model.FilmRecipe
import java.io.File

/**
 * RG-R99-01 — 不可變的匯出請求快照。
 *
 * 非同步匯出（RenderCoordinator.renderExport → 回呼 → saveFileToMediaStore →
 * 成片存回原卷）在提交時就必須把所有會影響輸出身份、命名與合成的資料凍結。
 * 回呼抵達時若重新讀取 ViewModel 的「目前」currentRecipe / currentRollPhotos /
 * darkroomFrameRef，使用者在等待期間切換照片、改配方或離開暗房，就會把 A 的
 * 成片誤標成 B 的來源、檔名或卷格。
 *
 * 這個型別是純 Kotlin（可 JVM 測），只保存提交瞬間的值；沒有任何 Android 依賴，
 * 也不會在回呼時重新推導欄位。[displayName] 在建構時一次算好，避免事後漂移。
 */
data class ExportRequest(
    val photoId: String,
    val sourceKey: String,
    val originalFile: File,
    val recipe: FilmRecipe,
    val frameRef: FrameDarkroomPolicy.FrameRef?,
    val frameNo: Int,
    val outputFile: File,
    val outputId: Long,
    val displayName: String,
) {
    companion object {
        /**
         * 在提交匯出前呼叫一次，之後整條非同步鏈都只使用回傳的快照。
         *
         * @param outputId 單調遞增的請求序號，用於產生不會與前一次匯出衝突的檔名。
         */
        fun freeze(
            photoId: String,
            sourceKey: String,
            originalFile: File,
            recipe: FilmRecipe,
            frameRef: FrameDarkroomPolicy.FrameRef?,
            frameNo: Int,
            outputFile: File,
            outputId: Long,
        ): ExportRequest = ExportRequest(
            photoId = photoId,
            sourceKey = sourceKey,
            originalFile = originalFile,
            recipe = recipe,
            frameRef = frameRef,
            frameNo = frameNo,
            outputFile = outputFile,
            outputId = outputId,
            displayName = "SpektraShot_${recipe.filmProfileId}_$outputId.jpg",
        )
    }
}
