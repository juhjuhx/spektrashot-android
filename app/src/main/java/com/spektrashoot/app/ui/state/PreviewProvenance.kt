package com.spektrashoot.app.ui.state

import com.spektrashoot.app.finish.PostPrintTone

/**
 * B02b review2 — native 基底 preview 的身份。
 *
 * [baseRecipeDigest] 刻意排除 `postPrintToneJson`：tone 是顯示域後處理，
 * 同一張 native 基底可以對應多個 tone 版本。只有照片、來源與不含 tone 的
 * 基底配方都相符時，後續 tone 結果才有資格成為 shareable preview。
 */
data class BasePreviewIdentity(
    val photoId: String,
    val sourceKey: String,
    val baseRecipeDigest: String,
)

/**
 * 一次 tone 計算的請求身份：世代、完成後應對應的 full digest、
 * 當時對应的 base digest，以及 tone 本身。
 *
 * [targetBaseDigest] 用於拒絕「舊 native base 套上新 tone 後以新配方 digest 發布」：
 * 非 tone 配方變更（reprocess 尚未完成）時 base provenance 仍是舊的，
 * 此時即使 full digest 相符也不得發布。
 */
data class ToneRequest(
    val generation: Int,
    val targetFullDigest: String,
    val targetBaseDigest: String,
    val tone: PostPrintTone,
)

/**
 * B02b review2 — preview 的兩段式 provenance 狀態機（純 Kotlin，JVM 可測）。
 *
 * 問題：Post-Print Tone 是非同步的；若把 base bitmap 先綁上完整 recipe digest，
 * 使用者可能在 tone 完成前分享到未套 tone 的畫面；若 tone 完成後沿用 base 的
 * identity，分享又會因 digest 不匹配而失效。
 *
 * 契約：
 * 1. [onBase] 只記錄 native 基底（photoId + sourceKey + 不含 tone 的 base digest），
 *    絕不發布可分享 preview。
 * 2. [onToneRequested] 同步撤銷舊的 shareable preview，避免計算期間分享 base 或舊 tone。
 * 3. [onToneSuccess] 僅在世代、base identity、full digest 三者都仍與當前請求相符時，
 *    發布 `PreviewIdentity(photoId, sourceKey, fullDigest)`。
 * 4. 任何晚到 (舊世代) 或失敗的 callback 都不能發布、也不能覆蓋較新的成功結果。
 * 5. [clear] 在換圖 / retake / clearPreview 時全清，不殘留舊照片的 shareable。
 *
 * 方法以 `@Synchronized` 保護：背景執行緒會 callback，主執行緒同時可能 freeze
 * share snapshot 或切換照片。
 */
class PreviewProvenance {

    /** 最近一次 native 基底身份；未經 tone 成功前不可分享。 */
    @Volatile
    var base: BasePreviewIdentity? = null
        private set

    /** 唯一可分享的 preview 身份；null 代表目前沒有任何可分享 preview。 */
    @Volatile
    var shareable: PreviewIdentity? = null
        private set

    /** 尚在計算中的 tone 請求；成功或失敗後清除/失效。 */
    @Volatile
    var pendingTone: ToneRequest? = null
        private set

    @Volatile
    private var currentGeneration: Int = -1

    /**
     * 新的 native 基底到達。任一識別欄位為 null 時視為沒有基底；
     * 無論如何都撤銷 shareable（tone 尚未成功）。
     */
    @Synchronized
    fun onBase(
        photoId: String?,
        sourceKey: String?,
        baseDigest: String?,
        generation: Int,
    ) {
        base = if (photoId != null && sourceKey != null && baseDigest != null) {
            BasePreviewIdentity(
                photoId = photoId,
                sourceKey = sourceKey,
                baseRecipeDigest = baseDigest,
            )
        } else {
            null
        }
        currentGeneration = generation
        pendingTone = null
        shareable = null
    }

    /**
     * tone 計算開始：同步撤銷先前可分享的 preview，並記錄本次請求的世代、
     * 目標 full digest 與 tone。計算完成前 freeze snapshot 必須得到 None。
     */
    @Synchronized
    fun onToneRequested(
        generation: Int,
        targetFullDigest: String,
        targetBaseDigest: String,
        tone: PostPrintTone,
    ) {
        currentGeneration = generation
        pendingTone = ToneRequest(
            generation = generation,
            targetFullDigest = targetFullDigest,
            targetBaseDigest = targetBaseDigest,
            tone = tone,
        )
        shareable = null
    }

    /**
     * tone 計算成功。只有當世代仍是最新、基底仍相符、且 full digest 等於本次
     * 請求的目標時才發布 shareable preview；其餘（late / 舊 base / 錯誤 digest）
     * 一律丟棄且不改任何狀態。
     *
     * @return true 表示已發布本次 shareable；false 表示被丟棄。
     */
    @Synchronized
    fun onToneSuccess(
        generation: Int,
        baseIdentity: BasePreviewIdentity?,
        fullDigest: String,
    ): Boolean {
        val currentBase = base
        val request = pendingTone
        if (generation != currentGeneration) return false
        if (request == null || request.generation != generation) return false
        if (currentBase == null || baseIdentity != currentBase) return false
        // A-B1: 舊 base（非 tone 配方已變更）不得套上 tone 後以新 full digest 發布。
        if (currentBase.baseRecipeDigest != request.targetBaseDigest) return false
        if (fullDigest != request.targetFullDigest) return false
        shareable = PreviewIdentity(
            photoId = currentBase.photoId,
            sourceKey = currentBase.sourceKey,
            recipeDigest = fullDigest,
        )
        return true
    }

    /**
     * tone 計算失敗（包含 renderer throw／回傳 base）。當前世代失敗時撤銷
     * shareable 並使該請求失效；晚到的舊世代失敗不得動到新狀態。
     *
     * @return true 表示這是當前世代的失敗並已處理。
     */
    @Synchronized
    fun onToneFailure(generation: Int): Boolean {
        if (generation != currentGeneration) return false
        shareable = null
        pendingTone = null
        return true
    }

    /** 立即撤銷可分享 preview（tone 編輯當下同步呼叫，計算期間不留舊結果）。 */
    @Synchronized
    fun revokeShareable() {
        shareable = null
    }

    /**
     * B02b review2 A-B1：非 tone 配方變更時，舊 native 基底立即失去 provenance。
     * 在重新渲染的新基底（[onBase]）到達前，任何 tone 請求或晚到 callback 都不得發布。
     */
    @Synchronized
    fun invalidateBase() {
        base = null
        shareable = null
        pendingTone = null
        currentGeneration = -1
    }

    /** 換圖 / retake / clearPreview：基底、可分享身份、待處理 tone 全部清除。 */
    @Synchronized
    fun clear() {
        base = null
        shareable = null
        pendingTone = null
        currentGeneration = -1
    }
}
