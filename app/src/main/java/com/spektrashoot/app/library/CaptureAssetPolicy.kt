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

    /** 來源是否位於 cacheRoot 之內（含 cacheRoot 本身）。 */
    fun isUnderCache(source: File, cacheRoot: File): Boolean {
        val src = source.absolutePath
        val root = cacheRoot.absolutePath.trimEnd(File.separatorChar)
        return src == root || src.startsWith(root + File.separatorChar)
    }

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

    fun resolveTarget(
        externalPicturesRoot: File,
        source: File,
        stamp: Long,
        role: String = "orig"
    ): File = File(persistentDir(externalPicturesRoot), persistentName(source, stamp, role))
}
