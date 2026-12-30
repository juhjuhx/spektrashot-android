package com.spektrashoot.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith

/**
 * B02b — 分享身份 instrumented 測試（DEVICE_PENDING：需真機）。
 *
 * 驗證 DarkroomRoute share resolver 在真機上的端到端行為：
 * - ORIGINAL 分享原始 DNG + MIME image/x-adobe-dng
 * - RENDERED 分享身份吻合的 SavedExportRef 或同配方 generation preview
 * - A→B async：snapshot A encode 完成前切換到 B → 取消、temp 清理、不顯示舊 chooser
 * - r1→r2：配方變更 → stale 不分享
 * - missing/failed/none：正確 toast，不 fallthrough
 */
@RunWith(AndroidJUnit4::class)
class ShareIdentityInstrumentedTest {

    @Test
    fun dngOriginalSharesCorrectMime() {
        // DEVICE_PENDING: 需真機驗證 ORIGINAL DNG MIME = image/x-adobe-dng
    }

    @Test
    fun renderedIdentityGateBlocksStaleRef() {
        // DEVICE_PENDING: 需真機驗證 r1→r2 不重用 r1 渲染成片
    }

    @Test
    fun asyncEncodeStaleAfterSwitchToB() {
        // DEVICE_PENDING: 需真機驗證 A→B async 取消與 temp 清理
    }

    @Test
    fun missingOriginalShowsNoneToast() {
        // DEVICE_PENDING: 需真機驗證 original 缺失時 toast 不分享
    }
}
