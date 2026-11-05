package com.spektrashoot.app.library

import java.io.File

/**
 * R8 / M4-A — 拍攝原始檔持久化政策（純 Kotlin，可 JVM 單元測試）。
 *
 * 痛點（P0 資料遺失）：`CameraManager.takePhoto()` 把 JPEG 寫在
 * `context.cacheDir/camera_captures`，`importPhotoFromGallery()` 寫在
 * `cacheDir/imported`，而 `FilmRollUseCase` 過去直接把這些路徑記進 Room，
 * 從不搬移。系統清除 cache 後整卷原始檔與成片一起消失，Batch Development
 * 與 Contact Sheet 全部失效 —— `FilmRollEntity` 的註解早已要求
 * 「原始照片必須持久化，不得只留在 Android cacheDir」，但沒有人實作。
 *
 * 這裡只做「決策」，不碰 Context：
 *  - 判斷來源是否落在可被清除的 cache 目錄下；
 *  - 計算永久存放目錄與穩定檔名（**保留 .dng 副檔名**，不可改成 .jpg）。
 * 真正的複製由 [FilmRollUseCase] 用 Context 執行。
 */
object CaptureAssetPolicy {

    /** 相對於 getExternalFilesDir(DIRECTORY_PICTURES) 的子目錄。 */
    const val ORIGINALS_SUBDIR = "SpektraShot/originals"

    /** P0-01: 同名衝突時最多嘗試的替代檔名數量，避免無限迴圈。 */
    const val MAX_NAME_ATTEMPTS = 64

    /** 共用前綴守衛：/cache_evil 不能被 /cache 誤判為子目錄。 */
    private fun isUnder(file: File, root: File): Boolean {
        val src = file.absolutePath
        val base = root.absolutePath.trimEnd(File.separatorChar)
        return src == base || src.startsWith(base + File.separatorChar)
    }

    /** 來源是否位於 cacheRoot 之內（含 cacheRoot 本身）。 */
    fun isUnderCache(source: File, cacheRoot: File): Boolean =
        isUnder(source, cacheRoot)

    /**
     * P1-02 — 只有位於明確允許的持久根目錄（getExternalFilesDir(PICTURES) 或
     * app filesDir，含其子目錄）的檔案才能視為已持久化並直接通過。
     * externalCacheDir、其他暫存目錄、同名前綴的相鄰目錄一律回 false。
     */
    fun isUnderPersistentRoot(file: File, roots: List<File>): Boolean =
        roots.any { isUnder(file, it) }

    /** 永久存放目錄（app 專屬外部 Pictures；卸載 App 才會清除，cache trim 不會）。 */
    fun persistentDir(externalPicturesRoot: File): File =
        File(externalPicturesRoot, ORIGINALS_SUBDIR)

    /**
     * 搬移後的穩定檔名。role 用來區分同一張照片的 original / processed，
     * 避免兩者 stamp 相同時互相覆蓋。
     */
    fun persistentName(source: File, stamp: Long, role: String = "orig"): String {
        val ext = source.extension
        val base = "frame_${stamp}_$role"
        return if (ext.isEmpty()) base else "$base.$ext"
    }

    /**
     * P0-01 — 在最後一個副檔名之前插入 _$attempt，產生不可覆寫的替代名稱。
     * 保留 .dng / .jpg 副檔名；無副檔名則直接附加；base 中間的點不受影響。
     */
    fun alternateName(baseName: String, attempt: Int): String {
        require(attempt > 0) { "attempt must be positive" }
        val lastDot = baseName.lastIndexOf('.')
        return if (lastDot > 0) {
            "${baseName.substring(0, lastDot)}_${attempt}${baseName.substring(lastDot)}"
        } else {
            "${baseName}_${attempt}"
        }
    }

    fun resolveTarget(
        externalPicturesRoot: File,
        source: File,
        stamp: Long,
        role: String = "orig"
    ): File = File(persistentDir(externalPicturesRoot), persistentName(source, stamp, role))
}
