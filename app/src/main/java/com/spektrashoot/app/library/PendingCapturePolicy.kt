package com.spektrashoot.app.library

import java.io.File

/**
 * B-05 — Pending Capture 持久區政策（純 Kotlin，可 JVM 測）。
 *
 * 缺陷：CameraManager 把 JPEG 寫進 `cacheDir/camera_captures`。當 Frame Commit
 * 被拒（目標卷滿 / 封存 / 消失 / SQLite rollback）或 process death 時，原圖
 * 只剩可清除的 cache → 使用者永久失去這張照片。
 *
 * 修復：Frame Commit **之前**，先用既有 [DurableAssetStore] 把原圖搬到
 * `PENDING_SUBDIR`（持久根目錄之下，不覆寫既有檔），並寫一份 `.pending.json`
 * metadata（frozen capture context、原因、可認領/可匯出）。之後：
 *  - Frame Commit 成功 → 該持久檔直接成為 Photo 的 originalAssetUri；
 *  - Frame Commit 失敗 / process death → 檔案與 metadata 仍在持久區；
 *  - [OrphanAssetPolicy.reconcile] 會掃到 Pending Capture → 標記為可恢復孤兒；
 *  - **不自動改投其他底片卷、不自動刪除未關聯原圖**。
 *
 * 本物件只做「檔名/子目錄/metadata 內容」決策，不碰 Context / Room / JNI。
 */
object PendingCapturePolicy {

    /** 相對於持久根目錄（getExternalFilesDir(PICTURES) 或 filesDir）的子目錄。 */
    const val PENDING_SUBDIR = "SpektraShot/pending_captures"
    const val METADATA_EXT = ".pending.json"

    fun metadataName(original: File): String = original.name + METADATA_EXT

    /**
     * Metadata 內容：足夠讓使用者後續認領（re-associate）或匯出，
     * 且明確標記「不得刪除」。所有字串都做 JSON escaping。
     */
    fun metadata(
        originalPath: String,
        sizeBytes: Long,
        photoId: String,
        mode: String,
        rollId: String?,
        recipeSignature: String,
        cameraId: String?,
        lensId: String?,
        capturedAtMs: Long,
        reason: String
    ): String {
        val sb = StringBuilder("{")
        sb.append("\"kind\":\"PENDING_CAPTURE\",")
        sb.append("\"originalPath\":").append(js(originalPath)).append(',')
        sb.append("\"fileName\":").append(js(File(originalPath).name)).append(',')
        sb.append("\"sizeBytes\":").append(sizeBytes).append(',')
        sb.append("\"photoId\":").append(js(photoId)).append(',')
        sb.append("\"mode\":").append(js(mode)).append(',')
        sb.append("\"rollId\":").append(if (rollId == null) "null" else js(rollId)).append(',')
        sb.append("\"recipeSignature\":").append(js(recipeSignature)).append(',')
        sb.append("\"cameraId\":").append(if (cameraId == null) "null" else js(cameraId)).append(',')
        sb.append("\"lensId\":").append(if (lensId == null) "null" else js(lensId)).append(',')
        sb.append("\"capturedAtMs\":").append(capturedAtMs).append(',')
        sb.append("\"reason\":").append(js(reason)).append(',')
        sb.append("\"action\":\"MARK_ONLY_NO_DELETE\",")
        sb.append("\"claimable\":true,")
        sb.append("\"reassociateable\":true,")
        sb.append("\"exportable\":true,")
        sb.append("\"recoveryHint\":\"CLAIM_TO_ROLL_OR_EXPORT;DO_NOT_DELETE\",")
        sb.append("\"detectedAt\":").append(System.currentTimeMillis())
        sb.append('}')
        return sb.toString()
    }

    private fun js(s: String): String =
        "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"")
            .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t") + "\""
}
