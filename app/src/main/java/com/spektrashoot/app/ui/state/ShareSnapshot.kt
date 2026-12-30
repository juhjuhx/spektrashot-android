package com.spektrashoot.app.ui.state

/**
 * B02b — 分享按鈕瞬間在 main thread 凍結的不可變快照。
 *
 * 按下分享時即在 main thread 選定來源並凍結；之後所有非同步路徑（cache
 * encode 完成回 main）只讀 snapshot，不重讀可變 state。若現行 state 與
 * snapshot 不再相符（A→B 換圖、r1→r2 改配方、showOriginal 切換、
 * preview 被重算），則視為 stale，取消並清理本 snapshot 產生的 temp，
 * 不啟動 chooser、不分享舊 A。
 *
 * B02b rework：SAVED_EXPORT 會把當下 resolve 出的 [SavedExportRef] 凍結在
 * [savedExport]，讓 dispatch 不再重讀 live state，snapshot 自足；rendition
 * 世代（[renditionGeneration]）讓 showOriginal 的 true→false→true 迴轉也能
 * 被偵測為 stale。
 */
data class ShareSnapshot(
    /** 單一分享操作的單調序號，用於 temp 檔歸屬與 stale 判定。 */
    val opId: Long,
    /** 分享時當前照片的 id。 */
    val photoId: String,
    /** 分享時當前照片的 sourceKey。 */
    val sourceKey: String,
    /** ORIGINAL（原片）或 RENDERED（成片）。 */
    val rendition: Rendition,
    /** 按鈕瞬間的 canonical recipe digest（用於偵測 r1→r2 漂移）。 */
    val recipeDigest: String,
    /** 按鈕瞬間的 preview generation（用於偵測 preview 被重算）。 */
    val previewGeneration: Int,
    /** 按鈕瞬間選定的來源種類。 */
    val sourceType: ShareSourceType,
    /** SAVED_EXPORT 時凍結的 ref（只有 SAVED_EXPORT 時非 null）；其餘為 null。 */
    val savedExport: SavedExportRef? = null,
    /** showOriginal 變更世代（true→false→true 迴轉也能判定 stale）。 */
    val renditionGeneration: Int = 0,
)

/** 按鈕瞬間選定的分享來源種類。 */
enum class ShareSourceType {
    /** 分享 durable MediaStore 匯出（SavedExportRef）。 */
    SAVED_EXPORT,
    /** 分享當前 previewBitmap（cache JPEG re-encode）。 */
    PREVIEW_BITMAP,
    /** 分享當前原檔（ORIGINAL 的 originalFile）。 */
    ORIGINAL_FILE,
    /** 沒有可分享來源（None，toast）。 */
    NONE,
}
