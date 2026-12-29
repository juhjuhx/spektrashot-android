package com.spektrashoot.app.ui

/**
 * DOTS-12 — permission rationale / permanent-denial recovery and the one-time,
 * skippable first-run welcome. Pure Kotlin so the decisions can be unit-tested
 * on the JVM; [CameraRoute] only renders them.
 *
 * Rules:
 *  - First launch without camera permission shows a short rationale dialog
 *    (the user can press 允許 to get the system prompt, or 稍後 to dismiss).
 *  - After a denial, `shouldShowRequestPermissionRationale` decides: still
 *    explainable → ask again; no longer explainable → treat as permanently
 *    denied and offer the system app-settings screen plus a re-check action.
 *  - The welcome notice is informational and can always be skipped; it is
 *    never a blocking onboarding funnel and never delays the first shot.
 */
enum class PermissionDenialOutcome { ASK_AGAIN, PERMANENTLY_DENIED }

object PermissionOnboardingPolicy {
    const val PREFS_WELCOME_SEEN = "welcome_seen"

    const val RATIONALE_TITLE = "需要相機權限"
    const val RATIONALE_TEXT =
        "SpektraShot 需要相機權限才能即時取景、手動控制與拍攝底片。照片只會儲存在你的裝置上。"
    const val RATIONALE_CONFIRM = "允許"
    const val RATIONALE_LATER = "稍後"
    const val RATIONALE_LATER_MESSAGE = "未授予相機權限，取景與拍攝暫不可用"

    const val PERMANENT_TITLE = "相機權限已關閉"
    const val PERMANENT_TEXT =
        "你已拒絕相機權限。請到系統設定開啟相機權限，回到 SpektraShot 後即可取景拍攝。"
    const val OPEN_SETTINGS = "開啟系統設定"
    const val RECHECK = "已開啟，重新檢查"
    const val STILL_DENIED_MESSAGE = "尚未開啟相機權限"

    const val WELCOME_TITLE = "歡迎使用 SpektraShot"
    const val WELCOME_TEXT =
        "底片相機：選機身、選底片、直接拍或裝卷拍。此提示可略過，不影響第一次拍攝。"
    const val WELCOME_START = "開始拍攝"
    const val WELCOME_SKIP = "略過"

    /** Maps the Android denial signal to a single recovery action. */
    fun afterDenial(shouldShowRationale: Boolean): PermissionDenialOutcome =
        if (shouldShowRationale) PermissionDenialOutcome.ASK_AGAIN
        else PermissionDenialOutcome.PERMANENTLY_DENIED

    /** Welcome is shown once per install until either button (or dismiss) is used. */
    fun shouldShowWelcome(welcomeSeen: Boolean): Boolean = !welcomeSeen
}
