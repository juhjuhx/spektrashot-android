package com.spektrashoot.app.ui.filmbody

import com.spektrashoot.app.model.FilmStockCatalogue

/**
 * G2：機身／畫幅／底片三分離的守門政策（純邏輯，JVM 可測）。
 *
 * 規則：
 * 1. 已裝卷（rollLoaded）＝ 已拍／已曝光卷的底片、片幅、畫幅都已凍結。
 *    任何試圖改動底片、畫幅、機身的操作都必須被擋下並給出可讀原因，
 *    絕不靜默替換，也絕不回頭改寫已拍卷。
 * 2. 直出模式（DIRECT）才允許自由更換。
 * 3. 底片 id 比對直接沿用 G1 的 canonical 契約
 *    （[R5StockGuardPolicy.decide] → FilmStockCatalogue.canonicalIdOrSelf），
 *    本檔不另建對照表、不維護第二套 id 空間。
 */
object FilmStockGuardPolicy {

    /** 畫幅（ASPECT）在已裝卷時被鎖；訊息與 BodyDefaultsPolicy 對齊。 */
    const val ASPECT_LOCKED_MESSAGE = BodyDefaultsPolicy.ROLL_LOCKED_MESSAGE

    /** 底片（STOCK）在已裝卷時被鎖。 */
    const val STOCK_LOCKED_MESSAGE = R5StockGuardPolicy.ROLL_LOCKED_MESSAGE

    /** 機身（BODY）在已裝卷時被鎖。 */
    const val BODY_LOCKED_MESSAGE = BodyDefaultsPolicy.ROLL_LOCKED_MESSAGE

    fun aspectLockedByRoll(rollLoaded: Boolean): Boolean = rollLoaded

    fun stockLockedByRoll(rollLoaded: Boolean): Boolean = rollLoaded

    fun bodyLockedByRoll(rollLoaded: Boolean): Boolean = rollLoaded

    /** 面板開啟決策：已裝卷時哪個面板必須顯示鎖定原因（而不是靜默無反應）。 */
    fun panelLockReason(panel: String, rollLoaded: Boolean): String? {
        if (!rollLoaded) return null
        return when (panel) {
            "ASPECT" -> ASPECT_LOCKED_MESSAGE
            "STOCK" -> STOCK_LOCKED_MESSAGE
            "BODY" -> BODY_LOCKED_MESSAGE
            else -> null
        }
    }

    /**
     * 畫幅變更的完整決策（UI 呼叫前必經）。rollLoaded 為真時一律 BLOCK，
     * 呼叫端顯示 [ASPECT_LOCKED_MESSAGE]，不得呼叫 VM.setOutputAspectRatio。
     */
    fun aspectChangeDecision(rollLoaded: Boolean): GuardDecision =
        if (rollLoaded) GuardDecision.BLOCK else GuardDecision.ALLOW

    /**
     * 底片變更決策：委派 G1 的 [R5StockGuardPolicy.decide]，
     * 因此 legacy id（fuji_c200）與 canonical id（fujifilm_c200）視為同款。
     * 直出模式一律 ALLOW；已裝卷時只允許同一款底片。
     */
    fun stockChangeDecision(
        rollLoaded: Boolean,
        loadedFilmStock: String?,
        requestedPresetId: String?
    ): GuardDecision {
        if (!rollLoaded) return GuardDecision.ALLOW
        val requested = requestedPresetId ?: return GuardDecision.BLOCK
        return when (R5StockGuardPolicy.decide(rollLoaded, loadedFilmStock, requested)) {
            StockChangeDecision.ALLOW -> GuardDecision.ALLOW
            StockChangeDecision.BLOCK_ROLL_LOCKED -> GuardDecision.BLOCK
        }
    }

    /** 兩 id 是否同一款（legacy alias 正規化後）。 */
    fun sameStock(loadedFilmStock: String?, requestedId: String): Boolean =
        loadedFilmStock != null &&
            FilmStockCatalogue.canonicalIdOrSelf(loadedFilmStock) ==
            FilmStockCatalogue.canonicalIdOrSelf(requestedId)

    /** 同一面板同時只開一個（單層契約）；回傳 null 表示全部收起。 */
    fun nextPanel(current: String?, requested: String?): String? =
        if (requested == null) null else if (current == requested) null else requested

    enum class GuardDecision { ALLOW, BLOCK }
}
