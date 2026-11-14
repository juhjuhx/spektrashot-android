package com.spektrashoot.app.library

import java.io.File

/**
 * R97-OCR-02 / F1：Contact Sheet 頁面重用的唯一判定點。
 *
 * 舊版在 [ContactSheetRepository] 的重用分支裡直接寫
 * `existingFile.exists() && existingFile.length() > 0L`，
 * 這與 R97-P1-02 修掉的「截斷 JPEG 被當成完成品」是同一個缺陷，
 * 只是發生在另一條路徑上。Contact Sheet 更難察覺，因為使用者看到的
 * 是一整頁拼貼，不會逐格檢查。
 *
 * 判定必須與 [JpegIntegrity] 一致：只有完整 JPEG 才能重用。
 */
object ContactSheetPageReusePolicy {

    /** 讀取尾端視窗的大小。與 [FilmRollRepository] 的成片驗證保持一致。 */
    const val TAIL_PROBE_BYTES = 4096

    /**
     * 這個頁面檔能不能直接重用。
     *
     * @return true 僅當檔案存在、非空，且是完整 JPEG（有 SOI 與 EOI）。
     */
    fun isReusablePage(file: File): Boolean {
        if (!file.exists() || file.length() <= 0L) return false
        return JpegIntegrity.isReusable(readVerdict(file))
    }

    /**
     * 只讀檔頭與尾端視窗，不把整頁讀進記憶體 —— 一頁 Contact Sheet
     * 可能有數千像素見方，整檔讀取在低記憶體裝置上會 OOM。
     */
    private fun readVerdict(file: File): JpegIntegrity.Verdict {
        val length = file.length()
        if (length <= 0L) return JpegIntegrity.Verdict.TOO_SHORT
        return try {
            java.io.FileInputStream(file).use { input ->
                val headerSize = minOf(JpegIntegrity.MIN_SIZE.toLong(), length).toInt()
                val header = ByteArray(headerSize)
                input.read(header, 0, headerSize)

                val tailSize = minOf(TAIL_PROBE_BYTES.toLong(), length).toInt()
                input.channel.position((length - tailSize).coerceAtLeast(0L))
                val tail = ByteArray(tailSize)
                var read = 0
                while (read < tailSize) {
                    val n = input.read(tail, read, tailSize - read)
                    if (n <= 0) break
                    read += n
                }
                JpegIntegrity.validateHeaderAndTail(
                    header = header,
                    tail = if (read == tailSize) tail else tail.copyOf(read),
                    totalLength = length
                )
            }
        } catch (e: Throwable) {
            android.util.Log.w("ContactSheetPageReusePolicy", "讀取頁面失敗: ${file.name} (${e.message})")
            JpegIntegrity.Verdict.TRUNCATED
        }
    }
}
