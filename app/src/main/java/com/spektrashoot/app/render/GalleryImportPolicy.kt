package com.spektrashoot.app.render

/**
 * 相簿匯入的政策（#107 lane B）。
 *
 * 匯入曾是「全黑／沒有畫面」的來源：
 * 1. `ImageDecoder.decodeBitmap(...)` 在 API 28+ 預設配置是硬體配置（HARDWARE）。
 *    硬體 bitmap 不能 `compress()`（丟 IllegalStateException）、不能 lock 像素給原生端，
 *    於是匯入直接失敗 -> 只剩錯誤訊息，沒有任何成片。
 * 2. 匯入把原片重新壓成 JPEG 95 再存檔，等於把使用者原片（EXIF、畫質、原始編碼）
 *    丟掉。原片必須逐位元組保留，只把「解碼後的預覽」降到預覽上限。
 *
 * 因此政策只有三件事：
 * - 原片：拷貝原始位元組，副檔名依 MIME 決定（不可一律叫 .jpg）。
 * - 預覽解碼：一定要求軟體配置（[requireSoftwareAllocator]），並降到 [previewTarget]。
 * - 失敗字串：每階段明確（讀原片 / 解碼 / 渲染），不假裝成功。
 */
object GalleryImportPolicy {

    const val IMPORT_DIR = "imported"

    /** 原片交 DurableAssetStore 持久化時使用的 role（原片，不是成片）。 */
    const val DURABLE_ROLE = "orig"

    /** 原片持久化失敗（不可把 cacheDir 的暫存檔當成已保存）。 */
    const val MESSAGE_ORIGINAL_PERSIST_FAILED = "相簿匯入失敗：無法把原片持久化"

    /** 成片（原片經 renderExport 匯出）交 DurableAssetStore 持久化時使用的 role。 */
    const val PROCESSED_ROLE = "proc"

    /** 解碼器一律要求軟體配置：硬體 bitmap 不可壓縮、不可給原生像素入口。 */
    fun requireSoftwareAllocator(): Boolean = true

    /** 由 MIME 決定原片副檔名；未知一律 jpg（與舊行為相容）。 */
    fun originalExtension(mimeType: String?): String = when (mimeType?.lowercase()?.substringBefore(';')?.trim()) {
        "image/png" -> "png"
        "image/webp" -> "webp"
        "image/heic" -> "heic"
        "image/heif" -> "heif"
        "image/gif" -> "gif"
        "image/bmp" -> "bmp"
        "image/avif" -> "avif"
        "image/jpeg", "image/jpg" -> "jpg"
        "image/x-adobe-dng" -> "dng"
        else -> "jpg"
    }

    /** 原片檔名：`import_orig_<photoId>.<ext>`。 */
    fun originalFileName(photoId: String, mimeType: String?): String =
        "import_orig_$photoId.${originalExtension(mimeType)}"

    /**
     * B6：ImageDecoder 取樣倍率（2 的冪）。只做與方向無關的等比縮小（2 的冪對寬高
     * 同步取樣，EXIF 90/270 也不影響比例）；精確的長邊縮放要等解碼（方向已套用）
     * 後依實際寬高再做。回傳 >= 1，確保解碼後長邊 < 2 * maxLongEdge。
     */
    fun decodeSampleSize(width: Int, height: Int, maxLongEdge: Int): Int {
        if (width <= 0 || height <= 0 || maxLongEdge <= 0) return 1
        val longEdge = maxOf(width, height)
        var sample = 1
        while (longEdge / (sample * 2) >= maxLongEdge) sample *= 2
        return sample
    }

    /** 預覽目標尺寸：長邊超過 [maxLongEdge] 才縮小，維持比例且至少 1px。 */
    data class PreviewTarget(val width: Int, val height: Int)

    fun previewTarget(sourceWidth: Int, sourceHeight: Int, maxLongEdge: Int): PreviewTarget? {
        if (sourceWidth <= 0 || sourceHeight <= 0 || maxLongEdge <= 0) return null
        val longEdge = maxOf(sourceWidth, sourceHeight)
        if (longEdge <= maxLongEdge) return PreviewTarget(sourceWidth, sourceHeight)
        val scale = maxLongEdge.toDouble() / longEdge.toDouble()
        return PreviewTarget(
            width = (sourceWidth * scale).toInt().coerceAtLeast(1),
            height = (sourceHeight * scale).toInt().coerceAtLeast(1),
        )
    }

    const val MESSAGE_ORIGINAL_READ_FAILED = "相簿匯入失敗：無法讀取原片檔"
    const val MESSAGE_DECODE_FAILED = "相簿匯入失敗：無法解碼此圖片"
    const val MESSAGE_PREVIEW_RENDER_FAILED = "匯入預覽渲染失敗（原片已保留）"
    const val MESSAGE_PROCESSED_WRITE_FAILED = "匯入成片失敗，已保留原片"
}
