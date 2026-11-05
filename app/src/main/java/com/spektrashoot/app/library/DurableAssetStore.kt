package com.spektrashoot.app.library

import java.io.File

/**
 * R9.1 / P0-02 — 持久化結果（純 Kotlin，可 JVM 單元測試）。
 *
 * 過去 `FilmRollUseCase.persistAsset()` 只回傳 `File?`：外部 Pictures 目錄
 * 不可用、複製失敗、長度不符時「回傳來源」與「成功回傳永久檔」無法區分，
 * 呼叫端因此把 cacheDir 路徑當永久成功寫進 Room。清 cache 後整卷原圖消失。
 *
 * 這裡把結果顯式化：只有 [Success] 可以被 Frame Commit 寫入 DB；
 * [Failure] 一定帶原因與可重試來源，呼叫端必須中止 commit 並顯示錯誤。
 */
sealed class DurableSaveResult {
    /** 已驗證：檔案存在、非空、長度與來源一致、且不在 cacheDir 之下。 */
    data class Success(val file: File) : DurableSaveResult()

    /** 明確失敗。recoverableSource 保留供重試／RecentPhoto 參考，絕不刪除。 */
    data class Failure(
        val reason: String,
        val recoverableSource: File? = null
    ) : DurableSaveResult()
}

/**
 * R9.1 / P0-02 — 統一的原圖持久化入口。
 *
 * 不變式（GrapheneOS/Camera ImageSaver 的「durable save THEN Frame Commit」
 * 概念，selective port；見 docs/R9_UPSTREAM_LEDGER.md）：
 *  1. 絕不把 cacheDir 檔案回報成 [DurableSaveResult.Success]；
 *  2. 每一個 [DurableSaveResult.Success] 的檔案都經過存在 / 非空 / 長度 /
 *     非 cache 路徑四項驗證；
 *  3. 任何失敗回 [DurableSaveResult.Failure]，保留來源、刪除半成品；
 *  4. 已經在持久位置（非 cache）的檔案直接通過，不重複複製；
 *  5. .dng 副檔名由 [CaptureAssetPolicy.persistentName] 保留。
 *
 * 純 Kotlin：不碰 [android.content.Context]，由 [FilmRollUseCase] 傳入
 * `cacheDir` 與 `getExternalFilesDir(Environment.DIRECTORY_PICTURES)`。
 */
object DurableAssetStore {

    const val REASON_SOURCE_NULL = "SOURCE_NULL"
    const val REASON_SOURCE_MISSING = "SOURCE_MISSING_OR_EMPTY"
    const val REASON_EXTERNAL_UNAVAILABLE = "EXTERNAL_PICTURES_UNAVAILABLE"
    const val REASON_COPY_FAILED = "DURABLE_COPY_FAILED"
    const val REASON_VERIFY_FAILED = "DURABLE_VERIFY_FAILED"

    /**
     * 將 [source] 持久化到 [externalPicturesRoot] 下的 app 專屬目錄。
     *
     * @param source 拍攝／匯入的來源檔（可能位於 cacheDir）
     * @param cacheRoot 應用 cacheDir，用來判定「可清除」路徑
     * @param externalPicturesRoot getExternalFilesDir(DIRECTORY_PICTURES)，可為 null
     * @param role "orig" / "proc"，避免同一張照片兩者互相覆蓋
     * @param stamp 穩定檔名的時間戳（測試可注入以驗證可重現性）
     */
    fun save(
        source: File?,
        cacheRoot: File,
        externalPicturesRoot: File?,
        role: String = "orig",
        stamp: Long = System.currentTimeMillis()
    ): DurableSaveResult {
        if (source == null) return DurableSaveResult.Failure(REASON_SOURCE_NULL)
        if (!source.exists() || source.length() <= 0L) {
            return DurableSaveResult.Failure(REASON_SOURCE_MISSING, source)
        }

        // 已在持久位置：直接通過（不重複複製，也不改寫既有路徑）。
        if (!CaptureAssetPolicy.isUnderCache(source, cacheRoot)) {
            return DurableSaveResult.Success(source)
        }

        val picturesRoot = externalPicturesRoot
            ?: return DurableSaveResult.Failure(REASON_EXTERNAL_UNAVAILABLE, source)

        var target: File? = null
        return try {
            target = CaptureAssetPolicy.resolveTarget(picturesRoot, source, stamp, role)
            val parent = target.parentFile
            if (parent != null && !parent.exists() && !parent.mkdirs()) {
                return DurableSaveResult.Failure(
                    "$REASON_COPY_FAILED: cannot create ${parent.name}", source
                )
            }
            source.copyTo(target, overwrite = true)

            // 驗證：存在、非空、長度一致、不在 cache 之下。
            val verified = target.exists() &&
                target.length() > 0L &&
                target.length() == source.length() &&
                !CaptureAssetPolicy.isUnderCache(target, cacheRoot)
            if (verified) {
                DurableSaveResult.Success(target)
            } else {
                deletePartial(target)
                DurableSaveResult.Failure(REASON_VERIFY_FAILED, source)
            }
        } catch (e: Throwable) {
            target?.let { deletePartial(it) }
            DurableSaveResult.Failure(
                "$REASON_COPY_FAILED: ${e.javaClass.simpleName}: ${e.message ?: "unknown"}",
                source
            )
        }
    }

    /** 失敗時清掉可能被誤認成已提交資產的半成品；來源檔永遠不刪。 */
    private fun deletePartial(target: File) {
        try {
            if (target.exists()) target.delete()
        } catch (_: Throwable) {
            // 清理失敗不改變已判定的 Failure 結果。
        }
    }

    /**
     * Frame Commit 前的最後一道閘門：只有通過的檔案才能寫入 Room。
     * FilmRollUseCase 在 addPhotoToRoll 之前呼叫，杜絕「不存在的 URI」。
     */
    fun isValidDurableAsset(file: File?, cacheRoot: File): Boolean =
        file != null &&
            file.exists() &&
            file.length() > 0L &&
            !CaptureAssetPolicy.isUnderCache(file, cacheRoot)

    /**
     * R9.1 / P0-02 的單一決策點：只有 [DurableSaveResult.Success] 且檔案通過
     * [isValidDurableAsset] 才允許 Frame Commit。
     *
     * 這條函式把「不得把 cacheDir / 不完整 / 不存在的 Asset URI 寫入 Room」
     * 變成可 JVM 測試的不變式，而不是散落在 UseCase 各處的隱含假設。
     */
    fun canCommit(result: DurableSaveResult, cacheRoot: File): Boolean =
        result is DurableSaveResult.Success &&
            isValidDurableAsset(result.file, cacheRoot)
}
